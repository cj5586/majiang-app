//
//  DeviceIdentity.swift
//  青岛麻将 · iOS
//
//  设备身份：一台手机一个终身不变的 token，规则与安卓 DeviceIdentity 一致：
//      IP 四段各转 2 位十六进制（8 位） + 毫秒时间戳的 36 进制 + 6 位随机十六进制
//      例：192.168.1.53 → c0a80135 + m2k9x1ab + 4f7c2d
//
//  安卓存在 filesDir/device-id.json，随云备份走；
//  iOS 存 UserDefaults（随 iCloud 备份），只有第一次生成，之后绝不再算。
//

import Foundation

final class DeviceIdentity {

    static let shared = DeviceIdentity()

    private let tokenKey = "majiang.device-token"
    private let createdKey = "majiang.device-created-at"
    private let defaults = UserDefaults.standard

    private(set) var token: String
    private(set) var createdAt: Int64

    private init() {
        if let saved = defaults.string(forKey: tokenKey), !saved.isEmpty {
            token = saved
            createdAt = Int64(defaults.double(forKey: createdKey))
            return
        }
        let now = Int64(Date().timeIntervalSince1970 * 1000)
        token = DeviceIdentity.makeToken(ip: LanScanner.localIP(), at: now)
        createdAt = now
        defaults.set(token, forKey: tokenKey)
        defaults.set(Double(now), forKey: createdKey)
        Log.info("ID", "生成设备 token：\(token)")
    }

    /// 与安卓 getDeviceToken() 返回结构一致：{deviceToken, ip, createdAt}
    var json: String {
        let ip = LanScanner.localIP() ?? "127.0.0.1"
        return "{\"deviceToken\":\"\(token)\",\"ip\":\"\(ip)\",\"createdAt\":\(createdAt)}"
    }

    // MARK: - 生成

    private static func makeToken(ip: String?, at millis: Int64) -> String {
        let address = ip ?? "0.0.0.0"
        var hex = ""
        for part in address.split(separator: ".").prefix(4) {
            let value = max(0, min(255, Int(part) ?? 0))
            hex += String(format: "%02x", value)
        }
        return hex + base36(millis) + randomHex(6)
    }

    private static func base36(_ value: Int64) -> String {
        let alphabet = Array("0123456789abcdefghijklmnopqrstuvwxyz")
        var remain = max(0, value)
        if remain == 0 { return "0" }
        var out = ""
        while remain > 0 {
            out = String(alphabet[Int(remain % 36)]) + out
            remain /= 36
        }
        return out
    }

    private static func randomHex(_ length: Int) -> String {
        var out = ""
        for _ in 0..<length {
            out += String(format: "%x", Int.random(in: 0...15))
        }
        return out
    }
}
