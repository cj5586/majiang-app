//
//  AiTuning.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.AiTuning（214 行）。
//  三档电脑的强度参数表：所有跟「强弱手感」有关的数字都收在这一个文件里，策略只读常量。
//
//  出牌评分的量纲（BaseAiStrategy.chooseDiscard）：
//    score = 向听 × 1000 − 进张 × ukeireWeight − 保留价值 + 危险度 × guard
//  所以「1 向听 = 1000」，一张满危险（4）的牌在 guard = 26 时要扣 104 分 —— 相当于 0.1 向听。
//  历史上 guard 一度给到 26，高级电脑把智力全花在躲炮上，实测「中→高」毫无优势（BUG-085）。
//
//  调参约束：
//  · 三档必须单调 —— 低级 < 中级 < 高级；
//  · 只动这里的数，不动规则（番型分值、258 / 平度 8 的判定顺序照旧）；
//  · 低级的「新手错误」是产品定位，不参与调参。
//

import Foundation

enum AiTuning {

    // MARK: 出牌评分 —— 进张权重

    /// 中级：一张进张值多少分（牌效为主）
    static let midUkeireWeight = 4
    /// 高级：真进张更可信，权重略高
    static let highUkeireWeight = 9

    // MARK: 出牌评分 —— 防守权重 guard

    /// 中级：手牌三向听以外才防
    static let midGuardFar = 8
    /// 中级：两向听时轻防
    static let midGuardMid = 4
    /// 高级：手牌还远（≥2 向听）时的防守权重（BUG-085 从 26 收到 14）
    static let highGuardFar = 14
    /// 高级：已经一向听 / 听牌时的防守权重（和牌优先）
    static let highGuardNear = 5
    /// 高级领先时 guard 放大 4/3
    static let highGuardLeadNum = 4
    static let highGuardLeadDen = 3
    /// 高级垫底时 guard 收到 2/3
    static let highGuardLastNum = 2
    static let highGuardLastDen = 3
    /// 牌墙剩这么多张起，海底捞优先，防守砍半
    static let highWallEnd = 6

    // MARK: 高分路线 —— 止损巡目与进张止损

    /// 中级：高分路线最多走到的巡目
    static let midRouteGiveUpTurn = 8
    /// 高级：常态止损巡目（BUG-085 从 11 收到 9）
    static let highRouteGiveUpTurn = 9
    /// 高级领先：更早收手做标准型
    static let highRouteGiveUpTurnLead = 7
    /// 高级垫底：也只多给一巡
    static let highRouteGiveUpTurnLast = 10
    /// 进张止损：标准型已到一向听（或更好）时，不再为了大牌拆手牌
    static let highRouteGiveUpShanten = 1
    /// 七对 / 十三幺 / 十三不靠 这些「必须门清」的路线，只在前这么多巡守
    static let highClosedRouteTurns = 6

    // MARK: 高分路线 —— 阈值

    /// 中级：走清一色 / 混一色时允许的异色张数
    static let midSuitMaxOff = 3
    /// 高级：异色张数放宽到 5（A/B 过 4，走大牌成功率补不回拆手损失）
    static let highSuitMaxOff = 5
    /// 中级：十三幺 / 十三不靠 的起手距离门槛
    static let midOrphanMaxDist = 2
    static let midUnrelatedMaxDist = 1
    /// 高级：放宽到 3 / 2
    static let highOrphanMaxDist = 3
    static let highUnrelatedMaxDist = 2
    /// 中级：有这么多对子、且七对向听够近才走七对
    static let midSevenPairsMinPairs = 4
    static let midSevenPairsMaxDist = 2
    /// 高级：三对、三向听就敢往七对拐
    static let highSevenPairsMinPairs = 3
    static let highSevenPairsMaxDist = 3

    // MARK: 杠

    /// 高级：中张补杠「缓一缓」的向听线（与中级对齐）
    static let highBugangMaxShanten = 1

    // MARK: 让牌

    /// 高级是否启用让牌：让牌本身是负期望，默认关掉，留着开关做 A/B
    static let highYieldWin = false

    // MARK: 工具

    /// 高级的路线止损巡目：按分数局势分三档
    static func highRouteGiveUpTurn(_ c: AiContext) -> Int {
        if !c.hasScoreSpread() {
            return highRouteGiveUpTurn
        }
        if c.rank() == 0 {
            return highRouteGiveUpTurnLead
        }
        if c.rank() >= 2 {
            return highRouteGiveUpTurnLast
        }
        return highRouteGiveUpTurn
    }
}
