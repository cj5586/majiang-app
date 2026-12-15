//
//  GameView.swift
//  青岛麻将 · iOS · 房间/对局状态 → 前端 JSON
//
//  对应安卓 com.majiang.app.majiang.room.GameView（435 行）。
//  把房间 / 对局状态转换成前端可用的 JSON 结构（隐藏其他玩家的手牌）。
//
//  语言层差异只有一处：安卓的 options 是 LinkedHashSet（插入顺序固定），
//  Swift 的 Set 无序 —— 这里按 Java 的插入顺序排一遍再下发（Game.swift 顶部已标过这条）。
//

import Foundation

enum GameView {

    private static let winds = ["东", "南", "西", "北"]

    /// options 的固定下发顺序：与 Java Game.currentOptions 的插入顺序一致
    /// （出牌 → 胡 → 暗杠 → 续杠 → 扭花 → 扭牌 → 续扭 → 扣听；响应阶段 胡 → 吃 → 碰 → 杠 → 过）
    private static let optionOrder: [Action.Kind] = [
        .discard, .hu, .anGang, .buGang, .niuHua,
        .niuWind, .niuJiDongNan, .niuZfb, .niuMore, .ting,
        .chi, .peng, .gang, .rollHun, .pass
    ]

    /// 牌墙还剩几墩（一叠两张）
    private static func wallStacks(_ game: Game) -> Int {
        let remain = game.wall?.remaining() ?? 0
        return max(0, min(Game.wallTotalStacks, (remain + 1) / 2))
    }

    // MARK: - 主视图

