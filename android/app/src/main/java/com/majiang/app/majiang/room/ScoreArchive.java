package com.majiang.app.majiang.room;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.majiang.app.security.SecureJsonFile;

import java.io.File;
import java.lang.reflect.Type;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本机积分账本：按昵称记「下了桌还剩多少分」，关掉 App 再开接着打。
 *
 * <p>网页版有一份跨房间的账本 {@code ScoreArchive}（记在 data/scores.json），
 * 安卓这边没有服务端，分数原来只活在 {@code Room.seats[].totalScore} 里，
 * 进程一退就全清空 —— 玩家看到的就是「刚赢的分白赢了」。
 * 这里照网页版的做法补一份：坐进牌桌先按昵称把上次的分读回来，
 * 结算、借分、退房时再写回去。
 *
 * <p>跟钱包 {@code WalletStore} 的分工：钱包记「充进来还没上桌」的分，
 * 账本记「上过桌、打完之后」的分。查分时先看账本，账本没记录才看钱包。
 *
 * <p>存档走 {@link SecureJsonFile}：带签名，改文件会被认出来并回滚到上一版。
 * 每次读写前重新从磁盘读一遍，内存里的值不作数——金手指改的就是内存。
 *
 * @author PC
 */
public class ScoreArchive {

    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "scores.json";
    /** 昵称上限，跟开桌、钱包用同一套清洗规则（12 字） */
    private static final int NAME_MAX = 12;
    /** 昵称兜底 */
    private static final String FALLBACK_NAME = "玩家";

    /**
     * 带签名的存档：主文件 + 上一版快照（.bak）都归它管
     */
    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /** 昵称 -> 分数，LinkedHashMap 只为存档顺序稳定，方便排查 */
    private final Map<String, Integer> scores = new LinkedHashMap<>();

    /**
     * @param dir 应用私有目录（context.getFilesDir()）
     * @param key 存档签名密钥（{@code Integrity.key(context)}）
     */
    public ScoreArchive(File dir, String key) {
        this.store = new SecureJsonFile(new File(dir, FILE_NAME), key);
        load();
    }

    /**
     * 昵称清洗：去空白、截到 12 字、空名字给兜底名。
     *
     * <p>必须跟 {@code WalletStore.cleanName} 同一套规则，
     * 否则同一个人会在账本和钱包里记成两个名字。
     *
     * @param raw 玩家输入的名字
     * @return 记账用的名字
     */
    public static String cleanName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) {
            return FALLBACK_NAME;
        }
        return name.length() > NAME_MAX ? name.substring(0, NAME_MAX) : name;
    }

    /**
     * 取上次记下的分（坐进牌桌时用）。
     *
     * <p>只有「压根没记过账」的新玩家才给开局分。输光就是 0 分：
     * 原来 0 分也回落到开局分，玩家一发现「没分退出重进又满血」，
     * 借分那条路（看广告拿 20 分）就没人走了。
     *
     * @param rawName  昵称
     * @param fallback 没记录时给的分（开局分）
     * @return 应该带进牌桌的分
     */
    public synchronized int restore(String rawName, int fallback) {
        syncFromDisk();
        Integer v = scores.get(cleanName(rawName));
        return v == null ? fallback : Math.max(0, v);
    }

    /**
     * 只查不改：账本里记着多少分。
     *
     * @param rawName 昵称
     * @return 记的分；没记录给 -1（好跟「真的是 0 分」区分开）
     */
    public synchronized int peek(String rawName) {
        syncFromDisk();
        Integer v = scores.get(cleanName(rawName));
        return v == null ? -1 : v;
    }

    /**
     * 记一笔分并立刻落盘。
     *
     * @param rawName 昵称
     * @param score   下桌时的分
     */
    public synchronized void put(String rawName, int score) {
        syncFromDisk();
        scores.put(cleanName(rawName), score);
        flush();
    }

    /**
     * 改名：把旧昵称名下的分挪到新昵称上。
     *
     * <p>账本按昵称认人，玩家改了名字如果不同步挪账，
     * 他下次上桌就退回开局分 —— 看着像分丢了。
     *
     * <p>新名字上本来就有分时<b>相加</b>，不再取大的：取大的会把小的那份直接扔掉，
     * 玩家改名到别人用过的名字上，自己原来的分就凭空消失了。相加保证账本总额守恒。
     *
     * @param rawFrom 旧昵称
     * @param rawTo   新昵称
     */
    public synchronized void rename(String rawFrom, String rawTo) {
        syncFromDisk();
        String from = cleanName(rawFrom);
        String to = cleanName(rawTo);
        if (from.equals(to)) {
            return;
        }
        Integer old = scores.remove(from);
        if (old == null) {
            return;
        }
        Integer target = scores.get(to);
        int kept = target == null ? 0 : target;
        scores.put(to, kept + old);
        flush();
    }

    /**
     * 这次进程里有没有查出存档被改过。
     *
     * @return 查出过返回 true（设置页用来提示「数据异常」）
     */
    public synchronized boolean tampered() {
        return store.isTampered();
    }

    /** 首次装载：读存档、校验签名，签名不对自动回滚到上一版 */
    private void load() {
        apply(store.load());
    }

    /**
     * 每次读写前拿磁盘上的合法内容盖掉内存：金手指改内存，接口这里以磁盘为准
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
            Type type = new TypeToken<LinkedHashMap<String, Integer>>() {
            }.getType();
            Map<String, Integer> saved = gson.fromJson(json, type);
            if (saved == null) {
                return;
            }
            scores.clear();
            for (Map.Entry<String, Integer> e : saved.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    scores.put(e.getKey(), e.getValue());
                }
            }
        } catch (Exception e) {
            // 解析不出来就保留内存里那份
        }
    }

    /** 整份覆盖写；内容没变时 SecureJsonFile 会自己跳过 */
    private void flush() {
        store.save(gson.toJson(scores));
    }
}
