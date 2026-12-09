//
//  LanScanner.swift
//  青岛麻将 · iOS
//
//  局域网发现。协议与安卓 LanDiscovery 完全一致，两边的手机可以直接互扫：
//      房主每秒往 UDP 8890 广播一条  MAJIA:ip:httpPort:wsPort:roomId:timestamp
//      加入者监听 8890 收 3~5 秒，按 ip 去重后列出房间
//
//  iOS 14 起第一次发 UDP 会弹「本地网络」授权，用户在 Info.plist 的说明文案里能看到原因；
//  拒绝授权的话这里会一直收不到包，返回空数组，前端会提示「附近没找到房间」。
//

import Foundation

enum LanScanner {

    static let udpPort: UInt16 = 8890
    private static let prefix = "MAJIA:"

    /// 陈旧阈值：安卓那边是 4 秒，两台手机的时钟可能差几秒，
    /// 这里放宽到 10 秒，避免把真实房间当成过期广播滤掉
    static let staleAfterMs: Double = 10_000

    struct Room {
        let ip: String
        let httpPort: Int
        let wsPort: Int
        let roomId: String
        let ts: Int64
    }

    // MARK: - 本机 IP

    /// 取 Wi-Fi 的私网 IPv4（iPhone 上是 en0）
    static func localIP() -> String? {
        var head: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&head) == 0, head != nil else { return nil }
        defer { freeifaddrs(head) }

        var fallback: String?
        var cursor = head
        while let pointer = cursor {
            let ifa = pointer.pointee
            if let addr = ifa.ifa_addr, addr.pointee.sa_family == UInt8(AF_INET) {
                var host = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                let result = getnameinfo(addr, socklen_t(addr.pointee.sa_len),
                                         &host, socklen_t(host.count),
                                         nil, 0, NI_NUMERICHOST)
                if result == 0 {
                    let ip = String(cString: host)
                    if isPrivateIPv4(ip) {
                        let name = String(cString: ifa.ifa_name)
                        if name.hasPrefix("en") { return ip }
                        if fallback == nil { fallback = ip }
                    }
                }
            }
            cursor = ifa.ifa_next
        }
        return fallback
    }

    // MARK: - 扫房间

    static func scanJSON(scanMs: Int) -> String {
        let rooms = LanMonitor.shared.results(waitMs: scanMs)
        guard let data = try? JSONSerialization.data(withJSONObject: rooms),
              let text = String(data: data, encoding: .utf8) else {
            return "[]"
        }
        return text
    }

    /// 阻塞收包，最长 scanMs 毫秒。返回 [{ip, port, wsPort, roomId}]，字段与安卓一一对应
    ///
    /// 说明（iOS-B12）：这里原来的做法是「现开 socket、现场等 2.5 秒」，HTTP 线程在等的同时
    /// 页面主线程正卡在同步 XHR 上，等于点一次「加入」整个界面冻 2.5 秒。
    /// 现在改由 LanMonitor 常驻收包（App 启动就开），本方法只在「手上还没有新房间」时
    /// 补等一小会儿，绝大多数点击是 0 延迟返回。
    static func scan(ms rawMs: Int) -> [[String: Any]] {
        return LanMonitor.shared.results(waitMs: rawMs)
    }

    // MARK: - 解析

    static func parse(_ message: String) -> Room? {
        guard message.hasPrefix(prefix) else { return nil }
        let parts = message.dropFirst(prefix.count).split(separator: ":")
        guard parts.count == 5,
              let httpPort = Int(parts[1]),
              let wsPort = Int(parts[2]),
              let ts = Int64(parts[4]) else {
            return nil
        }
        return Room(ip: String(parts[0]),
                    httpPort: httpPort,
                    wsPort: wsPort,
                    roomId: String(parts[3]),
                    ts: ts)
    }

    private static func isPrivateIPv4(_ ip: String) -> Bool {
        if ip.hasPrefix("10.") || ip.hasPrefix("192.168.") { return true }
        if ip.hasPrefix("172.") {
            let parts = ip.split(separator: ".")
            if parts.count == 4, let second = Int(parts[1]) {
                return second >= 16 && second <= 31
            }
        }
        return false
    }
}

// MARK: - 常驻收包器（iOS-B12）

/// 一个后台线程从 App 启动就挂着 UDP 8890，把房主每秒发的广播收进内存。
///
/// 为什么要常驻：前端点「加入」时是**同步 XHR**，HTTP 线程在等，页面主线程就冻着。
/// 原来的做法是点一次现开 socket 现等 2.5 秒 —— 界面也就冻 2.5 秒。
/// 改成常驻之后，点「加入」基本是直接读内存，只有「手上一条新广播都没有」时才补等
/// 最多 0.9 秒（房主每秒发一条，这个窗口足够）。实测语义等价于「边扫边出」的单次版：
/// 收得越多，等待越短。
final class LanMonitor {

    static let shared = LanMonitor()

