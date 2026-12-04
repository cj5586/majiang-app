package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 借分广告（爸爸 2026-12-04 口径）：广告一次只加 20 分，
 * 分已经扣到 -40 多的话最起码要看三次——所以「一局只能借一次」作废，能一段接一段看下去。
 */
public class LoanAdTest {

    /** 把「广告看完」的时间戳提前，不然测试得真等 30 秒 */
    private static void watchAdInstantly(Room room, int seat) throws Exception {
        Field f = Room.class.getDeclaredField("loanTicketReadyAt");
        f.setAccessible(true);
        long[] readyAt = (long[]) f.get(room);
        readyAt[seat] = 0L;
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
    public void 欠四十五分要看四次广告才够开局() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r9", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            room.addAi();
            room.addAi();
            room.addAi();
            GamePlayer jia = byName(room, "甲");
            jia.setTotalScore(-45);

            // -45 → 要看 4 次（-45 → -25 → -5 → 15 → 35）
            assertEquals("还差 65 分", 65, room.loanNeeded(-45));
            assertEquals("每次 20 分，要 4 次", 4, room.loanAdCount(-45));

            for (int i = 0; i < 4; i++) {
                Room.LoanAdTicket ticket = room.startLoanAd("t1");
                assertNotNull("第 " + (i + 1) + " 次要能领到广告票", ticket.ticket);
                watchAdInstantly(room, jia.getSeat());
                room.loan("t1", ticket.ticket);
            }
            assertEquals("四次广告后 -45 + 80 = 35 分", 35, jia.getTotalScore());
            assertEquals("够开局了就不再需要广告", 0, room.loanAdCount(jia.getTotalScore()));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 分够了就不发广告票() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r10", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            GamePlayer jia = byName(room, "甲");
            jia.setTotalScore(20);
            Room.LoanAdTicket ticket = room.startLoanAd("t1");
            assertEquals("当前分数充足，不需要借分", ticket.error);
        } finally {
            scheduler.shutdownNow();
        }
    }
}
