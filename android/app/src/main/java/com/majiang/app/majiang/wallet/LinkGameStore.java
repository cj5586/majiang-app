package com.majiang.app.majiang.wallet;

import android.content.Context;

import com.google.gson.Gson;
import com.majiang.app.security.Integrity;
import com.majiang.app.security.SecureJsonFile;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 连连看「计分局」的每日次数账。
 *
 * <p>局间休息的连连看不限局数，但只有前 {@link #DAILY_LIMIT} 局能拿分，每局固定
 * {@link #REWARD} 分。次数按昵称记，日期一变整份清零——所以点在文件里的是
 * 「哪一天 + 每个名字打了几局」，关掉 App 再打开，当天的次数还在。
 *
 * <p>奖励金额写死在服务端，不按前端上报的分数折算：前端怎么改都刷不出更多分。
 *
 * <p>存档走 {@link SecureJsonFile}：带签名，把文件改回「今天还没打过」
 * 会被认出来并回滚到上一版。每次读写前重新从磁盘读，内存里的次数不作数。
 *
 * <p>这个类故意不依赖 Android 的 Log：{@code LinkGameStoreTest} 直接在 JVM 上跑，
 * 存档坏了就当当天没打过，宁可少给一次，也不能让连连看打不开。
 *
 * @author PC
 */
public class LinkGameStore {

    /**
     * 每天能拿分的局数
     */
    public static final int DAILY_LIMIT = 3;
    /**
     * 每局固定奖励（分）
     */
    public static final int REWARD = 2;
    /**
     * 存档文件名，放在应用私有目录下
     */
    private static final String FILE_NAME = "link-game.json";
    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /**
     * 昵称 -> 当天已打局数
     */
    private final Map<String, Integer> plays = new LinkedHashMap<>();
    /**
     * 这份次数属于哪一天（yyyy-MM-dd）
     */
    private String date = "";

    /**
     * 指定存档文件：单测直接拿临时文件建一份。
     *
     * @param file 存档文件，可以还不存在
     * @param key  存档签名密钥
     */
    @Deprecated
    public LinkGameStore(File file, String key) {
        this.store = new SecureJsonFile(file, key);
        load();
    }

    /**
     * 正式用法：存到应用私有目录。
     *
     * @param context 应用上下文
     */
    public LinkGameStore(Context context) {
        this.store = new SecureJsonFile(
                new File(context.getApplicationContext().getFilesDir(), FILE_NAME),
                Integrity.signer(context), Integrity.legacySigner(context));
        load();
    }

    /**
     * 服务器当前日期（本地时区），次数按这个分天
     */
    static String today() {
        // BUG-032：以前用手机本地时区，把系统时区改到 UTC-12 就能重刷每日次数；
        // 统一按北京时间算一天，跟牌局账本一个口径。
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        f.setTimeZone(java.util.TimeZone.getTimeZone("Asia/Shanghai"));
        return f.format(new Date());
    }

    /**
     * 今天已经打过几局计分局。
     *
     * @param rawName 昵称（内部会清洗）
     * @return 已打局数
     */
    public synchronized int played(String rawName) {
        return played(rawName, today());
    }

    /**
     * 今天还剩几次计分机会。
     *
     * @param rawName 昵称
     * @return 剩余次数（0 ~ {@link #DAILY_LIMIT}）
     */
    public synchronized int remaining(String rawName) {
        return Math.max(0, DAILY_LIMIT - played(rawName));
    }

    /**
     * 上报一局：还有次数就记一局并返回 {@link #REWARD}，打满了返回 0。
     *
     * <p>调用方拿到多少分就往钱包里加多少分，不要在别处再算一遍。
     *
     * @param rawName 昵称
     * @return 本局到账分数（0 或 {@link #REWARD}）
     */
    public synchronized int report(String rawName) {
        return report(rawName, today());
    }

    /**
     * 指定日期上报：单测用来跨天验证。
     *
     * @param rawName 昵称
     * @param day     yyyy-MM-dd
     * @return 本局到账分数
     */
    synchronized int report(String rawName, String day) {
        String name = WalletStore.cleanName(rawName);
        rollDate(day);
        int done = playsOf(name);
        if (done >= DAILY_LIMIT) {
            return 0;
        }
        plays.put(name, done + 1);
        flush();
        return REWARD;
    }

    /**
     * 指定日期查已打局数：单测用。
     *
     * @param rawName 昵称
     * @param day     yyyy-MM-dd
     * @return 已打局数
     */
    synchronized int played(String rawName, String day) {
        rollDate(day);
        return playsOf(rawName);
    }

    /**
     * 指定日期查剩余次数：单测用。
     *
     * @param rawName 昵称
     * @param day     yyyy-MM-dd
     * @return 剩余次数
     */
    synchronized int remaining(String rawName, String day) {
        return Math.max(0, DAILY_LIMIT - played(rawName, day));
    }

    /**
     * 昵称清洗后取当天局数
     */
    private int playsOf(String rawName) {
        Integer v = plays.get(WalletStore.cleanName(rawName));
        return v == null ? 0 : Math.max(0, v);
    }

    /**
     * 换了一天就把整份次数清掉，顺带以磁盘内容为准刷新一次。
     *
     * <p>只留当天的账：攒着历史日期没有意义，还会让存档越滚越大。
     *
     * @param day 请求认定的一天
     */
    private void rollDate(String day) {
        reload();
        String d = day == null || day.isEmpty() ? today() : day;
        if (d.equals(date)) {
            return;
        }
        date = d;
        plays.clear();
        flush();
    }

    private void load() {
        Data data = parse(store.load());
        if (data != null && data.date != null && !data.date.isEmpty()) {
            date = data.date;
            if (data.plays != null) {
                plays.putAll(data.plays);
            }
        } else {
            date = today();
        }
        // 昨天及更早的账一律作废，免得「隔天打开就先白送」
        if (!today().equals(date)) {
            date = today();
            plays.clear();
            flush();
        }
    }

    /**
     * 每次读写前拿磁盘上的合法内容盖掉内存。
     *
     * <p>改文件把「今天已打 3 次」抹掉是刷分最直接的路，这里以磁盘（签名正确）为准；
     * 磁盘读不出来就保留内存值，不能因为一次读失败把次数整份清空。
     */
    private void reload() {
        Data data = parse(store.load());
        if (data == null || data.date == null || data.date.isEmpty()) {
            return;
        }
        Map<String, Integer> diskPlays = data.plays == null
                ? new LinkedHashMap<String, Integer>() : data.plays;
        if (data.date.equals(date) && diskPlays.equals(plays)) {
            return;
        }
        date = data.date;
        plays.clear();
        for (Map.Entry<String, Integer> e : diskPlays.entrySet()) {
            if (e.getKey() != null && e.getValue() != null) {
                plays.put(e.getKey(), e.getValue());
            }
        }
    }

    private Data parse(String json) {
        if (json == null) {
            return null;
        }
        try {
            return gson.fromJson(json, Data.class);
        } catch (Exception e) {
            return null;
        }
    }

    private void flush() {
        Data data = new Data();
        data.date = date;
        data.plays = plays;
        // BUG-058：次数写不进去要留痕
        if (!store.save(gson.toJson(data))) {
            store.noteSaveFailure("连连看次数写入失败，耗掉的次数可能回退");
        }
    }

    /**
     * 存档结构：日期 + 当天每个名字打了几局
     */
    private static class Data {
        String date;
        Map<String, Integer> plays;
    }
}
