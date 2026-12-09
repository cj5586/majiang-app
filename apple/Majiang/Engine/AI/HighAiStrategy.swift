//
//  HighAiStrategy.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.HighAiStrategy（169 行，继承 MidAiStrategy）。
//  高级电脑：会读牌河、算真进张、拆死搭子、优先防庄家。目标强度：让玩家明显掉分。
//
//  和中级相比多做几件事：
//  · 进张按「牌海里还剩下几张」折算，别人已经打绝的牌不再当有效进张；
//  · 三家一起读危险度，庄家的铳牌权重 ×2（点庄翻倍），可能听牌的那家再加重；
//  · 提前拆掉「两头都堵死」的搭子；
//  · 手牌还远时重防守，听牌后才把重心放回牌效；
//  · 看累计分排名：领先稳守、落后敢冲；牌墙见底冲海底捞。
//

import Foundation

final class HighAiStrategy: MidAiStrategy {

    override func useLiveUkeire() -> Bool {
        return true
    }

    override func ukeireWeight() -> Int {
        // 真进张更可信，权重给高一点（数值统一在 AiTuning）
        return AiTuning.highUkeireWeight
    }

    override func hunDiscardPenalty() -> Int {
        // 高级知道混牌的价值，正常绝不主动打
        return 100000
    }

    override func discardBias(_ c: AiContext, _ code: Int, _ visible: [Int]?) -> Int {
        let seen = visible ?? AiHelper.visibleCounts(c.game)
        // 死搭子、孤张都给负分，鼓励优先打掉
        return AiHelper.deadWaitPenalty(c.realCounts, code, seen, c.hunCode) * 12
    }

    override func defenseGuard(_ c: AiContext, _ shantenAfter: Int, _ aggressive: Bool) -> Int {
        let before = c.shanten()
        // 手牌越远越怕放炮；已经听牌就以和牌为主
        // BUG-085：远端 guard 从 26 收到 14，否则「危险度×guard」能压过 0.3 向听
        var guardValue = before >= 2 ? AiTuning.highGuardFar : AiTuning.highGuardNear
        // 分数局势：领先稳守（防守权重放大），落后更敢冲（权重收小）
        if c.hasScoreSpread() {
            if c.rank() == 0 {
                guardValue = guardValue * AiTuning.highGuardLeadNum / AiTuning.highGuardLeadDen
            } else if c.rank() == 3 {
                guardValue = guardValue * AiTuning.highGuardLastNum / AiTuning.highGuardLastDen
            }
        }
        // 最后几巡：海底捞 +5，先把牌做完，防守让一半
        if c.wallLeft <= AiTuning.highWallEnd {
            guardValue = max(1, guardValue / 2)
        }
        return aggressive ? guardValue / 2 : guardValue
    }

    override func dangerFor(_ c: AiContext, _ code: Int, _ visible: [Int]?) -> Int {
        // 三家一起看，庄家 ×2，可能听牌的加重；再按牌河剩余和对手舍牌倾向微调
        return AiHelper.threatDanger(c.game, c.seat, code, visible)
    }

    override func isAggressive(_ c: AiContext, _ before: Int) -> Bool {
        // 落后时手牌不远就主动抢分；领先时只靠荒庄翻倍才冒险
        if c.hasScoreSpread() && c.rank() >= 2 && before <= 2 {
            return true
        }
        // 牌墙见底：冲海底捞，手牌只要不远就进攻
        if c.wallLeft <= 8 && before <= 1 {
            return true
        }
        return (c.settings?.huangZhuangDouble ?? false) && before <= 1
    }

    override func shouldBuGang(_ c: AiContext, _ code: Int) -> Bool {
        if c.isDealer() {
            return true
        }
        let middle = Tile.isNumber(code) && Tile.rank(code) >= 3 && Tile.rank(code) <= 7
        // 高级更谨慎：中张补杠在手牌还差两张时就先缓一缓
        // BUG-085：杠分当场结清，缓一手等于白送；线收紧到和中级一样（≤1 才缓）
        return !(middle && c.shanten() <= AiTuning.highBugangMaxShanten)
    }

    override func allowChiByLevel(_ c: AiContext, _ after: Int) -> Bool {
        // 手牌还远时少吃，留住门清做清一色 / 碰碰胡
        return after <= 1 || c.meldCount <= 1
    }

    /// 让牌：只在「已经大幅领先、胡的又是小牌、还是早巡、不是庄家的炮」时，
    /// 放掉别人点的小胡，等自摸多收两家。其余情况（尤其抢杠胡 +5）照胡。
    /// 让牌本身是负期望操作，条件刻意收得很窄；不满足任何一条都直接胡。
    override func shouldYieldWin(_ c: AiContext) -> Bool {
        // BUG-085：让牌是负期望，默认整条关掉，只在调参做 A/B 时打开
        if !AiTuning.highYieldWin {
            return false
        }
        if !c.opts.contains(.pass) {
            return false
        }
        // 抢杠胡 +5，不让
        if c.game.isQiangGangWindow() {
            return false
        }
        let from = c.game.pendingDiscardSeat()
        // 自摸 / 庄家点炮 / 自己坐庄：都不让
        if from < 0 || from == c.dealerSeat || c.isDealer() {
            return false
        }
        if !c.hasScoreSpread() || c.rank() != 0 {
            return false
        }
        // 晚巡先把到手的分拿住，不赌自摸
        if c.late() {
            return false
        }
        if leadOverSecond(c) < 10 {
            return false
        }
        let info = c.game.checkWinWith(c.seat, TileItem(-1, c.game.pendingCode()), false, false)
        // 只让很小的屁胡，大牌照胡
        return info.win && info.score <= 6
    }

    /// 算「我比第二名领先多少分」，用来决定要不要冒险抢攻
    private func leadOverSecond(_ c: AiContext) -> Int {
        var second = Int.min
        for p in c.game.players where p.seat != c.seat {
            second = max(second, p.totalScore)
        }
        return c.me.totalScore - second
    }
}
