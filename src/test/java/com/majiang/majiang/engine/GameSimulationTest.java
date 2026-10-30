package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import com.majiang.majiang.rule.Tile;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 全流程模拟测试：4 个电脑对打，验证流程不卡死、能正常胡牌、分数零和。
 */
public class GameSimulationTest {

    private static ScheduledExecutorService scheduler;

    @BeforeClass
    public static void setUp() {
        scheduler = Executors.newScheduledThreadPool(2);
    }

    @AfterClass
    public static void tearDown() {
        scheduler.shutdownNow();
    }

    private List<GamePlayer> aiPlayers() {
        List<GamePlayer> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "电脑" + i, "AI" + i, true));
        }
        return players;
    }

    @Test
    public void simulateHundredGames() {
        int winGames = 0;
        int drawGames = 0;
        int totalActions = 0;
        int niuCount = 0;
        for (int g = 0; g < 100; g++) {
            GameSettings settings = new GameSettings();
            settings.setRequire258(g % 2 == 0);
            settings.setHunEnabled(g % 5 == 0);
            settings.setKouTing(g % 3 == 0);
            settings.setPingDu8(g % 7 == 0);
            Game game = new Game(settings, aiPlayers(), new Random(g * 31L), scheduler, 0);
            game.start(g % 4, false);
            Assert.assertEquals("第 " + g + " 局没有正常结束", Game.Phase.FINISHED, game.getPhase());
            Assert.assertNotNull(game.getResult());
            GameResult result = game.getResult();
            int sum = 0;
            for (int d : result.getDeltas()) {
                sum += d;
            }
            Assert.assertEquals("分数必须零和", 0, sum);
            for (GamePlayer p : game.getPlayers()) {
                int count = p.getHand().size();
                Assert.assertTrue("手牌张数异常：" + count, count >= 0 && count <= 14);
                Assert.assertTrue("花牌应即时结算，不应留在手上", p.getFlowers().isEmpty());
                int total = count + 3 * p.getMelds().size();
                Assert.assertTrue("手牌与副露数量不守恒：" + total + "（玩家 " + p.getSeat() + "）",
                        total == 13 || total == 14);
            }
            for (String line : game.getLogs()) {
                if (line.contains("扭牌")) {
                    niuCount++;
                }
            }
            if (result.isDrawGame()) {
                drawGames++;
            } else {
                winGames++;
                Assert.assertFalse(result.getWinners().isEmpty());
                for (GameResult.Winner w : result.getWinners()) {
                    Assert.assertTrue("胡牌必须至少有一种牌型", !w.getTypes().isEmpty());
                    Assert.assertTrue("胡牌分数应为正", w.getScore() > 0);
                }
            }
            totalActions++;
        }
        System.out.println("模拟 " + totalActions + " 局：胡牌 " + winGames + " 局，荒庄 " + drawGames
                + " 局，扭牌 " + niuCount + " 次");
        Assert.assertTrue("电脑应该能频繁胡牌，实际：" + winGames, winGames >= 50);
        Assert.assertTrue("100 局里应该出现扭牌，实际：" + niuCount, niuCount >= 1);
    }

    @Test
    public void testWallAndHun() {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(true);
        Game game = new Game(settings, aiPlayers(), new Random(7), scheduler, 0);
        game.start(0, false);
        Assert.assertTrue(game.getHunCode() >= 0 && game.getHunCode() < Tile.KIND_COUNT);
    }

    @Test
    public void testTimeoutAutoDiscard() throws Exception {
        GameSettings settings = new GameSettings();
        settings.setTurnSeconds(1);
        List<GamePlayer> humans = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            humans.add(new GamePlayer(i, "玩家" + i, "T" + i, false));
        }
        Game game = new Game(settings, humans, new Random(11), scheduler, 0);
        game.start(0, false);
        Assert.assertEquals(Game.Phase.TURN, game.getPhase());
        int before = game.playerOf(0).getHand().size();
        Thread.sleep(1800);
        Assert.assertNotEquals("超时后应自动出牌", before, game.playerOf(0).getHand().size());
        // 打出去的牌可能被别人吃/碰，那就进响应阶段等下家操作；不能还停在庄家的摸打回合
        Assert.assertTrue("出完牌要往下走：轮到下家，或等别人响应",
                game.getCurrentSeat() == 1 || game.getPhase() == Game.Phase.RESPONSE);
    }

    @Test
    public void testHumanCanDiscardByApi() {
        GameSettings settings = new GameSettings();
        List<GamePlayer> humans = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            humans.add(new GamePlayer(i, "玩家" + i, "T" + i, false));
        }
        Game game = new Game(settings, humans, new Random(3), scheduler, 0);
        game.start(0, false);
        GamePlayer p = game.playerOf(0);
        int handBefore = p.getHand().size();
        int tileId = p.getHand().get(0).getId();
        Assert.assertTrue(game.act(0, Action.discard(tileId)));
        Assert.assertEquals(handBefore - 1, p.getHand().size());
        Assert.assertEquals(1, p.getDiscards().size());
        // 不是自己回合时不能出牌
        Assert.assertFalse(game.act(0, Action.discard(p.getHand().get(0).getId())));
    }
}
