//
//  DealFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.DealFlow（281 行，package 级 class）。
//  发牌阶段：开局摇两把骰子定开门、数留墩，然后一批一批地把牌发到各家手里。
//  只负责「抓牌」这一段过场：谁、什么时候、抓几张；摸打和结算都交回 Game。
//
//  与 Game.swift 的接口约定（移植 Game 时照这个写，别改名）：
//  · g.phase / g.turnToken / g.dealStep / g.dealSeat / g.dealBatch / g.dealPlan
//  · g.openDiceA / g.openDiceB / g.openSeat / g.dealDice2A / g.dealDice2B / g.dealTotalStacks
//  · g.dealerExtraTile / g.lastDrawTile / g.firstTurnOfGame
//  · g.scheduler（DispatchQueue?）、g.aiDelayMs、g.lock、g.aiFlow
//

import Foundation

final class DealFlow {

    /// 发牌过场：先等摇骰开门的动画播完（两把骰子 + 庄家在牌桌上念一句顺口溜），再一批一批地抓。
    /// 前端约 4.6 秒（1560ms 摇骰 + 3000ms 说话框），这里留到 6.4 秒，抓牌落在说话框收完之后。
    private static let firstDelayMs: Int = 6400
    /// 两批之间隔多久：必须明显长于前端轮询（抓牌阶段 180ms），
    /// 否则一次轮询跨过两批，牌墙一下少四叠、手牌一下长 8 张，看着就像「一次抓四叠」。
    private static let stepMs: Int = 620
    /// 最后一批抓完再停一下，别让牌「啪」一下全到位
    private static let finishMs: Int = 520

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 抓牌这一段的总开关：能播动画就一批一批来（每批之间停一下），
    /// 测试或不看动画的场合一口气发完，免得外面读到只发了一半的牌。
    func runDeal(_ firstDelayMs: Int) {
        buildDealPlan()
        g.dealStep = 0
        g.dealSeat = g.dealerSeat
        g.dealBatch = 0
        if !pacedDeal() {
            revealAllDealDice()
            if g.settings.fastDeal {
                g.log("精简发牌：不走过场，四家的牌一次发到手")
            } else {
                g.log("开始抓牌：庄家先抓两叠，按逆时针一家两叠连抓三轮，第 4 轮庄家跳牌——隔一叠拿上面那张")
            }
            while g.dealStep < g.dealPlan.count {
                dealOneBatch()
            }
            finishDeal()
            return
        }
        scheduleDealStep(firstDelayMs > 0 ? firstDelayMs : DealFlow.firstDelayMs)
    }

    /// 先按住不搬牌：真人还没点「投骰子」，点了（startDealNow）再开始抓。
    /// 把 turnToken 推一下作废已经排着的那次调度，否则到点它自己就抓起来了 ——
    /// 玩家看着就是「我还没投骰，牌已经发完了」。
    func holdDeal() {
        if g.phase != .deal {
            return
        }
        g.turnToken += 1
    }

    /// 真人点了「投骰子」：不再死等开盘延时，按骰子动画的时长开始搬牌。
    /// 先把 turnToken 推一下作废已经排着的那次调度，否则两个定时任务都会来发牌，牌就发重了。
    func startDealNow(_ firstDelayMs: Int) {
        if g.phase != .deal {
            return
        }
        g.turnToken += 1
        scheduleDealStep(firstDelayMs > 0 ? firstDelayMs : DealFlow.firstDelayMs)
    }

    /// 开局摇骰开门（每局都摇）：庄家先摇两颗，点数之和从自己算第 1 家、
    /// 按行牌顺序数过去，数到的那家再摇两颗；两把合计就是从开门家门前数过去的叠数。
    func rollDealDice() {
        g.openDiceA = g.random.nextInt(6) + 1
        g.openDiceB = g.random.nextInt(6) + 1
        let sum1 = g.openDiceA + g.openDiceB
        g.openSeat = ((g.dealerSeat + sum1 - 1) % 4 + 4) % 4
        g.dealDice2A = g.random.nextInt(6) + 1
        g.dealDice2B = g.random.nextInt(6) + 1
        g.dealTotalStacks = sum1 + g.dealDice2A + g.dealDice2B
        g.openDice1Shown = false
        g.openDice2Shown = false
        g.dealDice1Logged = false
        g.dealDice2Logged = false
    }

