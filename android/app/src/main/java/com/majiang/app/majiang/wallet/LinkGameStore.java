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
import java.util.TimeZone;
import java.util.UUID;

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
     * 一局计分局至少要打这么久才算数（毫秒）
     */
    public static final long MIN_MS = 45000L;
    /**
     * 本局的一次性票据（BUG-026）：开局由服务端签发，上报时核销
     */
    private String ticket;
    /**
     * 票据签发时刻（毫秒）：时长由服务端按这个算，不信前端传的 durationMs
     */
    private long ticketAt;
    /**
     * 票据属于哪个名字
     */
    private String ticketName;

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
        SimpleDateFormat simpledateformat = new SimpleDateFormat("yyyy-MM-dd", Locale.CHINA);
        simpledateformat.setTimeZone(TimeZone.getTimeZone("Asia/Shanghai"));
        return simpledateformat.format(new Date());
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
     * 开局领一张一次性票据（BUG-026）。
     *
     * <p>以前只有「消够 20 对、打满 45 秒」两个门槛，可这两样都是前端自己说了算：
     * 脚本直接 POST 三次上报照样领 6 分。现在开局先来领票，票存在服务端、只认最近一张，
     * 上报时核销一次；时长也由服务端按签发时刻自己算。
     *
     * @param rawName 昵称
     * @return 票据串
     */
    public synchronized String issueTicket(String rawName) {
        return issueTicketAt(rawName, System.currentTimeMillis());
    }

    /**
     * 指定签发时刻的领票：单测用它把票回拨出去，验证「不够时长不给分」。
     *
     * @param rawName 昵称
     * @param at      签发时刻（毫秒时间戳）
     * @return 票据串
     */
    synchronized String issueTicketAt(String rawName, long at) {
        reload();
        ticket = UUID.randomUUID().toString().replace("-", "");
        ticketAt = at;
        ticketName = WalletStore.cleanName(rawName);
        flush();
        return ticket;
    }

    /**
     * 核销票据：票对得上、名字对得上、够时长，才允许记这一次。
     *
     * @param rawName 昵称
     * @param t       上报带上来的票据
     * @return 这张票是否有效并被核销
     */
    public synchronized boolean consumeTicket(String rawName, String rawToken) {
        reload();
        if (rawToken == null || rawToken.isEmpty() || ticket == null || !rawToken.equals(ticket)) {
            return false;
        }
        if (ticketName != null && !ticketName.equals(WalletStore.cleanName(rawName))) {
            return false;
        }
        if (System.currentTimeMillis() - ticketAt < MIN_MS) {
            return false;
        }
        ticket = null;
        ticketAt = 0L;
        ticketName = null;
        flush();
        return true;
    }

    /**
     * 当前票据已经挂了多久（毫秒）：-1 表示没有票。
     *
     * @return 毫秒数
     */
    public synchronized long ticketAgeMs() {
        reload();
        return ticket == null ? -1L : Math.max(0L, System.currentTimeMillis() - ticketAt);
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
        Integer count = plays.get(WalletStore.cleanName(rawName));
        return count == null ? 0 : Math.max(0, count);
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
        String dayKey = day == null || day.isEmpty() ? today() : day;
        if (dayKey.equals(date)) {
            return;
        }
        date = dayKey;
        plays.clear();
        // 跨天的旧票一律作废，别让昨天开的局今天还能核销
        ticket = null;
        ticketAt = 0L;
        ticketName = null;
        flush();
    }

    /**
     * 从磁盘读出连连看的存档（关卡进度、当日已领的奖励）。
     */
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
        syncTicket(data);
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
        syncTicket(data);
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
        for (Map.Entry<String, Integer> entry : diskPlays.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                plays.put(entry.getKey(), entry.getValue());
            }
        }
    }

    /**
     * 票据一律以磁盘为准：改内存骗不过去。
     *
     * @param data 刚读出来的存档，可为 null
     */
    private void syncTicket(Data data) {
        if (data == null) {
            return;
        }
        ticket = data.ticket;
        ticketAt = data.ticketAt;
        ticketName = data.ticketName;
    }

    /**
     * 把存档 JSON 解析成内存对象，字段缺失时按默认值兜底。
     *
     * @param json 存档文本
     * @return 解析结果
     */
    private Data parse(String json) {        if (json == null) {
            return null;
        }
        try {
            return gson.fromJson(json, Data.class);
        } catch (Exception exception) {
            return null;
        }
    }

    /**
     * 把内存里的存档写回磁盘：先写临时文件再改名，避免写一半断电把存档写坏。
     */
    private void flush() {
        Data data = new Data();
        data.date = date;
        data.plays = plays;
        data.ticket = ticket;
        data.ticketAt = ticketAt;
        data.ticketName = ticketName;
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
        String ticket;
        long ticketAt;
        String ticketName;
    }
}
