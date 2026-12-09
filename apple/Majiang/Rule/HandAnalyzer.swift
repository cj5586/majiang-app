import Foundation

/// 胡牌判定 + 计分（青岛麻将，规则见 RULES.md）。
///
/// 计分口径：所有胡牌先记屁胡底分 2 分，命中的牌型再各自加分（可叠加），
/// 最后乘上扣听 / 荒庄翻倍的倍数；自摸与庄家翻倍在结算层处理。
///
/// 移植自 android/.../rule/HandAnalyzer.java，**拆分顺序与计分口径一个字都没改**：
/// 前端结算页认的是「清一色(10)」这种字符串，分值与名字都出自 FanScore 一处，
/// 两边对不上账就会变成「显示 10 分、实算 5 分」。
enum HandAnalyzer {

    private static let orphans = Tile.thirteenOrphansKinds

    /// 四混满贯：手里 4 张混牌
    private static let fourHun = 4

    /// 面子类型：顺子 / 刻子
    private static let setSeq = 0
    private static let setTriplet = 1

    /// 特殊将牌编码：花牌作将 / 两张混牌作将
    private static let pairFlower = -2
    private static let pairWild = -1

    // MARK: - 对外入口

    /// 判定能不能胡，并按规则算分。
    ///
    /// 先查张数与花牌，再过平度 8 张；然后把剩余牌拆成若干副面子 + 一对将，
    /// 每种拆法算一遍命中的牌型，取分最高的一种作为结果。
    static func evaluate(_ ctx: WinContext) -> WinInfo {
        let hun = ctx.hunCount
        // 四混满贯：手里攥着四张混牌当场胡，张数不够也胡，不看平度8、不管花牌扭没扭。
        // 但牌面同时能拆成正经牌型时，四混满贯的 20 分要与该牌型叠加计分
        // （口径来源：2026-12-02 用户确认「四混满贯允许与其他番型叠加」）。
        if hun >= fourHun {
            let shape = evaluateShapes(ctx)
            if shape.win {
                shape.addType("\(FanScore.siHunManGuan)")
                shape.base += FanScore.siHunManGuan.score
                shape.score = shape.base * shape.multiplier
                return shape
            }
            // 牌型不成立（张数不够 / 拆不上面子）：仍是四混满贯单独 20 分当场胡
            let cand = Candidate()
            addStructural(cand, FanScore.siHunManGuan)
            return finish(cand, ctx)
        }
        return evaluateShapes(ctx)
    }

    // MARK: - 牌型判定主体

