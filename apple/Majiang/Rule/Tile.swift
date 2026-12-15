import Foundation

// MARK: - 牌的编码约定
//
// 与安卓 rule/Tile.java 严格一致（0 ~ 35）：
//   0-8   万 1-9
//   9-17  条 1-9
//   18-26 筒 1-9
//   27-30 东 南 西 北
//   31-33 中 发 白
//   34    花牌「春」
//   35    花牌「夏」
//
// 数牌 + 字牌共 34 种（普通牌），花牌单独处理、不参与牌型构成（可作将）。
// 这份编码是前端、牌墙、引擎、存档共用的唯一口径，任何一端都不能自己另起一套。

enum Tile {

    static let kindCount = 34
    static let flowerSpring = 34
    static let flowerSummer = 35

    static let suitWan = 0
    static let suitTiao = 1
    static let suitTong = 2

    private static let numSuitName = ["万", "条", "筒"]
    private static let honorName = ["东", "南", "西", "北", "中", "发", "白"]
    private static let flowerName = ["春", "夏"]

    /// 是否为花牌
    static func isFlower(_ code: Int) -> Bool {
        code == flowerSpring || code == flowerSummer
    }

    /// 是否为数牌（万条筒）
    static func isNumber(_ code: Int) -> Bool {
        code >= 0 && code <= 26
    }

    /// 是否为字牌（风牌 + 箭牌）
    static func isHonor(_ code: Int) -> Bool {
        code >= 27 && code <= 33
    }

    /// 花色：0 万 / 1 条 / 2 筒 / -1 字牌或花牌
    static func suit(_ code: Int) -> Int {
        isNumber(code) ? code / 9 : -1
    }

    /// 点数：数牌 1-9，字牌与花牌返回 0
    static func rank(_ code: Int) -> Int {
        isNumber(code) ? code % 9 + 1 : 0
    }

    /// 是否为幺九牌（1、9 与全部字牌）
    static func isTerminalOrHonor(_ code: Int) -> Bool {
        isHonor(code) || (isNumber(code) && (rank(code) == 1 || rank(code) == 9))
    }

    /// 是否为 2、5、8（小胡将牌要求）
    static func is258(_ code: Int) -> Bool {
        guard isNumber(code) else { return false }
        let r = rank(code)
        return r == 2 || r == 5 || r == 8
    }

    static func name(_ code: Int) -> String {
        if isNumber(code) {
            return "\(rank(code))\(numSuitName[suit(code)])"
        }
        if isHonor(code) {
            return honorName[code - 27]
        }
        if isFlower(code) {
            return flowerName[code - flowerSpring]
        }
        return "?"
    }

    /// 十三幺需要的 13 种牌
    static let thirteenOrphansKinds = [0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33]

    /// 是否属于参与洗牌的普通牌
    static func inWall(_ code: Int) -> Bool {
        code >= 0 && code < kindCount
    }

    /// 牌编码是否合法
    static func isValid(_ code: Int) -> Bool {
        code >= 0 && code <= flowerSummer
    }
}

// MARK: - 一张具体的牌

/// 带唯一 id（0 ~ 137），便于前端渲染与去重。
///
/// 相等语义刻意按「同一个对象」比：牌墙里同一种编码有四张不同的实体，
/// 按 code 比对会把四张当成一张，吃碰杠的挑牌就全乱了。
final class TileItem: Equatable {

    var id: Int
    var code: Int

    init(_ id: Int, _ code: Int) {
        self.id = id
        self.code = code
    }

    var name: String { Tile.name(code) }

    static func == (lhs: TileItem, rhs: TileItem) -> Bool {
        lhs === rhs
    }
}

extension TileItem: CustomStringConvertible {
    var description: String { "\(name)#\(id)" }
}

// MARK: - 副露类型