    static func build(_ room: Room, _ me: GamePlayer) -> [String: Any] {
        var view: [String: Any] = [:]
        let game = room.game
        view["roomId"] = room.id
        view["roomName"] = room.name
        view["singlePlayer"] = room.singlePlayer
        // BUG-110：status 与 phase 重复，前端只读 phase，删掉不再下发
        view["handNo"] = room.handNo
        // 本房间累计第几局：换桌不清零，战绩里的「第几手」直接用这个
        view["roomHandNo"] = room.handSeq
        view["dealerSeat"] = room.dealerSeat
        view["dealerDice"] = [
            "a": room.dealerDiceA,
            "b": room.dealerDiceB,
            "total": room.dealerDiceA + room.dealerDiceB
        ]
        var rolls: [[String: Any]] = []
        for seatIndex in 0..<4 {
            let p = room.seats[seatIndex]
            rolls.append([
                "seat": seatIndex,
                "name": p?.name ?? "空位",
                "a": room.diceA[seatIndex],
                "b": room.diceB[seatIndex],
                "total": room.diceTotal(seatIndex)
            ])
        }
        view["diceRolls"] = rolls
        view["dealerReason"] = room.dealerReason
        // 只有摇骰定庄的局才需要弹骰子；庄家连庄 / 下家坐庄直接开局
        view["diceDecide"] = room.diceDecide
        // 开局等真人投骰：前端先只出「请投骰子」+ 按钮，玩家点了才滚骰子
        view["awaitRoll"] = room.awaitRoll
        // 定庄骰过场还没播完：庄家早算好了，但界面上必须显示「待定」
        view["dealerPending"] = !room.dealerRevealed
        // 摇骰这一步要点几次、每次谁摇：
        // DEALER = 定庄（四家各摇一颗，只开桌那局）；OPEN = 开门第一把；OPEN2 = 开门第二把
        let stage = room.rollStage
        let rollSeat = (stage == 3 && (game?.openSeat ?? -1) >= 0) ? game!.openSeat : room.dealerSeat
        view["rollSeat"] = rollSeat
        view["rollKind"] = stage == 1 ? "DEALER" : (stage == 3 ? "OPEN2" : "OPEN")
        // 定庄是四家各摇各的：前端要知道「我摇过没有」「还有哪几家没摇」
        view["myRolled"] = stage == 1 && room.hasDealerRolled(me.seat)
        var rolledSeats: [Int] = []
        if stage == 1 {
            for seatIndex in 0..<4 where room.hasDealerRolled(seatIndex) {
                rolledSeats.append(seatIndex)
            }
        }
        view["rolledSeats"] = rolledSeats
        // 投骰子等多久会自动替你摇：0 表示不催你（桌上只剩一个真人，只在 3 分钟后兜底）
        view["rollWaitSeconds"] = (room.singleHumanNow() && !room.clientWatching())
            ? 0 : Int(Room.rollWaitMs / 1000)
        view["tableNo"] = room.tableNo
        // 局名：东一局 / 南一局 / 西一局 / 北一局 / 东二局 …（连庄不变）
        view["handName"] = room.handName()
        view["roundIndex"] = room.roundIndex
        view["roundWind"] = room.roundWind()
        view["roundsPerTable"] = Room.roundsPerTable
        view["tableOver"] = room.tableOver && room.status != .playing
        view["initialScore"] = room.settings.initialScore
        // iOS 买断版没有借分（loanScore 只是存档字段，前端也不该再读它来弹「看广告」）
        view["loanScore"] = room.settings.loanScore
        view["isOwner"] = room.isOwner(me.token)
        view["mySeat"] = me.seat
        // BUG-110：myToken 与 S.token 重复，删掉
        view["lastEvent"] = room.lastEvent
        view["playerCount"] = room.playerCount()
        // 等待房间的「准备」：四家都点了自动开局（电脑算自动准备）
        view["allReady"] = room.allReady()
        // 牌局没打完退出扣多少分：前端照这个数写提示，别两边各写一份
        view["quitPenalty"] = Room.quitPenalty
        view["settings"] = settingsView(room)

        var players: [[String: Any]] = []
        for seatIndex in 0..<4 {
            var pv: [String: Any] = [:]
            let p = room.seats[seatIndex]
            pv["seat"] = seatIndex
            pv["wind"] = GameView.winds[(seatIndex - room.dealerSeat + 4) % 4]
            guard let p = p else {
                pv["empty"] = true
                pv["name"] = "空位"
                players.append(pv)
                continue
            }
            pv["empty"] = false
            pv["name"] = p.name
            // BUG-073：按座位把入座时上报的档案摘要带下去（头像是引用，不塞 data URL）
            let profile = room.seatProfile(seatIndex)
            if !profile[0].isEmpty {
                pv["avatar"] = profile[0]
            }
            if !profile[1].isEmpty {
                pv["title"] = profile[1]
            }
            pv["vip"] = Int(profile[2]) ?? 0
            // BUG-001：token 是写操作的凭据，只发给本人
            if p.seat == me.seat {
                pv["token"] = p.token ?? ""
            }
            pv["ai"] = p.ai
            // BUG-070：这一座是电脑托管（人还在，只是没在打）
            pv["managed"] = p.managed
            pv["disconnected"] = p.disconnected
            pv["isMe"] = p.seat == me.seat
            // 电脑入座即算准备好，真人要点「准备」
            pv["ready"] = p.ai || p.ready
            pv["score"] = p.score
            pv["totalScore"] = p.totalScore
            // 胜率（买断版没有充值 / 借分，胜率是玩家唯一能看的长线数据）
            if let stats = room.stats, let key = p.ledgerKey {
                let line = stats.line(key)
                pv["hands"] = line.hands
                pv["wins"] = line.wins
                pv["winRate"] = Int((line.winRate * 100).rounded())
            }
            if let game = game {
                pv["handCount"] = p.hand.count
                pv["flowers"] = tileList(p.flowers)
                pv["flowersOut"] = tileList(p.flowersOut)
                pv["melds"] = meldList(p.melds)
                pv["discards"] = tileList(p.discards)
                pv["ting"] = p.ting
                // 一局结束（胡牌 / 荒庄）后四家亮牌，前端把牌背换成真实牌面
                if let reveal = game.revealHandOf(seatIndex) {
                    pv["hand"] = tileList(reveal)
                }
            }
            players.append(pv)
        }
        view["players"] = players

        guard let game = game else {
            view["phase"] = "WAITING"
            view["logs"] = []
            return view
        }

        view["phase"] = phaseName(game.phase)
        view["currentSeat"] = game.currentSeat
        view["wallCount"] = game.wall?.remaining() ?? 0
        // 牌墙画法：138 张 = 69 叠，庄家门前 18 叠、其余三家各 17 叠
        view["wallStacks"] = wallStacks(game)
        view["wallStacksPerSide"] = Game.wallStacksPerSide
        view["wallStacksDealerSide"] = Game.wallStacksDealerSide
        view["wallTotalStacks"] = Game.wallTotalStacks
        view["wallStartSeat"] = game.openSeat >= 0 ? game.openSeat : game.dealerSeat
        // 摇骰开门：留墩那段自然落在牌尾
        view["wallSkipStacks"] = game.dealTotalStacks
        // 摇骰开门是两把骰子、两个人摇：一把一把地发
        var dealDice: [String: Any]? = nil
        if game.openDice1Shown {
            dealDice = [
                "a": game.openDiceA,
                "b": game.openDiceB,
                "total": game.openDiceA + game.openDiceB,
                "seat2": game.openSeat
            ]
        }
        var dealDice2: [String: Any]? = nil
        if game.openDice2Shown {
            dealDice2 = [
                "a2": game.dealDice2A,
                "b2": game.dealDice2B,
                "total2": game.dealDice2A + game.dealDice2B,
                "sum": game.dealTotalStacks
            ]
        }
        view["dealDice"] = dealDice
        view["dealDice2"] = dealDice2
        view["dealStep"] = game.dealStep
        view["dealSeat"] = game.dealSeat
        view["dealBatch"] = game.dealBatch
        view["dealBatches"] = game.dealPlan.count
        // 牌墙正面摸走几张 / 牌尾取走几张
        view["wallFrontTaken"] = game.wall?.frontTaken ?? 0
        view["wallTailTaken"] = game.wall?.tailTaken ?? 0
        // 庄家跳牌隔开的那几叠（0 基叠序号）：那一叠少了上面一张，前端画成半叠
        view["wallHoleStacks"] = game.wall?.holeStacksView ?? []
        view["hunSlot"] = game.hunSlot
        view["hunCode"] = game.hunCode
        view["hunName"] = game.hunCode < 0 ? nil : Tile.name(game.hunCode)
        view["hunEnabled"] = game.settings.hunEnabled
        view["hunIndicator"] = game.hunIndicator?.name
        view["hunIndicatorCode"] = game.hunIndicator?.code ?? -1
        view["hunDice"] = [
            "a": game.hunDiceA,
            "b": game.hunDiceB,
            "total": game.hunDiceA + game.hunDiceB,
            // 翻到花牌不能定混，会重摇；前端据此说明「这次摇了几遍」
            "rerolls": game.hunRerolls
        ]
        var drawnId = -1
        if let last = game.lastDrawTile, me.findById(last.id) != nil {
            drawnId = last.id
        }
        view["drawnTileId"] = drawnId
        view["remainingSeconds"] = game.remainingSeconds()
        // BUG-110：turnSeconds 与 remainingSeconds 重复，删掉
        view["waitingSeats"] = game.waitingSeats()
        view["myHand"] = tileList(me.hand)
        // BUG-110：myFlowers / myFlowersOut / myMelds 与 players[mySeat] 重复，删掉

        let options = game.currentOptions(me.seat)
        // Swift Set 无序：按 Java 的插入顺序排一遍，前端按钮顺序才稳定
        var optNames: [String] = []
        for kind in GameView.optionOrder where options.contains(kind) {
            optNames.append(kind.rawValue)
        }
        view["options"] = optNames
        view["anGangCodes"] = game.anGangCodes(me.seat)
        view["buGangCodes"] = game.buGangCodes(me.seat)
        view["niuMoreCodes"] = game.niuMoreCodes(me.seat)
        // 哪几张牌打出去能扣听：前端按「当前选中的那张」亮按钮
        view["tingDiscardIds"] = game.tingDiscardIds(me.seat)
        // 每张能听的牌具体听什么：前端做「打这张听 X、Y」的提示
        view["tingHints"] = game.tingHints(me.seat)
        // 牌型已经配齐、却被「平度 8 张」「258 做将」卡住时的一句大白话
        view["winHint"] = game.winBlockHint(me.seat)
        var chi: [[String: Any]] = []
        if options.contains(.chi) {
            for combo in game.chiOptions(me.seat) {
                chi.append([
                    "codes": [combo[0], combo[1]],
                    "names": [Tile.name(combo[0]), Tile.name(combo[1])]
                ])
            }
        }
        view["chiOptions"] = chi
        // 公共牌河：不分座位，只按打出的先后给牌面
        view["discardLine"] = tileList(game.discardLine)
        if let lastDiscard = game.lastDiscardTile {
            view["lastDiscard"] = [
                "seat": game.lastDiscardSeat,
                "code": lastDiscard.code,
                "name": lastDiscard.name
            ]
        } else {
            view["lastDiscard"] = nil
        }
        var logs = game.logs
        if logs.count > 60 {
            logs = Array(logs.suffix(60))
        }
        view["logs"] = logs
        // 牌谱回放：只在结算之后给（轮询期间每帧带整局快照太重）
        if game.phase == .finished {
            view["replay"] = replayView(game.replay)
        }
        view["result"] = resultView(game.result)
        return view
    }

