//
//  Game.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.Game（1194 行）。
//  一局麻将（青岛麻将）的完整规则与流程：
//  发牌 → 庄家 14 张 → 摸牌/出牌/响应（吃碰杠胡）→ 胡牌或荒庄结算。
//  每个操作窗口都有时间限制（默认 15 秒），超时自动随机出一张牌 / 自动过。
//
//  与 Java 的几点差异（都是 Swift 语言层，不是规则层）：
//  · Java 的 ScheduledExecutorService 换成 DispatchQueue（scheduler 走 AI/骰子节奏，timerScheduler 专管超时判负）；
//  · Java 的 synchronized(lock) 换成 objc_sync_enter/exit 同一把 NSObject 锁；
//  · Java 的 Set<Action.Type> 用 Swift Set 代替 —— **注意 Swift 的 Set 无序**，
//    Java 那边是 LinkedHashSet，前端如果靠顺序摆按钮，这里要改成有序结构（待接 GameView 时确认）。
//

import Foundation

final class Game {

    enum Phase: Int {
        /// 摇骰开门、一批一批地抓牌（这一阶段没人能动手，纯过场）
        case deal = 0
        /// 发完牌，等庄家摇骰定混（摇完才摸第 14 张）
        case rollHun = 1
        /// 等待当前玩家操作（出牌 / 杠 / 胡…）
        case turn = 2
        /// 等待其他玩家响应打出的牌
        case response = 3
        /// 等待抢杠胡响应
        case qiangGang = 4
        /// 已结算
        case finished = 5
    }

    /// 数牌花色名，平度 8 张的提示要说出是哪一门
    private static let suitNames = ["万子", "条子", "筒子"]

    /// 牌墙：138 张 = 69 叠。庄家门前 18 叠，其余三家各 17 叠。
    static let wallStacksPerSide = 17
    static let wallStacksDealerSide = 18
    static let wallTotalStacks = wallStacksDealerSide + wallStacksPerSide * 3

    /// 电脑摸完牌后额外停一下（毫秒）：界面上看得见牌墙少一张、手上多一张，再出牌
    static let drawPauseMs: Int64 = 620
    /// 摇完混后电脑额外要等的毫秒数：前端那段过场是「转骰子约 1.2 秒 → 亮出点数 → 停 1.6 秒翻混牌」
    static let hunAnimMs: Int = 2000
    /// 扣听玩家「摸什么打什么」的出手间隔（毫秒）
    static let tingDiscardGapMs: Int64 = 520

    static func nowMs() -> Int64 {
        return Int64(Date().timeIntervalSince1970 * 1000)
    }

    let settings: GameSettings
    let players: [GamePlayer]
    let scheduler: DispatchQueue?
    /// BUG-038：超时判负用的计时池，与 AI / 骰子节奏那个池分开；为 nil 时退回 scheduler
    var timerScheduler: DispatchQueue?
    let aiDelayMs: Int
    var random: JavaRandom

    lazy var dealFlow = DealFlow(self)
    lazy var settleFlow = SettleFlow(self)
    lazy var claimFlow = ClaimFlow(self)
    lazy var niuFlow = NiuFlow(self)
    lazy var responseFlow = ResponseFlow(self)
    lazy var turnFlow = TurnFlow(self)
    lazy var aiFlow = AiFlow(self)

    /// 到点判负要用的池：优先独立计时池
    func timers() -> DispatchQueue? {
        return timerScheduler ?? scheduler
    }

    var wall: Wall?
    var phase: Phase = .finished
    var dealerSeat = 0
    var currentSeat = 0
    var hunCode = -1
    var hunIndicator: TileItem?
    /// 翻开的查混牌所在墩位（0 = 庄家面前第一墩，按摸牌顺序数），-1 表示没有
    var hunSlot = -1
    /// 摇骰定混的两颗骰子点数
    var hunDiceA = 0
    var hunDiceB = 0
    /// 定混重摇了几次（翻到花牌不算，要放回去重摇）
    var hunRerolls = 0
    /// 本局摇骰定混走完了没有 —— 扭牌的前置条件
    var hunRolled = false
    /// 电脑动手前额外要等的毫秒数（一次性的，等完就清）
    var aiDelayBoostMs: Int = 0

