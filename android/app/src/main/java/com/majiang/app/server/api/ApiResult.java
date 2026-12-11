package com.majiang.app.server.api;

/**
 * 一次 API 调用的结果：响应正文 + MIME 类型。
 *
 * <p>原来这是 {@code ApiRouter} 里面的静态内部类，所有业务方法都得先摸到路由实例
 * 才能造响应。搬到独立类之后，各业务域（存档、钱包、房间…）只依赖这个类，
 * 不再反向依赖路由。
 *
 * @author PC
 */
public final class ApiResult {

    /** 响应正文（一般是 JSON 串，规则文档是 markdown） */
    public final String body;

    /** 响应 MIME 类型 */
    public final String mimeType;

    /** 写操作后需要广播的房间号（null 表示不需要广播） */
    public String broadcastRoomId;

    public ApiResult(String body, String mimeType) {
        this.body = body;
        this.mimeType = mimeType;
    }

    /**
     * 标记这次结果要广播到某个房间。
     *
     * <p>写成「返回自身」是为了在返回语句里一句话串起来，不用先声明再赋值。
     *
     * @param roomId 房间号
     * @return 当前结果
     */
    public ApiResult broadcastTo(String roomId) {
        this.broadcastRoomId = roomId;
        return this;
    }
}
