import Foundation

/// 扭牌规则（本地规则，与 android/.../rule/NiuRules.java 一致）：
/// - 东、南、西、北 四张（混牌可替代其中任意一张）：扭出后从牌墙尾部补一张；
/// - 幺鸡、东、南 三张：扭出后直接出牌；
/// - 中、发、白 三张：扭出后直接出牌；
/// - 只有轮到自己出牌、且本局自己还没有打出过牌时才能扭牌（别人出没出过牌不影响）；
/// - 花牌不受这条限制，任何时候都可以手动扭花。
/// 混牌可以替代组合中缺少的那一张（只能替代，不能整组用混牌凑）。
enum NiuRules {

    /// 每张花牌每家付的基础分（还没算庄家翻倍）
    static let flowerPerTile = 1

    /// 一手花牌值多少分（这是**每家**付的基础分，还没算庄家翻倍）。
    ///
    /// 2026-12-11 爸爸口径（对齐 android/.../rule/NiuRules.java#flowerPer）：
    /// 扭一个花每家 1 分；两个花一起扭就是每家 2 分，不是「暗花封顶 2 分」——
    /// 按张数算，以后加秋、冬两张花也不用改这里。
    ///
    /// 牵扯庄家的那一笔要 ×2，判断在 `ScoreBook.dealerDouble`，扭花和局末清花都走它：
    /// 闲家扭 1 张 → 庄付 2、两个闲家各付 1（共收 4）；庄家扭 1 张 → 三家各付 2（共收 6）；
    /// 闲家扭 2 张 → 庄付 4、两个闲家各付 2（共收 8）；庄家扭 2 张 → 三家各付 4（共收 12）。
    static func flowerPer(_ flowerCount: Int) -> Int {
        return flowerCount * flowerPerTile
    }

    /// 东 南 西 北
    static let wind4 = [27, 28, 29, 30]

    /// 幺鸡（一条）+ 东 + 南
    static let jiDongNan = [9, 27, 28]

    /// 中 发 白
    static let zfb = [31, 32, 33]

    /// 从手牌中挑出能够组成该组合的牌，缺的用混牌替代。
    ///
    /// - Returns: 组合所需的牌（张数与 need 相同）；无法凑齐时返回 nil
    static func pick(_ hand: [TileItem], _ need: [Int], _ hunCode: Int) -> [TileItem]? {
        if need.isEmpty { return nil }
        var huns: [TileItem] = []
        if hunCode >= 0 {
            for t in hand where t.code == hunCode {
                huns.append(t)
            }
        }
        var used: [TileItem] = []
        used.reserveCapacity(need.count)
        var hunIndex = 0
        var realCount = 0
        for code in need {
            var found: TileItem? = nil
            for t in hand where t.code == code && !used.contains(t) && !huns.contains(t) {
                found = t
                break
            }
            if let f = found {
                used.append(f)
                realCount += 1
            } else {
                if hunIndex >= huns.count { return nil }
                used.append(huns[hunIndex])
                hunIndex += 1
            }
        }
        // 不能整组都用混牌凑：至少要有一张真牌
        if realCount == 0 { return nil }
        return used
    }

    /// 该组合是否为四张（扭出后需要从牌尾补牌）
    static func needTailDraw(_ need: [Int]) -> Bool {
        need.count == 4
    }
}