    /// 开门：庄家先摇骰，按出牌顺序数到的那一家（它再摇一次），牌墙从这家的墙开始抓
    var openSeat = -1
    var openDiceA = 0
    var openDiceB = 0
    var dealDice2A = 0
    var dealDice2B = 0
    var openDice1Shown = false
    var openDice2Shown = false
    var dealDice1Logged = false
    var dealDice2Logged = false
    var dealTotalStacks = 0
    /// 发牌计划：一批 = [发给谁, 几张, 是不是跳牌那一批]
    var dealPlan: [[Int]] = []
    var dealStep = 0
    var dealSeat = -1
    var dealBatch = 0
    /// 庄家跳牌抓在手里的第 14 张（发牌走完再交给 lastDrawTile）
    var dealerExtraTile: TileItem?

    var lastDiscardTile: TileItem?
    var lastDiscardSeat = -1
    /// 本局所有弃牌，按打出的先后排成一条线，不区分座位（前端只画这一条公共牌河）
    var discardLine: [TileItem] = []
    var lastDrawTile: TileItem?
    var lastDrawFromGang = false
    var lastGangSeat = -1
    /// 扭牌后紧接着的那手出牌，其他玩家只能碰/杠/胡，不能吃
    var noChiOnDiscard = false
    /// 本局是否已经有人打出过牌（只作状态记录，扭牌开新组看的是各自 firstDraw）
    var anyDiscard = false

    /// 结算后亮牌用的手牌快照（座位 → 手牌，接炮胡的那张也算进去）
    var revealHands: [Int: [TileItem]] = [:]
    /// 本局各家胡牌时的那张牌（接炮的那张不在手里，亮牌时要补上）
    var winTiles: [Int: TileItem] = [:]

    var logs: [String] = []
    var replay: [ReplayStep] = []

    var turnToken = 0
    var deadline: Int64 = 0
    /// 轮到人动手的兜底秒数，取房间规则里的 turnSeconds
    var actionTimeoutSeconds = 15
    var aiPumping = false
    /// BUG-070：单机等真人等到 3 分钟还没动静时，交给房间去「转托管」
    var idleTakeover: ((Int) -> Void)?
    /// 是否为开局第一巡（用于天胡判定）
    var firstTurnOfGame = false
    /// 与 Room 共用的锁对象：所有写 Game 状态的入口都必须持这把锁
    let lock: NSObject

    var result: GameResult?
    var huangZhuangDoubleActive = false
    var pending: Pending?

    /// O-02：每座上一回算听牌用的「手牌指纹」与那次的结论
    private var tingFingerprint = [Int64](repeating: 0, count: 4)
    private var tingCached = [Bool](repeating: false, count: 4)
    private var tingCache: [[[String: Any]]?] = [nil, nil, nil, nil]

    init(settings: GameSettings?, players playerList: [GamePlayer], random: JavaRandom?,
         scheduler: DispatchQueue?, aiDelayMs: Int, sharedLock: AnyObject?) {
        // BUG-020：以前直接持有房间那份 settings 的引用，局内改混牌会写回房间配置。
        // 这里拿一份自己的副本，局内怎么改都不外溢。
        self.settings = settings?.copy() ?? GameSettings()
        self.players = playerList
        self.random = random ?? JavaRandom()
        self.scheduler = scheduler
        self.aiDelayMs = aiDelayMs
        self.actionTimeoutSeconds = max(1, self.settings.turnSeconds)
        self.deadline = 0
        // O2：与 Room 共用一把锁 —— HTTP 入口用 synchronized(Room)，这里的定时回调必须互斥
        if let shared = sharedLock as? NSObject {
            self.lock = shared
        } else {
            self.lock = NSObject()
        }
    }

