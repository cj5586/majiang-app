package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 定庄骰还没摇完，界面不许把庄家亮出来。
 * <p>
 * 庄家的点数开局就算好了（{@code dealerSeat} 一直是真值），前端只能靠
 * {@code dealerPending} 这个开关决定「显示待定还是显示庄家」。
 * 这里钉住这条契约：过场没播完 → true；播完（进开门那一步）→ false。
 *
 * @author PC
 */
public class DealerPendingTest {

    /** 把 dealerRevealed 摆成指定状态（真实流程由 Room 自己改，这里只验视图映射）。 */
    private static void setRevealed(Room room, boolean revealed) throws Exception {
        Field field = Room.class.getDeclaredField("dealerRevealed");
        field.setAccessible(true);
        field.setBoolean(room, revealed);
    }

    /** 给房间挂一个还没发完牌的 Game：build 里有几处要读 game。 */
    private static void attachDealingGame(Room room, ScheduledExecutorService scheduler) throws Exception {
        List<GamePlayer> list = new ArrayList<>();
        for (GamePlayer p : room.getSeats()) {
            if (p != null) {
                list.add(p);
            }
        }
        Game game = new Game(new GameSettings(), list, new Random(20261209L), scheduler, 0, null);
        Field gameField = Room.class.getDeclaredField("game");
        gameField.setAccessible(true);
        gameField.set(room, game);
        Field statusField = Room.class.getDeclaredField("status");
        statusField.setAccessible(true);
        statusField.set(room, Room.Status.PLAYING);
    }

    @Test
    public void 定庄过场没播完视图给的是待定() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-dealer-1", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachDealingGame(room, scheduler);
            GamePlayer me = room.getSeats()[0];
            assertNotNull(me);

            setRevealed(room, false);
            Map<String, Object> view = GameView.build(room, me);
            assertEquals("定庄没播完必须是待定", Boolean.TRUE, view.get("dealerPending"));
            assertTrue("庄家座位号照旧下发（前端自己别用）", view.get("dealerSeat") instanceof Integer);
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 定庄播完视图就把庄家交出去() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-dealer-2", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            attachDealingGame(room, scheduler);
            GamePlayer me = room.getSeats()[0];

            setRevealed(room, true);
            Map<String, Object> view = GameView.build(room, me);
            assertEquals("播完就该正常标庄", Boolean.FALSE, view.get("dealerPending"));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
