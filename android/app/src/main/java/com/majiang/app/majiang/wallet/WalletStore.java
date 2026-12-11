package com.majiang.app.majiang.wallet;

import android.content.Context;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import com.majiang.app.security.Integrity;
import com.majiang.app.security.SecureJsonFile;

import java.io.File;
import java.lang.reflect.Type;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 本机钱包：按「账本主键」记一份「已经充进来、还没上桌」的分数。
 *
 * <p>网页版有一份跨房间的账本（ScoreArchive），安卓这边没有服务端，
 * 就落在应用私有目录的 wallet.json 里，结构是 {"d:设备token": 分数}，换个机器就没了，
 * 但同一台手机上关掉 App 再开，分数还在。
 *
 * <p>主键是设备 token 不是昵称（BUG-056）：昵称能重、能改、老版本还只有 5 个字，
 * 当主键就会出现「两个人的账吞成一本」。键的拼法见 {@link LedgerKey}。
 *
 * <p>两种用法：
 * <ul>
 *   <li>不在牌局里充值 —— 先记进余额，等下次坐进牌桌上分（{@link #take(String)}）；</li>
 *   <li>在牌局里充值 —— 由 {@code Room.addScore} 直接加到座位分数上，
 *       不再记进余额，不然会重复上分。</li>
 * </ul>
 *
 * <p>注意：余额只记「还没上桌」的那部分，下线后的总分在 {@code ScoreArchive} 里，
 * 两者相加才是玩家看到的那一个数。以前充值时会顺手把同一个数也写进账本，
 * 上桌时余额再被 {@link #take(String)} 加到账本分上，等于同一笔钱加了两遍。
 *
 * <p>存档走 {@link SecureJsonFile}：带签名，改文件会被认出来并回滚到上一版。
 * 每次读写前都重新从磁盘读一遍，内存里的值不作数——金手指改的就是内存。
 *
 * @author PC
 */
public class WalletStore {

    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "wallet.json";
    /** 昵称上限，跟开桌时的清洗规则一致（最多 8 个汉字 / 字符，BUG-052 从 5 字放宽） */
    private static final int NAME_MAX = 8;
    /** 昵称兜底，跟开桌时一致，免得账记在空名字上 */
    private static final String FALLBACK_NAME = "玩家";
    /** 开局分：跟开桌时的默认分一致，没记过账的名字按它显示 */
    public static final int OPENING_SCORE = 20;

    /** 账本最多留多少条（BUG-044）：本机玩家数远小于这个值，超出就按最早写入的顺序淘汰 */
    private static final int MAX_ENTRIES = 500;

    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /** 账本键 -> 余额，LinkedHashMap 只为存档顺序稳定，方便排查 */
    private final Map<String, Integer> balances = new LinkedHashMap<>();

    /**
     * @param context 应用上下文，用来定位私有目录
     */
    public WalletStore(Context context) {
        this.store = new SecureJsonFile(
                new File(context.getApplicationContext().getFilesDir(), FILE_NAME),
                Integrity.signer(context), Integrity.legacySigner(context));
        load();
    }

    /**
     * 昵称清洗：去空白、截到 8 个字符、空名字给兜底名。
     * 最多 8 个汉字（BUG-052 从 5 字放宽）——用户在 UI 上受限，后端再兜一次以防绕过。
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
     * 查「还没上桌」的余额。
     *
     * <p>这里只算待上桌的那部分，不含开局分、也不含账本里已经记着的分。
     * 玩家的总积分统一由 {@code ApiRouter.archivedBalance} 合成：
     * 桌上下来的分 + 这里的余额。以前这个方法没记过账就返回开局分 20，
     * 充值又在这个 20 上累加，跟账本一叠加就多出 20 分，首页和局内两个数对不上。
     *
     * @param ledgerKey 账本键（{@link LedgerKey#of}）
     * @return 待上桌余额（分），没记过就是 0
     */
    public synchronized int balance(String ledgerKey) {
        syncFromDisk();
        return balanceOf(ledgerKey);
    }

    /**
     * 充值进余额。
     *
     * @param ledgerKey 账本键（{@link LedgerKey#of}）
     * @param points    折算好的分数，必须为正
     * @return 充值后的余额
     */
    public synchronized int recharge(String ledgerKey, int points) {
        syncFromDisk();
        int next = balanceOf(ledgerKey) + Math.max(0, points);
        balances.put(ledgerKey, next);
        flush();
        return next;
    }

    /**
     * 清掉某个账本键的待上桌余额（老存档去重用）。
     *
     * @param ledgerKey 账本键
     */
    public synchronized void clear(String ledgerKey) {
        syncFromDisk();
        if (balances.remove(ledgerKey) != null) {
            flush();
        }
    }

    /**
     * 只读快照，供启动时跟积分账本对账用。
     *
     * @return 账本键 -> 待上桌余额
     */
    public synchronized Map<String, Integer> snapshot() {
        syncFromDisk();
        return new LinkedHashMap<>(balances);
    }

    /**
     * 把余额整个取出来（上桌时用）：返回并清零。
     *
     * <p>取出来之后余额就归零，这样分数只会上桌一次，不会每局都白拿一遍。
     *
     * @param ledgerKey 账本键（{@link LedgerKey#of}）
     * @return 取出的分数，没余额就是 0
     */
    public synchronized int take(String ledgerKey) {
        syncFromDisk();
        Integer count = balances.remove(ledgerKey);
        if (count == null || count <= 0) {
            return 0;
        }
        flush();
        return count;
    }

    /**
     * 查某个科目键当前的余额。
     *
     * @param ledgerKey 科目键
     * @return 余额分数
     */
    private int balanceOf(String ledgerKey) {
        Integer count = balances.get(ledgerKey);
        return count == null ? 0 : Math.max(0, count);
    }

    /**
     * 首次装载：读存档、校验签名
     */
    private void load() {
        apply(store.load());
    }

    /**
     * 每次读写前都拿磁盘上的合法内容盖掉内存。
     *
     * <p>金手指改内存只能改到这份 Map，一进接口就被磁盘内容冲掉。
     * 磁盘读不出来（首次启动 / 备份也没了）就保留内存值，不能因为一次读失败把分清了。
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
            balances.clear();
            for (Map.Entry<String, Integer> entry : saved.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) {
                    continue;
                }
                // BUG-056：没有前缀的键是升级前按昵称记的老账，主键一换就作废（爸爸 2026-12-04 口径：分没了就没了）
                if (LedgerKey.isLegacy(entry.getKey())) {
                    continue;
                }
                balances.put(entry.getKey(), entry.getValue());
            }
            prune();
        } catch (Exception exception) {
            // 解析不出来就保留内存里那份
        }
    }

    /** 写存档：整份覆盖写，几分钟一次，没必要搞临时文件（签名文件自己会走 tmp + rename） */
    private void flush() {
        prune();
        // BUG-058：写不进去必须留痕，不能静默丢分
        if (!store.save(gson.toJson(balances))) {
            store.noteSaveFailure("分数账本写入失败，本局分数可能丢失");
        }
    }

    /**
     * 账本条数上限（BUG-044）：超了按 LinkedHashMap 的插入顺序删最早的键。
     * 本机账本按昵称聚合，正常玩家数远小于上限，淘汰只会命中很久没出现过的旧名字。
     */
    private void prune() {
        if (balances.size() <= MAX_ENTRIES) {
            return;
        }
        Iterator<Map.Entry<String, Integer>> it = balances.entrySet().iterator();
        while (balances.size() > MAX_ENTRIES && it.hasNext()) {
            it.next();
            it.remove();
        }
    }
}