    /// 纯牌型判定与计分（不含四混满贯的叠加与兜底）
    private static func evaluateShapes(_ ctx: WinContext) -> WinInfo {
        let st = ctx.settings
        let hun = ctx.hunCount
        let meldCount = ctx.melds.count
        let needMelds = 4 - meldCount

        // 花牌不计入手牌张数：普通牌 14-3n 张；若两张花牌作将，则普通牌 12-3n 张
        var normalCount = 0
        for n in ctx.counts { normalCount += n }
        normalCount += hun
        if ctx.flowerCount == 0 {
            if normalCount != 14 - 3 * meldCount {
                return WinInfo.noWin("手牌张数不正确：\(normalCount)")
            }
        } else if ctx.flowerCount == 2 {
            if normalCount != 12 - 3 * meldCount {
                return WinInfo.noWin("手牌张数不正确：\(normalCount)")
            }
        } else {
            return WinInfo.noWin("花牌需要先扭花才能胡")
        }

        // 混牌在接炮时照样当万能牌用，不再限制「有混只能自摸」
        // 手把一：4 副露，手里就剩两张混牌——两张混作将，直接能胡（混将 +5）
        if meldCount == 4 && ctx.flowerCount == 0 && normalCount == 2 && hun == 2 {
            let cand = Candidate()
            addStructural(cand, FanScore.hunJiang)
            return finish(cand, ctx)
        }

        // 花色统计（不含混牌：混是万能牌，它的「真实身份」不该破坏清一色 / 混一色）
        var all = ctx.counts
        for m in ctx.melds {
            for t in m.tiles where !Tile.isFlower(t.code) {
                all[t.code] += 1
            }
        }
        var suitCount = [0, 0, 0]
        var hasHonor = false
        for i in 0..<Tile.kindCount {
            if all[i] == 0 { continue }
            if i < 27 {
                suitCount[i / 9] += all[i]
            } else {
                hasHonor = true
            }
        }
        var usedSuit = 0
        var maxSuitCount = 0
        for i in 0..<3 {
            if suitCount[i] > 0 { usedSuit += 1 }
            maxSuitCount = max(maxSuitCount, suitCount[i])
        }
        let honorOnly = usedSuit == 0 && hasHonor
        let pureSuit = usedSuit == 1 && !hasHonor
        let mixedSuit = usedSuit == 1 && hasHonor
        // 混牌可以当任意花色，算「平度8张」时补到最多的那门花色的张数上
        maxSuitCount += hun
        if st.pingDu8 && maxSuitCount < 8 {
            return WinInfo.noWin("平度8张：需要有一门花色达到 8 张")
        }

        let counts = ctx.counts

        // 特殊牌型（必须门清）
        var sevenPairs = false
        var luxurySeven = false
        var superLuxurySeven = false
        var thirteenOrphans = false
        var thirteenUnrelated = false
        if meldCount == 0 && ctx.flowerCount == 0 {
            var pairs = 0
            var singles = 0
            var kongs = 0
            for i in 0..<Tile.kindCount {
                pairs += counts[i] / 2
                if counts[i] % 2 == 1 { singles += 1 }
                if counts[i] == 4 { kongs += 1 }
            }
            var hunLeft = hun
            let useHun = min(singles, hunLeft)
            pairs += useHun
            singles -= useHun
            hunLeft -= useHun
            pairs += hunLeft / 2
            if pairs >= 7 && singles == 0 && hunLeft % 2 == 0 {
                sevenPairs = true
                luxurySeven = kongs >= 1
                superLuxurySeven = kongs >= 2
            }
            thirteenOrphans = isThirteenOrphans(counts, hun, ctx.flowerCount)
            thirteenUnrelated = isThirteenUnrelated(counts, hun, ctx.flowerCount)
        }

        var best: Candidate? = nil
        // 七对 / 十三幺 / 十三不靠：与普通型互斥，只取其中一种计分
        if sevenPairs {
            let cand = Candidate()
            cand.sevenPairs = true
            cand.luxurySeven = luxurySeven
            cand.superLuxurySeven = superLuxurySeven
            addStructural(cand, FanScore.qiDui)
            if luxurySeven {
                addFan(cand, FanScore.haoHuaQiDui)
            }
            if superLuxurySeven {
                addFan(cand, FanScore.chaoJiHaoHuaQiDui)
            }
            addSuitType(cand, pureSuit, mixedSuit, honorOnly)
            best = better(best, cand)
        }
        if thirteenOrphans {
            let cand = Candidate()
            addStructural(cand, FanScore.shiSanYao)
            best = better(best, cand)
        }
        if thirteenUnrelated {
            let cand = Candidate()
            addStructural(cand, FanScore.shiSanBuKao)
            best = better(best, cand)
        }

        // 普通型：枚举所有将牌与面子拆法，取总分最高的一种
        let melds = ctx.melds
        var c = counts
        var anyShape = false

        if ctx.flowerCount == 2 {
            // 两张花牌作将（不参与顺子 / 刻子）
            let r = enumeratePair(&c, hun, needMelds, pairFlower, false, true, false,
                                  melds, pureSuit, mixedSuit, honorOnly, ctx)
            best = better(best, r.candidate)
            anyShape = anyShape || r.anyShape
        } else {
            for i in 0..<Tile.kindCount {
                if c[i] >= 2 {
                    c[i] -= 2
                    let r = enumeratePair(&c, hun, needMelds, i, Tile.is258(i), false, false,
                                          melds, pureSuit, mixedSuit, honorOnly, ctx)
                    c[i] += 2
                    best = better(best, r.candidate)
                    anyShape = anyShape || r.anyShape
                }
                if c[i] >= 1 && hun >= 1 {
                    // 混牌是万能牌，配一张普通牌作将时不能再按 258 卡：
                    // 手把一最后只剩一张混，摸到非 2/5/8 的牌也应该能胡
                    c[i] -= 1
                    let r = enumeratePair(&c, hun - 1, needMelds, i, true, false, true,
                                          melds, pureSuit, mixedSuit, honorOnly, ctx)
                    c[i] += 1
                    best = better(best, r.candidate)
                    anyShape = anyShape || r.anyShape
                }
            }
            if hun >= 2 {
                // 两张混牌可当任意 2/5/8 作将
                let r = enumeratePair(&c, hun - 2, needMelds, pairWild, true, false, true,
                                      melds, pureSuit, mixedSuit, honorOnly, ctx)
                best = better(best, r.candidate)
                anyShape = anyShape || r.anyShape
            }
        }

        if let b = best {
            return finish(b, ctx)
        }
        return anyShape
            ? WinInfo.noWin("小胡必须以 2/5/8 做将")
            : WinInfo.noWin("未满足胡牌牌型")
    }

