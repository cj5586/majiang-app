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
        String msg = ScoreAudit.check(new int[]{650, -650, 0, 0});
        assertNotNull(msg);
        assertTrue(msg, msg.contains("超过本局提示线"));
    }

    @Test
    public void 按本局牌型现算的提示线能容下扣听叠荒庄() {
        // BUG-062 二次复核：单副 47 扣听 ×2、荒庄 ×2 得单副 188，庄家自摸 ×6 = 1128
        // 结算处按「赢家单副得分 188 × 6 + 200 余量」算出本局提示线 1328
        int line = 188 * 6 + 200;
        assertNull(ScoreAudit.check(new int[]{1128, -376, -376, -376}, line));
        // 同一手多写一遍（2256）就该越过本局提示线
        assertNotNull(ScoreAudit.check(new int[]{2256, -752, -752, -752}, line));
    }

    @Test
    public void 合法大牌不算超标() {
        // BUG-062：庄家自摸 6 倍，「四混+清一色」单副 47 → 282；荒庄翻倍 → 564，都在 600 以内
        assertNull(ScoreAudit.check(new int[]{282, -94, -94, -94}));
        assertNull(ScoreAudit.check(new int[]{564, -188, -188, -188}));
    }

    @Test
    public void 快照不完整也要报() {
        assertNotNull(ScoreAudit.check(null));
        assertNotNull(ScoreAudit.check(new int[]{1, 2, 3}));
    }
}
