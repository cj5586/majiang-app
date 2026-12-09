//
//  AiHelper.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.AiHelper（623 行）。
//  电脑决策用的纯函数工具：向听、进张、危险度、牌型路线、搭子死活。
//  这些计算和「哪一档难度」无关，三档策略共用；难度差异只体现在策略怎么用这些数值。
//

import Foundation

enum AiHelper {

    /// 牌型路线
    enum RouteKind {
        /// 标准型（4 面子 + 1 将）
        case standard
        /// 七对（含豪华 / 超级豪华）
        case sevenPairs
        /// 十三幺
        case thirteenOrphans
        /// 十三不靠
        case thirteenUnrelated
        /// 清一色
        case pureSuit
        /// 混一色
        case mixedSuit
        /// 对对胡
        case allTriplets
    }

    /// 牌型路线：往哪条路做、做哪门花色、还差多远
    struct Route {
        let kind: RouteKind
        /// 清一色 / 混一色时的主花色，其他路线为 -1
        let suit: Int
        /// 这条路线还差多少张牌（粗略值，不是严格向听），只用来比较路线
        let distance: Int

        init(_ kind: RouteKind, _ suit: Int = -1, _ distance: Int = 0) {
            self.kind = kind
            self.suit = suit
            self.distance = distance
        }
    }

    /// 标准型 + 七对里较好的向听（不含十三幺 / 不靠）
    static func shanten(_ real: [Int], _ meldCount: Int, _ hun: Int) -> Int {
        return HandShape.shanten(real, meldCount, hun)
    }

    /// 进张数：摸到哪张牌能让向听倒退，各按牌山里还剩几张累加。
    /// 混牌按「万能牌」算：摸到一张混牌等于 hun + 1，不占普通牌的 4 张上限。
    /// - Parameter visible: 牌海里已经见到的牌（弃牌 + 副露），nil 表示不扣减
    static func ukeire(_ real: [Int], _ meldCount: Int, _ hun: Int, _ hunCode: Int, _ visible: [Int]?) -> Int {
        var real = real
        let base = shanten(real, meldCount, hun)
        var total = 0
        for code in 0..<Tile.kindCount {
            let seen = visible?[code] ?? 0
            if code == hunCode {
                let left = 4 - hun - seen
                if left <= 0 {
                    continue
                }
                if shanten(real, meldCount, hun + 1) < base {
                    total += left
                }
                continue
            }
            let left = 4 - real[code] - seen
            if left <= 0 {
                continue
            }
            real[code] += 1
            let shantenValue = shanten(real, meldCount, hun)
            real[code] -= 1
            if shantenValue < base {
                total += left
            }
        }
        return total
    }

    /// 七对向听：6 - 对子数（混牌也能凑对）
    static func sevenPairsShanten(_ real: [Int], _ hun: Int) -> Int {
        return max(-1, 6 - min(7, pairs(real) + hun))
    }