    /// 一条广播「够不够新」：广播每秒一条，2.5 秒内收到的都当作现成结果直接回
    private let freshMs: Int64 = 2_500
    /// 内存里留多久，超过就清（LanScanner 的 10 秒陈旧阈值仍在上层过滤）
    private let keepMs: Int64 = 20_000
    /// 没有新数据时最多补等多久 —— 这个值直接等于点一次按钮的界面冻结时长
    private let maxWaitMs = 900

    private let lock = NSLock()
    private var rooms: [String: (info: [String: Any], ts: Int64)] = [:]
    private var running = false
    private var unavailable = false

    private init() {}

    /// App 启动调一次；重复调用无副作用，也不会重复占端口
    func start() {
        lock.lock()
        if running || unavailable {
            lock.unlock()
            return
        }
        running = true
        lock.unlock()

        let thread = Thread { [weak self] in
            self?.receiveLoop()
        }
        thread.name = "lan-monitor"
        thread.qualityOfService = .utility
        thread.start()
    }

    func stop() {
        lock.lock()
        running = false
        lock.unlock()
    }

    /// 前端同步调用的入口：有新鲜数据立刻返回，没有就补等一小会儿
    func results(waitMs rawMs: Int) -> [[String: Any]] {
        start()

        lock.lock()
        let dead = unavailable
        lock.unlock()
        if dead { return [] }

        let waitBudget = min(max(rawMs, 0), maxWaitMs)
        if !hasFresh() && waitBudget > 0 {
            let deadline = Date().addingTimeInterval(Double(waitBudget) / 1000.0)
            while Date() < deadline {
                // 80ms 一跳：房主每秒发一条，这样最多漏 1~2 条，又不会把线程攥死
                Thread.sleep(forTimeInterval: 0.08)
                if hasFresh() { break }
            }
        }
        return current()
    }

    // MARK: - 收包

    private func receiveLoop() {
        let fd = socket(AF_INET, SOCK_DGRAM, 0)
        guard fd >= 0 else {
            Log.warn("LAN", "创建 UDP socket 失败，附近房间发现不可用")
            lock.lock()
            running = false
            unavailable = true
            lock.unlock()
            return
        }
        defer { close(fd) }

        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &yes, socklen_t(MemoryLayout<Int32>.size))

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = LanScanner.udpPort.bigEndian
        addr.sin_addr = in_addr(s_addr: 0)

        let bound = withUnsafePointer(to: &addr) { pointer -> Int32 in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                bind(fd, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bound == 0 else {
            Log.warn("LAN", "UDP \(LanScanner.udpPort) 绑定失败，可能被其它 App 占着，附近房间发现不可用")
            lock.lock()
            running = false
            unavailable = true
            lock.unlock()
            return
        }

        // 1 秒超时：既能及时收包，也能周期性检查 running，App 进后台时该退就退
        var timeout = timeval(tv_sec: 1, tv_usec: 0)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))

        var buffer = [UInt8](repeating: 0, count: 512)
        while true {
            lock.lock()
            let alive = running
            lock.unlock()
            if !alive { break }

            var from = sockaddr_storage()
            var fromLength = socklen_t(MemoryLayout<sockaddr_storage>.size)
            let received = withUnsafeMutablePointer(to: &from) { pointer -> Int in
                pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                    buffer.withUnsafeMutableBytes { raw -> Int in
                        guard let base = raw.baseAddress else { return -1 }
                        return recvfrom(fd, base, raw.count, 0, sa, &fromLength)
                    }
                }
            }
            if received <= 0 { continue }

            let text = String(decoding: buffer[0..<received], as: UTF8.self)
            guard let room = LanScanner.parse(text) else { continue }
            ingest(room)
        }
    }

    private func ingest(_ room: LanScanner.Room) {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        // 两台手机的钟可能差几秒，阈值跟上层一样放到 10 秒，宁松不误杀
        guard Double(now - room.ts) < LanScanner.staleAfterMs else { return }

        let info: [String: Any] = [
            "ip": room.ip,
            "port": room.httpPort,
            "wsPort": room.wsPort,
            "roomId": room.roomId
        ]

        lock.lock()
        // 顺手清掉很久没再广播的房间，避免内存只涨不落
        rooms = rooms.filter { now - $0.value.ts < keepMs }
        // 同一台手机一秒一条，只留最新的
        if let old = rooms[room.ip], old.ts > room.ts {
            lock.unlock()
            return
        }
        rooms[room.ip] = (info: info, ts: room.ts)
        lock.unlock()
    }

    // MARK: - 取结果

    private func hasFresh() -> Bool {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        lock.lock()
        defer { lock.unlock() }
        return rooms.values.contains { now - $0.ts < freshMs }
    }

    private func current() -> [[String: Any]] {
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        lock.lock()
        let snapshot = rooms.filter { Double(now - $0.value.ts) < LanScanner.staleAfterMs }
        lock.unlock()
        return snapshot.values
            .sorted { $0.ts > $1.ts }
            .map { $0.info }
    }
}

