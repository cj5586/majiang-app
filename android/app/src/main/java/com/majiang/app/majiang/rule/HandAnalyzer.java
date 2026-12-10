package com.majiang.app.majiang.rule;

import com.majiang.app.majiang.entity.MeldType;

import java.util.ArrayList;
import java.util.List;

/**
 * 胡牌判定 + 计分（青岛麻将，规则见 README）。
 * <p>
 * 计分口径：所有胡牌先记屁胡底分 2 分，命中的牌型再各自加分（可叠加），
 * 最后乘上扣听 / 荒庄翻倍的倍数；自摸与庄家翻倍在结算层处理。
 *
 * @author PC
 */
public final class HandAnalyzer {

    private static final int[] ORPHANS = Tile.THIRTEEN_ORPHANS_KINDS;

    /** 四混满贯：手里 4 张混牌 */
    private static final int FOUR_HUN = 4;

    /** 面子类型：顺子 / 刻子 */
    private static final int SET_SEQ = 0;
    private static final int SET_TRIPLET = 1;

    /** 特殊将牌编码：花牌作将 / 两张混牌作将 */
    private static final int PAIR_FLOWER = -2;
    private static final int PAIR_WILD = -1;

    /** 工具类，禁止实例化。 */
    private HandAnalyzer() {
    }

    /**
     * 判定能不能胡，并按规则算分。
     *
     * <p>先查张数与花牌，再过平度 8 张；然后把剩余牌拆成若干副面子 + 一对将，
     * 每种拆法算一遍命中的牌型，取分最高的一种作为结果。
     *
     * @param ctx 判定上下文（手牌计数、花牌、混牌、副露、规则开关）
     * @return 胡牌结果；不能胡时 {@code win=false} 并带原因
     */
    public static WinInfo evaluate(WinContext ctx) {
        int hun = ctx.getHunCount();
        // 四混满贯：手里攥着四张混牌当场胡，张数不够也胡，不看平度8、不管花牌扭没扭。
        // 但牌面同时能拆成正经牌型时，四混满贯的 20 分要与该牌型叠加计分
        // （口径来源：2026-12-02 用户确认「四混满贯允许与其他番型叠加」）。
        if (hun >= FOUR_HUN) {
            WinInfo shape = evaluateShapes(ctx);
            if (shape.isWin()) {
                shape.addType(FanScore.SI_HUN_MAN_GUAN.toString());
                shape.setBase(shape.getBase() + FanScore.SI_HUN_MAN_GUAN.score());
                shape.setScore(shape.getBase() * shape.getMultiplier());
                return shape;
            }
            // 牌型不成立（张数不够 / 拆不上面子）：仍是四混满贯单独 20 分当场胡
            Candidate cand = new Candidate();
            addStructural(cand, FanScore.SI_HUN_MAN_GUAN);
            return finish(cand, ctx);
        }
        return evaluateShapes(ctx);
    }

