package com.majiang.app.security;

import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * OO-13：入座撞号限频。
 *
 * <p>口令按爸爸口径不做，那至少要挡住「拿一万个号挨个撞」：房间号只有 6 位，
 * 挨个试是可行的，但同一个人一分钟撞空 10 次就不像「记错房号」了。
 *
 * <p>只数「房间不存在」这一种，房间满了 / 已经开局不算 —— 那是正常失败，
 * 撞号的人不该因为别人房间满了被误伤。
 *
 * <p>窗口和计数都只在内存里，重启即清；表按来源 IP 存，过期的顺手清掉，
 * 局域网里 IP 本来就不多，不会长成内存洞。
 *
 * @author PC
 */
public final class JoinThrottle {

    /** 一分钟后重新开始数 */
    private final long windowMs;
    /** 窗口内允许撞空几次 */
    private final int limit;
    /** 来源 IP → {窗口起点, 窗口内撞空次数, 是否已经告警过} */
    private final Map<String, long[]> book = new ConcurrentHashMap<>();

    /**
     * @param windowMs 窗口长度（毫秒）
     * @param limit    窗口内允许撞空几次
     */
    public JoinThrottle(long windowMs, int limit) {
        this.windowMs = windowMs;
        this.limit = limit;
    }

    /**
     * 这个来源现在还能不能再试一次。
     *
     * @param ip    来源地址，null / 空表示不限制（进程内调用、单测）
     * @param now   当前时间戳
     * @return 还能试返回 true
     */
    public boolean allowed(String ip, long now) {
        if (ip == null || ip.isEmpty()) {
            return true;
        }
        long[] items = book.get(ip);
        if (items == null) {
            return true;
        }
        synchronized (items) {
            if (now - items[0] >= windowMs) {
                // 窗口过期：旧账清零，重新数
                items[0] = now;
                items[1] = 0;
                items[2] = 0;
                return true;
            }
            return items[1] < limit;
        }
    }

    /**
     * 记一次撞空。
     *
     * @param ip  来源地址，null / 空不记
     * @param now 当前时间戳
     * @return 这一下刚好越过阈值返回 true（调用方据此写一条告警，同窗口只报一次）
     */
    public boolean miss(String ip, long now) {
        if (ip == null || ip.isEmpty()) {
            return false;
        }
        long[] items = book.computeIfAbsent(ip, item -> new long[]{now, 0, 0});
        boolean alarm = false;
        synchronized (items) {
            if (now - items[0] >= windowMs) {
                items[0] = now;
                items[1] = 0;
                items[2] = 0;
            }
            items[1]++;
            if (items[1] >= limit && items[2] == 0) {
                items[2] = 1;
                alarm = true;
            }
        }
        sweep(now);
        return alarm;
    }

    /** 窗口内撞了几次（排查 / 测试用） */
    public int count(String ip, long now) {
        long[] items = ip == null ? null : book.get(ip);
        if (items == null) {
            return 0;
        }
        synchronized (items) {
            return now - items[0] >= windowMs ? 0 : (int) items[1];
        }
    }

    /** 表别无限长：过期的直接清掉 */
    private void sweep(long now) {
        if (book.size() <= 64) {
            return;
        }
        for (Map.Entry<String, long[]> entry : new ArrayList<>(book.entrySet())) {
            long[] items = entry.getValue();
            synchronized (items) {
                if (now - items[0] >= windowMs) {
                    book.remove(entry.getKey());
                }
            }
        }
    }
}