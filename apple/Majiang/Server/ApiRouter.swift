//
//  ApiRouter.swift
//  青岛麻将 · iOS · 牌局接口
//
//  对应安卓 com.majiang.app.server.ApiRouter（约 2900 行）的 iOS 版。
//  只搬「单机能用得上」的那一组，安卓那边靠钱包 / 广告 / 支付活着的接口整块不搬：
//  · 支付 /api/pay/**、充值、钱包改名与迁移 —— 买断版没有这些东西；
//  · 借分 /api/rooms/{id}/loan、/adStart —— 同上；
//  · 连连看休息局奖励 /api/link/** —— 奖励是发分，买断版不发分。
//  被删掉的这些路径统一回一句「已购买完整版，无需再付费」，老前端点到也不会崩。
//
//  返回体与安卓一致：{success:true,data:…} / {success:false,message:…}。
//

import Foundation

/// 业务失败：直接带一句给用户看的话（对应安卓 ApiException）
struct ApiError: Error {
    let message: String
    init(_ message: String) { self.message = message }
}

final class ApiRouter {

    /// O-06 粗限流：同一个座位 10 秒内最多 60 个动作
    private static let actionWindowMs: Double = 10_000
    private static let actionLimit = 60

    let service: GameService
    let wwwRoot: URL
    let filesDir: URL
    /// 本机设备身份：一台机器终身不变，账本按它记账
    let deviceToken: String

    private var avatarBlobs: [String: String] = [:]
    private var actionWindow: [String: (Double, Int)] = [:]
    private let lock = NSRecursiveLock()

    init(service: GameService, wwwRoot: URL, filesDir: URL, deviceToken: String) {
        self.service = service
        self.wwwRoot = wwwRoot
        self.filesDir = filesDir
        self.deviceToken = deviceToken
    }

    // MARK: - 入口

    /// 处理一次 /api 请求，返回 (JSON 文本, Content-Type)
    func handle(_ method: String, _ path: String, _ query: [String: String], _ body: Data) -> (String, String) {
        #if DEBUG
        let qTok = (query["token"] ?? "").suffix(8)
        let qTic = (query["ticket"] ?? "").suffix(6)
        Log.info("API", "→ \(method) \(path) [token…\(qTok) ticket…\(qTic)]")
        #endif
        do {
            let payload = try dispatch(method, path, query, body)
            // 写操作成功后叫醒所有连着的页面（房主自己的 WebView + 局域网加入者）：
            // 与安卓 LocalServer 的 broadcastRoomId 同一时机，前端收到就立刻拉一次 /state
            notifyRooms(path)
            return (ApiRouter.encode(payload), "application/json; charset=utf-8")
        } catch let error as ApiError {
            #if DEBUG
            let tk = (query["token"] ?? "").suffix(8)
            let tc = (query["ticket"] ?? "").suffix(6)
            var bodyHint = ""
            if let text = String(data: body, encoding: .utf8), !text.isEmpty {
                bodyHint = String(text.prefix(160))
            }
            Log.info("API", "❌ \(method) \(path) token…\(tk) ticket…\(tc) → \(error.message) | body=\(bodyHint)")
            #endif
            return (ApiRouter.encode(fail(error.message)), "application/json; charset=utf-8")
        } catch {
            return (ApiRouter.encode(fail("操作失败")), "application/json; charset=utf-8")
        }
    }

    /// 这一步是不是「动了房间」的操作
    private static let writeOps: Set<String> = [
        "start", "ready", "addAi", "roll", "next", "reclaim",
        "manage", "leave", "kick", "action", "chat"
    ]

    /// 写操作后广播一条轻量 room-state
    private func notifyRooms(_ path: String) {
        let parts = path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
        guard parts.count >= 5, parts.count > 2, parts[2] == "rooms" else { return }
        guard ApiRouter.writeOps.contains(parts[4]) else { return }
        WsServer.shared.broadcastRoomState(parts[3])
    }

