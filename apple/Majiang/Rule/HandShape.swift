import Foundation

/// 手牌结构算法：面子拆解、向听数、听牌。全部为纯函数，方便单元测试。
/// 与安卓 rule/HandShape.java 一一对应，递归顺序、剪枝条件都不许改：
/// 顺序一变，同分手牌选出来的拆法就变，AI 的牌效率评估也跟着漂。
enum HandShape {

    // MARK: - 面子拆解

    /// 从 start 开始把剩余牌全部拆成 needed 组面子（可用 hun 张混牌补位）
    static func canFormMeldsFrom(_ c: inout [Int], _ start: Int, _ needed: Int, _ hun: Int) -> Bool {
        if needed == 0 {
            if hun != 0 { return false }
            for i in start..<Tile.kindCount where c[i] > 0 { return false }
            return true
        }
        var cursor = start
        while cursor < Tile.kindCount && c[cursor] == 0 {
            cursor += 1
        }
        if cursor >= Tile.kindCount {
            return hun >= needed * 3
        }
        // 刻子
        let use = min(3, c[cursor])
        let need = 3 - use
        if need <= hun {
            c[cursor] -= use
            let ok = canFormMeldsFrom(&c, cursor, needed - 1, hun - need)
            c[cursor] += use
            if ok { return true }
        }
        // 顺子：i 可以当顺子里的任意一张（缺的位置用混牌补），例如 8筒9筒 + 混 能组成 789筒
        if cursor < 27 {
            let suitStart = (cursor / 9) * 9
            for back in 0...2 {
                let base = cursor - back
                if base < suitStart || base % 9 > 6 { continue }
                let useA = c[base] > 0 ? 1 : 0
                let useB = c[base + 1] > 0 ? 1 : 0
                let useC = c[base + 2] > 0 ? 1 : 0
                c[base] -= useA
                c[base + 1] -= useB
                c[base + 2] -= useC
                let hunUse = 3 - useA - useB - useC
                let ok = hunUse <= hun && canFormMeldsFrom(&c, base, needed - 1, hun - hunUse)
                c[base] += useA
                c[base + 1] += useB
                c[base + 2] += useC
                if ok { return true }
            }
        }
        return false
    }

    /// 只允许刻子（用于碰碰胡判定）
    static func canFormTripletsFrom(_ c: inout [Int], _ start: Int, _ needed: Int, _ hun: Int) -> Bool {
        if needed == 0 {
            if hun != 0 { return false }
            for i in start..<Tile.kindCount where c[i] > 0 { return false }
            return true
        }
        var cursor = start
        while cursor < Tile.kindCount && c[cursor] == 0 {
            cursor += 1
        }
        if cursor >= Tile.kindCount {
            return hun >= needed * 3
        }
        let use = min(3, c[cursor])
        let need = 3 - use
        if need > hun { return false }
        c[cursor] -= use
        let ok = canFormTripletsFrom(&c, cursor, needed - 1, hun - need)
        c[cursor] += use
        return ok
    }

    // MARK: - 向听数

    /// shanten = 8 - 2*melds - taatsu - pair，-1 表示已胡牌
    static func shanten(_ counts: [Int], _ meldCount: Int, _ hun: Int) -> Int {
        let std = standardShanten(counts, meldCount, hun)
        var pairs = 0
        for i in 0..<Tile.kindCount {
            pairs += counts[i] / 2
        }
        let seven = 6 - min(7, pairs + hun)
        let result = min(std, seven)
        return max(-1, result)
    }

    /// 只算标准型（4 面子 + 1 将）的向听数。
    ///
    /// 七对 / 十三幺 / 十三不靠这些特殊牌型的向听由调用方另外算——
    /// 电脑要并行比较几条路线，必须能把「标准型」单独拎出来。
    static func standardShanten(_ counts: [Int], _ meldCount: Int, _ hun: Int) -> Int {
        var c = counts
        var best = Int.min
        dfs(&c, 0, meldCount, 0, 0, &best)
        var std = 8 - best
        // 混牌近似：每张混牌大约降低 1 向听
        if hun > 0 {
            std = max(-1, std - hun)
        }
        return std
    }