    /// Phase 转成前端认的字符串（与 Java enum 名字一致）
    private static func phaseName(_ phase: Game.Phase) -> String {
        switch phase {
        case .deal: return "DEAL"
        case .rollHun: return "ROLL_HUN"
        case .turn: return "TURN"
        case .response: return "RESPONSE"
        case .qiangGang: return "QIANG_GANG"
        case .finished: return "FINISHED"
        }
    }

    /// 牌谱快照转成前端能直接吃的结构：{t: 日志, k: 动作类型, h: 四家手牌编码, m: 四家副露编码}
    private static func replayView(_ steps: [Game.ReplayStep]) -> [[String: Any]] {
        return steps.map { step in
            [
                "t": step.text,
                // BUG-064：前端按 k 定位回放起点，文案只做显示
                "k": step.kind,
                "h": step.hands,
                "m": step.melds
            ]
        }
    }

    /// 把房间的规则设置整理成前端直接能用的字段
    private static func settingsView(_ room: Room) -> [String: Any] {
        let s = room.settings
        return [
            "require258": s.require258,
            "selfDrawOnly": s.selfDrawOnly,
            "pingDu8": s.pingDu8,
            "kouTing": s.kouTing,
            "huangZhuangDouble": s.huangZhuangDouble,
            "hunEnabled": s.hunEnabled,
            "turnSeconds": s.turnSeconds,
            "allowChi": s.allowChi,
            "aiLevel": s.aiLevel,
            // 精简发牌：前端设置页要能读回服务端实际生效的值，排查「开关没起作用」时就看这一项
            "fastDeal": s.fastDeal
        ]
    }

