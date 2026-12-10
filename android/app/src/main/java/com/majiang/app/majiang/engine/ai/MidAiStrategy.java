package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.rule.Tile;

/**
 * 中级电脑：会算牌效、记得 258 将，也会看下家。
 * <p>
 * 具体表现为：
 * <ul>
 *   <li>混牌可以拿来顶扭牌缺的那一张，但最多一张，绝不拿多张混牌去扭；</li>
 *   <li>出牌时读下家的舍牌：手牌差就挑下家打过的牌、字牌，尽量不喂下家；</li>
 *   <li>起手同花色集中 / 对子多时，往清一色、七对、碰碰胡这些高分路线靠；
 *       但路线只在早巡、且「还差得不多」时走，过了 {@link AiHelper#planRoute} 的止损巡目
 *       就回标准型，不硬做大牌；</li>
 *   <li>吃碰杠前先看会不会拆掉正在做的高分路线（七对、十三幺一律不吃碰）；</li>
 *   <li>荒庄翻倍时也知道下一局分更大，稍微提高进攻性（{@link #isAggressive}）。</li>
 * </ul>
 * 目标强度：和玩家大致持平。
 *
 * @author PC
 */
public class MidAiStrategy extends BaseAiStrategy {

    @Override
    protected int hunDiscardPenalty() {
        // 混牌不是绝对不能打，但正常牌效下轮不到它
        return 3000;
    }

    @Override
    protected int defenseGuard(AiContext context, int shantenAfter, boolean aggressive) {
        int before = context.shanten();
        int guard;
        if (before >= 3) {
            guard = AiTuning.MID_GUARD_FAR;
        } else if (before == 2) {
            guard = AiTuning.MID_GUARD_MID;
        } else {
            guard = 0;
        }
        // 荒庄翻倍：进攻收益更高，防守让一半
        return aggressive ? guard / 2 : guard;
    }

    @Override
    protected int dangerFor(AiContext context, int code, int[] visible) {
        // 中级只盯下家：尽量让下家胡不了
        return AiHelper.nextSeatDanger(context.game, context.seat, code);
    }

    @Override
    protected boolean isAggressive(AiContext context, int before) {
        // 中级也利用荒庄翻倍：手牌不算太远时更积极
        return context.settings != null && context.settings.isHuangZhuangDouble() && before <= 2;
    }

    @Override
    protected boolean shouldBuGang(AiContext context, int code) {
        // 中张补杠亮给三家看、还可能被抢杠；手牌快听牌时先不杠（庄家杠分翻倍，照杠）
        if (context.isDealer()) {
            return true;
        }
        boolean middle = Tile.isNumber(code)
                && Tile.rank(code) >= 3
                && Tile.rank(code) <= 7;
        return !(middle && context.shanten() <= 1);
    }
}
