//
//  WsServer.swift
//  青岛麻将 · iOS · WebSocket 广播服务
//
//  对应安卓 com.majiang.app.server.WsServer（14KB，自己实现的 RFC 6455 服务器）。
//  iOS 这边不手搓帧解析：Network.framework 自带 NWProtocolWebSocket，
//  握手、掩码、分片、ping 自动应答都由系统处理，这里只管三件事——
//  监听、收发文本、记下每条连接绑的是哪个房间哪个人。
//
//  谁在用：
//  · 单机：前端开局后连 ws://127.0.0.1:{wsPort}，服务端每动一步推一条 room-state，
//    页面收到就立刻拉一次 /state（省掉 700ms 的轮询空转）；
//  · 联机：房主开 ws://0.0.0.0:{wsPort}，加入者连过来，同样收 room-state。
//  协议（与安卓一致，前端 lan-ws.js 就是这么发的）：
//    上行 {"action":"bind","roomId":..,"token":..} → 回 {"ok":true}
//    上行 {"action":"ping"} → 回 {"type":"pong"}
//    下行 {"type":"room-state","roomId":..,"data":{}}  ← data 留空，前端只拿它当"该刷新了"
//

import Foundation
import Network

/// 一条已建立的 WebSocket 连接
final class WsClient {

    let id: String
    let conn: NWConnection
    /// 绑定后才知道：这一条连接属于哪个房间、哪个人
    var roomId: String?
    var token: String?
    /// 最近一次收到上行消息的时间（看门狗用）
    var lastActivity = Date()
    var alive = true

    init(id: String, conn: NWConnection) {
        self.id = id
        self.conn = conn
    }
}

final class WsServer {

    static let shared = WsServer()

    /// 安卓那边固定 8889；被占时自动 +1 重试，最多试 10 个
    static let preferredPort: UInt16 = 8889
    private static let maxPortTries = 10
    /// 一条连接多久没上行消息就掐掉（前端每 12 秒 ping 一次，留足余量）
    private static let idleLimit: TimeInterval = 90
    /// 起监听最多等多久（超过就当这次没起来，前端退回轮询）
    private static let readyTimeout: TimeInterval = 3

    private let queue = DispatchQueue(label: "com.majiang.ws", qos: .userInitiated)
    private let lock = NSLock()
    private var listener: NWListener?
    private var clients: [WsClient] = []
    private var seq = 0
    private var sweeper: DispatchSourceTimer?

    /// 实际监听端口（0 表示没起来）
    private(set) var port: UInt16 = 0

    /// 收到上行文本（在 ws 串行队列里回调，别在里面做重活）
    var onMessage: ((WsClient, String) -> Void)?

    private init() {}

    var running: Bool {
        lock.lock()
        defer { lock.unlock() }
        return listener != nil
    }

    // MARK: - 启停

    /// 起监听，返回实际端口；已经在跑就直接返回旧端口。
    ///
    /// - Parameter basePort: 起始端口（单机传 HTTP 端口 + 1，与前端 `location.port + 1` 对齐）
    @discardableResult
    func start(basePort: UInt16) -> UInt16 {
        lock.lock()
        if listener != nil, port != 0 {
            let old = port
            lock.unlock()
            return old
        }
        lock.unlock()

        for offset in 0...Self.maxPortTries {
            let raw = basePort + UInt16(offset)
            guard let candidate = NWEndpoint.Port(rawValue: raw) else { continue }
            if let actual = tryListen(on: candidate) {
                port = actual
                startSweeper()
                Log.info("WS", "WebSocket 监听 0.0.0.0:\(actual)")
                return actual
            }
        }
        Log.warn("WS", "WebSocket 启动失败：端口 \(basePort)~\(basePort + UInt16(Self.maxPortTries)) 全被占")
        return 0
    }

    func stop() {
        lock.lock()
        let current = listener
        listener = nil
        let list = clients
        clients = []
        port = 0
        lock.unlock()

        current?.cancel()
        for c in list {
            c.alive = false
            c.conn.cancel()
        }
        sweeper?.cancel()
        sweeper = nil
    }

