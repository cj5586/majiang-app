//
//  MidAiStrategy.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.MidAiStrategy（68 行）。
//  中级电脑：会算牌效、记得 258 将，也会看下家。目标强度：和玩家大致持平。
//
//  具体表现：
//  · 混牌可以拿来顶扭牌缺的那一张，但最多一张，绝不拿多张混牌去扭；
//  · 出牌时读下家的舍牌：手牌差就挑下家打过的牌、字牌，尽量不喂下家；
//  · 起手同花色集中 / 对子多时，往清一色、七对、碰碰胡这些高分路线靠，但过了止损巡目就回标准型；
//  · 吃碰杠前先看会不会拆掉正在做的高分路线（七对、十三幺一律不吃碰）；
//  · 荒庄翻倍时也知道下一局分更大，稍微提高进攻性。
//

import Foundation

class MidAiStrategy: BaseAiStrategy {

    override func hunDiscardPenalty() -> Int {
        // 混牌不是绝对不能打，但正常牌效下轮不到它
        return 3000
    }

    override func defenseGuard(_ c: AiContext, _ shantenAfter: Int, _ aggressive: Bool) -> Int {
        let before = c.shanten()
        let guardValue: Int
        if before >= 3 {
            guardValue = AiTuning.midGuardFar
        } else if before == 2 {
            guardValue = AiTuning.midGuardMid
        } else {
            guardValue = 0
        }
        // 荒庄翻倍：进攻收益更高，防守让一半
        return aggressive ? guardValue / 2 : guardValue
    }

    override func dangerFor(_ c: AiContext, _ code: Int, _ visible: [Int]?) -> Int {
        // 中级只盯下家：尽量让下家胡不了
        return AiHelper.nextSeatDanger(c.game, c.seat, code)
    }

    override func isAggressive(_ c: AiContext, _ before: Int) -> Bool {
        // 中级也利用荒庄翻倍：手牌不算太远时更积极
        return (c.settings?.huangZhuangDouble ?? false) && before <= 2
    }

    override func shouldBuGang(_ c: AiContext, _ code: Int) -> Bool {
        // 中张补杠亮给三家看、还可能被抢杠；手牌快听牌时先不杠（庄家杠分翻倍，照杠）
        if c.isDealer() {
            return true
        }
        let middle = Tile.isNumber(code) && Tile.rank(code) >= 3 && Tile.rank(code) <= 7
        return !(middle && c.shanten() <= 1)
    }
}