    // MARK: - 牌型拆解

    /// 一副面子：顺子记录起点牌码，刻子记录牌码
    struct SetUnit {
        let type: Int
        let code: Int
        let hunUsed: Int
    }

    /// 顺子信息：{花色, 起点点数, 用了几张混牌}
    struct SeqInfo {
        let suit: Int
        let start: Int
        let hun: Int
    }

    /// 一种拆法算出来的牌型与分数
    final class Candidate {
        var points = FanScore.base
        var types: [String] = []
        /// 是否命中了结构牌型（屁胡以外），命中后不再受 258 将约束
        var structural = false
        var pair258 = false
        var flowerPair = false
        var sevenPairs = false
        var luxurySeven = false
        var superLuxurySeven = false
    }

    /// 记一张结构牌型：写进结果并加分。命中了结构牌型就不再受 258 将约束
    private static func addStructural(_ cand: Candidate, _ fan: FanScore.Fan) {
        cand.types.append("\(fan)")
        cand.points += fan.score
        cand.structural = true
    }

    /// 记一个番型：只写名字加分，不改「结构牌型」标志（豪华七对、四暗刻这类跟着别的牌型一起出的）
    private static func addFan(_ cand: Candidate, _ fan: FanScore.Fan) {
        cand.types.append("\(fan)")
        cand.points += fan.score
    }

    /// 枚举「把哪两张当将」的所有拆法。
    ///
    /// 返回值里的 flag 表示「至少存在一种能拆成面子的情形」（还没过 258 将关卡），
    /// 用来区分「牌型根本不成」和「成了但将牌不合规矩」——这两种给玩家的提示不一样。
    private static func enumeratePair(_ c: inout [Int], _ hun: Int, _ needed: Int, _ pairCode: Int,
                                      _ pair258: Bool, _ flowerPair: Bool, _ hunPair: Bool,
                                      _ melds: [Meld], _ pureSuit: Bool, _ mixedSuit: Bool,
                                      _ honorOnly: Bool, _ ctx: WinContext) -> (candidate: Candidate?, anyShape: Bool) {
        var bestCand: Candidate? = nil
        var anyShape = false
        var acc: [SetUnit] = []
        acc.reserveCapacity(4)
        enumerateSets(&c, hun, needed, 0, &acc) { sets in
            anyShape = true
            let cand = buildCandidate(sets, melds, pairCode, pair258, flowerPair, hunPair,
                                      pureSuit, mixedSuit, honorOnly)
            if !allowed258(cand, ctx) {
                return
            }
            if bestCand == nil || cand.points > bestCand!.points {
                bestCand = cand
            }
        }
        return (bestCand, anyShape)
    }