    /**
     * 纯牌型判定与计分（不含四混满贯的叠加与兜底），由 {@link #evaluate(WinContext)} 调用。
     *
     * @param ctx 判定上下文
     * @return 胡牌结果；不能胡时 {@code win=false} 并带原因
     */
    private static WinInfo evaluateShapes(WinContext ctx) {
        GameSettings st = ctx.getSettings() == null ? new GameSettings() : ctx.getSettings();
        int hun = ctx.getHunCount();
        int meldCount = ctx.getMelds().size();
        int needMelds = 4 - meldCount;
        // 花牌不计入手牌张数：普通牌 14-3n 张；若两张花牌作将，则普通牌 12-3n 张
        int normalCount = 0;
        for (int tileCount : ctx.getCounts()) {
            normalCount += tileCount;
        }
        normalCount += hun;
        if (ctx.getFlowerCount() == 0) {
            if (normalCount != 14 - 3 * meldCount) {
                return WinInfo.noWin("手牌张数不正确：" + normalCount);
            }
        } else if (ctx.getFlowerCount() == 2) {
            if (normalCount != 12 - 3 * meldCount) {
                return WinInfo.noWin("手牌张数不正确：" + normalCount);
            }
        } else {
            return WinInfo.noWin("花牌需要先扭花才能胡");
        }
        // 混牌在接炮时照样当万能牌用，不再限制"有混只能自摸"
        // 手把一：4 副露，手里就剩两张混牌——两张混作将，直接能胡（混将 +5）
        if (meldCount == 4 && ctx.getFlowerCount() == 0 && normalCount == 2 && hun == 2) {
            Candidate cand = new Candidate();
            addStructural(cand, FanScore.HUN_JIANG);
            return finish(cand, ctx);
        }

        // 花色统计（不含混牌：混是万能牌，它的「真实身份」不该破坏清一色 / 混一色）
        int[] all = ctx.getCounts().clone();
        for (Meld meld : ctx.getMelds()) {
            for (TileItem tileitem : meld.getTiles()) {
                if (!Tile.isFlower(tileitem.getCode())) {
                    all[tileitem.getCode()]++;
                }
            }
        }
        int[] suitCount = new int[3];
        boolean hasHonor = false;
        for (int index = 0; index < Tile.KIND_COUNT; index++) {
            if (all[index] == 0) {
                continue;
            }
            if (index < 27) {
                suitCount[index / 9] += all[index];
            } else {
                hasHonor = true;
            }
        }
        int usedSuit = 0;
        int maxSuitCount = 0;
        for (int index2 = 0; index2 < 3; index2++) {
            if (suitCount[index2] > 0) {
                usedSuit++;
            }
            maxSuitCount = Math.max(maxSuitCount, suitCount[index2]);
        }
        boolean honorOnly = usedSuit == 0 && hasHonor;
        boolean pureSuit = usedSuit == 1 && !hasHonor;
        boolean mixedSuit = usedSuit == 1 && hasHonor;
        // 混牌可以当任意花色，算「平度8张」时补到最多的那门花色的张数上
        maxSuitCount += hun;
        if (st.isPingDu8() && maxSuitCount < 8) {
            return WinInfo.noWin("平度8张：需要有一门花色达到 8 张");
        }

        int[] items = ctx.getCounts().clone();

        // 特殊牌型（必须门清）
        boolean sevenPairs = false;
        boolean luxurySeven = false;
        boolean superLuxurySeven = false;
        boolean thirteenOrphans = false;
        boolean thirteenUnrelated = false;
        if (meldCount == 0 && ctx.getFlowerCount() == 0) {
            int pairs = 0;
            int singles = 0;
            int kongs = 0;
            for (int index3 = 0; index3 < Tile.KIND_COUNT; index3++) {
                pairs += items[index3] / 2;
                if (items[index3] % 2 == 1) {
                    singles++;
                }
                if (items[index3] == 4) {
                    kongs++;
                }
            }
            int hunLeft = hun;
            int useHun = Math.min(singles, hunLeft);
            pairs += useHun;
            singles -= useHun;
            hunLeft -= useHun;
            pairs += hunLeft / 2;
            if (pairs >= 7 && singles == 0 && hunLeft % 2 == 0) {
                sevenPairs = true;
                luxurySeven = kongs >= 1;
                superLuxurySeven = kongs >= 2;
            }
            thirteenOrphans = isThirteenOrphans(items, hun, ctx.getFlowerCount());
            thirteenUnrelated = isThirteenUnrelated(items, hun, ctx.getFlowerCount());
        }

        Candidate best = null;
        // 七对 / 十三幺 / 十三不靠：与普通型互斥，只取其中一种计分
        if (sevenPairs) {
            Candidate cand = new Candidate();
            cand.sevenPairs = true;
            cand.luxurySeven = luxurySeven;
            cand.superLuxurySeven = superLuxurySeven;
            addStructural(cand, FanScore.QI_DUI);
            if (luxurySeven) {
                addFan(cand, FanScore.HAO_HUA_QI_DUI);
            }
            if (superLuxurySeven) {
                addFan(cand, FanScore.CHAO_JI_HAO_HUA_QI_DUI);
            }
            addSuitType(cand, pureSuit, mixedSuit, honorOnly);
            best = better(best, cand);
        }
        if (thirteenOrphans) {
            Candidate cand = new Candidate();
            addStructural(cand, FanScore.SHI_SAN_YAO);
            best = better(best, cand);
        }
        if (thirteenUnrelated) {
            Candidate cand = new Candidate();
            addStructural(cand, FanScore.SHI_SAN_BU_KAO);
            best = better(best, cand);
        }

        // 普通型：枚举所有将牌与面子拆法，取总分最高的一种
        List<Meld> melds = ctx.getMelds();
        boolean[] anyShape = {false};
        if (ctx.getFlowerCount() == 2) {
            // 两张花牌作将（不参与顺子 / 刻子）
            best = better(best, enumeratePair(items, hun, needMelds, PAIR_FLOWER, false, true, false,
                    melds, pureSuit, mixedSuit, honorOnly, ctx, anyShape));
        } else {
            for (int index4 = 0; index4 < Tile.KIND_COUNT; index4++) {
                if (items[index4] >= 2) {
                    items[index4] -= 2;
                    best = better(best, enumeratePair(items, hun, needMelds, index4, Tile.is258(index4), false, false,
                            melds, pureSuit, mixedSuit, honorOnly, ctx, anyShape));
                    items[index4] += 2;
                }
                if (items[index4] >= 1 && hun >= 1) {
                    // 混牌是万能牌，配一张普通牌作将时不能再按 258 卡：
                    // 手把一最后只剩一张混，摸到非 2/5/8 的牌也应该能胡
                    items[index4] -= 1;
                    best = better(best, enumeratePair(items, hun - 1, needMelds, index4, true, false, true,
                            melds, pureSuit, mixedSuit, honorOnly, ctx, anyShape));
                    items[index4] += 1;
                }
            }
            if (hun >= 2) {
                // 两张混牌可当任意 2/5/8 作将
                best = better(best, enumeratePair(items, hun - 2, needMelds, PAIR_WILD, true, false, true,
                        melds, pureSuit, mixedSuit, honorOnly, ctx, anyShape));
            }
        }

        if (best == null) {
            return anyShape[0]
                    ? WinInfo.noWin("小胡必须以 2/5/8 做将")
                    : WinInfo.noWin("未满足胡牌牌型");
        }
        return finish(best, ctx);
    }

