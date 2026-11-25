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
 * @author PC
 */
public class WalletStore {

    private static final String TAG = "WalletStore";
    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "wallet.json";
    /** 昵称上限，跟开桌时的清洗规则一致（最多 5 个汉字 / 字符） */
    private static final int NAME_MAX = 5;
    /** 昵称兜底，跟开桌时一致，免得账记在空名字上 */
    private static final String FALLBACK_NAME = "玩家";
    /** 开局分：跟开桌时的默认分一致，没记过账的名字按它显示 */
    public static final int OPENING_SCORE = 20;

    private final File file;
    private final Gson gson = new Gson();
    /** 昵称 -> 余额，LinkedHashMap 只为存档顺序稳定，方便排查 */
    private final Map<String, Integer> balances = new LinkedHashMap<>();

    /**
     * @param context 应用上下文，用来定位私有目录
     */
    public WalletStore(Context context) {
        this.file = new File(context.getApplicationContext().getFilesDir(), FILE_NAME);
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
        Integer v = balances.get(cleanName(rawName));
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
        String name = cleanName(rawName);
        int next = balance(name) + Math.max(0, points);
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
        return new LinkedHashMap<>(balances);
    }

    /**
     * 改名：把旧昵称名下的余额挪到新昵称上。
     *
     * <p>钱包按昵称认人，玩家在设置里把「玩家」改成「老王」之后如果不同步挪账，
     * 他首页上的分就退回开局分 20 —— 看着像分丢了。新昵称上本来有余额时取大的那个，
     * 宁可多给，也不能把玩家原有的分冲掉。
     *
     * @param rawFrom 旧昵称
     * @param rawTo   新昵称
     * @return 改名后的余额
     */
    public synchronized int rename(String rawFrom, String rawTo) {
        String from = cleanName(rawFrom);
        String to = cleanName(rawTo);
        if (from.equals(to)) {
            return balance(to);
        }
        Integer old = balances.remove(from);
        if (old == null) {
            return balance(to);
        }
        Integer target = balances.get(to);
        if (target == null || old > target) {
            balances.put(to, old);
        }
        flush();
        return balance(to);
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
        String name = cleanName(rawName);
        Integer v = balances.remove(name);
        if (v == null || v <= 0) {
            return 0;
        }
        flush();
        return v;
    }

    /** 读存档；文件没写过或者读坏了就当空钱包，别因为一份存档起不来 */
    private void load() {
        if (!file.exists()) {
            return;
        }
        FileInputStream in = null;
        try {
            in = new FileInputStream(file);
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            Type type = new TypeToken<LinkedHashMap<String, Integer>>() {
            }.getType();
            Map<String, Integer> saved = gson.fromJson(reader, type);
            if (saved != null) {
                balances.putAll(saved);
            }
        } catch (Exception e) {
            Log.w(TAG, "钱包存档读取失败，按空钱包处理", e);
        } finally {
            close(in);
        }
    }

    /** 写存档：整份覆盖写，一次就几百字节，没必要搞临时文件 */
    private void flush() {
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(file);
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            gson.toJson(balances, writer);
            writer.flush();
        } catch (Exception e) {
            Log.w(TAG, "钱包存档写入失败", e);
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
