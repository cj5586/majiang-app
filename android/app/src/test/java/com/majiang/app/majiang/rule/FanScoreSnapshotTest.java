package com.majiang.app.majiang.rule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 番型分值快照（BUG-045）：把 RULES.md 第 4 节的分值钉成用例。
 *
 * <p>为什么要有这一层：番型分是**产品口径**，改一个数字玩家就会算错账。
 * 以前文档和代码靠人眼对齐（BUG-042），改代码时没有一个地方会立刻报警。
 * 这里拿几手典型牌把「底分 2 + 各番型加分」锁住，谁动了配分先红一条。
 *
 * <p>只锁**已经拍板并写进 RULES.md** 的值，不在这里发明新规则；
 * 新番型要先改 RULES.md、再补到这里。
 */
public class FanScoreSnapshotTest {

    /** 万 1~9 = 0~8，条 1~9 = 9~17，筒 1~9 = 18~26，东南西北中发白 = 27~33 */
    private static final int W1 = 0;
    private static final int W2 = 1;
    private static final int W3 = 2;
    private static final int W4 = 3;
    private static final int W5 = 4;
    private static final int W6 = 5;
    private static final int W7 = 6;
    private static final int W8 = 7;
    private static final int W9 = 8;
    private static final int T3 = 11;
    private static final int B2 = 19;
    private static final int B3 = 20;
    private static final int B4 = 21;
    private static final int B5 = 22;
    private static final int B9 = 26;
    private static final int EAST = 27;
    private static final int RED = 31;
    private static final int GREEN = 32;
    private static final int WHITE = 33;

    /** 混牌关掉、平度8 关掉、258 将关掉：只测番型加分，不带规则开关的干扰 */
    private static GameSettings plain() {
        GameSettings st = new GameSettings();
        st.setHunEnabled(false);
        st.setPingDu8(false);
        st.setRequire258(false);
        return st;
    }

    private static WinInfo eval(int... codes) {
        List<TileItem> hand = new ArrayList<>();
        int id = 0;
        for (int c : codes) {
            hand.add(new TileItem(id++, c));
        }
        WinContext ctx = WinContext.of(hand, new ArrayList<Meld>(), plain());
        ctx.setSelfDraw(false);
        return HandAnalyzer.evaluate(ctx);
    }

    @Test
    public void 屁胡只有底分二分() {
        // 123万 456万 789条 123筒 东东
        WinInfo info = eval(W1, W2, W3, W4, W5, W6, 15, 16, 17, B2, B3, B4, EAST, EAST);
        assertTrue(info.toString(), info.isWin());
        assertEquals("屁胡底分应为 2", 2, info.getBase());
    }

    @Test
    public void 清一色加十分() {
        // 123万 567万 789万 234万 99万：清一色 +10（故意避开 123456789 连着，那是青龙再 +10）
        WinInfo info = eval(W1, W2, W3, W5, W6, W7, W7, W8, W9, W2, W3, W4, W9, W9);
        assertTrue(info.toString(), info.isWin());
        assertTrue(info.toString(), info.getTypes().toString().contains("清一色(10)"));
        assertEquals("底 2 + 清一色 10", 12, info.getBase());
    }

    @Test
    public void 大三元与三暗刻混一色一起算() {
        // 中中中 发发发 白白白 + 123万 + 99万：
        // 大三元 20 + 三暗刻 5（中发白三副都是暗刻）+ 混一色 5（字牌 + 一门数牌）
        WinInfo info = eval(RED, RED, RED, GREEN, GREEN, GREEN, WHITE, WHITE, WHITE,
                W1, W2, W3, W9, W9);
        assertTrue(info.toString(), info.isWin());
        assertTrue(info.toString(), info.getTypes().toString().contains("大三元(20)"));
        assertTrue(info.toString(), info.getTypes().toString().contains("混一色(5)"));
        assertEquals("底 2 + 大三元 20 + 三暗刻 5 + 混一色 5", 32, info.getBase());
    }

    @Test
    public void 七对加五分() {
        // 11万 22万 33万 44万 55条 66条 77条
        WinInfo info = eval(W1, W1, W2, W2, W3, W3, W4, W4, 13, 13, 14, 14, 15, 15);
        assertTrue(info.toString(), info.isWin());
        assertTrue(info.toString(), info.getTypes().toString().contains("七对(5)"));
        assertEquals("底 2 + 七对 5", 7, info.getBase());
    }

    @Test
    public void 四暗刻与三暗刻对对胡同时计_共二十二分() {
        // 111万 222万 333条 444筒 55筒：四副暗刻 + 将、无副露
        // 产品口径（BUG-063，2026-12-03）：四暗刻与三暗刻、对对胡同时计 →
        // 底 2 + 对对胡 5 + 三暗刻 5 + 四暗刻 10 = 22（不是 17）
        WinInfo info = eval(W1, W1, W1, W2, W2, W2, T3, T3, T3, B4, B4, B4, B5, B5);
        assertTrue(info.toString(), info.isWin());
        String types = info.getTypes().toString();
        assertTrue(types, types.contains("四暗刻(10)"));
        assertTrue(types, types.contains("三暗刻(5)"));
        assertTrue(types, types.contains("对对胡(5)"));
        assertEquals("底 2 + 对对胡 5 + 三暗刻 5 + 四暗刻 10", 22, info.getBase());
    }

    @Test
    public void 荒庄翻倍只乘一次() {
        // 同一手屁胡，荒庄翻倍后总分应为 base × 2，而不是连乘
        List<TileItem> hand = new ArrayList<>();
        int id = 0;
        for (int c : new int[]{W1, W2, W3, W4, W5, W6, 15, 16, 17, B2, B3, B4, EAST, EAST}) {
            hand.add(new TileItem(id++, c));
        }
        WinContext ctx = WinContext.of(hand, new ArrayList<Meld>(), plain());
        ctx.setSelfDraw(false);
        ctx.setHuangZhuangDouble(true);
        WinInfo info = HandAnalyzer.evaluate(ctx);
        assertTrue(info.toString(), info.isWin());
        assertEquals("荒庄翻倍：2 × 2", 4, info.getScore());
    }
}
