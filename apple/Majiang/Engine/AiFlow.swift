//
//  AiFlow.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.AiFlow（465 行）。
//  电脑与超时：谁该动了、电脑隔多久动手、真人迟迟不动怎么兜底。
//  一切动作最终都回到 Game.act(seat, action)，这里只管「什么时候轮到谁」。
//

import Foundation

final class AiFlow {

    private unowned let g: Game

    init(_ game: Game) {
        self.g = game
    }

    /// 结算后亮牌：这一家本局的手牌（没结算就返回 nil，前端按未亮牌处理）
    func revealHandOf(_ seat: Int) -> [TileItem]? {
        if g.phase != .finished {
            return nil
        }
        return g.revealHands[seat]
    }

    // MARK: - 计时与托管

    /// 单机等真人时的「假死」兜底：3 分钟一点动静都没有，替他走一步。
    /// BUG-068：这个数原来在 AiFlow 和 Room 各写一份，调一方另一方不动；现在只此一处。
    static let idleFallbackMs: Int64 = 180_000
    /// 前端多久没来拉状态就算「人不在」：轮询最快 700ms、单机推送兜底 4 秒，8 秒够宽松
    static let clientAliveMs: Int64 = 8_000

    /// 这一拍是不是在等桌上唯一的那个真人。
    /// 单机局（另外三家都是电脑）里，等多久都不会拖住别人，就不该替他动手。
    /// 人数每拍现算（BUG-068）：联机里别人退出被托管成 AI 后，下一拍就该按单机处理。
    private func waitingOnlyHuman() -> Bool {
        if !g.singleHumanNow() {
            return false
        }
        if g.phase == .turn || g.phase == .rollHun {
            return !g.players[g.currentSeat].ai
        }
        if let pd = g.pending {
            for seat in pd.options.keys where pd.responses[seat] == nil {
                if !g.players[seat].ai {
                    return true
                }
            }
        }
        return false
    }

    /// 桌上唯一那个真人，前端最近还在拉状态吗（8 秒内有过一次）。
    /// 2026-12-07 爸爸定 B：单机自己也读 15 秒，但「读秒」只对正在看牌的人有意义。
    private func singleHumanAttentive() -> Bool {
        if !g.singleHumanNow() {
            return false
        }
        let now = Game.nowMs()
        if g.phase == .turn || g.phase == .rollHun {
            let p = g.players[g.currentSeat]
            return !p.ai && now - p.lastSeen < AiFlow.clientAliveMs
        }
        if let pd = g.pending {
            for seat in pd.options.keys where pd.responses[seat] == nil {
                let p = g.players[seat]
                if !p.ai && now - p.lastSeen < AiFlow.clientAliveMs {
                    return true
                }
            }
        }
        return false
    }

    /// 响应窗口里第一个还没表态的真人座位（托管用；没有就 -1）
    private func firstWaitingHumanSeat() -> Int {
        guard let pd = g.pending else {
            return -1
        }
        for seat in pd.options.keys where pd.responses[seat] == nil {
            if !g.players[seat].ai {
                return seat
            }
        }
        return -1
    }

    /// 新开一个操作窗口：起一只满格的 15 秒表，超时任务也按这 15 秒排。
    func scheduleTimeout() {
        guard g.scheduler != nil, g.phase != .finished else {
            return
        }
        if waitingOnlyHuman() && !singleHumanAttentive() {
            // 单机等真人：不显示读秒（deadline 清 0），但留一只 3 分钟的假死兜底
            g.deadline = 0
            scheduleFallback()
            return
        }
        g.deadline = Game.nowMs() + Int64(g.actionTimeoutSeconds) * 1000
        scheduleAt(g.deadline)
    }

    /// BUG-023：本回合里的小动作（扭花 / 续扭 / 换混）不改倒计时，只按原来那只表的剩余时间补排一次。
    /// 以前这里跟新窗口一样排「从现在起 15 秒」，屏幕倒数归零了任务还挂在那儿，牌桌就不动了。
    func scheduleTimeoutKeepingDeadline() {
        guard g.scheduler != nil, g.phase != .finished else {
            return
        }
        if waitingOnlyHuman() && !singleHumanAttentive() {
            g.deadline = 0
            scheduleFallback()
            return
        }
        let now = Game.nowMs()
        if g.deadline <= now {
            // 已经过点（或本来就没有，比如轮到电脑）才重新起表
            g.deadline = now + Int64(g.actionTimeoutSeconds) * 1000
        }
        scheduleAt(g.deadline)
    }

