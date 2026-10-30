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
 * 结算分：胡牌这一下到底加了多少、四家加起来是不是零。
 */
public class SettleScoreTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "settle-score-test");
                t.setDaemon(true);
                return t;
            });

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    private List<TileItem> hand(int... codes) {
        return handFrom(2000, codes);
    }

    private List<TileItem> handFrom(int base, int... codes) {
        List<TileItem> list = new ArrayList<>();
        for (int i = 0; i < codes.length; i++) {
            list.add(new TileItem(base + i, codes[i]));
        }
        return list;
    }

    /** 万1-3 / 万4-6 / 万7-9 / 条1-3 + 条5 作将 = 屁胡 1 分 */
    private Game huGame(long seed) {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setKouTing(false);
        settings.setRequire258(true);
        settings.setPingDu8(false);
        settings.setSelfDrawOnly(false);
        settings.setTurnSeconds(15);
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "T" + i, i != 0));
        }
        Game game = new Game(settings, players, new Random(seed), scheduler, 60_000);
        game.start(0, false);
        // 起手发的花牌会当场结清，干扰本测试的账，先清干净
        for (GamePlayer p : game.getPlayers()) {
            p.getFlowers().clear();
            p.setScore(0);
        }
        GamePlayer me = game.getPlayers().get(0);
        me.getHand().clear();
        me.getMelds().clear();
        me.getFlowers().clear();
        me.getHand().addAll(hand(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 13));
        me.sortHand();
        return game;
    }

    @Test
    public void selfDrawHuPaysFromThreePlayers() {
        Game game = huGame(7);
        int[] before = new int[4];
        for (GamePlayer p : game.getPlayers()) {
            before[p.getSeat()] = p.getTotalScore();
        }
        Assert.assertTrue("回合选项里应有胡", game.currentOptions(0).contains(Action.Type.HU));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.HU)));
        GameResult r = game.getResult();
        Assert.assertNotNull("应该结算了", r);
        int[] d = r.getDeltas();
        System.out.println("本局净变化：" + d[0] + " / " + d[1] + " / " + d[2] + " / " + d[3]);
        // 庄家（0 号位）自摸屁胡：自摸两份 ×2，收钱的是庄家再翻倍 → 三家各付 4，共进 12
        Assert.assertEquals("庄家自摸三家各付 4 分，赢家 +12", 12, d[0]);
        String payText = r.getWinners().get(0).getPayText();
        Assert.assertTrue("结算面板要说清各家付多少：" + payText,
                payText.contains("自摸") && payText.contains("共进 12 分"));
        Assert.assertEquals("三家各付 4", -4, d[1]);
        Assert.assertEquals("四家加起来应该是 0", 0, d[0] + d[1] + d[2] + d[3]);
        Assert.assertEquals("总分要跟着本局变化", before[0] + 12, game.getPlayers().get(0).getTotalScore());
    }

    @Test
    public void huAfterPayingGangAndFlowerMayEndUpNegative() {
        Game game = huGame(7);
        GamePlayer me = game.getPlayers().get(0);
        // 本局先被别人杠走 / 扭花走了 20 分（当场结清，记在本局分数里）
        me.setScore(me.getScore() - 20);
        game.getPlayers().get(1).setScore(game.getPlayers().get(1).getScore() + 20);
        Assert.assertTrue(game.act(0, Action.of(Action.Type.HU)));
        int[] d = game.getResult().getDeltas();
        System.out.println("先付 20 分再自摸胡：本局净变化 = " + d[0] + "（胡牌 +12）");
        Assert.assertEquals("胡牌 +12 抵掉先付的 20 分", -8, d[0]);
        Assert.assertEquals(0, d[0] + d[1] + d[2] + d[3]);
        GameResult r = game.getResult();
        System.out.println("拆账：胡牌 " + r.getHuDeltas()[0] + " / 花杠 " + r.getFlushDeltas()[0]);
        Assert.assertEquals("胡牌这一下仍是 +12", 12, r.getHuDeltas()[0]);
        Assert.assertEquals("花杠那本账是 -20", -20, r.getFlushDeltas()[0]);
    }

    @Test
    public void discardHuOnlyPointPayerPays() {
        Game game = huGame(7);
        GamePlayer me = game.getPlayers().get(0);
        GamePlayer p1 = game.getPlayers().get(1);
        // 另外三家手上只留字牌，免得他们来碰 / 吃，把测试搞乱
        for (int i = 1; i < 4; i++) {
            GamePlayer o = game.getPlayers().get(i);
            o.getHand().clear();
            o.getHand().addAll(handFrom(4000 + i * 10, 27, 28, 29, 30));
        }
        // 手里留三组顺子 + 条1-3 + 单吊条5，先打掉一张闲张
        me.getHand().clear();
        me.getHand().addAll(hand(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 22));
        me.sortHand();
        int junkId = -1;
        for (TileItem t : me.getHand()) {
            if (t.getCode() == 22) {
                junkId = t.getId();
            }
        }
        Assert.assertTrue(game.act(0, Action.discard(junkId)));
        Assert.assertEquals("轮到下家", 1, game.getCurrentSeat());

        // 下家打出条5，正好点炮
        p1.getHand().clear();
        p1.getHand().addAll(handFrom(3000, 13, 30, 31, 32));
        int hitId = -1;
        for (TileItem t : p1.getHand()) {
            if (t.getCode() == 13) {
                hitId = t.getId();
            }
        }
        Assert.assertTrue(game.act(1, Action.discard(hitId)));
        Assert.assertTrue("应该轮到我响应胡", game.currentOptions(0).contains(Action.Type.HU));
        Assert.assertTrue(game.act(0, Action.of(Action.Type.HU)));

        int[] d = game.getResult().getDeltas();
        System.out.println("接炮胡：本局净变化 = " + d[0] + " / " + d[1] + " / " + d[2] + " / " + d[3]);
        // 0 号位是庄家，接炮收钱也算庄家翻倍 → 闲家点炮付 1 分 → 庄家收 2 分
        Assert.assertEquals("接炮收钱的是庄家，翻倍后 +2", 2, d[0]);
        Assert.assertEquals("闲家点炮付 2", -2, d[1]);
        Assert.assertEquals("其他两家不动", 0, d[2] + d[3]);
    }
}