enum MeldType: String {
    /// 吃：顺子
    case chi = "CHI"
    /// 碰
    case peng = "PENG"
    /// 直杠（明杠）：别人打出的牌 + 手中三张
    case mingGang = "MING_GANG"
    /// 暗杠：自己手中四张
    case anGang = "AN_GANG"
    /// 续杠（补杠）：已碰的牌再摸到第四张
    case buGang = "BU_GANG"
    /// 扭牌：东、南、西、北 四张（混牌可替代）
    case niuWind = "NIU_WIND"
    /// 扭牌：幺鸡 + 东 + 南
    case niuJiDongNan = "NIU_JI_DONG_NAN"
    /// 扭牌：中、发、白
    case niuZfb = "NIU_ZFB"

    /// 与 Java 里 enum 的 ordinal 对齐（听牌缓存指纹、存档排序都按这个数走，别自己改顺序）
    var indexOrdinal: Int {
        switch self {
        case .chi: return 0
        case .peng: return 1
        case .mingGang: return 2
        case .anGang: return 3
        case .buGang: return 4
        case .niuWind: return 5
        case .niuJiDongNan: return 6
        case .niuZfb: return 7
        }
    }
}

// MARK: - 已亮出的副露

final class Meld {

    var type: MeldType
    /// 组成副露的牌（杠为 4 张）
    var tiles: [TileItem]
    /// 这张副露是从哪一家要来的（自摸 / 暗杠时为 -1）
    var fromSeat: Int
    /// 被要的那张牌的 code
    var claimedCode: Int

    init(type: MeldType = .peng, tiles: [TileItem] = [], fromSeat: Int = -1, claimedCode: Int = -1) {
        self.type = type
        self.tiles = tiles
        self.fromSeat = fromSeat
        self.claimedCode = claimedCode
    }

    /// 是不是杠（明杠 / 暗杠 / 续杠）。三种杠计分等价，看类型前缀即可。
    var isGang: Bool {
        type == .mingGang || type == .anGang || type == .buGang
    }

    /// 是否为扭牌
    var isNiu: Bool {
        type == .niuWind || type == .niuJiDongNan || type == .niuZfb
    }

    /// 是否可以当作刻子参与「碰碰胡」判断（扭牌不算刻子）
    var isTripletLike: Bool {
        type == .peng || isGang
    }

    /// 副露中参与手牌的牌数（杠算 3 张面子）
    var meldSize: Int { 3 }

    /// 该副露的牌编码
    var code: Int { tiles.isEmpty ? -1 : tiles[0].code }

    /// 复制一组副露：牌列表新建，牌对象本身复用（牌是不可变的）
    func copy() -> Meld {
        Meld(type: type, tiles: tiles, fromSeat: fromSeat, claimedCode: claimedCode)
    }
}

// MARK: - 房间 / 对局规则设置

struct GameSettings {

    /// 258 将：小胡（屁胡）必须以 2/5/8 做将
    var require258 = false
    /// 自摸胡：勾选后只能自摸，不能接炮
    var selfDrawOnly = false
    /// 平度 8 张：胡牌时手里必须有一门花色达到 8 张
    var pingDu8 = false
    /// 是否开启扣听（扣听后番数 ×2）；默认开，与前端 settings.js 的 DEFAULTS.kouTing 一致
    var kouTing = true
    /// 荒庄翻倍：本局荒庄，下一局胡牌翻倍
    var huangZhuangDouble = true
    /// 是否启用混牌（翻混）
    var hunEnabled = true
    /// 本局混牌编码（-1 表示未翻混或未启用）
    var hunCode = -1
    /// 每步操作限时（秒），超时自动随机出牌 / 自动过
    var turnSeconds = 15
    /// 是否允许吃牌（青岛麻将默认允许）
    var allowChi = true
    /// 每人初始分（带入牌局的本钱）
    var initialScore = 20
    /// 分数见底后一次「借分」补多少（iOS 买断版不用，字段留着兼容存档）
    var loanScore = 20
    /// 电脑难度：low / mid（默认）/ high
    var aiLevel = "mid"
    /// 精简发牌：跳过「一家两叠、连抓三轮、庄家跳牌」的过场，开局直接把整手牌发完。
    /// 牌桌是精简布局（只看自己的手牌和牌河，牌墙根本不显示），抓牌过程本来也看不出什么。
    /// 默认关，想看过场的人照旧能看到四手抓牌。与安卓 GameSettings.fastDeal 同一口径。
    var fastDeal = false

