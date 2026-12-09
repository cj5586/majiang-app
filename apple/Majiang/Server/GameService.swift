//
//  GameService.swift
//  青岛麻将 · iOS · 房间管理
//
//  对应安卓 com.majiang.app.server.GameService：创建 / 加入 / 开始 / 清理。
//  差别只有中文注释里那几条「进程生命周期」：
//  安卓靠 MajiangApp.onCreate 调 start()/stop()，iOS 由 AppDelegate 调。
//

import Foundation

final class GameService {

    /// 电脑思考时间（毫秒）：吃、碰、杠、出牌前都等这么久，让玩家看清是谁在动
    static let aiDelayMs = 2000
    /// 房间空闲回收时间
    static let roomTtlMs: Double = 60 * 60 * 1000
    /// OO-17：一局打到一半、真人却整整 30 分钟没动过手，也当僵尸房收掉
    static let playingIdleMs: Int64 = 30 * 60 * 1000

    private var rooms: [String: Room] = [:]
    private var roomPools: [String: DispatchQueue] = [:]
    private let lock = NSRecursiveLock()
    private let random = JavaRandom()
    /// 本机积分账本：房间创建时交给 Room，入座恢复、分数变动落盘
    let scoreArchive: ScoreArchive?
    /// 胜率记录：一局一记
    let stats: PlayStats?
    /// 房间空闲回收：独立队列，异常也不会连累牌局计时
    private let cleanupQueue = DispatchQueue(label: "com.majiang.cleanup")

    init(scoreArchive: ScoreArchive?, stats: PlayStats?) {
        self.scoreArchive = scoreArchive
        self.stats = stats
    }

    /// 创建定时器线程池并挂上房间清理任务
    func start() {
        cleanupQueue.asyncAfter(deadline: .now() + .seconds(5)) { [weak self] in
            self?.cleanupLoop()
        }
        // OO-08：启动自检 —— 托管差额的实际账和影子账对一下，不平就留痕
        if let archive = scoreArchive {
            let diff = archive.auditTwoBook(Room.managedPoolKey, Room.managedRawKey)
            if diff != 0 {
                Log.warn("LEDGER", "账本自检不平：托管差额两本账差 \(diff) 分")
            }
        }
    }

    private func cleanupLoop() {
        cleanupSafe()
        cleanupQueue.asyncAfter(deadline: .now() + .seconds(300)) { [weak self] in
            self?.cleanupLoop()
        }
    }

    /// 周期任务吞掉异常：一次清理炸了不能把后面的回收全停掉
    private func cleanupSafe() {
        do {
            try cleanup()
        } catch {
            Log.warn("GameService", "房间回收失败，下一轮再试")
        }
    }

    /// 清理：没真人的、空闲太久的、卡在 PLAYING 却没人动手的
    private func cleanup() throws {
        lock.lock()
        let snapshot = Array(rooms.values)
        lock.unlock()
        let nowMs = Date().timeIntervalSince1970 * 1000
        for room in snapshot {
            let stale = nowMs - room.lastActive >= GameService.roomTtlMs
            let idlePlaying = room.idlePlayingTooLong(nowMs, GameService.playingIdleMs)
            if room.isEmpty() || (!room.isPlaying() && stale) || idlePlaying {
                if !room.hasHuman() {
                    room.close()
                    remove(room.id)
                } else if idlePlaying {
                    // 还有真人挂着：只收回房间，不动他的分（分已经落过账）
                    room.close()
                    remove(room.id)
                }
            }
        }
    }

    /// 新房间号：6 位数字，撞号就重抽
    private func newRoomId() -> String {
        for _ in 0..<200 {
            let value = 100000 + random.nextInt(900000)
            if rooms[String(value)] == nil {
                return String(value)
            }
        }
        return String(100000 + random.nextInt(900000))
    }

    /// 建房：房主立刻入座，房间状态 WAITING
    func createRoom(_ roomName: String?, _ playerName: String, _ settings: GameSettings,
                    _ single: Bool, _ deviceToken: String?) throws -> Room {
        lock.lock()
        defer { lock.unlock() }
        let id = newRoomId()
        // 每房一条节奏队列：同房内本来就是串行事件，跨房互不占线程
        let beat = DispatchQueue(label: "com.majiang.room.\(id).beat")
        let room = Room(id: id, name: roomName?.isEmpty == false ? roomName! : "\(playerName)的房间",
                        settings: settings, singlePlayer: single, scheduler: beat,
                        aiDelayMs: GameService.aiDelayMs)
        room.scoreArchive = scoreArchive
        room.stats = stats
        room.timerScheduler = DispatchQueue(label: "com.majiang.room.\(id).deadline")
        room.onDissolved = { [weak self] in self?.remove(id) }
        rooms[id] = room
        roomPools[id] = beat
        if room.addHuman(playerName, deviceToken: deviceToken) == nil {
            rooms.removeValue(forKey: id)
            throw ApiError("房间创建失败")
        }
        if single {
            // 单机也要先在等待页点「准备」才开局：三家电脑入座即算准备好，
            // 玩家点一下准备，四家齐了自动开局（安卓 GameService 同一口径）
            _ = room.addAi()
            _ = room.addAi()
            _ = room.addAi()
            room.lastEvent = "人已到齐，点「准备」开始牌局"
        }
        return room
    }

    /// 按房号找房间
    func find(_ roomId: String?) -> Room? {
        guard let roomId = roomId else { return nil }
        lock.lock()
        defer { lock.unlock() }
        return rooms[roomId]
    }

    /// 按房号取房间，没有就抛「房间不存在」
    func require(_ roomId: String?) throws -> Room {
        guard let room = find(roomId) else {
            throw ApiError("房间不存在或已关闭")
        }
        return room
    }

    /// 加入房间：优先用加入者自己的设备 token
    func joinRoom(_ roomId: String?, _ playerName: String, _ deviceToken: String?) throws -> GamePlayer {
        let room = try require(roomId)
        if room.isPlaying() {
            // 牌局中不允许新座位（会打乱四家节奏）；托管收回走 reclaim，不走 join
            if room.findByToken(deviceToken) == nil {
                throw ApiError("牌局已经开始，进不来了")
            }
        }
        guard let p = room.addHuman(playerName, deviceToken: deviceToken) else {
            throw ApiError("房间已满（4 人）")
        }
        return p
    }

    func remove(_ roomId: String) {
        lock.lock()
        defer { lock.unlock() }
        rooms.removeValue(forKey: roomId)
        roomPools.removeValue(forKey: roomId)
    }

    var roomCount: Int {
        lock.lock()
        defer { lock.unlock() }
        return rooms.count
    }
}
