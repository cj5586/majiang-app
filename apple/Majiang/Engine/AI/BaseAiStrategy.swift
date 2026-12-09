//
//  BaseAiStrategy.swift
//  青岛麻将 · iOS 引擎层 · 电脑玩家
//
//  对应安卓 com.majiang.app.majiang.engine.ai.BaseAiStrategy（448 行，abstract class）。
//  三档电脑共用的决策流程：扭花 → 扭牌 → 续扭 / 换混 → 杠 → 扣听 → 出牌。
//
//  这里只写「先做什么、后做什么」的顺序和通用的取舍，具体差异留给子类覆盖：
//  · 低级覆盖成「见花就扭、能扭就扭、见杠就杠、有碰就碰」；
//  · 中级 / 高级走这里的通用逻辑（暗花等待、补牌型门槛、混牌参与扭牌、庄家加权）；
//  · 高级在 HighAiStrategy 里再加重牌河、真进张、拆死搭子。
//
//  Java 的 abstract class + @Override 在 Swift 里就是 class + override，
//  可覆盖的方法都写成实例方法（不是 static），子类重写同名方法即可。
//

import Foundation

class BaseAiStrategy: AiStrategy {

    // MARK: - 出牌回合

    func decideTurn(_ c: AiContext) -> Action {
        // 扣听了就是「摸什么打什么」，不挑牌
        if c.me.tingLocked {
            if let last = c.game.lastDrawTile, c.me.hand.contains(where: { $0 === last }) {
                return Action.discard(last.id)
            }
        }
        // 扭花：中 / 高级早巡单张花留着等暗花，晚巡再单扭止损
        if c.opts.contains(.niuHua) && shouldNiuHua(c) {
            return Action.of(.niuHua)
        }
        // 扭牌：补牌型（四风）门槛低，非补牌型（幺鸡东南 / 中发白）门槛高
        if c.opts.contains(.niuWind) && niuWorthwhile(c, NiuRules.wind4, true) {
            return Action.of(.niuWind)
        }
        if c.opts.contains(.niuJiDongNan) && niuWorthwhile(c, NiuRules.jiDongNan, false) {
            return Action.of(.niuJiDongNan)
        }
        if c.opts.contains(.niuZfb) && niuWorthwhile(c, NiuRules.zfb, false) {
            return Action.of(.niuZfb)
        }
        // 续扭 / 换回混牌：摸到扭出去的那张真牌，把混牌换回手里，手牌张数不变
        if c.opts.contains(.niuMore) {
            let more = c.game.niuMoreCodes(c.seat)
            if let first = more.first {
                return Action.code(.niuMore, first)
            }
        }
        // 暗杠：杠分当场结清，庄家翻倍，庄家更愿意开
        let anGangs = c.game.anGangCodes(c.seat)
        if let first = anGangs.first, shouldAnGang(c, first) {
            return Action.code(.anGang, first)
        }
        // 续杠：中 / 高级要权衡暴露牌型与抢杠风险
        let buGangs = c.game.buGangCodes(c.seat)
        if let first = buGangs.first, shouldBuGang(c, first) {
            return Action.code(.buGang, first)
        }
        // 扣听：低级听就扣，中 / 高级听口太窄不锁死手牌
        if c.opts.contains(.ting) {
            if let ting = tryKouTing(c, minTingTiles()) {
                return ting
            }
        }
        return chooseDiscard(c)
    }

    /// 花牌要不要扭。
    /// 中级 / 高级：两张一起扭是暗花（每家 2 分），明显比单扭划算，所以早巡单张先留着；
    /// 牌墙不足三分之一还没等到，再单扭止损。
    func shouldNiuHua(_ c: AiContext) -> Bool {
        if keepFlowerForPair(c) {
            return false
        }
        if c.flowers >= 2 {
            return true
        }
        return c.late()
    }

    /// 缺将、没有混牌、春夏都在手里：留着做将，不扭
    func keepFlowerForPair(_ c: AiContext) -> Bool {
        guard let settings = c.settings, settings.require258, c.hun == 0 else {
            return false
        }
        var spring = false
        var summer = false
        for t in c.me.flowers {
            if t.code == Tile.flowerSpring {
                spring = true
            } else if t.code == Tile.flowerSummer {
                summer = true
            }
        }
        return spring && summer && !AiHelper.has258Pair(c.realCounts)
    }

