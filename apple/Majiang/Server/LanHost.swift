//
//  LanHost.swift
//  青岛麻将 · iOS · 房主的联机开关
//
//  对应安卓 LocalServer.startLan / stopLan 的 iOS 版。房主点「联机开局」时调 start：
//    1) 起 WebSocket（8889 起，被占就 +1），加入者连它收 room-state；
//    2) 起 UDP 广播（8890），让同一 WiFi 下的手机能扫到这桌；
//    3) HTTP 服务本来就在跑（绑 0.0.0.0，加入者直接打 /api）。
//  没有「切绑地址」这一步，所以不用重启 HTTP，WebView 也不会掉。
//
//  单机模式不碰这里：单机只起 WebSocket（NativeBridge.startSoloPush），不发广播，
//  免得同一 WiFi 里的人莫名其妙看到一桌单机房间。
//

import Foundation

final class LanHost {

    static let shared = LanHost()

    /// 当前作为房主开的房间号（nil 表示没在联机）
    private(set) var roomId: String?

    private let lock = NSLock()
    private let broadcaster = LanBroadcaster()

    private init() {}

    var isLanMode: Bool {
        lock.lock()
        defer { lock.unlock() }
        return roomId != nil
    }

    /// 房主开桌：起 WS + UDP 广播
    ///
    /// - Parameter roomId: 房间号
    /// - Returns: 给前端的 {ok, ip, port, wsPort, msg?}
    func start(roomId: String) -> [String: Any] {
        let httpPort = LocalHTTPServer.shared.port
        guard httpPort != 0 else {
            return ["ok": false, "msg": "本机服务还没起来，稍后再试"]
        }
        // WS 端口跟 HTTP + 1 对齐：加入者页面用 location.port + 1 推出来的也是这个
        let wsPort = WsServer.shared.start(basePort: httpPort + 1)
        guard wsPort != 0 else {
            return ["ok": false, "msg": "联机通道启动失败，请检查网络后重试"]
        }

        lock.lock()
        self.roomId = roomId
        lock.unlock()

        let ip = LanScanner.localIP() ?? "127.0.0.1"
        let broadcast = broadcaster.start(roomId: roomId, httpPort: httpPort, wsPort: wsPort)
        if !broadcast {
            // 没连 WiFi 时 WS 还能用（手动输地址加入），所以不算失败，只提示
            Log.warn("LAN", "没连 WiFi，房间 \(roomId) 没发广播")
        }
        return [
            "ok": true,
            "ip": ip,
            "port": Int(httpPort),
            "wsPort": Int(wsPort),
            "msg": broadcast ? "" : "没连 WiFi，别人扫不到这桌，可以手动输地址加入"
        ]
    }

    /// 收联机（退出房间 / 回首页）
    func stop() {
        broadcaster.stop()
        WsServer.shared.stop()
        lock.lock()
        roomId = nil
        lock.unlock()
        Log.info("LAN", "联机已停止")
    }

    /// 接盘后换了房号：只更新广播里的房号，通道不重起
    func updateRoomId(_ id: String) {
        broadcaster.updateRoomId(id)
        lock.lock()
        roomId = id
        lock.unlock()
    }
}