    /// 选一条本局该走的高分路线。
    /// 低级不走路线；中级只在早巡、且牌型确实有希望时才靠；高级阈值更宽。
    /// 晚巡 / 过了止损巡目一律回标准型，对应「靠不上就尽快止损」。
    static func planRoute(_ c: AiContext) -> Route {
        let std = HandShape.standardShanten(c.realCounts, c.meldCount, c.hun)
        let standard = Route(.standard, -1, std)
        if c.level <= AiContext.levelLow || c.late() || std <= 0 {
            return standard
        }
        let high = c.level >= AiContext.levelHigh
        // 高级会看分数局势：领先时早点收手做标准型，落后时多给高分路线几巡
        let giveUpTurn = high ? AiTuning.highRouteGiveUpTurn(c) : AiTuning.midRouteGiveUpTurn
        if c.turn() >= giveUpTurn {
            return standard
        }
        // BUG-085 的「进张止损」：标准型已经一向听（或更好）时，不再为大牌拆手牌
        if high && std <= AiTuning.highRouteGiveUpShanten {
            return standard
        }
        // 必须门清的三条路线只在前几巡守：过了这个巡目还没做成，就放开吃碰提速
        let closedRouteOpen = !high || c.turn() <= AiTuning.highClosedRouteTurns

        var total = 0
        for n in c.realCounts {
            total += n
        }

        // 闭门大牌：十三幺 / 十三不靠 / 七对
        if closedRouteOpen && c.meldCount == 0 && c.flowers == 0 {
            // 真实的特殊牌型向听，不再用「大概还差几张」估
            let orphanDist = HandShape.thirteenOrphansShanten(c.realCounts, c.hun)
            if orphanDist <= (high ? AiTuning.highOrphanMaxDist : AiTuning.midOrphanMaxDist) {
                return Route(.thirteenOrphans, -1, orphanDist)
            }
            let unrelDist = HandShape.thirteenUnrelatedShanten(c.realCounts, c.hun)
            if unrelDist <= (high ? AiTuning.highUnrelatedMaxDist : AiTuning.midUnrelatedMaxDist) {
                return Route(.thirteenUnrelated, -1, unrelDist)
            }

            let seven = sevenPairsShanten(c.realCounts, c.hun)
            let minPairs = high ? AiTuning.highSevenPairsMinPairs : AiTuning.midSevenPairsMinPairs
            let maxSeven = high ? AiTuning.highSevenPairsMaxDist : AiTuning.midSevenPairsMaxDist
            if pairs(c.realCounts) >= minPairs && seven <= maxSeven {
                return Route(.sevenPairs, -1, seven)
            }
        }

        // 清一色 / 混一色
        let dom = dominantSuit(c.realCounts)
        if dom >= 0 {
            let domCount = suitCount(c.realCounts, dom)
            let offSuit = total - domCount
            let offNoHonor = offSuit - honorCount(c.realCounts)
            let maxOff = high ? AiTuning.highSuitMaxOff : AiTuning.midSuitMaxOff
            if domCount + c.hun >= 8 && offSuit <= maxOff {
                return Route(.pureSuit, dom, offSuit)
            }
            if domCount + honorCount(c.realCounts) + c.hun >= 9 && offNoHonor <= maxOff {
                return Route(.mixedSuit, dom, offNoHonor)
            }
        }

        // 对对胡
        let triplets = countTriplets(c.realCounts)
        if triplets >= 2 && 3 - triplets <= 2 {
            return Route(.allTriplets, -1, 3 - triplets)
        }
        return standard
    }

    /// 走这条路线时，这张牌额外值多少「留」。正数是舍不得打，负数是鼓励打掉（异色牌）。
    static func routeKeep(_ c: AiContext, _ route: Route, _ code: Int) -> Int {
        if route.kind == .standard {
            return 0
        }
        let have = c.realCounts[code]
        // 十三幺 / 十三不靠一旦决定做，就要真留牌；否则每张牌都被「标准向听」拉回去，等于白规划
        let specialFactor = c.level >= AiContext.levelHigh ? 20 : 6
        switch route.kind {
        case .sevenPairs:
            return have >= 2 ? 8 : (have == 1 ? 3 : 0)
        case .thirteenOrphans:
            return (isOrphanKind(code) ? 10 : -8) * specialFactor
        case .thirteenUnrelated:
            return (Tile.isHonor(code) ? 7 : (Tile.isTerminalOrHonor(code) ? 4 : 0)) * specialFactor
        case .pureSuit:
            return Tile.suit(code) == route.suit ? 10 : -9
        case .mixedSuit:
            return (Tile.suit(code) == route.suit || Tile.isHonor(code)) ? 8 : -8
        case .allTriplets:
            return have >= 2 ? 8 : (Tile.isHonor(code) ? 4 : 0)
        default:
            return 0
        }
    }

    /// 这张牌参与的搭子是不是已经「两头都堵死」。
    /// 典型场景：混牌是 7 万，手里 8 万 9 万 —— 表面两面搭子，其实只等没人会打的 7 万。
    /// - Returns: 0 正常；5 孤张；12 搭子已死（越大越该打）
    static func deadWaitPenalty(_ real: [Int], _ code: Int, _ visible: [Int]?, _ hunCode: Int) -> Int {
        if !Tile.isNumber(code) {
            return 0
        }
        let rank = Tile.rank(code)
        let base = code - (rank - 1)
        var hasTaatsu = false
        var hasLive = false
        // 对子本身能碰、能当将，不算死
        if real[code] >= 2 {
            hasTaatsu = true
            hasLive = true
        }
        for index in -2...2 where index != 0 {
            let pr = rank + index
            if pr < 1 || pr > 9 {
                continue
            }
            let partner = base + pr - 1
            if real[partner] <= 0 {
                continue
            }
            hasTaatsu = true
            let lo = min(rank, pr)
            let hi = max(rank, pr)
            if hi - lo == 1 {
                // 两面 / 边张：等 lo-1 或 hi+1
                if lo - 1 >= 1 && isLive(real, base + lo - 2, visible, hunCode) {
                    hasLive = true
                }
                if hi + 1 <= 9 && isLive(real, base + hi, visible, hunCode) {
                    hasLive = true
                }
            } else if hi - lo == 2 {
                // 坎张：等中间那张
                if isLive(real, base + lo, visible, hunCode) {
                    hasLive = true
                }
            }
        }
        if !hasTaatsu {
            return 5
        }
        return hasLive ? 0 : 12
    }

