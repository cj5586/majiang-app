package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 一局四家的分必须零和（BUG-057）：赢的每一分都是别人输的，合计不为 0 就是记重或漏记。
 *
 * <p>负分是合法状态——输超了就欠着，靠看广告借分 / 充值补正，
 * 所以对账不能因为出现负数就报警。
 */
public class ScoreAuditTest {

    @Test
    public void 四家零和对得上() {
        assertNull(ScoreAudit.check(new int[]{12, -4, -4, -4}));
    }

    @Test
    public void 总分可以是负数且不影响零和() {
        // 输家输到负数、赢家补上：账仍然平，这是「欠分」的正常形态
        assertNull(ScoreAudit.check(new int[]{60, -20, -20, -20}));
    }

    @Test
    public void 合计不为零要报出来() {
        String msg = ScoreAudit.check(new int[]{5, -4, 0, 0});
        assertNotNull(msg);
        assertTrue(msg, msg.contains("合计 1"));
    }

    @Test
    public void 单人波动超上限要提示回查倍数() {
        String msg = ScoreAudit.check(new int[]{250, -250, 0, 0});
        assertNotNull(msg);
        assertTrue(msg, msg.contains("超过单人上限"));
    }

    @Test
    public void 快照不完整也要报() {
        assertNotNull(ScoreAudit.check(null));
        assertNotNull(ScoreAudit.check(new int[]{1, 2, 3}));
    }
}
