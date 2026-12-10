package com.majiang.app.majiang.rule;

import java.util.ArrayList;
import java.util.List;

/**
 * 手牌结构算法：面子拆解、向听数、听牌。全部为纯函数，方便单元测试。
 * @author PC
 */
public final class HandShape {

    /** 工具类，禁止实例化。 */
    private HandShape() {
    }

    /** 从 start 开始把剩余牌全部拆成 needed 组面子（可用 hun 张混牌补位） */
    public static boolean canFormMeldsFrom(int[] counts, int start, int needed, int hun) {
        if (needed == 0) {
            if (hun != 0) {
                return false;
            }
            for (int index = start; index < Tile.KIND_COUNT; index++) {
                if (counts[index] > 0) {
                    return false;
                }
            }
            return true;
        }
        int cursorIndex = start;
        while (cursorIndex < Tile.KIND_COUNT && counts[cursorIndex] == 0) {
            cursorIndex++;
        }
        if (cursorIndex >= Tile.KIND_COUNT) {
            return hun >= needed * 3;
        }
        // 刻子
        int use = Math.min(3, counts[cursorIndex]);
        int need = 3 - use;
        if (need <= hun) {
            counts[cursorIndex] -= use;
            boolean ok = canFormMeldsFrom(counts, cursorIndex, needed - 1, hun - need);
            counts[cursorIndex] += use;
            if (ok) {
                return true;
            }
        }
        // 顺子：i 可以当顺子里的任意一张（缺的位置用混牌补），例如 8筒9筒 + 混 能组成 789筒
        if (cursorIndex < 27) {
            int suitStart = (cursorIndex / 9) * 9;
            for (int index2 = 0; index2 <= 2; index2++) {
                int base = cursorIndex - index2;
                if (base < suitStart || base % 9 > 6) {
                    continue;
                }
                int useA = counts[base] > 0 ? 1 : 0;
                int useB = counts[base + 1] > 0 ? 1 : 0;
                int useC = counts[base + 2] > 0 ? 1 : 0;
                counts[base] -= useA;
                counts[base + 1] -= useB;
                counts[base + 2] -= useC;
                int hunUse = 3 - useA - useB - useC;
                boolean ok = hunUse <= hun && canFormMeldsFrom(counts, base, needed - 1, hun - hunUse);
                counts[base] += useA;
                counts[base + 1] += useB;
                counts[base + 2] += useC;
                if (ok) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 只允许刻子（用于碰碰胡判定） */
    public static boolean canFormTripletsFrom(int[] counts, int start, int needed, int hun) {
        if (needed == 0) {
            if (hun != 0) {
                return false;
            }
            for (int index3 = start; index3 < Tile.KIND_COUNT; index3++) {
                if (counts[index3] > 0) {
                    return false;
                }
            }
            return true;
        }
        int cursorIndex = start;
        while (cursorIndex < Tile.KIND_COUNT && counts[cursorIndex] == 0) {
            cursorIndex++;
        }
        if (cursorIndex >= Tile.KIND_COUNT) {
            return hun >= needed * 3;
        }
        int use = Math.min(3, counts[cursorIndex]);
        int need = 3 - use;
        if (need > hun) {
            return false;
        }
        counts[cursorIndex] -= use;
        boolean ok = canFormTripletsFrom(counts, cursorIndex, needed - 1, hun - need);
        counts[cursorIndex] += use;
        return ok;
    }

    /* ------------------------------------------------------------------ */
    /* 向听数                                                              */
    /* ------------------------------------------------------------------ */

    /** shanten = 8 - 2*melds - taatsu - pair，-1 表示已胡牌 */
    public static int shanten(int[] tileCounts, int meldCount, int hun) {
        int std = standardShanten(tileCounts, meldCount, hun);
        int[] counts = tileCounts.clone();
        // 七对
        int pairs = 0;
        for (int index4 = 0; index4 < Tile.KIND_COUNT; index4++) {
            pairs += counts[index4] / 2;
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
    public static int standardShanten(int[] tileCounts, int meldCount, int hun) {
        int[] counts = tileCounts.clone();
        int[] best = {Integer.MIN_VALUE};
        dfs(counts, 0, meldCount, 0, 0, best);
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

    /**
     * 算整手牌最多能留下几张互不相干的散牌（散牌越少牌越好）。
     *
     * @param counts 牌计数
     * @return 最多保留的散牌张数
     */
    private static int maxUnrelatedKept(int[] counts) {
        int kept = 0;
        for (int suit = 0; suit < 3; suit++) {
            kept += bestUnrelatedInSuit(counts, suit);
        }
        for (int index5 = 27; index5 < Tile.KIND_COUNT; index5++) {
            if (counts[index5] > 0) {
                kept++;
            }
        }
        return kept;
    }

    /**
     * 只看一个花色，最多能留几张互不相干的牌。
     *
     * @param counts 牌计数
     * @param suit   花色下标
     * @return 该花色最多保留的牌数
     */
    private static int bestUnrelatedInSuit(int[] counts, int suit) {
        int best = 0;
        for (int mask = 0; mask < 512; mask++) {
            if (!UNRELATED_MASK_OK[mask]) {
                continue;
            }
            int count = 0;
            for (int index6 = 0; index6 < 9; index6++) {
                if ((mask & (1 << index6)) != 0 && counts[suit * 9 + index6] > 0) {
                    count++;
                }
            }
            if (count > best) {
                best = count;
            }
        }
        return best;
    }

    /**
     * 预计算「哪几张牌放一起算互不相干」的查表掩码，避免每次现算。
     *
     * @return 查表用的布尔数组
     */
    private static boolean[] buildUnrelatedMaskOk() {
        boolean[] ok = new boolean[512];
        for (int mask = 0; mask < 512; mask++) {
            int last = -10;
            boolean good = true;
            for (int index7 = 0; index7 < 9; index7++) {
                if ((mask & (1 << index7)) != 0) {
                    if (index7 - last < 3) {
                        good = false;
                        break;
                    }
                    last = index7;
                }
            }
            ok[mask] = good;
        }
        return ok;
    }

    /**
     * 深度优先搜最优拆牌：从第 start 个牌点往后，尝试凑面子 / 搭子 / 对子。
     *
     * @param counts       牌计数（搜索过程中会被改写再还原）
     * @param start   从哪个牌点开始搜
     * @param melds   已经凑好的面子数
     * @param taatsu  已经凑好的搭子数
     * @param pair    是否已经有将
     * @param best    当前找到的最优解，搜索过程中原地更新
     */
    private static void dfs(int[] counts, int start, int melds, int taatsu, int pair, int[] best) {
        if (melds + taatsu > 4) {
            return;
        }
        int cursorIndex = start;
        while (cursorIndex < Tile.KIND_COUNT && counts[cursorIndex] == 0) {
            cursorIndex++;
        }
        if (cursorIndex >= Tile.KIND_COUNT) {
            int value = 2 * melds + taatsu + pair;
            if (value > best[0]) {
                best[0] = value;
            }
            return;
        }
        // 孤张
        counts[cursorIndex]--;
        dfs(counts, cursorIndex, melds, taatsu, pair, best);
        counts[cursorIndex]++;
        // 刻子
        if (counts[cursorIndex] >= 3) {
            counts[cursorIndex] -= 3;
            dfs(counts, cursorIndex, melds + 1, taatsu, pair, best);
            counts[cursorIndex] += 3;
        }
        // 顺子
        if (cursorIndex < 27 && cursorIndex % 9 <= 6 && counts[cursorIndex + 1] > 0 && counts[cursorIndex + 2] > 0) {
            counts[cursorIndex]--;
            counts[cursorIndex + 1]--;
            counts[cursorIndex + 2]--;
            dfs(counts, cursorIndex, melds + 1, taatsu, pair, best);
            counts[cursorIndex]++;
            counts[cursorIndex + 1]++;
            counts[cursorIndex + 2]++;
        }
        // 将（对子）
        if (pair == 0 && counts[cursorIndex] >= 2) {
            counts[cursorIndex] -= 2;
            dfs(counts, cursorIndex, melds, taatsu, pair + 1, best);
            counts[cursorIndex] += 2;
        }
        // 搭子：对子
        if (counts[cursorIndex] >= 2) {
            counts[cursorIndex] -= 2;
            dfs(counts, cursorIndex, melds, taatsu + 1, pair, best);
            counts[cursorIndex] += 2;
        }
        // 搭子：两面 / 坎张
        if (cursorIndex < 27) {
            if (cursorIndex % 9 <= 7 && counts[cursorIndex + 1] > 0) {
                counts[cursorIndex]--;
                counts[cursorIndex + 1]--;
                dfs(counts, cursorIndex, melds, taatsu + 1, pair, best);
                counts[cursorIndex]++;
                counts[cursorIndex + 1]++;
            }
            if (cursorIndex % 9 <= 6 && counts[cursorIndex + 2] > 0) {
                counts[cursorIndex]--;
                counts[cursorIndex + 2]--;
                dfs(counts, cursorIndex, melds, taatsu + 1, pair, best);
                counts[cursorIndex]++;
                counts[cursorIndex + 2]++;
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* 听牌 / 进张                                                          */
    /* ------------------------------------------------------------------ */

    /** 手牌（3n+1 张）能胡哪些牌 */
    public static List<Integer> winningTiles(int[] counts, int meldCount, int hun) {
        List<Integer> result = new ArrayList<>(8);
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
    public static boolean isComplete(int[] tileCounts, int meldCount, int hun) {
        int need = 4 - meldCount;
        if (need < 0) {
            return false;
        }
        int total = hun;
        for (int tileCount : tileCounts) {
            total += tileCount;
        }
        if (total != 3 * need + 2) {
            return false;
        }
        int[] counts = tileCounts.clone();
        for (int index8 = 0; index8 < Tile.KIND_COUNT; index8++) {
            if (counts[index8] >= 2) {
                counts[index8] -= 2;
                boolean ok = canFormMeldsFrom(counts, 0, need, hun);
                counts[index8] += 2;
                if (ok) {
                    return true;
                }
            }
            if (counts[index8] >= 1 && hun >= 1) {
                counts[index8]--;
                boolean ok = canFormMeldsFrom(counts, 0, need, hun - 1);
                counts[index8]++;
                if (ok) {
                    return true;
                }
            }
        }
        if (hun >= 2 && canFormMeldsFrom(counts, 0, need, hun - 2)) {
            return true;
        }
        // 七对
        if (meldCount == 0) {
            int pairs = 0;
            int singles = 0;
            int hunLeft = hun;
            for (int count2 = 0; count2 < Tile.KIND_COUNT; count2++) {
                pairs += counts[count2] / 2;
                if (counts[count2] % 2 == 1) {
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
            int shantenValue = shanten(counts, meldCount, hun);
            counts[code]--;
            if (shantenValue < base) {
                total += left;
            }
        }
        return total;
    }

    /** 返回可以吃的组合（手牌中两张牌的编码对） */
    public static List<int[]> chiCombinations(int[] counts, int code) {
        List<int[]> result = new ArrayList<>(3);
        if (!Tile.isNumber(code)) {
            return result;
        }
        int tileRank = Tile.rank(code);
        int base = code - (tileRank - 1);
        int[][] patterns = {{-2, -1}, {-1, 1}, {1, 2}};
        for (int[] pattern : patterns) {
            int r1 = tileRank + pattern[0];
            int r2 = tileRank + pattern[1];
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
