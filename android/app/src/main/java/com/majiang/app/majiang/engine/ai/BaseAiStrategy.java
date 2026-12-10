package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.rule.HandAnalyzer;
import com.majiang.app.majiang.rule.NiuRules;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.List;

/**
 * 三档电脑共用的决策流程：扭花 → 扭牌 → 续扭 / 换混 → 杠 → 扣听 → 出牌。
 * <p>
 * 这里只写「先做什么、后做什么」的顺序和通用的取舍，具体差异留给子类覆盖：
 * <ul>
 *   <li>低级覆盖成「见花就扭、能扭就扭、见杠就杠、有碰就碰」；</li>
 *   <li>中级 / 高级走这里的通用逻辑（暗花等待、补牌型门槛、混牌参与扭牌、庄家加权）；</li>
 *   <li>高级在 {@link HighAiStrategy} 里再加重牌河、真进张、拆死搭子。</li>
 * </ul>
 *
 * @author PC
 */
public abstract class BaseAiStrategy implements AiStrategy {

    /* ------------------------------------------------------------------ */
    /* 出牌回合                                                            */
    /* ------------------------------------------------------------------ */

    @Override
    public Action decideTurn(AiContext context) {
        // 扣听了就是「摸什么打什么」，不挑牌
        if (context.me.isTingLocked()) {
            TileItem last = context.game.getLastDrawTile();
            if (last != null && context.me.getHand().contains(last)) {
                return Action.discard(last.getId());
            }
        }
        // 扭花：中 / 高级早巡单张花留着等暗花，晚巡再单扭止损
        if (context.opts.contains(Action.Type.NIU_HUA) && shouldNiuHua(context)) {
            return Action.of(Action.Type.NIU_HUA);
        }
        // 扭牌：补牌型（四风）门槛低，非补牌型（幺鸡东南 / 中发白）门槛高
        if (context.opts.contains(Action.Type.NIU_WIND)
                && niuWorthwhile(context, NiuRules.WIND4, true)) {
            return Action.of(Action.Type.NIU_WIND);
        }
        if (context.opts.contains(Action.Type.NIU_JI_DONG_NAN)
                && niuWorthwhile(context, NiuRules.JI_DONG_NAN, false)) {
            return Action.of(Action.Type.NIU_JI_DONG_NAN);
        }
        if (context.opts.contains(Action.Type.NIU_ZFB)
                && niuWorthwhile(context, NiuRules.ZFB, false)) {
            return Action.of(Action.Type.NIU_ZFB);
        }
        // 续扭 / 换回混牌：摸到扭出去的那张真牌，把混牌换回手里，手牌张数不变
        if (context.opts.contains(Action.Type.NIU_MORE)) {
            List<Integer> more = context.game.niuMoreCodes(context.seat);
            if (!more.isEmpty()) {
                return Action.code(Action.Type.NIU_MORE, more.get(0));
            }
        }
        // 暗杠：杠分当场结清，庄家翻倍，庄家更愿意开
        List<Integer> anGangs = context.game.anGangCodes(context.seat);
        if (!anGangs.isEmpty() && shouldAnGang(context, anGangs.get(0))) {
            return Action.code(Action.Type.AN_GANG, anGangs.get(0));
        }
        // 续杠：中 / 高级要权衡暴露牌型与抢杠风险
        List<Integer> buGangs = context.game.buGangCodes(context.seat);
        if (!buGangs.isEmpty() && shouldBuGang(context, buGangs.get(0))) {
            return Action.code(Action.Type.BU_GANG, buGangs.get(0));
        }
        // 扣听：低级听就扣，中 / 高级听口太窄不锁死手牌
        if (context.opts.contains(Action.Type.TING)) {
            Action ting = tryKouTing(context, minTingTiles());
            if (ting != null) {
                return ting;
            }
        }
        return chooseDiscard(context);
    }

    /**
     * 花牌要不要扭。
     * <p>
     * 中级 / 高级：两张一起扭是暗花（每家 2 分），明显比单扭（每家 1 分）划算，
     * 所以早巡单张花先留着等第二张；牌墙不足三分之一还没等到，再单扭止损。
     * 缺将且春夏都在的时候，留着做花将（花将不受 258 限制）。
     */
    protected boolean shouldNiuHua(AiContext context) {
        if (keepFlowerForPair(context)) {
            return false;
        }
        if (context.flowers >= 2) {
            return true;
        }
        return context.late();
    }

