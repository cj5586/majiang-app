package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 爸爸 2026-12-08 口径：玩家长时间不出牌要自动转托管。
 *
 * <p>这里钉住两件事：
 * <ol>
 *   <li>判的是「最后一次动手」，不是「最后一次轮询」—— 玩家开着页面、轮询一直在，
 *       但 3 分钟一张牌没出，照样要托管（改之前拿 lastSeen 判，永远判不到）；</li>
 *   <li>刚动过手的人不会被误判托管。</li>
 * </ol>
 */
public class RoomIdleManagedTest {

    /**
     * 把房间摆成「正在打」：状态改成 PLAYING，并塞进一个阶段为 TURN 的 Game。
     * <p>{@code checkIdleManaged} 要求 game 非空且阶段不是 FINISHED，光改 status 不够。
     */
    private static void attachPlayingGame(Room room, ScheduledExecutorService scheduler) throws Exception {
        List<GamePlayer> list = new ArrayList<>();
        for (GamePlayer p : room.getSeats()) {
            if (p != null) {
                list.add(p);
            }
        }
        Game game = new Game(new GameSettings(), list, new Random(20261208L), scheduler, 0, null);
        Field phaseField = Game.class.getDeclaredField("phase");
        phaseField.setAccessible(true);
        phaseField.set(game, Game.Phase.TURN);
        Field gameField = Room.class.getDeclaredField("game");
        gameField.setAccessible(true);
        gameField.set(room, game);
        Field statusField = Room.class.getDeclaredField("status");
        statusField.setAccessible(true);
        statusField.set(room, Room.Status.PLAYING);
    }

    private static long[] seatActAt(Room room) throws Exception {
        Field f = Room.class.getDeclaredField("seatActAt");
        f.setAccessible(true);
        return (long[]) f.get(room);
    }

    private static GamePlayer byName(Room room, String name) {
        for (GamePlayer p : room.getSeats()) {
            if (p != null && name.equals(p.getName())) {
                return p;
            }
        }
        return null;
    }

    @Test
    public void 轮询一直在但三分钟没动手也要转托管() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r7", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachPlayingGame(room, scheduler);

            GamePlayer jia = byName(room, "甲");
            long now = System.currentTimeMillis();
            // 心跳是最新的：人就在屏幕前看着
            jia.setLastSeen(now);
            // 但手上 3 分钟没动
            seatActAt(room)[jia.getSeat()] = now - Room.IDLE_MANAGE_MS - 1000L;

            assertEquals("该转一个人", 1, room.checkIdleManaged(now));
            assertTrue("整座交给电脑", jia.isAi());
            assertTrue("这是托管（还能收回来），不是主动退出", jia.isManaged());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 托管不等于人走了_房间不能被当成空房删掉() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r9", "单机房", new GameSettings(), true, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachPlayingGame(room, scheduler);

            GamePlayer jia = byName(room, "甲");
            assertTrue(room.markManaged(jia.getSeat(), "3 分钟没动"));
            // 单机房里唯一那个真人被托管后，hasHuman 若只看 !isAi，这里就是 false，
            // 清理任务会当场把房间删掉（玩家回首页、还白扣 2 分）
            assertTrue("托管的人还占着座位，房间要留着等他回来", room.hasHuman());

            // 点一下就把座位收回来，扣的 2 分退回
            assertTrue(room.reclaim("t1", true));
            assertFalse(jia.isAi());
            assertTrue(room.hasHuman());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 结算页点继续先把人收回来_不能当成没回来清掉() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r10", "单机房", new GameSettings(), true, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            Field statusField = Room.class.getDeclaredField("status");
            statusField.setAccessible(true);
            statusField.set(room, Room.Status.PLAYING);

            GamePlayer jia = byName(room, "甲");
            jia.setTotalScore(11);
            jia.setDisconnected(true);
            assertTrue(room.markManaged(jia.getSeat(), "出牌到时限没出"));
            assertEquals("托管当场扣 2 分", 9, jia.getTotalScore());

            // 本局由电脑替他打完，进结算页
            statusField.set(room, Room.Status.FINISHED);

            // 他回来点「继续」：这一下就是真实操作，座位要收回、扣的分要退
            room.nextHand("t1");
            assertNotNull("人还在桌上，座位不能被清掉", byName(room, "甲"));
            assertFalse(jia.isAi());
            assertEquals("扣的 2 分退回", 11, jia.getTotalScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 刚动过手的人不会被误判托管() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r8", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachPlayingGame(room, scheduler);

            GamePlayer jia = byName(room, "甲");
            // 从没动过手（0）时按「现在是基线」处理，不能一开局就判 3 分钟没动
            assertEquals("刚开局不该托管", 0, room.checkIdleManaged(System.currentTimeMillis()));
            assertFalse(jia.isAi());
        } finally {
            scheduler.shutdownNow();
        }
    }

    /** 直接改「最后一次真人动手」的时间，省得等真过 30 分钟 */
    private static void setLastHumanActAt(Room room, long at) throws Exception {
        Field f = Room.class.getDeclaredField("lastHumanActAt");
        f.setAccessible(true);
        f.setLong(room, at);
    }

    @Test
    public void 开着局却半小时没人真动手_按僵尸房收掉() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r11", "单机房", new GameSettings(), true, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachPlayingGame(room, scheduler);

            long now = System.currentTimeMillis();
            long ttl = 30L * 60 * 1000;
            setLastHumanActAt(room, now - ttl - 1000L);

            // 全员托管卡在 PLAYING：hasHuman 说「人还在」、stale 又只收非 PLAYING，
            // 两条清理路径都进不去，只能靠这条兜底
            assertTrue(room.hasHuman());
            assertTrue("半小时没人真动手，该收", room.idlePlayingTooLong(now, ttl));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 刚有人出过牌就不算僵尸房() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r12", "单机房", new GameSettings(), true, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachPlayingGame(room, scheduler);

            long now = System.currentTimeMillis();
            long ttl = 30L * 60 * 1000;
            setLastHumanActAt(room, now - 60_000L);
            assertFalse("一分钟前还出过牌，不能收", room.idlePlayingTooLong(now, ttl));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 没开局的或没真人动过手的房间都不按僵尸房处理() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            long now = System.currentTimeMillis();
            long ttl = 30L * 60 * 1000;

            // ① 还在等人：状态不是 PLAYING
            Room waiting = new Room("r13", "等人的房", new GameSettings(), false, scheduler, 0);
            waiting.addHuman("甲", "t1");
            setLastHumanActAt(waiting, now - ttl - 1000L);
            assertFalse("没开局的房间交给 idle-1h 那条", waiting.idlePlayingTooLong(now, ttl));

            // ② 开着局，但还没有真人动过手（lastHumanActAt 仍是 0）
            Room fresh = new Room("r14", "刚开局", new GameSettings(), false, scheduler, 0);
            fresh.addHuman("乙", "t2");
            fresh.addAi();
            fresh.addAi();
            fresh.addAi();
            attachPlayingGame(fresh, scheduler);
            assertFalse("判不出「多久没动」，不能收", fresh.idlePlayingTooLong(now, ttl));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