    /// 扭这组牌值不值：把这组字牌从手牌里拿掉、当成一副副露，看向听会不会倒退。
    /// 缺的牌可以由混牌顶位，但要算进成本：中 / 高级最多只用一张混牌去扭。
    func niuWorthwhile(_ c: AiContext, _ combo: [Int], _ tailDraw: Bool) -> Bool {
        var real = c.realCounts
        var missing = 0
        var realUsed = 0
        for code in combo {
            if real[code] > 0 {
                real[code] -= 1
                realUsed += 1
            } else {
                missing += 1
            }
        }
        // 不能整组都用混牌凑
        if realUsed == 0 {
            return false
        }
        if missing > maxHunPerNiu(c, tailDraw) || missing > c.hun {
            return false
        }
        let before = AiHelper.shanten(c.realCounts, c.meldCount, c.hun)
        let after = AiHelper.shanten(real, c.meldCount + 1, c.hun - missing)
        if tailDraw {
            // 四风扭：补一张牌、手牌总数不变，价值最高，不倒退就扭
            return after <= before
        }
        // 幺鸡东南 / 中发白：手牌净减三张，必须真的让向听进步
        if after < before {
            return true
        }
        // 庄家杠 / 花 / 胡都翻倍，副露还少的时候可以宽一点
        return c.isDealer() && c.meldCount < 2
    }

    /// 这组扭牌最多允许用几张混牌顶位
    func maxHunPerNiu(_ c: AiContext, _ tailDraw: Bool) -> Int {
        return 1
    }

    /// 暗杠值不值（中 / 高级）：杠完向听不倒退才杠
    func shouldAnGang(_ c: AiContext, _ code: Int) -> Bool {
        var real = c.realCounts
        real[code] -= 4
        if real[code] < 0 {
            return false
        }
        let before = c.shanten()
        let after = AiHelper.shanten(real, c.meldCount + 1, c.hun)
        return after <= before
    }

    /// 续杠（补杠）值不值：杠分当场结清，但补杠会亮出第四张、有被抢杠的风险
    func shouldBuGang(_ c: AiContext, _ code: Int) -> Bool {
        if c.isDealer() {
            return true
        }
        let middle = Tile.isNumber(code) && Tile.rank(code) >= 3 && Tile.rank(code) <= 7
        return !(middle && c.shanten() <= 1)
    }

    /// 扣听至少要听几张牌才锁手牌
    func minTingTiles() -> Int {
        return 2
    }

    /// 试扣听：哪张打出去能听、且听口够宽
    func tryKouTing(_ c: AiContext, _ minTing: Int) -> Action? {
        for t in c.me.hand {
            if Tile.isFlower(t.code) {
                continue
            }
            var after = c.counts
            let isHun = t.code == c.hunCode
            after[t.code] -= 1
            let afterHun = c.hun - (isHun ? 1 : 0)
            let ting = HandAnalyzer.tingTiles(&after, c.flowers, c.me.melds, afterHun, c.settings ?? GameSettings())
            if ting.count < minTing {
                continue
            }
            let a = Action.of(.ting)
            a.tileId = t.id
            return a
        }
        return nil
    }

    // MARK: - 响应（吃 / 碰 / 杠）

    func decideResponse(_ c: AiContext) -> Action {
        let code = c.game.pendingCode()
        let current = c.shanten()
        let had258 = (c.settings?.require258 ?? false) && AiHelper.has258PairOrHun(c.realCounts, c.hun)
        if c.opts.contains(.gang) && allowResponseGang(c, code, current) {
            return Action.code(.gang, code)
        }
        if c.opts.contains(.peng) && allowPeng(c, code, current, had258) {
            return Action.of(.peng)
        }
        if let chi = chooseChi(c, code, current, had258) {
            return chi
        }
        return Action.of(.pass)
    }

    func allowResponseGang(_ c: AiContext, _ code: Int, _ current: Int) -> Bool {
        if !routeAllowsMeld(c, code) {
            return false
        }
        var real = c.realCounts
        if real[code] < 3 {
            return false
        }
        real[code] -= 3
        let after = AiHelper.shanten(real, c.meldCount + 1, c.hun)
        if after < current {
            return true
        }
        if c.meldCount <= 2 {
            return true
        }
        return c.isDealer() && after <= current
    }

    func allowPeng(_ c: AiContext, _ code: Int, _ current: Int, _ had258: Bool) -> Bool {
        if !routeAllowsMeld(c, code) {
            return false
        }
        var real = c.realCounts
        if real[code] < 2 {
            return false
        }
        real[code] -= 2
        let after = AiHelper.shanten(real, c.meldCount + 1, c.hun)
        if after < current && !breaks258(real, c, had258) {
            return true
        }
        // 已有三副露：再碰就是四副露 + 单吊，胡了有手把一 +5
        if c.meldCount == 3 && after <= current && !breaks258(real, c, had258) {
            return true
        }
        // 已经有两组以上刻子、手牌也近了，才往碰碰胡靠
        return current <= 1 && c.meldCount >= 2 && AiHelper.countTriplets(real) >= 2
    }