    /**
     * 缺将、没有混牌、春夏都在手里：留着做将，不扭
     */
    protected boolean keepFlowerForPair(AiContext context) {
        if (context.settings == null || !context.settings.isRequire258() || context.hun > 0) {
            return false;
        }
        boolean spring = false;
        boolean summer = false;
        for (TileItem tile : context.me.getFlowers()) {
            if (tile.getCode() == Tile.FLOWER_SPRING) {
                spring = true;
            } else if (tile.getCode() == Tile.FLOWER_SUMMER) {
                summer = true;
            }
        }
        return spring && summer && !AiHelper.has258Pair(context.realCounts);
    }

    /**
     * 扭这组牌值不值：把这组字牌从手牌里拿掉、当成一副副露，看向听会不会倒退。
     * <p>
     * 缺的牌可以由混牌顶位（{@link NiuRules#pick} 允许），但要算进成本：
     * 中 / 高级最多只用一张混牌去扭（{@link #maxHunPerNiu}），
     * 两张混牌顶一副字牌太亏。
     *
     * @param tailDraw 是否是「补一张牌」的扭法（四风扭），价值比净减三张的扭法高
     */
    protected boolean niuWorthwhile(AiContext context, int[] combo, boolean tailDraw) {
        int[] real = context.realCounts.clone();
        int missing = 0;
        int realUsed = 0;
        for (int code : combo) {
            if (real[code] > 0) {
                real[code]--;
                realUsed++;
            } else {
                missing++;
            }
        }
        // 不能整组都用混牌凑
        if (realUsed == 0) {
            return false;
        }
        if (missing > maxHunPerNiu(context, tailDraw) || missing > context.hun) {
            return false;
        }
        int before = AiHelper.shanten(context.realCounts, context.meldCount, context.hun);
        int after = AiHelper.shanten(real, context.meldCount + 1, context.hun - missing);
        if (tailDraw) {
            // 四风扭：补一张牌、手牌总数不变，价值最高，不倒退就扭
            return after <= before;
        }
        // 幺鸡东南 / 中发白：手牌净减三张，必须真的让向听进步
        if (after < before) {
            return true;
        }
        // 庄家杠 / 花 / 胡都翻倍，副露还少的时候可以宽一点
        return context.isDealer() && context.meldCount < 2;
    }

    /**
     * 这组扭牌最多允许用几张混牌顶位
     */
    protected int maxHunPerNiu(AiContext context, boolean tailDraw) {
        return 1;
    }

    /**
     * 暗杠值不值（中 / 高级）：杠完向听不倒退才杠
     */
    protected boolean shouldAnGang(AiContext context, int code) {
        int[] real = context.realCounts.clone();
        real[code] -= 4;
        if (real[code] < 0) {
            return false;
        }
        int before = context.shanten();
        int after = AiHelper.shanten(real, context.meldCount + 1, context.hun);
        return after <= before;
    }

    /**
     * 续杠（补杠）值不值。
     * <p>
     * 杠分当场结清（庄家翻倍），但补杠会亮出第四张、有被抢杠的风险。
     * 中级：手牌快听牌时，中张牌的补杠先缓一缓；庄家收益翻倍，照杠。
     */
    protected boolean shouldBuGang(AiContext context, int code) {
        if (context.isDealer()) {
            return true;
        }
        boolean middle = Tile.isNumber(code)
                && Tile.rank(code) >= 3 && Tile.rank(code) <= 7;
        return !(middle && context.shanten() <= 1);
    }

    /**
     * 扣听至少要听几张牌才锁手牌
     */
    protected int minTingTiles() {
        return 2;
    }

