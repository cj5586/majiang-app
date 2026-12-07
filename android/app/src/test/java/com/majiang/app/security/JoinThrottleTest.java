package com.majiang.app.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * OO-13：入座撞号限频。
 *
 * <p>锁三条口径：撞空满 10 次之后这一分钟不再让试；窗口过去自动恢复；
 * 没有来源地址（单机进程内调用、单测）一律不限制 —— 别把本机自己挡在外面。
 */
public class JoinThrottleTest {

    private static final long MIN = 60 * 1000L;

    /** 撞到第 10 次当场告警并开始拒；前 9 次照常放行 */
    @Test
    public void blocksOnlyAfterTenMisses() {
        JoinThrottle th = new JoinThrottle(MIN, 10);
        long t0 = 1_000_000L;
        for (int i = 1; i <= 9; i++) {
            assertTrue("第 " + i + " 次之前应当还允许", th.allowed("10.0.0.5", t0));
            assertFalse("还没到 10 次，不该告警", th.miss("10.0.0.5", t0));
        }
        assertEquals(9, th.count("10.0.0.5", t0));
        assertTrue("第 10 次之前仍允许", th.allowed("10.0.0.5", t0));
        assertTrue("撞满 10 次这一下要告警", th.miss("10.0.0.5", t0));
        assertFalse("撞满了不许再试", th.allowed("10.0.0.5", t0 + 1));
        // 同一窗口只告警一次
        assertFalse(th.miss("10.0.0.5", t0 + 2));
    }

    /** 一分钟过去，账清零，人又能试了 */
    @Test
    public void windowResets() {
        JoinThrottle th = new JoinThrottle(MIN, 3);
        long t0 = 2_000_000L;
        th.miss("10.0.0.6", t0);
        th.miss("10.0.0.6", t0);
        th.miss("10.0.0.6", t0);
        assertFalse(th.allowed("10.0.0.6", t0 + 10));
        assertTrue("窗口过期应当恢复", th.allowed("10.0.0.6", t0 + MIN));
        assertEquals(0, th.count("10.0.0.6", t0 + MIN));
    }

    /** 不同来源各算各的：一个人撞死不能连累同一台机器上的另一个来源 */
    @Test
    public void countsArePerSource() {
        JoinThrottle th = new JoinThrottle(MIN, 2);
        th.miss("10.0.0.7", 1L);
        th.miss("10.0.0.7", 1L);
        assertFalse(th.allowed("10.0.0.7", 2L));
        assertTrue("另一个来源不受影响", th.allowed("10.0.0.8", 2L));
    }

    /** 没有来源地址就不限频（单机 / 单测直接调 handle 的场景） */
    @Test
    public void noSourceIsUnlimited() {
        JoinThrottle th = new JoinThrottle(MIN, 1);
        for (int i = 0; i < 50; i++) {
            assertFalse(th.miss(null, 1L));
            assertFalse(th.miss("", 1L));
        }
        assertTrue(th.allowed(null, 1L));
        assertTrue(th.allowed("", 1L));
        assertEquals(0, th.count(null, 1L));
    }
}