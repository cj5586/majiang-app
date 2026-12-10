package com.majiang.app.majiang.room;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import com.majiang.app.majiang.wallet.LedgerKey;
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
 * 本机积分账本：按「账本主键」记「下了桌还剩多少分」，关掉 App 再开接着打。
 *
 * <p>网页版有一份跨房间的账本 {@code ScoreArchive}（记在 data/scores.json），
 * 安卓这边没有服务端，分数原来只活在 {@code Room.seats[].totalScore} 里，
 * 进程一退就全清空 —— 玩家看到的就是「刚赢的分白赢了」。
 * 这里照网页版的做法补一份：坐进牌桌先按账本键把上次的分读回来，
 * 结算、借分、退房时再写回去。
 *
 * <p>主键是设备 token 不是昵称（BUG-056）：键的拼法见 {@code LedgerKey}。
 * 升级前按昵称记的老账读出时直接丢弃，不再按「前 5 字」猜归属。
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
    /** 账本最多留多少条（BUG-044）：本机玩家数远小于这个值，超出按最早写入顺序淘汰 */
    private static final int MAX_ENTRIES = 500;
    /**
     * 带签名的存档：主文件 + 上一版快照（.bak）都归它管
     */
    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /** 账本键 -> 分数，LinkedHashMap 只为存档顺序稳定，方便排查 */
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
    private static final ScheduledExecutorService FLUSHER = Executors.newSingleThreadScheduledExecutor(item -> {
        Thread worker = new Thread(item, "score-archive-flush");
        worker.setDaemon(true);
        return worker;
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
     * @param ledgerKey 账本键（{@code LedgerKey.of}）
     * @param fallback  没记录时给的分（开局分）
     * @return 应该带进牌桌的分
     */
    public synchronized int restore(String ledgerKey, int fallback) {
        syncFromDisk();
        Integer count = scores.get(ledgerKey);
        // BUG-057：负数要原样带进牌桌。截到 0 等于替玩家把欠的分免了，
        // 账面就跟别家的输赢对不上；欠分靠看广告借分 / 充值补正后才谈得上继续。
        return count == null ? fallback : count;
    }

    /**
     * 只查不改：账本里记着多少分。
     *
     * @param ledgerKey 账本键
     * @return 记的分；没记录给 -1（好跟「真的是 0 分」区分开）
     */
    public synchronized int peek(String ledgerKey) {
        syncFromDisk();
        Integer count = scores.get(ledgerKey);
        return count == null ? -1 : count;
    }

    /**
     * BUG-113：账本里到底有没有这一条。
     *
     * <p>{@link #peek} 用 -1 表示「没记过」，可「真欠 1 分」也是 -1，光看 peek 分不出来。
     * 公共科目（托管差额）要允许为负，就得先问一句有没有记过，再决定拿 0 还是拿余额。
     */
    public synchronized boolean has(String ledgerKey) {
        syncFromDisk();
        return ledgerKey != null && scores.containsKey(ledgerKey);
    }

    /**
     * OO-08：两本账对一下 —— 实际余额和影子账的差。
     *
     * <p>只验「托管差额」这一对：{@code s:managed-diff}（实际写进账本的值）和
     * {@code s:managed-diff-raw}（每次散场按 -diff 原样累加的值）。两者必须恒等；
     * 不等就说明中间有钳位 / 覆盖 / 条目被裁。
     *
     * <p>为什么不做「玩家合计 + 科目合计 == 真实合计」那条：那个式子在代码里是恒等的，
     * 落账写错也照样成立，验不出任何东西。真正会出错的是「账面和该记的差了一份」，
     * 所以拿两本独立累加的账来对。
     *
     * <p>老数据（这一版之前落过账）没有影子账，第一次用实际余额当起点，差记 0。
     *
     * @param bookedKey 实际科目键
     * @param rawKey    影子账键
     * @return 两本账的差；0 = 平
     */
    public synchronized int auditTwoBook(String bookedKey, String rawKey) {
        syncFromDisk();
        Integer bookedValue = scores.get(bookedKey);
        Integer rawValue = scores.get(rawKey);
        if (rawValue == null) {
            if (bookedValue == null) {
                return 0;
            }
            // 老账本：从这一版开始记影子账
            scores.put(rawKey, bookedValue);
            dirty = true;
            flushSoon();
            return 0;
        }
        return (bookedValue == null ? 0 : bookedValue) - rawValue;
    }

    /**
     * 记一笔分并立刻落盘。
     *
     * @param ledgerKey 账本键
     * @param score     下桌时的分
     */
    public synchronized void put(String ledgerKey, int score) {
        syncFromDisk();
        scores.put(ledgerKey, score);
        flush();
    }

    /**
     * 记分但不落盘（BUG-036）：出牌路径上每步都调，这里只改内存。
     *
     * <p>必须配 {@link #flushSoon()} 或 {@link #flushNow()}，否则进程一退这一步的分就没了。
     * 这里刻意<b>不</b>调 {@code syncFromDisk()}：见类里那段一致性口径 ——
     * 一局进行中内存才是准的，回灌磁盘会把刚算出来的分盖掉。
     *
     * @param ledgerKey 账本键
     * @param score     当前总分
     */
    public synchronized void putDeferred(String ledgerKey, int score) {
        if (ledgerKey == null) {
            return;
        }
        Integer prev = scores.get(ledgerKey);
        if (prev != null && prev == score) {
            return;
        }
        scores.put(ledgerKey, score);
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

    /**
     * 有脏改动才写；调用方必须已经持有 this 的锁。
     *
     * <p>BUG-118：写失败要把脏标记放回去。以前是先清标记再写，写失败了内存和磁盘都说是干净的，
     * 之后任何一次 syncFromDisk 都会拿旧盘内容盖内存，这一局的分就真没了。
     */
    private void flushIfDirtyLocked() {
        if (!dirty) {
            return;
        }
        dirty = false;
        if (!flush()) {
            // 没写进去：保持脏，并重排一次合并写，别等下一次出牌才想起来
            dirty = true;
            flushSoon();
        }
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
     * 每次读写前拿磁盘上的合法内容盖掉内存：金手指改内存，接口这里以磁盘为准。
     *
     * <p>BUG-118：但「盖掉内存」不能把**已经改过、还没落盘**的那几笔一起盖掉。
     * 原来这里无脑 apply()，而 apply() 第一件事就是 {@code scores.clear()} —— 只要有一次读
     * 落在 putDeferred 之后、1.2 秒合并写的窗口里（设置页打开「数据安全」就会走 auditTwoBook，
     * 启动自检也走同一条），这一拍刚算出来的分就被盘上的旧值冲掉了。
     *
     * <p>现在的规矩：**脏就直接按内存为准，不回灌**。
     * 两种做法都试过 —— 「先落盘再回灌」更严格，但状态轮询（4 个客户端 380ms 一次）
     * 一整天有一大半时间落在 1.2 秒窗口里，等于每拍都写一次盘，正好把 BUG-036 好不容易
     * 省掉的锁内 IO 又请回来；「脏就不回灌」零额外 IO，而磁盘对齐本来就由
     * {@link #flushSoon()} 那 1.2 秒的合并写负责。
     *
     * <p>写失败时 {@link #flushIfDirtyLocked()} 会把 dirty 放回去并重排一次，
     * 所以「盘上落后一点」只是暂时的，不会变成永久不一致。
     */
    private void syncFromDisk() {
        if (dirty) {
            // 内存比盘新：这一拍就该读内存
            return;
        }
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
            for (Map.Entry<String, Integer> entry : saved.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                // BUG-056：没有前缀的键是升级前按昵称记的老账，主键一换就作废（爸爸 2026-12-04 口径：分没了就没了）
                if (LedgerKey.isLegacy(entry.getKey())) {
                    continue;
                }
                scores.put(entry.getKey(), entry.getValue());
            }
            prune();
        } catch (Exception exception) {
            // 解析不出来就保留内存里那份
        }
    }

    /**
     * 整份覆盖写；内容没变时 SecureJsonFile 会自己跳过。
     *
     * @return 真的写进去了返回 true（BUG-118：调用方要据此决定脏标记留不留）
     */
    private boolean flush() {
        prune();
        // BUG-058：写不进去必须留痕，不能静默丢分
        if (!store.save(gson.toJson(scores))) {
            store.noteSaveFailure("对局分数写入失败，本局分数可能丢失");
            return false;
        }
        return true;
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
            Map.Entry<String, Integer> exception = it.next();
            // BUG-113：s: 前缀是公共科目（托管差额等），不是玩家账。按插入顺序裁会把「本该留着对账」
            // 的科目删掉，玩家的账合不上、科目也没了。
            if (exception.getKey() != null && exception.getKey().startsWith("s:")) {
                continue;
            }
            it.remove();
        }
    }
}
