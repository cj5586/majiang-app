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

    /**
     * BUG-108：托管之后座位 token 已经是 ai-*，原设备 token 只剩在 reclaimToken 里。
     * 照旧用 checkTicket 会认不出来，玩家自己点「托管中」胶囊收座位就会被拒；
     * 宽松验票要能拿 reclaimToken 上的那张票放行。
     */
    @Test
    public void 托管之后拿原设备token加票_宽松验票放行() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-ticket4", "测试房", new GameSettings(), false, scheduler, 0);
            GamePlayer me = room.addHuman("爸爸", "t1");
            String ticket = me.getTicket();

            // 掉线托管后的座位状态：token 换成 ai-*，原 token 记在 reclaimToken
            me.setAi(true);
            me.setManaged(true);
            me.setReclaimToken("t1");
            me.setToken("ai-ticket4-1");

            assertFalse("普通验票认不出原 token 了（这是常态）", room.checkTicket("t1", ticket));
            assertTrue("宽松验票要认 reclaimToken 上那张票", room.checkTicketLoose("t1", ticket));
            assertFalse("宽松验票也拦空票", room.checkTicketLoose("t1", null));
            assertFalse("宽松验票也拦错票", room.checkTicketLoose("t1", "deadbeef"));
            assertFalse("无关 token 一律不给过", room.checkTicketLoose("t9", ticket));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
