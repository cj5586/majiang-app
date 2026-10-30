package com.majiang.majiang.room;

import com.majiang.majiang.rule.GameSettings;
import org.junit.Assert;
import org.junit.Test;

/**
 * 庄家与圈风规则：庄家连庄不换庄，输了换下家，4 圈打完换桌重新摇骰。
 */
public class RoomDealerTest {

    private Room newRoom() {
        GameSettings st = new GameSettings();
        Room room = new Room("1", "test", st, true, null, 0);
        for (int i = 0; i < 4; i++) {
            room.addHuman("p" + i);
        }
        room.setDealerSeat(0);
        room.setRoundIndex(1);
        room.setRoundProgress(0);
        room.setTableOver(false);
        room.setDiceDecide(true);
        return room;
    }

    @Test
    public void dealerKeepsSeatWhenDealerWins() {
        Room room = newRoom();
        for (int i = 0; i < 8; i++) {
            room.applyHandResult(false, true);
            Assert.assertEquals(0, room.getDealerSeat());
            Assert.assertEquals(1, room.getRoundIndex());
            Assert.assertFalse(room.isTableOver());
            Assert.assertFalse("连庄不需要重新摇骰", room.isDiceDecide());
            Assert.assertEquals("胡牌连庄", room.getDealerReason());
        }
    }

    @Test
    public void drawKeepsDealer() {
        Room room = newRoom();
        room.applyHandResult(true, false);
        Assert.assertEquals(0, room.getDealerSeat());
        Assert.assertEquals(0, room.getRoundProgress());
        Assert.assertEquals("荒庄连庄", room.getDealerReason());
    }

    /** 局名：东一局 → 南一局 → 西一局 → 北一局 → 东二局，连庄时不变 */
    @Test
    public void handNameFollowsDealerOrder() {
        Room room = newRoom();
        Assert.assertEquals("东一局", room.handName());

        room.applyHandResult(false, false);
        Assert.assertEquals("南一局", room.handName());
        room.applyHandResult(false, false);
        Assert.assertEquals("西一局", room.handName());
        room.applyHandResult(false, false);
        Assert.assertEquals("北一局", room.handName());
        room.applyHandResult(false, false);
        Assert.assertEquals("东二局", room.handName());

        // 连庄不换局名
        room.applyHandResult(false, true);
        Assert.assertEquals("东二局", room.handName());
        room.applyHandResult(true, false);
        Assert.assertEquals("东二局", room.handName());
    }

    @Test
    public void dealerLosesToNextSeat() {
        Room room = newRoom();
        room.applyHandResult(false, false);
        Assert.assertEquals(1, room.getDealerSeat());
        Assert.assertEquals("下家坐庄", room.getDealerReason());
        Assert.assertEquals(1, room.getRoundProgress());
        Assert.assertFalse(room.isDiceDecide());

        room.applyHandResult(false, false);
        Assert.assertEquals(2, room.getDealerSeat());
        Assert.assertEquals(1, room.getRoundIndex());
    }

    @Test
    public void fourRoundsEndTheTable() {
        Room room = newRoom();
        String[] winds = {"东", "南", "西", "北"};
        int rotations = 0;
        // 4 圈 × 4 个庄次 = 16 次换庄
        for (int round = 0; round < 4; round++) {
            Assert.assertEquals(winds[round], room.roundWind());
            for (int seat = 0; seat < 4; seat++) {
                room.applyHandResult(false, false);
                rotations++;
                Assert.assertEquals((rotations) % 4, room.getDealerSeat());
            }
        }
        Assert.assertEquals(16, rotations);
        Assert.assertTrue("4 圈打完本桌结束", room.isTableOver());
        Assert.assertEquals("北", room.roundWind());
        Assert.assertEquals("北四局", room.handName());

        room.newTable();
        Assert.assertEquals(2, room.getTableNo());
        Assert.assertEquals(1, room.getRoundIndex());
        Assert.assertEquals("东", room.roundWind());
        Assert.assertFalse(room.isTableOver());
        Assert.assertTrue("新桌要重新摇骰定庄", room.isDiceDecide());
    }

    /** 4 圈打完后点「开新桌」：桌号 +1、回到东风圈、重新摇骰定庄 */
    @Test
    public void nextHandStartsNewTableAfterFourRounds() {
        java.util.concurrent.ScheduledExecutorService scheduler =
                java.util.concurrent.Executors.newScheduledThreadPool(2);
        try {
            GameSettings st = new GameSettings();
            Room room = new Room("2", "t", st, true, scheduler, 0);
            for (int i = 0; i < 4; i++) {
                room.addHuman("p" + i);
            }
            room.setStatus(Room.Status.FINISHED);
            room.setDealerSeat(2);
            room.setRoundIndex(4);
            room.setRoundProgress(0);
            room.setTableOver(true);
            room.setDiceDecide(false);

            String err = room.nextHand(room.getSeats()[0].getToken());
            Assert.assertNull(err);
            Assert.assertEquals(2, room.getTableNo());
            Assert.assertEquals(1, room.getRoundIndex());
            Assert.assertEquals("东", room.roundWind());
            Assert.assertFalse(room.isTableOver());
            Assert.assertTrue("新桌要重新摇骰定庄", room.isDiceDecide());
            Assert.assertEquals("点大坐庄", room.getDealerReason());
            Assert.assertEquals(Room.Status.PLAYING, room.getStatus());
            Assert.assertEquals(1, room.getHandNo());
        } finally {
            scheduler.shutdownNow();
        }
    }
}