    private func dispatch(_ method: String, _ path: String, _ query: [String: String], _ body: Data) throws -> Any {
        let parts = path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
        // parts[0] 是空串，parts[1] = "api"
        guard parts.count >= 3 else {
            throw ApiError("接口不存在")
        }
        let head = parts[2]

        /* ---------------------- 本机存档 ---------------------- */
        if head == "local" {
            return try dispatchLocal(method, parts, query, body)
        }
        if head == "skins" || head == "skin-sets" {
            if head == "skins" {
                return method == "POST" ? try saveLocalSkins(body) : try loadLocalSkins()
            }
            return try skinSets()
        }
        if head == "security" {
            if parts.count == 4 && parts[3] == "status" {
                return json(ok(securityStatus()))
            }
            if parts.count == 5 && parts[3] == "write-errors" && parts[4] == "ack" {
                return json(ok(nil))
            }
            throw ApiError("接口不存在")
        }
        // 买断版没有支付 / 借分 / 休息局奖励：老前端点到这些路径时给一句明确的话
        if head == "pay" {
            throw ApiError("已购买完整版，无需再付费")
        }
        if head == "link" {
            throw ApiError("完整版没有休息局奖励")
        }
        if head == "wallet" {
            if parts.count == 3 {
                return json(ok(try walletInfo(query["playerName"] ?? "", query["roomId"], query["token"])))
            }
            throw ApiError("已购买完整版，无需再付费")
        }
        guard head == "rooms" else {
            throw ApiError("接口不存在")
        }

        /* ------------------------ /api/rooms ------------------------ */
        if parts.count == 3 {
            if method == "POST" {
                return try createRoom(body)
            }
            // OO-02：房间列表下线
            throw ApiError("房间列表已下线，请用房号加入")
        }
        if parts.count == 4 && parts[3] == "join" {
            return try joinRoom(body)
        }
        if parts.count == 4 {
            // BUG-121：前端「带房号直连」调的就是这里，只回存在与否
            return json(ok(["exists": service.find(parts[3]) != nil]))
        }
        if parts.count == 5 && parts[4] == "join" {
            return try joinRoom(body)
        }
        guard parts.count >= 5 else {
            throw ApiError("接口不存在")
        }
        let roomId = parts[3]
        let op = parts[4]
        switch op {
        case "exists":
            return json(ok(["exists": service.find(roomId) != nil]))
        case "state":
            return try stateResult(roomId, query["token"], query["ticket"], query["since"])
        case "start":
            return try start(roomId, body)
        case "ready":
            return try ready(roomId, body)
        case "addAi":
            return try addAi(roomId, body)
        case "roll":
            return try roll(roomId, body)
        case "next":
            return try next(roomId, body)
        case "reclaim":
            return try reclaimSeat(roomId, body)
        case "manage":
            return try manageSeat(roomId, body)
        case "leave":
            return try leave(roomId, body)
        case "kick":
            return try kick(roomId, body)
        case "action":
            return try action(roomId, body)
        case "chat":
            if method == "POST" {
                return try postChat(roomId, body)
            }
            return try getChat(roomId, query["token"], query["ticket"], query["since"])
        default:
            throw ApiError("接口不存在")
        }
    }

    /// 本机存档一组：设置 / 皮肤 / 战绩 / 档案 / 设备 / 备份 / 头像
    private func dispatchLocal(_ method: String, _ parts: [String],
                               _ query: [String: String], _ body: Data) throws -> Any {
        guard parts.count >= 4 else { throw ApiError("接口不存在") }
        switch parts[3] {
        case "settings":
            return method == "POST" ? try saveLocalSettings(body) : json(ok(readLocalJson(settingsFile())))
        case "skins":
            return method == "POST" ? try saveLocalSkins(body) : try loadLocalSkins()
        case "profile":
            if method == "POST" { return try saveLocalProfile(body) }
            return try loadLocalProfile(query["playerName"])
        case "device":
            return json(ok(["token": deviceToken]))
        case "history":
            if parts.count == 5 && parts[4] == "summary" {
                return try historySummary()
            }
            if method == "POST" { return try saveLocalHistory(body) }
            return json(ok(readLocalArray(historyFile()) ?? []))
        case "avatar":
            guard parts.count == 5 else { throw ApiError("接口不存在") }
            let blob = avatarBlobs[parts[4]] ?? ""
            return blob.isEmpty ? "" : blob
        case "backup":
            return json(ok(["label": "本机存档", "at": Int(Date().timeIntervalSince1970 * 1000)]))
        case "becomeOwner":
            // 单机 iOS 不需要换房东；联机接管走同一套状态接口
            return json(ok(nil))
        default:
            throw ApiError("接口不存在")
        }
    }

