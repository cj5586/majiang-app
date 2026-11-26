package com.majiang.app.majiang.rule;

/**
 * 手牌结构算法：面子拆解、向听数、听牌。全部为纯函数，方便单元测试。
 * @author PC
 */
public final class HandShape {

    private HandShape() {
    }

    /** 从 start 开始把剩余牌全部拆成 needed 组面子（可用 hun 张混牌补位） */
    public static boolean canFormMeldsFrom(int[] c, int start, int needed, int hun) {
        if (needed == 0) {
            if (hun != 0) {
                return false;
            }
            for (int i = start; i < Tile.KIND_COUNT; i++) {
                if (c[i] > 0) {
                    return false;
                }
            }
            return true;
        }
        int i = start;
        while (i < Tile.KIND_COUNT && c[i] == 0) {
            i++;
        }
        if (i >= Tile.KIND_COUNT) {
            return hun >= needed * 3;
        }
        // 刻子
        int use = Math.min(3, c[i]);
        int need = 3 - use;
        if (need <= hun) {
            c[i] -= use;
            boolean ok = canFormMeldsFrom(c, i, needed - 1, hun - need);
            c[i] += use;
            if (ok) {
                return true;
            }
        }
        // 顺子：i 可以当顺子里的任意一张（缺的位置用混牌补），例如 8筒9筒 + 混 能组成 789筒
        if (i < 27) {
            int suitStart = (i / 9) * 9;
            for (int t = 0; t <= 2; t++) {
                int base = i - t;
                if (base < suitStart || base % 9 > 6) {
                    continue;
                }
                int useA = c[base] > 0 ? 1 : 0;
                int useB = c[base + 1] > 0 ? 1 : 0;
                int useC = c[base + 2] > 0 ? 1 : 0;
                c[base] -= useA;
                c[base + 1] -= useB;
                c[base + 2] -= useC;
                int hunUse = 3 - useA - useB - useC;
                boolean ok = hunUse <= hun && canFormMeldsFrom(c, base, needed - 1, hun - hunUse);
                c[base] += useA;
                c[base + 1] += useB;
                c[base + 2] += useC;
                if (ok) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 只允许刻子（用于碰碰胡判定） */
    public static boolean canFormTripletsFrom(int[] c, int start, int needed, int hun) {
        if (needed == 0) {
            if (hun != 0) {
                return false;
            }
            for (int i = start; i < Tile.KIND_COUNT; i++) {
                if (c[i] > 0) {
                    return false;
                }
            }
            return true;
        }
        int i = start;
        while (i < Tile.KIND_COUNT && c[i] == 0) {
            i++;
        }
        if (i >= Tile.KIND_COUNT) {
            return hun >= needed * 3;
        }
        int use = Math.min(3, c[i]);
        int need = 3 - use;
        if (need > hun) {
            return false;
        }
        c[i] -= use;
        boolean ok = canFormTripletsFrom(c, i, needed - 1, hun - need);
        c[i] += use;
        return ok;
    }

    /* ------------------------------------------------------------------ */
    /* 向听数                                                              */
    /* ------------------------------------------------------------------ */

    /** shanten = 8 - 2*melds - taatsu - pair，-1 表示已胡牌 */
    public static int shanten(int[] counts, int meldCount, int hun) {
        int std = standardShanten(counts, meldCount, hun);
        int[] c = counts.clone();
        // 七对
        int pairs = 0;
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            pairs += c[i] / 2;
        }
        int seven = 6 - Math.min(7, pairs + hun);
        int result = Math.min(std, seven);
        return Math.max(-1, result);
    }

    /**
     * 只算标准型（4 面子 + 1 将）的向听数。
     * <p>
     * 七对 / 十三幺 / 十三不靠这些特殊牌型的向听由调用方另外算——
     * 电脑要并行比较几条路线，必须能把「标准型」单独拎出来，否则
     * {@link #shanten} 里七对已经取了最小值，路线就没法比了。
     *
     * @param counts    每种牌的张数（不含混牌）
     * @param meldCount 副露组数
     * @param hun       混牌张数（万能牌，每张近似降 1 向听）
     * @return 向听数，-1 表示已胡牌
     */
    public static int standardShanten(int[] counts, int meldCount, int hun) {
        int[] c = counts.clone();
        int[] best = {Integer.MIN_VALUE};
        dfs(c, 0, meldCount, 0, 0, best);
        int std = 8 - best[0];
        // 混牌近似：每张混牌大约降低 1 向听
        if (hun > 0) {
            std = Math.max(-1, std - hun);
        }
        return std;
    }

    /**
     * 预先把「同花色点数两两差 ≥3」的 9 位掩码筛出来
     */
    private static final boolean[] UNRELATED_MASK_OK = buildUnrelatedMaskOk();

    /**
     * 十三幺向听：13 种幺九字牌里还差几种，有对子少差一张。
     *
     * @param counts 手牌计数（不含混牌、不含花牌）
     * @param hun    混牌张数
     * @return 向听数，-1 表示已胡牌
     */
    public static int thirteenOrphansShanten(int[] counts, int hun) {
        int kinds = 0;
        boolean pair = false;
        for (int code : Tile.THIRTEEN_ORPHANS_KINDS) {
            if (counts[code] > 0) {
                kinds++;
                if (counts[code] >= 2) {
                    pair = true;
                }
            }
        }
        return Math.max(-1, 13 - kinds - (pair ? 1 : 0) - hun);
    }

    /**
     * 十三不靠向听：14 张全不同，同花色任意两张点数差 ≥3。
     * <p>
     * 每门数牌枚举「能同时留下的牌」，取最多的一种；字牌每种最多留一张。
     * 混牌可以顶任意还没出现的牌。
     *
     * @param counts 手牌计数（不含混牌、不含花牌）
     * @param hun    混牌张数
     * @return 向听数，-1 表示已胡牌
     */
    public static int thirteenUnrelatedShanten(int[] counts, int hun) {
        return Math.max(-1, 13 - maxUnrelatedKept(counts) - hun);
    }

    private static int maxUnrelatedKept(int[] counts) {
        int kept = 0;
        for (int suit = 0; suit < 3; suit++) {
            kept += bestUnrelatedInSuit(counts, suit);
        }
        for (int i = 27; i < Tile.KIND_COUNT; i++) {
            if (counts[i] > 0) {
                kept++;
            }
        }
        return kept;
    }

    private static int bestUnrelatedInSuit(int[] counts, int suit) {
        int best = 0;
        for (int mask = 0; mask < 512; mask++) {
            if (!UNRELATED_MASK_OK[mask]) {
                continue;
            }
            int n = 0;
            for (int r = 0; r < 9; r++) {
                if ((mask & (1 << r)) != 0 && counts[suit * 9 + r] > 0) {
                    n++;
                }
            }
            if (n > best) {
                best = n;
            }
        }
        return best;
    }

    private static boolean[] buildUnrelatedMaskOk() {
        boolean[] ok = new boolean[512];
        for (int mask = 0; mask < 512; mask++) {
            int last = -10;
            boolean good = true;
            for (int r = 0; r < 9; r++) {
                if ((mask & (1 << r)) != 0) {
                    if (r - last < 3) {
                        good = false;
                        break;
                    }
                    last = r;
                }
            }
            ok[mask] = good;
        }
        return ok;
    }

    private static void dfs(int[] c, int start, int melds, int taatsu, int pair, int[] best) {
        if (melds + taatsu > 4) {
            return;
        }
        int i = start;
        while (i < Tile.KIND_COUNT && c[i] == 0) {
            i++;
        }
        if (i >= Tile.KIND_COUNT) {
            int value = 2 * melds + taatsu + pair;
            if (value > best[0]) {
                best[0] = value;
            }
            return;
        }
        // 孤张
        c[i]--;
        dfs(c, i, melds, taatsu, pair, best);
        c[i]++;
        // 刻子
        if (c[i] >= 3) {
            c[i] -= 3;
            dfs(c, i, melds + 1, taatsu, pair, best);
            c[i] += 3;
        }
        // 顺子
        if (i < 27 && i % 9 <= 6 && c[i + 1] > 0 && c[i + 2] > 0) {
            c[i]--;
            c[i + 1]--;
            c[i + 2]--;
            dfs(c, i, melds + 1, taatsu, pair, best);
            c[i]++;
            c[i + 1]++;
            c[i + 2]++;
        }
        // 将（对子）
        if (pair == 0 && c[i] >= 2) {
            c[i] -= 2;
            dfs(c, i, melds, taatsu, pair + 1, best);
            c[i] += 2;
        }
        // 搭子：对子
        if (c[i] >= 2) {
            c[i] -= 2;
            dfs(c, i, melds, taatsu + 1, pair, best);
            c[i] += 2;
        }
        // 搭子：两面 / 坎张
        if (i < 27) {
            if (i % 9 <= 7 && c[i + 1] > 0) {
                c[i]--;
                c[i + 1]--;
                dfs(c, i, melds, taatsu + 1, pair, best);
                c[i]++;
                c[i + 1]++;
            }
            if (i % 9 <= 6 && c[i + 2] > 0) {
                c[i]--;
                c[i + 2]--;
                dfs(c, i, melds, taatsu + 1, pair, best);
                c[i]++;
                c[i + 2]++;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* 听牌 / 进张                                                          */
    /* ------------------------------------------------------------------ */

    /** 手牌（3n+1 张）能胡哪些牌 */
    public static java.util.List<Integer> winningTiles(int[] counts, int meldCount, int hun) {
        java.util.List<Integer> result = new java.util.ArrayList<>(8);
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            if (counts[code] >= 4) {
                continue;
            }
            counts[code]++;
            boolean ok = isComplete(counts, meldCount, hun);
            counts[code]--;
            if (ok) {
                result.add(code);
            }
        }
        return result;
    }

    /** 判断 14 - 3*meldCount 张手牌是否成型（忽略 258 将等附加条件） */
    public static boolean isComplete(int[] counts, int meldCount, int hun) {
        int need = 4 - meldCount;
        if (need < 0) {
            return false;
        }
        int total = hun;
        for (int v : counts) {
            total += v;
        }
        if (total != 3 * need + 2) {
            return false;
        }
        int[] c = counts.clone();
        for (int p = 0; p < Tile.KIND_COUNT; p++) {
            if (c[p] >= 2) {
                c[p] -= 2;
                boolean ok = canFormMeldsFrom(c, 0, need, hun);
                c[p] += 2;
                if (ok) {
                    return true;
                }
            }
            if (c[p] >= 1 && hun >= 1) {
                c[p]--;
                boolean ok = canFormMeldsFrom(c, 0, need, hun - 1);
                c[p]++;
                if (ok) {
                    return true;
                }
            }
        }
        if (hun >= 2 && canFormMeldsFrom(c, 0, need, hun - 2)) {
            return true;
        }
        // 七对
        if (meldCount == 0) {
            int pairs = 0;
            int singles = 0;
            int hunLeft = hun;
            for (int i = 0; i < Tile.KIND_COUNT; i++) {
                pairs += c[i] / 2;
                if (c[i] % 2 == 1) {
                    singles++;
                }
            }
            int use = Math.min(singles, hunLeft);
            pairs += use;
            singles -= use;
            hunLeft -= use;
            pairs += hunLeft / 2;
            return pairs >= 7 && singles == 0 && hunLeft % 2 == 0;
        }
        return false;
    }

    /** 统计能降低向听的进张数量（用于 AI 牌效率评估） */
    public static int ukeire(int[] counts, int meldCount, int hun) {
        int base = shanten(counts, meldCount, hun);
        int total = 0;
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            int left = 4 - counts[code];
            if (left <= 0) {
                continue;
            }
            counts[code]++;
            int s = shanten(counts, meldCount, hun);
            counts[code]--;
            if (s < base) {
                total += left;
            }
        }
        return total;
    }

    /** 返回可以吃的组合（手牌中两张牌的编码对） */
    public static java.util.List<int[]> chiCombinations(int[] counts, int code) {
        java.util.List<int[]> result = new java.util.ArrayList<>(3);
        if (!Tile.isNumber(code)) {
            return result;
        }
        int r = Tile.rank(code);
        int base = code - (r - 1);
        int[][] patterns = {{-2, -1}, {-1, 1}, {1, 2}};
        for (int[] p : patterns) {
            int r1 = r + p[0];
            int r2 = r + p[1];
            if (r1 < 1 || r1 > 9 || r2 < 1 || r2 > 9) {
                continue;
            }
            int c1 = base + r1 - 1;
            int c2 = base + r2 - 1;
            if (counts[c1] > 0 && counts[c2] > 0) {
                result.add(new int[]{Math.min(c1, c2), Math.max(c1, c2)});
            }
        }
        return result;
    }
}
