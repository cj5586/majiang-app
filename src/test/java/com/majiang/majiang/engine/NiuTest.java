package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import com.majiang.majiang.rule.Meld;
import com.majiang.majiang.rule.NiuRules;
import com.majiang.majiang.rule.TileItem;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 扭牌规则测试：东南西北（牌尾补张）、幺鸡东南、中发白，手牌凑齐即可扭、可以连着扭。
 */
public class NiuTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "niu-test-timer");
                t.setDaemon(true);
                return t;
            });

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    private List<TileItem> hand(int... codes) {
        List<TileItem> list = new ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            list.add(new TileItem(i, codes[i]));
        }
        return list;
    }

    @Test
    public void pickWithHun() {
        // 东 南 西 + 混牌，可以凑出东南西北
        List<TileItem> h = hand(27, 28, 29, 5, 6);
        Assert.assertNull(NiuRules.pick(h, NiuRules.WIND4, -1));
        Assert.assertNotNull(NiuRules.pick(h, NiuRules.WIND4, 5));
        // 中 发 + 两张混，可以凑出中发白
        List<TileItem> h2 = hand(31, 32, 5, 5, 1);
        Assert.assertNotNull(NiuRules.pick(h2, NiuRules.ZFB, 5));
        // 缺两张但只有一张混：凑不出
        List<TileItem> h3 = hand(31, 5, 1, 2, 3);
        Assert.assertNull(NiuRules.pick(h3, NiuRules.ZFB, 5));
        // 幺鸡 + 东 + 南
        Assert.assertNotNull(NiuRules.pick(hand(9, 27, 28, 1), NiuRules.JI_DONG_NAN, -1));
    }

    private Game newGame(long seed) {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setKouTing(false);
        settings.setTurnSeconds(15);
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(0, false);
        return game;
    }

    @Test
    public void niuZfbThenDiscard() {
        Game game = newGame(20261029L);
        Assert.assertTrue("开局应是 TURN", game.getPhase() == Game.Phase.TURN);
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(27, 28, 29, 30, 31, 32, 33, 9, 0, 3, 6, 18, 21, 24));
        me.sortHand();

        List<Action.Type> niu = game.niuFlow.niuOptions(0);
        Assert.assertTrue("应能扭东南西北", niu.contains(Action.Type.NIU_WIND));
        Assert.assertTrue("应能扭幺鸡东南", niu.contains(Action.Type.NIU_JI_DONG_NAN));
        Assert.assertTrue("应能扭中发白", niu.contains(Action.Type.NIU_ZFB));

        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_ZFB)));
        Assert.assertEquals("扭出 3 张后手牌 11 张", 11, me.getHand().size());
        Assert.assertEquals(1, me.getMelds().size());
        Assert.assertEquals(Meld.Type.NIU_ZFB, me.getMelds().get(0).getType());
        Assert.assertFalse("手里还凑得出东南西北，可以接着扭", game.niuFlow.niuOptions(0).isEmpty());

        // 出牌后进入别家
        int tileId = me.getHand().get(0).getId();
        Assert.assertTrue(game.act(0, Action.discard(tileId)));
        Assert.assertEquals(10, me.getHand().size());
        Assert.assertEquals("手牌 + 副露 = 13", 13, me.getHand().size() + 3 * me.getMelds().size());
    }

    @Test
    public void niuWindDrawsFromTail() {
        Game game = newGame(20261030L);
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(27, 28, 29, 30, 31, 32, 33, 9, 0, 3, 6, 18, 21, 24));
        me.sortHand();
        int wallBefore = game.getWall().remaining();

        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_WIND)));
        Assert.assertEquals(1, me.getMelds().size());
        Assert.assertEquals(Meld.Type.NIU_WIND, me.getMelds().get(0).getType());
        Assert.assertEquals("扭出 4 张、从牌尾补 1 张后手牌 11 张", 11, me.getHand().size());
        Assert.assertEquals("牌墙少 1 张", wallBefore - 1, game.getWall().remaining());
        Assert.assertEquals("手牌 + 副露 = 14", 14, me.getHand().size() + 3 * me.getMelds().size());
    }
}
