package com.majiang.app.majiang.wallet;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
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
 * @author PC
 */
public class OrderStore {

    private static final String TAG = "OrderStore";

    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "orders.json";

    /** 内存里最多留这么多单，再老的随文件留着也不进内存 */
    private static final int KEEP = 500;

    private final File file;

    private final Gson gson = new Gson();

    /** 订单号 -> 订单，LinkedHashMap 只为存档顺序稳定 */
    private final Map<String, PayOrder> orders = new LinkedHashMap<>();

    /**
     * @param context 应用上下文，用来定位私有目录
     */
    public OrderStore(Context context) {
        this.file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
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

    /** 内存里只留最近 {@link #KEEP} 单 */
    private void trim() {
        while (orders.size() > KEEP) {
            String oldest = orders.keySet().iterator().next();
            orders.remove(oldest);
        }
    }

    /** 读存档；文件没写过或者读坏了就当空账，别因为一份存档起不来 */
    private void load() {
        if (!file.exists()) {
            return;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            Type type = new TypeToken<LinkedHashMap<String, PayOrder>>() {
            }.getType();
            Map<String, PayOrder> saved = gson.fromJson(reader, type);
            if (saved != null) {
                orders.putAll(saved);
            }
        } catch (Exception e) {
            Log.w(TAG, "订单账读取失败，按空账处理", e);
        } finally {
            close(in);
        }
    }

    /** 整份覆盖写：一次也就几 KB，没必要搞临时文件 */
    private void flush() {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            List<PayOrder> list = new ArrayList<>(orders.values());
            gson.toJson(list, writer);
            writer.flush();
        } catch (Exception e) {
            Log.w(TAG, "订单账写入失败", e);
        } finally {
            close(out);
        }
    }

    private void close(java.io.Closeable c) {
        if (c == null) {
            return;
        }
        try {
            c.close();
        } catch (Exception ignored) {
            // 关闭失败没有补救手段，忽略
        }
    }
}
