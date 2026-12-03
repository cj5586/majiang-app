package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 聊天过滤（BUG-039）：长度够用、脏话与拉人信息打码、正常报牌不受影响。
 *
 * <p>只替换不拦截——拦了对方不知道哪句被禁，会一直重发；
 * 打成 *** 一眼就懂，也不会把「碰」「胡了」这类正常话误伤。
 */
public class ChatMaskTest {

    @Test
    public void 正常报牌原样保留() {
        assertEquals("碰！", Room.maskChat("碰！"));
        assertEquals("三筒我胡了", Room.maskChat("三筒我胡了"));
        assertEquals("等下，我理一下牌", Room.maskChat("等下，我理一下牌"));
    }

    @Test
    public void 脏话打码() {
        String masked = Room.maskChat("你个傻逼");
        assertFalse(masked, masked.contains("傻逼"));
        assertTrue(masked, masked.contains("***"));
    }

    @Test
    public void 拉人加微信打码() {
        String masked = Room.maskChat("加微信 abc12345 一起玩");
        assertFalse(masked, masked.contains("abc12345"));
    }

    @Test
    public void 手机号打码() {
        String masked = Room.maskChat("打这个 13800138000");
        assertFalse(masked, masked.contains("13800138000"));
        assertTrue(masked, masked.contains("***********"));
    }

    @Test
    public void 空消息不炸() {
        assertEquals("", Room.maskChat(""));
        assertEquals(null, Room.maskChat(null));
    }
}
