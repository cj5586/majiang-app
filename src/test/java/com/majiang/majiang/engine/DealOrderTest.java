package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import com.majiang.majiang.rule.TileItem;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 发牌照「庄家先抓」的规矩走：同一个种子下，把庄家从 0 号位换到 2 号位，
 * 2 号位手里那 13 张应该跟 0 号位当庄家时一模一样——说明牌是「庄家先拿」，
 * 而不是「谁的座位号小谁先拿」。
 */
public class DealOrderTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "deal-test-timer");
                t.setDaemon(true);
                return t;
            });

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    private Game newGame(long seed, int dealerSeat) {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setKouTing(false);
        settings.setTurnSeconds(15);
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(dealerSeat, false);
        return game;
    }

    private List<Integer> ids(GamePlayer p) {
        List<Integer> list = new ArrayList<>();
        for (TileItem t : p.getHand()) {
            list.add(t.getId());
        }
        Collections.sort(list);
        return list;
    }

    @Test
    public void dealerDrawsFirst() {
        long seed = 20261030L;
        Game a = newGame(seed, 0);
        Game b = newGame(seed, 2);

        Assert.assertEquals("庄家起手 14 张", 14, a.getPlayers().get(0).getHand().size());
        Assert.assertEquals("庄家换到 2 号位，2 号位拿到的是「庄家那一份牌」",
                ids(a.getPlayers().get(0)), ids(b.getPlayers().get(2)));
        Assert.assertEquals("0 号位当闲家时拿的是「下家那一份牌」",
                ids(a.getPlayers().get(1)), ids(b.getPlayers().get(3)));
    }

    @Test
    public void dealerFourteenOthersThirteen() {
        Game game = newGame(7L, 1);
        for (GamePlayer p : game.getPlayers()) {
            int want = p.getSeat() == 1 ? 14 : 13;
            Assert.assertEquals(p.getName() + " 起手 " + want + " 张", want, p.getHand().size());
        }
        Assert.assertEquals("抓完 53 张，牌墙剩 85 张", 85, game.getWall().remaining());
        Assert.assertEquals("庄家的第 14 张是跳牌抓的，开牌时不再摸牌", 1, game.getCurrentSeat());
    }
}
