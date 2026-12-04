package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.TileItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * O-02：听牌提示的缓存。
 *
 * <p>状态接口 380ms 一帧，每一帧都会问「打哪张能听、听什么」，但真正变的只有摸牌 / 出牌那一下。
 * 这里要保证两件事：同一手牌反复问只算一次、结果完全相同；手牌一变缓存立刻作废，别把上一手的
 * 提示留在屏幕上（那比不提示更糟——人会照着打错牌）。
 */
public class TingCacheTest {

    private static final int WAN1 = 0;
    private static final int WAN2 = 1;
    private static final int WAN3 = 2;
    private static final int WAN4 = 3;
    private static final int WAN5 = 4;
    private static final int WAN6 = 5;
    private static final int WAN7 = 6;
    private static final int WAN8 = 7;
    private static final int WAN9 = 8;
    private static final int TIAO7 = 15;
    private static final int TIAO8 = 16;
    private static final int TIAO9 = 17;
    private static final int TONG1 = 18;
    private static final int TONG2 = 19;
    private static final int TONG5 = 22;

    private static GameSettings settings() {
        GameSettings st = new GameSettings();
        // 只测扣听提示，规则开关全关，混牌关掉让编码就是牌本身
        st.setKouTing(true);
        st.setRequire258(false);
        st.setPingDu8(false);
        st.setSelfDrawOnly(false);
        st.setHunEnabled(false);
        return st;
    }

    /**
     * 摆一手：0 号座位拿着 123456789 万 + 789 条 + 1 筒 + 2 筒（14 张）。
     * <p>
     * 打 1 筒听 2 筒、打 2 筒听 1 筒，正好有两种「打一张就听」的选择，够验缓存与失效。
     */
    private static Game gameWith(GameSettings st) {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, false));
        }
        Game game = new Game(st, players, new Random(1), null, 0, null);
        GamePlayer me = players.get(0);
        int[] codes = {WAN1, WAN2, WAN3, WAN4, WAN5, WAN6, WAN7, WAN8, WAN9,
                TIAO7, TIAO8, TIAO9, TONG1, TONG2};
        int id = 0;
        for (int code : codes) {
            me.addTile(new TileItem(id++, code));
        }
        me.setFirstDraw(false);
        me.setDrawnOnce(true);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.phase = Game.Phase.TURN;
        return game;
    }

    @Test
    public void 同一手牌反复问只算一次() {
        Game game = gameWith(settings());
        List<Map<String, Object>> first = game.tingHints(0);
        assertEquals("打 1 筒、打 2 筒都能听", 2, first.size());
        // 缓存命中时给的是同一份结果，不再重算
        assertSame(first, game.tingHints(0));
        assertSame(first, game.tingHints(0));
    }

    @Test
    public void 扣听牌与听牌提示必须是同一批牌() {
        Game game = gameWith(settings());
        List<Integer> ids = game.tingDiscardIds(0);
        List<Map<String, Object>> hints = game.tingHints(0);
        assertEquals(hints.size(), ids.size());
        for (int i = 0; i < hints.size(); i++) {
            assertEquals("两张表逐条对得上（O-02 起共用一次计算）",
                    ids.get(i), hints.get(i).get("tileId"));
        }
    }

    @Test
    public void 手牌一变缓存立刻作废() {
        Game game = gameWith(settings());
        List<Map<String, Object>> before = game.tingHints(0);
        // 再摸一张筒 5：手牌变成 15 张，已经不是「打一张就听」的那一刻，提示必须清空
        game.playerOf(0).addTile(new TileItem(90, TONG5));
        List<Map<String, Object>> after = game.tingHints(0);
        assertNotSame("手牌改了不能还拿上一次的结果", before, after);
        assertTrue("15 张手牌不该再给扣听提示", after.isEmpty());
        assertTrue(game.tingDiscardIds(0).isEmpty());
    }

    @Test
    public void 换了牌面提示跟着换() {
        Game game = gameWith(settings());
        assertEquals(2, game.tingHints(0).size());
        // 把 2 筒换成 5 筒：听的口子从「打 1 听 2 / 打 2 听 1」变成「打 1 听 5 / 打 5 听 1」，
        // 条数一样但内容必须换掉——缓存要是没跟着失效，前端还会提示去打 2 筒
        GamePlayer me = game.playerOf(0);
        me.getHand().removeIf(t -> t.getCode() == TONG2);
        me.addTile(new TileItem(91, TONG5));
        List<Map<String, Object>> after = game.tingHints(0);
        assertEquals(2, after.size());
        List<Object> waits = new ArrayList<>();
        for (Map<String, Object> h : after) {
            waits.addAll((List<?>) h.get("waits"));
        }
        assertTrue("打 1 筒应该听 5 筒", waits.contains(TONG5));
        assertTrue("打 5 筒应该听 1 筒", waits.contains(TONG1));
        assertTrue("2 筒已经不在手里，不该再出现在提示里", !waits.contains(TONG2));
    }
}
