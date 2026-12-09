//
//  GamePlayer.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.GamePlayer（245 行）。
//  一局游戏里的一位玩家：手牌、花、副露、弃牌、扣听状态，以及「托管 / 掉线 / 被转成电脑」这一族标记。
//
//  为什么是 class：Java 里它是对象，流程中大量就地修改（摸牌、取走某张、当场加杠分），
//  而且在 Room/Game 里被多处共享引用。用 struct 会变成改副本，调用方拿不到变化。
//
//  移植要点：
//  · Java 的 List<TileItem> 在 Swift 里是 [TileItem]，TileItem 本身是引用类型，取走就是从数组里摘掉；
//  · counts() 的 excludeCode 传混牌编码时混牌不计数 —— 混牌不能吃碰杠，别当成牌面那张用掉；
//  · addScore 是「当场结清」：杠分、扭花分发生时立刻进账，不等结算面板一次性加。
//

import Foundation

final class GamePlayer {

    var seat = 0
    var name = ""
    var token: String?
    /// 账本主键（BUG-056 / O-31）：真人的分按设备 token 记账，昵称只做显示
    var ledgerKey: String?
    /// 会话票据（O-06）：入座时服务端发的随机票，动这一座都得带上
    var ticket: String?
    var ai = false
    /// 单座难度覆盖（low / mid / high），nil = 跟房间设置走
    var aiLevelOverride: String?
    /// BUG-046：本来是真人，中途退出 / 掉线被转成了电脑
    var tookOverFromHuman = false
    /// 托管：人掉线或长时间没动静，牌由电脑接着打，座位还留着
    var managed = false
    /// 这次托管是因为掉线：连轮询都算「人回来了」
    var managedOffline = false
    /// 托管时记下的原设备 token
    var reclaimToken: String?
    /// 托管那一刻的累计分快照（托管期间输赢都不往回加）
    var managedFromScore = 0
    /// 这次托管已经按「中途退出」扣过 2 分
    var managedPenalty = false
    /// 等待房间里的「准备」
    var ready = false
    /// 联机模式：此座位的真人客户端掉线了
    var disconnected = false
    /// 掉线时间戳，60s 超时后托管
    var offlineSince: Int64 = 0
    /// 最近一次收到该玩家请求的时间（联机掉线判定以它为准）
    var lastSeen: Int64 = Int64(Date().timeIntervalSince1970 * 1000)

    /// 手牌（普通牌，含混牌；花牌也在这里，占一张位置）
    var hand: [TileItem] = []
    /// 花牌（还没扭出去的，亮在门前等玩家点「扭花」）
    var flowers: [TileItem] = []
    /// 已经扭出去的花牌（亮在门前保留到本局结束）
    var flowersOut: [TileItem] = []
    /// 副露
    var melds: [Meld] = []
    /// 弃牌
    var discards: [TileItem] = []

    /// 已扣听
    var ting = false
    /// 扣听时锁定的牌（不能再换）
    var tingLocked = false
    /// 是否已经摸过牌（地胡判定）
    var drawnOnce = false
    /// 是否还没有打出过牌（地胡判定）
    var firstDraw = true

    /// 本局得分
    var score = 0
    /// 累计得分
    var totalScore = 0
    /// 本局花分净额
    var flowerScore = 0
    /// 本局杠分净额
    var gangScore = 0

    init() {}

    init(seat: Int, name: String, token: String?, ai: Bool) {
        self.seat = seat
        self.name = name
        self.token = token
        self.ai = ai
    }

    func counts() -> [Int] {
        return counts(excludeCode: -1)
    }

    /// 手牌计数。excludeCode 传混牌编码时，混牌不计数 —— 混牌不能吃、碰、杠，
    /// 判断能不能吃碰杠时用这个，避免混牌被当成它牌面上的那张牌用掉。
    func counts(excludeCode: Int) -> [Int] {
        var counts = [Int](repeating: 0, count: Tile.kindCount)
        for tile in hand {
            let code = tile.code
            if Tile.isFlower(code) || code == excludeCode {
                continue
            }
            counts[code] += 1
        }
        return counts
    }

    /// 摸到 / 分到一张牌。花牌也算在手牌里（占一张位置，春夏成对可以做将），
    /// 同时记进 flowers 当「还没扭的花」。
    func addTile(_ tile: TileItem) {
        hand.append(tile)
        if Tile.isFlower(tile.code) {
            flowers.append(tile)
        }
    }

    @discardableResult
    func removeTileById(_ id: Int) -> Bool {
        for index in 0..<hand.count where hand[index].id == id {
            hand.remove(at: index)
            return true
        }
        return false
    }

    func findById(_ id: Int) -> TileItem? {
        return hand.first { $0.id == id }
    }

    func countCode(_ code: Int) -> Int {
        return hand.reduce(0) { $0 + ($1.code == code ? 1 : 0) }
    }

    func takeByCode(_ code: Int, _ count: Int) -> [TileItem] {
        return takeByCode(code, count, excludeCode: -1)
    }

    /// excludeCode 为混牌编码时，混牌不会被取走（吃碰杠不能用混）。
    /// 与 Java 一致：从手牌尾部往前找，取满 count 张为止。
    func takeByCode(_ code: Int, _ count: Int, excludeCode: Int) -> [TileItem] {
        var result: [TileItem] = []
        var index = hand.count - 1
        while index >= 0 && result.count < count {
            let tileCode = hand[index].code
            if tileCode == code && tileCode != excludeCode {
                result.append(hand.remove(at: index))
            }
            index -= 1
        }
        return result
    }

    /// 当场结清：本局得分与累计得分一起动。
    /// 杠分、扭花分发生的那一刻就进账，不等结算面板一次性加。
    func addScore(_ delta: Int) {
        score += delta
        totalScore += delta
    }

    func hunCount(_ hunCode: Int) -> Int {
        if hunCode < 0 {
            return 0
        }
        return countCode(hunCode)
    }

    func flowerCount() -> Int {
        return flowers.count
    }

    /// 手牌（普通牌）张数
    func handSize() -> Int {
        return hand.count
    }

    /// 按「牌面优先、同面按 id」排序，与 Java 的 comparator 一致
    func sortHand() {
        hand.sort { a, b in
            if a.code != b.code {
                return a.code < b.code
            }
            return a.id < b.id
        }
    }

    func displayName() -> String {
        return name
    }
}