    /// 一局开始
    /// - Parameters:
    ///   - dealerSeat: 庄家座位
    ///   - huangZhuangDouble: 本局是否吃上一局荒庄的翻倍
    ///   - firstDealDelayMs: 开局摇骰动画要播多久才抓第一把牌（毫秒，0 = 用默认值）
    func start(_ dealerSeat: Int, _ huangZhuangDouble: Bool, _ firstDealDelayMs: Int) {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        self.dealerSeat = dealerSeat
        self.currentSeat = dealerSeat
        self.huangZhuangDoubleActive = huangZhuangDouble
        self.result = nil
        self.pending = nil
        self.anyDiscard = false
        self.revealHands.removeAll()
        self.winTiles.removeAll()
        self.logs.removeAll()
        self.replay.removeAll()
        self.discardLine.removeAll()
        for p in players {
            p.hand.removeAll()
            p.flowers.removeAll()
            p.flowersOut.removeAll()
            p.melds.removeAll()
            p.discards.removeAll()
            p.ting = false
            p.tingLocked = false
            p.drawnOnce = false
            p.score = 0
            p.flowerScore = 0
            p.gangScore = 0
            p.firstDraw = true
        }
        // 与安卓同语义：牌墙和骰子共用同一只 Random
        wall = Wall(random: random)
        // 开局先摇两把骰子：庄家摇 → 数到的那家再摇 → 两把合计就是从开门家门前数过去的叠数
        dealFlow.rollDealDice()
        // 数过去的那几叠是留墩（牌尾），牌头从第 N+1 叠开始
        wall?.skipFrontStacks(dealTotalStacks)
        // 摇骰定混不在发牌时摇：抓完牌由庄家摇，每局重新摇
        hunDiceA = 0
        hunDiceB = 0
        hunRerolls = 0
        hunIndicator = nil
        hunCode = -1
        hunSlot = -1
        // 摇混是抓完牌以后的事：这之前不许扭牌（见 hunRolled 的说明）
        hunRolled = false
        aiDelayBoostMs = 0
        settings.hunCode = -1
        lastDrawTile = nil
        lastDrawFromGang = false
        lastGangSeat = -1
        dealerExtraTile = nil
        deadline = 0
        phase = .deal
        currentSeat = dealerSeat
        turnToken += 1
        dealFlow.runDeal(firstDealDelayMs)
    }

    func start(_ dealerSeat: Int, _ huangZhuangDouble: Bool) {
        start(dealerSeat, huangZhuangDouble, 0)
    }

    /// 庄家摇两颗骰子定混：点数之和就是从牌尾往回数的叠数，翻出那张牌决定混牌。
    func doRollHun(_ seat: Int) {
        var rerolls = 0
        var stacks = 0
        var back = 0
        hunIndicator = nil
        // 翻到花牌不能定混：把翻开的牌放回牌墙重摇，一直摇到翻开的不是花牌为止。
        // 加安全上限 MAX_REROLLS，避免极端情况无限循环卡死摸牌流程
        let maxRerolls = 500
        var totalRolls = 0
        while totalRolls < maxRerolls {
            totalRolls += 1
            hunDiceA = random.nextInt(6) + 1
            hunDiceB = random.nextInt(6) + 1
            stacks = hunDiceA + hunDiceB
            let left = wall?.remaining() ?? 0
            let liveStacks = max(1, (left + 1) / 2)
            // 点数不能超过牌墙里还剩的叠数（牌墙摸得差不多时才可能撞上）
            back = max(1, min(stacks, liveStacks))
            guard let flipped = wall?.flipFromTail(back) else {
                break
            }
            if !Wall.canBeHunIndicator(flipped.code) {
                wall?.undoFlip()
                rerolls += 1
                log("摇出 " + String(hunDiceA) + " + " + String(hunDiceB) + " = " + String(stacks)
                    + "，翻开「" + flipped.name + "」是花牌，不能拿来定混，重摇")
                continue
            }
            hunIndicator = flipped
            break
        }
        hunRerolls = rerolls
        hunCode = hunIndicator == nil ? -1 : Wall.hunOf(hunIndicator!.code)
        settings.hunCode = hunCode
        // 墩位由牌墙自己算：翻开的牌留在墙上，按「摸牌顺序」数它在第几叠
        hunSlot = hunIndicator == nil ? -1 : (wall?.flippedSlot ?? -1)
        log("庄家 " + players[seat].name + " 摇骰定混：" + String(hunDiceA) + " + " + String(hunDiceB)
            + " = " + String(stacks) + "，从牌尾往回数第 " + String(back) + " 叠，翻开「"
            + (hunIndicator == nil ? "无" : hunIndicator!.name) + "」，混牌为「"
            + (hunCode < 0 ? "无" : Tile.name(hunCode)) + "」"
            + (rerolls > 0 ? "（花牌不作数，重摇了 " + String(rerolls) + " 次）" : ""))
        // 混牌定下来之后先看一遍：抓牌时就攥着四张混的人，当场胡牌收局
        for pl in players {
            if settleFourHun(pl.seat) {
                return
            }
        }
        phase = .turn
        pending = nil
        // 前端还要播「转骰子 → 亮出点数 → 翻混牌」这段过场，电脑等它播完再动手
        aiDelayBoostMs = Game.hunAnimMs
        // 庄家起手已经是 14 张，摇完混直接开牌，不再摸牌
        enterDealerTurn()
    }

