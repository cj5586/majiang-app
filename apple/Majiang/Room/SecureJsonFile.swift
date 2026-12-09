//
//  SecureJsonFile.swift
//  青岛麻将 · iOS · 带签名的本机存档
//
//  对应安卓 com.majiang.app.security.SecureJsonFile 的 iOS 精简版（原版 400 多行，
//  安卓那套防的是「金手指改文件」，iOS 这边只保留同一套口径的核心三条）：
//   1. 存档 = 一行签名 + 正文，签名用 Keychain 里的一把私钥做 HMAC-SHA256；
//   2. 每次写之前先把当前合法的旧版本另存一份 .bak，签名对不上就回滚到上一版；
//   3. 查出签名不对时记一个 tampered 标记，设置页可以据此提示「数据异常」。
//  与安卓版的差别：不做多密钥历史认读（iOS 只有一套 Keychain 私钥，不存在升级换钥），
//  也不做文件锁 —— 调用方（ScoreArchive）自己串行化。
//

import Foundation
import CryptoKit
import Security

final class SecureJsonFile {

    /// 文件头：版本号，换格式时改这里，老格式一律当「认不出」处理
    private static let magic = "MJ1"
    /// Keychain 里那把私钥的标识
    private static let keyService = "com.majiang.app.score-archive"
    private static let keyAccount = "archive-hmac"

    private let url: URL
    private let bakURL: URL
    private let lock = NSRecursiveLock()

    /// 这次进程里有没有查出存档被改过
    private(set) var isTampered = false
    /// 上一次写失败的原因（写给 RunLog 看）
    private(set) var lastSaveFailure: String?

    init(directory: URL, name: String) {
        self.url = directory.appendingPathComponent(name)
        self.bakURL = directory.appendingPathComponent(name + ".bak")
    }

    /// 读出正文；签名不对就回滚到 .bak，两份都不对给 nil
    func load() -> String? {
        lock.lock()
        defer { lock.unlock() }
        if let body = verifiedBody(at: url) {
            return body
        }
        let primaryExists = FileManager.default.fileExists(atPath: url.path)
        if primaryExists {
            isTampered = true
        }
        if let body = verifiedBody(at: bakURL) {
            // 主文件被改过：认上一版，并把上一版写回主文件，免得每次都走回滚
            if primaryExists {
                _ = write(body, to: url)
            }
            return body
        }
        return nil
    }

    /// 整份覆盖写。内容与磁盘上一致时直接跳过，不白写盘
    @discardableResult
    func save(_ json: String) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if verifiedBody(at: url) == json {
            return true
        }
        // 先把当前合法的那一版存成 .bak（只有验得过的才配当「上一版」）
        if let old = verifiedBody(at: url) {
            _ = write(old, to: bakURL)
        }
        if write(json, to: url) {
            lastSaveFailure = nil
            return true
        }
        return false
    }

    /// 记一句写失败的原因（只留最后一次，导出诊断时一起带走）
    func noteSaveFailure(_ text: String) {
        lock.lock()
        defer { lock.unlock() }
        lastSaveFailure = text
    }

    // MARK: - 读写与签名

    private func verifiedBody(at fileURL: URL) -> String? {
        guard let data = try? Data(contentsOf: fileURL),
              let text = String(data: data, encoding: .utf8) else {
            return nil
        }
        guard let newline = text.firstIndex(of: "\n") else {
            return nil
        }
        let header = String(text[text.startIndex..<newline])
        let body = String(text[text.index(after: newline)...])
        let parts = header.split(separator: "|", omittingEmptySubsequences: false)
        guard parts.count == 2, parts[0] == Self.magic else {
            return nil
        }
        let signature = String(parts[1])
        guard signature == Self.sign(body) else {
            return nil
        }
        return body
    }

    private func write(_ json: String, to fileURL: URL) -> Bool {
        let text = Self.magic + "|" + Self.sign(json) + "\n" + json
        guard let data = text.data(using: .utf8) else {
            return false
        }
        do {
            try data.write(to: fileURL, options: .atomic)
            return true
        } catch {
            lastSaveFailure = "存档写入失败：\(error.localizedDescription)"
            return false
        }
    }

    private static func sign(_ json: String) -> String {
        let key = archiveKey()
        let code = HMAC<SHA256>.authenticationCode(for: Data(json.utf8), using: key)
        return code.map { String(format: "%02x", $0) }.joined()
    }

    /// 取（或首次生成）存档签名用的私钥：32 字节随机数，存在 Keychain 里，卸了 App 才消失
    private static func archiveKey() -> SymmetricKey {
        if let existing = readKeychainKey() {
            return SymmetricKey(data: existing)
        }
        var bytes = [UInt8](repeating: 0, count: 32)
        _ = SecRandomCopyBytes(kSecRandomDefault, bytes.count, &bytes)
        let key = Data(bytes)
        writeKeychainKey(key)
        return SymmetricKey(data: key)
    }

    private static func readKeychainKey() -> Data? {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keyService,
            kSecAttrAccount as String: keyAccount,
            kSecReturnData as String: true,
            kSecMatchLimit as String: kSecMatchLimitOne
        ]
        var item: CFTypeRef?
        let status = SecItemCopyMatching(query as CFDictionary, &item)
        guard status == errSecSuccess, let data = item as? Data else {
            return nil
        }
        return data
    }

    private static func writeKeychainKey(_ data: Data) {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: keyService,
            kSecAttrAccount as String: keyAccount
        ]
        SecItemDelete(query as CFDictionary)
        var add = query
        add[kSecValueData as String] = data
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        SecItemAdd(add as CFDictionary, nil)
    }
}
