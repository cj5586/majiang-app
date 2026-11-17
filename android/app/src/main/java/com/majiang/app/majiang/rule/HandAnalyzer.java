package com.majiang.app.majiang.rule;

import java.util.List;

/**
 * 胡牌判定 + 计分（青岛麻将，规则见 README）。
 * @author PC
 */
public final class HandAnalyzer {

    private static final int[] ORPHANS = Tile.THIRTEEN_ORPHANS_KINDS;

    /** 四混满贯：手里 4 张混牌 */
    private static final int FOUR_HUN = 4;

    private HandAnalyzer() {
    }

    public static WinInfo evaluate(WinContext ctx) {
        GameSettings st = ctx.getSettings() == null ? new GameSettings() : ctx.getSettings();
        int hun = ctx.getHunCount();
        // 四混满贯：手里攥着四张混牌当场胡，不按牌型拆、不看平度8、也不管花牌扭没扭
        if (hun >= FOUR_HUN) {
            WinInfo fourHun = new WinInfo();
            fourHun.setWin(true);
            fourHun.setSelfDraw(ctx.isSelfDraw());
            fourHun.addType("四混满贯");
            applyMultipliers(fourHun, ctx);
            fourHun.setBase(20);
            fourHun.setScore(20 * fourHun.getMultiplier());
            return fourHun;
        }
        int meldCount = ctx.getMelds().size();
        int needMelds = 4 - meldCount;
        // 花牌不计入手牌张数：普通牌 14-3n 张；若两张花牌作将，则普通牌 12-3n 张
        int normalCount = 0;
        for (int v : ctx.getCounts()) {
            normalCount += v;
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

        // 花色统计（不含混牌：混是万能牌，它的「真实身份」不该破坏清一色 / 混一色）
        int[] all = ctx.getCounts().clone();
        for (Meld m : ctx.getMelds()) {
            for (TileItem t : m.getTiles()) {
                if (!Tile.isFlower(t.getCode())) {
                    all[t.getCode()]++;
                }
            }
        }
        int[] suitCount = new int[3];
        boolean hasHonor = false;
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            if (all[i] == 0) {
                continue;
            }
            if (i < 27) {
                suitCount[i / 9] += all[i];
            } else {
                hasHonor = true;
            }
        }
        int usedSuit = 0;
        int maxSuitCount = 0;
        for (int s = 0; s < 3; s++) {
            if (suitCount[s] > 0) {
                usedSuit++;
            }
            maxSuitCount = Math.max(maxSuitCount, suitCount[s]);
        }
        boolean pureSuit = usedSuit == 1 && !hasHonor;
        boolean mixedSuit = usedSuit == 1 && hasHonor;
        // 混牌可以当任意花色，算「平度8张」时补到最多的那门花色的张数上
        maxSuitCount += hun;

        int[] c = ctx.getCounts().clone();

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
            for (int i = 0; i < Tile.KIND_COUNT; i++) {
                pairs += c[i] / 2;
                if (c[i] % 2 == 1) {
                    singles++;
                }
                if (c[i] == 4) {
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
            thirteenOrphans = isThirteenOrphans(c, hun, ctx.getFlowerCount());
            thirteenUnrelated = isThirteenUnrelated(c, hun, ctx.getFlowerCount());
        }

        // 标准型拆解
        boolean anyWin = false;
        boolean win258 = false;
        boolean flowerPairWin = false;
        boolean allTripletsWin = false;
        if (ctx.getFlowerCount() == 2) {
            // 两张花牌作将（不参与顺子 / 刻子）
            if (HandShape.canFormMeldsFrom(c, 0, needMelds, hun)) {
                anyWin = true;
                flowerPairWin = true;
                allTripletsWin = HandShape.canFormTripletsFrom(c, 0, needMelds, hun);
            }
        }
        for (int p = 0; p < Tile.KIND_COUNT && ctx.getFlowerCount() == 0; p++) {
            if (c[p] >= 2) {
                c[p] -= 2;
                if (HandShape.canFormMeldsFrom(c, 0, needMelds, hun)) {
                    anyWin = true;
                    if (Tile.is258(p)) {
                        win258 = true;
                    }
                    if (HandShape.canFormTripletsFrom(c, 0, needMelds, hun)) {
                        allTripletsWin = true;
                    }
                }
                c[p] += 2;
            }
            if (c[p] >= 1 && hun >= 1) {
                c[p] -= 1;
                if (HandShape.canFormMeldsFrom(c, 0, needMelds, hun - 1)) {
                    anyWin = true;
                    if (Tile.is258(p)) {
                        win258 = true;
                    }
                    if (HandShape.canFormTripletsFrom(c, 0, needMelds, hun - 1)) {
                        allTripletsWin = true;
                    }
                }
                c[p] += 1;
            }
        }
        if (hun >= 2 && HandShape.canFormMeldsFrom(c, 0, needMelds, hun - 2)) {
            anyWin = true;
            // 两张混牌可当任意 2/5/8 作将
            win258 = true;
        }
        // 扭牌（东南西北 / 幺鸡东南 / 中发白）不是刻子，不能算碰碰胡
        if (allTripletsWin) {
            for (Meld m : ctx.getMelds()) {
                if (!m.isTripletLike()) {
                    allTripletsWin = false;
                    break;
                }
            }
        }
        boolean specialHand = sevenPairs || thirteenOrphans || thirteenUnrelated;
        if (!specialHand && !anyWin) {
            return WinInfo.noWin("未满足胡牌牌型");
        }
        if (st.isPingDu8() && maxSuitCount < 8) {
            return WinInfo.noWin("平度8张：需要有一门花色达到 8 张");
        }
        // 花牌作将、清一色、混一色、碰碰胡这类大牌不受 258 约束，只有小胡才要求 2/5/8 做将。
        // 天胡（20 分）、地胡（15 分）本身就是独立牌型，
        // 漏掉它们会让「起手天胡、将牌不是 2/5/8」这种牌被 258 直接判死。
        boolean bigHand = pureSuit || mixedSuit || allTripletsWin || flowerPairWin || specialHand
                || ctx.isTianHu() || ctx.isDiHu();
        if (st.isRequire258() && !bigHand && !win258) {
            return WinInfo.noWin("小胡必须以 2/5/8 做将");
        }

        WinInfo info = new WinInfo();
        info.setWin(true);
        info.setSelfDraw(ctx.isSelfDraw());
        info.setPair258(win258);
        info.setFlowerPair(flowerPairWin);
        info.setSevenPairs(sevenPairs);
        info.setLuxurySeven(luxurySeven);
        info.setSuperLuxurySeven(superLuxurySeven);

        int base = 0;
        if (thirteenOrphans) {
            info.addType("十三幺");
            base += 8;
        } else if (thirteenUnrelated) {
            info.addType("十三不靠");
            base += 8;
        } else if (sevenPairs) {
            if (superLuxurySeven) {
                info.addType("超级豪华七对");
                base += 8;
            } else if (luxurySeven) {
                info.addType("豪华七对");
                base += 4;
            } else {
                info.addType("七对");
                base += 2;
            }
        } else if (allTripletsWin) {
            info.addType("碰碰胡");
            base += 2;
        }

        if (pureSuit) {
            info.addType("清一色");
            base += 6;
        } else if (mixedSuit) {
            info.addType("混一色");
            base += 4;
        }
        if (ctx.isTianHu()) {
            info.addType("天胡");
            base += 20;
        }
        if (ctx.isDiHu()) {
            info.addType("地胡");
            base += 15;
        }
        if (base == 0) {
            info.addType("屁胡");
            base = 1;
        }

        applyMultipliers(info, ctx);
        info.setBase(base);
        info.setScore(base * info.getMultiplier());
        return info;
    }

    /** 倍数牌型（手把一 / 杠上花 / 海底捞 / 抢杠胡 / 扣听 / 荒庄翻倍），每命中一项 ×2 */
    private static void applyMultipliers(WinInfo info, WinContext ctx) {
        if (ctx.isShouBaYi()) {
            info.addMultiplier("手把一");
        }
        if (ctx.isGangShangHua()) {
            info.addMultiplier("杠上花");
        }
        if (ctx.isHaiDiLao()) {
            info.addMultiplier("海底捞");
        }
        if (ctx.isQiangGangHu()) {
            info.addMultiplier("抢杠胡");
        }
        if (ctx.isKouTingHu()) {
            info.addMultiplier("扣听");
        }
        if (ctx.isHuangZhuangDouble()) {
            info.addMultiplier("荒庄翻倍");
        }
    }

    private static boolean isThirteenOrphans(int[] c, int hun, int flowers) {
        if (flowers > 0) {
            return false;
        }
        boolean[] orphan = new boolean[Tile.KIND_COUNT];
        for (int k : ORPHANS) {
            orphan[k] = true;
        }
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            if (c[i] > 0 && !orphan[i]) {
                return false;
            }
        }
        int present = 0;
        int extra = 0;
        for (int k : ORPHANS) {
            if (c[k] > 0) {
                present++;
            }
            extra += Math.max(0, c[k] - 1);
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
    private static boolean isThirteenUnrelated(int[] c, int hun, int flowers) {
        if (flowers > 0) {
            return false;
        }
        int real = 0;
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            if (c[i] > 1) {
                return false;
            }
            real += c[i];
        }
        if (real + hun != 14) {
            return false;
        }
        for (int s = 0; s < 3; s++) {
            int last = -100;
            for (int r = 0; r < 9; r++) {
                if (c[s * 9 + r] > 0) {
                    if (r - last < 3) {
                        return false;
                    }
                    last = r;
                }
            }
        }
        // 混牌能补的位置：数牌每门最多还能塞几张（跟真牌至少隔两张），字牌一个坑一张
        int room = 0;
        for (int s = 0; s < 3; s++) {
            room += maxFillInSuit(c, s * 9);
        }
        int honorUsed = 0;
        for (int i = 27; i < Tile.KIND_COUNT; i++) {
            if (c[i] > 0) {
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
    private static int maxFillInSuit(int[] c, int base) {
        int count = 0;
        int last = -3;
        for (int r = 0; r < 9; r++) {
            if (c[base + r] > 0) {
                continue;
            }
            boolean blocked = false;
            for (int d = -2; d <= 2; d++) {
                int rr = r + d;
                if (rr >= 0 && rr < 9 && c[base + rr] > 0) {
                    blocked = true;
                    break;
                }
            }
            if (blocked || r - last < 3) {
                continue;
            }
            count++;
            last = r;
        }
        return count;
    }

    /** 听牌列表（严格遵守当前规则，含 258 将等）。flowers 为手持花牌数（0 或 2） */
    public static List<Integer> tingTiles(int[] counts, int flowers, List<Meld> melds, int hun, GameSettings settings) {
        List<Integer> result = new java.util.ArrayList<>(8);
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

    public static WinContext buildContext(int[] counts, int flowers, int hun, List<Meld> melds,
                                          GameSettings settings, boolean selfDraw) {
        WinContext ctx = new WinContext();
        ctx.setSettings(settings);
        ctx.setMelds(new java.util.ArrayList<>(melds));
        ctx.setSelfDraw(selfDraw);
        int hunCode = settings.getHunCode();
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            for (int n = 0; n < counts[i]; n++) {
                if (settings.isHunEnabled() && i == hunCode) {
                    ctx.setHunCount(ctx.getHunCount() + 1);
                } else {
                    ctx.getCounts()[i]++;
                }
            }
        }
        ctx.setFlowerCount(flowers);
        return ctx;
    }
}