    /// 预先筛出「同花色点数两两差 ≥3」的 9 位掩码
    private static let unrelatedMaskOK: [Bool] = {
        var ok = [Bool](repeating: false, count: 512)
        for mask in 0..<512 {
            var last = -10
            var good = true
            for i in 0..<9 where (mask & (1 << i)) != 0 {
                if i - last < 3 {
                    good = false
                    break
                }
                last = i
            }
            ok[mask] = good
        }
        return ok
    }()

    /// 十三幺向听：13 种幺九字牌里还差几种，有对子少差一张
    static func thirteenOrphansShanten(_ counts: [Int], _ hun: Int) -> Int {
        var kinds = 0
        var pair = false
        for code in Tile.thirteenOrphansKinds where counts[code] > 0 {
            kinds += 1
            if counts[code] >= 2 { pair = true }
        }
        return max(-1, 13 - kinds - (pair ? 1 : 0) - hun)
    }

    /// 十三不靠向听：14 张全不同，同花色任意两张点数差 ≥3
    static func thirteenUnrelatedShanten(_ counts: [Int], _ hun: Int) -> Int {
        max(-1, 13 - maxUnrelatedKept(counts) - hun)
    }

    /// 算整手牌最多能留下几张互不相干的散牌（散牌越少牌越好）
    private static func maxUnrelatedKept(_ counts: [Int]) -> Int {
        var kept = 0
        for suit in 0..<3 {
            kept += bestUnrelatedInSuit(counts, suit)
        }
        if 27 < Tile.kindCount {
            for i in 27..<Tile.kindCount where counts[i] > 0 {
                kept += 1
            }
        }
        return kept
    }

    /// 只看一个花色，最多能留几张互不相干的牌
    private static func bestUnrelatedInSuit(_ counts: [Int], _ suit: Int) -> Int {
        var best = 0
        for mask in 0..<512 {
            if !unrelatedMaskOK[mask] { continue }
            var count = 0
            for i in 0..<9 where (mask & (1 << i)) != 0 && counts[suit * 9 + i] > 0 {
                count += 1
            }
            if count > best { best = count }
        }
        return best
    }

    /// 深度优先搜最优拆牌：从第 start 个牌点往后，尝试凑面子 / 搭子 / 对子
    private static func dfs(_ c: inout [Int], _ start: Int, _ melds: Int, _ taatsu: Int,
                            _ pair: Int, _ best: inout Int) {
        if melds + taatsu > 4 { return }
        var cursor = start
        while cursor < Tile.kindCount && c[cursor] == 0 {
            cursor += 1
        }
        if cursor >= Tile.kindCount {
            let value = 2 * melds + taatsu + pair
            if value > best { best = value }
            return
        }
        // 孤张
        c[cursor] -= 1
        dfs(&c, cursor, melds, taatsu, pair, &best)
        c[cursor] += 1
        // 刻子
        if c[cursor] >= 3 {
            c[cursor] -= 3
            dfs(&c, cursor, melds + 1, taatsu, pair, &best)
            c[cursor] += 3
        }
        // 顺子
        if cursor < 27 && cursor % 9 <= 6 && c[cursor + 1] > 0 && c[cursor + 2] > 0 {
            c[cursor] -= 1
            c[cursor + 1] -= 1
            c[cursor + 2] -= 1
            dfs(&c, cursor, melds + 1, taatsu, pair, &best)
            c[cursor] += 1
            c[cursor + 1] += 1
            c[cursor + 2] += 1
        }
        // 将（对子）
        if pair == 0 && c[cursor] >= 2 {
            c[cursor] -= 2
            dfs(&c, cursor, melds, taatsu, pair + 1, &best)
            c[cursor] += 2
        }
        // 搭子：对子
        if c[cursor] >= 2 {
            c[cursor] -= 2
            dfs(&c, cursor, melds, taatsu + 1, pair, &best)
            c[cursor] += 2
        }
        // 搭子：两面 / 坎张
        if cursor < 27 {
            if cursor % 9 <= 7 && c[cursor + 1] > 0 {
                c[cursor] -= 1
                c[cursor + 1] -= 1
                dfs(&c, cursor, melds, taatsu + 1, pair, &best)
                c[cursor] += 1
                c[cursor + 1] += 1
            }
            if cursor % 9 <= 6 && c[cursor + 2] > 0 {
                c[cursor] -= 1
                c[cursor + 2] -= 1
                dfs(&c, cursor, melds, taatsu + 1, pair, &best)
                c[cursor] += 1
                c[cursor + 2] += 1
            }
        }
    }

