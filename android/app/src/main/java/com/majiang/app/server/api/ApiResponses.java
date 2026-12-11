package com.majiang.app.server.api;

import com.google.gson.Gson;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 三段式响应体的构造工具：{@code {success, data}} / {@code {success, message}}。
 *
 * <p>前端认的就是这个形状，网页版和安卓版共用一套。抽出来是为了让各业务域
 * 自己就能拼响应，不用把 {@code ok/fail} 抄一遍，也不用依赖路由实例。
 *
 * @author PC
 */
public final class ApiResponses {

    private ApiResponses() {
        // 纯工具类，不给实例化
    }

    /**
     * 成功返回体的壳：{@code {success:true, data:…}}。
     *
     * @param data 业务数据
     * @return 三段式里的前两段
     */
    public static Map<String, Object> ok(Object data) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("data", data);
        return result;
    }

    /**
     * 失败返回体的壳：{@code {success:false, message:…}}。
     *
     * @param message 给用户看的原因，null 时给一句通用文案
     * @return 三段式
     */
    public static Map<String, Object> fail(String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("message", message == null ? "操作失败" : message);
        return result;
    }

    /**
     * 把业务结果包成 JSON 响应。
     *
     * @param gson 序列化器（调用方自带，保证全区序列化规则一致）
     * @param body 结果对象
     * @return JSON 响应
     */
    public static ApiResult json(Gson gson, Object body) {
        return new ApiResult(gson.toJson(body), "application/json; charset=utf-8");
    }
}
