package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.List;

/**
 * 低级电脑：新手陪练。
 * <p>
 * 目标不是强，而是「会犯新手错误」：见碰就碰、见吃就吃、能杠就杠、能扭就扭，
 * 258 将和平度 8 只是模糊记得；早巡还会把混牌当普通牌随手打出去。
 * 玩家打低级应该能慢慢赚分，所以这里刻意不防守、不记牌。
 * <p>
 * 随机一律走这一局自带的 {@code game.getRandom()}：以前用 {@code ThreadLocalRandom}，
 * 同一个种子跑两遍出牌序列不一样，压测里「某一局卡住」根本复现不出来。
 *
 * @author PC
 */
public final class LowAiStrategy extends BaseAiStrategy {

    /**
     * 随手乱打一张的概率（新手漏看牌效）
     */
    private static final int RANDOM_RATE = 20;
    /**
     * 在乱打里，把混牌当普通牌打掉的概率——典型的新手失误
     */
    private static final int HUN_MISTAKE_RATE = 12;
    /**
     * 完全忘记 258 / 平度 8 的概率
     */
    private static final int FORGET_RULE_RATE = 40;

    @Override
    protected Action chooseDiscard(AiContext context) {
        List<TileItem> candidates = new ArrayList<>();
        for (TileItem tileitem : context.me.getHand()) {
            if (!Tile.isFlower(tileitem.getCode())) {
                candidates.add(tileitem);
            }
        }
        if (candidates.isEmpty()) {
            return context.me.getHand().isEmpty()
                    ? null : Action.discard(context.me.getHand().get(0).getId());
        }
        int roll = context.game.getRandom().nextInt(100);
        if (roll < RANDOM_RATE) {
            // 一小部分是「不知道混牌值钱」，直接把万能牌打出去
            if (roll < HUN_MISTAKE_RATE) {
                for (TileItem tileitem : candidates) {
                    if (tileitem.getCode() == context.hunCode) {
                        return Action.discard(tileitem.getId());
                    }
                }
            }
            List<TileItem> pool = new ArrayList<>();
            for (TileItem tileitem : candidates) {
                if (tileitem.getCode() != context.hunCode) {
                    pool.add(tileitem);
                }
            }
            if (pool.isEmpty()) {
                pool = candidates;
            }
            return Action.discard(pool.get(context.game.getRandom().nextInt(pool.size())).getId());
        }

        boolean has258 = AiHelper.has258Pair(context.realCounts);
        boolean forgetRule = context.game.getRandom().nextInt(100) < FORGET_RULE_RATE;
        int bestShanten = Integer.MAX_VALUE;
        int bestKeep = Integer.MAX_VALUE;
        TileItem best = null;
        for (TileItem tileitem : candidates) {
            int code = tileitem.getCode();
            int[] real = context.realCounts.clone();
            int hunLeft = context.hun;
            if (code == context.hunCode) {
                hunLeft--;
            } else {
                real[code]--;
            }
            int shanten = AiHelper.shanten(real, context.meldCount, hunLeft);
            int keep = AiHelper.keepValue(context.realCounts, code);
            if (!forgetRule) {
                keep += AiHelper.lowSettingKeep(context, code, has258);
            }
            // 正常选牌不会主动打混牌（随手乱打那 20% 已经单独处理）
            if (code == context.hunCode) {
                shanten += 1000;
            }
            if (shanten < bestShanten || (shanten == bestShanten && keep < bestKeep)) {
                bestShanten = shanten;
                bestKeep = keep;
                best = tileitem;
            }
        }
        return Action.discard(best == null ? candidates.get(0).getId() : best.getId());
    }

    /**
     * 低级：有副露机会就要，不判断牌型好坏
     */
    @Override
    public Action decideResponse(AiContext context) {
        if (context.opts.contains(Action.Type.GANG)) {
            return Action.code(Action.Type.GANG, context.game.pendingCode());
        }
        if (context.opts.contains(Action.Type.PENG)) {
            return Action.of(Action.Type.PENG);
        }
        if (context.opts.contains(Action.Type.CHI)) {
            List<int[]> combos = context.game.chiOptions(context.seat);
            if (!combos.isEmpty()) {
                return Action.chi(0);
            }
        }
        return Action.of(Action.Type.PASS);
    }

    @Override
    protected boolean shouldNiuHua(AiContext context) {
        return true;
    }

    @Override
    protected boolean niuWorthwhile(AiContext context, int[] combo, boolean tailDraw) {
        return true;
    }

    @Override
    protected int maxHunPerNiu(AiContext context, boolean tailDraw) {
        return Integer.MAX_VALUE;
    }

    @Override
    protected boolean shouldAnGang(AiContext context, int code) {
        return true;
    }

    @Override
    protected boolean shouldBuGang(AiContext context, int code) {
        return true;
    }

    @Override
    protected int minTingTiles() {
        return 1;
    }
}
