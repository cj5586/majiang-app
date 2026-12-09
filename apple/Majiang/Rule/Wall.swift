import Foundation

/// 牌墙快照（原样搬运 RoomSnapshot.WallSnap 需要的字段）。
/// 由房主写进存档、新房主接盘时原样塞回来，所以这里只存状态、不做任何推导。
struct WallSnap {
    var tiles: [TileItem]
    var index: Int
    var frontTaken: Int
    var tailTaken: Int
    var takenPos: Set<Int>
    var holeStacks: [Int]
    var flippedPos: Int
    var flippedSlot: Int
    var diceA: Int
    var diceB: Int
}

/// java.util.Random 的同款实现（48 位 LCG，seed 混淆、nextInt 拒绝采样都照抄）。
///
/// 为什么不用系统随机数：牌墙、骰子、AI 决策在安卓上都跑 Java 的 Random，
/// 只有种子相同、算法相同，iOS 才能和安卓逐张对账（同一副牌两边发出来一模一样）。
/// 一旦两边洗牌不一致，「同一个种子测出来的 bug」就没法复现，回归会变成猜谜。
/// 注意是 class 不是 struct：Java 里 `Random` 是对象，牌墙洗牌和「摇骰开门」用的是**同一个**随机序列
/// （`new Wall(random)` 把引用传进去，洗牌推进了它，后面摇骰子接着用）。Swift 用 struct 会各走一份，
/// 同一个种子在两端发出来的牌就不一样了，对账、复现 bug 全都会失效。
final class JavaRandom: RandomNumberGenerator {

    private static let multiplier: UInt64 = 0x5DEECE66D
    private static let addend: UInt64 = 0xB
    private static let mask: UInt64 = (1 << 48) - 1

    private var seed: UInt64

    init(seed: Int64) {
        self.seed = (UInt64(bitPattern: seed) ^ JavaRandom.multiplier) & JavaRandom.mask
    }

    /// 以毫秒时间戳起种，等价安卓那边 `new Random()` 的用法
    convenience init() {
        self.init(seed: Int64(Date().timeIntervalSince1970 * 1000))
    }

    /// Java 的 next(bits)：取种子高 bits 位
    private func nextBits(_ bits: Int) -> Int32 {
        seed = (seed &* JavaRandom.multiplier &+ JavaRandom.addend) & JavaRandom.mask
        let raw = seed >> UInt64(48 - bits)
        return Int32(truncatingIfNeeded: raw)
    }

    /// Java 的 nextInt(bound)，连拒绝采样一起照抄
    func nextInt(_ bound: Int) -> Int {
        precondition(bound > 0, "bound 必须大于 0")
        if (bound & -bound) == bound {
            return Int((Int64(bound) * Int64(nextBits(31))) >> 31)
        }
        var bits = 0
        var val = 0
        repeat {
            bits = Int(nextBits(31))
            val = bits % bound
        } while bits - val + (bound - 1) < 0
        return val
    }

    /// RandomNumberGenerator 协议要求（内部只用 nextInt，这里给个等价实现）
    func next() -> UInt64 {
        let hi = UInt64(UInt32(bitPattern: nextBits(32)))
        let lo = UInt64(UInt32(bitPattern: nextBits(32)))
        return (hi << 32) | lo
    }

    /// Collections.shuffle(list, random) 的等价实现：从尾往前与 [0, i) 随机交换
    func shuffle<T>(_ arr: inout [T]) {
        if arr.count <= 1 { return }
        var i = arr.count
        while i > 1 {
            let j = nextInt(i)
            arr.swapAt(i - 1, j)
            i -= 1
        }
    }
}

/// 牌墙：138 张（万条筒各 36 + 风牌 16 + 箭牌 12 + 花牌 2）。
/// 洗牌、掷骰子定起手位置、摸牌、翻混牌。
///
/// 与安卓 rule/Wall.java 一一对应。三处最容易写错的地方先说明：
/// 1. 庄家跳牌会在牌头留下「洞」，摸牌走到洞要跳过去，否则剩余张数会多算；
/// 2. 翻开的查混牌只亮着、不从牌墙里抽走，否则后面每一叠都会挪半格；
/// 3. 从牌尾取牌后，被删位置之后的索引要整体前移一格。
final class Wall {

    /// 136 张普通牌 + 春夏两张花牌
    private(set) var tiles: [TileItem] = []
    private var rng: JavaRandom
    private(set) var index = 0
    private(set) var diceA = 0
    private(set) var diceB = 0
    /// 从牌墙正面摸走的张数（普通摸牌、补花补张）
    private(set) var frontTaken = 0
    /// 已经从正面取走、但不在牌头连续前缀里的位置（庄家跳牌留下的洞）
    private var takenPos: Set<Int> = []
    /// 跳牌让哪几叠少了一张（0 基叠序号）：前端据此把这一叠画成半叠
    private var holeStacks: [Int] = []
    /// 从牌墙尾部取走的张数（杠补牌、四风扭补牌）
    private(set) var tailTaken = 0
    /// 摇骰翻开的查混牌在牌墙里的位置（-1 表示还没翻）
    private var flippedPos = -1
    /// 翻开的查混牌所在墩位（0 = 摇骰开门那一叠，按摸牌顺序数），-1 表示没有
    private(set) var flippedSlot = -1

