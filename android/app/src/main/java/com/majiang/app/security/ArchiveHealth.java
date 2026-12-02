package com.majiang.app.security;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 存档「写不进去」的独立记录通道（BUG-058）。
 *
 * <p>签名不可用时（Keystore 被清、TEE 异常）或磁盘写满时，{@link SecureJsonFile#save}
 * 会直接返回 false、一个字节都不落盘。此前的调用点全都不看返回值：
 * 界面上的分数照样变了，重启又回到上一版，玩家只会以为「分丢了」——而且客服查不到任何痕迹。
 *
 * <p>为什么不复用 {@link TamperLog}：那份记录的意思是「有人动过存档」，
 * 请求客服按作弊流程审。写失败是我们自己没存下来，混在一起会让客服误判玩家。
 * 所以这里单独一份 {@code archive-errors.log}，设置页走
 * {@code /api/security/status} 就能读到。
 *
 * <p>只留最近 {@link #KEEP} 条，一行「时间|文件名 原因」。不依赖 Android，JVM 单测可直跑。
 *
 * @author PC
 */
public final class ArchiveHealth {

    /**
     * 最多留多少条：再多也没人看
     */
    public static final int KEEP = 20;
    /**
     * 记录文件名
     */
    private static final String FILE_NAME = "archive-errors.log";
    /**
     * 追加要串行，不然两条记录会搅在一起
     */
    private static final Object LOCK = new Object();
    /**
     * 写失败时的即时回调（可选）：Android 层可以拿去弹提示，JVM 下没人接
     */
    private static volatile Listener listener;

    private ArchiveHealth() {
    }

    /**
     * 写失败回调
     */
    public interface Listener {
        /**
         * @param fileName 哪份存档没写进去
         * @param reason   原因（调用方给的业务话术）
         */
        void onSaveFailed(String fileName, String reason);
    }

    /**
     * 设置回调；传 null 取消
     *
     * @param l 回调
     */
    public static void setListener(Listener l) {
        listener = l;
    }

    /**
     * 记一条写入失败，并通知回调。
     *
     * <p>跟最后一条完全一样就不重复记：一次失败往往连着几个调用点都会走到。
     *
     * @param dir      存档目录（应用私有目录）
     * @param fileName 存档文件名
     * @param reason   原因
     */
    public static void noteFailure(File dir, String fileName, String reason) {
        if (dir == null) {
            return;
        }
        String name = fileName == null ? "" : fileName;
        String why = reason == null || reason.isEmpty() ? "写入失败" : reason;
        synchronized (LOCK) {
            try {
                String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date());
                String line = time + "|" + name + " " + why;
                List<String> lines = readLines(dir);
                if (!lines.isEmpty() && tailReason(lines.get(lines.size() - 1))
                        .equals(name + " " + why)) {
                    return;
                }
                lines.add(line);
                while (lines.size() > KEEP) {
                    lines.remove(0);
                }
                writeLines(dir, lines);
            } catch (Exception e) {
                // 记录本身失败没有补救手段，不能影响存档主流程
            }
        }
        Listener l = listener;
        if (l != null) {
            try {
                l.onSaveFailed(name, why);
            } catch (Exception e) {
                // 界面提示失败不能反过来搞坏存档
            }
        }
    }

    /**
     * 读最近写入失败记录，旧的在前面
     *
     * @param dir 存档目录
     * @return 记录行，没有就是空列表
     */
    public static List<String> read(File dir) {
        if (dir == null) {
            return new ArrayList<>();
        }
        synchronized (LOCK) {
            return readLines(dir);
        }
    }

    /**
     * 最近一次写入失败的时间
     *
     * @param dir 存档目录
     * @return 「yyyy-MM-dd HH:mm:ss」；没有记录返回空串
     */
    public static String lastTime(File dir) {
        List<String> lines = read(dir);
        if (lines.isEmpty()) {
            return "";
        }
        String line = lines.get(lines.size() - 1);
        int cut = line.indexOf('|');
        return cut > 0 ? line.substring(0, cut) : "";
    }

    /**
     * 最近一次写入失败的原因（含文件名）
     *
     * @param dir 存档目录
     * @return 没有记录返回空串
     */
    public static String lastReason(File dir) {
        List<String> lines = read(dir);
        if (lines.isEmpty()) {
            return "";
        }
        return tailReason(lines.get(lines.size() - 1));
    }

    /**
     * 有没有写入失败过
     *
     * @param dir 存档目录
     * @return 有就是 true
     */
    public static boolean hasFailure(File dir) {
        return !read(dir).isEmpty();
    }

    /**
     * 取「时间|原因」里原因部分
     */
    private static String tailReason(String line) {
        int cut = line.indexOf('|');
        return cut >= 0 ? line.substring(cut + 1) : line;
    }

    private static List<String> readLines(File dir) {
        List<String> out = new ArrayList<>();
        File file = new File(dir, FILE_NAME);
        if (!file.exists()) {
            return out;
        }
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream(file), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    out.add(line);
                }
            }
        } catch (Exception e) {
            // 读不出来就当没有记录
        } finally {
            close(reader);
        }
        return out;
    }

    private static void writeLines(File dir, List<String> lines) {
        File file = new File(dir, FILE_NAME);
        Writer writer = null;
        try {
            writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
            for (String line : lines) {
                writer.write(line);
                writer.write("\n");
            }
            writer.flush();
        } catch (Exception e) {
            // 同上：记录写不进去不影响主流程
        } finally {
            close(writer);
        }
    }

    private static void close(java.io.Closeable c) {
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
