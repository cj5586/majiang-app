package com.majiang.app.server;

/**
 * 管理员确认到账的请求体：只带一个口令。
 *
 * <p>这个入口替代「自动回调」：玩家私下转账之后，管理员核对到账再把这笔单结掉。
 * 口令写在 {@code PayConfig.ADMIN_KEY}，留空就等于关掉。
 *
 * @author PC
 */
public class PayConfirmRequest {

    /** 管理员口令 */
    public String key;
}