    /* ------------------------------------------------------------------ */
    /* 牌型拆解                                                             */
    /* ------------------------------------------------------------------ */

    /** 一副面子：顺子记录起点牌码，刻子记录牌码 */
    private static final class SetUnit {
        final int type;
        final int code;
        final int hunUsed;

        SetUnit(int type, int code, int hunUsed) {
            this.type = type;
            this.code = code;
            this.hunUsed = hunUsed;
        }
    }

    /** 记一张结构牌型：写进结果并加分。命中了结构牌型就不再受 258 将约束 */
    private static void addStructural(Candidate cand, FanScore.Fan fan) {
        cand.types.add(fan.toString());
        cand.points += fan.score();
        cand.structural = true;
    }

    /** 记一个番型：只写名字加分，不改「结构牌型」标志（豪华七对、四暗刻这类跟着别的牌型一起出的） */
    private static void addFan(Candidate cand, FanScore.Fan fan) {
        cand.types.add(fan.toString());
        cand.points += fan.score();
    }

    /** 一种拆法算出来的牌型与分数 */
    private static final class Candidate {
        int points = FanScore.BASE;
        final List<String> types = new ArrayList<>();
        /** 是否命中了结构牌型（屁胡以外），命中后不再受 258 将约束 */
        boolean structural;
        boolean pair258;
        boolean flowerPair;
        boolean sevenPairs;
        boolean luxurySeven;
        boolean superLuxurySeven;
    }

    private interface ShapeSink {
        void accept(List<SetUnit> sets);
    }

    /**
     * 枚举「把哪两张当将」的所有拆法。
     *
     * @param c        牌计数
     * @param hun      混牌张数
     * @param needed   还需要凑几副面子
     * @param pairCode 指定用哪个牌点做将，-1 表示任意
     * @param pair2    是否允许再来一对
     * @return 拆牌结果，凑不成返回 null
     */
    private static Candidate enumeratePair(int[] counts, int hun, int needed, int pairCode, boolean pair258,
                                           boolean flowerPair, boolean hunPair, List<Meld> melds,
                                           boolean pureSuit, boolean mixedSuit, boolean honorOnly,
                                           WinContext ctx, boolean[] anyShape) {
        Candidate[] best = {null};
        enumerateSets(counts, hun, needed, 0, new ArrayList<>(4), sets -> {
            anyShape[0] = true;
            Candidate cand = buildCandidate(sets, melds, pairCode, pair258, flowerPair, hunPair,
                    pureSuit, mixedSuit, honorOnly);
            if (!allowed258(cand, ctx)) {
                return;
            }
            if (best[0] == null || cand.points > best[0].points) {
                best[0] = cand;
            }
        });
        return best[0];
    }