    init() {
        rng = JavaRandom()
        build()
        shuffle()
    }

    /// 固定种子：与安卓同一把牌墙逐张对账时用
    init(seed: Int64) {
        rng = JavaRandom(seed: seed)
        build()
        shuffle()
    }

    /// 共用一只随机数发生器：与安卓 `new Wall(random)` 同语义 ——
    /// 洗牌、摇骰子推进的是同一条序列，所以牌墙和骰子点数两边一致。
    init(random: JavaRandom) {
        rng = random
        build()
        shuffle()
    }

    /// 码牌墙：按规则把整副牌洗好、切好。
    private func build() {
        tiles.removeAll(keepingCapacity: true)
        var id = 0
        for code in 0..<Tile.kindCount {
            for _ in 0..<4 {
                tiles.append(TileItem(id, code))
                id += 1
            }
        }
        tiles.append(TileItem(id, Tile.flowerSpring))
        id += 1
        tiles.append(TileItem(id, Tile.flowerSummer))
    }

    func shuffle() {
        // 与 Collections.shuffle(tiles, random) 完全同序，种子一致时牌墙逐张一致
        rng.shuffle(&tiles)
        diceA = rng.nextInt(6) + 1
        diceB = rng.nextInt(6) + 1
        let offset = (diceA + diceB) % 4
        // 按骰子点数错开起手位置
        Wall.rotate(&tiles, by: -offset * 4)
        index = 0
        flippedPos = -1
        flippedSlot = -1
        takenPos.removeAll()
        holeStacks.removeAll()
    }

    /// 摇骰开门：从牌头数过去 stacks 叠当留墩（牌尾），牌头从第 stacks+1 叠开始抓。
    ///
    /// 做法是把整副牌往左转 2*stacks 张，让真正的牌头落在列表第 0 张：
    /// 之后正面摸牌照旧从第 0 张走，数过去的那几叠自然堆到列表末尾——也就是牌尾。
    func skipFrontStacks(_ stacks: Int) {
        if stacks <= 0 { return }
        // 至少给后面留两张，别把整副牌都转成留墩
        let skip = min(stacks * 2, max(0, tiles.count - 2))
        if skip <= 0 { return }
        Wall.rotate(&tiles, by: -skip)
        index = 0
        frontTaken = 0
        tailTaken = 0
        flippedPos = -1
        flippedSlot = -1
        takenPos.removeAll()
        holeStacks.removeAll()
    }

    func sortHands() {
        // 无实际作用，保留语义清晰（与安卓同名方法对齐）
    }

    func draw() -> TileItem? {
        // 翻开的查混牌留在牌墙上亮着，摸牌时跳过去
        while index < tiles.count && (index == flippedPos || takenPos.contains(index)) {
            index += 1
        }
        if index >= tiles.count {
            frontTaken = index
            return nil
        }
        let t = tiles[index]
        index += 1
        takenPos.insert(index - 1)
        // 按「牌墙正面占掉几张」计，翻过去的那张也算一格，前端一墩一墩才对得上
        frontTaken = index
        return t
    }

    /// 庄家跳牌的第二张：隔开一整叠，取再下一叠上面那张。
    ///
    /// 牌墙是 1、2、3 叠这么排的：第一张走牌头那一叠的上面，这张取第 3 叠的上面，
    /// 中间第 2 叠一张不动——所以牌头不往前推，牌墙上留下一个洞。
    func drawJump() -> TileItem? {
        var target = index + 3
        while target < tiles.count && (target == flippedPos || takenPos.contains(target)) {
            target += 1
        }
        if target >= tiles.count {
            return draw()
        }
        let t = tiles[target]
        takenPos.insert(target)
        holeStacks.append(target / 2)
        return t
    }

    /// 剩余可摸张数（不含翻开的查混牌）
    func remaining() -> Int {
        var left = tiles.count - index
        if index < tiles.count {
            for i in index..<tiles.count where takenPos.contains(i) {
                left -= 1
            }
        }
        if flippedPos >= index && flippedPos < tiles.count {
            left -= 1
        }
        return max(0, left)
    }

