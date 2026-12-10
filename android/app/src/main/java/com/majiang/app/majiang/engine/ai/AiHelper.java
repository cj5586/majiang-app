package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

/**
 * 电脑决策用的纯函数工具：向听、进张、危险度、牌型路线、搭子死活。
 * <p>
 * 这些计算和「哪一档难度」无关，三档策略共用；难度差异只体现在
 * {@code LowAiStrategy / MidAiStrategy / HighAiStrategy} 怎么用这些数值。
 *
 * @author PC
 */
public final class AiHelper {

    /**
     * 路线：标准型（4 面子 + 1 将）
     */
    public static final int ROUTE_STANDARD = 0;
    /**
     * 路线：七对（含豪华 / 超级豪华）
     */
    public static final int ROUTE_SEVEN_PAIRS = 1;
    /**
     * 路线：十三幺
     */
    public static final int ROUTE_THIRTEEN_ORPHANS = 2;
    /**
     * 路线：十三不靠
     */
    public static final int ROUTE_THIRTEEN_UNRELATED = 3;
    /**
     * 路线：清一色
     */
    public static final int ROUTE_PURE_SUIT = 4;
    /**
     * 路线：混一色
     */
    public static final int ROUTE_MIXED_SUIT = 5;
    /**
     * 路线：对对胡
     */
    public static final int ROUTE_ALL_TRIPLETS = 6;

    /** 工具类，禁止实例化。 */
    private AiHelper() {
    }

    /**
     * 标准型 + 七对里较好的向听（不含十三幺 / 不靠）
     */
    public static int shanten(int[] real, int meldCount, int hun) {
        return HandShape.shanten(real, meldCount, hun);
    }

    /* ------------------------------------------------------------------ */
    /* 向听与进张                                                          */
    /* ------------------------------------------------------------------ */

