package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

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
 *   <li>看累计分排名：领先时稳守、落后时更敢冲；</li>
 *   <li>大幅领先时可以让掉小牌等自摸；牌墙见底会冲海底捞。</li>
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
        // 真进张更可信，权重给高一点（数值统一在 AiTuning）
        return AiTuning.HIGH_UKEIRE_WEIGHT;
    }

    @Override
    protected int hunDiscardPenalty() {
        // 高级知道混牌的价值，正常绝不主动打
        return 100000;
    }

    @Override
    protected int discardBias(AiContext context, int code, int[] visible) {
        int[] seen = visible == null ? AiHelper.visibleCounts(context.game) : visible;
        // 死搭子、孤张都给负分，鼓励优先打掉
        return AiHelper.deadWaitPenalty(context.realCounts, code, seen, context.hunCode) * 12;
    }

    @Override
    protected int defenseGuard(AiContext context, int shantenAfter, boolean aggressive) {
        int before = context.shanten();
        // 手牌越远越怕放炮；已经听牌就以和牌为主
        // BUG-085：远端 guard 从 26 收到 14，否则「危险度×guard」能压过 0.3 向听，
        // 高级把智力全花在躲炮上，实测中→高没有任何优势
        int guard = before >= 2 ? AiTuning.HIGH_GUARD_FAR : AiTuning.HIGH_GUARD_NEAR;
        // 分数局势：领先稳守（防守权重放大），落后更敢冲（权重收小）
        if (context.hasScoreSpread()) {
            if (context.rank() == 0) {
                guard = guard * AiTuning.HIGH_GUARD_LEAD_NUM / AiTuning.HIGH_GUARD_LEAD_DEN;
            } else if (context.rank() == 3) {
                guard = guard * AiTuning.HIGH_GUARD_LAST_NUM / AiTuning.HIGH_GUARD_LAST_DEN;
            }
        }
        // 最后几巡：海底捞 +5，先把牌做完，防守让一半
        if (context.wallLeft <= AiTuning.HIGH_WALL_END) {
            guard = Math.max(1, guard / 2);
        }
        return aggressive ? guard / 2 : guard;
    }

    @Override
    protected int dangerFor(AiContext context, int code, int[] visible) {
        // 三家一起看，庄家 ×2，可能听牌的加重；再按牌河剩余和对手舍牌倾向微调
        return AiHelper.threatDanger(context.game, context.seat, code, visible);
    }

    @Override
    protected boolean isAggressive(AiContext context, int before) {
        // 落后时手牌不远就主动抢分；领先时只靠荒庄翻倍才冒险
        if (context.hasScoreSpread() && context.rank() >= 2 && before <= 2) {
            return true;
        }
        // 牌墙见底：冲海底捞，手牌只要不远就进攻
        if (context.wallLeft <= 8 && before <= 1) {
            return true;
        }
        return context.settings != null && context.settings.isHuangZhuangDouble() && before <= 1;
    }

    @Override
    protected boolean shouldBuGang(AiContext context, int code) {
        if (context.isDealer()) {
            return true;
        }
        boolean middle = Tile.isNumber(code)
                && Tile.rank(code) >= 3
                && Tile.rank(code) <= 7;
        // 高级更谨慎：中张补杠在手牌还差两张时就先缓一缓
        // BUG-085：杠分当场结清，缓一手等于白送；线收紧到和中级一样（≤1 才缓）
        return !(middle && context.shanten() <= AiTuning.HIGH_BUGANG_MAX_SHANTEN);
    }

    @Override
    protected boolean allowChiByLevel(AiContext context, int after) {
        // 手牌还远时少吃，留住门清做清一色 / 碰碰胡
        return after <= 1 || context.meldCount <= 1;
    }

    /**
     * 让牌：只在「已经大幅领先、胡的又是小牌、还是早巡、不是庄家的炮」时，
     * 放掉别人点的小胡，等自摸多收两家。其余情况（尤其抢杠胡 +5）照胡。
     * <p>
     * 让牌本身是负期望操作，条件刻意收得很窄；不满足任何一条都直接胡。
     */
    @Override
    public boolean shouldYieldWin(AiContext context) {
        // BUG-085：让牌是负期望（下面这套条件原来就写着「刻意收得很窄」，实测还是亏），
        // 默认整条关掉，只在调参做 A/B 时打开
        if (!AiTuning.HIGH_YIELD_WIN) {
            return false;
        }
        if (!context.opts.contains(Action.Type.PASS)) {
            return false;
        }
        // 抢杠胡 +5，不让
        if (context.game.isQiangGangWindow()) {
            return false;
        }
        int from = context.game.pendingDiscardSeat();
        // 自摸 / 庄家点炮 / 自己坐庄：都不让
        if (from < 0 || from == context.dealerSeat || context.isDealer()) {
            return false;
        }
        if (!context.hasScoreSpread() || context.rank() != 0) {
            return false;
        }
        // 晚巡先把到手的分拿住，不赌自摸
        if (context.late()) {
            return false;
        }
        if (leadOverSecond(context) < 10) {
            return false;
        }
        WinInfo info = context.game.checkWinWith(context.seat,
                new TileItem(-1, context.game.pendingCode()), false, false);
        // 只让很小的屁胡，大牌照胡
        return info != null && info.isWin() && info.getScore() <= 6;
    }

    /**
     * 算「我离胡牌比第二名近多少」，用来决定要不要冒险抢攻。
     *
     * @param c 当前座位的只读视图
     * @return 领先步数，负数表示落后
     */
    private int leadOverSecond(AiContext context) {
        int second = Integer.MIN_VALUE;
        for (GamePlayer player : context.game.getPlayers()) {
            if (player.getSeat() != context.seat) {
                second = Math.max(second, player.getTotalScore());
            }
        }
        return context.me.getTotalScore() - second;
    }
}