    // MARK: - 听牌 / 进张

    /// 手牌（3n+1 张）能胡哪些牌
    static func winningTiles(_ counts: inout [Int], _ meldCount: Int, _ hun: Int) -> [Int] {
        var result: [Int] = []
        for code in 0..<Tile.kindCount {
            if counts[code] >= 4 { continue }
            counts[code] += 1
            let ok = isComplete(counts, meldCount, hun)
            counts[code] -= 1
            if ok { result.append(code) }
        }
        return result
    }

    /// 判断 14 - 3*meldCount 张手牌是否成型（忽略 258 将等附加条件）
    static func isComplete(_ counts: [Int], _ meldCount: Int, _ hun: Int) -> Bool {
        let need = 4 - meldCount
        if need < 0 { return false }
        var total = hun
        for n in counts { total += n }
        if total != 3 * need + 2 { return false }
        var c = counts
        for i in 0..<Tile.kindCount {
            if c[i] >= 2 {
                c[i] -= 2
                let ok = canFormMeldsFrom(&c, 0, need, hun)
                c[i] += 2
                if ok { return true }
            }
            if c[i] >= 1 && hun >= 1 {
                c[i] -= 1
                let ok = canFormMeldsFrom(&c, 0, need, hun - 1)
                c[i] += 1
                if ok { return true }
            }
        }
        if hun >= 2 && canFormMeldsFrom(&c, 0, need, hun - 2) {
            return true
        }
        // 七对
        if meldCount == 0 {
            var pairs = 0
            var singles = 0
            var hunLeft = hun
            for code in 0..<Tile.kindCount {
                pairs += c[code] / 2
                if c[code] % 2 == 1 { singles += 1 }
            }
            let use = min(singles, hunLeft)
            pairs += use
            singles -= use
            hunLeft -= use
            pairs += hunLeft / 2
            return pairs >= 7 && singles == 0 && hunLeft % 2 == 0
        }
        return false
    }

    /// 统计能降低向听的进张数量（用于 AI 牌效率评估）
    static func ukeire(_ counts: inout [Int], _ meldCount: Int, _ hun: Int) -> Int {
        let base = shanten(counts, meldCount, hun)
        var total = 0
        for code in 0..<Tile.kindCount {
            let left = 4 - counts[code]
            if left <= 0 { continue }
            counts[code] += 1
            let v = shanten(counts, meldCount, hun)
            counts[code] -= 1
            if v < base { total += left }
        }
        return total
    }

    /// 返回可以吃的组合（手牌中两张牌的编码对）
    static func chiCombinations(_ counts: [Int], _ code: Int) -> [[Int]] {
        var result: [[Int]] = []
        if !Tile.isNumber(code) { return result }
        let r = Tile.rank(code)
        let suitBase = code - (r - 1)
        let patterns = [[-2, -1], [-1, 1], [1, 2]]
        for p in patterns {
            let r1 = r + p[0]
            let r2 = r + p[1]
            if r1 < 1 || r1 > 9 || r2 < 1 || r2 > 9 { continue }
            let c1 = suitBase + r1 - 1
            let c2 = suitBase + r2 - 1
            if counts[c1] > 0 && counts[c2] > 0 {
                result.append([min(c1, c2), max(c1, c2)])
            }
        }
        return result
    }
}
