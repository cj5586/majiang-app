//
//  LocalHTTPServer.swift
//  青岛麻将 · iOS
//
//  本机静态资源服务器。
//
//  为什么不用 file:// 加载：
//  1. index.html 里所有资源都是绝对路径（/css/base.css、/js/main.js），file:// 下
//     会被解析成磁盘根目录 /css/...，整页白屏；
//  2. fetch、WebSocket 在 file:// 下没有正常的同源来源，联机与轮询都跑不起来。
//
//  所以这里跟安卓壳保持一致：起来一个只监听 127.0.0.1 的 HTTP 服务，
//  页面从 http://127.0.0.1:<port>/index.html 加载。
//
//  和安卓 LocalServer 的差别：
//  - 安卓那份同时托管牌局 API（/api/**）和 WebSocket；iOS 这份目前只有静态资源，
//    /api/** 统一返回一句「牌局服务尚未接入」，让前端弹正常的错误提示而不是 JSON 解析失败；
//  - 多了一个 /__native/<method> 路由，专门给 WKWebView 补「同步调用原生」的能力，
//    详见 NativeBridge.swift 与 www/js/core/ios-bridge.js；
//  - 支持长连接（keep-alive）、ETag/Last-Modified 回 304、后缀区间 Range（bytes=-500），
//    首页一次要拉 60 多个资源，逐条重开 TCP + 全量重传太浪费。
//

import Foundation
import Network

final class LocalHTTPServer {

    static let shared = LocalHTTPServer()

    enum Failure: Error {
        case bindFailed
        case noWebRoot
    }

    /// 安卓那边固定的 8888；被占用时自动退到系统分配的端口
    private static let preferredPort: UInt16 = 8888
    /// 一条连接最多复用到第 64 个请求就主动关掉，避免长连接在后台无限挂着
    private static let maxRequestsPerConnection = 64
    /// 请求体上限：战绩长图是 canvas 720×N 的 PNG base64，30 局以上轻松过 2MB（iOS-B15），
    /// 给到 16MB；超过这个量已经不是「一张图」了，直接回 413，别让前端干等超时。
    private static let maxBodyBytes = 16 * 1024 * 1024

    private let queue = DispatchQueue(label: "com.majiang.http", qos: .userInitiated)
    private var listener: NWListener?
    private let root: URL

    /// 实际监听端口（0 表示还没起来）
    private(set) var port: UInt16 = 0

    /// 原生桥口令（iOS-B14）：起服务时现生成，由 WebViewController 在 documentStart 注入页面，
    /// 每个 /__native/ 请求必须带回来。同一台机器上的其它 App、Safari 里的网页都拿不到它。
    private(set) var nativeToken: String = ""

    /// 原生方法分发：方法名 + 参数数组 -> JSON 字符串（由 NativeBridge 注入）
    var nativeHandler: ((String, [Any]) -> String)?

    /// 牌局接口：/api/** 交给它（由 GameRuntime 注入；为空时回一句「尚未接入」）
    var apiRouter: ApiRouter?

    private init() {
        // www 以「蓝色文件夹引用」进 Bundle，所以是 Bundle/main.bundle/www
        if let url = Bundle.main.url(forResource: "www", withExtension: nil) {
            root = url
        } else {
            root = Bundle.main.bundleURL.appendingPathComponent("www", isDirectory: true)
        }
    }

    var baseURL: String { "http://127.0.0.1:\(port)" }
    var rootURL: URL { root }

    // MARK: - 启停

    func start() throws {
        // 口令在每次启动时重生成：进程活多久就有效多久，重启即换，不落盘
        nativeToken = Self.makeToken()
        try bind(port: Self.preferredPort)
    }

    /// 32 位十六进制随机串（SystemRandomNumberGenerator，够用且不用引入 CommonCrypto）
    private static func makeToken() -> String {
        var rng = SystemRandomNumberGenerator()
        var out = ""
        for _ in 0..<32 {
            out.append(Character(String(UInt8.random(in: 0...15, using: &rng), radix: 16)))
        }
        return out
    }

    func stop() {
        listener?.cancel()
        listener = nil
        port = 0
    }

    private final class BindState {
        var ready = false
        var failed = false
    }

