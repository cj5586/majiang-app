package com.majiang.majiang.engine;

import com.majiang.majiang.room.Room;
import com.majiang.majiang.rule.GameSettings;
import org.junit.After;
import org.junit.Assert;
import org.junit.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** 积分/借分测试：初始分、见底后借分、借分后才能继续下一局。 */
public class ScoreLoanTest {

    private final ScheduledExecutorService scheduler =
            Executors.newSingleThreadScheduledExecutor(r -> {
                Thread t = new Thread(r, "score-test-timer");
                t.setDaemon(true);
                return t;
            });

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    private Room newRoom() {
        GameSettings settings = new GameSettings();
        settings.setHunEnabled(false);
        settings.setInitialScore(1000);
        settings.setLoanScore(500);
        return new Room("t1", "测试", settings, true, scheduler, 60_000);
    }

    @Test
    public void seatStartsWithInitialScore() {
        Room room = newRoom();
        GamePlayer p = room.addHuman("甲");
        Assert.assertEquals(1000, p.getTotalScore());
        GamePlayer ai = room.addAi();
        Assert.assertEquals(1000, ai.getTotalScore());
    }

    @Test
    public void loanOnlyWhenBroke() {
        Room room = newRoom();
        GamePlayer p = room.addHuman("甲");
        Assert.assertNotNull("分数充足时不能借分", room.loan(p.getToken()));

        p.setTotalScore(-200);
        Assert.assertNull(room.loan(p.getToken()));
        Assert.assertEquals(300, p.getTotalScore());

        Assert.assertNotNull("借完不欠分就不能再借", room.loan(p.getToken()));
    }

    @Test
    public void brokePlayerMustLoanBeforeNextHand() {
        Room room = newRoom();
        GamePlayer human = room.addHuman("甲");
        for (int i = 0; i < 3; i++) {
            room.addAi();
        }
        human.setTotalScore(-50);
        String err = room.nextHand(human.getToken());
        Assert.assertNotNull("分数见底不能直接开始下一局", err);

        Assert.assertNull(room.loan(human.getToken()));
        Assert.assertEquals(450, human.getTotalScore());
        Assert.assertNull("借分后可以继续", room.nextHand(human.getToken()));
        Assert.assertEquals(1, room.getHandNo());
    }
}
