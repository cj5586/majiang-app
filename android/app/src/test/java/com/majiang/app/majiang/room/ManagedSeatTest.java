package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * BUG-070 / BUG-051：托管与收回。
 *
 * <p>口径（用户拍板，2026-12-07 再确认）：托管就等于跑了 —— 当场按中途退出扣 2 分，
 * 电脑替他打的输赢一概不记到他头上；牌局没散人就回来，这 2 分退回、托管期间输赢作废，
 * 接着自己打；不回来就散房。
 */
public class ManagedSeatTest {

    private static void markPlaying(Room room) throws Exception {
        Field f = Room.class.getDeclaredField("status");
        f.setAccessible(true);
        f.set(room, Room.Status.PLAYING);
    }

    private static GamePlayer byName(Room room, String name) {
        for (GamePlayer p : room.getSeats()) {
            if (p != null && name.equals(p.getName())) {
                return p;
            }
        }
        return null;
    }

    private static String disk(File dir) {
        try {
            return new String(Files.readAllBytes(new File(dir, "scores.json").toPath()), "UTF-8");
        } catch (Exception e) {
            return "读不到：" + e;
        }
    }

    @Test
    public void 掉线转电脑后用原设备token能把座位收回来() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r1", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            markPlaying(room);

            // 掉线（不是主动退出）：座位转电脑，但记着原 token
            assertTrue(room.quitByToken("t1", false));
            GamePlayer jia = byName(room, "甲");
            assertTrue("掉线后这一座由电脑接着打", jia.isAi());
            assertTrue("掉线是托管，不是退出", jia.isManaged());
            assertEquals("原设备 token 要留着认人", "t1", jia.getReclaimToken());

            // 人回来了：轮询就把座位还给他（掉线托管连轮询都认）
            assertTrue(room.reclaim("t1", false));
            assertFalse("收回来就不能再是电脑", jia.isAi());
            assertFalse(jia.isManaged());
            assertEquals("座位令牌要恢复成他自己的", "t1", jia.getToken());

            // 再收一次什么都没发生
            assertFalse(room.reclaim("t1", false));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 在线挂机托管只认真操作轮询收不回来() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r2", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            markPlaying(room);

            GamePlayer jia = byName(room, "甲");
            assertTrue(room.markManaged(jia.getSeat(), "3 分钟没动"));
            assertTrue(jia.isAi());
            assertTrue(jia.getReclaimToken() != null);

            // 人还在轮询（只是没动手）：不能因为轮询就把托管取消掉
            assertFalse("轮询不算操作", room.reclaim("t1", false));
            assertTrue("没动手就继续托管", jia.isAi());

            // 真的点了一下：立刻收回
            assertTrue("操作一下就要接回来", room.reclaim("t1", true));
            assertFalse(jia.isAi());
            assertFalse(jia.isManaged());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 托管只保到本局结束_人没回来座位就收掉() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r4", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addHuman("乙", "t2");
            room.addAi();
            room.addAi();
            markPlaying(room);

            GamePlayer jia = byName(room, "甲");
            assertTrue(room.markManaged(jia.getSeat(), "掉线"));
            // 本局打完（结算页）
            Field f = Room.class.getDeclaredField("status");
            f.setAccessible(true);
            f.set(room, Room.Status.FINISHED);

