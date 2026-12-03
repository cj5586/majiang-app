package com.majiang.app.majiang.room;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.security.ArchiveSigner;
import com.majiang.app.security.SecureJsonFile;

import java.io.File;
import java.lang.reflect.Type;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
    /** 老版本昵称上限 5 字：旧账本里的键只有前 5 字，读账时回退一次（BUG-052） */
    private static final int LEGACY_NAME_MAX = 5;
    /** 账本最多留多少条（BUG-044）：本机玩家数远小于这个值，超出按最早写入顺序淘汰 */
    private static final int MAX_ENTRIES = 500;
    /**
     * 带签名的存档：主文件 + 上一版快照（.bak）都归它管
     */
    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /** 昵称 -> 分数，LinkedHashMap 只为存档顺序稳定，方便排查 */
    private final Map<String, Integer> scores = new LinkedHashMap<>();

    /*
     * BUG-036：一局里出牌、碰、杠、摸牌都会走 Room.touch() → persistScores()，
     * 原来是每人一次「读盘验签 + 整份覆盖写 + 复制 .bak」，一步就是一串文件 IO，
     * 而这一切都在 Room 的 synchronized 里（stat 到 touch 的调用链都持锁），
     * 出牌请求和 4 个客户端 380ms 的轮询全被这份 IO 拖着。
     *
     * 现在把写盘拆成两档：
     * - putDeferred()：只改内存并置脏，不算分、不读盘、不写盘，出牌路径零 IO；
     * - flushSoon()：1.2s 内合并写一次（一份文件只写一次，不管这一步改了几家）；
     * - put()/flushNow()：结算、退房、散场、借分这些「不写就可能丢分」的点立刻落盘。
     *
     * 一致性口径（原来那句「内存里的值不作数」被这条改动收窄了，写清楚免得以后踩）：
     * 上桌领分（restore/peek）和外部入口（put）仍然先 syncFromDisk()，以磁盘为准；
     * 但**这一局已经在打的时候**内存才是准的——此时若还按磁盘回灌，
     * 刚打出来的分会被盘上的旧值盖掉，脏标记加合并写就永远写不出新分。
     */
    /** 有没有还没落盘的改动 */
    private boolean dirty;
    /** 已经排了一次合并写，别每步都排 */
    private boolean flushScheduled;
    /** 合并写的延迟：短到进程被杀丢不了多少，长到能把一步里的 4 家并成一次写 */
    private static final long FLUSH_DELAY_MS = 1200L;
    /** 单线程守护定时器：只负责延后那一次落盘，不跟游戏线程抢锁 */
    private static final ScheduledExecutorService FLUSHER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "score-archive-flush");
        t.setDaemon(true);
        return t;
    });

    /**
     * @param dir 应用私有目录（context.getFilesDir()）
     * @param key 存档签名密钥（{@code Integrity.key(context)}）
     */
    @Deprecated
    public ScoreArchive(File dir, String key) {
        this.store = new SecureJsonFile(new File(dir, FILE_NAME), key);
        load();
    }

    /**
     * 正式用法：密钥交给 {@link ArchiveSigner}（Android 上不可导出的 Keystore 密钥，BUG-057）。
     *
     * @param dir    应用私有目录
     * @param signer 当前签名器
     * @param legacy 旧密钥签名器，升级存档靠它认一次，可为 null
     */
    public ScoreArchive(File dir, ArchiveSigner signer, ArchiveSigner legacy) {
        this.store = new SecureJsonFile(new File(dir, FILE_NAME), signer, legacy);
        load();
    }

    /**
     * 昵称清洗：直接走 {@code WalletStore.cleanName}（去空白、最多 8 个字符、空名字给兜底名）。
     *
     * <p>以前这里是 12 字、钱包是 5 字，6 个字以上的昵称在两边记成两个名字，
     * 分数就被劈成两本账（BUG-027）。统一成一份，谁也别各写各的。
     *
     * @param raw 玩家输入的名字
     * @return 记账用的名字
     */
    public static String cleanName(String raw) {
        return WalletStore.cleanName(raw);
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
        String name = cleanName(rawName);
        Integer v = scores.get(name);
        if (v == null) {
            v = pullLegacy(name);
        }
        // BUG-057：负数要原样带进牌桌。截到 0 等于替玩家把欠的分免了，
        // 账面就跟别家的输赢对不上；欠分靠看广告借分 / 充值补正后才谈得上继续。
        return v == null ? fallback : v;
    }

    /**
     * 只查不改：账本里记着多少分。
     *
     * @param rawName 昵称
     * @return 记的分；没记录给 -1（好跟「真的是 0 分」区分开）
     */
    public synchronized int peek(String rawName) {
        syncFromDisk();
        String name = cleanName(rawName);
        Integer v = scores.get(name);
        if (v == null) {
            v = pullLegacy(name);
        }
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
        String name = cleanName(rawName);
        // 老 5 字账先并到新名字上，避免同一人留两本
        pullLegacy(name);
        scores.put(name, score);
        flush();
    }

    /**
     * 记分但不落盘（BUG-036）：出牌路径上每步都调，这里只改内存。
     *
     * <p>必须配 {@link #flushSoon()} 或 {@link #flushNow()}，否则进程一退这一步的分就没了。
     * 这里刻意<b>不</b>调 {@code syncFromDisk()}：见类里那段一致性口径 ——
     * 一局进行中内存才是准的，回灌磁盘会把刚算出来的分盖掉。
     *
     * @param rawName 昵称
     * @param score   当前总分
     */
    public synchronized void putDeferred(String rawName, int score) {
        String name = cleanName(rawName);
        Integer prev = scores.get(name);
        if (prev != null && prev == score) {
            return;
        }
        scores.put(name, score);
        dirty = true;
    }

    /**
     * 排一次合并落盘（BUG-036）：1.2s 内的所有改动只写一份文件。
     *
     * <p>排过就不再排，避免每一步都往定时器里塞任务。
     */
    public synchronized void flushSoon() {
        if (!dirty || flushScheduled) {
            return;
        }
        flushScheduled = true;
        FLUSHER.schedule(() -> {
            synchronized (ScoreArchive.this) {
                flushScheduled = false;
                flushIfDirtyLocked();
            }
        }, FLUSH_DELAY_MS, TimeUnit.MILLISECONDS);
    }

    /**
     * 立刻把所有脏改动写下去：结算、退房、散场、借分这些不能丢分的点用它。
     */
    public synchronized void flushNow() {
        flushIfDirtyLocked();
    }

    /** 有脏改动才写；调用方必须已经持有 this 的锁 */
    private void flushIfDirtyLocked() {
        if (!dirty) {
            return;
        }
        dirty = false;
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
        pullLegacy(from);
        pullLegacy(to);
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

    /**
     * 老账本兼容：旧存档里的昵称只保留前 5 字，新昵称（6~8 字）查不到账时，
     * 把前 5 字那条旧账整条搬过来并删掉旧键，只发生一次，避免老玩家升级后退回开局分。
     *
     * @param name 已清洗过的新昵称
     * @return 搬过来的分数；没有旧账给 null
     */
    private Integer pullLegacy(String name) {
        if (name.length() <= LEGACY_NAME_MAX) {
            return null;
        }
        String legacy = name.substring(0, LEGACY_NAME_MAX);
        Integer v = scores.remove(legacy);
        if (v == null) {
            return null;
        }
        scores.put(name, v);
        flush();
        return v;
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
                if (e.getKey() == null || e.getValue() == null) {
                    continue;
                }
                // 老账本里 6~12 字的名字折到 5 字，跟钱包对齐；重名的两笔相加，不丢分
                String key = cleanName(e.getKey());
                Integer prev = scores.get(key);
                scores.put(key, (prev == null ? 0 : prev) + e.getValue());
            }
            prune();
        } catch (Exception e) {
            // 解析不出来就保留内存里那份
        }
    }

    /** 整份覆盖写；内容没变时 SecureJsonFile 会自己跳过 */
    private void flush() {
        prune();
        // BUG-058：写不进去必须留痕，不能静默丢分
        if (!store.save(gson.toJson(scores))) {
            store.noteSaveFailure("对局分数写入失败，本局分数可能丢失");
        }
    }

    /**
     * 账本条数上限（BUG-044）：超了按 LinkedHashMap 的插入顺序删最早的键。
     * 本机账本按昵称聚合，正常玩家数远小于上限。
     */
    private void prune() {
        if (scores.size() <= MAX_ENTRIES) {
            return;
        }
        Iterator<Map.Entry<String, Integer>> it = scores.entrySet().iterator();
        while (scores.size() > MAX_ENTRIES && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}