    /** 把剩余牌全部拆成 needed 副面子（混牌可补位），每拆出一种就回调一次 */
    private static void enumerateSets(int[] counts, int hun, int needed, int start,
                                      List<SetUnit> acc, ShapeSink sink) {
        if (needed == 0) {
            if (hun != 0) {
                return;
            }
            for (int index5 = start; index5 < Tile.KIND_COUNT; index5++) {
                if (counts[index5] > 0) {
                    return;
                }
            }
            sink.accept(new ArrayList<>(acc));
            return;
        }
        int cursorIndex = start;
        while (cursorIndex < Tile.KIND_COUNT && counts[cursorIndex] == 0) {
            cursorIndex++;
        }
        if (cursorIndex >= Tile.KIND_COUNT) {
            // 只剩混牌：每副当万能刻子补上
            if (hun >= needed * 3) {
                for (int index6 = 0; index6 < needed; index6++) {
                    acc.add(new SetUnit(SET_TRIPLET, PAIR_WILD, 3));
                }
                sink.accept(new ArrayList<>(acc));
                for (int index7 = 0; index7 < needed; index7++) {
                    acc.remove(acc.size() - 1);
                }
            }
            return;
        }
        // 三张混牌也能单独凑成一坎（混符 +10）：即使手里还有普通牌，也允许这么拆
        if (hun >= 3) {
            acc.add(new SetUnit(SET_TRIPLET, PAIR_WILD, 3));
            enumerateSets(counts, hun - 3, needed - 1, cursorIndex, acc, sink);
            acc.remove(acc.size() - 1);
        }
        // 刻子
        int use = Math.min(3, counts[cursorIndex]);
        int need = 3 - use;
        if (need <= hun) {
            counts[cursorIndex] -= use;
            acc.add(new SetUnit(SET_TRIPLET, cursorIndex, need));
            enumerateSets(counts, hun - need, needed - 1, cursorIndex, acc, sink);
            acc.remove(acc.size() - 1);
            counts[cursorIndex] += use;
        }
        // 顺子：i 可以当顺子里的任意一张（缺的位置用混牌补）
        if (cursorIndex < 27) {
            int suitStart = (cursorIndex / 9) * 9;
            for (int index8 = 0; index8 <= 2; index8++) {
                int base = cursorIndex - index8;
                if (base < suitStart || base % 9 > 6) {
                    continue;
                }
                int useA = counts[base] > 0 ? 1 : 0;
                int useB = counts[base + 1] > 0 ? 1 : 0;
                int useC = counts[base + 2] > 0 ? 1 : 0;
                int hunUse = 3 - useA - useB - useC;
                if (hunUse > hun) {
                    continue;
                }
                counts[base] -= useA;
                counts[base + 1] -= useB;
                counts[base + 2] -= useC;
                acc.add(new SetUnit(SET_SEQ, base, hunUse));
                enumerateSets(counts, hun - hunUse, needed - 1, base, acc, sink);
                acc.remove(acc.size() - 1);
                counts[base] += useA;
                counts[base + 1] += useB;
                counts[base + 2] += useC;
            }
        }
    }

