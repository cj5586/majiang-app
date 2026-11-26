package com.majiang.app.majiang.room;

import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.Closeable;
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
 * <p>存档是整份覆盖写，一次四条人，几百字节，没必要搞临时文件。
 *
 * @author PC
 */
public class ScoreArchive {

    private static final String TAG = "ScoreArchive";
    /** 存档文件名，放在 filesDir 下 */
    private static final String FILE_NAME = "scores.json";
    /** 昵称上限，跟开桌、钱包用同一套清洗规则（12 字） */
    private static final int NAME_MAX = 12;
    /** 昵称兜底 */
    private static final String FALLBACK_NAME = "玩家";

    private final File file;
    private final Gson gson = new Gson();
    /** 昵称 -> 分数，LinkedHashMap 只为存档顺序稳定，方便排查 */
    private final Map<String, Integer> scores = new LinkedHashMap<>();
    /** 上次写出去的内容：没变就不重复落盘（touch 会调得很勤） */
    private String lastSaved = "";

    /**
     * @param dir 应用私有目录（context.getFilesDir()）
     */
    public ScoreArchive(File dir) {
        this.file = new File(dir, FILE_NAME);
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
        scores.put(cleanName(rawName), score);
        flush();
    }

    /**
     * 改名：把旧昵称名下的分挪到新昵称上。
     *
     * <p>账本按昵称认人，玩家改了名字如果不同步挪账，
     * 他下次上桌就退回开局分 —— 看着像分丢了。新名字上本来有分时取大的，
     * 宁可多给，也不能把玩家原有的分冲掉（跟钱包 rename 一个道理）。
     *
     * @param rawFrom 旧昵称
     * @param rawTo   新昵称
     */
    public synchronized void rename(String rawFrom, String rawTo) {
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
        if (target == null || old > target) {
            scores.put(to, old);
        }
        flush();
    }

    /** 读存档；文件没写过或者读坏了就当空账本，别因为一份存档起不来 */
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
                scores.putAll(saved);
            }
            lastSaved = gson.toJson(scores);
        } catch (Exception e) {
            Log.w(TAG, "积分存档读取失败，按空账本处理", e);
        } finally {
            close(in);
        }
    }

    /**
     * 写存档：先写 .tmp，再 rename 覆盖 — rename 原子，不会中途断电搞出空账本
     */
    private void flush() {
        String text = gson.toJson(scores);
        if (text.equals(lastSaved)) {
            return;
        }
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        FileOutputStream out = null;
        try {
            out = new FileOutputStream(tmp);
            Writer writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
            writer.write(text);
            writer.flush();
            close(out);
            out = null;
            // rename 原子替换：整份 JSON 要么完整要么不存在，不会出现半截
            if (tmp.renameTo(file)) {
                lastSaved = text;
            } else {
                Log.w(TAG, "积分存档 rename 失败，目标文件被占用？");
            }
        } catch (Exception e) {
            Log.w(TAG, "积分存档写入失败", e);
        } finally {
            close(out);
            // 清理残留 tmp（正常 rename 后 tmp 应该已经不存在）
            tmp.delete();
        }
    }

    private void close(Closeable c) {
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
