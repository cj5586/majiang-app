package com.majiang.app.majiang.engine.ai;

/**
 * 高级电脑：会读牌河、算真进张、拆死搭子、优先防庄家。
 * <p>
 * 和中级相比多做四件事：
 * <ul>
 *   <li>进张按「牌海里还剩下几张」折算，别人已经打绝的牌不再当有效进张；</li>
 *   <li>三家一起读危险度，庄家的铳牌权重 ×2（点庄翻倍），可能听牌的那家再加重；</li>
 *   <li>提前拆掉「两头都堵死」的搭子——比如混牌是 7 万时，手里的 8 万 9 万只等这张
 *       没人会打的 7 万，宁可拆了打出去换活搭子；</li>
 *   <li>手牌还远时重防守，胡不了也不放炮；听牌后才把重心放回牌效；</li>
 *   <li>看累计分排名：领先时稳守、落后时更敢冲。</li>
 * </ul>
 * 高分路线同样有阈值：{@link AiHelper#planRoute} 过了止损巡目就回标准型。
 * 目标强度：让玩家明显掉分。
 *
 * @author PC
 */
public final class HighAiStrategy extends MidAiStrategy {

    @Override
    protected boolean useLiveUkeire() {
        return true;
    }

    @Override
    protected int ukeireWeight() {
        // 真进张更可信，权重给高一点
        return 7;
    }

    @Override
    protected int hunDiscardPenalty() {
        // 高级知道混牌的价值，正常绝不主动打
        return 100000;
    }

    @Override
    protected int discardBias(AiContext c, int code, int[] visible) {
        int[] seen = visible == null ? AiHelper.visibleCounts(c.game, c.seat) : visible;
        // 死搭子、孤张都给负分，鼓励优先打掉
        return AiHelper.deadWaitPenalty(c.realCounts, code, seen, c.hunCode) * 12;
    }

    @Override
    protected int defenseGuard(AiContext c, int shantenAfter, boolean aggressive) {
        int before = c.shanten();
        // 手牌越远越怕放炮；已经听牌就以和牌为主
        int guard = before >= 2 ? 26 : 7;
        // 分数局势：领先稳守（防守权重放大），落后更敢冲（权重收小）
        if (c.hasScoreSpread()) {
            if (c.rank() == 0) {
                guard = guard * 4 / 3;
            } else if (c.rank() == 3) {
                guard = guard * 2 / 3;
            }
        }
        return aggressive ? guard / 2 : guard;
    }

    @Override
    protected int dangerFor(AiContext c, int code) {
        // 三家一起看，庄家 ×2，可能听牌的加重
        return AiHelper.threatDanger(c.game, c.seat, code);
    }

    @Override
    protected boolean isAggressive(AiContext c, int before) {
        // 落后时手牌不远就主动抢分；领先时只靠荒庄翻倍才冒险
        if (c.hasScoreSpread() && c.rank() >= 2 && before <= 2) {
            return true;
        }
        return c.settings != null && c.settings.isHuangZhuangDouble() && before <= 1;
    }

    @Override
    protected boolean shouldBuGang(AiContext c, int code) {
        if (c.isDealer()) {
            return true;
        }
        boolean middle = com.majiang.app.majiang.rule.Tile.isNumber(code)
                && com.majiang.app.majiang.rule.Tile.rank(code) >= 3
                && com.majiang.app.majiang.rule.Tile.rank(code) <= 7;
        // 高级更谨慎：中张补杠在手牌还差两张时就先缓一缓
        return !(middle && c.shanten() <= 2);
    }

    @Override
    protected boolean allowChiByLevel(AiContext c, int after) {
        // 手牌还远时少吃，留住门清做清一色 / 碰碰胡
        return after <= 1 || c.meldCount <= 1;
    }
}