    /**
     * 进张数：摸到哪张牌能让向听倒退，各按牌山里还剩几张累加。
     * <p>
     * 混牌按「万能牌」算：摸到一张混牌等于 hun + 1，不占普通牌的 4 张上限。
     *
     * @param real    手牌计数（不含混牌）
     * @param visible 牌海里已经见到的牌（弃牌 + 副露），传 null 表示不扣减
     */
    public static int ukeire(int[] real, int meldCount, int hun, int hunCode, int[] visible) {
        int base = shanten(real, meldCount, hun);
        int total = 0;
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            int seen = visible == null ? 0 : visible[code];
            if (code == hunCode) {
                int left = 4 - hun - seen;
                if (left <= 0) {
                    continue;
                }
                if (shanten(real, meldCount, hun + 1) < base) {
                    total += left;
                }
                continue;
            }
            int left = 4 - real[code] - seen;
            if (left <= 0) {
                continue;
            }
            real[code]++;
            int shantenValue = shanten(real, meldCount, hun);
            real[code]--;
            if (shantenValue < base) {
                total += left;
            }
        }
        return total;
    }

    /**
     * 七对向听：6 - 对子数（混牌也能凑对）
     */
    public static int sevenPairsShanten(int[] real, int hun) {
        return Math.max(-1, 6 - Math.min(7, pairs(real) + hun));
    }

    /* ------------------------------------------------------------------ */
    /* 特殊牌型的距离                                                      */
    /* ------------------------------------------------------------------ */

    /**
     * 选一条本局该走的高分路线。
     * <p>
     * 低级不走路线；中级只在早巡、且牌型确实有希望时才靠；
     * 高级阈值更宽（异色牌多一点也敢拆）。晚巡 / 过了止损巡目一律回标准型，
     * 对应「靠不上就尽快止损」。
     */
    public static Route planRoute(AiContext context) {
        int std = HandShape.standardShanten(context.realCounts, context.meldCount, context.hun);
        Route standard = new Route(ROUTE_STANDARD, -1, std);
        if (context.level <= AiContext.LEVEL_LOW || context.late() || std <= 0) {
            return standard;
        }
        boolean high = context.level >= AiContext.LEVEL_HIGH;
        // 高级会看分数局势：领先时早点收手做标准型，落后时多给高分路线几巡
        int giveUpTurn;
        if (high) {
            giveUpTurn = AiTuning.highRouteGiveUpTurn(context);
        } else {
            giveUpTurn = AiTuning.MID_ROUTE_GIVEUP_TURN;
        }
        if (context.turn() >= giveUpTurn) {
            return standard;
        }
        // BUG-085 的「进张止损」：标准型已经一向听（或更好）时，不再为大牌拆手牌。
        // 以前只看巡目，手牌明明快成了还要硬做，等于把成牌机会让给别家。
        if (high && std <= AiTuning.HIGH_ROUTE_GIVEUP_SHANTEN) {
            return standard;
        }
        // 必须门清的三条路线只在前几巡守：过了这个巡目还没做成，就放开吃碰提速
        boolean closedRouteOpen = !high || context.turn() <= AiTuning.HIGH_CLOSED_ROUTE_TURNS;

        int total = 0;
        for (int tileCode : context.realCounts) {
            total += tileCode;
        }

        // 闭门大牌：十三幺 / 十三不靠 / 七对
        if (closedRouteOpen && context.meldCount == 0 && context.flowers == 0) {
            // 真实的特殊牌型向听，不再用「大概还差几张」估
            int orphanDist = HandShape.thirteenOrphansShanten(context.realCounts, context.hun);
            if (orphanDist <= (high ? AiTuning.HIGH_ORPHAN_MAX_DIST : AiTuning.MID_ORPHAN_MAX_DIST)) {
                return new Route(ROUTE_THIRTEEN_ORPHANS, -1, orphanDist);
            }
            int unrelDist = HandShape.thirteenUnrelatedShanten(context.realCounts, context.hun);
            if (unrelDist <= (high ? AiTuning.HIGH_UNRELATED_MAX_DIST : AiTuning.MID_UNRELATED_MAX_DIST)) {
                return new Route(ROUTE_THIRTEEN_UNRELATED, -1, unrelDist);
            }

            int seven = sevenPairsShanten(context.realCounts, context.hun);
            int minPairs = high ? AiTuning.HIGH_SEVEN_PAIRS_MIN_PAIRS : AiTuning.MID_SEVEN_PAIRS_MIN_PAIRS;
            int maxSeven = high ? AiTuning.HIGH_SEVEN_PAIRS_MAX_DIST : AiTuning.MID_SEVEN_PAIRS_MAX_DIST;
            if (pairs(context.realCounts) >= minPairs && seven <= maxSeven) {
                return new Route(ROUTE_SEVEN_PAIRS, -1, seven);
            }
        }

        // 清一色 / 混一色
        int dom = dominantSuit(context.realCounts);
        if (dom >= 0) {
            int domCount = suitCount(context.realCounts, dom);
            int offSuit = total - domCount;
            int offNoHonor = offSuit - honorCount(context.realCounts);
            int maxOff = high ? AiTuning.HIGH_SUIT_MAX_OFF : AiTuning.MID_SUIT_MAX_OFF;
            if (domCount + context.hun >= 8 && offSuit <= maxOff) {
                return new Route(ROUTE_PURE_SUIT, dom, offSuit);
            }
            if (domCount + honorCount(context.realCounts) + context.hun >= 9 && offNoHonor <= maxOff) {
                return new Route(ROUTE_MIXED_SUIT, dom, offNoHonor);
            }
        }

        // 对对胡
        int triplets = countTriplets(context.realCounts);
        if (triplets >= 2 && 3 - triplets <= 2) {
            return new Route(ROUTE_ALL_TRIPLETS, -1, 3 - triplets);
        }
        return standard;
    }

    /* ------------------------------------------------------------------ */
    /* 牌型路线规划                                                        */
    /* ------------------------------------------------------------------ */

    /**
     * 走这条路线时，这张牌额外值多少「留」。
     * 正数是舍不得打，负数是鼓励打掉（异色牌）。
     */
    public static int routeKeep(AiContext context, Route route, int code) {
        if (route == null || route.kind == ROUTE_STANDARD) {
            return 0;
        }
        int have = context.realCounts[code];
        // 十三幺 / 十三不靠一旦决定做，就要真留牌；否则每张牌都被「标准向听」拉回去，等于白规划
        int specialFactor = context.level >= AiContext.LEVEL_HIGH ? 20 : 6;
        switch (route.kind) {
            case ROUTE_SEVEN_PAIRS:
                return have >= 2 ? 8 : (have == 1 ? 3 : 0);
            case ROUTE_THIRTEEN_ORPHANS:
                return (isOrphanKind(code) ? 10 : -8) * specialFactor;
            case ROUTE_THIRTEEN_UNRELATED:
                return (Tile.isHonor(code) ? 7 : (Tile.isTerminalOrHonor(code) ? 4 : 0))
                        * specialFactor;
            case ROUTE_PURE_SUIT:
                return Tile.suit(code) == route.suit ? 10 : -9;
            case ROUTE_MIXED_SUIT:
                return Tile.suit(code) == route.suit || Tile.isHonor(code) ? 8 : -8;
            case ROUTE_ALL_TRIPLETS:
                return have >= 2 ? 8 : (Tile.isHonor(code) ? 4 : 0);
            default:
                return 0;
        }
    }

    /**
     * 这张牌参与的搭子是不是已经「两头都堵死」。
     * <p>
     * 典型场景：混牌是 7 万，手里一张 8 万一张 9 万——表面上是两面搭子，
     * 其实只等 7 万，而 7 万是混牌，没人会当普通牌打出来，这个搭子就是死的。
     * 高级 AI 会把它拆了打出去，中级只按普通牌效留。
     *
     * @return 0 正常；5 孤张；12 搭子已死（越大越该打）
     */
    public static int deadWaitPenalty(int[] real, int code, int[] visible, int hunCode) {
        if (!Tile.isNumber(code)) {
            return 0;
        }
        int rank = Tile.rank(code);
        int base = code - (rank - 1);
        boolean hasTaatsu = false;
        boolean hasLive = false;
        // 对子本身能碰、能当将，不算死
        if (real[code] >= 2) {
            hasTaatsu = true;
            hasLive = true;
        }
        for (int index = -2; index <= 2; index++) {
            if (index == 0) {
                continue;
            }
            int pr = rank + index;
            if (pr < 1 || pr > 9) {
                continue;
            }
            int partner = base + pr - 1;
            if (real[partner] <= 0) {
                continue;
            }
            hasTaatsu = true;
            int lo = Math.min(rank, pr);
            int hi = Math.max(rank, pr);
            if (hi - lo == 1) {
                // 两面 / 边张：等 lo-1 或 hi+1
                if (lo - 1 >= 1 && isLive(real, base + lo - 2, visible, hunCode)) {
                    hasLive = true;
                }
                if (hi + 1 <= 9 && isLive(real, base + hi, visible, hunCode)) {
                    hasLive = true;
                }
            } else if (hi - lo == 2) {
                // 坎张：等中间那张
                if (isLive(real, base + lo, visible, hunCode)) {
                    hasLive = true;
                }
            }
        }
        if (!hasTaatsu) {
            return 5;
        }
        return hasLive ? 0 : 12;
    }

    /* ------------------------------------------------------------------ */
    /* 搭子死活（高级提前拆无用牌）                                        */
    /* ------------------------------------------------------------------ */

    /**
     * 这张牌还能不能摸到（混牌编码视作「摸到也当万能牌用」，不算作普通补张）
     */
    private static boolean isLive(int[] real, int need, int[] visible, int hunCode) {
        if (need == hunCode) {
            return false;
        }
        int seen = visible == null ? 0 : visible[need];
        return 4 - real[need] - seen > 0;
    }

    /**
     * 牌海里已经见到的牌（四家弃牌 + 副露）。
     * <p>
     * 统计的是「桌面上看得见的」，跟谁问的都一样，所以不需要座位号——
     * 以前多的那个参数从头到尾没用上，已经去掉。
     */
    public static int[] visibleCounts(Game game) {
        int[] visible = new int[Tile.KIND_COUNT];
        for (GamePlayer gp : game.getPlayers()) {
            for (TileItem tileitem : gp.getDiscards()) {
                if (Tile.isValid(tileitem.getCode())) {
                    visible[tileitem.getCode()]++;
                }
            }
            for (Meld meld : gp.getMelds()) {
                for (TileItem tileitem : meld.getTiles()) {
                    if (Tile.isValid(tileitem.getCode())) {
                        visible[tileitem.getCode()]++;
                    }
                }
            }
        }
        return visible;
    }

    /* ------------------------------------------------------------------ */
    /* 牌海与危险度                                                        */
    /* ------------------------------------------------------------------ */

    /**
     * 对某一家来说，这张牌有多危险：0 现物、1 该家打过 / 筋、3 生字、4 完全生张。
     */
    public static int dangerAgainst(GamePlayer opponent, int code) {
        int seen = 0;
        for (TileItem tileitem : opponent.getDiscards()) {
            if (tileitem.getCode() == code) {
                seen++;
            }
        }
        if (seen >= 2) {
            return 0;
        }
        if (seen == 1) {
            return 1;
        }
        if (Tile.isHonor(code)) {
            return 3;
        }
        int suit = code / 9;
        int rank = Tile.rank(code);
        for (TileItem tileitem : opponent.getDiscards()) {
            int tileCode3 = tileitem.getCode();
            if (tileCode3 >= 27 || tileCode3 / 9 != suit) {
                continue;
            }
            int diff = Tile.rank(tileCode3) - rank;
            if (diff == 3 || diff == -3) {
                return 1;
            }
        }
        return 4;
    }

    /**
     * 只盯下家的危险度（中级：尽量不让下家胡）
     */
    public static int nextSeatDanger(Game game, int mySeat, int code) {
        GamePlayer next = game.playerOf((mySeat + 1) % 4);
        return dangerAgainst(next, code);
    }

    /**
     * 三家一起看，按威胁加权：庄家翻倍（点庄代价 ×2），已经两组副露 / 打了很多轮的，
     * 按「可能听牌」再加重；已扣听的再翻一档。
     */
    public static int threatDanger(Game game, int mySeat, int code, int[] visible) {
        int worst = 0;
        for (GamePlayer player : game.getPlayers()) {
            if (player.getSeat() == mySeat) {
                continue;
            }
            int dangerScore = dangerAgainst(player, code);
            if (dangerScore == 0) {
                continue;
            }
            if (Tile.isHonor(code) && visible != null && visible[code] >= 3) {
                dangerScore = Math.max(0, dangerScore - 1);
            } else if (Tile.isNumber(code)) {
                dangerScore = adjustBySuitTendency(player, code, dangerScore);
            }
            if (dangerScore == 0) {
                continue;
            }
            int weight = 1;
            if (player.getSeat() == game.getDealerSeat()) {
                weight *= 2;
            }
            if (player.getMelds().size() >= 2 || player.getDiscards().size() >= 8) {
                weight = weight * 3 / 2;
            }
            if (player.isTingLocked()) {
                weight *= 2;
            }
            worst = Math.max(worst, dangerScore * weight);
        }
        return worst;
    }

    /**
     * 对手这门牌打得多，越可能不要；几乎不打，越可能在憋这门
     */
    private static int adjustBySuitTendency(GamePlayer opponent, int code, int base) {
        int all = opponent.getDiscards().size();
        if (all < 6) {
            return base;
        }
        int suit = Tile.suit(code);
        int same = 0;
        for (TileItem tileitem : opponent.getDiscards()) {
            int tileCode4 = tileitem.getCode();
            if (Tile.isNumber(tileCode4) && Tile.suit(tileCode4) == suit) {
                same++;
            }
        }
        if (same * 2 >= all) {
            return Math.max(0, base - 1);
        }
        if (same <= 1) {
            return Math.min(4, base + 1);
        }
        return base;
    }

    /**
     * 这张牌在手里的牌效价值，越大越舍不得打（counts 不含混牌）
     */
    public static int keepValue(int[] real, int code) {
        int remainingCount = real[code];
        if (Tile.isHonor(code)) {
            return remainingCount >= 2 ? 6 : 0;
        }
        int tileRank = Tile.rank(code);
        int base = code - (tileRank - 1);
        int count = 0;
        if (remainingCount >= 2) {
            count += 6;
        }
        if (tileRank >= 2 && real[base + tileRank - 2] > 0) {
            count += 3;
        }
        if (tileRank <= 8 && real[base + tileRank] > 0) {
            count += 3;
        }
        if (tileRank >= 3 && real[base + tileRank - 3] > 0) {
            count += 1;
        }
        if (tileRank <= 7 && real[base + tileRank + 1] > 0) {
            count += 1;
        }
        if (tileRank == 1 || tileRank == 9) {
            count -= 1;
        }
        return count;
    }

    /* ------------------------------------------------------------------ */
    /* 保留价值                                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 房间规则带来的保留价值（中级 / 高级）：258 将、平度 8 主花色
     */
    public static int settingKeep(AiContext context, int code) {
        int count2 = 0;
        if (context.settings != null && context.settings.isRequire258()) {
            boolean has = has258PairOrHun(context.realCounts, context.hun);
            if (context.realCounts[code] >= 2 && Tile.is258(code)) {
                count2 += 10;
            } else if (!has && Tile.is258(code)) {
                count2 += 4;
            }
        }
        if (context.settings != null && context.settings.isPingDu8()) {
            int dom = dominantSuit(context.realCounts);
            if (dom >= 0 && suitCount(context.realCounts, dom) < 8 && Tile.suit(code) == dom) {
                count2 += 12;
            }
        }
        return count2;
    }

    /**
     * 低级对规则的粗糙理解：258 和平度 8 都只给很小的权重
     */
    public static int lowSettingKeep(AiContext context, int code, boolean has258) {
        int count3 = 0;
        if (has258 && context.realCounts[code] >= 2 && Tile.is258(code)) {
            count3 += 3;
        }
        if (context.settings != null && context.settings.isPingDu8()) {
            int dom = dominantSuit(context.realCounts);
            if (dom >= 0 && suitCount(context.realCounts, dom) < 8 && Tile.suit(code) == dom) {
                count3 += 2;
            }
        }
        return count3;
    }

    public static boolean has258Pair(int[] real) {
        for (int code = 0; code < 27; code++) {
            if (real[code] >= 2 && Tile.is258(code)) {
                return true;
            }
        }
        return false;
    }

    /* ------------------------------------------------------------------ */
    /* 计数小工具                                                          */
    /* ------------------------------------------------------------------ */

    /**
     * 有没有现成的 258 将，或者用混牌凑出来的 258 将
     */
    public static boolean has258PairOrHun(int[] real, int hun) {
        if (has258Pair(real)) {
            return true;
        }
        if (hun >= 2) {
            return true;
        }
        if (hun == 1) {
            for (int code = 0; code < 27; code++) {
                if (real[code] >= 1 && Tile.is258(code)) {
                    return true;
                }
            }
        }
        return false;
    }

    public static int pairs(int[] real) {
        int count4 = 0;
        for (int index2 = 0; index2 < Tile.KIND_COUNT; index2++) {
            count4 += real[index2] / 2;
        }
        return count4;
    }

    public static int countTriplets(int[] real) {
        int count5 = 0;
        for (int index3 = 0; index3 < Tile.KIND_COUNT; index3++) {
            if (real[index3] >= 3) {
                count5++;
            }
        }
        return count5;
    }

    public static int suitCount(int[] real, int suit) {
        int count6 = 0;
        for (int index4 = suit * 9; index4 < suit * 9 + 9; index4++) {
            count6 += real[index4];
        }
        return count6;
    }

    public static int honorCount(int[] real) {
        int count7 = 0;
        for (int index5 = 27; index5 < Tile.KIND_COUNT; index5++) {
            count7 += real[index5];
        }
        return count7;
    }

    /**
     * 张数最多的数牌花色，没有数牌时返回 -1
     */
    public static int dominantSuit(int[] real) {
        int best = -1;
        int bestCount = 0;
        for (int index6 = 0; index6 < 3; index6++) {
            int suitTotal = suitCount(real, index6);
            if (suitTotal > bestCount) {
                bestCount = suitTotal;
                best = index6;
            }
        }
        return best;
    }

    /**
     * 是不是十三幺用的那 13 种牌
     */
    public static boolean isOrphanKind(int code) {
        for (int tileCode2 : Tile.THIRTEEN_ORPHANS_KINDS) {
            if (tileCode2 == code) {
                return true;
            }
        }
        return false;
    }

    /**
     * 牌型路线：往哪条路做、做哪门花色、还差多远
     */
    public static final class Route {
        public final int kind;
        /**
         * 清一色 / 混一色时的主花色，其他路线为 -1
         */
        public final int suit;
        /**
         * 这条路线还差多少张牌（粗略值，不是严格向听）。
         * 只用来比较路线、以及判断「阈值内靠不上就放弃」。
         */
        public final int distance;

        Route(int kind, int suit, int distance) {
            this.kind = kind;
            this.suit = suit;
            this.distance = distance;
        }
    }
}