    /// 复制一份：局内改混牌 / 关开关不能写回房间配置（BUG-020）
    func copy() -> GameSettings {
        var c = GameSettings()
        c.require258 = require258
        c.selfDrawOnly = selfDrawOnly
        c.pingDu8 = pingDu8
        c.kouTing = kouTing
        c.huangZhuangDouble = huangZhuangDouble
        c.hunEnabled = hunEnabled
        c.hunCode = hunCode
        c.turnSeconds = turnSeconds
        c.allowChi = allowChi
        c.initialScore = initialScore
        c.loanScore = loanScore
        c.aiLevel = aiLevel
        c.fastDeal = fastDeal
        return c
    }
}

// MARK: - 一次胡牌的判定结果与计分

final class WinInfo {

    var win = false
    /// 牌型名称，如「碰碰胡」「清一色(10)」
    var types: [String] = []
    /// 牌型分之和（已含屁胡底分 2 与手把一 / 杠上开花 / 海底捞 / 抢杠胡的加分）
    var base = 0
    /// 倍数（扣听 / 荒庄翻倍），每命中一项 ×2
    var multiplier = 1
    /// 最终得分 = base * multiplier
    var score = 0
    var selfDraw = false
    /// 将牌是否为 2/5/8
    var pair258 = false
    /// 花牌作将
    var flowerPair = false
    /// 七对相关
    var sevenPairs = false
    var luxurySeven = false
    var superLuxurySeven = false
    /// 不胡的原因（调试 / 前端提示）
    var reason: String?

    static func noWin(_ reason: String) -> WinInfo {
        let info = WinInfo()
        info.win = false
        info.reason = reason
        return info
    }

    func addType(_ type: String) {
        types.append(type)
    }

    func addMultiplier(_ type: String) {
        types.append(type)
        multiplier *= 2
    }
}

extension WinInfo: CustomStringConvertible {
    var description: String {
        "WinInfo{win=\(win), types=\(types), base=\(base), multiplier=\(multiplier), score=\(score), reason=\(reason ?? "nil")}"
    }
}

// MARK: - 胡牌判定所需的上下文

final class WinContext {

    /// 手牌计数（不含花牌、不含混牌），长度 34
    var counts = [Int](repeating: 0, count: Tile.kindCount)
    /// 手牌中花牌的张数（0 ~ 2）
    var flowerCount = 0
    /// 手牌中混牌的张数（混牌已从 counts 中剔除）
    var hunCount = 0
    var melds: [Meld] = []
    var selfDraw = false

    var tianHu = false
    var diHu = false
    var gangShangHua = false
    var haiDiLao = false
    var qiangGangHu = false
    var shouBaYi = false
    var kouTingHu = false
    var huangZhuangDouble = false

    var settings = GameSettings()

    static func of(_ hand: [TileItem], _ melds: [Meld]?, _ settings: GameSettings?) -> WinContext {
        let ctx = WinContext()
        ctx.settings = settings ?? GameSettings()
        ctx.melds = melds.map { Array($0) } ?? []
        for t in hand {
            if Tile.isFlower(t.code) {
                ctx.flowerCount += 1
            } else if let s = settings, s.hunEnabled, t.code == s.hunCode {
                ctx.hunCount += 1
            } else {
                ctx.counts[t.code] += 1
            }
        }
        return ctx
    }

    var totalTiles: Int {
        var sum = flowerCount + hunCount
        for n in counts { sum += n }
        return sum
    }

    var meldCount: Int { melds.count }

    func copy() -> WinContext {
        let c = WinContext()
        c.counts = counts
        c.flowerCount = flowerCount
        c.hunCount = hunCount
        c.melds = melds
        c.selfDraw = selfDraw
        c.tianHu = tianHu
        c.diHu = diHu
        c.gangShangHua = gangShangHua
        c.haiDiLao = haiDiLao
        c.qiangGangHu = qiangGangHu
        c.shouBaYi = shouBaYi
        c.kouTingHu = kouTingHu
        c.huangZhuangDouble = huangZhuangDouble
        c.settings = settings
        return c
    }
}