    // MARK: - 房间业务

    private func createRoom(_ body: Data) throws -> Any {
        let req = parse(body)
        let playerName = clean(req?["playerName"] as? String, "玩家")
        let single = ((req?["mode"] as? String) ?? "").lowercased() == "single"
        let settings = ApiRouter.settings(from: req?["settings"] as? [String: Any])
        let room = try service.createRoom(req?["roomName"] as? String, playerName, settings, single, deviceToken)
        guard let host = room.seats[0] ?? room.seats[1] else {
            throw ApiError("房间创建失败")
        }
        // BUG-073：房主自己的头像 / 称号 / VIP 也记上，加入者才看得见
        applyProfile(room, host, req?["avatar"] as? String, req?["title"] as? String,
                     (req?["vip"] as? NSNumber)?.intValue)
        var data: [String: Any] = [
            "roomId": room.id,
            "token": host.token ?? "",
            // O-06：房主也拿一张票，自己那一座的动作同样要验
            "ticket": host.ticket ?? "",
            "seat": host.seat,
            "single": room.singlePlayer
        ]
        data["state"] = GameView.build(room, host)
        return json(ok(data))
    }

    private func joinRoom(_ body: Data) throws -> Any {
        guard let req = parse(body) else { throw ApiError("参数错误") }
        let playerName = clean(req["playerName"] as? String, "玩家")
        // 加入者带了设备 token 就用他的；空 token 交给 addHuman 新开一座
        let joinToken = (req["deviceToken"] as? String)?.trimmingCharacters(in: .whitespaces)
        let me = try service.joinRoom(req["roomId"] as? String, playerName,
                                      (joinToken?.isEmpty ?? true) ? nil : joinToken)
        let room = try service.require(req["roomId"] as? String)
        applyProfile(room, me, req["avatar"] as? String, req["title"] as? String,
                     (req["vip"] as? NSNumber)?.intValue)
        var data: [String: Any] = [
            "roomId": room.id,
            "token": me.token ?? "",
            "ticket": me.ticket ?? "",
            "seat": me.seat
        ]
        data["state"] = GameView.build(room, me)
        return json(ok(data))
    }

