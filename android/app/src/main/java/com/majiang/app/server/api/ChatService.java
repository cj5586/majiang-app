package com.majiang.app.server.api;

import com.google.gson.Gson;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.server.GameService;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 牌桌聊天：发一句、按 seq 拉增量。
 *
 * <p>两件事都得先过座位验票（{@link SeatGuard}）：光有 token 就能拿别人身份说话的时代过去了。
 * 发消息还得把托管座位收回来——聊一句也算「人回来了」。
 *
 * @author PC
 */
public class ChatService extends ApiService {

    /** 牌局服务：按房号取房间 */
    private final GameService gameService;

    /**
     * @param gson        序列化器
     * @param gameService 牌局服务
     */
    public ChatService(Gson gson, GameService gameService) {
        super(gson);
        this.gameService = gameService;
    }

    /**
     * 发一条牌桌聊天。
     *
     * @param roomId 房间号
     * @param body   {@code {token, ticket, text}}
     * @return 发送后的全部消息，并标记房间让服务端立刻推一帧
     */
    public ApiResult postChat(String roomId, String body) {
        ChatRequest req = parse(body, ChatRequest.class);
        if (req == null) {
            throw new ApiException("参数错误");
        }
        Room room = gameService.require(roomId);
        // BUG-051：聊一句也算「人回来了」，托管座位照样收回
        room.reclaim(req.token, true);
        // O-06：聊天同样验票，省得有人拿别人 token 冒名说话
        SeatGuard.check(room, req.token, req.ticket);
        String err = room.chat(req.token, req.text);
        if (err != null) {
            throw new ApiException(err);
        }
        List<Map<String, Object>> list = room.chatSince(0);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messages", list);
        ApiResult result = json(ok(data));
        // 聊天不推进 turnToken，不主动广播的话对手要等下一次出牌才看到这句话。
        // 标记房间后由 LocalServer 立刻推一帧，前端收到就顺带把聊天拉走。
        result.broadcastRoomId = roomId;
        return result;
    }

    /**
     * 拉取 seq 之后的聊天（增量轮询）。
     *
     * @param roomId 房间号
     * @param token  座位令牌
     * @param ticket 会话票据
     * @param since  已经收到的最大 seq
     * @return 新消息
     */
    public ApiResult getChat(String roomId, String token, String ticket, String since) {
        Room room = gameService.require(roomId);
        // O-06：看聊天也要验票，光有 token 不算数
        SeatGuard.check(room, token, ticket);
        int from = 0;
        try {
            from = since == null ? 0 : Integer.parseInt(since.trim());
        } catch (NumberFormatException ignored) {
            from = 0;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messages", room.chatSince(from));
        return json(ok(data));
    }

    /** 牌桌聊天提交 */
    public static class ChatRequest {
        /** 座位令牌 */
        public String token;
        /** O-06：会话票据 */
        public String ticket;
        /** 说的那句话 */
        public String text;
    }
}
