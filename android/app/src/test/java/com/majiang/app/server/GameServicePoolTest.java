package com.majiang.app.server;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.room.Room;

import org.junit.Test;

/**
 * O-04：定时器按房间隔离。
 *
 * <p>以前所有房挤同一个 8 线程池，一桌的 AI 思考排在锁上，别桌的 15 秒超时跟着晚到，
 * 看着就是「倒计时归零、牌桌不动」。现在每房一对专属线程（节奏 / 判负各一条），拆房整对收掉。
 */
public class GameServicePoolTest {

    @Test
    public void 建房就给这一房配独立线程() {
        GameService service = new GameService();
        service.start();
        try {
            Room a = service.createRoom("甲房", "甲", null, false, "ta");
            Room b = service.createRoom("乙房", "乙", null, false, "tb");
            assertNotNull(a);
            assertNotNull(b);
            assertTrue("甲房该有自己的调度线程", service.hasOwnPools(a.getId()));
            assertTrue("乙房该有自己的调度线程", service.hasOwnPools(b.getId()));
        } finally {
            service.stop();
        }
    }

    @Test
    public void 关房把线程收掉() {
        GameService service = new GameService();
        service.start();
        try {
            Room room = service.createRoom("单人房", "爸爸", null, false, "t1");
            String id = room.getId();
            assertTrue(service.hasOwnPools(id));

            // 踢人 / 房主散场都走 GameService.remove，线程要跟着收
            service.remove(id);

            assertFalse("房关了线程不该还挂着", service.hasOwnPools(id));
            assertFalse("房也不该留在列表里", service.rooms().containsKey(id));
        } finally {
            service.stop();
        }
    }

    @Test
    public void 房数超上限时退回共享池() {
        GameService service = new GameService();
        service.start();
        try {
            for (int i = 0; i < 48; i++) {
                service.createRoom("房" + i, "P" + i, null, false, "t" + i);
            }
            Room overflow = service.createRoom("第49房", "P49", null, false, "t49");
            assertFalse("到上限了就退回共享池，别把线程数顶爆", service.hasOwnPools(overflow.getId()));
        } finally {
            service.stop();
        }
    }
}