    /// 从牌尾取一张（用于杠补牌 / 四风扭补牌）
    func drawFromTail() -> TileItem? {
        if remaining() <= 0 { return nil }
        var pos = tiles.count - 1
        // 牌尾可能压着翻开的查混牌，或者已经被牌头摸走的牌：都跳过去
        while pos >= index && (pos == flippedPos || takenPos.contains(pos)) {
            pos -= 1
        }
        if pos < index { return nil }
        let t = tiles.remove(at: pos)
        tailTaken += 1
        // 删的是中间一张：它上面那些位置（查混牌、已摸走的位置）整体前移一格
        if flippedPos > pos {
            flippedPos -= 1
        }
        if !takenPos.isEmpty {
            var shifted: Set<Int> = []
            for takenIndex in takenPos {
                shifted.insert(takenIndex > pos ? takenIndex - 1 : takenIndex)
            }
            takenPos = shifted
        }
        return t
    }

    /// 跳牌留下的半叠（0 基叠序号）：前端把这些叠画成只剩一张
    var holeStacksView: [Int] { holeStacks }

    /// 摇骰翻混牌：从牌尾往回数第 stacks 叠，翻开那一叠上面的一张牌。
    ///
    /// 翻开的牌留在牌墙上（亮着，不参与摸牌），由 hunOf 推算出真正的混牌。
    func flipFromTail(_ stacks: Int) -> TileItem? {
        let remain = tiles.count - index
        if remain <= 0 || flippedPos >= 0 { return nil }
        let stack = max(1, min(stacks, max(1, remain / 2)))
        var pos = tiles.count - 1 - (stack - 1) * 2
        if pos < index {
            pos = tiles.count - 1
        }
        flippedPos = pos
        // 翻的是这一叠上面那张（奇数位），所在墩位 = pos / 2
        flippedSlot = pos / 2
        return tiles[pos]
    }

    /// 翻开的这张牌能不能用来定混：花牌不算，只能重摇
    static func canBeHunIndicator(_ code: Int) -> Bool {
        code >= 0 && code < Tile.kindCount && !Tile.isFlower(code)
    }

    /// 把翻开的牌放回牌墙（撤销一次翻混）：翻到花牌时用
    func undoFlip() {
        flippedPos = -1
        flippedSlot = -1
    }

    var remainingTiles: [TileItem] {
        var list: [TileItem] = []
        list.reserveCapacity(tiles.count)
        if index < tiles.count {
            for i in index..<tiles.count where i != flippedPos && !takenPos.contains(i) {
                list.append(tiles[i])
            }
        }
        return list
    }

    /// 已占用位置集合 — 供存档用
    var takenPositions: Set<Int> { takenPos }

    /// 翻开的查混牌位置 — 供存档用
    var flippedPosition: Int { flippedPos }

    /// 当前摸牌头指针 — 供存档用
    var headIndex: Int { index }

    var snap: WallSnap {
        WallSnap(tiles: tiles, index: index, frontTaken: frontTaken, tailTaken: tailTaken,
                 takenPos: takenPos, holeStacks: holeStacks,
                 flippedPos: flippedPos, flippedSlot: flippedSlot,
                 diceA: diceA, diceB: diceB)
    }

    /// 从快照恢复完整牌墙状态 — 供房主被杀后新房主接盘用。
    /// 构造函数/洗牌/开门的逻辑全部跳过，因为快照里这些早就做完了。
    func restoreFrom(_ snap: WallSnap) {
        tiles = snap.tiles
        index = snap.index
        frontTaken = snap.frontTaken
        tailTaken = snap.tailTaken
        takenPos = snap.takenPos
        holeStacks = snap.holeStacks
        flippedPos = snap.flippedPos
        flippedSlot = snap.flippedSlot
        diceA = snap.diceA
        diceB = snap.diceB
    }

    /// 由翻开的牌决定混牌：「下一张」为混
    static func hunOf(_ indicatorCode: Int) -> Int {
        if indicatorCode < 0 || indicatorCode >= Tile.kindCount {
            return -1
        }
        if Tile.isNumber(indicatorCode) {
            let base = indicatorCode - (Tile.rank(indicatorCode) - 1)
            let r = Tile.rank(indicatorCode)
            let nextRank = r == 9 ? 1 : r + 1
            return base + nextRank - 1
        }
        if indicatorCode >= 27 && indicatorCode <= 30 {
            return indicatorCode == 30 ? 27 : indicatorCode + 1
        }
        return indicatorCode == 33 ? 31 : indicatorCode + 1
    }

    /// 复刻 Java Collections.rotate 的语义：正距离表示元素往高位挪。
    /// new[i] = old[(i - d + n) % n]
    static func rotate<T>(_ arr: inout [T], by distance: Int) {
        let n = arr.count
        if n == 0 { return }
        var d = distance % n
        if d < 0 { d += n }
        if d == 0 { return }
        let k = n - d
        let head = Array(arr[k...])
        let tail = Array(arr[..<k])
        arr = head + tail
    }
}
