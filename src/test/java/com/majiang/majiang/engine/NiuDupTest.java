package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import com.majiang.majiang.rule.TileItem;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** 两组相同组合（中中发发白白 / 东东 南南 西西 北北）能否连续扭 */
public class NiuDupTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "niu-dup-timer");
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

    private Game newGame(long seed) {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setKouTing(false);
        settings.setTurnSeconds(15);
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, false));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(0, false);
        return game;
    }

    @Test
    public void twoZfbCanNiuTwice() {
        Game game = newGame(20261103L);
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(31, 31, 32, 32, 33, 33, 0, 3, 6, 9, 18, 21, 24, 5));
        me.sortHand();

        Assert.assertTrue("两组中发白应能扭", game.niuFlow.niuOptions(0).contains(Action.Type.NIU_ZFB));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_ZFB)));
        Assert.assertTrue("扭完第一组还能扭第二组",
                game.niuFlow.niuOptions(0).contains(Action.Type.NIU_ZFB));
    }
}
