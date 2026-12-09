//
//  ScoreArchive.swift
//  青岛麻将 · iOS · 本机积分账本
//
//  对应安卓 com.majiang.app.majiang.room.ScoreArchive（379 行）。
//  按「账本主键」记「下了桌还剩多少分」，关掉 App 再开接着打。
//
//  写盘分两档（BUG-036 的口径，iOS 照搬）：
//  · putDeferred()：只改内存并置脏，不算分、不写盘，出牌路径零 IO；
//  · flushSoon()：1.2 秒内合并写一次（一份文件只写一次，不管这一步改了几家）；
//  · put()/flushNow()：结算、退房、散场这些「不写就可能丢分」的点立刻落盘。
//
//  一致性口径：上桌领分（restore/peek）和外部入口（put）先按磁盘回灌；
//  但一局已经在打的时候内存才是准的 —— 此时若还按磁盘回灌，刚打出来的分会被旧值盖掉。
//

import Foundation

final class ScoreArchive {

    /// 存档文件名，放在应用私有目录下
    private static let fileName = "scores.json"
    /// 账本最多留多少条（BUG-044）：本机玩家数远小于这个值，超出按最早写入顺序淘汰
    private static let maxEntries = 500
    /// 合并写的延迟：短到进程被杀丢不了多少，长到能把一步里的 4 家并成一次写
    private static let flushDelayMs = 1200

    private let store: SecureJsonFile
    private let lock = NSRecursiveLock()
    /// 账本键 -> 分数
    private var scores: [String: Int] = [:]
    /// 插入顺序（Swift 字典无序，存档顺序靠它稳定，方便排查）
    private var order: [String] = []
    /// 有没有还没落盘的改动
    private var dirty = false
    /// 已经排了一次合并写，别每步都排
    private var flushScheduled = false
    /// 合并写的定时器：只负责延后那一次落盘
    private let flusher = DispatchQueue(label: "com.majiang.score-archive-flush")

    init(directory: URL) {
        store = SecureJsonFile(directory: directory, name: Self.fileName)
        load()
    }

    // MARK: - 读

    /// 取上次记下的分（坐进牌桌时用）。只有「压根没记过账」的新玩家才给开局分
    func restore(_ ledgerKey: String, _ fallback: Int) -> Int {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        // BUG-057：负数要原样带进牌桌，截到 0 等于替玩家把欠的分免了
        return scores[ledgerKey] ?? fallback
    }

    /// 只查不改：账本里记着多少分；没记录给 -1（好跟「真的是 0 分」区分开）
    func peek(_ ledgerKey: String) -> Int {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        return scores[ledgerKey] ?? -1
    }

    /// BUG-113：账本里到底有没有这一条（「真欠 1 分」也是 -1，光看 peek 分不出来）
    func has(_ ledgerKey: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        return scores[ledgerKey] != nil
    }

    /// OO-08：两本账对一下 —— 实际余额和影子账的差；0 表示平
    func auditTwoBook(_ bookedKey: String, _ rawKey: String) -> Int {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        let booked = scores[bookedKey]
        let raw = scores[rawKey]
        if raw == nil {
            guard let booked = booked else { return 0 }
            // 老账本：从这一版开始记影子账
            putLocked(rawKey, booked)
            dirty = true
            flushSoonLocked()
            return 0
        }
        return (booked ?? 0) - (raw ?? 0)
    }

    // MARK: - 写

    /// 记一笔分并立刻落盘
    func put(_ ledgerKey: String, _ score: Int) {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        putLocked(ledgerKey, score)
        _ = flushLocked()
    }

    /// 记分但不落盘（BUG-036）：出牌路径上每步都调，这里只改内存。
    /// 刻意**不**调 syncFromDisk()：一局进行中内存才是准的。
    func putDeferred(_ ledgerKey: String, _ score: Int) {
        lock.lock()
        defer { lock.unlock() }
        if scores[ledgerKey] == score {
            return
        }
        putLocked(ledgerKey, score)
        dirty = true
    }

