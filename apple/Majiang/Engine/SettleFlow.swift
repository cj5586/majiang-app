//
//  SettleFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.SettleFlow（312 行，package 级 class）。
//  结算：胡牌、荒庄、局末清花。算钱的部分见 ScoreBook。
//  这里只做「这一局怎么收场」：亮牌、记账、把结果塞回 Game。
//

import Foundation

final class SettleFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 吃 / 碰 后由该玩家出牌
    func enterClaimTurn(_ seat: Int) {
        g.currentSeat = seat
        g.phase = .turn
        g.lastDrawTile = nil
        g.lastGangSeat = -1
        g.turnToken += 1
        g.aiFlow.scheduleTimeout()
        g.aiFlow.maybeTriggerAi()
    }

    /// 局末还没扭的花牌：自动按明花结算，分不能漏（口径跟手动扭花一致：gain 是每家付多少）
    func settleLeftFlowers() {
        for p in g.players {
            let flowerCount = p.flowers.count
            if flowerCount <= 0 {
                continue
            }
            // 一张算明花、两张及以上一起算暗花；per 是「每家」付的分，不是单价
            let per = flowerCount >= 2 ? NiuRules.darkFlowerPer : NiuRules.flowerPer
            let gain = per
            for other in g.players where other.seat != p.seat {
                let pay = ScoreBook.dealerDouble(gain, payer: other.seat, receiver: p.seat, dealer: g.dealerSeat)
                other.addScore(-pay)
                other.flowerScore -= pay
                p.addScore(pay)
                p.flowerScore += pay
            }
            g.log(p.name + " 局末清花 " + String(flowerCount) + " 张，"
                  + (per >= NiuRules.darkFlowerPer ? "暗花，" : "明花，")
                  + (p.seat == g.dealerSeat
                     ? "庄家收，三家各付 " + String(gain * 2) + " 分"
                     : "每家 " + String(gain) + " 分，庄家付 " + String(gain * 2) + " 分"))
            for t in p.flowers {
                // 清花是「亮出来」，手牌里那张也一并拿掉；局已结束不再补牌
                if let index = p.hand.firstIndex(where: { $0 === t }) {
                    p.hand.remove(at: index)
                }
                p.flowersOut.append(t)
            }
            p.flowers.removeAll()
        }
    }

    func settleHu(_ winners: [Int], _ fromSeat: Int, _ winTile: TileItem?, _ qiangGang: Bool) {
        let res = GameResult()
        // 先按手里的牌判定胡牌（春夏两张花可以做将，清花会把手里的花拿走，所以必须判在前面）
        var winInfos: [Int: WinInfo] = [:]
        for winnerSeat in winners {
            let info = g.checkWinWith(winnerSeat, winTile, fromSeat < 0, qiangGang)
            if info.win {
                winInfos[winnerSeat] = info
            }
        }
        settleLeftFlowers()
        // deltas 记本局净变化：花牌分、杠分当场已结清算在里面，这里再叠上胡牌这一下的收支
        var deltas = [0, 0, 0, 0]
        for p in g.players {
            deltas[p.seat] += p.score
        }
        var sb = ""
        for winnerSeat in winners {
            guard let info = winInfos[winnerSeat] else {
                continue
            }
            let wp = g.players[winnerSeat]
            let score = info.score
            let pays = ScoreBook.huPays(score, winner: winnerSeat, fromSeat: fromSeat, dealer: g.dealerSeat)
            var whoPays = ""
            var income = 0
            for o in g.players {
                let pay = pays[o.seat]
                if pay <= 0 {
                    continue
                }
                deltas[o.seat] -= pay
                income += pay
                if whoPays.isEmpty == false {
                    whoPays += "、"
                }
                whoPays += (o.seat == g.dealerSeat ? "庄家" : o.name) + " " + String(pay)
            }
            deltas[winnerSeat] += income
            let payText = fromSeat < 0
                ? "自摸，各家付 " + whoPays + "，共进 " + String(income) + " 分"
                : (fromSeat == g.dealerSeat ? "庄家点炮" : g.players[fromSeat].name + " 点炮")
                  + "，付 " + String(income) + " 分"
            let win = GameResult.Winner()
            win.seat = winnerSeat
            win.name = wp.name
            win.types = info.types
            win.base = info.base
            win.multiplier = info.multiplier
            win.score = score
            win.selfDraw = fromSeat < 0
            win.fromSeat = fromSeat
            win.fromName = fromSeat < 0 ? "自摸" : g.players[fromSeat].name
            win.winTile = winTile?.code ?? -1
            win.payText = payText
            // 第 X 手：melds + discards + 1（最后胡这一下）。扭牌不进 melds / discards，自动被排除
            let handTurn = wp.melds.count + wp.discards.count + 1
            win.handTurn = max(1, handTurn)
            res.winners.append(win)
            // 接炮胡的那张牌不在手里，亮牌时补上
            if fromSeat >= 0, let tile = winTile {
                g.winTiles[winnerSeat] = tile
            }
            sb += wp.name + "：" + payText
                + "，牌型：" + SettleFlow.joinTypes(info.types)
                + "，底分 " + String(info.base)
                + "，倍数 ×" + String(info.multiplier) + "；"
            g.log(wp.name + " 胡牌！" + SettleFlow.joinTypes(info.types) + "，" + payText)
        }
        if res.winners.isEmpty {
            settleDraw()
            return
        }
        res.drawGame = false
        res.deltas = deltas
        // 本局的花杠净分（当场结清那部分）与胡牌这一下的进出分开记
        var flushDeltas = [0, 0, 0, 0]
        var huDeltas = [0, 0, 0, 0]
        for p in g.players {
            flushDeltas[p.seat] = p.score
            huDeltas[p.seat] = deltas[p.seat] - flushDeltas[p.seat]
        }
        res.flushDeltas = flushDeltas
        res.huDeltas = huDeltas
        // 再把「花」和「杠」分开记一份：结算面板要能说清楚那笔花分是哪几张花牌来的
        var flowerDeltas = [0, 0, 0, 0]
        var gangDeltas = [0, 0, 0, 0]
        for p in g.players {
            flowerDeltas[p.seat] = p.flowerScore
            gangDeltas[p.seat] = p.gangScore
        }
        res.flowerDeltas = flowerDeltas
        res.gangDeltas = gangDeltas
        var handTurns = [0, 0, 0, 0]
        for p in g.players {
            handTurns[p.seat] = max(1, p.melds.count + p.discards.count + 1)
        }
        res.handTurns = handTurns
        res.summary = sb
        finish(res)
    }

    func settleDraw() {
        settleDraw("荒庄：牌墙已摸完，本局无人胡牌"
                   + (g.settings.huangZhuangDouble ? "，下局胡牌翻倍" : "，庄家连庄"))
    }

    /// 房间散场（最后一个真人走了）：这一局没打完就被收掉，也得把局内的花分 / 杠分 / 当前进出结进账本。
    /// BUG-046：以前散场直接 abort()，分停在上一手，等于这一局白打。这里沿用荒庄那一套算法，只换文案。
    func settleForClose(_ summary: String) {
        settleDraw(summary)
    }

    /// 荒庄结算：没人胡牌时按听牌 / 花牌等规则算分并收尾
    private func settleDraw(_ summary: String) {
        let res = GameResult()
        res.drawGame = true
        settleLeftFlowers()
        var deltas = [0, 0, 0, 0]
        for p in g.players {
            deltas[p.seat] = p.score
        }
        res.deltas = deltas
        // 荒庄没有胡牌分，整局进出都是花杠那部分
        res.flushDeltas = deltas
        res.huDeltas = [0, 0, 0, 0]
        var flowerDeltas = [0, 0, 0, 0]
        var gangDeltas = [0, 0, 0, 0]
        for p in g.players {
            flowerDeltas[p.seat] = p.flowerScore
            gangDeltas[p.seat] = p.gangScore
        }
        res.flowerDeltas = flowerDeltas
        res.gangDeltas = gangDeltas
        var drawHandTurns = [0, 0, 0, 0]
        for p in g.players {
            drawHandTurns[p.seat] = max(1, p.melds.count + p.discards.count + 1)
        }
        res.handTurns = drawHandTurns
        res.summary = summary
        g.log(summary)
        finish(res)
    }

    func finish(_ res: GameResult) {
        // 注意：phase = FINISHED 必须放在 result 赋值之后，不能反过来！
        // 否则中间这一段是一个窗口：房主被杀后加入者 restore 会看到 phase=FINISHED 但 result=nil，
        // 前端 renderResult 的 gate 命中 → 结算页 hide → 玩家卡死在「本局结束」。
        g.pending = nil
        g.deadline = 0
        g.turnToken += 1
        // 一局结束后四家的牌都亮出来（接炮胡的那张也补到手里）
        g.revealHands.removeAll()
        for p in g.players {
            var hand = p.hand
            if let extra = g.winTiles[p.seat] {
                hand.append(extra)
            }
            // BUG-021：没扭出去的花牌不在 hand 里（在 flowers），花牌作将的那两张
            // 在结算页会整张消失。亮牌阶段把花牌一并列出来，谁家的花都看得见。
            hand.append(contentsOf: p.flowers)
            g.revealHands[p.seat] = hand
        }
        let alreadyIn = res.flushDeltas
        for p in g.players {
            let seat = p.seat
            let delta = res.deltas[seat]
            // 杠分 / 花分是「当场进账」的，addScore 已经把本局分和累计分一起动过了；
            // 这里如果直接 totalScore += delta，那部分就被算了两遍。
            // 先把局内已进账的那一截退掉，再按本局最终净变化加一次。
            let already = alreadyIn[seat]
            p.score = delta
            p.totalScore = p.totalScore - already + delta
        }
        // 分数见底的玩家：需要补分才能继续下一局（iOS 付费版没有看广告/充值这条路）
        for p in g.players where p.totalScore <= 0 {
            res.bankruptSeats.append(p.seat)
        }
        // BUG-057：零和体检。四家净变化加起来必须是 0。
        // BUG-062：单人提示线按本局最大赢家现算 —— 牌越大线越高，真正的重复落账照样越线。
        var handLimit = ScoreAudit.maxHandDelta
        for w in res.winners {
            handLimit = max(handLimit, w.score * 6 + 200)
        }
        if let audit = ScoreAudit.check(res.deltas, handLimit) {
            g.log(audit)
        }
        // 先 setResult，再 setPhase —— 原子一致，snapshot 抓不到半成品
        g.result = res
        g.phase = .finished
    }

    /// 把牌型名拼成「A + B」的串
    private static func joinTypes(_ types: [String]) -> String {
        var sb = ""
        for type in types {
            if sb.isEmpty == false {
                sb += " + "
            }
            sb += type
        }
        return sb
    }
}