    /// 这张牌还能不能摸到（混牌编码视作「摸到也当万能牌用」，不算作普通补张）
    private static func isLive(_ real: [Int], _ need: Int, _ visible: [Int]?, _ hunCode: Int) -> Bool {
        if need == hunCode {
            return false
        }
        let seen = visible?[need] ?? 0
        return 4 - real[need] - seen > 0
    }

    /// 牌海里已经见到的牌（四家弃牌 + 副露），不需要座位号 —— 桌面上看得见的都一样
    static func visibleCounts(_ game: Game) -> [Int] {
        var visible = [Int](repeating: 0, count: Tile.kindCount)
        for gp in game.players {
            for t in gp.discards where Tile.isValid(t.code) {
                visible[t.code] += 1
            }
            for meld in gp.melds {
                for t in meld.tiles where Tile.isValid(t.code) {
                    visible[t.code] += 1
                }
            }
        }
        return visible
    }

    /// 对某一家来说，这张牌有多危险：0 现物、1 该家打过 / 筋、3 生字、4 完全生张
    static func dangerAgainst(_ opponent: GamePlayer, _ code: Int) -> Int {
        var seen = 0
        for t in opponent.discards where t.code == code {
            seen += 1
        }
        if seen >= 2 {
            return 0
        }
        if seen == 1 {
            return 1
        }
        if Tile.isHonor(code) {
            return 3
        }
        let suit = code / 9
        let rank = Tile.rank(code)
        for t in opponent.discards {
            let tileCode3 = t.code
            if tileCode3 >= 27 || tileCode3 / 9 != suit {
                continue
            }
            let diff = Tile.rank(tileCode3) - rank
            if diff == 3 || diff == -3 {
                return 1
            }
        }
        return 4
    }

    /// 只盯下家的危险度（中级：尽量不让下家胡）
    static func nextSeatDanger(_ game: Game, _ mySeat: Int, _ code: Int) -> Int {
        return dangerAgainst(game.playerOf((mySeat + 1) % 4), code)
    }

    /// 三家一起看，按威胁加权：庄家翻倍（点庄代价 ×2），已经两组副露 / 打了很多轮的按「可能听牌」再加重
    static func threatDanger(_ game: Game, _ mySeat: Int, _ code: Int, _ visible: [Int]?) -> Int {
        var worst = 0
        for o in game.players {
            if o.seat == mySeat {
                continue
            }
            var dangerScore = dangerAgainst(o, code)
            if dangerScore == 0 {
                continue
            }
            if Tile.isHonor(code) && (visible?[code] ?? 0) >= 3 {
                dangerScore = max(0, dangerScore - 1)
            } else if Tile.isNumber(code) {
                dangerScore = adjustBySuitTendency(o, code, dangerScore)
            }
            if dangerScore == 0 {
                continue
            }
            var weight = 1
            if o.seat == game.dealerSeat {
                weight *= 2
            }
            if o.melds.count >= 2 || o.discards.count >= 8 {
                weight = weight * 3 / 2
            }
            if o.tingLocked {
                weight *= 2
            }
            worst = max(worst, dangerScore * weight)
        }
        return worst
    }

    /// 对手这门牌打得多，越可能不要；几乎不打，越可能在憋这门
    private static func adjustBySuitTendency(_ opponent: GamePlayer, _ code: Int, _ base: Int) -> Int {
        let all = opponent.discards.count
        if all < 6 {
            return base
        }
        let suit = Tile.suit(code)
        var same = 0
        for t in opponent.discards {
            let tileCode4 = t.code
            if Tile.isNumber(tileCode4) && Tile.suit(tileCode4) == suit {
                same += 1
            }
        }
        if same * 2 >= all {
            return max(0, base - 1)
        }
        if same <= 1 {
            return min(4, base + 1)
        }
        return base
    }

