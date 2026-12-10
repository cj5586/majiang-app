package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.rule.GameSettings;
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
 * 回合内的小动作不许给倒计时续命（BUG-023），散场要把没打完的局结掉（BUG-046）。
 *
 * <p>这两条都靠「时间」和「结算」说话，所以测试里给一个真的调度器：
 * 没有调度器 {@code scheduleTimeout()} 直接返回，deadline 根本不动，测不出问题。
 */
public class TurnDeadlineTest {

    /** 四家都是真人，免得 maybeTriggerAi 在测试里自动替电脑出牌 */
    private static List<GamePlayer> players() {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, false));
        }
        return players;
    }

    private static GameSettings settings() {
        GameSettings st = new GameSettings();
        st.setHunEnabled(false);
        return st;
    }

    /** 座位 0 手里攥一张花，轮到他出牌 */
    private static Game gameForNiuHua(ScheduledExecutorService scheduler) {
        List<GamePlayer> players = players();
        Game game = new Game(settings(), players, new Random(1), scheduler, 0, null);
        // 扭花要从牌尾补牌，牌墙得先建出来（真机上是 start() 里建的）
        game.wall = new Wall(new Random(1));
        GamePlayer me = players.get(0);
        me.getFlowers().add(new TileItem(99, Tile.FLOWER_SPRING));
        me.setFirstDraw(false);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.hunRolled = true;
        game.phase = Game.Phase.TURN;
        return game;
    }

    @Test
    public void 扭花不把出牌倒计时重新灌满() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(scheduler);
            // 原倒计时还剩 7 秒：扭完还得按这 7 秒走，不能回到满格
            long old = System.currentTimeMillis() + 7_000L;
            game.deadline = old;
            game.niuFlow.doNiuHua(game.players.get(0));
            assertTrue("扭花后 deadline 不能被推后：" + old + " → " + game.deadline,
                    game.deadline <= old);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 原倒计时已过时按新算的走() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Game game = gameForNiuHua(scheduler);
            // 已经超时那一刻才扭的花：没有可还原的原值，得重新起表，
            // 否则这一家永远等不到超时，牌局就卡在这儿了
            long expired = System.currentTimeMillis() - 1_000L;
            game.deadline = expired;
            game.niuFlow.doNiuHua(game.players.get(0));
            assertTrue("过期倒计时应被重新起表：" + expired + " → " + game.deadline,
                    game.deadline > expired);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 倒计时到点就自动出牌_扭牌不能把超时往后拖() throws Exception {
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        try {
            Game game = gameForNiuHua(scheduler);
            game.actionTimeoutSeconds = 1;
            // 这一手只剩 600 毫秒：扭完花（会重排超时任务）之后必须还是 600 毫秒到点，
            // 不能变成「扭牌那一刻 + 15 秒」——那就是测试说的「倒数归零了牌桌不动」
            game.deadline = System.currentTimeMillis() + 600L;
            game.niuFlow.doNiuHua(game.players.get(0));
            long due = game.deadline;

            // 给它 1.2 秒：到点必须已经自动打出一张，牌桌不能停在那儿等人
            Thread.sleep(1_200L);
            assertTrue("到点没有自动出牌，deadline=" + due + " 现在=" + System.currentTimeMillis(),
                    !game.players.get(0).getDiscards().isEmpty()
                            || game.phase == Game.Phase.FINISHED);
        } finally {
            scheduler.shutdownNow();
        }
    }

    /**
     * 2026-12-07 爸爸定 B：单机局也读 15 秒——只要人在看牌（前端 8 秒内拉过状态）。
     * <p>到点照样替他打一张，不能出现「数字停在那儿、牌桌不动」。
     */
    @Test
    public void 单机在看牌时照常读秒并替他出牌() throws Exception {
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        try {
            List<GamePlayer> players = new ArrayList<>();
            for (int seat = 0; seat < 4; seat++) {
                // 座位 0 是真人，另外三家是电脑
                players.add(new GamePlayer(seat, "P" + seat, "t" + seat, seat != 0));
            }
            Game game = new Game(settings(), players, new Random(1), scheduler, 0, null);
            game.actionTimeoutSeconds = 1;
            game.phase = Game.Phase.TURN;
            game.currentSeat = 0;
            GamePlayer me = players.get(0);
            me.getHand().add(new TileItem(0, 0));   // 一万
            me.getHand().add(new TileItem(1, 1));   // 二万
            // 刚刚轮询过 = 人正在看牌
            me.setLastSeen(System.currentTimeMillis());

            assertTrue("一真人三电脑就该算单机", game.singleHumanNow());
            game.aiFlow.scheduleTimeout();
            assertTrue("人在看牌时要挂读秒，deadline=" + game.deadline,
                    game.deadline > System.currentTimeMillis());

            // 等过 1 秒的超时线：必须已经替他打出一张
            Thread.sleep(1_600L);
            assertTrue("读秒到点要替他打一张",
                    !me.getDiscards().isEmpty() || game.phase == Game.Phase.FINISHED);
        } finally {
            scheduler.shutdownNow();
        }
    }

    /**
     * 2026-12-10 爸爸口径：单机也按出牌时限办 —— 到点没出就托管（没有房间回调时退回随机打一张）。
     * <p>不再保留「单机不读秒、切后台就冻住」的老口径：桌面上只有一个人，照样会把牌局卡死。
     */
    @Test
    public void 单机到点也按托管处理() throws Exception {
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        try {
            List<GamePlayer> players = new ArrayList<>();
            for (int seat = 0; seat < 4; seat++) {
                players.add(new GamePlayer(seat, "P" + seat, "t" + seat, seat != 0));
            }
            Game game = new Game(settings(), players, new Random(1), scheduler, 0, null);
            game.actionTimeoutSeconds = 1;
            game.phase = Game.Phase.TURN;
            game.currentSeat = 0;
            GamePlayer me = players.get(0);
            me.getHand().add(new TileItem(0, 0));
            me.getHand().add(new TileItem(1, 1));
            game.aiFlow.scheduleTimeout();
            assertTrue("单机也要挂读秒", game.deadline > System.currentTimeMillis());

            Thread.sleep(1_600L);
            assertTrue("到点要替他托管，手牌有变化或者已经收摊",
                    !me.getDiscards().isEmpty()
                            || me.getHand().size() != 2
                            || game.phase == Game.Phase.FINISHED);
        } finally {
            scheduler.shutdownNow();
        }
    }

    /**
     * BUG-068：2 个真人的联机局，另一家退出被托管（setAi(true)）之后，
     * 下一拍就必须按「只剩一个真人」处理——不能靠开局算一次的快照。
     */
    @Test
    public void 另一家退出托管后立刻按单机处理() {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, seat >= 2));
        }
        Game game = new Game(settings(), players, new Random(1), null, 0, null);
        assertTrue("两个真人时还不该算单机", !game.singleHumanNow());

        // 座位 1 退出：Room.quitByToken 里就是这么转托管的
        players.get(1).setAi(true);
        assertTrue("另一家退出后应立刻按单机处理", game.singleHumanNow());
    }

    @Test
    public void 散场时把没打完的这局结掉() {
        List<GamePlayer> players = players();
        Game game = new Game(settings(), players, new Random(1), null, 0, null);
        // 局内三家各输 5 分、座位 0 赢 15：散场结算后这些分得落进累计分。
        // 用 addScore 而不是 setScore——真机上局内分就是这么进来的（累计分同时动）
        players.get(0).addScore(15);
        players.get(1).addScore(-5);
        players.get(2).addScore(-5);
        players.get(3).addScore(-5);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.phase = Game.Phase.TURN;

        game.settleForClose("房间散场，本局按荒庄结算");

        assertEquals(Game.Phase.FINISHED, game.phase);
        assertNotNull("散场也要出一份结算结果", game.result);
        assertTrue("结算说明要说清是散场：" + game.result.getSummary(),
                game.result.getSummary().contains("散场"));
        // 局内那 15 分当场已进累计分，结算按 delta 再落一次时不能算两遍
        assertEquals(15, players.get(0).getTotalScore());
        assertEquals(-5, players.get(1).getTotalScore());
    }

    @Test
    public void 已结束的局不会被重复结算() {
        List<GamePlayer> players = players();
        Game game = new Game(settings(), players, new Random(1), null, 0, null);
        players.get(0).setScore(15);
        game.phase = Game.Phase.FINISHED;
        int before = players.get(0).getTotalScore();

        game.settleForClose("房间散场，本局按荒庄结算");

        assertEquals("已经结束的局再调一次不能多算分", before, players.get(0).getTotalScore());
    }
}