    /** 按一种拆法计算命中的牌型（不含天胡 / 地胡 / 手把一等全局项） */
    private static Candidate buildCandidate(List<SetUnit> handSets, List<Meld> melds, int pairCode,
                                            boolean pair258, boolean flowerPair, boolean hunPair,
                                            boolean pureSuit, boolean mixedSuit, boolean honorOnly) {
        Candidate cand = new Candidate();
        cand.pair258 = pair258;
        cand.flowerPair = flowerPair;

        List<SetUnit> allSets = new ArrayList<>(handSets);
        boolean hasNiu = false;
        for (Meld meld : melds) {
            if (meld.isNiu()) {
                hasNiu = true;
            } else if (meld.getType() == MeldType.CHI) {
                SetUnit setUnit = chiUnit(meld);
                if (setUnit != null) {
                    allSets.add(setUnit);
                }
            } else if (meld.isTripletLike()) {
                allSets.add(new SetUnit(SET_TRIPLET, meld.code(), 0));
            }
        }

        // 混将：**必须两张都是混牌**当将（pairCode==PAIR_WILD）。
        // 一张混配一张普通牌做将不算混将——那种就是普通 258 将，不该额外加分。
        if (pairCode == PAIR_WILD && !flowerPair) {
            addStructural(cand, FanScore.HUN_JIANG);
        }
        // 混符：三张混牌**自己凑成一暗刻**才算（PAIR_WILD 的 triplet）。
        // 混牌拿去补顺子、补普通刻子的缺口不算——混符就是看手里有没有一坎真混。
        int hunFu = 0;
        for (SetUnit setUnit : allSets) {
            if (setUnit.type == SET_TRIPLET && setUnit.code == PAIR_WILD) {
                hunFu++;
            }
        }
        for (int count2 = 0; count2 < hunFu; count2++) {
            addStructural(cand, FanScore.HUN_FU);
        }

        boolean allTriplets = !hasNiu;
        for (SetUnit setUnit : allSets) {
            if (setUnit.type != SET_TRIPLET) {
                allTriplets = false;
                break;
            }
        }
        if (allTriplets) {
            addStructural(cand, FanScore.DUI_DUI_HU);
        }

        // 幺九对倒：全部由 1、9、字牌的刻子组成（将牌也得是幺九字牌）
        if (allTriplets && allTerminalHonor(allSets, pairCode, flowerPair)) {
            addStructural(cand, FanScore.YAO_JIU_DUI_DAO);
        }

        // 暗刻：手里自己凑成的刻子 + 暗杠；碰和明杠（直杠、续杠）都是亮出来的，不算暗刻
        int anKe = 0;
        for (SetUnit setUnit : handSets) {
            if (setUnit.type == SET_TRIPLET) {
                anKe++;
            }
        }
        for (Meld meld : melds) {
            if (meld.getType() == MeldType.AN_GANG) {
                anKe++;
            }
        }
        // 面子最多 4 副，暗刻数封顶 4。四暗刻与三暗刻**同时计**（产品 2026-12-03 拍板：
        // 「四个暗刻」本身就是四个刻子，同时还构成对对胡，所以四暗刻这一手是
        // 底分 2 + 对对胡 5 + 三暗刻 5 + 四暗刻 10 = 22，不是 17；见 RULES.md 第 4 节四暗刻那行）
        anKe = Math.min(4, anKe);
        if (anKe >= 4) {
            addStructural(cand, FanScore.SAN_AN_KE);
            addFan(cand, FanScore.SI_AN_KE);
        } else if (anKe == 3) {
            addStructural(cand, FanScore.SAN_AN_KE);
        }

        // 三元 / 四喜
        int dragon = 0;
        int wind = 0;
        for (SetUnit setUnit : allSets) {
            if (setUnit.type != SET_TRIPLET) {
                continue;
            }
            if (setUnit.code >= 31 && setUnit.code <= 33) {
                dragon++;
            } else if (setUnit.code >= 27 && setUnit.code <= 30) {
                wind++;
            }
        }
        boolean dragonPair = (pairCode >= 31 && pairCode <= 33) || pairCode == PAIR_WILD;
        boolean windPair = (pairCode >= 27 && pairCode <= 30) || pairCode == PAIR_WILD;
        if (dragon >= 3) {
            addStructural(cand, FanScore.DA_SAN_YUAN);
        } else if (dragon == 2 && dragonPair) {
            addStructural(cand, FanScore.XIAO_SAN_YUAN);
        }
        if (wind >= 4) {
            addStructural(cand, FanScore.DA_SI_XI);
        } else if (wind == 3 && windPair) {
            addStructural(cand, FanScore.XIAO_SI_XI);
        }

        // 龙：同一门花色的 1-9 各一张（拆开就是 123 + 456 + 789）。
        // 三副顺子用的全是真的牌叫青龙；有混牌补位叫混龙；
        // 跨花色拼出来的 123 / 456 / 789 不是龙，别拿几门花色凑数。
        List<int[]> seqs = sequences(allSets);
        boolean qingLong = false;
        boolean hunLong = false;
        for (int[] outerSequence : seqs) {
            if (outerSequence[1] != 1) {
                continue;
            }
            for (int[] middleSequence : seqs) {
                if (middleSequence[1] != 4) {
                    continue;
                }
                for (int[] innerSequence : seqs) {
                    if (innerSequence[1] != 7) {
                        continue;
                    }
                    if (outerSequence[0] != middleSequence[0] || middleSequence[0] != innerSequence[0]) {
                        continue;
                    }
                    if (outerSequence[2] + middleSequence[2] + innerSequence[2] == 0) {
                        qingLong = true;
                    } else {
                        hunLong = true;
                    }
                }
            }
        }
        if (qingLong) {
            addStructural(cand, FanScore.QING_LONG);
        } else if (hunLong) {
            addStructural(cand, FanScore.HUN_LONG);
        }

        // 凤：三色同顺（同点数、万条筒各一副）
        boolean qingFeng = false;
        boolean hunFeng = false;
        for (int rank = 1; rank <= 7; rank++) {
            int[] usedHun = {-1, -1, -1};
            for (int[] sequence : seqs) {
                if (sequence[1] != rank || sequence[0] < 0 || sequence[0] > 2) {
                    continue;
                }
                if (usedHun[sequence[0]] < 0 || sequence[2] < usedHun[sequence[0]]) {
                    usedHun[sequence[0]] = sequence[2];
                }
            }
            if (usedHun[0] >= 0 && usedHun[1] >= 0 && usedHun[2] >= 0) {
                if (usedHun[0] == 0 && usedHun[1] == 0 && usedHun[2] == 0) {
                    qingFeng = true;
                } else {
                    hunFeng = true;
                }
            }
        }
        if (qingFeng) {
            addStructural(cand, FanScore.QING_FENG);
        } else if (hunFeng) {
            addStructural(cand, FanScore.HUN_FENG);
        }

        addSuitType(cand, pureSuit, mixedSuit, honorOnly);
        return cand;
    }