    /// 真人点了「投骰子」：开局的等待到此为止，骰子动画播 animMs 之后开始抓牌
    func ackRollDice(_ animMs: Int) {
        objc_sync_enter(lock)
        dealFlow.startDealNow(animMs)
        objc_sync_exit(lock)
    }

    /// 中途散场：玩家退出、房间没人了，把牌局直接摁成已结束
    func abort() {
        objc_sync_enter(lock)
        phase = .finished
        objc_sync_exit(lock)
    }

    /// 散场前把没打完的这局结掉（BUG-046）：房间没了也得把局内的花分、杠分、当前进出落进账本
    func settleForClose(_ summary: String) {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if phase == .finished {
            return
        }
        settleFlow.settleForClose(summary)
    }

    /// 开门第一把摇出来了：亮给前端，让它把这一把播出去
    func revealOpenDice1() {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if openSeat < 0 || openDice1Shown {
            return
        }
        openDice1Shown = true
        dealFlow.logDealDice1()
    }

    /// 开门第二把摇出来了：亮给前端
    func revealOpenDice2() {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if openSeat < 0 || openDice2Shown {
            return
        }
        openDice2Shown = true
        dealFlow.logDealDice2()
    }

    /// 真人还没投骰：先按住别抓牌，等 ackRollDice 再开抓
    func holdDeal() {
        objc_sync_enter(lock)
        dealFlow.holdDeal()
        objc_sync_exit(lock)
    }

    /// 庄家起手 14 张直接开牌：第 14 张是跳牌时抓在手里的，不能再摸一张（会变 15 张的相公）
    func enterDealerTurn() {
        let p = players[dealerSeat]
        currentSeat = dealerSeat
        pending = nil
        lastGangSeat = -1
        lastDrawFromGang = false
        // 走到这里牌局才算正式开打：从这一手起才允许扭牌
        hunRolled = true
        p.sortHand()
        phase = .turn
        turnToken += 1
        log(p.name + " 起手 14 张，开牌")
        // 天胡：庄家起手 14 张就成胡（drawnOnce 在这里还是 false，检查完再置 true）
        if firstTurnOfGame {
            firstTurnOfGame = false
            let tianHu = checkWinWith(dealerSeat, nil, true, false)
            if tianHu.win {
                settleFlow.settleHu(single(dealerSeat), -1, nil, false)
                return
            }
        }
        p.drawnOnce = true
        aiFlow.scheduleTimeout()
        aiFlow.maybeTriggerAi()
    }

    /// BUG-070 / BUG-051：某一家刚被转托管（掉线 / 长时间不动）
    func onSeatTakenOver() {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if phase == .finished {
            return
        }
        aiFlow.scheduleTimeout()
        aiFlow.maybeTriggerAi()
    }

    /// BUG-051：托管的人回来了，座位刚还给他；只把计时重置成正常的人手节奏，牌面一张不动
    func onSeatReclaimed() {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if phase == .finished {
            return
        }
        aiFlow.scheduleTimeout()
    }

    /// 前端又来拉状态了：表还在走（deadline 未到）就什么都不做，别把数字顶回 15
    func onClientSeen() {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        if phase == .finished || deadline > Game.nowMs() {
            return
        }
        aiFlow.scheduleTimeout()
    }

    /// 现在桌上还剩几个真人（每拍现算，BUG-068）
    func singleHumanNow() -> Bool {
        var humans = 0
        for p in players where !p.ai {
            humans += 1
        }
        return humans <= 1
    }

    /// 等待中的响应窗口
    final class Pending {
        var discardSeat = 0
        var tile: TileItem?
        var options: [Int: Set<Action.Kind>] = [:]
        var responses: [Int: Action.Kind] = [:]
        var chiChoices: [Int: Int] = [:]
        var qiangGang = false
        var gangSeat = -1
        var code = 0
    }

    // MARK: - 胡牌判定

    /// 用当前规则判定能不能胡
    func checkWinWith(_ seat: Int, _ extra: TileItem?, _ selfDraw: Bool, _ qiangGang: Bool) -> WinInfo {
        return checkWinWith(seat, extra, selfDraw, qiangGang, settings)
    }