    private func bind(port rawPort: UInt16) throws {
        let params = NWParameters.tcp
        params.allowLocalEndpointReuse = true
        params.includePeerToPeer = false

        // rawPort == 0 表示让系统分配空闲端口
        let nwPort: NWEndpoint.Port = rawPort == 0 ? .any : (NWEndpoint.Port(rawValue: rawPort) ?? .any)
        // 不设 requiredLocalEndpoint：NWListener 默认就听所有网卡的地址。
        // 单机只走 127.0.0.1；联机时房主必须让同一 Wi-Fi 下的加入者能打到 /api。
        // （安卓按 lanBind 在 127.0.0.1 / 0.0.0.0 之间切，切绑要重启服务、WebView 会掉；
        //   iOS 这边一直听全部网卡，省掉重启这一步。谁能动数据由 /api 的 token+ticket
        //   与 /__native 的 nativeToken 说了算，不是靠"别人连不上"来防）
        let l: NWListener
        if rawPort == 0 {
            l = try NWListener(using: params)
        } else {
            l = try NWListener(using: params, on: nwPort)
        }
        l.newConnectionHandler = { [weak self] conn in
            self?.accept(conn)
        }

        let state = BindState()
        let sem = DispatchSemaphore(value: 0)
        l.stateUpdateHandler = { st in
            switch st {
            case .ready:
                state.ready = true
                sem.signal()
            case .failed:
                state.failed = true
                sem.signal()
            default:
                break
            }
        }

        l.start(queue: queue)
        _ = sem.wait(timeout: .now() + 1.5)

        guard state.ready, !state.failed else {
            l.cancel()
            // 8888 被别的进程占了：让系统分配一个空闲端口，页面照样能跑
            if rawPort != 0 {
                try bind(port: 0)
                return
            }
            throw Failure.bindFailed
        }

        listener = l
        port = l.port?.rawValue ?? rawPort
        Log.info("HTTP", "本机服务启动：\(baseURL)，资源目录 \(root.path)")
    }

    // MARK: - 连接处理

    /// 一条连接上攒着的状态：还没解析完的字节、已经复用了多少个请求、空闲多久该收摊
    private final class ConnState {
        var buffer = Data()
        var requests = 0
        var closed = false
        /// 最后一次有动作（收到字节 / 发完响应）的时间，用来做空闲回收（iOS-B16）
        var lastActive = Date()
        /// 正有一条请求在处理（含分块发送中）—— 这时候绝不能按空闲把连接掐了
        var busy = false
        var idleWork: DispatchWorkItem?
    }

    /// 空闲多久主动关连接：与响应头里宣告的 `Keep-Alive: timeout=15` 对齐（iOS-B16）
    private static let idleTimeout: TimeInterval = 15

    private func accept(_ conn: NWConnection) {
        let state = ConnState()
        conn.start(queue: queue)
        armIdleTimer(conn, state)
        pump(conn, state)
    }

