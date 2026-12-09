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
    private static let staleAfterMs: Double = 10_000

    private struct Room {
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
        let rooms = scan(ms: scanMs)
        guard let data = try? JSONSerialization.data(withJSONObject: rooms),
              let text = String(data: data, encoding: .utf8) else {
            return "[]"
        }
        return text
    }

    /// 阻塞收包，最长 scanMs 毫秒。返回 [{ip, port, wsPort, roomId}]，字段与安卓一一对应
    static func scan(ms rawMs: Int) -> [[String: Any]] {
        let scanMs = max(500, min(rawMs, 10_000))
        var found: [String: (info: [String: Any], ts: Int64)] = [:]

        let fd = socket(AF_INET, SOCK_DGRAM, 0)
        guard fd >= 0 else {
            Log.warn("LAN", "创建 UDP socket 失败")
            return []
        }
        defer { close(fd) }

        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
        setsockopt(fd, SOL_SOCKET, SO_REUSEPORT, &yes, socklen_t(MemoryLayout<Int32>.size))

        var addr = sockaddr_in()
        addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = udpPort.bigEndian
        addr.sin_addr = in_addr(s_addr: 0)

        let bound = withUnsafePointer(to: &addr) { pointer -> Int32 in
            pointer.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                bind(fd, sa, socklen_t(MemoryLayout<sockaddr_in>.size))
            }
        }
        guard bound == 0 else {
            Log.warn("LAN", "UDP \(udpPort) 绑定失败，可能被其它 App 占用")
            return []
        }

        // 250ms 一次的短超时，既能及时收包，也能按时退出循环
        var timeout = timeval(tv_sec: 0, tv_usec: 250_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &timeout, socklen_t(MemoryLayout<timeval>.size))

        let deadline = Date().addingTimeInterval(Double(scanMs) / 1000.0)
        var buffer = [UInt8](repeating: 0, count: 512)

        while Date() < deadline {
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
            guard received > 0 else { continue }

            let text = String(decoding: buffer[0..<received], as: UTF8.self)
            guard let room = parse(text) else { continue }

            let now = Int64(Date().timeIntervalSince1970 * 1000)
            guard Double(now - room.ts) < staleAfterMs else { continue }

            let info: [String: Any] = [
                "ip": room.ip,
                "port": room.httpPort,
                "wsPort": room.wsPort,
                "roomId": room.roomId
            ]
            // 同一台手机一秒一条，只留最新的
            if let old = found[room.ip], old.ts > room.ts { continue }
            found[room.ip] = (info, room.ts)
        }

        return found.values.sorted { $0.ts > $1.ts }.map { $0.info }
    }

    // MARK: - 解析

    private static func parse(_ message: String) -> Room? {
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
