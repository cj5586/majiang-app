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
 * 花牌就是手牌里的一张：
 * 摸到只占一个位置（不额外补牌），扭花从牌尾补回同样张数，手牌张数始终不变；花牌打不出去。
 */
public class FlowerHandTest {

    private static final int CHUN = 34;
    private static final int XIA = 35;

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "flower-test-timer");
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
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(0, false);
        return game;
    }

    /** 清空手牌，重新摆 13 张普通牌 */
    private GamePlayer seated(Game game, int... codes) {
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getFlowersOut().clear();
        me.getHand().addAll(hand(codes));
        me.sortHand();
        return me;
    }

    @Test
    public void flowerOccupiesOneHandSlot() {
        Game game = newGame(20261030L);
        GamePlayer me = seated(game, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        Assert.assertEquals(13, me.getHand().size());

        me.addTile(new TileItem(900, CHUN));
        Assert.assertEquals("摸到花牌就是手牌多这一张，不另外补", 14, me.getHand().size());
        Assert.assertEquals("同时记成待扭的花", 1, me.getFlowers().size());
        boolean inHand = me.getHand().stream().anyMatch(t -> t.getCode() == CHUN);
        Assert.assertTrue("花牌确实在手牌里", inHand);
    }

    @Test
    public void niuHuaDrawsFromTailKeepHandCount() {
        Game game = newGame(20261030L);
        GamePlayer me = seated(game, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        me.addTile(new TileItem(900, CHUN));
        me.addTile(new TileItem(901, XIA));
        Assert.assertEquals(15, me.getHand().size());

        int handBefore = me.getHand().size();
        int wallBefore = game.getWall().remaining();
        int tailBefore = game.getWall().getTailTaken();
        int frontBefore = game.getWall().getFrontTaken();

        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_HUA)));

        Assert.assertEquals("扭花亮出去两张，又补回两张：手牌张数不变", handBefore, me.getHand().size());
        Assert.assertEquals("补牌从牌尾摸", tailBefore + 2, game.getWall().getTailTaken());
        Assert.assertEquals("正面一张没动", frontBefore, game.getWall().getFrontTaken());
        Assert.assertEquals("牌墙少 2 张", wallBefore - 2, game.getWall().remaining());
        Assert.assertEquals("两张花亮在门前", 2, me.getFlowersOut().size());
        Assert.assertTrue("待扭的花清空", me.getFlowers().isEmpty());
        boolean flowerLeft = me.getHand().stream()
                .anyMatch(t -> t.getCode() == CHUN || t.getCode() == XIA);
        Assert.assertFalse("扭出去的花不在手牌里了", flowerLeft);
    }

    @Test
    public void flowerCannotBeDiscarded() {
        Game game = newGame(20261030L);
        GamePlayer me = seated(game, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12);
        TileItem flower = new TileItem(900, CHUN);
        me.addTile(flower);
        int handBefore = me.getHand().size();

        Assert.assertFalse("花牌不能当普通牌打出去", game.act(0, Action.discard(900)));
        Assert.assertEquals("手牌没少", handBefore, me.getHand().size());
        Assert.assertTrue("花牌还在手里", me.getHand().contains(flower));
    }
}