    /// 给这条连接挂一个「15 秒后如果一直没动静就关掉」的定时器。
    /// 浏览器会复用到用满 64 次才关，但要是玩家把 App 挂在前台不动，那些连接就白占着；
    /// 这里每次有动作都重新挂一次（旧的先撤掉），到点还闲着就 cancel。
    private func armIdleTimer(_ conn: NWConnection, _ state: ConnState) {
        state.idleWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            guard let self = self, !state.closed else { return }
            if state.busy {
                self.armIdleTimer(conn, state)   // 正在发东西，下一个 15 秒再说
                return
            }
            let idle = Date().timeIntervalSince(state.lastActive)
            if idle >= Self.idleTimeout {
                state.closed = true
                conn.cancel()
                return
            }
            self.armIdleTimer(conn, state)
        }
        state.idleWork = work
        queue.asyncAfter(deadline: .now() + Self.idleTimeout + 0.5, execute: work)
    }

    /// 收下一段字节；够了就解析，不够就继续收
    private func pump(_ conn: NWConnection, _ state: ConnState) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 512 * 1024) { [weak self] data, _, isComplete, error in
            guard let self = self else {
                conn.cancel()
                return
            }
            if let d = data, !d.isEmpty {
                state.buffer.append(d)
                state.lastActive = Date()
                self.armIdleTimer(conn, state)
            }
            if self.consumeOne(conn, state) { return }   // 已经分发出去，后续由响应回调接着走
            if error != nil || isComplete || state.buffer.count > Self.maxBodyBytes {
                state.closed = true
                conn.cancel()
                return
            }
            self.pump(conn, state)
        }
    }

    /// 缓冲区里有没有一个完整请求；有就解析并分发，返回 true
    private func consumeOne(_ conn: NWConnection, _ state: ConnState) -> Bool {
        guard let headRange = state.buffer.range(of: Data("\r\n\r\n".utf8)) else { return false }

        let headData = state.buffer[state.buffer.startIndex..<headRange.lowerBound]
        let headText = String(decoding: headData, as: UTF8.self)

        var headers: [String: String] = [:]
        let lines = headText.components(separatedBy: "\r\n")
        for (index, line) in lines.enumerated() where index > 0 {
            guard let colon = line.firstIndex(of: ":") else { continue }
            let key = line[line.startIndex..<colon].lowercased()
            var value = String(line[line.index(after: colon)...])
            if value.hasPrefix(" ") { value.removeFirst() }
            headers[key] = value
        }

        var contentLength = 0
        if let cl = headers["content-length"], let n = Int(cl) { contentLength = n }

        // iOS-B15：声明就超上限的，别等字节收完再断，直接 413 + 一句人能看懂的 JSON
        if contentLength > Self.maxBodyBytes {
            let over = Self.json(413, "Payload Too Large", "tooLarge",
                                 ["ok": false, "error": "tooLarge",
                                  "msg": "图片太大（\(contentLength / 1024 / 1024)MB），请减少局数后再保存"])
            return closeAfter(conn, state, over)
        }

        let bodyStart = state.buffer.distance(from: state.buffer.startIndex, to: headRange.upperBound)
        let available = state.buffer.count - bodyStart
        if available < contentLength { return false }

        // 有完整请求了：这条连接进入「忙」，空闲回收不要插手
        state.busy = true
        state.lastActive = Date()

        let body = state.buffer.subdata(in: bodyStart..<(bodyStart + contentLength))
        // 前面 consumed 个字节已经处理掉了，剩下的可能是下一个请求（keep-alive）
        state.buffer = Data(state.buffer.dropFirst(bodyStart + contentLength))

        let requestLine = lines.first ?? ""
        let parts = requestLine.components(separatedBy: " ")
        let method = parts.count > 0 ? parts[0].uppercased() : "GET"
        let target = parts.count > 1 ? parts[1] : "/"
        let clientWantsClose = (headers["connection"] ?? "").lowercased().contains("close")

        let reply = route(method: method, target: target, headers: headers, body: body,
                          keepAlive: !clientWantsClose)
        send(conn, reply, state)
        return true
    }

    /// 回一份 JSON 并把连接关掉（不再复用）：超限、鉴权失败这类异常都走这里
    private func closeAfter(_ conn: NWConnection, _ state: ConnState, _ reply: Reply) -> Bool {
        state.busy = false
        send(conn, reply, state)
        return true
    }

    /// 带 JSON 正文的短响应（鉴权失败、请求过大这类），前端能直接读 msg 弹出来
    private static func json(_ status: Int, _ reason: String, _ tag: String, _ obj: [String: Any]) -> Reply {
        let payload = (try? JSONSerialization.data(withJSONObject: obj, options: [])) ?? Data("{\"ok\":false}".utf8)
        return Reply(status: status, reason: reason,
                     contentType: "application/json; charset=utf-8",
                     body: payload,
                     extra: ["Cache-Control": "no-store", "X-MJ-Err": tag],
                     keepAlive: false)
    }

    private func route(method: String, target: String, headers: [String: String],
                       body: Data, keepAlive: Bool) -> Reply {
        var path = target
        if let q = path.firstIndex(of: "?") {
            path = String(path[path.startIndex..<q])
        }
        if let decoded = path.removingPercentEncoding {
            path = decoded
        }
        let headOnly = (method == "HEAD")

        // 0) 跨源放行（联机必需）：加入者的页面跑在他自己的 127.0.0.1 上，
        //    请求打到房主的 http://房主IP:端口，浏览器按跨源处理。
        //    POST + application/json 会先发一个 OPTIONS 预检，这里直接回 204。
        //    只放行 /api/**，静态资源与原生桥不在此列（桥另有 own origin + token 两道）。
        if path == "/api" || path.hasPrefix("/api/") {
            if method == "OPTIONS" {
                return Reply(status: 204, reason: "No Content",
                             contentType: "text/plain; charset=utf-8",
                             body: Data(), extra: corsHeaders(headers), keepAlive: keepAlive)
            }
        }

        // 1) 原生桥：前端同步 XHR 打到这里
        //
        // 安全校验（iOS-B14）：以前只认路径，同一台 iPhone 上任何 App、甚至 Safari 里一个网页，
        // POST 到 127.0.0.1:8888 就能让 App 写相册、弹分享面板。现在要过三道：
        //   ① Origin 只能是空（同源请求浏览器不带）或本机 baseURL；
        //   ② 必须带 X-MJ-Token，值等于启动时生成的 32 位串（页面由 documentStart 注入）；
        //   ③ 只接受 POST。
        if path.hasPrefix("/__native/") {
            guard method == "POST" else {
                return Self.json(403, "Forbidden", "GET", ["ok": false, "msg": "原生桥只接受 POST"])
            }
            if let origin = headers["origin"], !origin.isEmpty,
               origin != baseURL && origin != baseURL + "/" {
                Log.warn("BRIDGE", "拒绝跨源桥调用：Origin=\(origin)")
                return Self.json(403, "Forbidden", "origin", ["ok": false, "msg": "来源不允许"])
            }
            let token = headers["x-mj-token"] ?? ""
            if nativeToken.isEmpty || token != nativeToken {
                Log.warn("BRIDGE", "拒绝无口令的桥调用：\(path)")
                return Self.json(403, "Forbidden", "token", ["ok": false, "msg": "原生桥口令无效"])
            }
            let name = String(path.dropFirst("/__native/".count))
            let payload = nativeHandler?(name, Self.args(from: body)) ?? "{\"ok\":false,\"msg\":\"原生桥未就绪\"}"
            return Reply(status: 200, reason: "OK",
                         contentType: "text/plain; charset=utf-8",
                         body: Data(payload.utf8),
                         extra: ["Cache-Control": "no-store"],
                         keepAlive: keepAlive)
        }

        // 2) 规则 / 更新日志：设置里的两页只是读两份 markdown，不依赖牌局引擎，直接给
        if path == "/api/rules" || path == "/api/changelog" {
            let name = (path == "/api/rules") ? "RULES.md" : "CHANGELOG.md"
            if let text = try? String(contentsOf: root.appendingPathComponent(name), encoding: .utf8) {
                return Reply(status: 200, reason: "OK",
                             contentType: "text/plain; charset=utf-8",
                             body: Data(text.utf8),
                             extra: ["Cache-Control": "no-store"],
                             keepAlive: keepAlive)
            }
        }

        // 3) 导出运行日志（OO-i10）：安卓写「下载/麻将App」，iOS 没有公共下载目录，
        //    交给原生生成诊断包落到 App 的 Documents，顺手弹系统分享面板。
        //    这条会碰原生（写文件 + 弹面板），同样要口令（iOS-B14）；页面那边的 fetch
        //    由 ios-bridge.js 包过一层，同源请求会自动带上 X-MJ-Token。
        if path == "/api/log/export" {
            let token = headers["x-mj-token"] ?? ""
            if nativeToken.isEmpty || token != nativeToken {
                Log.warn("BRIDGE", "拒绝无口令的诊断导出")
                return Self.json(403, "Forbidden", "token", ["ok": false, "msg": "原生桥口令无效"])
            }
            let payload = nativeHandler?("exportDiagnostics", []) ?? "{\"ok\":false,\"msg\":\"原生桥未就绪\"}"
            return Reply(status: 200, reason: "OK",
                         contentType: "application/json; charset=utf-8",
                         body: Data(payload.utf8),
                         extra: ["Cache-Control": "no-store"],
                         keepAlive: keepAlive)
        }

        // 4) 牌局 API：房间 / 打牌 / 战绩 / 本机存档，全部交给 ApiRouter
        if path == "/api" || path.hasPrefix("/api/") {
            var extra = corsHeaders(headers)
            extra["Cache-Control"] = "no-store"
            if let router = apiRouter {
                let (payload, contentType) = router.handle(method, path,
                                                           Self.queryParams(target), body)
                return Reply(status: 200, reason: "OK",
                             contentType: contentType,
                             body: Data(payload.utf8),
                             extra: extra,
                             keepAlive: keepAlive)
            }
            let payload = "{\"success\":false,\"message\":\"iOS 版牌局服务尚未接入，详见 apple/README.md\"}"
            return Reply(status: 200, reason: "OK",
                         contentType: "application/json; charset=utf-8",
                         body: Data(payload.utf8),
                         extra: extra,
                         keepAlive: keepAlive)
        }

        // 5) 静态资源
        return serveFile(path: path, headers: headers, headOnly: headOnly, keepAlive: keepAlive)
    }

    // MARK: - 静态资源

    private func serveFile(path: String, headers: [String: String],
                           headOnly: Bool, keepAlive: Bool) -> Reply {
        var rel = path
        if rel.isEmpty || rel == "/" { rel = "/index.html" }
        if rel.contains("..") {
            return Self.text(403, "Forbidden", "403", keepAlive: keepAlive)
        }

        let fileURL = root.appendingPathComponent(String(rel.dropFirst()))
        let rootPath = root.standardizedFileURL.path
        guard fileURL.standardizedFileURL.path.hasPrefix(rootPath) else {
            return Self.text(403, "Forbidden", "403", keepAlive: keepAlive)
        }

        var isDir: ObjCBool = false
        guard FileManager.default.fileExists(atPath: fileURL.path, isDirectory: &isDir), !isDir.boolValue else {
            return Self.text(404, "Not Found", "404 \(rel)", keepAlive: keepAlive)
        }
        // 只取文件属性，不把内容读进内存：425 条语音 + 19 个视频里最长的几 MB，
        // 每次整份 Data(contentsOf:) 都会占一份常驻内存，加载首页时同时拉开几十条连接更明显。
        // 真正的内容在 send 里按 256KB 分块从 FileHandle 读出去（见 sendStream）。
        guard let attrs = try? FileManager.default.attributesOfItem(atPath: fileURL.path),
              let sizeNum = attrs[.size] as? NSNumber else {
            return Self.text(500, "Internal Server Error", "500", keepAlive: keepAlive)
        }
        let total = sizeNum.intValue
        let modified = attrs[.modificationDate] as? Date

        // 缓存校验：文件大小 + 修改时间拼成强校验器。
        // 页面用的是 ?v=xxxx 缓存串，同一版里 URL 不变，304 能把重传整份 js/css 省掉。
        let etag = "W/\"\(total)-\(Int((modified?.timeIntervalSince1970 ?? 0) * 1000))\""

        var extra: [String: String] = [
            "Accept-Ranges": "bytes",
            "Cache-Control": "no-cache",
            "ETag": etag
        ]
        if let modified = modified {
            extra["Last-Modified"] = Self.httpDate(modified)
        }
        extra["Content-Type"] = Self.mimeType(for: fileURL.pathExtension)

        // 304: 客户端带着上次的 ETag / 时间回来，内容没变就别再传一遍
        if let inm = headers["if-none-match"], inm == etag {
            return Reply(status: 304, reason: "Not Modified",
                         contentType: Self.mimeType(for: fileURL.pathExtension),
                         body: Data(), extra: extra, keepAlive: keepAlive)
        }
        if let ims = headers["if-modified-since"], let since = Self.parseHTTPDate(ims), let modified = modified,
           floor(modified.timeIntervalSince1970) <= floor(since.timeIntervalSince1970) {
            return Reply(status: 304, reason: "Not Modified",
                         contentType: Self.mimeType(for: fileURL.pathExtension),
                         body: Data(), extra: extra, keepAlive: keepAlive)
        }

        // 音频/视频会带 Range 请求，不支持的话 iOS 会拒绝播放
        var status = 200
        var reason = "OK"
        var offset = 0
        var length = total
        if let rangeHeader = headers["range"], rangeHeader.hasPrefix("bytes=") {
            let spec = String(rangeHeader.dropFirst("bytes=".count))
            if spec.contains(",") {
                // 多段区间：本机服务不做多段拼接，按 RFC 允许的做法忽略 Range、整份返回
            } else if let range = Self.parseRange(spec, total: total) {
                offset = range.lowerBound
                length = range.count
                status = 206
                reason = "Partial Content"
                extra["Content-Range"] = "bytes \(range.lowerBound)-\(range.upperBound - 1)/\(total)"
            } else {
                // 区间不合法：按 RFC 回 416，并且必须带 Content-Range: bytes */总长
                var head416 = extra
                head416["Content-Range"] = "bytes */\(total)"
                return Reply(status: 416, reason: "Range Not Satisfiable",
                             contentType: Self.mimeType(for: fileURL.pathExtension),
                             body: Data(), extra: head416, keepAlive: keepAlive)
            }
        }

        return Reply(status: status, reason: reason,
                     contentType: Self.mimeType(for: fileURL.pathExtension),
                     body: Data(), extra: extra, keepAlive: keepAlive, headOnly: headOnly,
                     stream: (url: fileURL, offset: offset, length: length))
    }

    /// 解析 bytes= 后面的那一段。
    ///
    /// <p>支持三种写法：`0-499`（指定区间）、`500-`（从 500 到末尾）、`-500`（取末尾 500 字节）。
    /// 多段（逗号分隔）不在本机服务里做，直接当没写 Range、整份返回 —— 这是 RFC 允许的。
    private static func parseRange(_ spec: String, total: Int) -> Range<Int>? {
        if spec.contains(",") { return nil }
        let pair = spec.components(separatedBy: "-")
        guard pair.count == 2, total > 0 else { return nil }
        let left = pair[0].trimmingCharacters(in: .whitespaces)
        let right = pair[1].trimmingCharacters(in: .whitespaces)

        if left.isEmpty {
            // bytes=-N：末尾 N 个字节
            guard let n = Int(right), n > 0 else { return nil }
            let start = max(0, total - n)
            return start..<total
        }
        guard let start = Int(left), start >= 0, start < total else { return nil }
        if right.isEmpty {
            return start..<total
        }
        guard let end = Int(right) else { return nil }
        let upper = min(end, total - 1)
        guard upper >= start else { return nil }
        return start..<(upper + 1)
    }

    // MARK: - 响应

    private struct Reply {
        var status: Int
        var reason: String
        var contentType: String
        var body: Data
        var extra: [String: String] = [:]
        var keepAlive: Bool = true
        var headOnly: Bool = false
        /// 大文件走流式：文件位置 + 起始偏移 + 本次要发的字节数（body 留空）
        var stream: (url: URL, offset: Int, length: Int)?

        var contentLength: Int { stream?.length ?? body.count }
    }

    private static func text(_ status: Int, _ reason: String, _ body: String, keepAlive: Bool) -> Reply {
        Reply(status: status, reason: reason,
              contentType: "text/plain; charset=utf-8",
              body: Data(body.utf8), extra: ["Cache-Control": "no-store"], keepAlive: keepAlive)
    }

    /// 每次从磁盘读多少：256KB 一档
    private static let chunkSize = 256 * 1024

    private func send(_ conn: NWConnection, _ reply: Reply, _ state: ConnState) {
        let reusable = reply.keepAlive
        var head = "HTTP/1.1 \(reply.status) \(reply.reason)\r\n"
        head += "Content-Type: \(reply.contentType)\r\n"
        head += "Content-Length: \(reply.contentLength)\r\n"
        head += "Connection: \(reusable ? "keep-alive" : "close")\r\n"
        if reusable { head += "Keep-Alive: timeout=15, max=\(Self.maxRequestsPerConnection)\r\n" }
        for (key, value) in reply.extra {
            if key == "Content-Type" { continue }   // 上面已经写过，别重复
            head += "\(key): \(value)\r\n"
        }
        head += "\r\n"

        let headData = Data(head.utf8)
        // 304 与 HEAD 都不带 body
        let noBody = reply.headOnly || reply.status == 304 || reply.contentLength == 0
        guard !noBody, let stream = reply.stream else {
            var payload = headData
            if !noBody { payload.append(reply.body) }
            conn.send(content: payload, completion: .contentProcessed { [weak self] _ in
                self?.afterSend(conn, state, reusable: reusable)
            })
            return
        }

        // 先单独发响应头，再把文件分块推出去（头很小，多一次 send 换内存不驻留，值）
        conn.send(content: headData, completion: .contentProcessed { [weak self] error in
            guard let self = self, error == nil else {
                conn.cancel()
                return
            }
            self.sendStream(conn, state, stream, reusable: reusable)
        })
    }

    private func sendStream(_ conn: NWConnection, _ state: ConnState,
                            _ stream: (url: URL, offset: Int, length: Int), reusable: Bool) {
        guard let handle = try? FileHandle(forReadingFrom: stream.url) else {
            conn.cancel()
            return
        }
        do {
            try handle.seek(toOffset: UInt64(stream.offset))
        } catch {
            try? handle.close()
            conn.cancel()
            return
        }

        var remaining = stream.length
        func nextChunk() {
            guard remaining > 0 else {
                try? handle.close()
                self.afterSend(conn, state, reusable: reusable)
                return
            }
            let want = min(remaining, Self.chunkSize)
            let chunk = (try? handle.read(upToCount: want)) ?? nil
            guard let data = chunk, !data.isEmpty else {
                // 读到一半文件被换掉/损坏：断开，客户端会当成传输中断重试
                try? handle.close()
                conn.cancel()
                return
            }
            remaining -= data.count
            conn.send(content: data, completion: .contentProcessed { _ in nextChunk() })
        }
        nextChunk()
    }

    /// 一份响应发完之后的统一收尾：计数、决定是否复用这条连接、接着处理下一个请求
    private func afterSend(_ conn: NWConnection, _ state: ConnState, reusable: Bool) {
        state.requests += 1
        // 这一轮的手已经打完：退出「忙」，把空闲计时从此刻重新开始（iOS-B16）
        state.busy = false
        state.lastActive = Date()
        armIdleTimer(conn, state)
        guard reusable, !state.closed, state.requests < Self.maxRequestsPerConnection else {
            state.closed = true
            conn.cancel()
            return
        }
        // 缓冲区里可能已经躺着下一个请求（浏览器会流水线式地连发），先就地处理
        if consumeOne(conn, state) { return }
        pump(conn, state)
    }

    // MARK: - 工具

    /// 解析桥请求体：{"args":[a,b,c]}
    private static func args(from body: Data) -> [Any] {
        guard !body.isEmpty,
              let obj = try? JSONSerialization.jsonObject(with: body) as? [String: Any],
              let list = obj["args"] as? [Any] else {
            return []
        }
        return list
    }

    /// /api 的跨源响应头：加入者从 127.0.0.1 打房主的 IP，浏览器按跨源处理
    ///
    /// <p>回显对方 Origin（不用 `*`）：真机联机时房主可能同时被几台设备打，
    /// 回显更贴近浏览器预期，也不会把响应错配给别的来源。
    private func corsHeaders(_ headers: [String: String]) -> [String: String] {
        let origin = headers["origin"].flatMap { $0.isEmpty ? nil : $0 } ?? "*"
        return [
            "Access-Control-Allow-Origin": origin,
            "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
            "Access-Control-Allow-Headers": "Content-Type",
            "Access-Control-Max-Age": "600",
            "Vary": "Origin"
        ]
    }

    /// 解析查询串：token=…&since=…，值要 percent-decode（房号 / 昵称里可能有中文与空格）
    static func queryParams(_ target: String) -> [String: String] {
        guard let mark = target.firstIndex(of: "?") else { return [:] }
        var out: [String: String] = [:]
        for pair in target[target.index(after: mark)...].split(separator: "&") {
            let parts = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
            guard let key = String(parts[0]).removingPercentEncoding else { continue }
            let raw = parts.count > 1 ? String(parts[1]) : ""
            out[key] = raw.removingPercentEncoding ?? raw
        }
        return out
    }

    private static let httpDateFormatter: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "GMT")
        f.dateFormat = "EEE, dd MMM yyyy HH:mm:ss 'GMT'"
        return f
    }()

    private static func httpDate(_ date: Date) -> String {
        httpDateFormatter.string(from: date)
    }

    private static func parseHTTPDate(_ text: String) -> Date? {
        httpDateFormatter.date(from: text)
    }

    private static func mimeType(for ext: String) -> String {
        switch ext.lowercased() {
        case "html", "htm": return "text/html; charset=utf-8"
        case "css": return "text/css; charset=utf-8"
        case "js", "mjs": return "application/javascript; charset=utf-8"
        case "json": return "application/json; charset=utf-8"
        case "md", "txt": return "text/plain; charset=utf-8"
        case "png": return "image/png"
        case "jpg", "jpeg": return "image/jpeg"
        case "gif": return "image/gif"
        case "webp": return "image/webp"
        case "svg": return "image/svg+xml"
        case "ico": return "image/x-icon"
        case "mp3": return "audio/mpeg"
        case "m4a", "aac": return "audio/mp4"
        case "ogg": return "audio/ogg"
        case "wav": return "audio/wav"
        case "mp4", "m4v": return "video/mp4"
        case "webm": return "video/webm"
        case "woff": return "font/woff"
        case "woff2": return "font/woff2"
        case "ttf": return "font/ttf"
        default: return "application/octet-stream"
        }
    }
}
