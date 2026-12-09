//
//  Room.swift
//  青岛麻将 · iOS · 房间
//
//  对应安卓 com.majiang.app.majiang.room.Room（2286 行）。
//  房间：4 个座位，可容纳真人与电脑。单机模式即「1 个真人 + 3 个电脑」的房间。
//
//  iOS 买断版的差别（爸爸口径：不能有充值和广告的代码）：
//  · 借分 / 广告票（loanTickets、startLoanAd、loan、LOAN_AD_SECONDS）整块不搬；
//  · 充值（addScore 里的充值入口、recharge）整块不搬；
//  · 「分不够开局不让开」这条也随之取消 —— 它原本就是为了逼玩家去看广告 / 充值。
//    iOS 版里分数只是牌桌上的输赢记录，见底照打、结算照实记（可以为负）。
//    这一条已单独向爸爸点名确认（决策见 README 十二节）。
//
//  并发：安卓靠 synchronized 方法，这里用一把 NSRecursiveLock（Game 通过 sharedLock 共用同一把），
//  HTTP 入口本来就是单条串行队列，两层加起来足够。
//

import Foundation

final class Room {

    enum Status {
        case waiting
        case playing
        case finished
    }

    // MARK: - 常量

    /// 一桌打 4 圈（东、南、西、北）
    static let roundsPerTable = 4
    /// 一圈 4 个庄次（4 家各坐一次庄）
    static let handsPerRound = 4
    /// 开局等真人投骰最多等多久（毫秒）：等不到就自动投，牌局不卡住
    static let rollWaitMs: Int64 = 15_000
    /// 牌局没打完就退出，扣多少分（每退一次扣一次）
    static let quitPenalty = 2
    /// 托管差额的公共科目键（2026-12-07）
    static let managedPoolKey = LedgerKey.ofSystem("managed-diff")
    /// OO-08：托管差额的「影子账」—— 每次散场把 -diff 原样累加
    static let managedRawKey = LedgerKey.ofSystem("managed-diff-raw")
    /// 掉线转电脑等多久（LAN 超时巡检）
    static let disconnectAiDelayMs: Int64 = 60_000
    /// 蓝牙断开是明确信号（不是超时巡检），AI 接手快得多
    static let btDisconnectAiDelayMs: Int64 = 5_000
    /// 四家摇骰定庄的动画时间：走完再轮到「摇骰开门」那一下（前端约 4.2 秒）
    static let dealerDiceMs: Int64 = 4_200
    /// 一把骰子播完到下一次该谁摇：前端摇一把约 0.6 秒，留点余量
    static let openRollMs: Int64 = 1_400
    /// BUG-070：在线但长时间一点操作都没有（人还在轮询，手没动）也算托管。
    /// 3 分钟，跟单机那个假死兜底一个数（数值只在 AiFlow 定义一次）
    static let idleManageMs: Int64 = AiFlow.idleFallbackMs

    /// 电脑的昵称：名字就是它的嗓子（前端 AI_PERSONAS 照名字挑语音包），两边必须一字不差
    private static let aiNicknames = ["张大爷", "小豆子", "王奶奶", "妞妞"]
    /// 三个电脑的固定 token：联机时同一位置的电脑能对上号
    private static let aiTokens = ["ai-1", "ai-2", "ai-3"]
    /// 聊天屏蔽词：脏话 + 拉人引流
    private static let chatBlockWords = [
        "傻逼", "傻b", "煞笔", "沙比", "草泥马", "操你妈", "日你妈", "你妈的", "死全家",
        "加微信", "加vx", "加v", "代练", "刷分", "卖挂", "外挂", "博彩", "赌球", "裸聊", "约炮"
    ]

    // MARK: - 不变字段

    let id: String
    var name: String
    let settings: GameSettings
    /// 4 个座位，空位为 nil
    var seats: [GamePlayer?] = [nil, nil, nil, nil]
    let singlePlayer: Bool
    let scheduler: DispatchQueue?
    var timerScheduler: DispatchQueue?
    let aiDelayMs: Int
    /// 与 Game 共用的一把锁（O2）
    let lock = NSRecursiveLock()

    /// 房间解散回调：只剩电脑、一个真人都不剩时，整间直接删掉
    var onDissolved: (() -> Void)?

    // MARK: - 可变字段

    var ownerToken: String?
    var status: Status = .waiting
    var game: Game?
    var handNo = 0
    /// 本房间累计打过的局数：换桌也不清零，战绩里的「第几手」按这个显示
    var handSeq = 0
    var dealerSeat = 0
    /// 本桌第几桌（4 圈打完换桌则 +1）
    var tableNo = 1
    /// 本桌第几圈：1 东、2 南、3 西、4 北
    var roundIndex = 1
    /// 本圈已经轮过的庄家数（0..3），4 家都坐过庄即进下一圈
    var roundProgress = 0
    /// 本局庄家是否要摇骰确定（只有开局 / 换新桌才摇骰）
    var diceDecide = true
    /// 本桌 4 圈已打完
    var tableOver = false
    /// 庄家产生的缘由：点大坐庄 / 胡牌连庄 / 下家坐庄 / 荒庄连庄
    var dealerReason = "点大坐庄"
    var dealerDiceA = 0
    var dealerDiceB = 0
    /// 四家各自摇出的两颗骰子
    var diceA = [0, 0, 0, 0]
    var diceB = [0, 0, 0, 0]
    /// 定庄那一步，哪几家已经把自己的骰子摇出去了
    var dealerRolled = [false, false, false, false]
    private let diceRandom = JavaRandom()
    /// 上一局荒庄 → 本局荒庄翻倍
    private var huangZhuangPending = false
    /// 开局等真人点「投骰子」：只出提示不摇骰，点了才摇（等不到就超时自动摇）
    var awaitRoll = false
    /// 定庄结果是否已经亮出来（定庄骰播完才置 true）
    var dealerRevealed = true
    /// 等待投骰的令牌：超时任务拿它作废旧的等待
    private var rollToken = 0
    /// 摇骰走到第几段：0 不用摇 / 1 定庄 / 2 开门第一把 / 3 开门第二把
    var rollStage = 0
    /// 本机积分账本：入座时恢复、分数变动时落盘
    var scoreArchive: ScoreArchive?
    /// 本机胜率记录（局数 / 胡牌局数），一局一记
    var stats: PlayStats?
    var lastActive = Date().timeIntervalSince1970 * 1000
    var lastEvent = ""
    /// 牌桌聊天：按 seq 递增，最多留 60 条，只活在内存里，散桌即清
    private var chats: [[String: Any]] = []
    private var chatSeq = 0
    /// 座位档案摘要（头像引用 / 称号 / VIP），随 state 下发（BUG-073）
    private var seatProfiles: [Int: [String]] = [:]
    /// 每个座位「最后处理过的动作序号」（O-07 动作幂等）
    private var lastActionSeq: [String: Int] = [:]
    /// 每家上一条聊天的时间，用来限速（BUG-039）
    private var chatAt = [0.0, 0.0, 0.0, 0.0]
    /// 每个座位「最后一次真的动手」的时间；0 表示还没动过手
    private var seatActAt = [0.0, 0.0, 0.0, 0.0]
    /// 本房间「最后一次真人动手」的时间戳，给清理任务判僵尸房用（OO-17）
    var lastHumanActAt: Double = 0
    /// 掉线托管的代次判断
    private var disconnectToken = 0

