package com.majiang.app.majiang.rule;

import java.util.ArrayList;
import java.util.List;

/**
 * 扭牌规则（本地规则）：
 * <ul>
 *     <li>东、南、西、北 四张（混牌可替代其中任意一张）：扭出后从牌墙尾部补一张；</li>
 *     <li>幺鸡、东、南 三张：扭出后直接出牌；</li>
 *     <li>中、发、白 三张：扭出后直接出牌；</li>
 *     <li>只有轮到自己出牌、且本局自己还没有打出过牌时才能扭牌（别人出没出过牌不影响）；</li>
 *     <li>花牌不受这条限制，任何时候都可以手动扭花。</li>
 * </ul>
 * 混牌可以替代组合中缺少的那一张（只能替代，不能整组用混牌凑）。
 * @author PC
 */
public final class NiuRules {

    /** 明花（单张）每家付 1 分 */
    public static final int FLOWER_PER = 1;

    /** 暗花（两张及以上一起扭）每家付 2 分——不是每张 2 分，不按张数翻倍 */
    public static final int DARK_FLOWER_PER = 2;

    /** 东 南 西 北 */
    public static final int[] WIND4 = {27, 28, 29, 30};

    /** 幺鸡（一条）+ 东 + 南 */
    public static final int[] JI_DONG_NAN = {9, 27, 28};

    /** 中 发 白 */
    public static final int[] ZFB = {31, 32, 33};

    /** 工具类，禁止实例化。 */
    private NiuRules() {
    }

    /**
     * 从手牌中挑出能够组成该组合的牌，缺的用混牌替代。
     *
     * @param hand    手牌
     * @param need    组合所需的牌编码
     * @param hunCode 混牌编码，没有混牌时传 -1
     * @return 组合所需的牌（张数与 need 相同）；无法凑齐时返回 null
     */
    public static List<TileItem> pick(List<TileItem> hand, int[] need, int hunCode) {
        if (hand == null || need == null || need.length == 0) {
            return null;
        }
        List<TileItem> huns = new ArrayList<>();
        if (hunCode >= 0) {
            for (TileItem tileitem : hand) {
                if (tileitem.getCode() == hunCode) {
                    huns.add(tileitem);
                }
            }
        }
        List<TileItem> used = new ArrayList<>();
        int hunIndex = 0;
        int realCount = 0;
        for (int code : need) {
            TileItem found = null;
            for (TileItem tileitem : hand) {
                if (tileitem.getCode() == code && !used.contains(tileitem) && !huns.contains(tileitem)) {
                    found = tileitem;
                    break;
                }
            }
            if (found == null) {
                if (hunIndex >= huns.size()) {
                    return null;
                }
                found = huns.get(hunIndex++);
            } else {
                realCount++;
            }
            used.add(found);
        }
        // 不能整组都用混牌凑：至少要有一张真牌
        if (realCount == 0) {
            return null;
        }
        return used;
    }

    /** 该组合是否为四张（扭出后需要从牌尾补牌） */
    public static boolean needTailDraw(int[] need) {
        return need != null && need.length == 4;
    }
}