    /// 排一次合并落盘：1.2 秒内的所有改动只写一份文件；排过就不再排
    func flushSoon() {
        lock.lock()
        defer { lock.unlock() }
        flushSoonLocked()
    }

    /// 立刻把所有脏改动写下去：结算、退房、散场这些不能丢分的点用它
    func flushNow() {
        lock.lock()
        defer { lock.unlock() }
        flushIfDirtyLocked()
    }

    /// 这次进程里有没有查出存档被改过（设置页用来提示「数据异常」）
    var tampered: Bool {
        lock.lock()
        defer { lock.unlock() }
        return store.isTampered
    }

    // MARK: - 内部

    private func flushSoonLocked() {
        if !dirty || flushScheduled {
            return
        }
        flushScheduled = true
        flusher.asyncAfter(deadline: .now() + .milliseconds(Self.flushDelayMs)) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            self.flushScheduled = false
            self.flushIfDirtyLocked()
        }
    }

    /// 有脏改动才写；调用方必须已经持有锁。
    /// BUG-118：写失败要把脏标记放回去，否则内存和磁盘都说是干净的，之后回灌会把这一局的分盖掉
    private func flushIfDirtyLocked() {
        if !dirty {
            return
        }
        dirty = false
        if !flushLocked() {
            dirty = true
            flushSoonLocked()
        }
    }

    /// 首次装载：读存档、校验签名，签名不对自动回滚到上一版
    private func load() {
        apply(store.load())
    }

    /// 每次读写前拿磁盘上的合法内容盖掉内存；但脏的时候按内存为准，不回灌
    private func syncFromDisk() {
        if dirty {
            return
        }
        guard let json = store.load() else {
            return
        }
        apply(json)
    }

    /// 把一份 JSON 解析进内存；解析失败保持原样
    private func apply(_ json: String?) {
        guard let json = json, let data = json.data(using: .utf8) else {
            return
        }
        guard let object = try? JSONSerialization.jsonObject(with: data),
              let saved = object as? [String: Any] else {
            return
        }
        scores.removeAll()
        order.removeAll()
        for (key, value) in saved {
            guard let number = value as? NSNumber else { continue }
            // BUG-056：没有前缀的键是升级前按昵称记的老账，主键一换就作废
            if LedgerKey.isLegacy(key) {
                continue
            }
            scores[key] = number.intValue
            order.append(key)
        }
        prune()
    }

    /// 整份覆盖写；内容没变时 SecureJsonFile 会自己跳过
    private func flushLocked() -> Bool {
        prune()
        guard let json = encodeLocked() else {
            store.noteSaveFailure("对局分数序列化失败，本局分数可能丢失")
            return false
        }
        // BUG-058：写不进去必须留痕，不能静默丢分
        if !store.save(json) {
            store.noteSaveFailure("对局分数写入失败，本局分数可能丢失")
            return false
        }
        return true
    }

    private func encodeLocked() -> String? {
        var object: [String: Int] = [:]
        for key in order {
            if let value = scores[key] {
                object[key] = value
            }
        }
        guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]) else {
            return nil
        }
        return String(data: data, encoding: .utf8)
    }

    /// 只写内存，不读盘不写盘
    private func putLocked(_ ledgerKey: String, _ score: Int) {
        if scores[ledgerKey] == nil {
            order.append(ledgerKey)
        }
        scores[ledgerKey] = score
    }

    /// 账本条数上限（BUG-044）：超了按插入顺序删最早的键；s: 前缀的公共科目不动
    private func prune() {
        if scores.count <= Self.maxEntries {
            return
        }
        var kept: [String] = []
        var keptCount = scores.count
        for key in order {
            if keptCount > Self.maxEntries && !key.hasPrefix("s:") {
                scores.removeValue(forKey: key)
                keptCount -= 1
                continue
            }
            kept.append(key)
        }
        order = kept
    }
}
