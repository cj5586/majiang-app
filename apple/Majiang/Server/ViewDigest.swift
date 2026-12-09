//
//  ViewDigest.swift
//  青岛麻将 · iOS · 状态帧版本号
//
//  对应安卓 com.majiang.app.majiang.room.ViewDigest（O-01）。
//  给一帧房间状态算一个整数版本号：内容一样号码就一样，内容一变号码必变。
//  不做「改动计数器」——牌局里改状态的地方太多，漏一处客户端就永远停在旧画面上。
//  安卓那边是 Java int，溢出是静默回绕；Swift 的 Int 一旦溢出直接 trap，
//  所以这里一律用 &* / &+ 这类回绕运算符，语义与 Java 对齐（不 crash）。
//

import Foundation

enum ViewDigest {

    /// 读秒字段名：它每秒都在变，不参与指纹
    private static let countdownKey = "remainingSeconds"

    /// 算一帧状态的版本号（32 位）
    static func of(_ view: [String: Any]) -> Int {
        return mix(17, view)
    }

    private static func mix(_ seed: Int, _ value: Any?) -> Int {
        guard let value = value else {
            return seed &* 31 &+ 7
        }
        if let dict = value as? [String: Any] {
            var out = seed &* 31 &+ dict.count
            for (key, item) in dict {
                if key == countdownKey {
                    continue
                }
                out = mix(out, key)
                out = mix(out, item)
            }
            return out
        }
        // 保序数组与无序字典统一按「元素个数 + 逐项混入」处理，够用且稳定
        if let list = value as? [Any] {
            var out = seed &* 31 &+ list.count
            for item in list {
                out = mix(out, item)
            }
            return out
        }
        if let flag = value as? Bool {
            return seed &* 31 &+ (flag ? 1231 : 1237)
        }
        if let number = value as? NSNumber {
            return seed &* 31 &+ number.hashValue
        }
        return seed &* 31 &+ String(describing: value).hashValue
    }
}