    /// 把剩余牌全部拆成 needed 副面子（混牌可补位），每拆出一种就回调一次
    private static func enumerateSets(_ c: inout [Int], _ hun: Int, _ needed: Int, _ start: Int,
                                      _ acc: inout [SetUnit], _ sink: ([SetUnit]) -> Void) {
        if needed == 0 {
            if hun != 0 { return }
            for i in start..<Tile.kindCount where c[i] > 0 { return }
            sink(Array(acc))
            return
        }
        var cursor = start
        while cursor < Tile.kindCount && c[cursor] == 0 {
            cursor += 1
        }
        if cursor >= Tile.kindCount {
            // 只剩混牌：每副当万能刻子补上
            if hun >= needed * 3 {
                for _ in 0..<needed {
                    acc.append(SetUnit(type: setTriplet, code: pairWild, hunUsed: 3))
                }
                sink(Array(acc))
                for _ in 0..<needed {
                    acc.removeLast()
                }
            }
            return
        }
        // 三张混牌也能单独凑成一坎（混符 +10）：即使手里还有普通牌，也允许这么拆
        if hun >= 3 {
            acc.append(SetUnit(type: setTriplet, code: pairWild, hunUsed: 3))
            enumerateSets(&c, hun - 3, needed - 1, cursor, &acc, sink)
            acc.removeLast()
        }
        // 刻子
        let use = min(3, c[cursor])
        let need = 3 - use
        if need <= hun {
            c[cursor] -= use
            acc.append(SetUnit(type: setTriplet, code: cursor, hunUsed: need))
            enumerateSets(&c, hun - need, needed - 1, cursor, &acc, sink)
            acc.removeLast()
            c[cursor] += use
        }
        // 顺子：i 可以当顺子里的任意一张（缺的位置用混牌补）
        if cursor < 27 {
            let suitStart = (cursor / 9) * 9
            for back in 0...2 {
                let base = cursor - back
                if base < suitStart || base % 9 > 6 { continue }
                let useA = c[base] > 0 ? 1 : 0
                let useB = c[base + 1] > 0 ? 1 : 0
                let useC = c[base + 2] > 0 ? 1 : 0
                let hunUse = 3 - useA - useB - useC
                if hunUse > hun { continue }
                c[base] -= useA
                c[base + 1] -= useB
                c[base + 2] -= useC
                acc.append(SetUnit(type: setSeq, code: base, hunUsed: hunUse))
                enumerateSets(&c, hun - hunUse, needed - 1, base, &acc, sink)
                acc.removeLast()
                c[base] += useA
                c[base + 1] += useB
                c[base + 2] += useC
            }
        }
    }

