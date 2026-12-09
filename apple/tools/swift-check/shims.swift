//
//  shims.swift
//  青岛麻将 · iOS · Linux 类型检查用的「苹果框架替身」
//
//  这台开发机没有 macOS / Xcode，但 WSL 里有官方 Swift 工具链。
//  引擎层、房间层、接口层基本只依赖 Foundation，可以在 Linux 上真编一遍、
//  把类型错误先抓出来。只有四处用到了苹果独有框架：
//  · SecureJsonFile —— CryptoKit + Security（Keychain 里存 HMAC 密钥）
//  · WsServer       —— Network.framework
//  · LanBroadcaster —— Darwin（POSIX socket / SO_BROADCAST）
//  · LocalHTTPServer—— Network.framework
//  这四个文件在真机上、在 macOS CI 上照原样编；只是在 Linux 检查时换成下面这四个
//  「同名同签名、行为退化」的替身，好让 Room / ApiRouter / GameService 这些真正
//  复杂的逻辑照样被类型检查覆盖。
//
//  ⚠️ 这些文件只给 apple/tools/typecheck-domain.sh 用，不进 Xcode 工程、不随包发布。
//

import Foundation

// MARK: - SecureJsonFile 替身（不签名、不加密，只保留文件读写）

final class SecureJsonFile {

    private let url: URL
    private let bakURL: URL
    private let lock = NSRecursiveLock()

    private(set) var isTampered = false
    private(set) var lastSaveFailure: String?

    init(directory: URL, name: String) {
        url = directory.appendingPathComponent(name)
        bakURL = directory.appendingPathComponent(name + ".bak")
    }

    func load() -> String? {
        guard let data = try? Data(contentsOf: url),
              let text = String(data: data, encoding: .utf8) else {
            return nil
        }
        // 替身不认签名头，整份当正文
        return text
    }

    func save(_ json: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if FileManager.default.fileExists(atPath: url.path) {
            try? FileManager.default.removeItem(at: bakURL)
            try? FileManager.default.copyItem(at: url, to: bakURL)
        }
        do {
            try json.write(to: url, atomically: true, encoding: .utf8)
            return true
        } catch {
            lastSaveFailure = error.localizedDescription
            return false
        }
    }

    func noteSaveFailure(_ text: String) {
        lastSaveFailure = text
    }
}

// MARK: - WsServer 替身（不监听端口，广播就是空操作）

final class WsClient {

    var roomId: String?
    var token: String?
    var alive = true
}

final class WsServer {

    static let shared = WsServer()

    var onMessage: ((WsClient, String) -> Void)?
    private(set) var port: UInt16 = 0

    private init() {}

    var running: Bool { port != 0 }

    @discardableResult
    func start(basePort: UInt16) -> UInt16 {
        port = basePort
        return port
    }

    func stop() {
        port = 0
    }

    func reply(_ client: WsClient, _ text: String) {}

    func broadcast(_ text: String) {}

    func broadcastRoomState(_ roomId: String) {}
}

// MARK: - LanBroadcaster 替身（不发 UDP）

final class LanBroadcaster {

    static let udpPort: UInt16 = 8890

    private(set) var httpPort: UInt16 = 0
    private(set) var wsPort: UInt16 = 0
    private(set) var lanIP: String = ""

    var running: Bool { false }

    @discardableResult
    func start(roomId: String, httpPort: UInt16, wsPort: UInt16) -> Bool {
        self.httpPort = httpPort
        self.wsPort = wsPort
        return false
    }

    func updateRoomId(_ id: String) {}

    func stop() {}
}

// MARK: - LanScanner 替身（BSD socket 里的 sa_len / sin_len 只有达尔文有）

enum LanScanner {

    struct Room {
        var ip = ""
        var port = 8888
        var wsPort = 8889
        var roomId = ""
        var ts: Int64 = 0
    }

    static let udpPort: UInt16 = 8890
    static let staleAfterMs: Double = 10_000

    static func localIP() -> String? { nil }

    static func scanJSON(scanMs: Int) -> String { "[]" }

    static func scan(ms rawMs: Int) -> [[String: Any]] { [] }

    static func parse(_ message: String) -> Room? { nil }
}

// MARK: - LocalHTTPServer 替身（不起服务）

final class LocalHTTPServer {

    static let shared = LocalHTTPServer()

    private(set) var port: UInt16 = 8888
    private(set) var nativeToken: String = ""
    var nativeHandler: ((String, [Any]) -> String)?
    var apiRouter: ApiRouter?

    private init() {}

    var baseURL: String { "http://127.0.0.1:\(port)" }
    var rootURL: URL { URL(fileURLWithPath: NSTemporaryDirectory()) }

    func start() throws {}
}
