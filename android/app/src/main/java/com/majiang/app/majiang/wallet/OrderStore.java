package com.majiang.app.majiang.wallet;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.majiang.app.security.Integrity;
import com.majiang.app.security.SecureJsonFile;

import java.io.File;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 充值订单账：把每一笔充值订单记在应用私有目录的 orders.json 里。
 *
 * <p>为什么落盘：支付到账可能比玩家关页面还晚，App 被系统杀掉重开也不能把待支付的单子弄丢，
 * 不然钱收了却认不出是谁的。订单号是唯一凭据，{@link #markPaid} 保证同一笔只到账一次。
 *
 * <p>存档走 {@link SecureJsonFile}：带签名，直接把某笔订单改成「已到账」会被认出来
 * 并回滚到上一版。每次读写前重新从磁盘读，内存里的状态不作数。
 *
 * @author PC
 */
public class OrderStore {

    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "orders.json";

    /** 内存里最多留这么多单，再老的随文件留着也不进内存 */
    private static final int KEEP = 500;

    private final SecureJsonFile store;

    private final Gson gson = new Gson();

    /** 订单号 -> 订单，LinkedHashMap 只为存档顺序稳定 */
    private final Map<String, PayOrder> orders = new LinkedHashMap<>();

    /**
     * @param context 应用上下文，用来定位私有目录
     */
    public OrderStore(Context context) {
        this.store = new SecureJsonFile(
                new File(context.getApplicationContext().getFilesDir(), FILE_NAME),
                Integrity.signer(context), Integrity.legacySigner(context));
        load();
    }

    /**
     * 记一笔新订单。
     *
     * @param order 订单，orderNo 必须已经有值
     * @return 记下来的订单
     */
    public synchronized PayOrder create(PayOrder order) {
        if (order == null || order.orderNo == null || order.orderNo.trim().isEmpty()) {
            throw new IllegalArgumentException("订单号不能为空");
        }
        syncFromDisk();
        orders.put(order.orderNo, order);
        trim();
        flush();
        return order;
    }

    /**
     * 按订单号找订单。
     *
     * @param orderNo 订单号
     * @return 订单；没有这一单就是 null
     */
    public synchronized PayOrder find(String orderNo) {
        syncFromDisk();
        return orderNo == null ? null : orders.get(orderNo);
    }

    /**
     * 把这笔订单标成已到账，并返回它。
     *
     * <p>到账通知可能重发好几遍，这里只让第一次成功：已经是 PAID 的返回 null，
     * 调用方拿到 null 就别再加分，不然重发几次就多充几次。
     *
     * @param orderNo 订单号
     * @param tradeNo 支付平台交易号
     * @return 这次真正到账的订单；不存在或已到账返回 null
     */
    public synchronized PayOrder markPaid(String orderNo, String tradeNo) {
        syncFromDisk();
        PayOrder order = find(orderNo);
        if (order == null || PayOrder.STATUS_PAID.equals(order.status)) {
            return null;
        }
        order.status = PayOrder.STATUS_PAID;
        order.paidAt = System.currentTimeMillis();
        order.tradeNo = tradeNo;
        flush();
        return order;
    }

    /**
     * 某个昵称的累计实付金额（元），用来算 VIP 等级。
     *
     * @param playerName 昵称
     * @return 累计实付金额（元，向下取整）
     */
    public synchronized long paidYuan(String playerName) {
        syncFromDisk();
        if (playerName == null) {
            return 0;
        }
        long fen = 0;
        for (PayOrder order : orders.values()) {
            if (PayOrder.STATUS_PAID.equals(order.status)
                    && playerName.equals(order.playerName)) {
                fen += order.amountFen;
            }
        }
        return fen / 100;
    }

    /**
     * 改名：把这批订单上的玩家昵称一起换掉。
     *
     * <p>2026-12-10 爸爸口径：积分和档案都按设备 token 认，昵称只是显示名。
     * VIP 是按充值金额算的、订单还挂在昵称上，所以改名要把订单上的名字一起搬，
     * 否则玩家改个名字，VIP 看起来就归零了。
     *
     * @param oldName 旧昵称
     * @param newName 新昵称
     * @return 改了几笔订单
     */
    public synchronized int renamePlayer(String oldName, String newName) {
        syncFromDisk();
        if (oldName == null || newName == null || oldName.equals(newName)) {
            return 0;
        }
        int changed = 0;
        for (PayOrder order : orders.values()) {
            if (oldName.equals(order.playerName)) {
                order.playerName = newName;
                changed++;
            }
        }
        if (changed > 0) {
            flush();
        }
        return changed;
    }

    /** 内存里只留最近 {@link #KEEP} 单 */
    private void trim() {
        while (orders.size() > KEEP) {
            String oldest = orders.keySet().iterator().next();
            orders.remove(oldest);
        }
    }

    /**
     * 首次装载：读存档、校验签名
     */
    private void load() {
        apply(store.load());
    }

    /**
     * 每次读写前以磁盘上的合法内容为准：内存里被改过的「已到账」不算数
     */
    private void syncFromDisk() {
        String json = store.load();
        if (json == null) {
            return;
        }
        apply(json);
    }

    /**
     * 把一份 JSON 解析进内存；解析失败保持原样
     */
    private void apply(String json) {
        if (json == null) {
            return;
        }
        try {
            Type type = new TypeToken<ArrayList<PayOrder>>() {
            }.getType();
            List<PayOrder> saved = gson.fromJson(json, type);
            if (saved == null) {
                return;
            }
            orders.clear();
            for (PayOrder order : saved) {
                if (order != null && order.orderNo != null) {
                    orders.put(order.orderNo, order);
                }
            }
        } catch (Exception exception) {
            // 解析不出来就保留内存里那份
        }
    }

    /** 整份覆盖写：一次也就几 KB，没必要搞临时文件（签名文件自己会走 tmp + rename） */
    private void flush() {
        List<PayOrder> list = new ArrayList<>(orders.values());
        // BUG-058：订单写不进去要留痕，否则充完值重启就「没这单」
        if (!store.save(gson.toJson(list))) {
            store.noteSaveFailure("充值订单写入失败，订单可能丢失");
        }
    }
}