    /** 顺子列表：{花色, 起点点数, 用了几张混牌} */
    private static List<int[]> sequences(List<SetUnit> allSets) {
        List<int[]> seqs = new ArrayList<>(4);
        for (SetUnit setunit : allSets) {
            if (setunit.type == SET_SEQ) {
                seqs.add(new int[]{setunit.code / 9, setunit.code % 9 + 1, setunit.hunUsed});
            }
        }
        return seqs;
    }

    /** 把「吃」的副露转成一副顺子 */
    private static SetUnit chiUnit(Meld meld) {
        int min = Integer.MAX_VALUE;
        for (TileItem tileitem : meld.getTiles()) {
            int code = tileitem.getCode();
            if (!Tile.isNumber(code)) {
                return null;
            }
            if (code < min) {
                min = code;
            }
        }
        if (min == Integer.MAX_VALUE || min % 9 > 6) {
            return null;
        }
        return new SetUnit(SET_SEQ, min, 0);
    }

    /** 是否全部由幺九 / 字牌的刻子组成（-1 表示全混补的刻子，可当任意幺九） */
    private static boolean allTerminalHonor(List<SetUnit> allSets, int pairCode, boolean flowerPair) {
        if (flowerPair) {
            return false;
        }
        for (SetUnit setunit : allSets) {
            if (setunit.type != SET_TRIPLET) {
                return false;
            }
            if (setunit.code >= 0 && !Tile.isTerminalOrHonor(setunit.code)) {
                return false;
            }
        }
        return pairCode == PAIR_WILD || (pairCode >= 0 && Tile.isTerminalOrHonor(pairCode));
    }

    /**
     * 按花色给牌型加分：字一色 10 分、清一色 10 分、混一色 5 分，三者互斥，只记最高的那个。
     *
     * @param cand      当前拆法
     * @param pureSuit  清一色
     * @param mixedSuit 混一色
     * @param honorOnly 字一色
     */
    private static void addSuitType(Candidate cand, boolean pureSuit, boolean mixedSuit, boolean honorOnly) {
        if (honorOnly) {
            addStructural(cand, FanScore.ZI_YI_SE);
        } else if (pureSuit) {
            addStructural(cand, FanScore.QING_YI_SE);
        } else if (mixedSuit) {
            addStructural(cand, FanScore.HUN_YI_SE);
        }
    }

    /** 天胡 / 地胡：与牌型无关的胡法，任何牌型都能叠加 */
    private static void addGlobalTypes(Candidate cand, WinContext ctx) {
        if (ctx.isTianHu()) {
            addStructural(cand, FanScore.TIAN_HU);
        }
        if (ctx.isDiHu()) {
            addStructural(cand, FanScore.DI_HU);
        }
    }

    /** 手把一 / 杠上开花 / 海底捞 / 抢杠胡：各加 5 分（不再翻倍） */
    private static void addBonuses(Candidate cand, WinContext ctx) {
        if (ctx.isShouBaYi()) {
            addFan(cand, FanScore.SHOU_BA_YI);
        }
        if (ctx.isGangShangHua()) {
            addFan(cand, FanScore.GANG_SHANG_KAI_HUA);
        }
        if (ctx.isHaiDiLao()) {
            addFan(cand, FanScore.HAI_DI_LAO);
        }
        if (ctx.isQiangGangHu()) {
            addFan(cand, FanScore.QIANG_GANG_HU);
        }
    }

