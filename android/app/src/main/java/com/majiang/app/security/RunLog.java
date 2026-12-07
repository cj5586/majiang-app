package com.majiang.app.security;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 运行日志：最近 500 条关键事件，存在应用私有目录里，可以一键导出成文件（O-29）。
 *
 * <p>为什么不用 Logcat：读别的进程日志要 READ_LOGS，这是系统级权限，普通应用拿不到；
 * 而且 logcat 环形缓冲一满，昨天的现场就没了。这里自己收：只收「会出事的地方」
 * ——接口异常、存档写失败、备份恢复，正常打牌不写，免得几万行日志把有用的那几行埋掉。
 *
 * <p>两处落点：内存里留最后 {@link #MAX_LINES} 条给导出用；磁盘上一份追加写、
 * 超过 {@link #MAX_BYTES} 轮转成 run-log.1.txt，最多占两份 —— 日志不能把玩家存储吃光。
 *
 * @author PC
 */
public final class RunLog {

    private static final String TAG = "RunLog";

    /** 内存里留多少条：导出时最多给这么多，再多也没人看 */
    private static final int MAX_LINES = 500;

    /** 单份日志文件上限：512KB 差不多一万条，够定位一次线上问题 */
    private static final long MAX_BYTES = 512 * 1024L;

    /** 内存环形缓冲，队头是最老的 */
    private static final ArrayDeque<String> LINES = new ArrayDeque<>();

    /** 私有目录下的日志目录：files/logs */
    private static File dir;

    /** 正在追加的那份：files/logs/run-log.txt */
    private static File file;

    private static volatile boolean started;

    /** 工具类，禁止实例化。 */
    /** 工具类，禁止实例化。 */
    private RunLog() {
    }

    /**
     * 开机调一次：建目录、定下两份文件的路径。
     *
     * <p>建不出来（存储满、目录被占）也不抛：日志是辅助手段，不能反过来把 App 拖崩，
     * 这时只在内存里留，导出一样能拿到。
     */
    public static synchronized void init(Context ctx) {
        if (started || ctx == null) {
            return;
        }
        started = true;
        try {
            dir = new File(ctx.getFilesDir(), "logs");
            if (!dir.exists()) {
                //noinspection ResultOfMethodCallIgnored
                dir.mkdirs();
            }
            file = new File(dir, "run-log.txt");
        } catch (Exception e) {
            dir = null;
            file = null;
            Log.w(TAG, "日志目录不可用，只在内存里留", e);
        }
    }

    public static File dir() {
        return dir;
    }

    public static void i(String tag, String msg) {
        record("I", tag, msg, null);
    }

    public static void w(String tag, String msg) {
        record("W", tag, msg, null);
    }

    public static void w(String tag, String msg, Throwable t) {
        record("W", tag, msg, t);
    }

    public static void e(String tag, String msg, Throwable t) {
        record("E", tag, msg, t);
    }

    /**
     * 记一条。
     *
     * @param level I / W / E
     * @param tag   业务标签，导出时一眼能看出是哪块出的问题
     * @param msg   一句话说明
     * @param t     异常，可空
     */
    public static void record(String level, String tag, String msg, Throwable t) {
        String line;
        try {
            String time = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date());
            StringBuilder sb = new StringBuilder(96);
            sb.append(time).append(' ').append(level).append('/').append(tag).append(' ').append(msg);
            if (t != null) {
                sb.append(" | ").append(t.getClass().getSimpleName());
                if (t.getMessage() != null) {
                    sb.append(": ").append(t.getMessage());
                }
            }
            line = sb.toString();
        } catch (Exception e) {
            return;
        }
        synchronized (LINES) {
            LINES.addLast(line);
            while (LINES.size() > MAX_LINES) {
                LINES.removeFirst();
            }
        }
        append(line);
    }

    /** 追加到磁盘：失败就算了，内存那份还在 */
    private static synchronized void append(String line) {
        if (file == null) {
            return;
        }
        try {
            if (file.length() > MAX_BYTES) {
                File old = new File(dir, "run-log.1.txt");
                //noinspection ResultOfMethodCallIgnored
                old.delete();
                //noinspection ResultOfMethodCallIgnored
                file.renameTo(old);
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(file, true),
                    StandardCharsets.UTF_8)) {
                w.write(line);
                w.write('\n');
            }
        } catch (Exception e) {
            // 只打一次系统日志，不再回来记自己，免得递归
            Log.w(TAG, "日志写盘失败", e);
        }
    }

    /**
     * 拼一份给人看的导出内容：头一段环境信息，后面按时间顺序的日志。
     *
     * @param version 当前版本号，比如 2.0.155
     * @param extra   额外一行（机型 / 帧率之类），可空
     * @return 纯文本
     */
    public static String dump(String version, String extra) {
        StringBuilder sb = new StringBuilder(64 * 1024);
        sb.append("青岛麻将 运行日志\n");
        sb.append("版本: ").append(version == null ? "?" : version).append('\n');
        sb.append("导出时间: ")
                .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()))
                .append('\n');
        if (extra != null && !extra.trim().isEmpty()) {
            sb.append("环境: ").append(extra.trim()).append('\n');
        }
        sb.append("----------------------------------------\n");
        List<String> lines = new ArrayList<>();
        synchronized (LINES) {
            lines.addAll(LINES);
        }
        if (lines.isEmpty()) {
            // 内存空（刚重启）就把磁盘那份读回来，总比导出一个空文件强
            lines.addAll(readTail(file));
        }
        if (lines.isEmpty()) {
            sb.append("（暂时没有记录到异常；正常打牌不写日志，出问题时才会在这里留下现场）\n");
        } else {
            for (String line : lines) {
                sb.append(line).append('\n');
            }
        }
        return sb.toString();
    }

    /** 磁盘日志的尾巴：只在内存缓冲被重启清空时用 */
    private static List<String> readTail(File f) {
        List<String> out = new ArrayList<>();
        if (f == null || !f.isFile()) {
            return out;
        }
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(f), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                out.add(line);
            }
            if (out.size() > MAX_LINES) {
                return out.subList(out.size() - MAX_LINES, out.size());
            }
        } catch (Exception e) {
            Log.w(TAG, "日志回读失败", e);
        }
        return out;
    }
}