    /// 开门第一把的日志：庄家摇两颗、数到第几家，由那家再摇。
    /// 等这一把真摇出来再写，不然玩家还没点，日志区就已经写着「庄家摇骰 3+4=7」，前后矛盾。
    func logDealDice1() {
        if g.dealDice1Logged {
            return
        }
        g.dealDice1Logged = true
        let sum1 = g.openDiceA + g.openDiceB
        g.log("庄家 " + g.players[g.dealerSeat].name + " 摇骰 " + String(g.openDiceA) + " + " + String(g.openDiceB)
              + " = " + String(sum1)
              + "，从自己数到第 " + String((sum1 - 1) % 4 + 1) + " 家（" + g.players[g.openSeat].name
              + "），由它再摇一次")
    }

    /// 开门第二把的日志：那家再摇一次，两把合计就是从它门前数过去的叠数
    func logDealDice2() {
        if g.dealDice2Logged {
            return
        }
        g.dealDice2Logged = true
        g.log(g.players[g.openSeat].name + " 摇骰 " + String(g.dealDice2A) + " + " + String(g.dealDice2B) + " = "
              + String(g.dealDice2A + g.dealDice2B) + "，两把合计 " + String(g.dealTotalStacks)
              + " 叠：从 " + g.players[g.openSeat].name + " 门前的牌数过 " + String(g.dealTotalStacks)
              + " 叠（这几叠留作牌尾），庄家从第 " + String(g.dealTotalStacks + 1) + " 叠开始抓")
        // 座次是逆时针（庄家→下家→对家→上家），牌墙却是顺时针被吃掉的，两者反着来
        var cw = ""
        var ccw = ""
        for seatIndex in 0..<4 {
            if seatIndex > 0 {
                cw += " → "
                ccw += " → "
            }
            cw += g.players[((g.openSeat - seatIndex) % 4 + 4) % 4].name
            ccw += g.players[((g.dealerSeat + seatIndex) % 4 + 4) % 4].name
        }
        g.log("牌墙走向：从 " + g.players[g.openSeat].name + " 的墙开门，顺时针依次 " + cw
              + "；抓牌顺序是逆时针 " + ccw)
    }

    /// 两把骰子一起亮（不看动画的场合：骰子直接算摇完，日志一次补全）
    func revealAllDealDice() {
        g.openDice1Shown = true
        g.openDice2Shown = true
        logDealDice1()
        logDealDice2()
    }

    /// 发牌计划：前 3 轮每家 4 张，第 4 轮庄家跳牌 2 张、其余三家各 1 张，合计 53 张。
    /// 每项是 [发给谁, 几张, 是不是跳牌那一批]
    func buildDealPlan() {
        g.dealPlan.removeAll()
        for _ in 0..<3 {
            for seatIndex in 0..<4 {
                g.dealPlan.append([(g.dealerSeat + seatIndex) % 4, 4, 0])
            }
        }
        g.dealPlan.append([g.dealerSeat, 2, 1])
        for i in 1..<4 {
            g.dealPlan.append([(g.dealerSeat + i) % 4, 1, 0])
        }
    }

    /// 发牌要不要一批一批地走：只有真人对局（有动画节奏）才走，测试里一口气发完。
    /// 开了「精简发牌」也不走：牌桌是精简布局、牌墙根本看不见，一家一家抓只是让玩家多等十几秒。
    /// 这一行日志是排查「抓牌少了几手 / 牌墙少抓两轮」时的第一个落点，别删。
    func pacedDeal() -> Bool {
        let fast = g.settings.fastDeal
        let paced = !fast && g.scheduler != nil && g.aiDelayMs > 0 && g.aiDelayMs <= 3000
        Log.info("Deal", "发牌方式 fastDeal=\(fast) aiDelayMs=\(g.aiDelayMs) "
            + "scheduler=\(g.scheduler != nil) → \(paced ? "分批" : "一次发完")")
        return paced
    }