    /// 用指定的一份规则判定能不能胡 —— winBlockHint 靠它「把卡胡的开关先关掉」再看牌型成没成
    private func checkWinWith(_ seat: Int, _ extra: TileItem?, _ selfDraw: Bool, _ qiangGang: Bool,
                              _ st: GameSettings) -> WinInfo {
        let p = players[seat]
        var all = p.hand
        if let extra = extra {
            all.append(extra)
        }
        let ctx = WinContext.of(all, p.melds, st)
        ctx.selfDraw = selfDraw
        // 天胡 / 地胡都看「本人第一手、还没打出过牌」：中间扭牌不算破坏 —— 庄家起手先扭再胡照样是天胡
        let firstHand = p.firstDraw && Game.niuOnly(p)
        ctx.tianHu = seat == dealerSeat && firstHand
        ctx.diHu = seat != dealerSeat && selfDraw && firstHand
        ctx.gangShangHua = selfDraw && lastGangSeat == seat
        ctx.haiDiLao = selfDraw && (wall?.remaining() ?? 1) == 0
        ctx.qiangGangHu = qiangGang
        ctx.kouTingHu = p.ting
        ctx.huangZhuangDouble = huangZhuangDoubleActive
        // 手把一：4 组副露后手中只剩一张单吊
        let shouBaYi = p.melds.count == 4 && (selfDraw ? p.hand.count == 2 : p.hand.count == 1)
        ctx.shouBaYi = shouBaYi
        return HandAnalyzer.evaluate(ctx)
    }

    /// 「牌都配齐了，怎么还胡不了？」—— 规则开关卡住时给一句大白话
    func winBlockHint(_ seat: Int) -> String? {
        if phase != .turn || seat != currentSeat {
            return nil
        }
        if !settings.pingDu8 && !settings.require258 {
            return nil
        }
        let p = players[seat]
        // 只在 14-3n 张（摸完还没出）这一刻说得清；扣听之后整手锁死，也不用再提示
        if p.ting || p.hand.count % 3 != 2 {
            return nil
        }
        if checkWinWith(seat, nil, true, false).win {
            return nil
        }
        let relaxed = settings.copy()
        relaxed.pingDu8 = false
        relaxed.require258 = false
        if !checkWinWith(seat, nil, true, false, relaxed).win {
            return nil
        }
        // 先只把平度 8 张放回去：还是胡不了，就是它卡的
        if settings.pingDu8 {
            relaxed.pingDu8 = true
            if !checkWinWith(seat, nil, true, false, relaxed).win {
                return pingDu8Hint(p)
            }
            relaxed.pingDu8 = false
        }
        // 剩下只可能是 258 做将
        return "258 做将：牌型已配齐，就差一对 2/5/8"
    }

    /// 平度 8 张还差几张：混牌按万能牌补到最多的那门花色上，口径与 HandAnalyzer 一致
    private func pingDu8Hint(_ p: GamePlayer) -> String? {
        // counts 里混牌还按牌面记着，先排掉，免得跟下面「混牌补一张」重复算
        var all = p.counts(excludeCode: hunExcludeCode())
        for m in p.melds {
            for t in m.tiles where !Tile.isFlower(t.code) {
                all[t.code] += 1
            }
        }
        var suitCount = [0, 0, 0]
        for index in 0..<27 {
            suitCount[index / 9] += all[index]
        }
        var best = 0
        for suit in 1..<3 where suitCount[suit] > suitCount[best] {
            best = suit
        }
        let most = suitCount[best] + p.hunCount(hunExcludeCode())
        if most >= 8 {
            return nil
        }
        return "平度 8 张：" + Game.suitNames[best] + "才 " + String(most) + " 张，还差 " + String(8 - most) + " 张"
    }

    func log(_ text: String) {
        log(text, "LOG")
    }

    /// 记一条日志，并给这一步打上动作类型（类型只给回放定位用：出牌 = DISCARD，其余走 LOG）
    func log(_ text: String, _ kind: String) {
        logs.append(text)
        if logs.count > 300 {
            logs.removeFirst()
        }
        snapshot(text, kind)
    }

    /// 副露里只有扭牌（四风 / 幺鸡东南 / 中发白），没有吃、碰、杠
    private static func niuOnly(_ p: GamePlayer) -> Bool {
        for m in p.melds where !m.isNiu {
            return false
        }
        return true
    }

