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

/**
 * 扭牌：手上有重复牌时依然可以扭，且可以同一回合连续扭。
 */
public class NiuRepeatTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "niu-repeat-timer");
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

    /** 手上有两张东，依然可以扭东南西北 */
    @Test
    public void duplicateTilesStillNiu() {
        Game game = newGame(20261101L);
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(27, 27, 28, 29, 30, 31, 32, 33, 0, 3, 6, 9, 18, 21));
        me.sortHand();

        Assert.assertTrue("重复牌不影响扭东南西北",
                game.niuFlow.niuOptions(0).contains(Action.Type.NIU_WIND));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_WIND)));
        Assert.assertEquals("扭出 4 张 + 牌尾补 1 张", 11, me.getHand().size());
        Assert.assertEquals(1, me.getMelds().size());
    }

    /** 扭完中发白后，手上还有东南西北，可以继续扭 */
    @Test
    public void niuTwiceInSameTurn() {
        Game game = newGame(20261102L);
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(27, 28, 29, 30, 31, 32, 33, 0, 3, 6, 9, 18, 21, 24));
        me.sortHand();

        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_ZFB)));
        Assert.assertTrue("扭完中发白后还能继续扭四风",
                game.niuFlow.niuOptions(0).contains(Action.Type.NIU_WIND));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_WIND)));
        Assert.assertEquals(2, me.getMelds().size());
        Assert.assertEquals("手牌 14-3-4+1", 8, me.getHand().size());
    }
}
