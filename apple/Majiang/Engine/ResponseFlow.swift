//
//  ResponseFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.ResponseFlow（221 行，package 级 class）。
//  响应窗口：一张牌打出去以后，谁可以吃碰杠胡、按什么优先级抢、都放弃了怎么办。
//
//  优先级：胡 > 杠 / 碰 > 吃，同级按出牌人逆时针最近者优先；胡只算一家，谁先点胡谁截胡，不等别人。
//

import Foundation

final class ResponseFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 计算响应的可选操作，若有响应则进入 RESPONSE 阶段
    func prepareResponses(_ discardSeat: Int, _ tile: TileItem) -> Bool {
        let pd = Game.Pending()
        pd.discardSeat = discardSeat
        pd.tile = tile
        pd.code = tile.code
        for p in g.players {
            if p.seat == discardSeat {
                continue
            }
            let opts = optionsForDiscard(p, tile, discardSeat)
            if !opts.isEmpty {
                pd.options[p.seat] = opts.union([.pass])
            }
        }
        if pd.options.isEmpty {
            return false
        }
        g.pending = pd
        g.phase = .response
        g.turnToken += 1
        g.aiFlow.scheduleTimeout()
        g.aiFlow.maybeTriggerAi()
        return true
    }

    /// 某玩家对打出的牌可以做什么
    func optionsForDiscard(_ p: GamePlayer, _ tile: TileItem, _ discardSeat: Int) -> Set<Action.Kind> {
        var opts: Set<Action.Kind> = []
        let code = tile.code
        let isHun = g.settings.hunEnabled && code == g.hunCode
        // 胡
        let canHu = canHuOnDiscard(p, tile)
        if canHu {
            opts.insert(.hu)
        }
        // 混牌、花牌不能吃碰杠；已扣听的玩家只能胡
        if isHun || Tile.isFlower(code) || p.tingLocked {
            return opts
        }
        // 2.0.0 修 BUG-015：杠/碰都要先看副露数。四副露（手把一）时再碰/杠会把手牌打到 0 张，
        // enterClaimTurn 无牌可打、超时分支空手牌直接 return，整局就卡死在这家。
        // 2.0.113：能胡就只给「胡」 —— 胡优先，别让人先杠完再发现要胡。
        if !canHu && p.countCode(code) >= 3 && p.hand.count % 3 == 1 && p.melds.count < 4 {
            opts.insert(.gang)
        }
        // 能胡就别再给碰 / 吃
        if !canHu && p.countCode(code) >= 2 && p.hand.count % 3 == 1 && p.melds.count < 4 {
            opts.insert(.peng)
        }
        if !canHu && g.settings.allowChi && !g.noChiOnDiscard && p.seat == (discardSeat + 1) % 4
            && !HandShape.chiCombinations(g.claimCounts(p), code).isEmpty
            && p.melds.count < 4 {
            opts.insert(.chi)
        }
        return opts
    }

    /// 判断某家能不能胡别人打出的这张牌
    private func canHuOnDiscard(_ p: GamePlayer, _ tile: TileItem) -> Bool {
        if g.settings.selfDrawOnly {
            return false
        }
        if p.hand.count % 3 != 1 {
            return false
        }
        let info = g.checkWinWith(p.seat, tile, false, false)
        return info.win
    }

    func handleResponseAction(_ seat: Int, _ action: Action) -> Bool {
        guard let pd = g.pending, pd.options[seat] != nil, pd.responses[seat] == nil else {
            return false
        }
        guard let allowed = pd.options[seat], allowed.contains(action.type) else {
            return false
        }
        pd.responses[seat] = action.type
        if action.type == .chi {
            pd.chiChoices[seat] = action.chiIndex
        }
        if action.type == .hu {
            resolveResponses()
            return true
        }
        if allResponded() {
            resolveResponses()
        }
        return true
    }

    /// 判断所有该响应的人是不是都已经表态（胡 / 碰 / 杠 / 过）
    private func allResponded() -> Bool {
        guard let pd = g.pending else {
            return false
        }
        return pd.responses.count >= pd.options.count
    }

    func resolveResponses() {
        guard let pd = g.pending, let claimedTile = pd.tile else {
            return
        }
        g.pending = nil
        g.turnToken += 1
        // 没有一炮多响：先点胡的那一家截胡，其余人不再结算
        var huSeats: [Int] = []
        for (seat, kind) in pd.responses where kind == .hu {
            huSeats.append(seat)
        }
        if huSeats.isEmpty == false {
            g.settleFlow.settleHu(g.single(huSeats[0]), pd.qiangGang ? pd.gangSeat : pd.discardSeat,
                                  claimedTile, pd.qiangGang)
            return
        }
        // 杠 > 碰 > 吃，同级逆时针最近者优先
        var bestSeat = -1
        var best: Action.Kind? = nil
        for index in 1...3 {
            let relativeSeat = (pd.discardSeat + index) % 4
            guard let t = pd.responses[relativeSeat] else {
                continue
            }
            let pr = priority(t)
            if pr == 0 {
                continue
            }
            if best == nil || pr > priority(best!) {
                best = t
                bestSeat = relativeSeat
            }
        }
        if bestSeat >= 0, let chosen = best {
            if pd.qiangGang {
                // 抢杠窗口全部放弃 → 继续补杠
                g.claimFlow.doBuGang(g.players[pd.gangSeat], pd.code)
                return
            }
            if chosen == .gang {
                g.claimFlow.doMingGang(g.players[bestSeat], claimedTile, pd.discardSeat)
            } else if chosen == .peng {
                g.claimFlow.doPeng(g.players[bestSeat], claimedTile, pd.discardSeat)
            } else {
                let chiIndex = pd.chiChoices[bestSeat] ?? 0
                g.claimFlow.doChi(g.players[bestSeat], claimedTile, pd.discardSeat, chiIndex)
            }
            return
        }
        if pd.qiangGang {
            g.claimFlow.doBuGang(g.players[pd.gangSeat], pd.code)
            return
        }
        g.phase = .turn
        g.turnFlow.beginTurn((pd.discardSeat + 1) % 4, false)
    }

    /// 响应优先级：胡 > 杠 / 碰 > 吃。多人同时要同一张牌时按这个排先后。
    private func priority(_ t: Action.Kind) -> Int {
        switch t {
        case .hu:
            return 3
        case .gang, .peng:
            return 2
        case .chi:
            return 1
        default:
            return 0
        }
    }
}
