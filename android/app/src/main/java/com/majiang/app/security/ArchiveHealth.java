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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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
 * <p>BUG-060：光记不清会变成「只亮不灭」。一次瞬时失败（磁盘临时满、rename 被占用，
 * 重试后其实写成功了）之后，玩家此后每一局、每次进设置页都被告知「分数可能丢失」，
 * 真信号被假警报淹掉，客服还会照着这句反复受理。
 *
 * <p>所以记录带状态位，一行「时间|状态|文件名 原因」：
 * <ul>
 *   <li>{@code FAIL} —— 这次没写进去；</li>
 *   <li>{@code OK} —— 这个文件后来写成功了（{@link #markHealthy}）或玩家点了「知道了」
 *       （{@link #ackAll}）。</li>
 * </ul>
 * 判断「现在还有没有没恢复的失败」不看是不是有 FAIL 行，而是看<b>每个文件最后一行</b>的状态：
 * 成功一次就算恢复，但历史行全部留着，客服回查「哪几天丢过、什么时候好的」照样有据。
 *
 * <p>老格式（BUG-058 刚上线时的两段行「时间|文件名 原因」）没有状态位，一律按 FAIL 读，
 * 升级上来不会丢信号。
 *
 * <p>只留最近 {@link #KEEP} 条。不依赖 Android，JVM 单测可直跑。
 *
 * @author PC
 */
public final class ArchiveHealth {

    /**
     * 最多留多少条：再多也没人看。
     *
     * <p>比 058 时的 20 条放宽了一倍：现在「恢复」也要写一行 OK，
     * 条数太少的话一轮故障加恢复就把更早的历史挤掉了。
     */
    public static final int KEEP = 40;
    /**
     * 记录文件名
     */
    private static final String FILE_NAME = "archive-errors.log";
    /**
     * 失败状态位
     */
    private static final String STATE_FAIL = "FAIL";
    /**
     * 已恢复状态位
     */
    private static final String STATE_OK = "OK";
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
     * <p>同一份存档连着同一个原因就不重复记：一次失败往往连着几个调用点都会走到。
     * 只有「这份存档当前仍未恢复」才算连着——中间写过一次 OK 的话，新失败要重新记。
     *
     * @param dir      存档目录（应用私有目录）
     * @param fileName 存档文件名
     * @param reason   原因
     */
    public static void noteFailure(File dir, String fileName, String reason) {
        if (dir == null) {
            return;
        }
        String name = fileName == null ? "" : fileName.trim();
        String why = reason == null || reason.isEmpty() ? "写入失败" : reason;
        String body = name.isEmpty() ? why : name + " " + why;
        synchronized (LOCK) {
            try {
                List<String> lines = readLines(dir);
                Entry last = lastEntryFor(lines, name);
                if (last != null && last.fail && last.body.equals(body)) {
                    return;
                }
                lines.add(now() + "|" + STATE_FAIL + "|" + body);
                trim(lines);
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
     * 这份存档后来写成功了：把它的「未恢复」状态消掉（BUG-060）。
     *
     * <p>由 {@link SecureJsonFile#save} 成功后自己调，调用点不用管。
     * 只在真有未恢复失败时才落一行 OK，正常玩家的日志里不会因为每局都存一次就被 OK 行刷满。
     *
     * @param dir      存档目录
     * @param fileName 存档文件名
     */
    public static void markHealthy(File dir, String fileName) {
        if (dir == null) {
            return;
        }
        String name = fileName == null ? "" : fileName.trim();
        if (name.isEmpty()) {
            return;
        }
        // 从没失败过：连日志文件都不碰，省一次读盘
        if (!new File(dir, FILE_NAME).exists()) {
            return;
        }
        synchronized (LOCK) {
            markHealthyLocked(dir, name);
        }
    }

    /**
     * 玩家在设置页点了「知道了」：把所有未恢复的文件标成已恢复（BUG-060）。
     *
     * <p>只改状态、不删历史：删掉的话客服再来问「我那天是不是丢过分」就查不到了。
     *
     * @param dir 存档目录
     * @return 这次标掉了几个文件；没有未恢复的返回 0
     */
    public static int ackAll(File dir) {
        if (dir == null) {
            return 0;
        }
        synchronized (LOCK) {
            List<String> lines = readLines(dir);
            Map<String, Entry> outstanding = outstandingByFile(lines);
            for (Map.Entry<String, Entry> e : outstanding.entrySet()) {
                lines.add(now() + "|" + STATE_OK + "|" + e.getKey());
            }
            if (!outstanding.isEmpty()) {
                trim(lines);
                writeLines(dir, lines);
            }
            return outstanding.size();
        }
    }

    /**
     * 读全部历史记录，旧的在前面（客服回查用，包含已恢复的）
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
     * 现在还没恢复的写入失败（设置页据此提示，BUG-060）。
     *
     * <p>只取每份存档「最后一行是 FAIL」的那些：成功写过一次就不再报，
     * 之后的 OK 行也不会上来冒充失败。
     *
     * @param dir 存档目录
     * @return 未恢复的失败行（原样的日志行），旧的在前面
     */
    public static List<String> outstandingFailures(File dir) {
        List<String> out = new ArrayList<>();
        if (dir == null) {
            return out;
        }
        synchronized (LOCK) {
            List<String> lines = readLines(dir);
            for (Entry e : outstandingByFile(lines).values()) {
                out.add(e.line);
            }
        }
        return out;
    }

    /**
     * 最近一次「仍未恢复」的写入失败的时间
     *
     * @param dir 存档目录
     * @return 「yyyy-MM-dd HH:mm:ss」；没有未恢复的返回空串
     */
    public static String lastTime(File dir) {
        Entry e = lastOutstanding(dir);
        return e == null ? "" : e.time;
    }

    /**
     * 最近一次「仍未恢复」的写入失败的原因（含文件名）
     *
     * @param dir 存档目录
     * @return 没有未恢复的返回空串
     */
    public static String lastReason(File dir) {
        Entry e = lastOutstanding(dir);
        return e == null ? "" : e.body;
    }

    /**
     * 有没有「仍未恢复」的写入失败
     *
     * @param dir 存档目录
     * @return 有就是 true
     */
    public static boolean hasFailure(File dir) {
        return lastOutstanding(dir) != null;
    }

    private static Entry lastOutstanding(File dir) {
        if (dir == null) {
            return null;
        }
        synchronized (LOCK) {
            Entry last = null;
            for (Entry e : outstandingByFile(readLines(dir)).values()) {
                if (last == null || e.time.compareTo(last.time) >= 0) {
                    last = e;
                }
            }
            return last;
        }
    }

    /**
     * 每个文件最后一行是失败的那些（调用方已持锁）
     */
    private static Map<String, Entry> outstandingByFile(List<String> lines) {
        Map<String, Entry> byFile = new LinkedHashMap<>();
        for (String line : lines) {
            Entry e = parse(line);
            byFile.put(e.key, e);
        }
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> e : byFile.entrySet()) {
            if (e.getValue().fail) {
                out.put(e.getKey(), e.getValue());
            }
        }
        return out;
    }

    private static Entry lastEntryFor(List<String> lines, String name) {
        Entry last = null;
        for (String line : lines) {
            Entry e = parse(line);
            if (e.key.equals(name)) {
                last = e;
            }
        }
        return last;
    }

    private static void markHealthyLocked(File dir, String name) {
        try {
            List<String> lines = readLines(dir);
            Entry last = lastEntryFor(lines, name);
            if (last == null || !last.fail) {
                // 没有未恢复的失败：不写 OK 行，免得每局存一次盘就在日志里堆一行噪声
                return;
            }
            lines.add(now() + "|" + STATE_OK + "|" + name);
            trim(lines);
            writeLines(dir, lines);
        } catch (Exception e) {
            // 同 noteFailure：恢复记录写不进去也不能影响主流程
        }
    }

    private static void trim(List<String> lines) {
        while (lines.size() > KEEP) {
            lines.remove(0);
        }
    }

    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }

    /**
     * 拆一行记录：{@code 时间|FAIL|文件名 原因} / {@code 时间|OK|文件名}。
     *
     * <p>老格式只有两段（{@code 时间|文件名 原因}），按失败读——那时候能写进来的只有失败。
     */
    private static Entry parse(String line) {
        int a = line.indexOf('|');
        if (a < 0) {
            return new Entry("", true, line.trim(), line, keyOf(line.trim()));
        }
        String time = line.substring(0, a).trim();
        String rest = line.substring(a + 1);
        int b = rest.indexOf('|');
        if (b > 0) {
            String state = rest.substring(0, b).trim();
            if (STATE_FAIL.equalsIgnoreCase(state) || STATE_OK.equalsIgnoreCase(state)) {
                String body = rest.substring(b + 1).trim();
                return new Entry(time, STATE_FAIL.equalsIgnoreCase(state), body, line, keyOf(body));
            }
        }
        String body = rest.trim();
        return new Entry(time, true, body, line, keyOf(body));
    }

    /**
     * 从「文件名 原因」里取文件名：第一个空格之前那段
     */
    private static String keyOf(String body) {
        int cut = body.indexOf(' ');
        return cut > 0 ? body.substring(0, cut) : body;
    }

    /**
     * 一条记录的解析结果
     */
    private static final class Entry {
        final String time;
        final boolean fail;
        final String body;
        final String line;
        final String key;

        Entry(String time, boolean fail, String body, String line, String key) {
            this.time = time;
            this.fail = fail;
            this.body = body;
            this.line = line;
            this.key = key;
        }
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
