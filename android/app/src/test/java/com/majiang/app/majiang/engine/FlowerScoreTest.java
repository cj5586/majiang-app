package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;

import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.NiuRules;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.Wall;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 扭花花分：把「谁扭、扭几张、各家付多少」钉死在测试里。
 *
 * <p>2026-12-11 爸爸口径：每张花每家付 1 分；一笔分只要付钱的或收钱的是庄家就 ×2，只乘一次。
 * 四种情形（见 {@code assets/RULES.md} 3.1）：
 * <ul>
 *     <li>闲家扭 1 张：庄付 2、两个闲家各付 1，收 4；</li>
 *     <li>闲家扭 2 张：庄付 4、两个闲家各付 2，收 8；</li>
 *     <li>庄家扭 1 张：三家各付 2，收 6；</li>
 *     <li>庄家扭 2 张：三家各付 4，收 12。</li>
 * </ul>
 * 以前「两张统一按 2 分算」的写法在 1 张、2 张这两档上结果一样，只有 3 张以上才会差；
 * 春夏一共两张花，所以这套用例把能出现的档位全锁住了。
 *
 * @author PC
 */
public class FlowerScoreTest {

    /** 每家的起始分：差值好算，也贴近真机上的开局分 */
    private static final int OPENING = 20;

    /**
     * 造一局只差「点一下扭花」的牌面：指定谁扭、谁是庄、手里几张花。
     *
     * @param niuSeat      扭花的人坐哪
     * @param dealerSeat   庄家坐哪
     * @param flowerCount  手里攥着几张花
     * @param scheduler    定时器（测试里自己关）
     * @return 可以直接调 {@code doNiuHua} 的对局
     */
    private static Game gameForNiuHua(int niuSeat, int dealerSeat, int flowerCount,
                                      ScheduledExecutorService scheduler) {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            GamePlayer player = new GamePlayer(seat, "P" + seat, "t" + seat, false);
            player.addScore(OPENING);
            players.add(player);
        }
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        Game game = new Game(settings, players, new Random(7), scheduler, 0, null);
        // 扭花要从牌尾补牌，牌墙得先建出来（真机上是 start() 里建的）
        game.wall = new Wall(new Random(7));
        game.dealerSeat = dealerSeat;
        game.currentSeat = niuSeat;
        game.hunRolled = true;
        game.phase = Game.Phase.TURN;
        GamePlayer niuPlayer = players.get(niuSeat);
        int[] flowerCodes = {Tile.FLOWER_SPRING, Tile.FLOWER_SUMMER};
        for (int index = 0; index < flowerCount; index++) {
            niuPlayer.getFlowers().add(new TileItem(90 + index, flowerCodes[index]));
        }
        niuPlayer.setFirstDraw(false);
        return game;
    }

    @Test
    public void 每张花算一分不封顶() {
        assertEquals("1 张花每家 1 分", 1, NiuRules.flowerPer(1));
        assertEquals("2 张花每家 2 分", 2, NiuRules.flowerPer(2));
        assertEquals("以后加秋、冬两张也按张算", 4, NiuRules.flowerPer(4));
    }

    @Test
    public void 闲家扭一张花收四分() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(0, 1, 1, scheduler);
            game.niuFlow.doNiuHua(game.players.get(0));
            assertEquals("闲家扭 1 张：庄付 2、两闲各付 1，共收 4", OPENING + 4, game.players.get(0).getScore());
            assertEquals("庄家付 2", OPENING - 2, game.players.get(1).getScore());
            assertEquals("闲家各付 1", OPENING - 1, game.players.get(2).getScore());
            assertEquals("闲家各付 1", OPENING - 1, game.players.get(3).getScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 闲家扭两张花收八分() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(0, 1, 2, scheduler);
            game.niuFlow.doNiuHua(game.players.get(0));
            assertEquals("闲家扭 2 张：庄付 4、两闲各付 2，共收 8", OPENING + 8, game.players.get(0).getScore());
            assertEquals("庄家付 4", OPENING - 4, game.players.get(1).getScore());
            assertEquals("闲家各付 2", OPENING - 2, game.players.get(2).getScore());
            assertEquals("闲家各付 2", OPENING - 2, game.players.get(3).getScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 庄家扭一张花收六分() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(0, 0, 1, scheduler);
            game.niuFlow.doNiuHua(game.players.get(0));
            assertEquals("庄家扭 1 张：三家各付 2，共收 6", OPENING + 6, game.players.get(0).getScore());
            assertEquals("闲家付 2", OPENING - 2, game.players.get(1).getScore());
            assertEquals("闲家付 2", OPENING - 2, game.players.get(2).getScore());
            assertEquals("闲家付 2", OPENING - 2, game.players.get(3).getScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 庄家扭两张花收十二分() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(0, 0, 2, scheduler);
            game.niuFlow.doNiuHua(game.players.get(0));
            assertEquals("庄家扭 2 张：三家各付 4，共收 12", OPENING + 12, game.players.get(0).getScore());
            assertEquals("闲家付 4", OPENING - 4, game.players.get(1).getScore());
            assertEquals("闲家付 4", OPENING - 4, game.players.get(2).getScore());
            assertEquals("闲家付 4", OPENING - 4, game.players.get(3).getScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 局末清花跟手动扭花同一套账() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(0, 1, 2, scheduler);
            // 玩家一直没点扭花，直接进结算：局末清花要按同一口径补上这 8 分
            game.settleFlow.settleLeftFlowers();
            assertEquals("闲家 2 张花没扭：庄付 4、两闲各付 2，共收 8",
                    OPENING + 8, game.players.get(0).getScore());
            assertEquals("庄家付 4", OPENING - 4, game.players.get(1).getScore());
            assertEquals("闲家各付 2", OPENING - 2, game.players.get(2).getScore());
            assertEquals("闲家各付 2", OPENING - 2, game.players.get(3).getScore());
            assertEquals("清完手里不该再有花", 0, game.players.get(0).getFlowers().size());
        } finally {
            scheduler.shutdownNow();
        }
    }
}