    /// 四混满贯：手里攥着四张混牌直接胡牌、本局立刻结束（按自摸算）
    func settleFourHun(_ seat: Int) -> Bool {
        let p = players[seat]
        if phase == .finished || !settings.hunEnabled || hunCode < 0 || p.hunCount(hunCode) < 4 {
            return false
        }
        log(p.name + " 手里四张混牌，四混满贯直接胡牌")
        settleFlow.settleHu(single(seat), -1, nil, false)
        return true
    }

    // MARK: - 操作入口

    func act(_ seat: Int, _ action: Action?) -> Bool {
        objc_sync_enter(lock)
        defer { objc_sync_exit(lock) }
        guard let action = action, phase != .finished else {
            return false
        }
        if phase == .rollHun {
            if seat != currentSeat || action.type != .rollHun {
                return false
            }
            turnToken += 1
            doRollHun(seat)
            return true
        }
        if phase == .turn {
            if seat != currentSeat {
                return false
            }
            return turnFlow.handleTurnAction(players[seat], action)
        }
        return responseFlow.handleResponseAction(seat, action)
    }

    /// 状态序号：引擎每推进一步 turnToken 都会 ++，单机推送靠它识别「牌局变了」
    func stateSeq() -> Int {
        return turnToken
    }

    func isHunCode(_ code: Int) -> Bool {
        return settings.hunEnabled && code == hunCode
    }

    /// 混牌编码（没启用混牌时 -1）
    func hunExcludeCode() -> Int {
        return settings.hunEnabled ? hunCode : -1
    }

    /// 手牌计数，但混牌不算：混牌不能参与吃、碰、杠，连当它牌面上的那张牌都不行
    func claimCounts(_ p: GamePlayer) -> [Int] {
        return p.counts(excludeCode: hunExcludeCode())
    }

    func hasPeng(_ p: GamePlayer, _ code: Int) -> Bool {
        for m in p.melds where m.type == .peng && m.code == code {
            return true
        }
        return false
    }

    // MARK: - 前端所需的可选操作

    func currentOptions(_ seat: Int) -> Set<Action.Kind> {
        var s: Set<Action.Kind> = []
        if phase == .finished {
            return s
        }
        if phase == .rollHun {
            if seat == currentSeat {
                s.insert(.rollHun)
            }
            return s
        }
        if phase == .turn && seat == currentSeat {
            let p = players[seat]
            s.insert(.discard)
            // 胡只认自摸，而且必须是「这一巡刚摸过牌」。
            // 碰 / 吃 完是没法摸牌、只能出牌的一手（lastDrawTile 已清空），那种状态即便牌型凑齐了也不给胡按钮
            if lastDrawTile != nil && checkWinWith(seat, nil, true, false).win {
                s.insert(.hu)
            }
            if !anGangCodes(seat).isEmpty {
                s.insert(.anGang)
            }
            if !buGangCodes(seat).isEmpty {
                s.insert(.buGang)
            }
            if !p.flowers.isEmpty {
                s.insert(.niuHua)
            }
            // 扭牌：本人本局还没出过牌才能开新组（别人出过牌不影响）
            for kind in niuFlow.niuOptions(seat) {
                s.insert(kind)
            }
            // 续扭：已经出过牌也不要紧，摸到之前扭出去的那张就能接着扭
            if !niuFlow.niuMoreCodes(seat).isEmpty {
                s.insert(.niuMore)
            }
            // 扣听：这手牌得真有几张能听才亮按钮，别让人点了才发现无听可扣
            if settings.kouTing && !p.ting && !tingDiscardIds(seat).isEmpty {
                s.insert(.ting)
            }
        } else if let pd = pending, pd.options[seat] != nil, pd.responses[seat] == nil {
            if let allowed = pd.options[seat] {
                s.formUnion(allowed)
            }
            s.insert(.pass)
        }
        return s
    }

    /// 手里能续扭的牌面（扭牌细节在 NiuFlow）
    func niuMoreCodes(_ seat: Int) -> [Int] {
        return niuFlow.niuMoreCodes(seat)
    }

    func anGangCodes(_ seat: Int) -> [Int] {
        var codes: [Int] = []
        if phase != .turn || seat != currentSeat {
            return codes
        }
        let p = players[seat]
        // 扣听的玩家手牌已经扣倒锁死，不能再杠
        if p.tingLocked {
            return codes
        }
        for code in 0..<Tile.kindCount {
            if isHunCode(code) {
                continue
            }
            if p.countCode(code) == 4 {
                codes.append(code)
            }
        }
        return codes
    }

