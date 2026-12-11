//
//  NiuFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.NiuFlow（523 行，package 级 class）。
//  扭花与扭牌：花牌当场算分、四风 / 幺鸡东南 / 中发白 亮出去从牌尾补牌，
//  以及「续扭」「混牌换回手里」两条后续路径。
//
//  补牌一律从牌尾摸：从正面补等于占了别人的牌，手牌张数一乱就成了相公。
//

import Foundation

final class NiuFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 扭花：手里的花牌亮出门前，每张花每家付 1 分（牵扯庄家的那一笔翻倍），当场结清，再从牌尾补牌。
    ///
    /// 只有玩家点「扭花」才走到这里，摸牌、发牌都不替人扭：手里攥着一张花可以先不扭，
    /// 等第二张凑成暗花一起亮，这个账让玩家自己算。
    ///
    /// `gain` 是**每家**要付的基础分，不是总数：扭一张收三家共 4 分（庄付 2、两闲各 1），
    /// 庄家扭一张收三家共 6 分；扭两张闲家收 8 分（庄付 4、两闲各 2），庄家扭两张收 12 分。
    /// 庄家翻倍在 `ScoreBook.dealerDouble` 里，只判一次，不叠乘。
    func doNiuHua(_ p: GamePlayer) {
        let flowerCount = p.flowers.count
        if flowerCount == 0 {
            return
        }
        // gain 是「每家」付的基础分，按张数算；庄家翻倍在 ScoreBook.dealerDouble 里只判一次
        let gain = NiuRules.flowerPer(flowerCount)
        var names = ""
        // 扭出去的花牌：从手牌里拿出来亮在门前，一直留到本局结束，亮几张就从牌墙补回几张
        for t in p.flowers {
            names += t.name
            if let index = p.hand.firstIndex(where: { $0 === t }) {
                p.hand.remove(at: index)
            }
            p.flowersOut.append(t)
        }
        p.flowers.removeAll()
        for o in g.players where o.seat != p.seat {
            // 庄家翻倍：庄家付、或庄家收，这一笔 ×2
            let pay = ScoreBook.dealerDouble(gain, payer: o.seat, receiver: p.seat, dealer: g.dealerSeat)
            o.addScore(-pay)
            o.flowerScore -= pay
            p.addScore(pay)
            p.flowerScore += pay
        }
        let perText = p.seat == g.dealerSeat
            ? "庄家收，三家各付 " + String(gain * 2) + " 分"
            : "每家 " + String(gain) + " 分，庄家付 " + String(gain * 2) + " 分"
        g.log(p.name + " 扭花「" + names + "」，"
              + (flowerCount >= 2 ? "暗花，" : "明花，") + perText)
        // 扭花补牌一律从**牌尾**摸（跟杠、扭牌一个规矩）
        for _ in 0..<flowerCount {
            guard var t = g.wall?.drawFromTail() else {
                g.settleFlow.settleDraw()
                return
            }
            while Tile.isFlower(t.code) {
                // 补到花牌就亮出门前按明花算分，接着再摸尾牌补一张
                let extra = 1
                for o in g.players where o.seat != p.seat {
                    let pay = ScoreBook.dealerDouble(extra, payer: o.seat, receiver: p.seat, dealer: g.dealerSeat)
                    o.addScore(-pay)
                    o.flowerScore -= pay
                    p.addScore(pay)
                    p.flowerScore += pay
                }
                p.flowersOut.append(t)
                g.log(p.name + " 补花又摸到「" + t.name + "」，明花，牵扯庄家翻倍")
                guard let next = g.wall?.drawFromTail() else {
                    g.settleFlow.settleDraw()
                    return
                }
                t = next
            }
            p.addTile(t)
        }
        p.sortHand()
        // 扭花补牌补到第四张混牌：四混满贯当场胡牌
        if g.settleFourHun(p.seat) {
            return
        }
        g.currentSeat = p.seat
        g.phase = .turn
        g.turnToken += 1
        g.aiFlow.scheduleTimeoutKeepingDeadline()
        g.aiFlow.maybeTriggerAi()
    }

    /// 扭牌：亮出特定字牌组合。
    /// 东南西北四张：从牌墙尾部补一张牌，再出牌；幺鸡东南 / 中发白 三张：扭出后直接出牌。
    @discardableResult
    func doNiu(_ p: GamePlayer, _ need: [Int], _ type: MeldType) -> Bool {
        // 摇骰定混都没走完，牌局还没开打，扭什么扭（前端旧状态也挡得住）
        if !g.hunRolled {
            return false
        }
        // 扭牌只在「自己还没打出过第一张牌」之前能开新组：吃、碰、杠都不算出牌
        if !p.firstDraw {
            return false
        }
        // 扭牌可以重复：只要手牌里又凑齐了组合，就能再扭一次
        let hun = g.settings.hunEnabled ? g.hunCode : -1
        guard let picked = NiuRules.pick(p.hand, need, hun) else {
            return false
        }
        for t in picked {
            if let index = p.hand.firstIndex(where: { $0 === t }) {
                p.hand.remove(at: index)
            }
        }
        p.melds.append(Meld(type: type, tiles: picked, fromSeat: -1, claimedCode: -1))
        var sb = ""
        for t in picked {
            sb += t.name
        }
        g.log(p.name + " 扭牌「" + sb + "」")
        g.turnToken += 1
        if NiuRules.needTailDraw(need) {
            if !niuTailDraw(p) {
                return true
            }
        }
        g.currentSeat = p.seat
        g.phase = .turn
        g.lastGangSeat = -1
        // 扭完这一手打出的牌，别人只能碰/杠/胡，不能吃
        g.noChiOnDiscard = true
        g.aiFlow.scheduleTimeoutKeepingDeadline()
        g.aiFlow.maybeTriggerAi()
        return true
    }

    /// 当前可以扭牌的组合（手牌凑齐就能扭，可以反复扭；本人出过牌后就不能再开新组）
    func niuOptions(_ seat: Int) -> [Action.Kind] {
        var list: [Action.Kind] = []
        // 轮到本人出牌、而且摇骰定混已经走完了才谈得上扭牌
        if g.phase != .turn || seat != g.currentSeat || !g.hunRolled {
            return list
        }
        let p = g.players[seat]
        // 花牌就摆在手牌里，整局随时能扭，不受「本人出没出过牌」的限制
        if !p.flowers.isEmpty {
            list.append(.niuHua)
        }
        // 扭牌开新组：自己还没出过第一张牌才行（吃碰杠不算出牌）
        if !p.firstDraw {
            return list
        }
        let hun = g.settings.hunEnabled ? g.hunCode : -1
        let hand = p.hand
        if NiuRules.pick(hand, NiuRules.wind4, hun) != nil {
            list.append(.niuWind)
        }
        if NiuRules.pick(hand, NiuRules.jiDongNan, hun) != nil {
            list.append(.niuJiDongNan)
        }
        if NiuRules.pick(hand, NiuRules.zfb, hun) != nil {
            list.append(.niuZfb)
        }
        return list
    }

    /// 可以「再扭」的牌面（去重，按手牌的先后）。
    ///
    /// 两种都算：
    /// · **续扭**：手里摸到了之前扭出去的那组里的某一张，把它也亮出去，再从牌尾补一张；
    /// · **换回混牌**：扭出去的组里有混牌顶着的位，现在摸到真牌了，就把混牌换回手里、真牌亮进副露。
    func niuMoreCodes(_ seat: Int) -> [Int] {
        var list: [Int] = []
        if g.phase != .turn || seat != g.currentSeat || !g.hunRolled {
            return list
        }
        let p = g.players[seat]
        // 扣听之后手牌锁死，续扭属于「换牌」，一律不给
        if p.tingLocked {
            return list
        }
        let hun = g.settings.hunEnabled ? g.hunCode : -1
        var niuCodes: Set<Int> = []
        var hunFilled: Set<Int> = []
        for m in p.melds {
            if !m.isNiu {
                continue
            }
            for t in m.tiles where t.code != hun {
                niuCodes.insert(t.code)
            }
            hunFilled.formUnion(hunFilledCodes(m, hun))
        }
        for t in p.hand {
            let tileCode = t.code
            // 混牌是万能牌，留着顶别的牌，不拿来续扭
            if tileCode == hun || !niuCodes.contains(tileCode) || list.contains(tileCode) {
                continue
            }
            // 别家明摆着能碰（两个东）、能杠的牌，轮不到自己扭：碰优先
            if claimableByOthers(p, t) {
                continue
            }
            list.append(tileCode)
        }
        // 混牌顶着的位：摸到真牌就能换回来，混牌落回手里。这一步不是打出一张牌，别家碰不着
        for want in hunFilled {
            if list.contains(want) {
                continue
            }
            if p.hand.contains(where: { $0.code == want }) {
                list.append(want)
            }
        }
        return list
    }

    /// 这副扭牌里被混牌顶掉的牌。混牌本身不带「我顶的是哪一张」的信息，只能对着组合反推。
    private func hunFilledCodes(_ m: Meld, _ hun: Int) -> Set<Int> {
        var out: Set<Int> = []
        if hun < 0 || !m.isNiu {
            return out
        }
        var hasHun = false
        var real: Set<Int> = []
        for t in m.tiles {
            if t.code == hun {
                hasHun = true
            } else {
                real.insert(t.code)
            }
        }
        if !hasHun {
            return out
        }
        guard let need = needOf(m.type) else {
            return out
        }
        for tileCode in need where !real.contains(tileCode) && tileCode != hun {
            out.insert(tileCode)
        }
        return out
    }

    /// 扭牌组合对应的牌编码表；不是扭牌给 nil
    private func needOf(_ type: MeldType) -> [Int]? {
        switch type {
        case .niuWind:
            return NiuRules.wind4
        case .niuJiDongNan:
            return NiuRules.jiDongNan
        case .niuZfb:
            return NiuRules.zfb
        default:
            return nil
        }
    }

    /// 这张牌要是当弃牌打出去，有没有别家能碰 / 杠走。
    /// 判据只用「手里同牌够两张」，够两张就能碰、够三张连带能杠，不必真跑一遍胡牌分析。
    private func claimableByOthers(_ p: GamePlayer, _ tile: TileItem) -> Bool {
        let code = tile.code
        // 花牌、混牌没人碰得动（跟 ResponseFlow.optionsForDiscard 一个口径）
        if Tile.isFlower(code) || g.isHunCode(code) {
            return false
        }
        for o in g.players {
            // 扣了听的人只等胡，不碰不杠
            if o.seat == p.seat || o.tingLocked {
                continue
            }
            if o.countCode(code) >= 2 {
                return true
            }
        }
        return false
    }

    /// 续扭：把手里这张（此前扭出去过的牌）接着扭出去，再从牌尾补一张
    @discardableResult
    func doNiuMore(_ p: GamePlayer, _ code: Int) -> Bool {
        // 摇骰定混没走完就没有续扭可言（niuMoreCodes 里也挡了一道，这里明写出来）
        if !g.hunRolled {
            return false
        }
        if code <= 0 || !niuMoreCodes(p.seat).contains(code) {
            return false
        }
        let hun = g.settings.hunEnabled ? g.hunCode : -1
        // 混牌顶着的位摸到真牌了：换进副露、混牌回手，先从这条路上走
        if hun >= 0 && code != hun && swapHunBack(p, code, hun) {
            return true
        }
        guard let tile = p.hand.first(where: { $0.code == code }) else {
            return false
        }
        // 前端拿的是旧状态时再拦一道：别家能碰 / 杠这张，碰优先，扭不成
        if claimableByOthers(p, tile) {
            return false
        }
        var target: Meld? = nil
        for m in p.melds where m.isNiu {
            if m.tiles.contains(where: { $0.code == code }) {
                target = m
                break
            }
        }
        guard let meld = target else {
            return false
        }
        if let index = p.hand.firstIndex(where: { $0 === tile }) {
            p.hand.remove(at: index)
        }
        meld.tiles.append(tile)
        // 续扭不消耗「本人未出过牌」这条：开新组才看 firstDraw
        g.log(p.name + " 又摸到扭出去的「" + tile.name + "」，继续扭牌")
        g.turnToken += 1
        if !niuTailDraw(p) {
            return true
        }
        g.currentSeat = p.seat
        g.phase = .turn
        g.lastGangSeat = -1
        g.noChiOnDiscard = true
        g.aiFlow.scheduleTimeoutKeepingDeadline()
        g.aiFlow.maybeTriggerAi()
        return true
    }

    /// 把扭牌里顶着的混牌换回手里，摸到的那张真牌亮进副露。
    /// 真牌出去、混牌进来，**手牌张数没变**，所以不像续扭那样从牌尾补一张（补了就成相公）。
    private func swapHunBack(_ p: GamePlayer, _ code: Int, _ hun: Int) -> Bool {
        var target: Meld? = nil
        for m in p.melds where m.isNiu && hunFilledCodes(m, hun).contains(code) {
            target = m
            break
        }
        guard let meld = target else {
            return false
        }
        guard let real = p.hand.first(where: { $0.code == code }) else {
            return false
        }
        guard let hunTile = meld.tiles.first(where: { $0.code == hun }) else {
            return false
        }
        if let index = p.hand.firstIndex(where: { $0 === real }) {
            p.hand.remove(at: index)
        }
        if let index = meld.tiles.firstIndex(where: { $0 === hunTile }) {
            meld.tiles.remove(at: index)
        }
        meld.tiles.append(real)
        p.hand.append(hunTile)
        p.sortHand()
        // 换进来的真牌按组合顺序摆好，别让「中发白」摆成「中白发」
        sortByNeed(meld)
        g.log(p.name + " 摸到「" + real.name + "」，把扭牌里顶着的混牌换回手里")
        g.turnToken += 1
        g.currentSeat = p.seat
        g.phase = .turn
        g.lastGangSeat = -1
        // 跟续扭一样：这一手打出的牌别人只能碰/杠/胡，不能吃
        g.noChiOnDiscard = true
        g.aiFlow.scheduleTimeoutKeepingDeadline()
        g.aiFlow.maybeTriggerAi()
        return true
    }

    /// 按组合规定的顺序摆副露里的牌：中、发、白，而不是谁先换进来谁排最后
    private func sortByNeed(_ m: Meld) {
        guard let need = needOf(m.type) else {
            return
        }
        var pool = m.tiles
        var ordered: [TileItem] = []
        for tileCode in need {
            if let index = pool.firstIndex(where: { $0.code == tileCode }) {
                ordered.append(pool.remove(at: index))
            }
        }
        // 还顶着位的混牌留在队尾（它不对应组合里的任何一张真牌）
        ordered.append(contentsOf: pool)
        m.tiles.removeAll()
        m.tiles.append(contentsOf: ordered)
    }

    /// 扭牌后从牌尾补一张（摸到花牌按明花处理再补），牌墙摸空则荒庄
    @discardableResult
    private func niuTailDraw(_ p: GamePlayer) -> Bool {
        var t = g.wall?.drawFromTail()
        while let tile = t, Tile.isFlower(tile.code) {
            for o in g.players where o.seat != p.seat {
                let pay = ScoreBook.dealerDouble(1, payer: o.seat, receiver: p.seat, dealer: g.dealerSeat)
                o.addScore(-pay)
                o.flowerScore -= pay
                p.addScore(pay)
                p.flowerScore += pay
            }
            g.log(p.name + " 扭牌后从牌尾摸到花牌「" + tile.name + "」，明花 1 分（牵扯庄家翻倍）")
            // 补到的花牌亮在门前结算掉；手里原有的花牌（等着扭的）不能动，动了分就白丢了
            p.flowersOut.append(tile)
            t = g.wall?.drawFromTail()
        }
        guard let drawn = t else {
            g.settleFlow.settleDraw()
            return false
        }
        g.lastDrawTile = drawn
        p.addTile(drawn)
        p.sortHand()
        // 扭牌从牌尾补到第四张混牌：四混满贯当场胡牌
        if g.settleFourHun(p.seat) {
            return false
        }
        g.log(p.name + " 扭牌后从牌尾摸到「" + drawn.name + "」，剩余 "
              + String(g.wall?.remaining() ?? 0) + " 张")
        return true
    }
}
