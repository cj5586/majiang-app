package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.ai.AiContext;
import com.majiang.app.majiang.engine.ai.AiStrategy;
import com.majiang.app.majiang.engine.ai.HighAiStrategy;
import com.majiang.app.majiang.engine.ai.LowAiStrategy;
import com.majiang.app.majiang.engine.ai.MidAiStrategy;

import java.util.Set;

/**
 * 电脑玩家的门面：只负责「这一手轮到谁、该用哪一档策略」。
 * <p>
 * 具体的规则取舍按难度拆在 {@code engine.ai} 包里：
 * <ul>
 *   <li>{@link LowAiStrategy}：新手陪练，会犯低级错误；</li>
 *   <li>{@link MidAiStrategy}：牌效 + 258 将 + 下家防守 + 高分路线；</li>
 *   <li>{@link HighAiStrategy}：读牌河、算真进张、拆死搭子、防庄家。</li>
 * </ul>
 * 三档共用的扭花 / 扭牌 / 杠 / 扣听流程在 {@code BaseAiStrategy}。
 * 这样再加规则时只动对应那一档，不用在一大串 {@code if (lv == HIGH)} 里找位置。
 *
 * @author PC
 */
public final class Ai {

    private static final AiStrategy LOW = new LowAiStrategy();
    private static final AiStrategy MID = new MidAiStrategy();
    private static final AiStrategy HIGH = new HighAiStrategy();

    /** 工具类，禁止实例化。 */
    private Ai() {
    }

    /**
     * 电脑为某一座位做一次决策。
     *
     * @param game 牌局
     * @param seat 电脑座位
     * @return 要执行的动作；没有可做的操作时返回「过」
     */
    public static Action decide(Game game, int seat) {
        Set<Action.Type> opts = game.currentOptions(seat);
        if (opts.isEmpty()) {
            return Action.of(Action.Type.PASS);
        }
        // 庄家摇骰定混：AI 直接摇，不用玩家点
        if (opts.contains(Action.Type.ROLL_HUN)) {
            return Action.of(Action.Type.ROLL_HUN);
        }
        AiContext context = AiContext.of(game, seat, opts);
        AiStrategy strategy = strategyOf(context.level);
        if (opts.contains(Action.Type.HU)) {
            // 高级在「大幅领先 + 小牌 + 早巡」时可能让牌等自摸，其余情况照胡
            if (strategy.shouldYieldWin(context)) {
                return Action.of(Action.Type.PASS);
            }
            return Action.of(Action.Type.HU);
        }
        if (game.getPhase() == Game.Phase.TURN && seat == game.getCurrentSeat()) {
            return strategy.decideTurn(context);
        }
        return strategy.decideResponse(context);
    }

    /**
     * 按难度档位取对应的出牌策略实现。
     *
     * @param level 难度档位（0 简单 / 1 普通 / 2 困难）
     * @return 该档位使用的策略对象
     */
    private static AiStrategy strategyOf(int level) {
        if (level == AiContext.LEVEL_LOW) {
            return LOW;
        }
        if (level == AiContext.LEVEL_HIGH) {
            return HIGH;
        }
        return MID;
    }
}
