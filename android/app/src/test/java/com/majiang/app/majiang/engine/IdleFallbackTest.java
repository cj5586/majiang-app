package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 单机假死兜底的时长只能有一处定义（BUG-068 收尾）。
 *
 * <p>这个数原来在两个地方各写一份：AiFlow 里是 {@code 180_000L}（出牌兜底），
 * Room 里是 {@code 180000L}（投骰兜底）。数字一样纯属巧合——谁要是只改一处，
 * 「投骰等 3 分钟、出牌等 5 分钟」这种半截兜底就会悄悄上线，而且测不出来。
 *
 * <p>所以这里钉两件事：① 值就是 3 分钟；② Room 那份必须是引用，不能是另一个字面量。
 */
public class IdleFallbackTest {

    /** 3 分钟，毫秒 */
    private static final long THREE_MINUTES = 180_000L;

    @Test
    public void 假死兜底是3分钟() {
        assertEquals("单机兜底改了就要同步改 dice.js 的提示文案",
                THREE_MINUTES, AiFlow.IDLE_FALLBACK_MS);
    }

    /**
     * Room 里那份常量必须等于 AiFlow 的那一份。
     *
     * <p>用反射取：它是 private 的，而且这段代码不该为了测试开个 getter。
     * 取不到就直接算失败——那说明字段被改名/搬走了，正好要人来确认。
     */
    @Test
    public void 投骰兜底跟出牌兜底用同一个常量() throws Exception {
        Class<?> room = Class.forName("com.majiang.app.majiang.room.Room");
        java.lang.reflect.Field f = room.getDeclaredField("IDLE_FALLBACK_MS");
        f.setAccessible(true);
        long roll = f.getLong(null);
        assertEquals("Room 的投骰兜底跟 AiFlow 的出牌兜底对不上了", AiFlow.IDLE_FALLBACK_MS, roll);
        assertTrue("兜底不该短于正常思考时间", roll >= 60_000L);
    }
}