    /// 按一种拆法计算命中的牌型（不含天胡 / 地胡 / 手把一等全局项）
    private static func buildCandidate(_ handSets: [SetUnit], _ melds: [Meld], _ pairCode: Int,
                                       _ pair258: Bool, _ flowerPair: Bool, _ hunPair: Bool,
                                       _ pureSuit: Bool, _ mixedSuit: Bool,
                                       _ honorOnly: Bool) -> Candidate {
        let cand = Candidate()
        cand.pair258 = pair258
        cand.flowerPair = flowerPair

        var allSets = handSets
        var hasNiu = false
        for m in melds {
            if m.isNiu {
                hasNiu = true
            } else if m.type == .chi {
                if let u = chiUnit(m) {
                    allSets.append(u)
                }
            } else if m.isTripletLike {
                allSets.append(SetUnit(type: setTriplet, code: m.code, hunUsed: 0))
            }
        }

        // 混将：**必须两张都是混牌**当将（pairCode == pairWild）。
        // 一张混配一张普通牌做将不算混将——那种就是普通 258 将，不该额外加分。
        if pairCode == pairWild && !flowerPair {
            addStructural(cand, FanScore.hunJiang)
        }
        // 混符：三张混牌**自己凑成一暗刻**才算（pairWild 的 triplet）。
        // 混牌拿去补顺子、补普通刻子的缺口不算——混符就是看手里有没有一坎真混。
        var hunFu = 0
        for u in allSets where u.type == setTriplet && u.code == pairWild {
            hunFu += 1
        }
        for _ in 0..<hunFu {
            addStructural(cand, FanScore.hunFu)
        }

        var allTriplets = !hasNiu
        for u in allSets where u.type != setTriplet {
            allTriplets = false
            break
        }
        if allTriplets {
            addStructural(cand, FanScore.duiDuiHu)
        }

        // 幺九对倒：全部由 1、9、字牌的刻子组成（将牌也得是幺九字牌）
        if allTriplets && allTerminalHonor(allSets, pairCode, flowerPair) {
            addStructural(cand, FanScore.yaoJiuDuiDao)
        }

        // 暗刻：手里自己凑成的刻子 + 暗杠；碰和明杠（直杠、续杠）都是亮出来的，不算暗刻
        var anKe = 0
        for u in handSets where u.type == setTriplet {
            anKe += 1
        }
        for m in melds where m.type == .anGang {
            anKe += 1
        }
        // 面子最多 4 副，暗刻数封顶 4。四暗刻与三暗刻**同时计**（产品 2026-12-03 拍板：
        // 「四个暗刻」本身就是四个刻子，同时还构成对对胡，所以四暗刻这一手是
        // 底分 2 + 对对胡 5 + 三暗刻 5 + 四暗刻 10 = 22，不是 17；见 RULES.md 第 4 节）
        anKe = min(4, anKe)
        if anKe >= 4 {
            addStructural(cand, FanScore.sanAnKe)
            addFan(cand, FanScore.siAnKe)
        } else if anKe == 3 {
            addStructural(cand, FanScore.sanAnKe)
        }

        // 三元 / 四喜
        var dragon = 0
        var wind = 0
        for u in allSets where u.type == setTriplet {
            if u.code >= 31 && u.code <= 33 {
                dragon += 1
            } else if u.code >= 27 && u.code <= 30 {
                wind += 1
            }
        }
        let dragonPair = (pairCode >= 31 && pairCode <= 33) || pairCode == pairWild
        let windPair = (pairCode >= 27 && pairCode <= 30) || pairCode == pairWild
        if dragon >= 3 {
            addStructural(cand, FanScore.daSanYuan)
        } else if dragon == 2 && dragonPair {
            addStructural(cand, FanScore.xiaoSanYuan)
        }
        if wind >= 4 {
            addStructural(cand, FanScore.daSiXi)
        } else if wind == 3 && windPair {
            addStructural(cand, FanScore.xiaoSiXi)
        }

        // 龙：同一门花色的 1-9 各一张（拆开就是 123 + 456 + 789）。
        // 三副顺子用的全是真的牌叫青龙；有混牌补位叫混龙；
        // 跨花色拼出来的 123 / 456 / 789 不是龙，别拿几门花色凑数。
        let seqs = sequences(allSets)
        var qingLong = false
        var hunLong = false
        for a in seqs where a.start == 1 {
            for b in seqs where b.start == 4 {
                for d in seqs where d.start == 7 {
                    if a.suit != b.suit || b.suit != d.suit { continue }
                    if a.hun + b.hun + d.hun == 0 {
                        qingLong = true
                    } else {
                        hunLong = true
                    }
                }
            }
        }
        if qingLong {
            addStructural(cand, FanScore.qingLong)
        } else if hunLong {
            addStructural(cand, FanScore.hunLong)
        }

        // 凤：三色同顺（同点数、万条筒各一副）
        var qingFeng = false
        var hunFeng = false
        for rank in 1...7 {
            var usedHun = [-1, -1, -1]
            for s in seqs where s.start == rank && s.suit >= 0 && s.suit <= 2 {
                if usedHun[s.suit] < 0 || s.hun < usedHun[s.suit] {
                    usedHun[s.suit] = s.hun
                }
            }
            if usedHun[0] >= 0 && usedHun[1] >= 0 && usedHun[2] >= 0 {
                if usedHun[0] == 0 && usedHun[1] == 0 && usedHun[2] == 0 {
                    qingFeng = true
                } else {
                    hunFeng = true
                }
            }
        }
        if qingFeng {
            addStructural(cand, FanScore.qingFeng)
        } else if hunFeng {
            addStructural(cand, FanScore.hunFeng)
        }

        addSuitType(cand, pureSuit, mixedSuit, honorOnly)
        return cand
    }

    /// 顺子列表：{花色, 起点点数, 用了几张混牌}
    private static func sequences(_ allSets: [SetUnit]) -> [SeqInfo] {
        var seqs: [SeqInfo] = []
        seqs.reserveCapacity(4)
        for u in allSets where u.type == setSeq {
            seqs.append(SeqInfo(suit: u.code / 9, start: u.code % 9 + 1, hun: u.hunUsed))
        }
        return seqs
    }

    /// 把「吃」的副露转成一副顺子
    private static func chiUnit(_ m: Meld) -> SetUnit? {
        var minCode = Int.max
        for t in m.tiles {
            let code = t.code
            if !Tile.isNumber(code) { return nil }
            if code < minCode { minCode = code }
        }
        if minCode == Int.max || minCode % 9 > 6 { return nil }
        return SetUnit(type: setSeq, code: minCode, hunUsed: 0)
    }

    /// 是否全部由幺九 / 字牌的刻子组成（-1 表示全混补的刻子，可当任意幺九）
    private static func allTerminalHonor(_ allSets: [SetUnit], _ pairCode: Int,
                                         _ flowerPair: Bool) -> Bool {
        if flowerPair { return false }
        for u in allSets {
            if u.type != setTriplet { return false }
            if u.code >= 0 && !Tile.isTerminalOrHonor(u.code) { return false }
        }
        return pairCode == pairWild || (pairCode >= 0 && Tile.isTerminalOrHonor(pairCode))
    }