    func buGangCodes(_ seat: Int) -> [Int] {
        var codes: [Int] = []
        if phase != .turn || seat != currentSeat {
            return codes
        }
        let p = players[seat]
        // 扣听的玩家手牌已经扣倒锁死，不能再杠
        if p.tingLocked {
            return codes
        }
        for code in 0..<Tile.kindCount {
            if isHunCode(code) {
                continue
            }
            if p.countCode(code) >= 1 && hasPeng(p, code) {
                codes.append(code)
            }
        }
        return codes
    }

    /// 手里哪几张牌打出去能扣听（听牌）；直接取 tingHints 的结论，两张表必须逐条对得上
    func tingDiscardIds(_ seat: Int) -> [Int] {
        let hints = tingHints(seat)
        var ids: [Int] = []
        for h in hints {
            if let id = h["tileId"] as? Int {
                ids.append(id)
            }
        }
        return ids
    }

    /// 算这一座的手牌指纹（O-02 缓存键）
    private func tingFingerprintOf(_ seat: Int) -> Int64 {
        let p = players[seat]
        var fp: Int64 = 1125899906842597
        fp = fp &* 31 &+ Int64(phase.rawValue)
        fp = fp &* 31 &+ Int64(currentSeat)
        fp = fp &* 31 &+ Int64(seat)
        fp = fp &* 31 &+ Int64(hunCode)
        fp = fp &* 31 &+ (settings.kouTing ? 1 : 0)
        fp = fp &* 31 &+ (settings.require258 ? 1 : 0)
        fp = fp &* 31 &+ (settings.pingDu8 ? 1 : 0)
        fp = fp &* 31 &+ (settings.selfDrawOnly ? 1 : 0)
        fp = fp &* 31 &+ (settings.hunEnabled ? 1 : 0)
        fp = fp &* 31 &+ (settings.allowChi ? 1 : 0)
        fp = fp &* 31 &+ (p.ting ? 1 : 0)
        fp = fp &* 31 &+ (p.tingLocked ? 1 : 0)
        fp = fp &* 31 &+ Int64(p.discards.count)
        fp = fp &* 31 &+ Int64(p.flowers.count)
        for t in p.hand {
            fp = fp &* 31 &+ Int64(t.code)
            fp = fp &* 31 &+ Int64(t.id)
        }
        for m in p.melds {
            fp = fp &* 31 &+ Int64(m.type.indexOrdinal)
            fp = fp &* 31 &+ Int64(m.fromSeat)
            for t in m.tiles {
                fp = fp &* 31 &+ Int64(t.code)
            }
        }
        return fp
    }

    /// 每张能扣听的牌分别听什么
    /// - Returns: 每项 {tileId, tileCode, waits, names, count}
    func tingHints(_ seat: Int) -> [[String: Any]] {
        let p = players[seat]
        if !settings.kouTing || phase != .turn || seat != currentSeat {
            return []
        }
        if p.ting || !p.discards.isEmpty {
            return []
        }
        if p.flowers.count == 1 || p.hand.count % 3 != 2 {
            return []
        }
        let fp = tingFingerprintOf(seat)
        if tingCached[seat] && tingFingerprint[seat] == fp, let cached = tingCache[seat] {
            return cached
        }
        var out: [[String: Any]] = []
        for t in p.hand {
            if Tile.isFlower(t.code) {
                continue
            }
            var counts = p.counts()
            if counts[t.code] <= 0 {
                continue
            }
            counts[t.code] -= 1
            let raw = HandAnalyzer.tingTiles(&counts, p.flowers.count, p.melds, 0, settings)
            // BUG-022：混牌能顶多个位，同一张听牌会被多条路径算出来，不去重前端就列成「5条 5条」
            var waits: [Int] = []
            for code in raw where !waits.contains(code) {
                waits.append(code)
            }
            if waits.isEmpty {
                continue
            }
            var names: [String] = []
            for code in waits {
                names.append(Tile.name(code))
            }
            var m: [String: Any] = [:]
            m["tileId"] = t.id
            m["tileCode"] = t.code
            m["waits"] = waits
            m["names"] = names
            m["count"] = waits.count
            out.append(m)
        }
        tingFingerprint[seat] = fp
        tingCache[seat] = out
        tingCached[seat] = true
        return out
    }