    /**
     * 258 将关卡：只有小胡才要求 2/5/8 做将。
     *
     * <p>命中结构牌型（清一色、对对胡、七对等）、花牌作将、混牌作将，
     * 以及天胡 / 地胡都不受约束。
     *
     * <p>手里有混牌时也直接放行：混牌是万能牌，能补顺子 / 刻子的缺张，
     * 牌型已经因为混牌变宽，再拿 258 卡将就会出现「一对普通将 + 混牌补嵌张」
     * 明明成牌却胡不了的情况（有混不卡将）。
     *
     * @param cand 当前拆法
     * @param ctx  判定上下文
     * @return 允许胡返回 {@code true}
     */
    private static boolean allowed258(Candidate cand, WinContext ctx) {
        GameSettings st = ctx.getSettings();
        if (st == null || !st.isRequire258()) {
            return true;
        }
        if (ctx.getHunCount() > 0) {
            return true;
        }
        return cand.structural || cand.pair258 || cand.flowerPair
                || ctx.isTianHu() || ctx.isDiHu();
    }

    /**
     * 两种拆法取分高的那个；分一样时保留先算出来的（先算的是枚举手牌的自然顺序）。
     *
     * @param a 已有拆法，可为 null
     * @param b 新拆法，可为 null
     * @return 分高的那个；都为 null 返回 null
     */
    private static Candidate better(Candidate candidate, Candidate currentCandidate) {
        if (candidate == null) {
            return currentCandidate;
        }
        if (currentCandidate == null) {
            return candidate;
        }
        return currentCandidate.points > candidate.points ? currentCandidate : candidate;
    }

    /**
     * 收尾：叠加天胡 / 地胡与手把一等全局加分，乘倍数，打包成 {@link WinInfo}。
     * <p>
     * 一个牌型都没命中就是屁胡（已经含在底分里），这里只补个名字给前端显示。
     *
     * @param cand 选定的拆法
     * @param ctx  判定上下文
     * @return 胡牌结果
     */
    private static WinInfo finish(Candidate cand, WinContext ctx) {
        addGlobalTypes(cand, ctx);
        addBonuses(cand, ctx);
        if (cand.types.isEmpty()) {
            cand.types.add(FanScore.PI_HU.name());
        }
        WinInfo info = new WinInfo();
        info.setWin(true);
        info.setSelfDraw(ctx.isSelfDraw());
        info.setPair258(cand.pair258);
        info.setFlowerPair(cand.flowerPair);
        info.setSevenPairs(cand.sevenPairs);
        info.setLuxurySeven(cand.luxurySeven);
        info.setSuperLuxurySeven(cand.superLuxurySeven);
        info.setTypes(new ArrayList<>(cand.types));
        applyMultipliers(info, ctx);
        info.setBase(cand.points);
        info.setScore(cand.points * info.getMultiplier());
        return info;
    }

    /** 倍数（扣听 / 荒庄翻倍），每命中一项 ×2 */
    private static void applyMultipliers(WinInfo info, WinContext ctx) {
        if (ctx.isKouTingHu()) {
            info.addMultiplier("扣听");
        }
        if (ctx.isHuangZhuangDouble()) {
            info.addMultiplier("荒庄翻倍");
        }
    }

    /**
     * 判十三幺（青岛麻将里的七星不靠类牌型）。
     *
     * @param c       牌计数
     * @param hun     混牌张数
     * @param flowers 花牌张数
     * @return 是十三幺返回 true
     */
    private static boolean isThirteenOrphans(int[] counts, int hun, int flowers) {
        if (flowers > 0) {
            return false;
        }
        boolean[] orphan = new boolean[Tile.KIND_COUNT];
        for (int orphanCode : ORPHANS) {
            orphan[orphanCode] = true;
        }
        for (int count3 = 0; count3 < Tile.KIND_COUNT; count3++) {
            if (counts[count3] > 0 && !orphan[count3]) {
                return false;
            }
        }
        int present = 0;
        int extra = 0;
        for (int orphanCode : ORPHANS) {
            if (counts[orphanCode] > 0) {
                present++;
            }
            extra += Math.max(0, counts[orphanCode] - 1);
        }
        int missing = 13 - present;
        if (hun < missing) {
            return false;
        }
        return extra + (hun - missing) == 1;
    }

