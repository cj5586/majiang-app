//
//  Action.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.Action（84 行，Lombok 的 getter/setter 在 Swift 里直接是 var）。
//  一个「玩家操作」的值对象：出牌 / 吃 / 碰 / 杠 / 胡 / 过 / 扭花 / 扣听 / 摇骰定混。
//
//  为什么是 class 不是 struct：Java 里 Action 是对象，流程里会就地改它（例如超时自动执行时
//  action.setAuto(true)），用 struct 传进函数改的是副本，调用方看不到。引擎里的状态对象一律 class。
//
//  注意 tileCode 的默认值：Java 里 int 默认 0，业务侧用 `getTileCode() > 0` 判断「有没有带牌面编码」
//  （见 TurnFlow.java:170）。Swift 这边同样默认 0，判定条件不要改成 != 0。
//

import Foundation

final class Action {

    enum Kind: String {
        /// 出牌
        case discard = "DISCARD"
        /// 吃
        case chi = "CHI"
        /// 碰
        case peng = "PENG"
        /// 直杠（明杠）
        case gang = "GANG"
        /// 暗杠
        case anGang = "AN_GANG"
        /// 续杠（补杠）
        case buGang = "BU_GANG"
        /// 胡
        case hu = "HU"
        /// 过
        case pass = "PASS"
        /// 扭花
        case niuHua = "NIU_HUA"
        /// 扭牌：东南西北四张（从牌尾补一张）
        case niuWind = "NIU_WIND"
        /// 扭牌：幺鸡 + 东 + 南
        case niuJiDongNan = "NIU_JI_DONG_NAN"
        /// 扭牌：中发白
        case niuZfb = "NIU_ZFB"
        /// 续扭：本局已出过牌，但手里又摸到了之前扭出去的那组牌里的牌
        case niuMore = "NIU_MORE"
        /// 扣听
        case ting = "TING"
        /// 庄家摇骰定混（发完牌后进行）
        case rollHun = "ROLL_HUN"
    }

    var type: Kind
    var tileId = 0
    var tileCode = 0
    var chiIndex = 0
    /// 超时自动执行
    var auto = false

    init(_ type: Kind) {
        self.type = type
    }

    static func discard(_ tileId: Int) -> Action {
        let action = Action(.discard)
        action.tileId = tileId
        return action
    }

    static func of(_ type: Kind) -> Action {
        return Action(type)
    }

    static func code(_ type: Kind, _ code: Int) -> Action {
        let action = Action(type)
        action.tileCode = code
        return action
    }

    static func chi(_ chiIndex: Int) -> Action {
        let action = Action(.chi)
        action.chiIndex = chiIndex
        return action
    }
}

extension Action: CustomStringConvertible {
    var description: String {
        var text = type.rawValue
        if type == .discard {
            text += "#\(tileId)"
        }
        // 与 Java 一致：tileCode >= 0 才拼，默认 0 也会拼出 "/0"（只在日志里出现，别当判据）
        if tileCode >= 0 {
            text += "/\(tileCode)"
        }
        return text
    }
}