    /**
     * 试扣听：哪张打出去能听、且听口够宽
     */
    protected Action tryKouTing(AiContext context, int minTing) {
        for (TileItem tile : context.me.getHand()) {
            if (Tile.isFlower(tile.getCode())) {
                continue;
            }
            int[] after = context.counts.clone();
            boolean isHun = tile.getCode() == context.hunCode;
            after[tile.getCode()]--;
            int afterHun = context.hun - (isHun ? 1 : 0);
            List<Integer> ting = HandAnalyzer.tingTiles(
                    after, context.flowers, context.me.getMelds(), afterHun, context.settings);
            if (ting.size() < minTing) {
                continue;
            }
            Action action = Action.of(Action.Type.TING);
            action.setTileId(tile.getId());
            return action;
        }
        return null;
    }

    /* ------------------------------------------------------------------ */
    /* 响应（吃 / 碰 / 杠）                                                */
    /* ------------------------------------------------------------------ */

    @Override
    public Action decideResponse(AiContext context) {
        int code = context.game.pendingCode();
        int current = context.shanten();
        boolean had258 = context.settings != null && context.settings.isRequire258()
                && AiHelper.has258PairOrHun(context.realCounts, context.hun);
        if (context.opts.contains(Action.Type.GANG) && allowResponseGang(context, code, current)) {
            return Action.code(Action.Type.GANG, code);
        }
        if (context.opts.contains(Action.Type.PENG) && allowPeng(context, code, current, had258)) {
            return Action.of(Action.Type.PENG);
        }
        Action chi = chooseChi(context, code, current, had258);
        if (chi != null) {
            return chi;
        }
        return Action.of(Action.Type.PASS);
    }

    protected boolean allowResponseGang(AiContext context, int code, int current) {
        if (!routeAllowsMeld(context, code)) {
            return false;
        }
        int[] real = context.realCounts.clone();
        if (real[code] < 3) {
            return false;
        }
        real[code] -= 3;
        int after = AiHelper.shanten(real, context.meldCount + 1, context.hun);
        if (after < current) {
            return true;
        }
        if (context.meldCount <= 2) {
            return true;
        }
        return context.isDealer() && after <= current;
    }

    protected boolean allowPeng(AiContext context, int code, int current, boolean had258) {
        if (!routeAllowsMeld(context, code)) {
            return false;
        }
        int[] real = context.realCounts.clone();
        if (real[code] < 2) {
            return false;
        }
        real[code] -= 2;
        int after = AiHelper.shanten(real, context.meldCount + 1, context.hun);
        if (after < current && !breaks258(real, context, had258)) {
            return true;
        }
        // 已有三副露：再碰就是四副露 + 单吊，胡了有手把一 +5
        if (context.meldCount == 3 && after <= current && !breaks258(real, context, had258)) {
            return true;
        }
        // 已经有两组以上刻子、手牌也近了，才往碰碰胡靠
        return current <= 1 && context.meldCount >= 2
                && AiHelper.countTriplets(real) >= 2;
    }

    protected Action chooseChi(AiContext context, int code, int current, boolean had258) {
        if (!routeAllowsMeld(context, code)) {
            return null;
        }
        List<int[]> combos = context.game.chiOptions(context.seat);
        int best = 99;
        int bestIdx = -1;
        for (int index = 0; index < combos.size(); index++) {
            int[] real = context.realCounts.clone();
            int firstTileCode = combos.get(index)[0];
            int secondTileCode = combos.get(index)[1];
            if (real[firstTileCode] <= 0 || real[secondTileCode] <= 0) {
                continue;
            }
            real[firstTileCode]--;
            real[secondTileCode]--;
            if (breaks258(real, context, had258)) {
                continue;
            }
            int shantenValue = AiHelper.shanten(real, context.meldCount + 1, context.hun);
            if (shantenValue < best) {
                best = shantenValue;
                bestIdx = index;
            }
        }
        if (bestIdx >= 0 && (best < current || (context.meldCount == 3 && best <= current))
                && allowChiByLevel(context, best)) {
            return Action.chi(bestIdx);
        }
        return null;
    }

    /**
     * 高级手牌还远时少吃，留住门清做清一色 / 碰碰胡
     */
    protected boolean allowChiByLevel(AiContext context, int after) {
        return true;
    }

    /**
     * 打之前有 258 将、打完就没了：中 / 高级不干这种拆将的事
     */
    protected boolean breaks258(int[] after, AiContext context, boolean had258) {
        return had258 && !AiHelper.has258PairOrHun(after, context.hun);
    }

