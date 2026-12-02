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
 * 本机钱包：按昵称记一份「已经充进来、还没上桌」的分数。
 *
 * <p>网页版有一份跨房间的账本（ScoreArchive），安卓这边没有服务端，
 * 就落在应用私有目录的 wallet.json 里，结构是 {"昵称": 分数}，换个机器就没了，
 * 但同一台手机上关掉 App 再开，分数还在。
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
    /** 老版本 5 字上限：旧账本里只存了前 5 字，读账时按它回退一次 */
    private static final int LEGACY_NAME_MAX = 5;
    /** 昵称兜底，跟开桌时一致，免得账记在空名字上 */
    private static final String FALLBACK_NAME = "玩家";
    /** 开局分：跟开桌时的默认分一致，没记过账的名字按它显示 */
    public static final int OPENING_SCORE = 20;

    /** 账本最多留多少条（BUG-044）：本机玩家数远小于这个值，超出就按最早写入的顺序淘汰 */
    private static final int MAX_ENTRIES = 500;

    private final SecureJsonFile store;
    private final Gson gson = new Gson();
    /** 昵称 -> 余额，LinkedHashMap 只为存档顺序稳定，方便排查 */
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
     * 昵称清洗：去空白、截到 5 个字符、空名字给兜底名。
     * 最多 5 个汉字——用户在 UI 上受限，后端再兜一次以防绕过。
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
     * @param rawName 昵称（未清洗）
     * @return 待上桌余额（分），没记过就是 0
     */
    public synchronized int balance(String rawName) {
        syncFromDisk();
        String name = cleanName(rawName);
        Integer v = balances.get(name);
        if (v == null) {
            v = pullLegacy(name);
        }
        return v == null ? 0 : Math.max(0, v);
    }

    /**
     * 充值进余额。
     *
     * @param rawName 昵称
     * @param points  折算好的分数，必须为正
     * @return 充值后的余额
     */
    public synchronized int recharge(String rawName, int points) {
        syncFromDisk();
        String name = cleanName(rawName);
        // 老 5 字账先搬到新名字上，再累加，免得同一个人记成两本
        pullLegacy(name);
        int next = balanceOf(name) + Math.max(0, points);
        balances.put(name, next);
        flush();
        return next;
    }

    /**
     * 清掉某个昵称的待上桌余额（老存档去重用）。
     *
     * @param rawName 昵称
     */
    public synchronized void clear(String rawName) {
        syncFromDisk();
        if (balances.remove(cleanName(rawName)) != null) {
            flush();
        }
    }

    /**
     * 只读快照，供启动时跟积分账本对账用。
     *
     * @return 昵称 -> 待上桌余额
     */
    public synchronized Map<String, Integer> snapshot() {
        syncFromDisk();
        return new LinkedHashMap<>(balances);
    }

    /**
     * 改名：把旧昵称名下的余额挪到新昵称上。
     *
     * <p>钱包按昵称认人，玩家在设置里把「玩家」改成「老王」之后如果不同步挪账，
     * 他首页上的分就退回开局分 20 —— 看着像分丢了。
     *
     * <p>新昵称上本来有余额时<b>相加</b>，跟 {@code ScoreArchive.rename} 一致：
     * 以前这里取大的那个，两本账对同一个改名给出不同结果，总分不守恒。
     *
     * @param rawFrom 旧昵称
     * @param rawTo   新昵称
     * @return 改名后的余额
     */
    public synchronized int rename(String rawFrom, String rawTo) {
        syncFromDisk();
        String from = cleanName(rawFrom);
        String to = cleanName(rawTo);
        pullLegacy(from);
        pullLegacy(to);
        if (from.equals(to)) {
            return balanceOf(to);
        }
        Integer old = balances.remove(from);
        if (old == null) {
            return balanceOf(to);
        }
        Integer target = balances.get(to);
        int kept = target == null ? 0 : target;
        balances.put(to, kept + (old == null ? 0 : old));
        flush();
        return balanceOf(to);
    }

    /**
     * 把余额整个取出来（上桌时用）：返回并清零。
     *
     * <p>取出来之后余额就归零，这样分数只会上桌一次，不会每局都白拿一遍。
     *
     * @param rawName 昵称
     * @return 取出的分数，没余额就是 0
     */
    public synchronized int take(String rawName) {
        syncFromDisk();
        String name = cleanName(rawName);
        Integer v = balances.remove(name);
        if (v == null) {
            v = pullLegacy(name);
            balances.remove(name);
        }
        if (v == null || v <= 0) {
            return 0;
        }
        flush();
        return v;
    }

    /**
     * 不清盘直接查余额（内部用，调用方已经 sync 过）
     */
    /**
     * 老账本兼容：BUG-052 把昵称上限从 5 字放宽到 8 字，旧存档里的键只保留前 5 字。
     * 新昵称查不到账时，把「前 5 字」那条旧账整体搬到新名字上（搬完删旧键，只发生一次），
     * 免得老玩家一升级就退回开局分。
     *
     * @param name 已清洗过的新昵称
     * @return 搬过来的余额；没有旧账给 null
     */
    private Integer pullLegacy(String name) {
        if (name.length() <= LEGACY_NAME_MAX) {
            return null;
        }
        String legacy = name.substring(0, LEGACY_NAME_MAX);
        Integer v = balances.remove(legacy);
        if (v == null) {
            return null;
        }
        balances.put(name, v);
        flush();
        return v;
    }

    private int balanceOf(String name) {
        Integer v = balances.get(name);
        return v == null ? 0 : Math.max(0, v);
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
            for (Map.Entry<String, Integer> e : saved.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    balances.put(e.getKey(), e.getValue());
                }
            }
            prune();
        } catch (Exception e) {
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
