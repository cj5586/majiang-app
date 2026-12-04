package com.majiang.app.majiang.room;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * O-06：入座发一张会话票据，动这一座必须带票。
 *
 * <p>只有 token 不算数——token 是设备身份，写在存档里、会跟着请求到处跑，
 * 同一个局域网里拿到它就能替人出牌、看他手里的牌。票只在这一次入座有效。
 */
public class SeatTicketTest {

    @Test
    public void 入座发票_带票才放行() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-ticket", "测试房", new GameSettings(), false, scheduler, 0);
            GamePlayer me = room.addHuman("爸爸", "t1");
            String ticket = me.getTicket();
            assertNotNull("入座必须发一张票", ticket);
            assertFalse("票不能是空的", ticket.isEmpty());

            assertTrue("带对票放行", room.checkTicket("t1", ticket));
            assertFalse("只带 token 不给过", room.checkTicket("t1", null));
            assertFalse("票错不给过", room.checkTicket("t1", "deadbeef"));
            assertFalse("别人座位的票不行", room.checkTicket("t2", ticket));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 同设备重连还是那一张票() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-ticket2", "测试房", new GameSettings(), false, scheduler, 0);
            GamePlayer first = room.addHuman("爸爸", "t1");
            String ticket = first.getTicket();
            GamePlayer again = room.addHuman("爸爸", "t1");
            assertTrue("重连后旧票照样能用，不能让玩家「重新进房」", room.checkTicket("t1", ticket));
            assertTrue("票也没换", ticket.equals(again.getTicket()));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 电脑座位没票_不拦() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-ticket3", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("甲", "t1");
            GamePlayer ai = room.addAi();
            assertTrue("电脑座位没有票，保持原行为", room.checkTicket(ai.getToken(), null));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