    /**
     * 十三不靠：14 张全部不同，同花色任意两张点数差 ≥3（中间至少隔两张），字牌不参与相邻判断。
     * <p>
     * 混牌是万能牌，可以顶任意一张还没出现的牌来补位，但补完之后整手牌仍得满足
     * 「全不同 + 同花色隔两张」——不能因为手里有混牌就把这条规则扔了。
     */
    private static boolean isThirteenUnrelated(int[] counts, int hun, int flowers) {
        if (flowers > 0) {
            return false;
        }
        int real = 0;
        for (int count4 = 0; count4 < Tile.KIND_COUNT; count4++) {
            if (counts[count4] > 1) {
                return false;
            }
            real += counts[count4];
        }
        if (real + hun != 14) {
            return false;
        }
        for (int count5 = 0; count5 < 3; count5++) {
            int last = -100;
            for (int count6 = 0; count6 < 9; count6++) {
                if (counts[count5 * 9 + count6] > 0) {
                    if (count6 - last < 3) {
                        return false;
                    }
                    last = count6;
                }
            }
        }
        // 混牌能补的位置：数牌每门最多还能塞几张（跟真牌至少隔两张），字牌一个坑一张
        int room = 0;
        for (int count7 = 0; count7 < 3; count7++) {
            room += maxFillInSuit(counts, count7 * 9);
        }
        int honorUsed = 0;
        for (int honorIndex = 27; honorIndex < Tile.KIND_COUNT; honorIndex++) {
            if (counts[honorIndex] > 0) {
                honorUsed++;
            }
        }
        room += 7 - honorUsed;
        return room >= hun;
    }

    /**
     * 一门花色里还能补几张混牌：跟已有的真牌至少隔两张，补出来的牌彼此也要隔两张。
     * 从左往右贪心取，间隔 ≥3 的集合里这样取到的一定是最多的。
     */
    private static int maxFillInSuit(int[] counts, int base) {
        int count = 0;
        int last = -3;
        for (int count8 = 0; count8 < 9; count8++) {
            if (counts[base + count8] > 0) {
                continue;
            }
            boolean blocked = false;
            for (int neighborOffset = -2; neighborOffset <= 2; neighborOffset++) {
                int rr = count8 + neighborOffset;
                if (rr >= 0 && rr < 9 && counts[base + rr] > 0) {
                    blocked = true;
                    break;
                }
            }
            if (blocked || count8 - last < 3) {
                continue;
            }
            count++;
            last = count8;
        }
        return count;
    }

    /** 听牌列表（严格遵守当前规则，含 258 将等）。flowers 为手持花牌数（0 或 2） */
    public static List<Integer> tingTiles(int[] counts, int flowers, List<Meld> melds, int hun, GameSettings settings) {
        List<Integer> result = new ArrayList<>(8);
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            if (counts[code] >= 4) {
                continue;
            }
            // 混牌也要算进听口：混牌是万能牌，摸到它等于补上缺的那张。
            // 以前这里把混牌跳过（当成「不可能摸到」），结果听牌张数少算，
            // 而且只在摸混时才能成的手牌会被判成「没听」，扣听都点不了。
            // buildContext 会把 counts[hunCode] 认成混牌张数，所以这里加一张
            // 就等于「多一张万能牌」，判定口径和真摸到混牌完全一样
            counts[code]++;
            WinInfo info = evaluate(buildContext(counts, flowers, hun, melds, settings, true));
            counts[code]--;
            if (info.isWin()) {
                result.add(code);
            }
        }
        return result;
    }

    /**
     * 造一个判定上下文：把计数数组摊成牌列表，混牌按 hun 单独摘出来。
     *
     * @param counts    每种牌的张数
     * @param flowers   手里花牌数（0 或 2）
     * @param hun       混牌张数
     * @param melds     已亮出的副露
     * @param settings  规则开关
     * @param selfDraw  是否自摸
     * @return 判定上下文
     */
    public static WinContext buildContext(int[] counts, int flowers, int hun, List<Meld> melds,
                                          GameSettings settings, boolean selfDraw) {
        WinContext ctx = new WinContext();
        ctx.setSettings(settings);
        ctx.setMelds(new ArrayList<>(melds));
        ctx.setSelfDraw(selfDraw);
        int hunCode = settings.getHunCode();
        for (int tileIndex = 0; tileIndex < Tile.KIND_COUNT; tileIndex++) {
            for (int copyIndex = 0; copyIndex < counts[tileIndex]; copyIndex++) {
                if (settings.isHunEnabled() && tileIndex == hunCode) {
                    ctx.setHunCount(ctx.getHunCount() + 1);
                } else {
                    ctx.getCounts()[tileIndex]++;
                }
            }
        }
        ctx.setFlowerCount(flowers);
        return ctx;
    }
}
