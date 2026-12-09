//
//  Ai.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.Ai（81 行）。
//  电脑玩家的门面：只负责「这一手轮到谁、该用哪一档策略」。
//
//  具体的规则取舍按难度拆开：LowAiStrategy 新手陪练会犯低级错误、MidAiStrategy 牌效 + 258 将 + 下家防守、
//  HighAiStrategy 读牌河、算真进张、拆死搭子、防庄家。三档共用的扭花 / 扭牌 / 杠 / 扣听流程在 BaseAiStrategy。
//

import Foundation

enum Ai {

    private static let low: AiStrategy = LowAiStrategy()
    private static let mid: AiStrategy = MidAiStrategy()
    private static let high: AiStrategy = HighAiStrategy()

    /// 电脑为某一座位做一次决策
    /// - Returns: 要执行的动作；没有可做的操作时返回「过」
    static func decide(_ game: Game, _ seat: Int) -> Action? {
        let opts = game.currentOptions(seat)
        if opts.isEmpty {
            return Action.of(.pass)
        }
        // 庄家摇骰定混：AI 直接摇，不用玩家点
        if opts.contains(.rollHun) {
            return Action.of(.rollHun)
        }
        let context = AiContext.of(game, seat, opts)
        let strategy = strategyOf(context.level)
        if opts.contains(.hu) {
            // 高级在「大幅领先 + 小牌 + 早巡」时可能让牌等自摸，其余情况照胡
            if strategy.shouldYieldWin(context) {
                return Action.of(.pass)
            }
            return Action.of(.hu)
        }
        if game.phase == .turn && seat == game.currentSeat {
            return strategy.decideTurn(context)
        }
        return strategy.decideResponse(context)
    }

    /// 按难度档位取对应的出牌策略实现
    private static func strategyOf(_ level: Int) -> AiStrategy {
        if level == AiContext.levelLow {
            return low
        }
        if level == AiContext.levelHigh {
            return high
        }
        return mid
    }
}
