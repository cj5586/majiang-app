package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import java.util.Set;

/**
 * 电脑做一次决策时用到的只读上下文。
 * <p>
 * 以前 {@code Ai} 里每个方法都要重新摸一遍手牌、混牌、牌墙剩余、庄家座位，
 * 参数一长串，读代码得来回翻。这里统一在开头算一次，策略类只读字段。
 *
 * @author PC
 */
public final class AiContext {

    /**
     * 难度：低级
     */
    public static final int LEVEL_LOW = 0;
    /**
     * 难度：中级
     */
    public static final int LEVEL_MID = 1;
    /**
     * 难度：高级
     */
    public static final int LEVEL_HIGH = 2;

    /**
     * 一副牌墙的总张数（136 普通牌 + 春夏两张花）
     */
    private static final int WALL_TILES = 138;

    public final Game game;
    public final GamePlayer me;
    public final Set<Action.Type> opts;
    public final GameSettings settings;

    /**
     * 难度：{@link #LEVEL_LOW} / {@link #LEVEL_MID} / {@link #LEVEL_HIGH}
     */
    public final int level;
    public final int seat;
    public final int dealerSeat;

    /**
     * 手牌计数：含混牌（混牌按牌面记在 hunCode 上），不含花牌
     */
    public final int[] counts;
    /**
     * 手牌计数：不含混牌、不含花牌。算向听、进张、牌型都用这个 + {@link #hun}
     */
    public final int[] realCounts;

    public final int meldCount;
    /**
     * 混牌张数
     */
    public final int hun;
    /**
     * 本局混牌编码，没启用混牌时为 -1
     */
    public final int hunCode;
    /**
     * 手里还没扭出去的花牌张数
     */
    public final int flowers;
    /**
     * 牌墙剩余张数
     */
    public final int wallLeft;
    /**
     * 四家已经打出的牌合计，用来估算巡目
     */
    public final int discardCount;

    /**
     * 为某一座位建一份「出牌时能看到什么」的只读视图，电脑只看这份数据做决定。
     *
     * @param game       当前牌局
     * @param seat       要做决定的座位号
     * @param opts       这一手允许的动作
     */
    private AiContext(Game game, int seat, Set<Action.Type> opts) {
        this.game = game;
        this.me = game.playerOf(seat);
        this.opts = opts;
        this.settings = game.getSettings();
        this.level = levelOf(me.getAiLevelOverride(), settings);
        this.seat = seat;
        this.dealerSeat = game.getDealerSeat();
        this.hunCode = settings != null && settings.isHunEnabled() ? game.getHunCode() : -1;
        this.counts = me.counts();
        this.realCounts = me.counts(hunCode);
        this.meldCount = me.getMelds().size();
        this.hun = hunCode >= 0 ? me.hunCount(hunCode) : 0;
        this.flowers = me.getFlowers().size();
        this.wallLeft = game.getWall() == null ? 0 : game.getWall().remaining();
        int count = 0;
        for (GamePlayer player : game.getPlayers()) {
            count += player.getDiscards().size();
        }
        this.discardCount = count;
    }

    public static AiContext of(Game game, int seat, Set<Action.Type> opts) {
        return new AiContext(game, seat, opts);
    }

    /**
     * 这一座的难度：单座覆盖优先，其次整个房间的设置，都没写就按中级。
     * <p>
     * BUG-085：以前只读 {@code settings.aiLevel}，四家只能同档，强度回归做不了；
     * 现在单座覆盖只为台架和调试存在，正常对局不设就是 null，走房间设置。
     */
    private static int levelOf(String override, GameSettings settings) {
        String value = override != null && !override.isEmpty()
                ? override
                : (settings == null ? null : settings.getAiLevel());
        if ("low".equalsIgnoreCase(value)) {
            return LEVEL_LOW;
        }
        if ("high".equalsIgnoreCase(value)) {
            return LEVEL_HIGH;
        }
        return LEVEL_MID;
    }

    /**
     * 自己是不是庄家（庄家翻倍：杠 / 花 / 胡的进出都 ×2）
     */
    public boolean isDealer() {
        return seat == dealerSeat;
    }

    /**
     * 下家座位（出牌时最该防的那一家）
     */
    public int nextSeat() {
        return (seat + 1) % 4;
    }

    /**
     * 手牌标准型 + 七对里较好的向听数
     */
    public int shanten() {
        return AiHelper.shanten(realCounts, meldCount, hun);
    }

    /**
     * 已经打了大约几巡（四家弃牌数 ÷ 4）
     */
    public int turn() {
        return discardCount / 4;
    }

    /**
     * 当前累计分的排名，0 = 第一，3 = 最后。
     * <p>
     * 高级电脑据此调整攻守：领先稳守，落后激进。
     */
    public int rank() {
        int my = me.getTotalScore();
        int rank = 0;
        for (GamePlayer player : game.getPlayers()) {
            if (player.getSeat() != seat && player.getTotalScore() > my) {
                rank++;
            }
        }
        return rank;
    }

    /**
     * 分数有没有真的拉开：四家都 0 分（刚开局）时不算领先或落后。
     * <p>
     * 没拉开就按中性策略打，别让高级电脑一开局就以为自己是第一名开始龟缩。
     */
    public boolean hasScoreSpread() {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (GamePlayer player : game.getPlayers()) {
            min = Math.min(min, player.getTotalScore());
            max = Math.max(max, player.getTotalScore());
        }
        return max - min >= 5;
    }

    /**
     * 早巡：牌墙还没进最后三分之一
     */
    public boolean early() {
        return wallLeft * 3 >= WALL_TILES;
    }

    /**
     * 晚巡：牌墙不足三分之一，该止损 / 单扭花就别再等了
     */
    public boolean late() {
        return !early();
    }
}