    /// 发一批：这几张从牌头抓，抓完牌墙正面就少几张，前端看得见牌墙在少、那家的牌在长
    func dealOneBatch() {
        if g.dealStep < 0 || g.dealStep >= g.dealPlan.count {
            return
        }
        let batch = g.dealPlan[g.dealStep]
        let p = g.players[batch[0]]
        // 庄家第 4 轮跳牌：第一张照常拿牌头那一叠的上面一张，第二张隔开一整叠再拿上面一张，
        // 中间那叠一张不动 —— 牌墙上会留下一个洞，闲家照样一张一张接着摸
        let jump = batch[2] == 1 && batch[1] > 1
        var got = 0
        for index in 0..<batch[1] {
            let tile: TileItem?
            if jump && index == batch[1] - 1 {
                tile = g.wall?.drawJump()
            } else {
                tile = g.wall?.draw()
            }
            guard let t = tile else {
                break
            }
            p.addTile(t)
            got += 1
            if batch[2] == 1 {
                g.dealerExtraTile = t
            }
        }
        g.dealSeat = batch[0]
        g.dealBatch = got
        g.dealStep += 1
    }

    func scheduleDealStep(_ delay: Int) {
        guard let scheduler = g.scheduler, g.phase == .deal else {
            return
        }
        let token = g.turnToken
        scheduler.asyncAfter(deadline: .now() + .milliseconds(max(1, delay))) { [weak self] in
            guard let self = self else { return }
            self.g.lock.lock()
            self.dealNext(token)
            self.g.lock.unlock()
        }
    }

    /// 一批一批地发牌：每批之间停一下，牌墙一张张少、各家手牌一点点长起来
    func dealNext(_ token: Int) {
        if token != g.turnToken || g.phase != .deal {
            return
        }
        if g.dealStep >= g.dealPlan.count {
            finishDeal()
            return
        }
        if g.dealStep == 0 {
            // 骰子摇完、正式开始搬牌了才写这两行日志
            revealAllDealDice()
            g.log("开始抓牌：庄家先抓两叠，按逆时针一家两叠连抓三轮，第 4 轮庄家跳牌——隔一叠拿上面那张")
        }
        dealOneBatch()
        if g.dealStep >= g.dealPlan.count {
            scheduleDealStep(DealFlow.finishMs)
        } else {
            scheduleDealStep(DealFlow.stepMs)
        }
    }

    /// 抓完了：理牌、记花，接着等庄家摇骰定混（或直接开牌）
    func finishDeal() {
        if g.phase != .deal {
            return
        }
        for p in g.players {
            p.sortHand()
        }
        // 起手花牌一律留在手里，扭不扭玩家自己点「扭花」决定：
        // 单张扭是明花（每家 1 分），攥着等第二张凑暗花（每家 2 分）也是他的账。
        for p in g.players {
            let flowers = p.flowers.count
            if flowers == 1 {
                g.log(p.name + " 起手拿到花牌「" + p.flowers[0].name
                      + "」，可以扭花（再摸一张凑暗花，每家 2 分）")
            } else if flowers > 1 {
                g.log(p.name + " 起手拿到 " + String(flowers) + " 张花牌，可以扭花")
            }
        }
        let left = g.wall?.remaining() ?? 0
        g.log("抓牌结束：庄家 14 张、闲家各 13 张，牌墙剩余 " + String(left) + " 张")
        // 庄家第 14 张是跳牌抓在手里的，不再走摸牌（再摸一张就是 15 张的相公）
        g.lastDrawTile = g.dealerExtraTile
        g.dealerExtraTile = nil
        g.firstTurnOfGame = true
        if g.settings.hunEnabled {
            // 抓完牌先等庄家摇骰定混，摇完由庄家直接出牌（AI 庄家由 AI 流程自动摇）
            g.phase = .rollHun
            g.currentSeat = g.dealerSeat
            g.pending = nil
            g.log("等待庄家 " + g.players[g.dealerSeat].name + " 摇骰定混")
            g.turnToken += 1
            g.aiFlow.scheduleTimeout()
            g.aiFlow.maybeTriggerAi()
            return
        }
        g.enterDealerTurn()
    }
}