    // MARK: - 初始化

    init(id: String, name: String, settings: GameSettings, singlePlayer: Bool,
         scheduler: DispatchQueue?, aiDelayMs: Int) {
        self.id = id
        self.name = name
        self.settings = settings
        self.singlePlayer = singlePlayer
        self.scheduler = scheduler
        self.aiDelayMs = aiDelayMs
    }

    private func now() -> Double {
        return Date().timeIntervalSince1970 * 1000
    }

    /// 取当前可用的定时器：换了就用新的，没换就用构造时那个
    private func timers() -> DispatchQueue? {
        return timerScheduler ?? scheduler
    }

    /// OO-11：房间生命周期埋点。只记一局一条级别的大事，不记每一张出牌
    private func trace(_ op: String, _ detail: String? = nil) {
        Log.info("ROOM", "room=\(id) op=\(op)" + (detail.map { " " + $0 } ?? ""))
    }

    // MARK: - 动作幂等（O-07）

    /// 这个 seq 是不是已经处理过（或者比处理过的还旧）
    func isReplayAction(_ token: String?, _ seq: Int) -> Bool {
        guard let token = token, seq > 0 else { return false }
        guard let last = lastActionSeq[token] else { return false }
        return seq <= last
    }

    /// 记下已经执行过的动作序号
    func markActionSeq(_ token: String?, _ seq: Int) {
        guard let token = token, seq > 0 else { return }
        lastActionSeq[token] = seq
    }

    /// 这一座已经处理到第几个动作序号（P1：重进房间要接着数，不能从 1 重新来）
    func lastActionSeqOf(_ token: String?) -> Int {
        guard let token = token else { return 0 }
        return lastActionSeq[token] ?? 0
    }

    // MARK: - 座位档案（BUG-073）

    func setSeatProfile(_ seat: Int, avatar: String?, title: String?, vip: Int) {
        guard seat >= 0, seat < 4 else { return }
        seatProfiles[seat] = [avatar ?? "", title ?? "", String(vip)]
    }

    /// 长度 3 的数组 {头像引用, 称号, VIP}，没有则给空值
    func seatProfile(_ seat: Int) -> [String] {
        return seatProfiles[seat] ?? ["", "", "0"]
    }

    var allSeatProfiles: [Int: [String]] { return seatProfiles }

    // MARK: - 聊天迁移（BUG-077）

    func restoreChats(_ items: [[String: Any]], _ seq: Int) {
        chats = Array(items.suffix(60))
        chatSeq = max(chatSeq, seq)
    }

    var chatSnapshot: [[String: Any]] { return chats }

    // MARK: - 入座

    /// 真人入座（兼容老调用）：没有设备 token 时退回随机 UUID
    func addHuman(_ playerName: String) -> GamePlayer? {
        return addHuman(playerName, deviceToken: nil)
    }

    /// 真人入座，优先用「设备 token」当作玩家身份；同一台设备已在座时直接当重连
    func addHuman(_ playerName: String, deviceToken: String?) -> GamePlayer? {
        lock.lock()
        defer { lock.unlock() }
        let fixed = (deviceToken ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        // 同一台设备已在座：当成重连，直接返回原来那位，不重复占座
        if !fixed.isEmpty {
            for other in seats {
                if let other = other, !other.ai, other.token == fixed {
                    touch()
                    return other
                }
            }
        }
        guard let seat = freeSeat() else { return nil }
        let token = fixed.isEmpty ? UUID().uuidString.replacingOccurrences(of: "-", with: "") : fixed
        // BUG-075：真人重名照进，只把显示名加序号区分；记账一律按设备 token
        let displayName = uniqueHumanName(playerName)
        let p = GamePlayer(seat: seat, name: displayName, token: token, ai: false)
        // BUG-056：分按设备 token 记账，昵称只做显示
        let key = LedgerKey.of(token, displayName)
        p.ledgerKey = key
        // O-06：给这一座发一张随机会话票据
        p.ticket = UUID().uuidString.replacingOccurrences(of: "-", with: "")
        // 上次下桌时剩多少分就接着用；新玩家才给开局分
        p.totalScore = scoreArchive?.restore(key, settings.initialScore) ?? settings.initialScore
        seats[seat] = p
        if ownerToken == nil {
            ownerToken = token
        }
        touch()
        return p
    }

    /// 给真人挑一个房内唯一的名字（BUG-075）：同名依次试「小王1」「小王2」……
    private func uniqueHumanName(_ want: String?) -> String {
        var base = LedgerKey.cleanName(want)
        if !nameTaken(base) {
            return base
        }
        for attemptNo in 1..<100 {
            let suffix = String(attemptNo)
            let keep = max(1, LedgerKey.nameMax - suffix.count)
            let head = base.count > keep ? String(base.prefix(keep)) : base
            let candidate = head + suffix
            if !nameTaken(candidate) {
                return candidate
            }
        }
        return base
    }

    /// 这个名字房里有没有人在用（真人和电脑都算）
    private func nameTaken(_ name: String) -> Bool {
        for other in seats {
            if let other = other, other.name == name {
                return true
            }
        }
        return false
    }

    /// 取一个当前没人占用的固定电脑 token（ai-1 / ai-2 / ai-3）
    private func nextAiToken(_ fallbackSeat: Int) -> String {
        for aiToken in Room.aiTokens {
            var used = false
            for other in seats {
                if let other = other, other.token == aiToken {
                    used = true
                    break
                }
            }
            if !used {
                return aiToken
            }
        }
        return "ai-seat-\(fallbackSeat)"
    }

    func addAi() -> GamePlayer? {
        lock.lock()
        defer { lock.unlock() }
        guard let seat = freeSeat() else { return nil }
        var index = 1
        for other in seats {
            if let other = other, other.ai {
                index += 1
            }
        }
        let token = nextAiToken(seat)
        let p = GamePlayer(seat: seat, name: aiNickname(index), token: token, ai: true)
        p.totalScore = settings.initialScore
        // 电脑不用等人点准备：入座即算准备好
        p.ready = true
        seats[seat] = p
        touch()
        // 补上最后一个空位、而四家又都准备好了，直接开局
        _ = startWhenAllReady(ownerToken)
        return p
    }

    /// 给这台电脑挑一个还没人用的昵称
    private func aiNickname(_ index: Int) -> String {
        for nick in Room.aiNicknames {
            var used = false
            for other in seats {
                if let other = other, other.name == nick {
                    used = true
                    break
                }
            }
            if !used {
                return nick
            }
        }
        return "电脑\(index)"
    }

    func freeSeat() -> Int? {
        for seatIndex in 0..<4 where seats[seatIndex] == nil {
            return seatIndex
        }
        return nil
    }

    func playerCount() -> Int {
        return seats.compactMap { $0 }.count
    }

    // MARK: - 退座

    func removeByToken(_ token: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token else { return false }
        for seatIndex in 0..<4 {
            guard let p = seats[seatIndex], p.token == token else { continue }
            if status == .playing {
                return false
            }
            seats[seatIndex] = nil
            if token == ownerToken {
                transferOwner()
            }
            touch()
            return true
        }
        return false
    }

    /// 退出房间：等待中直接挪走座位，打到一半就交给电脑托管；没打完就退扣 2 分
    func quitByToken(_ token: String?, intentional: Bool = true) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token else { return false }
        for seatIndex in 0..<4 {
            guard let p = seats[seatIndex], token == p.token else { continue }
            if status == .playing {
                if let game = game, game.phase != .finished {
                    if intentional {
                        // 分不够扣也要写成负数：截到 0 等于把这笔账抹掉，四个人的分数就不零和了
                        p.totalScore -= Room.quitPenalty
                        // 主动退出与托管同一口径：扣完这 2 分，这一局后面电脑替他打的输赢都不记到他头上
                        p.managedPenalty = true
                        p.managedFromScore = p.totalScore
                        lastEvent = "\(p.name) 中途退出，扣 \(Room.quitPenalty) 分"
                        // BUG-036：退出扣分是「不能不落地」的一笔，走立刻写
                        persistScoresNow()
                    } else {
                        lastEvent = "\(p.name) 掉线，电脑接管"
                    }
                }
                p.disconnected = false
                p.offlineSince = 0
                // BUG-046：先记一笔「这一座原本是真人」，再转电脑
                let wasHuman = !p.ai
                if wasHuman {
                    p.tookOverFromHuman = true
                    if intentional {
                        p.managed = false
                        p.managedOffline = false
                        p.reclaimToken = nil
                    } else {
                        // BUG-070 / BUG-051：掉线不是「不打了」，座位留着给他
                        p.managed = true
                        p.managedOffline = true
                        p.reclaimToken = token
                        p.managedFromScore = p.totalScore
                    }
                }
                p.ai = true
                // 真人转电脑后也换成固定电脑 token，和 addAi 加的电脑保持同一套身份
                p.token = nextAiToken(seatIndex)
            } else {
                seats[seatIndex] = nil
            }
            if token == ownerToken {
                transferOwner()
            }
            touch()
            return true
        }
        return false
    }

