//
//  AiStrategy.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.AiStrategy（40 行）。
//  一档电脑难度的完整决策入口：轮到自己的出牌、别人打牌后的响应、以及「能胡要不要让」。
//
//  三档共用的「先扭花 / 再扭牌 / 杠 / 扣听 / 出牌」流程在 BaseAiStrategy。
//

import Foundation

protocol AiStrategy {

    /// 轮到自己出牌时的决策
    func decideTurn(_ c: AiContext) -> Action

    /// 别人打出牌后的响应（吃 / 碰 / 杠 / 过）
    func decideResponse(_ c: AiContext) -> Action

    /// 能胡的这张牌要不要主动让掉。
    /// 默认「能胡必胡」；只有高级在「大幅领先 + 小牌 + 早巡 + 不是庄家点炮」时才可能让。
    func shouldYieldWin(_ c: AiContext) -> Bool
}

extension AiStrategy {
    func shouldYieldWin(_ c: AiContext) -> Bool {
        return false
    }
}