    /// 把超时任务排到指定时刻：delay 由 deadline 算，不写死秒数。
    /// 同一个窗口里重复排几次也无所谓：先到的动手后 turnToken 就变了，后到的一眼认出自己是旧的。
    private func scheduleAt(_ dueAt: Int64) {
        if waitingOnlyHuman() && !singleHumanAttentive() {
            g.deadline = 0
            scheduleFallback()
            return
        }
        guard let timers = g.timers() else {
            return
        }
        let token = g.turnToken
        let delayMs = max(Int64(0), dueAt - Game.nowMs())
        timers.asyncAfter(deadline: .now() + .milliseconds(Int(delayMs))) { [weak self] in
            guard let self = self else { return }
            objc_sync_enter(self.g.lock)
            self.onTimeout(token, false)
            objc_sync_exit(self.g.lock)
        }
    }

    /// 排一只 3 分钟的假死兜底。不是读秒表：deadline 始终是 0，前端不会出现倒计时。
    private func scheduleFallback() {
        guard let timers = g.timers() else {
            return
        }
        let token = g.turnToken
        timers.asyncAfter(deadline: .now() + .milliseconds(Int(AiFlow.idleFallbackMs))) { [weak self] in
            guard let self = self else { return }
            objc_sync_enter(self.g.lock)
            self.onTimeout(token, true)
            objc_sync_exit(self.g.lock)
        }
    }

    /// 超时：当前玩家随机打出一张牌 / 未响应的玩家自动过
    func onTimeout(_ token: Int) {
        onTimeout(token, false)
    }

    /// 超时（或假死兜底）真的动手
    /// - Parameters:
    ///   - token: 排队时的回合号
    ///   - force: true = 单机局 3 分钟没人动，明知是等真人也替他走一步
    func onTimeout(_ token: Int, _ force: Bool) {
        if token != g.turnToken || g.phase == .finished {
            return
        }
        // 兜一层：单机等真人时，旧任务漏进来一律不许替他出牌；只有假死兜底能越过
        if !force && waitingOnlyHuman() && !singleHumanAttentive() {
            return
        }
        if force && waitingOnlyHuman() {
            // BUG-070：不是替他单独走一步，而是整个人交给电脑托管
            let seat = (g.phase == .turn || g.phase == .rollHun) ? g.currentSeat : firstWaitingHumanSeat()
            if let takeover = g.idleTakeover, seat >= 0 {
                takeover(seat)
                return
            }
            g.log("等你 3 分钟没动静，先替你走一步（回来接着打）")
        }
        if g.phase == .rollHun {
            // 庄家（真人）迟迟不摇，超时自动摇，牌局不卡住
            g.log(g.players[g.currentSeat].name + " 迟迟未摇骰，自动摇骰定混")
            g.doRollHun(g.currentSeat)
        } else if g.phase == .turn {
            let p = g.players[g.currentSeat]
            if p.hand.isEmpty {
                // BUG-017：手里一张牌都没有时无人可出，以前直接 return，整桌永远等下去
                g.log(p.name + " 手里已无牌，本局荒庄")
                g.settleFlow.settleDraw()
                return
            }
            // 2.0.0 修 BUG-016：随机池先剔花牌，否则 doDiscard 直接 return、牌局卡在这一家
            let pool = p.hand.filter { !Tile.isFlower($0.code) }
            if pool.isEmpty {
                // BUG-050：整手只剩花牌（数据异常），没有能打的牌就荒庄收摊
                g.log(p.name + " 手里只剩花牌，本局荒庄")
                g.settleFlow.settleDraw()
                return
            }
            let t = pool[g.random.nextInt(pool.count)]
            // 单机读秒到点：说清楚是「替你打了一张」，别让人以为牌自己飞了
            g.log(g.singleHumanNow() ? "读秒到点，先替你打一张" : p.name + " 操作超时")
            g.turnFlow.doDiscard(g.currentSeat, t, true)
        } else if let pd = g.pending {
            for seat in pd.options.keys where pd.responses[seat] == nil {
                pd.responses[seat] = .pass
                g.log(g.players[seat].name + " 响应超时，自动过")
            }
            g.responseFlow.resolveResponses()
        }
    }

    func remainingSeconds() -> Int {
        if g.phase == .finished || g.deadline <= 0 {
            return 0
        }
        let left = g.deadline - Game.nowMs()
        if left <= 0 {
            return 0
        }
        return Int((left + 999) / 1000)
    }

