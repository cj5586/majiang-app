package com.majiang.app.server.api;

import com.google.gson.Gson;

import java.util.Map;

/**
 * 业务域服务类的共同底座：持有序列化器，提供三段式响应的三个小助手。
 *
 * <p>为什么要这一层：每个业务域（支付、连连看、聊天）都要写
 * {@code json(ok(data))} 和 {@code parse(body, X.class)}，三个类各抄一遍就是三份重复。
 * 放到基类里，各域只写自己的业务。
 *
 * @author PC
 */
abstract class ApiService {

    /** 序列化器：与 {@code ApiRouter} 共用同一个实例，保证全区序列化规则一致 */
    protected final Gson gson;

    /**
     * @param gson 序列化器
     */
    protected ApiService(Gson gson) {
        this.gson = gson;
    }

    /**
     * 请求体 → 对象；空 body 返回 null。
     *
     * @param body 请求体原文
     * @param type 目标类型
     * @param <T>  目标类型
     * @return 解析结果
     */
    protected <T> T parse(String body, Class<T> type) {
        return ApiResponses.parse(gson, body, type);
    }

    /**
     * 业务数据 → JSON 响应。
     *
     * @param body 业务数据
     * @return JSON 响应
     */
    protected ApiResult json(Object body) {
        return ApiResponses.json(gson, body);
    }

    /**
     * 成功返回体的壳。
     *
     * @param data 业务数据
     * @return 三段式里的前两段
     */
    protected Map<String, Object> ok(Object data) {
        return ApiResponses.ok(data);
    }
}
