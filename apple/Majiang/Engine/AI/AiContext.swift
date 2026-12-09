//
//  AiContext.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.AiContext（205 行）。
//  电脑做一次决策时用到的只读上下文：手牌计数、混牌、牌墙剩余、庄家座位、当前可选动作，
//  开头统一算一次，策略类只读字段，不再各自重复摸。
//
//  依赖：Game 要提供 players / playerOf(seat) / settings / dealerSeat / hunCode / wall；
//  AiHelper.shanten 为已移植/待移植的向听计算入口。字段名与 Game.swift 一一对应，移植 Game 时别改名。
//

import Foundation

final class AiContext {

    /// 难度：低级
    static let levelLow = 0
    /// 难度：中级
    static let levelMid = 1
    /// 难度：高级
    static let levelHigh = 2

    /// 一副牌墙的总张数（136 普通牌 + 春夏两张花）
    private static let wallTiles = 138

    let game: Game
    let me: GamePlayer
    let opts: Set<Action.Kind>
    let settings: GameSettings?

    /// 难度：levelLow / levelMid / levelHigh
    let level: Int
    let seat: Int
    let dealerSeat: Int

    /// 手牌计数：含混牌（混牌按牌面记在 hunCode 上），不含花牌
    let counts: [Int]
    /// 手牌计数：不含混牌、不含花牌。算向听、进张、牌型都用这个 + hun
    let realCounts: [Int]

    let meldCount: Int
    /// 混牌张数
    let hun: Int
    /// 本局混牌编码，没启用混牌时为 -1
    let hunCode: Int
    /// 手里还没扭出去的花牌张数
    let flowers: Int
    /// 牌墙剩余张数
    let wallLeft: Int
    /// 四家已经打出的牌合计，用来估算巡目
    let discardCount: Int

    /// 为某一座位建一份「出牌时能看到什么」的只读视图。
    private init(_ game: Game, _ seat: Int, _ opts: Set<Action.Kind>) {
        self.game = game
        let me = game.playerOf(seat)
        self.me = me
        self.opts = opts
        self.settings = game.settings
        self.level = AiContext.levelOf(me.aiLevelOverride, game.settings)
        self.seat = seat
        self.dealerSeat = game.dealerSeat
        let enabled = game.settings?.hunEnabled ?? false
        let hun = enabled ? game.hunCode : -1
        self.hunCode = hun
        self.counts = me.counts()
        self.realCounts = me.counts(excludeCode: hun)
        self.meldCount = me.melds.count
        self.hun = hun >= 0 ? me.hunCount(hun) : 0
        self.flowers = me.flowers.count
        self.wallLeft = game.wall?.remaining() ?? 0
        self.discardCount = game.players.reduce(0) { $0 + $1.discards.count }
    }

    static func of(_ game: Game, _ seat: Int, _ opts: Set<Action.Kind>) -> AiContext {
        return AiContext(game, seat, opts)
    }

    /// 这一座的难度：单座覆盖优先，其次整个房间的设置，都没写就按中级。
    /// BUG-085：以前只读 settings.aiLevel，四家只能同档，强度回归做不了。
    private static func levelOf(_ override: String?, _ settings: GameSettings?) -> Int {
        var value: String? = nil
        if let override = override, !override.isEmpty {
            value = override
        } else {
            value = settings?.aiLevel
        }
        if let value = value?.lowercased() {
            if value == "low" {
                return levelLow
            }
            if value == "high" {
                return levelHigh
            }
        }
        return levelMid
    }

    /// 自己是不是庄家（庄家翻倍：杠 / 花 / 胡的进出都 ×2）
    func isDealer() -> Bool {
        return seat == dealerSeat
    }

    /// 下家座位（出牌时最该防的那一家）
    func nextSeat() -> Int {
        return (seat + 1) % 4
    }

    /// 手牌标准型 + 七对里较好的向听数
    func shanten() -> Int {
        return AiHelper.shanten(realCounts, meldCount, hun)
    }

    /// 已经打了大约几巡（四家弃牌数 ÷ 4）
    func turn() -> Int {
        return discardCount / 4
    }

    /// 当前累计分的排名，0 = 第一，3 = 最后
    func rank() -> Int {
        let my = me.totalScore
        var rank = 0
        for p in game.players where p.seat != seat && p.totalScore > my {
            rank += 1
        }
        return rank
    }

    /// 分数有没有真的拉开：四家都 0 分（刚开局）时不算领先或落后
    func hasScoreSpread() -> Bool {
        var minScore = Int.max
        var maxScore = Int.min
        for p in game.players {
            minScore = min(minScore, p.totalScore)
            maxScore = max(maxScore, p.totalScore)
        }
        return maxScore - minScore >= 5
    }

    /// 早巡：牌墙还没进最后三分之一
    func early() -> Bool {
        return wallLeft * 3 >= AiContext.wallTiles
    }

    /// 晚巡：牌墙不足三分之一，该止损 / 单扭花就别再等了
    func late() -> Bool {
        return !early()
    }
}
