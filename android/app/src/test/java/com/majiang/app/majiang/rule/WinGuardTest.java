package com.majiang.app.majiang.rule;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * O-10：胡牌入口的几条边界，以前全凭人肉点。
 *
 * <p>钉住三件事：空手牌不崩、平度 8 张对特殊牌型也生效（RULES.md 第 131/133 行定的口径）、
 * 2/5/8 将只卡小胡（结构牌型、混牌、花牌作将一律放行）。
 *
 * <p>牌码见 {@link Tile}：万 0-8、条 9-17、筒 18-26、东南西北 27-30、中发白 31-33。
 */
public class WinGuardTest {

    private static final int W1 = 0, W2 = 1, W3 = 2, W4 = 3, W5 = 4, W6 = 5, W7 = 6, W8 = 7, W9 = 8;
    private static final int T5 = 13, T6 = 14, T7 = 15, T8 = 16, T9 = 17;
    private static final int O4 = 21, O5 = 22, O6 = 23, O7 = 24, O8 = 25, O9 = 26;

    private static GameSettings settings() {
        GameSettings st = new GameSettings();
        st.setHunEnabled(false);
        st.setRequire258(false);
        st.setPingDu8(false);
        return st;
    }

    private static List<TileItem> hand(int... codes) {
        List<TileItem> list = new ArrayList<>();
        int id = 0;
        for (int code : codes) {
            list.add(new TileItem(id++, code));
        }
        return list;
    }

    private static WinInfo eval(List<TileItem> hand, GameSettings st) {
        return HandAnalyzer.evaluate(WinContext.of(hand, null, st));
    }

    /** 123万 456万 789筒 789条 99条：三门分布 6/5/5，普通顺子胡 */
    private static int[] normalHand() {
        return new int[]{W1, W2, W3, W4, W5, W6, O7, O8, O9, T7, T8, T9, T9, T9};
    }

    @Test
    public void 空手牌不崩也不胡() {
        WinInfo info = eval(Collections.<TileItem>emptyList(), settings());
        assertNotNull("空手牌也要给一个结果", info);
        assertFalse("空手牌不可能胡", info.isWin());
    }

    @Test
    public void 平度8_一门不够八张就胡不了() {
        GameSettings st = settings();
        st.setPingDu8(true);
        WinInfo info = eval(hand(normalHand()), st);
        assertFalse("每门最多 6 张，平度8 该拦住：" + info, info.isWin());
        assertTrue("要说清是平度8 卡的：" + info.getReason(),
                info.getReason() != null && info.getReason().contains("平度"));
    }

    @Test
    public void 平度8_同样卡七对() {
        // 爸爸口径（RULES.md 第 133 行）：开平度8 时十三幺、十三不靠、七对同样受约束
        GameSettings st = settings();
        st.setPingDu8(true);
        List<TileItem> seven = hand(W1, W1, W2, W2, W3, W3, O4, O4, O5, O5, T6, T6, T7, T7);
        WinInfo info = eval(seven, st);
        assertFalse("七对也过不了平度8：" + info, info.isWin());
        assertTrue("原因要是平度8：" + info.getReason(),
                info.getReason() != null && info.getReason().contains("平度"));
    }

    @Test
    public void 平度8_一门够八张就放行() {
        GameSettings st = settings();
        st.setPingDu8(true);
        // 全万 14 张，万子 14 张 ≥ 8
        WinInfo info = eval(hand(W1, W2, W3, W4, W5, W6, W7, W8, W9, W1, W1, W1, W9, W9), st);
        assertTrue("万子够 8 张不该被平度8 拦：" + info, info.isWin());
    }

    @Test
    public void 要258将时普通屁胡的九筒将胡不了() {
        GameSettings st = settings();
        st.setRequire258(true);
        // 123万 456万 789筒 + 999条 + 99条（将）——牌型是普通顺子胡，将 9 条不是 2/5/8
        WinInfo info = eval(hand(normalHand()), st);
        assertFalse("将不是 2/5/8 该拦：" + info, info.isWin());
    }

    @Test
    public void 要258将时清一色照样胡() {
        GameSettings st = settings();
        st.setRequire258(true);
        // 全万：123 456 789 999 + 11，将 1 万不是 258，但清一色属结构牌型，258 不卡
        WinInfo info = eval(hand(W1, W2, W3, W4, W5, W6, W7, W8, W9, W9, W9, W9, W1, W1), st);
        assertTrue("清一色不受 258 约束：" + info, info.isWin());
        assertTrue("牌型里要有清一色：" + info.getTypes(), info.getTypes().contains("清一色(10)"));
    }

    @Test
    public void 要258将时七对照样胡() {
        GameSettings st = settings();
        st.setRequire258(true);
        List<TileItem> seven = hand(W1, W1, W2, W2, W3, W3, O4, O4, O5, O5, T6, T6, T7, T7);
        WinInfo info = eval(seven, st);
        assertTrue("七对不受 258 约束：" + info, info.isWin());
        assertTrue("牌型里要有七对：" + info.getTypes(), info.getTypes().contains("七对(5)"));
    }
}
