//
//  TurnFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.TurnFlow（262 行，package 级 class）。
//  摸牌 / 出牌 / 本人能做的动作（打牌、胡、杠、扣听、扭花扭牌）。
//  出牌之后进入 ResponseFlow；杠补牌从牌尾摸，普通摸牌从牌墙正面摸。
//

import Foundation

final class TurnFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    func beginTurn(_ seat: Int, _ fromGang: Bool) {
        // 杠补牌从牌尾摸（与四风扭一致），普通摸牌从牌墙正面摸
        beginTurn(seat, fromGang, fromGang)
    }

    func beginTurn(_ seat: Int, _ fromGang: Bool, _ fromTail: Bool) {
        let p = g.players[seat]
        g.currentSeat = seat
        g.pending = nil
        g.lastGangSeat = fromGang ? seat : -1
        g.lastDrawFromGang = fromGang
        let drawn: TileItem?
        if fromTail {
            drawn = g.wall?.drawFromTail()
        } else {
            drawn = g.wall?.draw()
        }
        guard let t = drawn else {
            g.settleFlow.settleDraw()
            return
        }
        g.lastDrawTile = t
        p.addTile(t)
        if Tile.isFlower(t.code) {
            // 扭花得玩家自己点：手里攥着单张花时可以不扭，等再摸一张凑成暗花（每家 2 分）
            if p.flowers.count > 1 {
                g.log(p.name + " 摸到花牌「" + t.name + "」，现在 " + String(p.flowers.count)
                      + " 张花可以一起扭（暗花，每家 2 分）")
            } else {
                g.log(p.name + " 摸到花牌「" + t.name + "」，可以扭花（明花，每家 1 分）")
            }
        }
        p.sortHand()
        // 摸到第四张混牌：四混满贯当场胡牌，本局直接结束
        if g.settleFourHun(seat) {
            return
        }
        g.phase = .turn
        g.log(p.name + " 摸牌，剩余 " + String(g.wall?.remaining() ?? 0) + " 张")
        p.drawnOnce = true
        // 扣了听是自动打法，玩家没机会点「扭花」：摸到花就替他扭掉。
        // 花牌打不出去，压着又占一张手牌的位置，扣听的人会卡死在这张花上
        if p.tingLocked && !p.flowers.isEmpty {
            g.niuFlow.doNiuHua(p)
            if g.result != nil {
                return
            }
        }
        // 扣听玩家：摸到什么打什么。摸完一定是 3n+2，所以用 % 3 判断而不是写死 14
        if p.tingLocked && p.hand.count % 3 == 2 {
            let selfWin = g.checkWinWith(seat, nil, true, false)
            if selfWin.win {
                g.settleFlow.settleHu(g.single(seat), -1, nil, false)
                return
            }
            var discard: TileItem? = nil
            if let last = g.lastDrawTile {
                discard = p.findById(last.id)
            }
            if discard == nil {
                discard = firstPlayable(p)
            }
            guard let tile = discard else {
                return
            }
            scheduleTingDiscard(seat, tile)
            return
        }
        g.aiFlow.scheduleTimeout()
        g.aiFlow.maybeTriggerAi()
    }

    /// 扣听玩家「摸什么打什么」，隔一小会儿再打。
    /// 以前是同步出牌，一个请求里能把好几张连着打完，前端看着像「一次出了好几张」。
    private func scheduleTingDiscard(_ seat: Int, _ tile: TileItem) {
        let token = g.turnToken
        let gap = g.players[seat].ai ? Game.drawPauseMs : Game.tingDiscardGapMs
        let task: () -> Void = { [weak self] in
            guard let self = self else { return }
            objc_sync_enter(self.g.lock)
            if self.g.turnToken != token || self.g.phase != .turn || self.g.currentSeat != seat
                || !self.g.players[seat].hand.contains(where: { $0 === tile }) {
                objc_sync_exit(self.g.lock)
                return
            }
            self.g.turnFlow.doDiscard(seat, tile, true)
            objc_sync_exit(self.g.lock)
        }
        guard let scheduler = g.scheduler else {
            task()
            return
        }
        scheduler.asyncAfter(deadline: .now() + .milliseconds(gap), execute: task)
    }

    /// 手牌里第一张能打出去的牌（花牌打不出去，只能扭）
    private func firstPlayable(_ p: GamePlayer) -> TileItem? {
        return p.hand.first { !Tile.isFlower($0.code) }
    }

    func doDiscard(_ seat: Int, _ tile: TileItem?, _ auto: Bool) {
        let p = g.players[seat]
        // 花牌不能当普通牌打出去：要么留在手上等春夏成对做将，要么点「扭花」亮出去算分
        guard let tile = tile, !Tile.isFlower(tile.code) else {
            return
        }
        if !p.removeTileById(tile.id) {
            return
        }
        // 第一张牌一落地，东南西北 / 幺鸡东南 / 中发白 就再也开不了新组了（之后只剩续扭）。
        // 放在这里而不是动作入口：扣听、超时自动出牌也走这条路
        p.firstDraw = false
        p.discards.append(tile)
        // 同时记进公共牌河：前端只画这一条，不区分是谁打的
        g.discardLine.append(tile)
        // 记录「本局已经有人出过牌」；扭牌开新组看的是各自 firstDraw，不受这个影响
        g.anyDiscard = true
        g.lastDiscardSeat = seat
        g.lastDiscardTile = tile
        g.lastDrawTile = nil
        // 类型打上 DISCARD：回放的「从第一手出牌切入」按这个字段定位，不再正则匹配「打出」二字
        g.log(p.name + (auto ? " 自动打出「" : " 打出「") + tile.name + "」", "DISCARD")
        // 放在 finally、但 Swift 没有 finally 的早退语义，所以这里显式复位
        if g.responseFlow.prepareResponses(seat, tile) {
            g.noChiOnDiscard = false
            return
        }
        g.noChiOnDiscard = false
        g.turnToken += 1
        g.pending = nil
        g.phase = .turn
        beginTurn((seat + 1) % 4, false)
    }

    /// 轮到本人时能做的动作
    func handleTurnAction(_ p: GamePlayer, _ action: Action) -> Bool {
        switch action.type {
        case .discard:
            var tile = p.findById(action.tileId)
            if tile == nil && action.tileCode > 0 {
                // id 对不上（前端拿到的是旧 id）时，按牌面兜底找一张，别让玩家卡着出不了牌
                tile = p.hand.first { $0.code == action.tileCode }
            }
            guard let found = tile, !Tile.isFlower(found.code) else {
                // 花牌打不出去：要么扭出去算分，要么留在手上等春夏成对做将
                return false
            }
            p.firstDraw = false
            g.turnToken += 1
            doDiscard(p.seat, found, action.auto)
            return true

        case .hu:
            // 碰 / 吃 完这一手没有摸牌，只能出牌；这种情况下点胡一律拒绝
            if g.lastDrawTile == nil {
                g.log(p.name + " 点胡被拒：这一巡没摸牌，碰 / 吃 后只能出牌")
                return false
            }
            let info = g.checkWinWith(p.seat, nil, true, false)
            if !info.win {
                return false
            }
            g.turnToken += 1
            g.settleFlow.settleHu(g.single(p.seat), -1, nil, false)
            return true

        case .anGang:
            let code = action.tileCode
            // 扣听之后手牌锁死：不能换、不能吃、不能碰、不能杠
            if p.tingLocked || g.isHunCode(code) || p.countCode(code) < 4 {
                return false
            }
            g.turnToken += 1
            g.claimFlow.doAnGang(p, code)
            return true

        case .buGang:
            let code = action.tileCode
            // 扣听之后手牌锁死，续杠也要拦掉
            if p.tingLocked || g.isHunCode(code) || !g.hasPeng(p, code) || p.countCode(code) < 1 {
                return false
            }
            g.turnToken += 1
            g.claimFlow.offerQiangGang(p, code)
            return true

        case .niuHua:
            if p.flowers.isEmpty {
                return false
            }
            g.turnToken += 1
            g.niuFlow.doNiuHua(p)
            return true

        case .niuWind:
            return g.niuFlow.doNiu(p, NiuRules.wind4, .niuWind)

        case .niuJiDongNan:
            return g.niuFlow.doNiu(p, NiuRules.jiDongNan, .niuJiDongNan)

        case .niuZfb:
            return g.niuFlow.doNiu(p, NiuRules.zfb, .niuZfb)

        case .niuMore:
            return g.niuFlow.doNiuMore(p, action.tileCode)

        case .ting:
            if !g.settings.kouTing || p.ting {
                return false
            }
            guard let tile = p.findById(action.tileId), g.canTingOnDiscard(p.seat, tile) else {
                // 花牌打不出去，也不能拿来扣听
                return false
            }
            p.ting = true
            p.tingLocked = true
            // 这句话里别出现「胡」字：前端会把含「胡」的日志当成胡牌事件
            g.log(p.name + " 扣听！整手牌扣倒，此后摸什么打什么")
            p.firstDraw = false
            g.turnToken += 1
            doDiscard(p.seat, tile, action.auto)
            return true

        default:
            return false
        }
    }
}
