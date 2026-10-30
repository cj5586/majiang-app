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
 * 四风扭（东南西北）之后能不能胡：扭完必须从牌尾补一张，补完张数要够胡。
 */
public class NiuHuTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "niu-hu-test");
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
            list.add(new TileItem(1000 + i, codes[i]));
        }
        return list;
    }

    @Test
    public void niuWindThenHu() {
        // 找一个「牌尾那张是普通数牌」的牌局，好把它当成胡牌要等的那张
        Game game = null;
        int tail = -1;
        for (long seed = 1; seed <= 400; seed++) {
            Game g = newGame(seed);
            List<TileItem> rest = g.getWall().remainingTiles();
            int code = rest.get(rest.size() - 1).getCode();
            if (code < 27) {
                game = g;
                tail = code;
                break;
            }
        }
        Assert.assertNotNull("没找到合适的牌局", game);

        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        // 东南西北 + 三组顺子（一万到九万）+ 单吊牌尾那张，扭完从牌尾摸到它正好成对
        me.getHand().addAll(hand(27, 28, 29, 30,
                0, 1, 2, 3, 4, 5, 6, 7, 8,
                tail));
        me.sortHand();

        Assert.assertTrue("应能扭东南西北", game.niuFlow.niuOptions(0).contains(Action.Type.NIU_WIND));
        int before = me.getHand().size();
        Assert.assertTrue(game.act(0, Action.of(Action.Type.NIU_WIND)));
        Assert.assertEquals("扭出 4 张、牌尾补 1 张：14 - 4 + 1", before - 3, me.getHand().size());
        Assert.assertEquals("副露 1 组", 1, me.getMelds().size());

        boolean hasTail = false;
        for (TileItem t : me.getHand()) {
            if (t.getCode() == tail) {
                hasTail = true;
                break;
            }
        }
        Assert.assertTrue("牌尾补的那张应该在手里", hasTail);

        com.majiang.majiang.rule.WinInfo info = game.checkWinWith(0, null, true, false);
        Assert.assertTrue("扭完补张正好胡: " + info, info.isWin());
        Assert.assertTrue("回合选项里应有胡", game.currentOptions(0).contains(Action.Type.HU));
    }

    private Game newGame(long seed) {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setKouTing(false);
        settings.setRequire258(false);
        settings.setPingDu8(false);
        settings.setSelfDrawOnly(false);
        settings.setTurnSeconds(15);
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(0, false);
        return game;
    }
}
