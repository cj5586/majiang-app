package com.majiang.app.majiang.engine.ai;

import com.majiang.app.majiang.engine.Action;

/**
 * 一档电脑难度的完整决策入口。
 * <p>
 * 以前低 / 中 / 高三档的分支全塞在 {@code Ai} 的一个方法里，靠 {@code if (lv == HIGH)}
 * 区分，越加规则越难读。现在拆成策略：
 * <ul>
 *   <li>{@link LowAiStrategy}：新手陪练，会犯低级错误；</li>
 *   <li>{@link MidAiStrategy}：牌效 + 258 将 + 下家防守 + 高分路线；</li>
 *   <li>{@link HighAiStrategy}：读牌河、算真进张、拆死搭子、防庄家。</li>
 * </ul>
 * 三档共用的「先扭花 / 再扭牌 / 杠 / 扣听 / 出牌」流程放在 {@link BaseAiStrategy}。
 *
 * @author PC
 */
public interface AiStrategy {

    /**
     * 轮到自己出牌时的决策
     */
    Action decideTurn(AiContext context);

    /**
     * 别人打出牌后的响应（吃 / 碰 / 杠 / 过）
     */
    Action decideResponse(AiContext currentContext);

    /**
     * 能胡的这张牌要不要主动让掉。
     * <p>
     * 默认「能胡必胡」。只有高级在「大幅领先 + 小牌 + 早巡 + 不是庄家点炮」时才可能让，
     * 为的是等自摸多收两家；其余情况都不该放弃已经到手的胡牌。
     */
    default boolean shouldYieldWin(AiContext context) {
        return false;
    }
}