            // 乙点「继续」：甲还没回来 → 甲的座位直接空出，房间退回等待，等人补位
            assertNull(room.nextHand("t2"));
            assertNull("托管未归的座位要空出来", byName(room, "甲"));
            assertTrue("人不够就回等待房间", room.getStatus() == Room.Status.WAITING);
            assertTrue(room.hasEmptySeat());
            assertNotNull("回来的那个还坐着", byName(room, "乙"));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 一个真人都不剩时房间直接解散不再挂着() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            // 单机：自己 + 三家电脑
            Room room = new Room("r5", "单机房", new GameSettings(), true, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            final boolean[] dissolved = {false};
            room.setOnDissolved(() -> dissolved[0] = true);
            markPlaying(room);

            // 人掉线没回来，本局结束
            GamePlayer jia = byName(room, "甲");
            assertTrue(room.markManaged(jia.getSeat(), "掉线"));
            Field f = Room.class.getDeclaredField("status");
            f.setAccessible(true);
            f.set(room, Room.Status.FINISHED);

            // 清座以后一个真人都不剩：房间要结账并喊解散，不能留三家电脑空转
            // 这里用一个不匹配托管座位的 token 模拟「托管的人没回来，由别人推进下一局」；
            // 若用他本人的 token，等于他自己点了继续 —— 那是「回来了」，座位会先被收回。
            assertNull(room.nextHand("t-none"));
            assertTrue("没有真人必须解散", dissolved[0]);
            assertFalse("解散后房间里不该还有真人", room.hasHuman());
            assertNull("托管那一位的座位已经清掉", byName(room, "甲"));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 托管当场按退出扣两分且电脑打的分不写回本人账本() throws Exception {
        File dir = Files.createTempDirectory("mj-managed").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-only3");
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r3", "测试房", new GameSettings(), false, scheduler, 0);
            room.setScoreArchive(archive);
            room.addHuman("甲", "t1");
            room.addHuman("乙", "t2");
            markPlaying(room);

            GamePlayer jia = byName(room, "甲");
            jia.setTotalScore(11);
            // 2026-12-10 爸爸口径：托管本身不扣分，掉线（WebSocket 已断）才按中途退出扣 2 分
            jia.setDisconnected(true);
            assertTrue(room.markManaged(jia.getSeat(), "掉线"));
            assertEquals("托管当场扣 2 分", 9, jia.getTotalScore());
            assertEquals("扣的分马上写进账本", 9, archive.peek(jia.getLedgerKey()));

            // 之后电脑替他胡了一把，账面涨到 40 —— 但这与他无关
            jia.setScore(29);
            jia.setTotalScore(40);
            GamePlayer yi = byName(room, "乙");
            yi.setTotalScore(9);

            room.persistScoresAtClose();
            assertEquals("电脑替他赢的分不往回加 | 盘=" + disk(dir),
                    9, archive.peek(jia.getLedgerKey()));
            // 旁边那个自己打的人照常落账
            assertEquals("自己打的人照常落账", 9, archive.peek(yi.getLedgerKey()));
            // 托管座位那部分差额记进公共科目，账本整体仍然平（9 + 9 + 31 = 49）
            assertEquals("差额记公共科目 | 盘=" + disk(dir),
                    31, archive.peek(Room.MANAGED_POOL_KEY));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 托管没到散场人就回来扣的两分退回() throws Exception {
        File dir = Files.createTempDirectory("mj-managed-back").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-only3b");
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r6", "测试房", new GameSettings(), false, scheduler, 0);
            room.setScoreArchive(archive);
            room.addHuman("甲", "t1");
            room.addHuman("乙", "t2");
            markPlaying(room);

            GamePlayer jia = byName(room, "甲");
            jia.setTotalScore(11);
            jia.setDisconnected(true);
            assertTrue(room.markManaged(jia.getSeat(), "掉线"));
            assertEquals(9, jia.getTotalScore());

            // 托管期间电脑替他打亏了，账面掉到 2 —— 回来一样作废
            jia.setTotalScore(2);
            assertTrue("牌局没结束，回来的座位要收回去", room.reclaim("t1", true));
            assertEquals("回到托管那一刻的分，扣的 2 分退回", 11, jia.getTotalScore());
            assertEquals("退分马上落账", 11, archive.peek(jia.getLedgerKey()));

            room.persistScoresAtClose();
            assertEquals("收回以后照常按实际分落账", 11, archive.peek(jia.getLedgerKey()));
            assertEquals("没有托管差额就不该有公共科目", -1, archive.peek(Room.MANAGED_POOL_KEY));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
