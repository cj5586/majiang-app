//
//  Log.swift
//  青岛麻将 · iOS
//
//  安卓那边有 RunLog / Log.i，Xcode 这边用 NSLog 打到控制台：
//  Xcode 的 Console、Devices 窗口、系统「日志」都能看到。
//  页面里 console.log 的内容由 WebViewController 的 WKUIDelegate 转过来，tag 是 WVConsole。
//
//  除了打控制台，这里还留一份内存环形缓冲（最近 500 条）：玩家反馈「卡住 / 闪退 / 分数不对」
//  时，设置页那个「导出运行日志」直接把这份 dump 带走，不需要玩家连 Mac 抓控制台。
//

import Foundation

enum Log {

    /// 内存里留多少条：500 条够还原一次现场，又不至于把内存吃掉
    private static let capacity = 500
    private static let lock = NSLock()
    private static var ring: [String] = []
    private static var dropped = 0

    private static let stampFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm:ss.SSS"
        return f
    }()

    static func info(_ tag: String, _ message: String) { write("I", tag, message, toConsole: true) }

    static func warn(_ tag: String, _ message: String) { write("W", tag, message, toConsole: true) }

    static func error(_ tag: String, _ message: String) { write("E", tag, message, toConsole: true) }

    /// 页面 console 转发过来的日志：量大，只进环形缓冲，不再往控制台打一遍
    static func page(_ level: String, _ message: String) { write("V", level, message, toConsole: false) }

    private static func write(_ level: String, _ tag: String, _ message: String, toConsole: Bool) {
        let line = "\(stampFormatter.string(from: Date())) [\(level)] \(tag) \(message)"
        if toConsole {
            NSLog("[%@] %@", tag, message)
        }
        lock.lock()
        ring.append(line)
        if ring.count > capacity {
            ring.removeFirst(ring.count - capacity)
            dropped += 1
        }
        lock.unlock()
    }

    /// 取出全部缓冲内容（新的在后），附一行「丢了多少条」
    static func dump() -> String {
        lock.lock()
        let lines = ring
        let lost = dropped
        lock.unlock()
        var text = lines.joined(separator: "\n")
        if lost > 0 {
            text = "（更早的 \(lost) 条已滚出缓冲）\n" + text
        }
        return text
    }
}