    /// 房主离开后交接房主：先找在座的真人，一个真人都没有时交给还连着的电脑
    private func transferOwner() {
        ownerToken = nil
        for other in seats {
            if let other = other, !other.ai, !other.disconnected {
                ownerToken = other.token
                lastEvent = "\(other.name) 接任房主"
                return
            }
        }
        for other in seats {
            if let other = other {
                ownerToken = other.token
                return
            }
        }
    }

    func markReconnected(_ token: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token else { return false }
        for p in seats {
            guard let p = p, p.token == token, p.disconnected else { continue }
            p.disconnected = false
            p.offlineSince = 0
            lastEvent = "\(p.name) 已重连"
            touch()
            return true
        }
        return false
    }

    /// 标记玩家掉线；immediate 为 true 时立即转 AI（蓝牙断开是明确信号）
    func markDisconnected(_ token: String?, immediate: Bool = false) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token, !singlePlayer else { return false }
        for p in seats {
            guard let p = p, !p.ai, p.token == token else { continue }
            if p.disconnected { return false }
            p.disconnected = true
            p.offlineSince = Int64(now())
            lastEvent = "\(p.name) 掉线，等待重连…"
            if token == ownerToken {
                transferOwner()
            }
            scheduleDisconnectAi(token, immediate ? Room.btDisconnectAiDelayMs : Room.disconnectAiDelayMs)
            touch()
            return true
        }
        return false
    }

    /// 给掉线的真人排一个「到点还没回来就托管」的定时任务；自增代次判断，只有最后一次生效
    private func scheduleDisconnectAi(_ token: String, _ delayMs: Int64) {
        guard let scheduler = scheduler else { return }
        disconnectToken += 1
        let myToken = disconnectToken
        timers()?.asyncAfter(deadline: .now() + .milliseconds(Int(delayMs))) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            if myToken != self.disconnectToken { return }
            guard let p = self.findByToken(token), p.disconnected else { return }
            _ = self.quitByToken(token, intentional: false)
        }
    }

    /// BUG-070：托管只保到本局结束 —— 把「托管中还没回来」的座位清掉；主动退出转成的电脑不动
    func dropManagedSeats() -> Int {
        lock.lock()
        defer { lock.unlock() }
        var droppedSeats = 0
        for seatIndex in 0..<4 {
            guard let p = seats[seatIndex], p.managed else { continue }
            lastEvent = "\(p.name) 托管到本局结束还没回来，座位空出来了"
            let wasOwner = p.reclaimToken != nil && p.reclaimToken == ownerToken
            seats[seatIndex] = nil
            droppedSeats += 1
            if wasOwner {
                transferOwner()
            }
        }
        if droppedSeats > 0 {
            touch()
        }
        return droppedSeats
    }

    /// 还有没有空位（清掉托管座位后要靠它判断还开不开得了下一局）
    func hasEmptySeat() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return seats.contains { $0 == nil }
    }

    /// 人不够开下一局：退回等待房间，等房主拉人 / 补电脑
    private func resetToWaiting() {
        status = .waiting
        game = nil
        awaitRoll = false
        for p in seats {
            if let p = p, !p.ai {
                p.ready = false
            }
        }
        if !lastEvent.contains("座位空出来") {
            lastEvent = "有人没回来，座位空出来了，补齐再开下一局"
        }
        touch()
    }

    /// BUG-070：引擎那只 3 分钟假死兜底到点了 —— 不是替他走一步，是整座转托管
    private func onIdleTakeover(_ seat: Int) {
        _ = markManaged(seat, reason: "3 分钟没动")
    }

    /// BUG-070：把某一家交给电脑托管；座位不挪、牌不动，人一操作立刻还给他
    func markManaged(_ seat: Int, reason: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard seat >= 0, seat < 4 else { return false }
        guard let p = seats[seat], !p.ai else { return false }
        p.managed = true
        p.managedOffline = false
        p.reclaimToken = p.token
        // 托管就等于「跑了」：当场按中途退出扣分；牌局还没结束人就回来，这 2 分在 reclaim 里退回
        let playing = status == .playing && (game == nil || game?.phase != .finished)
        if playing {
            p.totalScore -= Room.quitPenalty
            p.managedPenalty = true
        }
        // 托管那一刻的分：散场落账按这个写
        p.managedFromScore = p.totalScore
        p.tookOverFromHuman = true
        let why = (reason?.isEmpty ?? true) ? "一直没动静" : (reason ?? "")
        lastEvent = "\(p.name) \(why)" + (playing ? "，按中途退出扣 \(Room.quitPenalty) 分（回来再退）" : "，电脑托管")
        if playing {
            // 扣的这一笔必须马上落盘：下一句 setAi 之后账本就跳过这一座了
            persistScoresNow()
        }
        p.ai = true
        p.disconnected = false
        p.offlineSince = 0
        game?.onSeatTakenOver()
        trace("managed", "seat=\(seat) quitPenalty=\(playing) reason=\(why)")
        touch()
        return true
    }

    /// 前端超时把这一座交给电脑：只认真人座位的设备 token
    func manageByToken(_ token: String?, reason: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token, !token.trimmingCharacters(in: .whitespaces).isEmpty else { return false }
        for p in seats {
            guard let p = p, !p.ai, p.token == token else { continue }
            return markManaged(p.seat, reason: reason)
        }
        return false
    }

    /// BUG-051：托管的人回来了 —— 把座位还给他本人（只认「原设备 token」）
    func reclaim(_ token: String?, byAction: Bool = false) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token else { return false }
        for p in seats {
            guard let p = p, p.managed, p.reclaimToken == token else { continue }
            // 在线挂机的人一直在轮询：只看轮询就永远收不回来，这种必须等他真操作
            if !byAction && !p.managedOffline {
                continue
            }
            let original = p.reclaimToken
            let refund = p.managedPenalty
            p.token = original
            p.ai = false
            p.managed = false
            p.managedOffline = false
            p.reclaimToken = nil
            p.tookOverFromHuman = false
            p.disconnected = false
            p.offlineSince = 0
            p.lastSeen = Int64(now())
            // 刚把座位收回来，托管计时从这一刻重新算
            noteSeatAct(p.seat)
            if refund {
                // 牌局还没结束就回来了 —— 托管时按退出扣的 2 分退回，托管期间电脑替他打的输赢作废
                p.totalScore = p.managedFromScore + Room.quitPenalty
                p.managedPenalty = false
                lastEvent = "\(p.name) 回来了，扣的 \(Room.quitPenalty) 分已退回，接着自己打"
            } else {
                lastEvent = "\(p.name) 回来了，接着自己打"
            }
            game?.onSeatReclaimed()
            touch()
            trace("reclaim", "seat=\(p.seat) refund=\(refund) byAction=\(byAction)")
            if refund {
                persistScoresNow()
            }
            return true
        }
        return false
    }

    /// 某座最后一次动手的时间；从没动过手就先记成现在（懒初始化）
    private func lastActAt(_ seat: Int) -> Double {
        let t = now()
        guard seat >= 0, seat < seatActAt.count else { return t }
        if seatActAt[seat] <= 0 {
            seatActAt[seat] = t
        }
        return seatActAt[seat]
    }

    /// 记一笔「这一座真的动了手」：出牌、过、吃碰杠胡、摇骰、聊天都算动手
    private func noteSeatAct(_ seat: Int) {
        guard seat >= 0, seat < seatActAt.count else { return }
        let t = now()
        seatActAt[seat] = t
        if let player = seats[seat], !player.ai, !player.managed {
            lastHumanActAt = t
        }
    }

    /// BUG-070：巡检一遍，谁在线却 3 分钟没动过手，就转托管
    func checkIdleManaged(_ nowMs: Double) -> Int {
        lock.lock()
        defer { lock.unlock() }
        guard status == .playing, let game = game, game.phase != .finished else { return 0 }
        var managedSeats = 0
        for seatIndex in 0..<4 {
            guard let p = seats[seatIndex] else { continue }
            if p.ai || p.managed || p.disconnected { continue }
            if nowMs - lastActAt(seatIndex) >= Double(Room.idleManageMs) {
                if markManaged(seatIndex, reason: "3 分钟没动") {
                    managedSeats += 1
                }
            }
        }
        return managedSeats
    }

    /// OO-17：一局打了很久、却没有任何真人再动过手 —— 用来收掉「全员托管卡在 PLAYING」的僵尸房
    func idlePlayingTooLong(_ nowMs: Double, _ ttlMs: Int64) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard status == .playing else { return false }
        // 还没有真人动过手，判不出「多久没动」，交给其它清理路径
        if lastHumanActAt <= 0 { return false }
        return nowMs - lastHumanActAt >= Double(ttlMs)
    }

    /// 房间里还有没有真人（托管不算「人不在了」）
    func hasHuman() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        for p in seats {
            guard let p = p else { continue }
            if !p.ai || p.managed {
                return true
            }
        }
        return false
    }

    /// 一个真人都不剩 → 整间删掉（按荒庄结一次账再删）
    private func dissolveIfNoHuman() -> Bool {
        if hasHuman() {
            return false
        }
        lastEvent = "房间里没有真人了，房间解散"
        close()
        onDissolved?()
        return true
    }

    // MARK: - 聊天

    /// 牌桌聊一句：只认房里的座位令牌，最长 60 字
    func chat(_ token: String?, _ text: String?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        guard let p = findByToken(token) else { return "你已不在该房间中" }
        var msg = (text ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if msg.isEmpty { return "想说的话不能为空" }
        if msg.count > 60 { msg = String(msg.prefix(60)) }
        // BUG-039：内容过滤 —— 牌桌上不需要脏话，也不欢迎拉人加微信、发手机号
        msg = Room.maskChat(msg) ?? msg
        // BUG-039：每人一秒一条，够喊「碰」了
        let seat = p.seat
        let chatNow = now()
        if seat >= 0, seat < chatAt.count, chatNow - chatAt[seat] < 1000 {
            return "别刷屏，一秒只能发一条"
        }
        if seat >= 0, seat < chatAt.count {
            chatAt[seat] = chatNow
        }
        // 人在牌桌上开口说话，说明没走开：托管计时跟着重置
        noteSeatAct(seat)
        chatSeq += 1
        let item: [String: Any] = [
            "seq": chatSeq,
            "seat": p.seat,
            "name": p.name,
            "text": msg,
            "t": Int64(chatNow)
        ]
        chats.append(item)
        while chats.count > 60 {
            chats.removeFirst()
        }
        return nil
    }

    /// 聊天内容过滤（BUG-039）：脏话、拉人、联系方式一律打码（只替换不拦截）
    static func maskChat(_ text: String?) -> String? {
        guard var masked = text, !masked.isEmpty else { return text }
        for blockWord in chatBlockWords {
            if masked.range(of: blockWord, options: .caseInsensitive) != nil {
                masked = masked.replacingOccurrences(of: blockWord, with: "***",
                                                     options: [.caseInsensitive])
            }
        }
        // 手机号（11 位）
        masked = masked.replacingOccurrences(of: "1[3-9]\\d{9}", with: "***********",
                                             options: [.regularExpression])
        // 微信号 / QQ 号
        masked = masked.replacingOccurrences(of: "(?i)(微信|weixin|wechat|wx|qq)(号|号码)?\\s*[:：]?\\s*[a-z0-9_-]{5,}",
                                             with: "$1号：***", options: [.regularExpression])
        // 光甩一个「abc12345」这种字母+数字混排的串，也要挡
        masked = masked.replacingOccurrences(of: "(?i)[a-z0-9_-]{6,}", with: "***",
                                             options: [.regularExpression])
        return masked
    }

    /// 取 seq 之后的聊天（前端轮询增量）
    func chatSince(_ since: Int) -> [[String: Any]] {
        lock.lock()
        defer { lock.unlock() }
        return chats.filter { item in
            guard let seq = item["seq"] as? Int else { return false }
            return seq > since
        }
    }

    // MARK: - 生命周期

    /// 房间散场：先把分记账再摁停牌局，散场之后玩家回首页看到的还是刚才的分
    func close() {
        lock.lock()
        defer { lock.unlock() }
        // BUG-046：散场前先把没打完的这局结掉（按荒庄）
        if let game = game, game.phase != .finished {
            game.settleForClose("房间散场，本局按荒庄结算")
        }
        // 散场这最后一次落账要带上中途退出转电脑的那几座
        persistScoresAtClose()
        game?.abort()
        status = .finished
        trace("dissolve", "human=\(hasHuman()) seats=\(playerCount())")
    }

    /// 牌局是否正在进行（已开局、本局还没结束）
    func isPlaying() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return status == .playing
    }

    func findByToken(_ token: String?) -> GamePlayer? {
        guard let token = token else { return nil }
        for p in seats {
            if let p = p, p.token == token {
                return p
            }
        }
        return nil
    }

    /// 状态轮询的「一次锁」入口（O-03）
    func prepareState(_ token: String?) -> GamePlayer? {
        lock.lock()
        defer { lock.unlock() }
        // 本局打完的那一下要在这儿结账：状态页是玩家看到结算的唯一入口
        checkFinished()
        // BUG-051：掉线被转电脑以后 token 已经换成 ai-*，先按原设备 token 认一次座位
        _ = reclaim(token, byAction: false)
        guard let me = findByToken(token) else { return nil }
        // 每一次状态轮询都算「还活着」
        if !me.ai {
            if me.disconnected {
                _ = markReconnected(token)
            }
            me.lastSeen = Int64(now())
        }
        // BUG-070：人还在轮询但手上 3 分钟没动作，就把这一座转托管
        _ = checkIdleManaged(now())
        // 2026-12-07：切后台回来时读秒表已经作废，这里续上
        game?.onClientSeen()
        return me
    }

    /// 这张会话票据对不对得上这一座（O-06）
    func checkTicket(_ token: String?, _ ticket: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token, !token.isEmpty else { return false }
        guard let p = findByToken(token) else { return false }
        guard let want = p.ticket, !want.isEmpty else { return true }
        return (ticket ?? "").trimmingCharacters(in: .whitespaces) == want
    }

    /// BUG-108：带托管的座位也能验票（拿 reclaimToken 比一次）
    func checkTicketLoose(_ token: String?, _ ticket: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token, !token.isEmpty else { return false }
        if checkTicket(token, ticket) {
            return true
        }
        for p in seats {
            guard let p = p, p.reclaimToken == token else { continue }
            guard let want = p.ticket, !want.isEmpty else { return true }
            return (ticket ?? "").trimmingCharacters(in: .whitespaces) == want
        }
        return false
    }

    func isOwner(_ token: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let token = token else { return false }
        return token == ownerToken
    }

    /// 玩家点「准备」：最后一个点上准备的，把四家凑齐了就直接开局
    func ready(_ token: String?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        if status == .playing {
            return "游戏已经开始了"
        }
        guard let p = findByToken(token) else { return "不在房间中" }
        if !p.ready {
            p.ready = true
            lastEvent = "\(p.name) 已准备"
            touch()
        }
        return startWhenAllReady(token)
    }

    /// 四家是不是都准备好了：电脑入座即算准备，真人得自己点
    func allReady() -> Bool {
        for p in seats {
            guard let p = p else { return false }
            if !p.ai, !p.ready {
                return false
            }
        }
        return true
    }

    func start(_ token: String?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        if !isOwner(token) {
            return "只有房主可以开始游戏"
        }
        if status == .playing {
            return "游戏已经开始"
        }
        if playerCount() < 4 {
            return "人数不足，需要 4 位玩家（可添加电脑补位）"
        }
        if !allReady() {
            return "还有玩家没准备，等大家都点了「准备」再开局"
        }
        return startWhenAllReady(token)
    }

    /// 四家到齐且都准备了就开局。
    /// iOS 买断版：没有借分 / 充值，也就没有「分不够不许开局」——见底自动补开局分，照打。
    private func startWhenAllReady(_ token: String?) -> String? {
        if status != .waiting || playerCount() < 4 || !allReady() {
            return nil
        }
        refillScoresIfNeeded()
        startHand()
        return nil
    }

    /// 分数见底自动补开局分（爸爸 2026-12-09 定：没有分就自动加 20 分，牌局永远接得下去）
    /// 只在「已经打光 / 打成负分」时补，正常有分不动它；补完立刻落账，别被进程退出吞掉。
    func refillScoresIfNeeded() {
        for p in seats {
            guard let p = p, !p.ai else { continue }
            if p.totalScore <= 0 {
                let before = p.totalScore
                p.totalScore = settings.initialScore
                lastEvent = "\(p.name) 分数见底（\(before) 分），自动补到 \(settings.initialScore) 分"
                trace("refill", "seat=\(p.seat) from=\(before)")
                persistScoresNow()
            }
        }
    }

    /// 记这一局的胜负（胜率用）：真人每局 hands+1，胡了这局 wins+1
    private func recordHandResult(_ game: Game) {
        guard let stats = stats, let result = game.result else { return }
        let winners = result.winners.map { $0.seat }
        for p in seats {
            guard let p = p, !p.ai, let key = p.ledgerKey else { continue }
            stats.record(key, win: winners.contains(p.seat))
        }
        stats.flushNow()
    }

    /// 开新的一局：本局序号 +1，需要重新定庄时摇骰子，然后把牌局推起来
    private func startHand() {
        var list: [GamePlayer] = []
        for p in seats {
            if let p = p { list.append(p) }
        }
        handNo += 1
        handSeq += 1
        // 新一局从头算托管计时：上一局动手的旧时间不能带进来
        seatActAt = [0, 0, 0, 0]
        // 开局这一刻本身就有人在操作，僵尸房计时从这儿起算
        lastHumanActAt = now()
        // 只有开局 / 换新桌时才摇骰定庄；庄家连庄、下家坐庄都直接沿用座位
        if diceDecide {
            for seatIndex in 0..<4 {
                diceA[seatIndex] = diceRandom.nextInt(6) + 1
                diceB[seatIndex] = diceRandom.nextInt(6) + 1
                dealerRolled[seatIndex] = false
            }
            // BUG-019：平点比单颗大的那颗，两颗都一样再比座位顺序
            var best = -1
            var bestHigh = -1
            for seatIndex in 0..<4 {
                let total = diceA[seatIndex] + diceB[seatIndex]
                let high = max(diceA[seatIndex], diceB[seatIndex])
                if total > best || (total == best && high > bestHigh) {
                    best = total
                    bestHigh = high
                    dealerSeat = seatIndex
                }
            }
            dealerReason = "点大坐庄"
        }
        dealerDiceA = diceA[dealerSeat]
        dealerDiceB = diceB[dealerSeat]
        let g = Game(settings: settings, players: list, random: JavaRandom(), scheduler: scheduler,
                     aiDelayMs: aiDelayMs, sharedLock: lock)
        game = g
        // BUG-070：单机里 3 分钟没动静，整座转托管，人一操作就还回去
        g.idleTakeover = { [weak self] seat in
            self?.onIdleTakeover(seat)
        }
        g.timerScheduler = timerScheduler
        status = .playing
        trace("deal", "hand=\(handNo) dealer=\(dealerSeat) seats=\(playerCount())"
              + (singlePlayer ? " single=1" : ""))
        lastEvent = handName() + " 开始（" + (tableNo > 1 ? "第 \(tableNo) 桌 · " : "") + roundWind() + "风圈）"
        touch()
        // 摇骰分三段，一段一段摇，谁的那一颗就谁摇：
        //   ① 定庄（只有开桌那局）：四家各摇两颗；
        //   ② 开门第一把：庄家摇两颗，数到哪家就由那家再摇；
        //   ③ 开门第二把：数到的那家再摇两颗，两把合计定牌尾留几叠。
        let waitDealer = hasHumanSeat() && diceDecide
        awaitRoll = waitDealer
        rollStage = waitDealer ? 1 : 0
        // 这一局要走定庄骰过场，庄家先不算数：播完在 enterOpenDealerRoll 里放开
        dealerRevealed = !diceDecide
        rollToken += 1
        // 两把骰子得一把一把摇，抓牌要等最后一把：开局先按等待上限按住，摇完才放牌
        g.start(dealerSeat, huangZhuangPending, Int(Room.rollWaitMs))
        huangZhuangPending = false
        if !paced() {
            // 不看动画的场合（测试 / 慢速电脑）：两把骰子算一起摇完，牌一次发完
            dealerRevealed = true
            g.revealOpenDice1()
            g.revealOpenDice2()
        } else {
            // 摇完之前谁也不许搬牌
            g.holdDeal()
            if waitDealer {
                // 电脑的骰子不用等人点：开局就算摇过，真人各自点一次自己的
                for seatIndex in 0..<4 {
                    dealerRolled[seatIndex] = !isHumanSeat(seatIndex)
                }
                lastEvent = "四家摇骰定庄，请各自投骰子"
                scheduleAutoRoll(rollToken)
            } else if diceDecide {
                // 纯电脑对局也得把定庄骰播完，播完再进开门
                scheduleStage(rollToken, Room.dealerDiceMs) { t in
                    self.enterOpenDealerRoll(t, true)
                }
            } else {
                // 没有定庄这一步：直接进开门第一把
                enterOpenDealerRoll(rollToken, true)
            }
        }
        if g.phase == .finished {
            status = .finished
        }
    }

    /// 桌上有真人吗：全是电脑就不用等人点投骰
    private func hasHumanSeat() -> Bool {
        return seats.contains { $0 != nil && !$0!.ai }
    }

    /// 这个座位是不是真人（空位不算）
    private func isHumanSeat(_ seat: Int) -> Bool {
        guard seat >= 0, seat < seats.count, let p = seats[seat] else { return false }
        return !p.ai
    }

    /// 要不要一段一段播动画：跟 DealFlow 的发牌节奏保持一致
    private func paced() -> Bool {
        return scheduler != nil && aiDelayMs > 0 && aiDelayMs <= 3000
    }

    /// 点完骰子到开始抓牌之间留多久：只剩开门骰 + 庄家念口诀
    private func diceAnimMs() -> Int64 {
        return 4_200
    }

    /// 隔一会儿再往下走一段：只认当前的令牌，玩家中途点了、或者这局已经结束，这次调度就作废
    private func scheduleStage(_ token: Int, _ delayMs: Int64, _ step: @escaping (Int) -> Void) {
        guard let scheduler = scheduler else {
            step(token)
            return
        }
        scheduler.asyncAfter(deadline: .now() + .milliseconds(Int(max(1, delayMs))) + .milliseconds(1)) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            if token != self.rollToken || self.status != .playing {
                return
            }
            step(token)
            self.touch()
        }
    }

    /// ② 开门第一把：庄家摇两颗，数到哪家就由那家再摇
    private func enterOpenDealerRoll(_ token: Int, _ log: Bool) {
        // 定庄骰已经播完，从这一步起牌桌可以正常标庄
        dealerRevealed = true
        if isHumanSeat(dealerSeat) {
            awaitRoll = true
            rollStage = 2
            lastEvent = "请投骰子开门"
            scheduleAutoRoll(token)
            return
        }
        awaitRoll = false
        rollStage = 2
        if log {
            lastEvent = "庄家摇骰开门"
        }
        game?.revealOpenDice1()
        scheduleStage(token, Room.openRollMs) { t in
            self.enterOpenPick(t, true)
        }
    }

    /// ③ 开门第二把：庄家数到的那家再摇两颗，两把合计定牌尾留几叠
    private func enterOpenPick(_ token: Int, _ log: Bool) {
        if let game = game, isHumanSeat(game.openSeat) {
            awaitRoll = true
            rollStage = 3
            lastEvent = "数到你了，请投骰子"
            scheduleAutoRoll(token)
            return
        }
        awaitRoll = false
        rollStage = 0
        if log {
            lastEvent = "摇骰开门"
        }
        if let game = game {
            game.revealOpenDice2()
            game.ackRollDice(Int(diceAnimMs()))
        }
    }

    /// 现在桌上还剩几个真人
    private func humanCount() -> Int {
        return seats.reduce(0) { count, p in
            guard let p = p, !p.ai else { return count }
            return count + 1
        }
    }

    /// 桌上只剩一个真人（单机，或联机里别人都退了）
    func singleHumanNow() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        return humanCount() <= 1
    }

    /// 桌上那个真人，前端最近还在拉状态吗（8 秒内有过一次）
    func clientWatching() -> Bool {
        lock.lock()
        defer { lock.unlock() }
        let t = now()
        for p in seats {
            guard let p = p, !p.ai else { continue }
            if t - Double(p.lastSeen) < Double(AiFlow.clientAliveMs) {
                return true
            }
        }
        return false
    }

    /// 真人迟迟不投骰：到点自动投，牌局不会卡在开局
    private func scheduleAutoRoll(_ token: Int) {
        guard let scheduler = scheduler else {
            awaitRoll = false
            return
        }
        // 单机局（桌上只剩一个真人）不催你：没人等着，等你自己点。
        // BUG-068：不催不等于永远不兜底，客户端切后台时得有人把牌局推下去，所以留 3 分钟。
        // 单机但人在看牌：照联机一样读 15 秒，到点自己摇（2026-12-07 爸爸定 B）
        let waitMs = (singleHumanNow() && !clientWatching()) ? Room.idleManageMs : Room.rollWaitMs
        scheduler.asyncAfter(deadline: .now() + .milliseconds(Int(waitMs))) { [weak self] in
            guard let self = self else { return }
            self.lock.lock()
            defer { self.lock.unlock() }
            if token != self.rollToken || !self.awaitRoll {
                return
            }
            // 等不到人点：剩下的骰子一起替你摇完，别让牌局卡在开局
            let stage = self.rollStage
            self.awaitRoll = false
            self.rollStage = 0
            if stage == 1 {
                // 定庄：没点的真人当作已经摇过，播完结果接着走开门
                self.dealerRolled = [true, true, true, true]
                self.rollStage = 2
                self.rollToken += 1
                self.lastEvent = "等不到人投骰，自动摇完定庄"
                self.scheduleStage(self.rollToken, Room.dealerDiceMs) { t in
                    self.enterOpenDealerRoll(t, true)
                }
                self.touch()
                return
            }
            self.lastEvent = "等不到人投骰，自动投骰开局"
            if let game = self.game {
                game.revealOpenDice1()
                game.revealOpenDice2()
                game.ackRollDice(Int(self.diceAnimMs()))
            }
            self.touch()
        }
    }

    /// 真人点了「投骰子」：把属于他那一步的骰子摇出去，播完再轮到下一个人
    func rollDice(_ token: String?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        guard let player = findByToken(token) else { return "你已不在该房间中" }
        guard awaitRoll, let game = game, status == .playing else { return nil }
        // 骰子是谁的就谁摇：别人点了不改任何状态，只回一句提示
        let needSeat = needRollSeat()
        if needSeat >= 0, player.seat != needSeat {
            let owner = seats[needSeat]
            return "这局该 \((owner?.name) ?? "庄家") 摇骰子"
        }
        if rollStage == 1 {
            // ① 定庄：四家各摇各的两颗；四家都摇完才播结果、进开门
            let seat = player.seat
            guard seat >= 0, seat < 4 else { return nil }
            if dealerRolled[seat] {
                return "你已经摇过了，等其他人摇完就定庄"
            }
            dealerRolled[seat] = true
            lastEvent = "\(player.name) 摇出 \(diceTotal(seat)) 点"
            // 还有真人的骰子没摇：留着提示，等他自己点
            var stillWaiting = false
            for seatIndex in 0..<4 where isHumanSeat(seatIndex) && !dealerRolled[seatIndex] {
                stillWaiting = true
                break
            }
            // 每有人摇一次就重新计时：几个人轮流点，不会被第一个人的倒计时催走
            rollToken += 1
            if stillWaiting {
                scheduleAutoRoll(rollToken)
                touch()
                return nil
            }
            awaitRoll = false
            rollStage = 2
            lastEvent = "四家摇骰定庄"
            scheduleStage(rollToken, Room.dealerDiceMs) { t in
                self.enterOpenDealerRoll(t, true)
            }
            touch()
            return nil
        }
        if rollStage == 2 {
            // ② 开门第一把：庄家这两颗出去，数到哪家播完再问那家
            awaitRoll = false
            rollToken += 1
            lastEvent = "庄家摇骰开门"
            game.revealOpenDice1()
            scheduleStage(rollToken, Room.openRollMs) { t in
                self.enterOpenPick(t, true)
            }
            touch()
            return nil
        }
        // ③ 开门第二把：数到的那家这两颗出去，两把齐全，开抓
        awaitRoll = false
        rollStage = 0
        rollToken += 1
        lastEvent = "摇骰开门"
        game.revealOpenDice2()
        game.ackRollDice(Int(diceAnimMs()))
        touch()
        return nil
    }

    /// 这一步的骰子该哪个座位摇：-1 表示谁点都行
    private func needRollSeat() -> Int {
        if rollStage <= 1 {
            return -1
        }
        if rollStage == 3, let game = game, game.openSeat >= 0 {
            return game.openSeat
        }
        return dealerSeat
    }

    /// 再来一局（房主或单机玩家）；本桌 4 圈打满时开新桌并重新摇骰定庄
    func nextHand(_ token: String?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        if status == .playing {
            return "本局还没结束"
        }
        // 点「继续」本身就是一次真实操作：先把这一座从托管里收回来，再清「本局结束还没回来」的座位
        _ = reclaim(token, byAction: true)
        let dropped = dropManagedSeats()
        if dropped > 0 && hasEmptySeat() {
            // 清完一个真人都不剩（单机房玩家掉线没回来）：整间删掉，别挂着
            if dissolveIfNoHuman() {
                return nil
            }
            resetToWaiting()
            return nil
        }
        guard let requester = findByToken(token) else { return "不在房间中" }
        if !singlePlayer && !isOwner(token) {
            return "只有房主可以开始下一局"
        }
        // iOS 买断版不卡分（见文件头）：谁都可以接着开下一局
        _ = requester
        if tableOver {
            newTable()
        } else {
            advanceDealer()
        }
        startHand()
        return nil
    }

    /// 一局结束后的庄家：庄家赢或荒庄都连庄；庄家输了就换下家坐庄（不摇骰）
    private func advanceDealer() {
        guard let res = game?.result else {
            applyHandResult(false, true)
            return
        }
        var dealerWin = false
        for w in res.winners where w.seat == dealerSeat {
            dealerWin = true
            break
        }
        applyHandResult(res.drawGame, dealerWin)
    }

    /// 按上一局的结果推进庄家：荒庄 / 庄家胡 → 连庄；庄家输 → 下家坐庄
    func applyHandResult(_ drawGame: Bool, _ dealerWin: Bool) {
        diceDecide = false
        if drawGame {
            huangZhuangPending = settings.huangZhuangDouble
            dealerReason = "荒庄连庄"
            return
        }
        if dealerWin {
            dealerReason = "胡牌连庄"
            return
        }
        dealerSeat = (dealerSeat + 1) % 4
        dealerReason = "下家坐庄"
        roundProgress += 1
        if roundProgress >= Room.handsPerRound {
            if roundIndex >= Room.roundsPerTable {
                // 最后一圈打完：本桌结束，局名停在「北四局」，等开新桌
                roundProgress = Room.handsPerRound - 1
                roundIndex = Room.roundsPerTable
                tableOver = true
            } else {
                roundProgress = 0
                roundIndex += 1
            }
        }
    }

    /// 4 圈打完，重新开一桌：重置圈数，庄家重新摇骰确定
    func newTable() {
        tableNo += 1
        // 新桌从第 1 手重新数：手数只在同一桌里有意义
        handNo = 0
        roundIndex = 1
        roundProgress = 0
        tableOver = false
        diceDecide = true
        dealerSeat = 0
    }

    /// 当前圈风：东 / 南 / 西 / 北
    func roundWind() -> String {
        let winds = Array("东南西北")
        let windIndex = max(0, min(winds.count - 1, roundIndex - 1))
        return String(winds[windIndex])
    }

    /// 局名：庄家风位 + 该庄家第几次坐庄，例如「东一局」「南一局」
    func handName() -> String {
        let winds = Array("东南西北")
        let nums = Array("一二三四")
        let wind = max(0, min(3, roundProgress))
        let num = max(1, min(4, roundIndex)) - 1
        return String(winds[wind]) + String(nums[num]) + "局"
    }

    /// 每个座位摇出的骰子点数之和
    func diceTotal(_ seat: Int) -> Int {
        guard seat >= 0, seat < 4 else { return 0 }
        return diceA[seat] + diceB[seat]
    }

    /// 定庄那一步，这个座位是否已经摇过自己的骰子
    func hasDealerRolled(_ seat: Int) -> Bool {
        guard seat >= 0, seat < 4 else { return false }
        return dealerRolled[seat]
    }

    // MARK: - 出牌

    func act(_ token: String?, _ action: Action?) -> String? {
        lock.lock()
        defer { lock.unlock() }
        guard let p = findByToken(token) else { return "不在这局游戏中" }
        // BUG-002：电脑座位的 token 是固定串，谁都能猜到；电脑只由本地 AI 驱动
        if p.ai {
            return "电脑座位不能代操作"
        }
        guard let game = game, status == .playing else { return "游戏未开始" }
        if !game.act(p.seat, action) {
            return "当前不能执行该操作"
        }
        // 这一手是真的点了（不是引擎替打），把「最后一次动手」往后推
        noteSeatAct(p.seat)
        if game.phase == .finished {
            status = .finished
            lastEvent = "本局结束"
        }
        touch()
        return nil
    }

    // MARK: - 记账

    func touch() {
        lastActive = now()
        persistScores()
    }

    /// 把四家的分写进本机账本（只记真人，电脑不占名字）；出牌路径上只改内存，合并写盘
    func persistScores() {
        guard let archive = scoreArchive else { return }
        for p in seats {
            guard let p = p, !p.ai, let key = p.ledgerKey else { continue }
            archive.putDeferred(key, p.totalScore)
        }
        archive.flushSoon()
    }

    /// 立刻落账（BUG-036）：结算、退房、散场这些「关掉 App 也不能丢」的点用它
    func persistScoresNow() {
        guard let archive = scoreArchive else { return }
        for p in seats {
            guard let p = p, !p.ai, let key = p.ledgerKey else { continue }
            archive.putDeferred(key, p.totalScore)
        }
        archive.flushNow()
    }

    /// BUG-046：散场专用落账 —— 除了还在座上的真人，中途退出转成电脑的那几座也要写
    func persistScoresAtClose() {
        guard let archive = scoreArchive else { return }
        var diff = 0
        for p in seats {
            // 写：还在座上的真人，或者中途转电脑的那几座；纯电脑座位不记账
            guard let p = p else { continue }
            if p.ai && !p.tookOverFromHuman { continue }
            let actual = p.totalScore
            // 2026-12-07：托管 / 中途退出就等于「跑了」——账本写托管那一刻的快照
            let booked = p.managedPenalty ? p.managedFromScore : actual
            guard let key = p.ledgerKey else { continue }
            archive.putDeferred(key, booked)
            diff += booked - actual
        }
        if diff != 0 {
            // 这一局托管座位那部分进出不能凭空消失，也不能摊到别家头上：记进「托管差额」公共科目
            archive.flushNow()
            // BUG-113：peek 的 -1 是「没记过」的哨兵，不能当余额；记过就原样取（允许为负）
            let pool = archive.has(Room.managedPoolKey) ? archive.peek(Room.managedPoolKey) : 0
            let raw = archive.has(Room.managedRawKey) ? archive.peek(Room.managedRawKey) : 0
            archive.putDeferred(Room.managedPoolKey, pool - diff)
            // OO-08：影子账按 -diff 原样累加
            archive.putDeferred(Room.managedRawKey, raw - diff)
        }
        // 散场这一笔必须当场落（BUG-036）
        archive.flushNow()
        trace("settle", "diff=\(diff) hands=\(handNo)")
    }

    func checkFinished() {
        lock.lock()
        defer { lock.unlock() }
        if status == .playing, let game = game, game.phase == .finished {
            status = .finished
            // 这一局的胜负记进胜率（买断版不靠借分，胜率是玩家唯一能看的长线数据）
            recordHandResult(game)
            // 分数见底自动补开局分，下一局「继续」就能开
            refillScoresIfNeeded()
            // 结算这一下落盘：玩家看完结算页直接关 App，分也不能丢
            persistScoresNow()
            // 这局结束了人还没回来（只剩电脑），房间到这里就结束，直接删掉重新加人
            _ = dissolveIfNoHuman()
        }
    }

    func isEmpty() -> Bool {
        return playerCount() == 0
    }
}