    func chooseChi(_ c: AiContext, _ code: Int, _ current: Int, _ had258: Bool) -> Action? {
        if !routeAllowsMeld(c, code) {
            return nil
        }
        let combos = c.game.chiOptions(c.seat)
        var best = 99
        var bestIdx = -1
        for index in 0..<combos.count {
            var real = c.realCounts
            let firstTileCode = combos[index][0]
            let secondTileCode = combos[index][1]
            if real[firstTileCode] <= 0 || real[secondTileCode] <= 0 {
                continue
            }
            real[firstTileCode] -= 1
            real[secondTileCode] -= 1
            if breaks258(real, c, had258) {
                continue
            }
            let shantenValue = AiHelper.shanten(real, c.meldCount + 1, c.hun)
            if shantenValue < best {
                best = shantenValue
                bestIdx = index
            }
        }
        if bestIdx >= 0 && (best < current || (c.meldCount == 3 && best <= current))
            && allowChiByLevel(c, best) {
            return Action.chi(bestIdx)
        }
        return nil
    }

    /// 高级手牌还远时少吃，留住门清做清一色 / 碰碰胡
    func allowChiByLevel(_ c: AiContext, _ after: Int) -> Bool {
        return true
    }

    /// 打之前有 258 将、打完就没了：中 / 高级不干这种拆将的事
    func breaks258(_ after: [Int], _ c: AiContext, _ had258: Bool) -> Bool {
        return had258 && !AiHelper.has258PairOrHun(after, c.hun)
    }

    /// 往高分路线走的时候，吃碰杠会不会把这手牌拆散。七对 / 十三幺 / 十三不靠必须门清，一律不吃碰。
    func routeAllowsMeld(_ c: AiContext, _ code: Int) -> Bool {
        let route = AiHelper.planRoute(c)
        switch route.kind {
        case .sevenPairs, .thirteenOrphans, .thirteenUnrelated:
            return false
        case .pureSuit:
            return Tile.suit(code) == route.suit
        case .mixedSuit:
            return Tile.suit(code) == route.suit || Tile.isHonor(code)
        default:
            return true
        }
    }

    // MARK: - 出牌（中级通用，低级与高级各自覆盖取舍）

    func chooseDiscard(_ c: AiContext) -> Action {
        let route = AiHelper.planRoute(c)
        let visible: [Int]? = useLiveUkeire() ? AiHelper.visibleCounts(c.game) : nil
        let before = c.shanten()
        let aggressive = isAggressive(c, before)
        var bestScore = Int.max
        var best: TileItem? = nil
        var seen = [Bool](repeating: false, count: Tile.kindCount)
        for t in c.me.hand {
            let code = t.code
            if Tile.isFlower(code) || seen[code] {
                continue
            }
            seen[code] = true
            var real = c.realCounts
            var hunLeft = c.hun
            if code == c.hunCode {
                hunLeft -= 1
            } else {
                real[code] -= 1
            }
            let sh = AiHelper.shanten(real, c.meldCount, hunLeft)
            let uke = AiHelper.ukeire(real, c.meldCount, hunLeft, c.hunCode, visible)
            let keep = AiHelper.keepValue(c.realCounts, code)
                + AiHelper.settingKeep(c, code)
                + AiHelper.routeKeep(c, route, code)
            var score = sh * 1000 - uke * ukeireWeight() - keep
            if code == c.hunCode {
                score += hunDiscardPenalty()
            }
            // 高级提前拆死搭子：扣分让这张牌更愿意被打出去
            score -= discardBias(c, code, visible)
            let guardValue = defenseGuard(c, sh, aggressive)
            if guardValue > 0 {
                score += dangerFor(c, code, visible) * guardValue
            }
            if score < bestScore {
                bestScore = score
                best = t
            }
        }
        if best == nil && !c.me.hand.isEmpty {
            best = c.me.hand[0]
        }
        guard let chosen = best else {
            return Action.of(.pass)
        }
        return Action.discard(chosen.id)
    }

    /// 高级：进张按牌海里还剩几张算
    func useLiveUkeire() -> Bool {
        return false
    }

    func ukeireWeight() -> Int {
        return AiTuning.midUkeireWeight
    }

    /// 打混牌的惩罚：混牌是万能牌，正常都留着；低级另有「新手失误」池
    func hunDiscardPenalty() -> Int {
        return 4000
    }

    /// 正数 = 更愿意打掉这张（高级拆死搭子用）
    func discardBias(_ c: AiContext, _ code: Int, _ visible: [Int]?) -> Int {
        return 0
    }

    /// 防守权重：手牌越远越该防；荒庄翻倍自己又快听牌时，进攻优先
    func defenseGuard(_ c: AiContext, _ shantenAfter: Int, _ aggressive: Bool) -> Int {
        let guardValue = c.shanten() >= 3 ? AiTuning.midGuardFar : 0
        return aggressive ? guardValue / 2 : guardValue
    }

    func dangerFor(_ c: AiContext, _ code: Int, _ visible: [Int]?) -> Int {
        return AiHelper.nextSeatDanger(c.game, c.seat, code)
    }

    func isAggressive(_ c: AiContext, _ before: Int) -> Bool {
        return (c.settings?.huangZhuangDouble ?? false) && before <= 2
    }

    /// 默认「能胡必胡」
    func shouldYieldWin(_ c: AiContext) -> Bool {
        return false
    }
}