    // MARK: - 结算

    static func resultView(_ result: GameResult?) -> [String: Any]? {
        guard let result = result else { return nil }
        var r: [String: Any] = [:]
        r["drawGame"] = result.drawGame
        r["summary"] = result.summary
        var winners: [[String: Any]] = []
        for w in result.winners {
            winners.append([
                "seat": w.seat,
                "name": w.name,
                "types": w.types,
                "base": w.base,
                "multiplier": w.multiplier,
                "score": w.score,
                "selfDraw": w.selfDraw,
                "fromSeat": w.fromSeat,
                "fromName": w.fromName,
                // 胡的那张牌：结算提示念「胡的谁的什么牌」要用
                "winTile": w.winTile,
                // 这一笔胡牌到底谁付多少：前端照着念，别自己拿 score ×3 拼
                "payText": w.payText,
                // 第 X 手：战绩和结算面板要显示「第 X 手胡的」
                "handTurn": w.handTurn
            ])
        }
        r["winners"] = winners
        r["deltas"] = result.deltas
        // 本局拆账：花杠当场结清的那部分 / 胡牌这一下的进出
        r["flushDeltas"] = result.flushDeltas
        r["huDeltas"] = result.huDeltas
        // 花分 / 杠分再拆一层：结算面板要把「那几张花牌值多少分」交代清楚
        r["flowerDeltas"] = result.flowerDeltas
        r["gangDeltas"] = result.gangDeltas
        r["handTurns"] = result.handTurns
        r["bankruptSeats"] = result.bankruptSeats
        return r
    }

    // MARK: - 小工具

    static func tileList(_ tiles: [TileItem]) -> [[String: Any]] {
        return tiles.map { ["id": $0.id, "code": $0.code, "name": $0.name] }
    }

    static func meldList(_ melds: [Meld]) -> [[String: Any]] {
        return melds.map { m in
            [
                "type": m.type.rawValue,
                "fromSeat": m.fromSeat,
                "tiles": tileList(m.tiles)
            ]
        }
    }
}