    private func start(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = try service.require(roomId)
        try checkSeat(room, token, req?["ticket"] as? String)
        if let err = room.start(token) { throw ApiError(err) }
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func ready(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = try service.require(roomId)
        try checkSeat(room, token, req?["ticket"] as? String)
        if let err = room.ready(token) { throw ApiError(err) }
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func addAi(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = try service.require(roomId)
        try checkSeat(room, token, req?["ticket"] as? String)
        if !room.isOwner(token) { throw ApiError("只有房主可以添加电脑") }
        if room.status == .playing { throw ApiError("游戏已开始") }
        if room.freeSeat() == nil { throw ApiError("房间已满") }
        _ = room.addAi()
        room.touch()
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func roll(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = try service.require(roomId)
        // BUG-108：托管中座位 token 已是 ai-*，这里用宽松验票（认 reclaimToken 上的票）
        if !room.checkTicketLoose(token, req?["ticket"] as? String) {
            throw ApiError("会话已过期，请重新进房")
        }
        // BUG-051：托管中被摇醒了，点一下骰子就把座位收回
        _ = room.reclaim(token, byAction: true)
        if let err = room.rollDice(token) { throw ApiError(err) }
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func next(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = try service.require(roomId)
        try checkSeat(room, token, req?["ticket"] as? String)
        if let err = room.nextHand(token) { throw ApiError(err) }
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func manageSeat(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        guard let token = token, !token.trimmingCharacters(in: .whitespaces).isEmpty else {
            throw ApiError("缺少令牌")
        }
        let room = try service.require(roomId)
        if !room.checkTicketLoose(token, req?["ticket"] as? String) {
            throw ApiError("会话已过期，请重新进房")
        }
        _ = room.manageByToken(token, reason: "按钮摆着没点")
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func reclaimSeat(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        guard let token = token, !token.trimmingCharacters(in: .whitespaces).isEmpty else {
            throw ApiError("缺少令牌")
        }
        let room = try service.require(roomId)
        if !room.checkTicketLoose(token, req?["ticket"] as? String) {
            throw ApiError("会话已过期，请重新进房")
        }
        _ = room.reclaim(token, byAction: true)
        return try stateResult(roomId, token, req?["ticket"] as? String, nil)
    }

    private func leave(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        let room = service.find(roomId)
        // O-06：退出也要验票
        if let room = room, room.findByToken(token) != nil {
            try checkSeat(room, token, req?["ticket"] as? String)
        }
        if let room = room {
            // 退房这一刻的分先记账
            room.persistScores()
            _ = room.quitByToken(token)
            if !room.hasHuman() {
                // 一个真人都不剩（单机退出就是这种）：整间散掉
                room.close()
                service.remove(roomId)
            }
        }
        return json(ok(nil))
    }

    private func kick(_ roomId: String, _ body: Data) throws -> Any {
        let req = parse(body)
        let token = req?["token"] as? String
        var target = req?["targetToken"] as? String
        var targetSeat = -1
        if let raw = req?["targetSeat"] {
            // BUG-119：前端传的是不带引号的数字，JSON 解出来是 NSNumber，别按字符串硬转
            if let number = raw as? NSNumber {
                targetSeat = number.intValue
            } else if let text = raw as? String, let value = Int(text) {
                targetSeat = value
            } else {
                throw ApiError("座位号不对")
            }
        }
        let room = try service.require(roomId)
        try checkSeat(room, token, req?["ticket"] as? String)
        if !room.isOwner(token) { throw ApiError("只有房主才能踢人") }
        let me = room.findByToken(token)
        if targetSeat >= 0 {
            if let me = me, me.seat == targetSeat { throw ApiError("不能踢自己") }
            if targetSeat > 3 { throw ApiError("座位号不对") }
            target = room.seats[targetSeat]?.token
            if target == nil { throw ApiError("这个座位已经没人了") }
        } else if target == nil || target == token {
            throw ApiError("不能踢自己")
        }
        if room.isPlaying() {
            throw ApiError("牌局已开始，不能踢人；要离开只能本人点退出，未打完会扣分")
        }
        guard let victim = room.findByToken(target) else {
            throw ApiError("这个玩家已经不在房间里了")
        }
        room.persistScores()
        // 等待中直接移除；牌局中（正常走不到这里）转 AI 托管
        if !room.removeByToken(target) {
            _ = room.quitByToken(target)
        }
        if !room.hasHuman() {
            room.close()
            service.remove(roomId)
        }
        Log.info("ROOM", "kick: room=\(roomId) 房主踢 \(victim.name)")
        return json(ok(nil))
    }

    private func action(_ roomId: String, _ body: Data) throws -> Any {
        guard let req = parse(body), let type = req["type"] as? String else {
            throw ApiError("参数错误")
        }
        guard let kind = Action.Kind(rawValue: type.trimmingCharacters(in: .whitespaces).uppercased()) else {
            throw ApiError("未知操作：\(type)")
        }
        let action = Action(kind)
        if let id = (req["tileId"] as? NSNumber)?.intValue { action.tileId = id }
        if let code = (req["tileCode"] as? NSNumber)?.intValue { action.tileCode = code }
        if let chi = (req["chiIndex"] as? NSNumber)?.intValue { action.chiIndex = chi }
        let token = req["token"] as? String
        let room = try service.require(roomId)
        // BUG-051 / BUG-070：人一动手，托管的座位立刻还给他
        _ = room.reclaim(token, byAction: true)
        // O-06：光有 token 不动这一座，还得带上入座时发的那张票
        try checkSeat(room, token, req["ticket"] as? String)
        let seq = (req["seq"] as? NSNumber)?.intValue ?? 0
        if room.isReplayAction(token, seq) {
            // O-07：同一个 seq 又来了一遍，不再执行，直接回当前快照
            return try stateResult(roomId, token, req["ticket"] as? String, nil)
        }
        if tooManyActions(token) {
            throw ApiError("操作太频繁，缓一下再点")
        }
        if let err = room.act(token, action) { throw ApiError(err) }
        room.markActionSeq(token, seq)
        return try stateResult(roomId, token, req["ticket"] as? String, nil)
    }

    /// 拉一次房间快照（O-06 起要验票，O-01 起带版本号、内容没变只回 unchanged）
    private func stateResult(_ roomId: String, _ token: String?, _ ticket: String?,
                             _ since: String?) throws -> Any {
        let room = try service.require(roomId)
        // 掉线被转电脑的座位先按原 token 认回来，再验票
        _ = room.reclaim(token, byAction: false)
        try checkSeat(room, token, ticket)
        guard let me = room.prepareState(token) else {
            throw ApiError("你已不在该房间中")
        }
        var view = GameView.build(room, me)
        // P1：这一座的动作序号起点，前端拿它初始化自己的计数
        view["actSeq"] = room.lastActionSeqOf(token)
        let seq = ViewDigest.of(view)
        view["seq"] = seq
        view["unchanged"] = false
        if let since = since, let was = Int(since.trimmingCharacters(in: .whitespaces)), was == seq {
            var light: [String: Any] = ["unchanged": true, "seq": seq]
            // 读秒不计入摘要，所以单独带回去：前端拿它校准本地倒计时
            light["remainingSeconds"] = view["remainingSeconds"]
            light["rollWaitSeconds"] = view["rollWaitSeconds"]
            return json(ok(light))
        }
        return json(ok(view))
    }

    private func checkSeat(_ room: Room, _ token: String?, _ ticket: String?) throws {
        if room.findByToken(token) == nil {
            throw ApiError("你已不在该房间中")
        }
        if !room.checkTicket(token, ticket) {
            throw ApiError("会话已过期，请重新进房")
        }
    }

    /// O-06 粗限流：同一个座位 10 秒内最多 60 个动作
    private func tooManyActions(_ token: String?) -> Bool {
        guard let token = token, !token.isEmpty else { return false }
        lock.lock()
        defer { lock.unlock() }
        let now = Date().timeIntervalSince1970 * 1000
        if let slot = actionWindow[token], now - slot.0 <= ApiRouter.actionWindowMs {
            let count = slot.1 + 1
            actionWindow[token] = (slot.0, count)
            return count > ApiRouter.actionLimit
        }
        actionWindow[token] = (now, 1)
        return false
    }

    // MARK: - 聊天

    private func postChat(_ roomId: String, _ body: Data) throws -> Any {
        guard let req = parse(body) else { throw ApiError("参数错误") }
        let token = req["token"] as? String
        let room = try service.require(roomId)
        try checkSeat(room, token, req["ticket"] as? String)
        if let err = room.chat(token, req["text"] as? String) {
            throw ApiError(err)
        }
        return try stateResult(roomId, token, req["ticket"] as? String, nil)
    }

    private func getChat(_ roomId: String, _ token: String?, _ ticket: String?,
                         _ since: String?) throws -> Any {
        let room = try service.require(roomId)
        try checkSeat(room, token, ticket)
        let from = Int((since ?? "").trimmingCharacters(in: .whitespaces)) ?? 0
        return json(ok(room.chatSince(from)))
    }

    // MARK: - 钱包（本地账本，没有充值）

    private func walletInfo(_ playerName: String, _ roomId: String?, _ token: String?) throws -> Any {
        let name = clean(playerName, "玩家")
        var balance = 0
        if let room = service.find(roomId), let seat = room.findByToken(token) {
            balance = seat.totalScore
        } else if let archive = service.scoreArchive {
            balance = archive.restore(LedgerKey.of(deviceToken, name), 20)
        }
        let line = service.stats?.line(LedgerKey.of(deviceToken, name)) ?? PlayStats.Line()
        return [
            "playerName": name,
            "balance": balance,
            "points": balance,
            "hands": line.hands,
            "wins": line.wins,
            "winRate": Int((line.winRate * 100).rounded()),
            // 买断版：见底自动补回开局分，没有充值也没有借分
            "refillTo": 20
        ]
    }

    // MARK: - 本机存档

    private func settingsFile() -> URL { return filesDir.appendingPathComponent("local-settings.json") }
    private func skinsFile() -> URL { return filesDir.appendingPathComponent("local-skins.json") }
    private func historyFile() -> URL { return filesDir.appendingPathComponent("local-history.json") }
    private func historyTotalsFile() -> URL { return filesDir.appendingPathComponent("local-history-totals.json") }
    private func profileFile() -> URL { return filesDir.appendingPathComponent("local-profile.json") }

    private func loadLocalSkins() throws -> Any {
        return json(ok(readLocalJson(skinsFile())))
    }

    private func saveLocalSkins(_ body: Data) throws -> Any {
        return try saveLocalJson(skinsFile(), body, "皮肤")
    }

    private func saveLocalSettings(_ body: Data) throws -> Any {
        return try saveLocalJson(settingsFile(), body, "设置")
    }

    private func loadLocalProfile(_ playerName: String?) throws -> Any {
        let name = clean(playerName, "玩家")
        var all = readLocalJson(profileFile()) ?? [:]
        var mine = (all[name] as? [String: Any]) ?? [:]
        let ledger = LedgerKey.of(deviceToken, name)
        let points = service.scoreArchive?.restore(ledger, 20) ?? 20
        // 身份按「历史最高积分」算，输牌掉分也不会掉身份
        let storedPeak = (mine["peak"] as? NSNumber)?.intValue ?? 0
        let peak = max(points, storedPeak)
        if points > storedPeak {
            mine["peak"] = points
            all[name] = mine
            _ = try? saveLocalJson(profileFile(), ApiRouter.encode(all), "玩家档案")
        }
        let line = service.stats?.line(ledger) ?? PlayStats.Line()
        let data: [String: Any] = [
            "playerName": name,
            "avatar": mine["avatar"] ?? "a1",
            "title": mine["title"] ?? "",
            "points": points,
            // 买断版没有充值：等级只按累计最高分走
            "rechargeYuan": 0,
            "vip": min(9, peak / 200),
            "identity": identityName(peak),
            "hands": line.hands,
            "wins": line.wins,
            "winRate": Int((line.winRate * 100).rounded()),
            "deviceToken": deviceToken
        ]
        return json(ok(data))
    }

    private func saveLocalProfile(_ body: Data) throws -> Any {
        guard let req = parse(body) else { throw ApiError("参数错误") }
        let name = clean(req["playerName"] as? String, "玩家")
        var all = readLocalJson(profileFile()) ?? [:]
        var mine = (all[name] as? [String: Any]) ?? [:]
        if let avatar = req["avatar"] as? String {
            mine["avatar"] = cleanAvatar(avatar)
        }
        if let title = req["title"] as? String {
            let trimmed = title.trimmingCharacters(in: .whitespaces)
            mine["title"] = trimmed.count > 20 ? String(trimmed.prefix(20)) : trimmed
        }
        all[name] = mine
        _ = try saveLocalJson(profileFile(), ApiRouter.encode(all), "玩家档案")
        return try loadLocalProfile(name)
    }

    private func saveLocalHistory(_ body: Data) throws -> Any {
        guard let list = readJsonArray(body) else {
            throw ApiError("战绩格式不对")
        }
        try writeTextFile(historyFile(), ApiRouter.encode(list))
        tallyHistory(list)
        return json(ok(list))
    }

    /// 战绩列表只留最近 50 条，总局 / 胜场另记一份累计值（BUG-080）
    private func historySummary() throws -> Any {
        var totals = readLocalJson(historyTotalsFile()) ?? [:]
        let recent = readLocalArray(historyFile()) ?? []
        let recentWins = countWinRecords(recent)
        var played = (totals["played"] as? NSNumber)?.intValue ?? 0
        var wins = (totals["wins"] as? NSNumber)?.intValue ?? 0
        if totals["played"] == nil {
            played = recent.count
            wins = recentWins
            totals["played"] = played
            totals["wins"] = wins
            totals["lastSig"] = topSig(recent)
            try? writeTextFile(historyTotalsFile(), ApiRouter.encode(totals))
        }
        return json(ok([
            "played": played,
            "wins": wins,
            "recentPlayed": recent.count,
            "recentWins": recentWins
        ]))
    }

    private func tallyHistory(_ list: [[String: Any]]) {
        guard !list.isEmpty else { return }
        var totals = readLocalJson(historyTotalsFile()) ?? [:]
        let sig = topSig(list)
        if totals["played"] == nil {
            totals["played"] = list.count
            totals["wins"] = countWinRecords(list)
            totals["lastSig"] = sig
            try? writeTextFile(historyTotalsFile(), ApiRouter.encode(totals))
            return
        }
        let last = totals["lastSig"] as? String ?? ""
        if sig.isEmpty || sig == last { return }
        totals["played"] = ((totals["played"] as? NSNumber)?.intValue ?? 0) + 1
        totals["wins"] = ((totals["wins"] as? NSNumber)?.intValue ?? 0) + (isWinRecord(list[0]) ? 1 : 0)
        totals["lastSig"] = sig
        try? writeTextFile(historyTotalsFile(), ApiRouter.encode(totals))
    }

    private func countWinRecords(_ list: [[String: Any]]) -> Int {
        return list.reduce(0) { $0 + (isWinRecord($1) ? 1 : 0) }
    }

    private func isWinRecord(_ record: [String: Any]) -> Bool {
        if let win = record["win"] as? Bool { return win }
        if let rank = (record["rank"] as? NSNumber)?.intValue { return rank == 1 }
        if let delta = (record["delta"] as? NSNumber)?.intValue { return delta > 0 }
        return false
    }

    /// 列表第一条的指纹：用来判「是不是新的一条」，避免重复保存时重复累计
    private func topSig(_ list: [[String: Any]]) -> String {
        guard let first = list.first else { return "" }
        return ApiRouter.encode(first)
    }

    // MARK: - 图片套系

    private func skinSets() throws -> Any {
        var sets: [[String: Any]] = []
        let dir = wwwRoot.appendingPathComponent("images/skins")
        if let names = try? FileManager.default.contentsOfDirectory(atPath: dir.path) {
            var buckets: [String: [String]] = [:]
            for file in names {
                guard file.lowercased().hasSuffix(".png") || file.lowercased().hasSuffix(".webp") else { continue }
                let base = (file as NSString).deletingPathExtension
                guard let dash = base.lastIndex(of: "-") else { continue }
                let set = String(base[base.startIndex..<dash])
                let role = String(base[base.index(after: dash)...])
                buckets[set, default: []].append(role)
            }
            for (set, roles) in buckets.sorted(by: { $0.key < $1.key }) {
                sets.append(["id": set, "name": set, "roles": roles.sorted()])
            }
        }
        return json(ok(sets))
    }

    // MARK: - 状态

    private func securityStatus() -> [String: Any] {
        // iOS 上存档签名用的是 Keychain 私钥；这里只把「有没有查出错」报给设置页
        return [
            "archive": service.scoreArchive?.tampered ?? false ? "tampered" : "ok",
            "writeErrors": 0,
            "root": false,
            "debugger": false
        ]
    }

    // MARK: - 小工具

    /// 昵称兜底：去空白、截 8 个字，空的就用默认名
    private func clean(_ name: String?, _ fallback: String) -> String {
        let trimmed = (name ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return fallback }
        return trimmed.count > 8 ? String(trimmed.prefix(8)) : trimmed
    }

    private func applyProfile(_ room: Room, _ p: GamePlayer, _ avatar: String?,
                              _ title: String?, _ vip: Int?) {
        let av = avatar.map { avatarRef($0) } ?? ""
        let ti = title.map { cleanTitle($0) } ?? ""
        room.setSeatProfile(p.seat, avatar: av.isEmpty ? nil : av, title: ti, vip: vip ?? 0)
    }

    /// 头像只发引用（内置 a1~a12 或 blob:avN），不把 data URL 塞进每帧状态里
    private func avatarRef(_ avatar: String?) -> String {
        let value = (avatar ?? "").trimmingCharacters(in: .whitespaces)
        if value.isEmpty { return "" }
        if value.range(of: "^a(1[0-2]|[1-9])$", options: .regularExpression) != nil {
            return value
        }
        if value.hasPrefix("data:") {
            lock.lock()
            defer { lock.unlock() }
            let blob = "av\(avatarBlobs.count + 1)"
            avatarBlobs[blob] = value
            return "blob:\(blob)"
        }
        return ""
    }

    private func cleanTitle(_ title: String?) -> String {
        let value = (title ?? "").trimmingCharacters(in: .whitespaces)
        return value.count > 20 ? String(value.prefix(20)) : value
    }

    /// 头像：内置只认 a1~a12；自定义头像必须是 32KB 以内的 data URL，别的一律退回 a1
    private func cleanAvatar(_ avatar: String?) -> String {
        let value = (avatar ?? "").trimmingCharacters(in: .whitespaces)
        if value.range(of: "^a(1[0-2]|[1-9])$", options: .regularExpression) != nil {
            return value
        }
        if value.hasPrefix("data:image/"), value.count <= 32768 {
            return value
        }
        return "a1"
    }

    private func identityName(_ points: Int) -> String {
        switch points {
        case 2000...: return "雀神"
        case 1000..<2000: return "雀圣"
        case 500..<1000: return "雀王"
        case 200..<500: return "老手"
        case 50..<200: return "牌友"
        default: return "新手"
        }
    }

    private func parse(_ body: Data) -> [String: Any]? {
        guard !body.isEmpty else { return nil }
        guard let object = try? JSONSerialization.jsonObject(with: body) else { return nil }
        return object as? [String: Any]
    }

    private func readJsonArray(_ body: Data) -> [[String: Any]]? {
        guard !body.isEmpty, let object = try? JSONSerialization.jsonObject(with: body) else { return nil }
        return object as? [[String: Any]]
    }

    private func readLocalJson(_ url: URL) -> [String: Any]? {
        guard let text = readTextFile(url),
              let data = text.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) else { return nil }
        return object as? [String: Any]
    }

    private func readLocalArray(_ url: URL) -> [[String: Any]]? {
        guard let text = readTextFile(url),
              let data = text.data(using: .utf8),
              let object = try? JSONSerialization.jsonObject(with: data) else { return nil }
        return object as? [[String: Any]]
    }

    private func readTextFile(_ url: URL) -> String? {
        return try? String(contentsOf: url, encoding: .utf8)
    }

    private func writeTextFile(_ url: URL, _ text: String) throws {
        try FileManager.default.createDirectory(at: filesDir, withIntermediateDirectories: true)
        try text.data(using: .utf8)?.write(to: url, options: .atomic)
    }

    private func saveLocalJson(_ url: URL, _ body: Data, _ label: String) throws -> Any {
        guard let object = try? JSONSerialization.jsonObject(with: body),
              JSONSerialization.isValidJSONObject(object) else {
            throw ApiError("\(label)格式错误")
        }
        try writeTextFile(url, ApiRouter.encode(object))
        return json(ok(object))
    }

    /// 同一件事的「已经在内存里拼好 JSON 文本」版本（改档案后回写时用）
    private func saveLocalJson(_ url: URL, _ text: String, _ label: String) throws -> Any {
        guard let data = text.data(using: .utf8) else {
            throw ApiError("\(label)格式错误")
        }
        return try saveLocalJson(url, data, label)
    }

    /// 规则设置：前端传上来什么就用什么，缺的项按默认值
    private static func settings(from dict: [String: Any]?) -> GameSettings {
        var s = GameSettings()
        guard let dict = dict else { return s }
        if let v = dict["require258"] as? Bool { s.require258 = v }
        if let v = dict["selfDrawOnly"] as? Bool { s.selfDrawOnly = v }
        if let v = dict["pingDu8"] as? Bool { s.pingDu8 = v }
        if let v = dict["kouTing"] as? Bool { s.kouTing = v }
        if let v = dict["huangZhuangDouble"] as? Bool { s.huangZhuangDouble = v }
        if let v = dict["hunEnabled"] as? Bool { s.hunEnabled = v }
        if let v = (dict["turnSeconds"] as? NSNumber)?.intValue { s.turnSeconds = max(5, v) }
        if let v = dict["allowChi"] as? Bool { s.allowChi = v }
        if let v = (dict["initialScore"] as? NSNumber)?.intValue { s.initialScore = max(1, v) }
        if let v = dict["aiLevel"] as? String { s.aiLevel = v }
        if let v = dict["fastDeal"] as? Bool { s.fastDeal = v }
        return s
    }

    // MARK: - 返回封装

    private func ok(_ data: Any?) -> [String: Any] {
        return ["success": true, "data": data ?? NSNull()]
    }

    private func fail(_ message: String) -> [String: Any] {
        return ["success": false, "message": message]
    }

    private func json(_ payload: [String: Any]) -> Any {
        return payload
    }

    static func encode(_ object: Any) -> String {
        guard JSONSerialization.isValidJSONObject(object),
              let data = try? JSONSerialization.data(withJSONObject: object, options: []),
              let text = String(data: data, encoding: .utf8) else {
            return "{\"success\":false,\"message\":\"返回数据异常\"}"
        }
        return text
    }
}