    /// 这张牌在手里的牌效价值，越大越舍不得打（counts 不含混牌）
    static func keepValue(_ real: [Int], _ code: Int) -> Int {
        let remainingCount = real[code]
        if Tile.isHonor(code) {
            return remainingCount >= 2 ? 6 : 0
        }
        let tileRank = Tile.rank(code)
        let base = code - (tileRank - 1)
        var count = 0
        if remainingCount >= 2 {
            count += 6
        }
        if tileRank >= 2 && real[base + tileRank - 2] > 0 {
            count += 3
        }
        if tileRank <= 8 && real[base + tileRank] > 0 {
            count += 3
        }
        if tileRank >= 3 && real[base + tileRank - 3] > 0 {
            count += 1
        }
        if tileRank <= 7 && real[base + tileRank + 1] > 0 {
            count += 1
        }
        if tileRank == 1 || tileRank == 9 {
            count -= 1
        }
        return count
    }

    /// 房间规则带来的保留价值（中级 / 高级）：258 将、平度 8 主花色
    static func settingKeep(_ c: AiContext, _ code: Int) -> Int {
        var value = 0
        if c.settings?.require258 ?? false {
            let has = has258PairOrHun(c.realCounts, c.hun)
            if c.realCounts[code] >= 2 && Tile.is258(code) {
                value += 10
            } else if !has && Tile.is258(code) {
                value += 4
            }
        }
        if c.settings?.pingDu8 ?? false {
            let dom = dominantSuit(c.realCounts)
            if dom >= 0 && suitCount(c.realCounts, dom) < 8 && Tile.suit(code) == dom {
                value += 12
            }
        }
        return value
    }

    /// 低级对规则的粗糙理解：258 和平度 8 都只给很小的权重
    static func lowSettingKeep(_ c: AiContext, _ code: Int, _ has258: Bool) -> Int {
        var value = 0
        if has258 && c.realCounts[code] >= 2 && Tile.is258(code) {
            value += 3
        }
        if c.settings?.pingDu8 ?? false {
            let dom = dominantSuit(c.realCounts)
            if dom >= 0 && suitCount(c.realCounts, dom) < 8 && Tile.suit(code) == dom {
                value += 2
            }
        }
        return value
    }

    static func has258Pair(_ real: [Int]) -> Bool {
        for code in 0..<27 where real[code] >= 2 && Tile.is258(code) {
            return true
        }
        return false
    }

    /// 有没有现成的 258 将，或者用混牌凑出来的 258 将
    static func has258PairOrHun(_ real: [Int], _ hun: Int) -> Bool {
        if has258Pair(real) {
            return true
        }
        if hun >= 2 {
            return true
        }
        if hun == 1 {
            for code in 0..<27 where real[code] >= 1 && Tile.is258(code) {
                return true
            }
        }
        return false
    }

    static func pairs(_ real: [Int]) -> Int {
        var count = 0
        for index in 0..<Tile.kindCount {
            count += real[index] / 2
        }
        return count
    }

    static func countTriplets(_ real: [Int]) -> Int {
        var count = 0
        for index in 0..<Tile.kindCount where real[index] >= 3 {
            count += 1
        }
        return count
    }

    static func suitCount(_ real: [Int], _ suit: Int) -> Int {
        var count = 0
        for index in (suit * 9)..<(suit * 9 + 9) {
            count += real[index]
        }
        return count
    }

    static func honorCount(_ real: [Int]) -> Int {
        var count = 0
        for index in 27..<Tile.kindCount {
            count += real[index]
        }
        return count
    }

    /// 张数最多的数牌花色，没有数牌时返回 -1
    static func dominantSuit(_ real: [Int]) -> Int {
        var best = -1
        var bestCount = 0
        for suit in 0..<3 {
            let suitTotal = suitCount(real, suit)
            if suitTotal > bestCount {
                bestCount = suitTotal
                best = suit
            }
        }
        return best
    }

    /// 是不是十三幺用的那 13 种牌
    static func isOrphanKind(_ code: Int) -> Bool {
        return Tile.thirteenOrphansKinds.contains(code)
    }
}