    /// 真正建监听：等到 .ready 才返回，等不到就取消重试下一个端口
    private func tryListen(on nwPort: NWEndpoint.Port) -> UInt16? {
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        params.includePeerToPeer = false
        let options = NWProtocolWebSocket.Options()
        // 客户端每 12 秒发一个 ping，系统直接回 pong，不用我们管
        options.autoReplyPing = true
        // 应用层协议插在 TCP 之上 == 这个监听端口来的是 WebSocket（握手由系统完成）
        params.defaultProtocolStack.applicationProtocols.insert(options, at: 0)

        guard let l = try? NWListener(using: params, on: nwPort) else { return nil }
        let ready = DispatchSemaphore(value: 0)
        var failed = false

        l.stateUpdateHandler = { state in
            switch state {
            case .ready:
                ready.signal()
            case .failed, .cancelled:
                failed = true
                ready.signal()
            default:
                break
            }
        }
        l.newConnectionHandler = { [weak self] conn in
            self?.accept(conn)
        }
        l.start(queue: queue)

        if ready.wait(timeout: .now() + Self.readyTimeout) == .timedOut {
            l.cancel()
            return nil
        }
        guard !failed, let actual = l.port?.rawValue else {
            l.cancel()
            return nil
        }
        lock.lock()
        listener = l
        lock.unlock()
        return actual
    }

    // MARK: - 连接

    private func accept(_ conn: NWConnection) {
        lock.lock()
        seq += 1
        let client = WsClient(id: "ws-\(seq)", conn: conn)
        clients.append(client)
        lock.unlock()

        conn.stateUpdateHandler = { [weak self] state in
            switch state {
            case .ready:
                Log.info("WS", "连接建立 \(client.id)，当前 \(self?.count() ?? 0) 条")
                self?.receive(client)
            case .failed, .cancelled:
                self?.drop(client)
            default:
                break
            }
        }
        conn.start(queue: queue)
    }

    private func receive(_ client: WsClient) {
        guard client.alive else { return }
        client.conn.receiveMessage { [weak self] data, _, isComplete, error in
            guard let self = self else { return }
            if error != nil {
                self.drop(client)
                return
            }
            if let data = data, !data.isEmpty, let text = String(data: data, encoding: .utf8) {
                client.lastActivity = Date()
                self.onMessage?(client, text)
            }
            if isComplete {
                self.receive(client)
            }
        }
    }

    private func drop(_ client: WsClient) {
        guard client.alive else { return }
        client.alive = false
        lock.lock()
        clients.removeAll { $0 === client }
        lock.unlock()
        client.conn.cancel()
        Log.info("WS", "连接断开 \(client.id) room=\(client.roomId ?? "-")")
    }

    private func count() -> Int {
        lock.lock()
        defer { lock.unlock() }
        return clients.count
    }

    /// 半死连接清扫：前端被系统杀掉时 TCP 可能不会立刻 FIN，靠这个兜底
    private func startSweeper() {
        sweeper?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 15, repeating: 15)
        timer.setEventHandler { [weak self] in
            guard let self = self else { return }
            let now = Date()
            self.lock.lock()
            let dead = self.clients.filter { now.timeIntervalSince($0.lastActivity) > Self.idleLimit }
            self.lock.unlock()
            for c in dead {
                self.drop(c)
            }
        }
        timer.resume()
        sweeper = timer
    }

    // MARK: - 发送

    private func send(_ client: WsClient, _ text: String) {
        guard client.alive, let data = text.data(using: .utf8) else { return }
        let meta = NWProtocolWebSocket.Metadata(opcode: .text)
        let ctx = NWConnection.ContentContext(identifier: "mj-text", metadata: [meta])
        client.conn.send(content: data, contentContext: ctx, isComplete: true,
                         completion: .contentProcessed { [weak self] error in
            if error != nil {
                self?.drop(client)
            }
        })
    }

    /// 回一条 JSON 给单个连接（bind 应答、pong 用）
    func reply(_ client: WsClient, _ text: String) {
        queue.async { [weak self] in
            self?.send(client, text)
        }
    }

    /// 广播一条文本给所有连接
    func broadcast(_ text: String) {
        queue.async { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            let list = self.clients
            self.lock.unlock()
            for c in list {
                self.send(c, text)
            }
        }
    }

    /// 轻量广播：只叫醒"某个房间"的前端去拉一次 /state
    ///
    /// <p>与安卓 LocalServer.broadcastRoomStateLite 同一形状：data 是空对象，
    /// 前端 lan-ws.js 收到 room-state 就 refreshIfCurrentRoom，不读 data 里的内容。
    func broadcastRoomState(_ roomId: String) {
        guard let data = try? JSONSerialization.data(withJSONObject: [
            "type": "room-state",
            "roomId": roomId,
            "data": [String: Any]()
        ]), let text = String(data: data, encoding: .utf8) else {
            return
        }
        broadcast(text)
    }
}
