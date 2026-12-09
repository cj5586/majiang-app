//
//  LedgerKey.swift
//  青岛麻将 · iOS · 本机账本主键
//
//  对应安卓 com.majiang.app.majiang.wallet.LedgerKey（对应 BUG-056 / O-31）。
//  真人的分按「设备 token」记账，昵称只做显示。
//
//  键前缀：
//  · d: + 设备 token —— 正常路径；
//  · n: + 昵称 —— 拿不到 token 时的退路（单元测试里的假玩家）；
//  · s: + 科目 —— 账本用来吸差额的公共科目（例如「托管差额」）；
//  · 没有前缀的键是升级前按昵称记的老账，读出时直接丢弃。
//

import Foundation

enum LedgerKey {

    /// 设备 token 前缀
    private static let devicePrefix = "d:"
    /// 昵称退路前缀
    private static let namePrefix = "n:"
    /// 系统科目前缀：不是玩家，是账本用来吸差额的公共科目
    private static let systemPrefix = "s:"
    /// 昵称上限（与安卓 WalletStore.NAME_MAX 一致，账本按这个长度截）
    static let nameMax = 8
    /// 空名字的兜底名
    static let fallbackName = "玩家"

    /// 昵称清洗：去空白、最多 8 个字、空名字给兜底名
    static func cleanName(_ raw: String?) -> String {
        let name = (raw ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if name.isEmpty {
            return fallbackName
        }
        return name.count > nameMax ? String(name.prefix(nameMax)) : name
    }

    /// 设备 token → 账本键；token 为空时返回 nil
    static func ofDevice(_ token: String?) -> String? {
        let trimmed = (token ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : devicePrefix + trimmed
    }

    /// 昵称 → 账本键（只在没有设备 token 时用）
    static func ofName(_ rawName: String?) -> String {
        return namePrefix + cleanName(rawName)
    }

    /// 有 token 用 token，没有就退回昵称
    static func of(_ token: String?, _ rawName: String?) -> String {
        return ofDevice(token) ?? ofName(rawName)
    }

    /// 是不是升级前按昵称记的老账（没有任何前缀）
    static func isLegacy(_ key: String?) -> Bool {
        guard let key = key else { return false }
        return !key.hasPrefix(devicePrefix) && !key.hasPrefix(namePrefix) && !key.hasPrefix(systemPrefix)
    }

    /// 系统科目 → 账本键（不是玩家，用来吸差额，保证账本整体平）
    static func ofSystem(_ code: String) -> String {
        return systemPrefix + code
    }
}
