package com.majiang.app.server.api;

import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;

/**
 * 座位验票：这一座还在不在、会话票对不对得上。
 *
 * <p>所有「以某个座位身份说话」的接口都得先过这一道——出牌、退房、踢人、发聊天、拉聊天。
 * 光有 token 不算数：token 是设备身份，票才是这一局的会话。别人捡到 token 也进不来。
 *
 * @author PC
 */
public final class SeatGuard {

    private SeatGuard() {
        // 纯工具类，不给实例化
    }

    /**
     * 校验座位与会话票，不合格直接抛「你已不在该房间中 / 会话已过期」。
     *
     * @param room   房间
     * @param token  座位凭据
     * @param ticket 会话票据
     * @throws ApiException 座位不在或票对不上
     */
    public static void check(Room room, String token, String ticket) {
        if (room.findByToken(token) == null) {
            throw new ApiException("你已不在该房间中");
        }
        if (!room.checkTicket(token, ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
    }
}