    func maybeTriggerAi() {
        if g.phase == .finished {
            return
        }
        if g.aiDelayMs <= 0 {
            // 同步模式（测试/无延迟）：用循环驱动，避免递归过深。没有动画可等，摇完混那笔等待直接作废
            g.aiDelayBoostMs = 0
            if g.aiPumping {
                return
            }
            g.aiPumping = true
            defer { g.aiPumping = false }
            var guardCount = 0
            while g.phase != .finished && guardCount < 20000 {
                guardCount += 1
                guard let seat = nextAiSeat() else {
                    break
                }
                let a = Ai.decide(g, seat)
                if a == nil || g.act(seat, a!) == false {
                    // 这一手电脑给不出能执行的动作：先随手打一张再试，
                    // 兜不住才退出循环，否则 phase 停在 TURN，外面只会看到「一局打不完」
                    if fallbackDiscard(seat) {
                        continue
                    }
                    break
                }
            }
            return
        }
        guard let scheduler = g.scheduler else {
            return
        }
        // 电脑刚摸完牌：先让界面上「牌墙少一张、手上多一张」停一下，看清是谁摸的牌，再出牌
        var delay = g.aiDelayMs
        if g.phase == .turn, g.lastDrawTile != nil, g.players[g.currentSeat].ai {
            delay += Int(Game.drawPauseMs)
        }
        // 刚摇完混那一下：等前端的骰子、翻混过场播完再让电脑出手。
        // 只有确实有电脑要动时才等、才清，庄家是真人时这笔等待会把下一手也一起拖慢
        let aiSeats = waitingAiSeats()
        if !aiSeats.isEmpty && g.aiDelayBoostMs > 0 {
            delay += g.aiDelayBoostMs
            g.aiDelayBoostMs = 0
        }
        for seat in aiSeats {
            let token = g.turnToken
            scheduler.asyncAfter(deadline: .now() + .milliseconds(delay)) { [weak self] in
                guard let self = self else { return }
                objc_sync_enter(self.g.lock)
                self.runAi(seat, token)
                objc_sync_exit(self.g.lock)
            }
        }
    }

    /// 当前需要电脑做决定的座位（没有则返回 nil）
    private func nextAiSeat() -> Int? {
        if g.phase == .finished {
            return nil
        }
        if g.phase == .rollHun {
            return g.players[g.currentSeat].ai ? g.currentSeat : nil
        }
        if g.phase == .turn {
            return g.players[g.currentSeat].ai ? g.currentSeat : nil
        }
        if let pd = g.pending {
            for seat in pd.options.keys where g.players[seat].ai && pd.responses[seat] == nil {
                return seat
            }
        }
        return nil
    }

    /// 列出当前正等着电脑出手的座位号
    private func waitingAiSeats() -> [Int] {
        var seats: [Int] = []
        if g.phase == .rollHun {
            // AI 庄家自己摇骰，不用玩家点
            if g.players[g.currentSeat].ai {
                seats.append(g.currentSeat)
            }
        } else if g.phase == .turn {
            if g.players[g.currentSeat].ai {
                seats.append(g.currentSeat)
            }
        } else if let pd = g.pending {
            for seat in pd.options.keys where g.players[seat].ai && pd.responses[seat] == nil {
                seats.append(seat)
            }
        }
        return seats
    }

    func runAi(_ seat: Int, _ token: Int) {
        if token != g.turnToken || g.phase == .finished {
            return
        }
        if g.phase == .rollHun && seat != g.currentSeat {
            return
        }
        if g.phase == .turn && seat != g.currentSeat {
            return
        }
        if g.phase == .response || g.phase == .qiangGang {
            if g.pending == nil || g.pending?.responses[seat] != nil {
                return
            }
        }
        if let a = Ai.decide(g, seat), g.act(seat, a) {
            return
        }
        // 兜底：电脑没给出能执行的动作时，别把牌局晾在这儿等十几秒超时
        fallbackDiscard(seat)
    }

    /// 电脑给不出能执行的动作时，随手打一张能打的牌，别把牌桌晾在 TURN 上。
    /// - Returns: true = 已经替他打出了一张（或已按荒庄收摊）
    @discardableResult
    private func fallbackDiscard(_ seat: Int) -> Bool {
        if g.phase != .turn || seat != g.currentSeat {
            return false
        }
        let player = g.players[seat]
        if player.hand.isEmpty {
            // 一张牌都没有：没人能出，按荒庄收摊（和超时兜底同一口径）
            g.log(player.name + " 手里已无牌，本局荒庄")
            g.settleFlow.settleDraw()
            return true
        }
        if let t = player.hand.first(where: { !Tile.isFlower($0.code) }) {
            g.turnFlow.doDiscard(seat, t, true)
            return true
        }
        // 整手只剩花牌：花牌打不出去，再等下去就是死锁，本局按荒庄收
        g.log(player.name + " 手里只剩花牌，本局荒庄")
        g.settleFlow.settleDraw()
        return true
    }
}