    /// 按花色给牌型加分：字一色 10 分、清一色 10 分、混一色 5 分，三者互斥，只记最高的那个
    private static func addSuitType(_ cand: Candidate, _ pureSuit: Bool, _ mixedSuit: Bool,
                                    _ honorOnly: Bool) {
        if honorOnly {
            addStructural(cand, FanScore.ziYiSe)
        } else if pureSuit {
            addStructural(cand, FanScore.qingYiSe)
        } else if mixedSuit {
            addStructural(cand, FanScore.hunYiSe)
        }
    }

    /// 天胡 / 地胡：与牌型无关的胡法，任何牌型都能叠加
    private static func addGlobalTypes(_ cand: Candidate, _ ctx: WinContext) {
        if ctx.tianHu {
            addStructural(cand, FanScore.tianHu)
        }
        if ctx.diHu {
            addStructural(cand, FanScore.diHu)
        }
    }

    /// 手把一 / 杠上开花 / 海底捞 / 抢杠胡：各加 5 分（不再翻倍）
    private static func addBonuses(_ cand: Candidate, _ ctx: WinContext) {
        if ctx.shouBaYi {
            addFan(cand, FanScore.shouBaYi)
        }
        if ctx.gangShangHua {
            addFan(cand, FanScore.gangShangKaiHua)
        }
        if ctx.haiDiLao {
            addFan(cand, FanScore.haiDiLao)
        }
        if ctx.qiangGangHu {
            addFan(cand, FanScore.qiangGangHu)
        }
    }

    /// 258 将关卡：只有小胡才要求 2/5/8 做将。
    ///
    /// 命中结构牌型、花牌作将、混牌作将，以及天胡 / 地胡都不受约束。
    /// 手里有混牌时也直接放行：混牌能补顺子 / 刻子的缺张，再拿 258 卡将就会出现
    /// 「一对普通将 + 混牌补嵌张」明明成牌却胡不了的情况（有混不卡将）。
    private static func allowed258(_ cand: Candidate, _ ctx: WinContext) -> Bool {
        let st = ctx.settings
        if !st.require258 { return true }
        if ctx.hunCount > 0 { return true }
        return cand.structural || cand.pair258 || cand.flowerPair || ctx.tianHu || ctx.diHu
    }

    /// 两种拆法取分高的那个；分一样时保留先算出来的（先算的是枚举手牌的自然顺序）
    private static func better(_ a: Candidate?, _ b: Candidate?) -> Candidate? {
        guard let a = a else { return b }
        guard let b = b else { return a }
        return b.points > a.points ? b : a
    }

    /// 收尾：叠加天胡 / 地胡与手把一等全局加分，乘倍数，打包成 WinInfo。
    /// 一个牌型都没命中就是屁胡（已经含在底分里），这里只补个名字给前端显示。
    private static func finish(_ cand: Candidate, _ ctx: WinContext) -> WinInfo {
        addGlobalTypes(cand, ctx)
        addBonuses(cand, ctx)
        if cand.types.isEmpty {
            cand.types.append(FanScore.piHu.name)
        }
        let info = WinInfo()
        info.win = true
        info.selfDraw = ctx.selfDraw
        info.pair258 = cand.pair258
        info.flowerPair = cand.flowerPair
        info.sevenPairs = cand.sevenPairs
        info.luxurySeven = cand.luxurySeven
        info.superLuxurySeven = cand.superLuxurySeven
        info.types = cand.types
        applyMultipliers(info, ctx)
        info.base = cand.points
        info.score = cand.points * info.multiplier
        return info
    }

    /// 倍数（扣听 / 荒庄翻倍），每命中一项 ×2
    private static func applyMultipliers(_ info: WinInfo, _ ctx: WinContext) {
        if ctx.kouTingHu {
            info.addMultiplier("扣听")
        }
        if ctx.huangZhuangDouble {
            info.addMultiplier("荒庄翻倍")
        }
    }

    // MARK: - 特殊牌型

