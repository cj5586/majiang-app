package com.majiang.majiang.rule;

import com.majiang.majiang.engine.Action;
import com.majiang.majiang.engine.Game;
import com.majiang.majiang.engine.GamePlayer;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 混牌当万能牌胡牌的判定测试。
 * 用户反馈的手牌：两个二万 + 456条 + 12筒，混牌是一万且刚摸到，应该能直接胡。
 */
public class HunWinTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "hun-win-test");
                t.setDaemon(true);
                return t;
            });

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    private GameSettings settings() {
        GameSettings st = new GameSettings();
        st.setHunEnabled(true);
        st.setHunCode(0);   // 一万当混
        st.setRequire258(true);
        st.setKouTing(false);
        st.setTurnSeconds(15);
        return st;
    }

    private int[] counts(int... pairs) {
        int[] c = new int[Tile.KIND_COUNT];
        for (int i = 0; i < pairs.length; i += 2) {
            c[pairs[i]] = pairs[i + 1];
        }
        return c;
    }

    private WinInfo eval(int[] counts) {
        WinContext ctx = HandAnalyzer.buildContext(counts, 0, counts[0], new ArrayList<>(), settings(), true);
        return HandAnalyzer.evaluate(ctx);
    }

    /** 混牌补成 123 筒 */
    @Test
    public void hunCompletesStraight() {
        int[] c = counts(0, 1, 1, 2, 12, 1, 13, 1, 14, 1, 18, 1, 19, 1, 27, 3, 31, 3);
        WinInfo info = eval(c);
        Assert.assertTrue("混牌当三筒应能胡：" + info.getReason(), info.isWin());
    }

    /** 混牌作将（配五筒凑 2/5/8 将） */
    @Test
    public void hunAsPair258() {
        int[] c = counts(0, 1, 22, 1, 18, 1, 19, 1, 20, 1, 12, 1, 13, 1, 14, 1, 27, 3, 31, 3);
        WinInfo info = eval(c);
        Assert.assertTrue("混牌当将应能胡：" + info.getReason(), info.isWin());
    }

    /** 混牌补刻子 */
    @Test
    public void hunCompletesTriplet() {
        int[] c = counts(0, 1, 27, 2, 1, 2, 12, 1, 13, 1, 14, 1, 18, 1, 19, 1, 20, 1, 31, 3);
        WinInfo info = eval(c);
        Assert.assertTrue("混牌补刻子应能胡：" + info.getReason(), info.isWin());
    }

    /** 混在顺子中间：一筒 + 混 + 三筒 */
    @Test
    public void hunInMiddleOfStraight() {
        int[] c = counts(0, 1, 18, 1, 20, 1, 1, 2, 12, 1, 13, 1, 14, 1, 27, 3, 31, 3);
        WinInfo info = eval(c);
        Assert.assertTrue("混牌当二筒应能胡：" + info.getReason(), info.isWin());
    }

    /** 副露两组后只剩 8 张，混牌补成第三组面子 */
    @Test
    public void hunAfterMelds() {
        int[] c = counts(0, 1, 1, 2, 12, 1, 13, 1, 14, 1, 18, 1, 19, 1);
        WinContext ctx = HandAnalyzer.buildContext(c, 0, 1, melds(), settings(), true);
        WinInfo info = HandAnalyzer.evaluate(ctx);
        Assert.assertTrue("两组副露 + 混补面子应能胡：" + info.getReason(), info.isWin());
    }

    /** 双混作将 */
    @Test
    public void twoHunAsPair() {
        int[] c = counts(0, 2, 18, 1, 19, 1, 20, 1, 12, 1, 13, 1, 14, 1, 27, 3, 31, 3);
        WinInfo info = eval(c);
        Assert.assertTrue("两张混作将应能胡：" + info.getReason(), info.isWin());
    }

    /** 混作将但配的是非 2/5/8，且是混一色 → 大牌，应能胡 */
    @Test
    public void hunPairNon258ButMixedSuit() {
        int[] c = counts(0, 1, 27, 4, 18, 1, 19, 1, 20, 1, 21, 1, 22, 1, 23, 1, 24, 1, 25, 1, 26, 1);
        // 东东东 + 123筒 + 456筒 + 789筒 + 混(当东) 作将 → 混一色
        WinInfo info = eval(c);
        Assert.assertTrue("混一色里的混作将应能胡：" + info.getReason(), info.isWin());
    }

    private java.util.List<Meld> melds() {
        java.util.List<Meld> list = new java.util.ArrayList<>();
        list.add(new Meld(Meld.Type.PENG, new java.util.ArrayList<>(java.util.Arrays.asList(
                new TileItem(1, 27), new TileItem(2, 27), new TileItem(3, 27))), -1, 27));
        list.add(new Meld(Meld.Type.PENG, new java.util.ArrayList<>(java.util.Arrays.asList(
                new TileItem(4, 31), new TileItem(5, 31), new TileItem(6, 31))), -1, 31));
        return list;
    }

    /** 真实对局：摸到混牌后，引擎要给出「胡」这个选项，并且点了能胡 */
    @Test
    public void engineOffersHuWithHunInHand() {
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        GameSettings st = settings();
        Game game = new Game(st, players, new Random(20261101L), scheduler, 600_000);
        game.start(0, false);
        // 混牌改成由庄家摇骰后翻开（每局都重新摇），测试里替庄家摇一把
        if (game.getPhase() == Game.Phase.ROLL_HUN) {
            game.act(0, Action.of(Action.Type.ROLL_HUN));
        }
        int w = game.getHunCode();
        Assert.assertTrue("本局应该翻出了混牌", w >= 0);

        // 二万对子 + 一筒二筒 + 混牌(当三筒) + 456条 + 东东东 + 中中中
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        int[] tiles = {1, 1, 18, 19, 12, 13, 14, 27, 27, 27, 31, 31, 31, w};
        for (int i = 0; i < tiles.length; i++) {
            me.getHand().add(new TileItem(900 + i, tiles[i]));
        }
        me.sortHand();

        Assert.assertTrue("混牌在手里应该能胡，混=" + Tile.name(w)
                + " 手牌=" + me.getHand().size(),
                game.currentOptions(0).contains(Action.Type.HU));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.HU)));
        Assert.assertEquals(Game.Phase.FINISHED, game.getPhase());
    }
}
