package com.majiang.app.server.api;

import com.google.gson.Gson;
import com.majiang.app.majiang.wallet.WalletStore;

import java.util.Map;

/**
 * 业务域服务类的共同底座：持有序列化器，提供三段式响应的三个小助手。
 *
 * <p>为什么要这一层：每个业务域（支付、连连看、聊天）都要写
 * {@code json(ok(data))} 和 {@code parse(body, X.class)}，三个类各抄一遍就是三份重复。
 * 放到基类里，各域只写自己的业务。
 *
 * <p>公开可见是因为路由 {@code ApiRouter} 也在这一层之上：它同样只需要
 * 「解析请求体、包响应」这几件事，不该再抄一份。
 *
 * @author PC
 */
public abstract class ApiService {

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

    /**
     * 昵称清洗：空名字换成兜底名，其余走钱包那套截断规则。
     *
     * <p>路由、档案、钱包三处都要做同一件事，各写一份就会把同一个人记成两本账，
     * 所以规则只留这一份。
     *
     * @param name     原始昵称
     * @param fallback 空名字时的兜底名
     * @return 能上桌的名字
     */
    protected static String cleanName(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) {
            return fallback;
        }
        return WalletStore.cleanName(name);
    }
}