    /// 打掉这张牌之后是不是听牌 —— 扣听唯一的判据
    func canTingOnDiscard(_ seat: Int, _ tile: TileItem?) -> Bool {
        guard let tile = tile, settings.kouTing, !Tile.isFlower(tile.code) else {
            return false
        }
        let p = players[seat]
        if p.ting {
            return false
        }
        // 青岛规矩：扣听只在自己「一张牌都还没打出过」的时候开一次
        if !p.discards.isEmpty {
            return false
        }
        // 手里只剩一张花牌时怎么打都胡不了，别把「扣听」亮给这种手牌；两张花是一对将，照常能听
        if p.flowers.count == 1 {
            return false
        }
        // 14-3n 张才谈得上扣听（摸完牌、还没出牌的那一刻）
        if p.hand.count % 3 != 2 {
            return false
        }
        var counts = p.counts()
        if counts[tile.code] <= 0 {
            return false
        }
        counts[tile.code] -= 1
        return !HandAnalyzer.tingTiles(&counts, p.flowers.count, p.melds, 0, settings).isEmpty
    }

    /// 当前可以吃的组合（每项是两张手牌的编码）
    func chiOptions(_ seat: Int) -> [[Int]] {
        guard let pd = pending, let allowed = pd.options[seat], allowed.contains(.chi) else {
            return []
        }
        return HandShape.chiCombinations(claimCounts(players[seat]), pd.code)
    }

    /// 玩家当前是否在等待操作
    func isWaitingFor(_ seat: Int) -> Bool {
        return !currentOptions(seat).isEmpty
    }

    func playerOf(_ seat: Int) -> GamePlayer {
        return players[seat]
    }

    /// 响应窗口中被打出的牌（-1 表示无）
    func pendingCode() -> Int {
        return pending?.code ?? -1
    }

    func pendingDiscardSeat() -> Int {
        return pending?.discardSeat ?? -1
    }

    func isQiangGangWindow() -> Bool {
        return pending != nil && pending!.qiangGang
    }

    /// 当前等待响应的玩家
    func waitingSeats() -> [Int] {
        var list: [Int] = []
        if phase == .finished {
            return list
        }
        if phase == .rollHun || phase == .turn {
            list.append(currentSeat)
            return list
        }
        if let pd = pending {
            for seat in pd.options.keys where pd.responses[seat] == nil {
                list.append(seat)
            }
        }
        return list
    }

    // MARK: - 对外查询

    /// 结算后亮牌：这一家本局的手牌（没结算就返回 nil）
    func revealHandOf(_ seat: Int) -> [TileItem]? {
        return aiFlow.revealHandOf(seat)
    }

    /// 当前操作剩余秒数（0 = 没有倒计时）
    func remainingSeconds() -> Int {
        return aiFlow.remainingSeconds()
    }

    // MARK: - 内部小工具

    func single(_ seat: Int) -> [Int] {
        return [seat]
    }

    /// 写日志的同时拍一张四家手牌的快照，给战绩里的牌谱回放用
    private func snapshot(_ text: String) {
        snapshot(text, "LOG")
    }

    private func snapshot(_ text: String, _ kind: String) {
        let step = ReplayStep(text, kind)
        for p in players {
            var hand = p.hand.map { $0.code }
            hand.sort()
            step.hands.append(hand)
            var meldCodes: [Int] = []
            for m in p.melds {
                for t in m.tiles {
                    meldCodes.append(t.code)
                }
            }
            step.melds.append(meldCodes)
        }
        replay.append(step)
        if replay.count > 300 {
            replay.removeFirst()
        }
    }

    /// 牌谱的一步：一条日志 + 这一刻四家的手牌和副露（手牌只存牌编码，前端自己念牌名）
    final class ReplayStep {
        let text: String
        /// 这一步是什么动作（DISCARD / LOG …）。BUG-064：回放起点以前靠正则匹配中文「打出」，改文案就失效
        let kind: String
        /// 四家的手牌编码（已排序），下标是座位号
        var hands: [[Int]] = []
        /// 四家的副露编码（摊平成一串），下标是座位号
        var melds: [[Int]] = []

        init(_ text: String) {
            self.text = text
            self.kind = "LOG"
        }

        init(_ text: String, _ kind: String?) {
            self.text = text
            self.kind = kind ?? "LOG"
        }
    }
}