    /**
     * 往高分路线走的时候，吃碰杠会不会把这手牌拆散。
     * 七对 / 十三幺 / 十三不靠必须门清，一律不吃碰；清一色只要本门牌。
     */
    protected boolean routeAllowsMeld(AiContext context, int code) {
        AiHelper.Route route = AiHelper.planRoute(context);
        switch (route.kind) {
            case AiHelper.ROUTE_SEVEN_PAIRS:
            case AiHelper.ROUTE_THIRTEEN_ORPHANS:
            case AiHelper.ROUTE_THIRTEEN_UNRELATED:
                return false;
            case AiHelper.ROUTE_PURE_SUIT:
                return Tile.suit(code) == route.suit;
            case AiHelper.ROUTE_MIXED_SUIT:
                return Tile.suit(code) == route.suit || Tile.isHonor(code);
            default:
                return true;
        }
    }

    /* ------------------------------------------------------------------ */
    /* 出牌（中级通用，低级与高级各自覆盖取舍）                            */
    /* ------------------------------------------------------------------ */

    protected Action chooseDiscard(AiContext context) {
        AiHelper.Route route = AiHelper.planRoute(context);
        int[] visible = useLiveUkeire() ? AiHelper.visibleCounts(context.game) : null;
        int before = context.shanten();
        boolean aggressive = isAggressive(context, before);
        int bestScore = Integer.MAX_VALUE;
        TileItem best = null;
        boolean[] seen = new boolean[Tile.KIND_COUNT];
        for (TileItem tile : context.me.getHand()) {
            int code = tile.getCode();
            if (Tile.isFlower(code) || seen[code]) {
                continue;
            }
            seen[code] = true;
            int[] real = context.realCounts.clone();
            int hunLeft = context.hun;
            if (code == context.hunCode) {
                hunLeft--;
            } else {
                real[code]--;
            }
            int sh = AiHelper.shanten(real, context.meldCount, hunLeft);
            int uke = AiHelper.ukeire(real, context.meldCount, hunLeft, context.hunCode, visible);
            int keep = AiHelper.keepValue(context.realCounts, code)
                    + AiHelper.settingKeep(context, code)
                    + AiHelper.routeKeep(context, route, code);
            int score = sh * 1000 - uke * ukeireWeight() - keep;
            if (code == context.hunCode) {
                score += hunDiscardPenalty();
            }
            // 高级提前拆死搭子：扣分让这张牌更愿意被打出去
            score -= discardBias(context, code, visible);
            int guard = defenseGuard(context, sh, aggressive);
            if (guard > 0) {
                score += dangerFor(context, code, visible) * guard;
            }
            if (score < bestScore) {
                bestScore = score;
                best = tile;
            }
        }
        if (best == null && !context.me.getHand().isEmpty()) {
            best = context.me.getHand().get(0);
        }
        return best == null ? null : Action.discard(best.getId());
    }

    /**
     * 高级：进张按牌海里还剩几张算
     */
    protected boolean useLiveUkeire() {
        return false;
    }

    protected int ukeireWeight() {
        return AiTuning.MID_UKEIRE_WEIGHT;
    }

    /**
     * 打混牌的惩罚：混牌是万能牌，正常都留着；低级另有「新手失误」池
     */
    protected int hunDiscardPenalty() {
        return 4000;
    }

    /**
     * 正数 = 更愿意打掉这张（高级拆死搭子用）
     */
    protected int discardBias(AiContext context, int code, int[] visible) {
        return 0;
    }

    /**
     * 防守权重：手牌越远越该防；荒庄翻倍自己又快听牌时，进攻优先
     */
    protected int defenseGuard(AiContext context, int shantenAfter, boolean aggressive) {
        int guard = context.shanten() >= 3 ? AiTuning.MID_GUARD_FAR : 0;
        return aggressive ? guard / 2 : guard;
    }

    protected int dangerFor(AiContext context, int code, int[] visible) {
        return AiHelper.nextSeatDanger(context.game, context.seat, code);
    }

    protected boolean isAggressive(AiContext context, int before) {
        return context.settings != null && context.settings.isHuangZhuangDouble() && before <= 2;
    }
}