    /// 判十三幺（青岛麻将里的七星不靠类牌型）
    private static func isThirteenOrphans(_ c: [Int], _ hun: Int, _ flowers: Int) -> Bool {
        if flowers > 0 { return false }
        var orphan = [Bool](repeating: false, count: Tile.kindCount)
        for code in orphans {
            orphan[code] = true
        }
        for i in 0..<Tile.kindCount where c[i] > 0 && !orphan[i] {
            return false
        }
        var present = 0
        var extra = 0
        for code in orphans {
            if c[code] > 0 { present += 1 }
            extra += max(0, c[code] - 1)
        }
        let missing = 13 - present
        if hun < missing { return false }
        return extra + (hun - missing) == 1
    }

    /// 十三不靠：14 张全部不同，同花色任意两张点数差 ≥3（中间至少隔两张），字牌不参与相邻判断。
    /// 混牌是万能牌，可以顶任意一张还没出现的牌来补位，但补完之后整手牌仍得满足
    /// 「全不同 + 同花色隔两张」——不能因为手里有混牌就把这条规则扔了。
    private static func isThirteenUnrelated(_ c: [Int], _ hun: Int, _ flowers: Int) -> Bool {
        if flowers > 0 { return false }
        var real = 0
        for i in 0..<Tile.kindCount {
            if c[i] > 1 { return false }
            real += c[i]
        }
        if real + hun != 14 { return false }
        for suit in 0..<3 {
            var last = -100
            for i in 0..<9 where c[suit * 9 + i] > 0 {
                if i - last < 3 { return false }
                last = i
            }
        }
        // 混牌能补的位置：数牌每门最多还能塞几张（跟真牌至少隔两张），字牌一个坑一张
        var room = 0
        for suit in 0..<3 {
            room += maxFillInSuit(c, suit * 9)
        }
        var honorUsed = 0
        for i in 27..<Tile.kindCount where c[i] > 0 {
            honorUsed += 1
        }
        room += 7 - honorUsed
        return room >= hun
    }

    /// 一门花色里还能补几张混牌：跟已有的真牌至少隔两张，补出来的牌彼此也要隔两张。
    /// 从左往右贪心取，间隔 ≥3 的集合里这样取到的一定是最多的。
    private static func maxFillInSuit(_ c: [Int], _ base: Int) -> Int {
        var count = 0
        var last = -3
        for i in 0..<9 {
            if c[base + i] > 0 { continue }
            var blocked = false
            for offset in -2...2 {
                let rr = i + offset
                if rr >= 0 && rr < 9 && c[base + rr] > 0 {
                    blocked = true
                    break
                }
            }
            if blocked || i - last < 3 { continue }
            count += 1
            last = i
        }
        return count
    }

    // MARK: - 听牌

    /// 听牌列表（严格遵守当前规则，含 258 将等）。flowers 为手持花牌数（0 或 2）
    static func tingTiles(_ counts: inout [Int], _ flowers: Int, _ melds: [Meld], _ hun: Int,
                          _ settings: GameSettings) -> [Int] {
        var result: [Int] = []
        for code in 0..<Tile.kindCount {
            if counts[code] >= 4 { continue }
            // 混牌也要算进听口：混牌是万能牌，摸到它等于补上缺的那张。
            // 以前这里把混牌跳过（当成「不可能摸到」），结果听牌张数少算，
            // 而且只在摸混时才能成的手牌会被判成「没听」，扣听都点不了。
            counts[code] += 1
            let info = evaluate(buildContext(counts, flowers, hun, melds, settings, true))
            counts[code] -= 1
            if info.win { result.append(code) }
        }
        return result
    }

    /// 造一个判定上下文：把计数数组摊成牌列表，混牌按 hun 单独摘出来
    static func buildContext(_ counts: [Int], _ flowers: Int, _ hun: Int, _ melds: [Meld],
                             _ settings: GameSettings, _ selfDraw: Bool) -> WinContext {
        let ctx = WinContext()
        ctx.settings = settings
        ctx.melds = melds
        ctx.selfDraw = selfDraw
        let hunCode = settings.hunCode
        for tileIndex in 0..<Tile.kindCount {
            let copies = counts[tileIndex]
            if copies > 0 {
                for _ in 0..<copies {
                    if settings.hunEnabled && tileIndex == hunCode {
                        ctx.hunCount += 1
                    } else {
                        ctx.counts[tileIndex] += 1
                    }
                }
            }
        }
        ctx.flowerCount = flowers
        return ctx
    }
}
