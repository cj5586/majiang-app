//
//  PlayStats.swift
//  青岛麻将 · iOS · 胜率记录
//
//  买断版没有充值、没有广告，所以不再有「借分」这条线（爸爸 2026-12-09 定）：
//  分数见底就自动补回开局分，牌局永远接得下去；这一局的输赢照样要留底，
//  按「局数 / 胡牌局数」算一个胜率，首页和战绩面板用得上。
//
//  存档跟账本同一套做法（SecureJsonFile）：带签名，被改过就回滚上一版。
//  为了不改账本那份文件的格式，胜率单独存 stats.json，键仍然是 LedgerKey。
//

import Foundation

final class PlayStats {

    /// 一条战绩：打了几局、胡了几局
    struct Line {
        var hands = 0
        var wins = 0

        /// 胜率（0~1）；一局没打过给 0，避免出现 0/0
        var winRate: Double {
            return hands <= 0 ? 0 : Double(wins) / Double(hands)
        }
    }

    private static let fileName = "stats.json"

    private let store: SecureJsonFile
    private let lock = NSRecursiveLock()
    private var lines: [String: Line] = [:]
    private var dirty = false
    private var flushScheduled = false
    private let flusher = DispatchQueue(label: "com.majiang.play-stats-flush")

    init(directory: URL) {
        store = SecureJsonFile(directory: directory, name: Self.fileName)
        load()
    }

    /// 记一局：hands +1；胡了这局再 wins +1
    func record(_ ledgerKey: String, win: Bool) {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        var line = lines[ledgerKey] ?? Line()
        line.hands += 1
        if win {
            line.wins += 1
        }
        lines[ledgerKey] = line
        dirty = true
        flushSoonLocked()
    }

    /// 取一个人的战绩；没打过给「0 局 0 胜」
    func line(_ ledgerKey: String) -> Line {
        lock.lock()
        defer { lock.unlock() }
        syncFromDisk()
        return lines[ledgerKey] ?? Line()
    }

    /// 立刻落盘：散场、退后台这类「不写就可能丢」的点用它
    func flushNow() {
        lock.lock()
        defer { lock.unlock() }
        flushIfDirtyLocked()
    }

    // MARK: - 内部

    private func flushSoonLocked() {
        if !dirty || flushScheduled {
            return
        }
        flushScheduled = true
        flusher.asyncAfter(deadline: .now() + .milliseconds(1200)) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            self.flushScheduled = false
            self.flushIfDirtyLocked()
        }
    }

    private func flushIfDirtyLocked() {
        if !dirty {
            return
        }
        dirty = false
        if !flushLocked() {
            // BUG-118 的口径：写失败要把脏标记放回去，别让下一次回灌把这一局盖掉
            dirty = true
            flushSoonLocked()
        }
    }

    private func load() {
        apply(store.load())
    }

    private func syncFromDisk() {
        if dirty {
            return
        }
        guard let json = store.load() else { return }
        apply(json)
    }

    private func apply(_ json: String?) {
        guard let json = json, let data = json.data(using: .utf8) else { return }
        guard let object = try? JSONSerialization.jsonObject(with: data),
              let saved = object as? [String: Any] else {
            return
        }
        lines.removeAll()
        for (key, value) in saved {
            guard let dict = value as? [String: Any] else { continue }
            if LedgerKey.isLegacy(key) {
                continue
            }
            var line = Line()
            line.hands = (dict["h"] as? NSNumber)?.intValue ?? 0
            line.wins = (dict["w"] as? NSNumber)?.intValue ?? 0
            lines[key] = line
        }
    }

    private func flushLocked() -> Bool {
        var object: [String: [String: Int]] = [:]
        for (key, line) in lines {
            object[key] = ["h": line.hands, "w": line.wins]
        }
        guard let data = try? JSONSerialization.data(withJSONObject: object, options: [.sortedKeys]),
              let json = String(data: data, encoding: .utf8) else {
            store.noteSaveFailure("战绩序列化失败，本局胜率可能丢失")
            return false
        }
        if !store.save(json) {
            store.noteSaveFailure("战绩写入失败，本局胜率可能丢失")
            return false
        }
        return true
    }
}
