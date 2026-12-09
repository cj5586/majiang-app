//
//  LanBroadcaster.swift
//  青岛麻将 · iOS · 房主的 UDP 发现广播
//
//  对应安卓 com.majiang.app.server.LanDiscovery.Broadcaster（每秒一条）。
//  格式与安卓一个字不差，加入者那边（LanScanner / LanMonitor）才认得：
//      MAJIA:{本机局域网IP}:{httpPort}:{wsPort}:{roomId}:{毫秒时间戳}
//
//  发两个目标：全局广播 255.255.255.255 与网段广播 x.x.x.255。
//  部分路由器会拦全局广播，但放行网段广播，两个都发才稳。
//  用 BSD socket 而不是 NWConnection：只有 socket 能可靠地设上 SO_BROADCAST。
//

import Foundation
import Darwin

final class LanBroadcaster {

    /// 与安卓 LanDiscovery.UDP_PORT 一致
    static let udpPort: UInt16 = 8890
    private static let prefix = "MAJIA:"
    /// 广播间隔：安卓也是 1 秒一条
    private static let interval: TimeInterval = 1

    private let queue = DispatchQueue(label: "com.majiang.lan-broadcast", qos: .utility)
    private var timer: DispatchSourceTimer?
    private var fd: Int32 = -1
    private var roomId: String = ""

    private(set) var httpPort: UInt16 = 0
    private(set) var wsPort: UInt16 = 0
    /// 本机局域网 IP；拿不到（没连 WiFi）就不发
    private(set) var lanIP: String = ""

    var running: Bool { timer != nil }

    /// 起广播
    ///
    /// - Parameters:
    ///   - roomId: 房间号
    ///   - httpPort: 房主 HTTP 实际端口（加入者 fetch 用，必须一起广播）
    ///   - wsPort: 房主 WebSocket 实际端口
    /// - Returns: 是否真的发起来了（没连 WiFi / socket 建不起来就是 false）
    @discardableResult
    func start(roomId: String, httpPort: UInt16, wsPort: UInt16) -> Bool {
        stop()
        guard let ip = LanScanner.localIP() else {
            Log.warn("LAN", "没连 WiFi，不发广播")
            return false
        }
        var raw: Int32 = socket(AF_INET, SOCK_DGRAM, 0)
        guard raw >= 0 else {
            Log.warn("LAN", "广播 socket 建不起来")
            return false
        }
        var yes: Int32 = 1
        setsockopt(raw, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))
        fd = raw
        self.lanIP = ip
        self.roomId = roomId
        self.httpPort = httpPort
        self.wsPort = wsPort

        let t = DispatchSource.makeTimerSource(queue: queue)
        t.schedule(deadline: .now() + 0.1, repeating: Self.interval)
        t.setEventHandler { [weak self] in
            self?.tick()
        }
        t.resume()
        timer = t
        Log.info("LAN", "UDP 广播 8890 → \(ip) 房间 \(roomId)（HTTP \(httpPort) / WS \(wsPort)）")
        return true
    }

    /// 房间号换了（接盘后重开一桌）只改字段，不重启 socket
    func updateRoomId(_ id: String) {
        queue.async { [weak self] in
            self?.roomId = id
        }
    }

    func stop() {
        timer?.cancel()
        timer = nil
        if fd >= 0 {
            close(fd)
            fd = -1
        }
        lanIP = ""
        roomId = ""
    }

    // MARK: - 发包

    private func tick() {
        guard fd >= 0, !roomId.isEmpty else { return }
        let stamp = Int64(Date().timeIntervalSince1970 * 1000)
        let msg = "\(Self.prefix)\(lanIP):\(httpPort):\(wsPort):\(roomId):\(stamp)"
        guard let data = msg.data(using: .utf8) else { return }
        for target in targets() {
            send(data, to: target)
        }
    }

    /// 两个广播目标：全局 + 网段
    private func targets() -> [String] {
        var list = ["255.255.255.255"]
        let parts = lanIP.split(separator: ".")
        if parts.count == 4 {
            let subnet = "\(parts[0]).\(parts[1]).\(parts[2]).255"
            if subnet != "255.255.255.255" {
                list.append(subnet)
            }
        }
        return list
    }

    private func send(_ data: Data, to ip: String) {
        var addr = sockaddr_in()
        addr.sin_family = sa_family_t(AF_INET)
        addr.sin_port = CFSwapInt16HostToBig(Self.udpPort)
        var host = in_addr()
        guard inet_pton(AF_INET, ip, &host) == 1 else { return }
        addr.sin_addr = host
        let size = socklen_t(MemoryLayout<sockaddr_in>.size)
        data.withUnsafeBytes { (buf: UnsafeRawBufferPointer) in
            guard let base = buf.baseAddress else { return }
            _ = withUnsafePointer(to: &addr) { ptr in
                ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sa in
                    sendto(fd, base, data.count, 0, sa, size)
                }
            }
        }
    }
}
