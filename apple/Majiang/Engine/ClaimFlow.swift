//
//  ClaimFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.ClaimFlow（256 行，package 级 class）。
//  吃 / 碰 / 杠：别人打出的牌被要走、四张凑齐开杠、暗杠续杠的分数与抢杠窗口。
//  杠完都要从牌尾补一张，所以动作收尾统一回到 TurnFlow.beginTurn(seat, true)。
//
//  2.0.113 删掉的 hintClaimWin（「这一手已经成胡，点胡结算」）在 Swift 这边同样不搬：
//  碰就是碰、碰完只能出牌，这张牌真能胡的话 ResponseFlow 一开始只给「胡」、不给「碰」。
//

import Foundation

final class ClaimFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 被别人要走的那张牌从牌海里撤掉
    func removeDiscard(_ fromSeat: Int, _ tile: TileItem) {
        let ds = g.players[fromSeat].discards
        var index = ds.count - 1
        while index >= 0 {
            if ds[index].id == tile.id {
                g.players[fromSeat].discards.remove(at: index)
                // 公共牌河里也要一起撤掉，否则被吃碰杠走的那张还会留在桌上
                var discardIndex = g.discardLine.count - 1
                while discardIndex >= 0 {
                    if g.discardLine[discardIndex].id == tile.id {
                        g.discardLine.remove(at: discardIndex)
                        break
                    }
                    discardIndex -= 1
                }
                return
            }
            index -= 1
        }
    }

    /// 把「别人给的那张」摆到副露的来路那一头：上家给的放最左、对家给的放中间、下家给的放最右。
    /// 前端照着这个位置把那一张横过来，开杠时按它指向的人收分。碰和直杠的牌点数都一样，挪顺序不影响判定。
    private func arrangeClaimed(_ tiles: inout [TileItem], _ claimed: TileItem, _ ownerSeat: Int, _ fromSeat: Int) {
        if tiles.count < 3 || fromSeat < 0 || fromSeat == ownerSeat {
            return
        }
        let rel = (fromSeat - ownerSeat + 4) % 4  // 1 下家、2 对家、3 上家
        let target = rel == 3 ? 0 : (rel == 2 ? 1 : tiles.count - 1)
        guard let cur = tiles.firstIndex(where: { $0 === claimed }), cur != target else {
            return
        }
        tiles.remove(at: cur)
        tiles.insert(claimed, at: target)
    }

    func doPeng(_ p: GamePlayer, _ tile: TileItem, _ fromSeat: Int) {
        let code = tile.code
        if g.isHunCode(code) {
            return
        }
        let taken = p.takeByCode(code, 2, excludeCode: g.hunExcludeCode())
        if taken.count < 2 {
            return
        }
        var tiles = taken
        tiles.append(tile)
        arrangeClaimed(&tiles, tile, p.seat, fromSeat)
        p.melds.append(Meld(type: .peng, tiles: tiles, fromSeat: fromSeat, claimedCode: code))
        p.sortHand()
        removeDiscard(fromSeat, tile)
        if fromSeat >= 0 {
            g.lastDiscardTile = nil
        }
        g.log(p.name + " 碰「" + Tile.name(code) + "」")
        g.settleFlow.enterClaimTurn(p.seat)
    }

    func doChi(_ p: GamePlayer, _ tile: TileItem, _ fromSeat: Int, _ chiIndex: Int) {
        let code = tile.code
        let combos = HandShape.chiCombinations(g.claimCounts(p), code)
        if combos.isEmpty {
            return
        }
        // BUG-018：组合号越界以前被 clamp 成最后一个，玩家点的是 A 却吃成 B。
        // 组合号是前端按自己拿到的那份清单点出来的，对不上说明状态已过期，宁可不吃。
        if chiIndex < 0 || chiIndex >= combos.count {
            g.log(p.name + " 吃牌组合号无效：" + String(chiIndex) + "/" + String(combos.count))
            return
        }
        let combo = combos[chiIndex]
        let hun = g.hunExcludeCode()
        var taken: [TileItem] = []
        for tileCode in combo {
            taken.append(contentsOf: p.takeByCode(tileCode, 1, excludeCode: hun))
        }
        if taken.count < 2 {
            return
        }
        var tiles = taken
        tiles.append(tile)
        tiles.sort { $0.code < $1.code }
        p.melds.append(Meld(type: .chi, tiles: tiles, fromSeat: fromSeat, claimedCode: code))
        p.sortHand()
        removeDiscard(fromSeat, tile)
        var sb = ""
        for t in tiles {
            sb += t.name + " "
        }
        g.log(p.name + " 吃「" + sb.trimmingCharacters(in: .whitespaces) + "」")
        g.settleFlow.enterClaimTurn(p.seat)
    }

    func doMingGang(_ p: GamePlayer, _ tile: TileItem, _ fromSeat: Int) {
        let code = tile.code
        if g.isHunCode(code) {
            return
        }
        let taken = p.takeByCode(code, 3, excludeCode: g.hunExcludeCode())
        if taken.count < 3 {
            return
        }
        var tiles = taken
        tiles.append(tile)
        arrangeClaimed(&tiles, tile, p.seat, fromSeat)
        p.melds.append(Meld(type: .mingGang, tiles: tiles, fromSeat: fromSeat, claimedCode: code))
        removeDiscard(fromSeat, tile)
        let from = g.players[fromSeat]
        let pay = ScoreBook.dealerDouble(1, payer: fromSeat, receiver: p.seat, dealer: g.dealerSeat)
        from.addScore(-pay)
        from.gangScore -= pay
        p.addScore(pay)
        p.gangScore += pay
        g.log(p.name + " 直杠「" + Tile.name(code) + "」，+" + String(pay) + " 分（" + from.name + " 付）")
        g.turnFlow.beginTurn(p.seat, true)
    }

    func doAnGang(_ p: GamePlayer, _ code: Int) {
        if g.isHunCode(code) {
            return
        }
        let taken = p.takeByCode(code, 4, excludeCode: g.hunExcludeCode())
        if taken.count < 4 {
            return
        }
        p.melds.append(Meld(type: .anGang, tiles: taken, fromSeat: -1, claimedCode: code))
        var total = 0
        for o in g.players where o.seat != p.seat {
            let pay = ScoreBook.dealerDouble(2, payer: o.seat, receiver: p.seat, dealer: g.dealerSeat)
            o.addScore(-pay)
            o.gangScore -= pay
            p.addScore(pay)
            p.gangScore += pay
            total += pay
        }
        g.log(p.name + " 暗杠「" + Tile.name(code) + "」，+" + String(total) + " 分（三家各付 2 分，牵扯庄家翻倍）")
        g.turnFlow.beginTurn(p.seat, true)
    }

    func doBuGang(_ p: GamePlayer, _ code: Int) {
        if g.isHunCode(code) {
            return
        }
        let taken = p.takeByCode(code, 1, excludeCode: g.hunExcludeCode())
        if taken.isEmpty {
            return
        }
        var target: Meld? = nil
        for m in p.melds where m.type == .peng && m.code == code {
            target = m
            break
        }
        guard let meld = target else {
            return
        }
        meld.type = .buGang
        meld.tiles.append(taken[0])
        // 续杠这 1 分谁掏：看当初碰的是谁打的那张牌（副露里横着摆的那张指向谁，就是谁点的），
        // 只有那一家付 —— 三家都付的只有暗杠（每家 2 分）
        let payer = meld.fromSeat
        if payer >= 0 && payer != p.seat {
            let from = g.players[payer]
            let pay = ScoreBook.dealerDouble(1, payer: payer, receiver: p.seat, dealer: g.dealerSeat)
            from.addScore(-pay)
            from.gangScore -= pay
            p.addScore(pay)
            p.gangScore += pay
            g.log(p.name + " 续杠「" + Tile.name(code) + "」，+" + String(pay) + " 分（" + from.name
                  + " 付，当初碰的就是他打的）")
        } else {
            g.log(p.name + " 续杠「" + Tile.name(code) + "」（这副碰没有来路，不计杠分）")
        }
        g.turnFlow.beginTurn(p.seat, true)
    }

    /// 续杠前先给其他玩家抢杠胡的机会
    func offerQiangGang(_ p: GamePlayer, _ code: Int) {
        let pd = Game.Pending()
        pd.qiangGang = true
        pd.gangSeat = p.seat
        pd.discardSeat = p.seat
        pd.code = code
        pd.tile = TileItem(-1, code)
        for o in g.players {
            if o.seat == p.seat || g.settings.selfDrawOnly {
                continue
            }
            if o.hand.count % 3 != 1 {
                continue
            }
            let info = g.checkWinWith(o.seat, pd.tile, false, true)
            if info.win {
                pd.options[o.seat] = [.hu, .pass]
            }
        }
        if pd.options.isEmpty {
            doBuGang(p, code)
            return
        }
        g.pending = pd
        g.phase = .qiangGang
        g.turnToken += 1
        g.aiFlow.scheduleTimeout()
        g.aiFlow.maybeTriggerAi()
    }
}
