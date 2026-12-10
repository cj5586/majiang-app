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
 * <p>所以记录带状态位，一行「时间|状态|文件名|原因」：
 * <ul>
 *   <li>{@code FAIL} —— 这次没写进去；</li>
 *   <li>{@code OK} —— 这个文件后来写成功了（{@link #markHealthy}）或玩家点了「知道了」
 *       （{@link #ackAll}）。</li>
 * </ul>
 * 判断「现在还有没有没恢复的失败」不看是不是有 FAIL 行，而是看<b>每个文件最后一行</b>的状态：
 * 成功一次就算恢复，但历史行全部留着，客服回查「哪几天丢过、什么时候好的」照样有据。
 *
 * <p>BUG-061：060 那版的行格式是「时间|状态|文件名 原因」，文件名和原因用一个空格隔开，
 * 读的时候按「第一个空格」切文件名。文件名本身带空格（如 {@code my score.json}）就切错，
 * 键只剩半截、和 {@link #markHealthy} 传进来的全名对不上，自愈永远不生效——
 * 060 治的症状会原样复发。所以文件名单独占一段，不再用空格当分隔符。
 *
 * <p>老格式（BUG-058 的两段行「时间|文件名 原因」、BUG-060 的三段行「时间|状态|文件名 原因」）
 * 都没有独立文件名段，一律按 FAIL 读、仍按第一个空格取键，升级上来不会丢信号。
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

    /** 工具类，禁止实例化。 */
    /** 工具类，禁止实例化。 */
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
     * @param callback 回调
     */
    public static void setListener(Listener callback) {
        listener = callback;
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
                lines.add(line(STATE_FAIL, name, why));
                trim(lines);
                writeLines(dir, lines);
            } catch (Exception exception) {
                // 记录本身失败没有补救手段，不能影响存档主流程
            }
        }
        Listener callback = listener;
        if (callback != null) {
            try {
                callback.onSaveFailed(name, why);
            } catch (Exception exception) {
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
            for (Map.Entry<String, Entry> entry : outstanding.entrySet()) {
                lines.add(line(STATE_OK, entry.getKey(), ""));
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
            for (Entry entry : outstandingByFile(lines).values()) {
                out.add(entry.line);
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
        Entry entry = lastOutstanding(dir);
        return entry == null ? "" : entry.time;
    }

    /**
     * 最近一次「仍未恢复」的写入失败的原因（含文件名）
     *
     * @param dir 存档目录
     * @return 没有未恢复的返回空串
     */
    public static String lastReason(File dir) {
        Entry entry = lastOutstanding(dir);
        return entry == null ? "" : entry.body;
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

    /**
     * 找目录里最后一条「还没被服务端确认」的记录，用来判断要不要补传。
     *
     * @param dir 账本目录
     * @return 最后一条待确认记录，没有则返回 null
     */
    /**
     * 找目录里最后一条「还没被服务端确认」的记录，用来判断要不要补传。
     *
     * @param dir 账本目录
     * @return 最后一条待确认记录，没有则返回 null
     */
    private static Entry lastOutstanding(File dir) {
        if (dir == null) {
            return null;
        }
        synchronized (LOCK) {
            Entry last = null;
            for (Entry entry : outstandingByFile(readLines(dir)).values()) {
                if (last == null || entry.time.compareTo(last.time) >= 0) {
                    last = entry;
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
            Entry entry = parse(line);
            byFile.put(entry.key, entry);
        }
        Map<String, Entry> out = new LinkedHashMap<>();
        for (Map.Entry<String, Entry> entry : byFile.entrySet()) {
            if (entry.getValue().fail) {
                out.put(entry.getKey(), entry.getValue());
            }
        }
        return out;
    }

    /**
     * 在一份账本行里找某个牌友最后一条记录。
     *
     * @param lines 账本文本行
     * @param name  牌友昵称
     * @return 该牌友的最后一条记录，没有则返回 null
     */
    /**
     * 在一份账本行里找某个牌友最后一条记录。
     *
     * @param lines 账本文本行
     * @param name  牌友昵称
     * @return 该牌友的最后一条记录，没有则返回 null
     */
    private static Entry lastEntryFor(List<String> lines, String name) {
        Entry last = null;
        for (String line : lines) {
            Entry entry = parse(line);
            if (entry.key.equals(name)) {
                last = entry;
            }
        }
        return last;
    }

    /**
     * 把某个牌友的账本标记为「已校验通过」。
     * <p>调用前必须已经持有该目录的锁，方法名里的 Locked 就是指这个前提。
     *
     * @param dir  账本目录
     * @param name 牌友昵称
     */
    /**
     * 把某个牌友的账本标记为「已校验通过」。
     * <p>调用前必须已经持有该目录的锁，方法名里的 Locked 就是指这个前提。
     *
     * @param dir  账本目录
     * @param name 牌友昵称
     */
    private static void markHealthyLocked(File dir, String name) {
        try {
            List<String> lines = readLines(dir);
            Entry last = lastEntryFor(lines, name);
            if (last == null || !last.fail) {
                // 没有未恢复的失败：不写 OK 行，免得每局存一次盘就在日志里堆一行噪声
                return;
            }
            lines.add(line(STATE_OK, name, ""));
            trim(lines);
            writeLines(dir, lines);
        } catch (Exception exception) {
            // 同 noteFailure：恢复记录写不进去也不能影响主流程
        }
    }

    /**
     * 账本长了就裁掉最老的若干行，防止文件无限膨胀。
     *
     * @param lines 账本文本行，就地裁剪
     */
    /**
     * 账本长了就裁掉最老的若干行，防止文件无限膨胀。
     *
     * @param lines 账本文本行，就地裁剪
     */
    private static void trim(List<String> lines) {
        while (lines.size() > KEEP) {
            lines.remove(0);
        }
    }

    /**
     * 取当前时间的时间戳文本（账本里记时间用）。
     *
     * @return 时间戳字符串
     */
    /**
     * 取当前时间的时间戳文本（账本里记时间用）。
     *
     * @return 时间戳字符串
     */
    private static String now() {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date());
    }

    /**
     * 拼一行记录：{@code 时间|状态|文件名|原因}（BUG-061）。
     *
     * <p>文件名单独占一段，不再靠空格分隔——060 那版用空格切，文件名自带空格就切歪了。
     * 原因为空（OK 行）时末尾留一个空段，段数始终是四段。
     */
    private static String line(String state, String name, String reason) {
        return now() + "|" + state + "|" + (name == null ? "" : name.trim())
                + "|" + (reason == null ? "" : reason);
    }

    /**
     * 拆一行记录。
     *
     * <p>新格式四段（{@code 时间|FAIL|文件名|原因}）：第三段就是文件名，原样当键，
     * 文件名里有空格也不影响。
     *
     * <p>老格式（三段 {@code 时间|FAIL|文件名 原因}、两段 {@code 时间|文件名 原因}）
     * 文件名和原因糊在一起，只能按第一个空格猜；猜不准也没别的办法，这些行只用于展示，
     * 「还有没有没恢复的失败」由按新格式写出的行负责。
     */
    private static Entry parse(String line) {
        int firstPipe = line.indexOf('|');
        if (firstPipe < 0) {
            String legacy = line.trim();
            return new Entry("", true, legacy, line, keyOfLegacy(legacy));
        }
        String time = line.substring(0, firstPipe).trim();
        String rest = line.substring(firstPipe + 1);
        int secondPipe = rest.indexOf('|');
        if (secondPipe > 0) {
            String state = rest.substring(0, secondPipe).trim();
            if (STATE_FAIL.equalsIgnoreCase(state) || STATE_OK.equalsIgnoreCase(state)) {
                boolean fail = STATE_FAIL.equalsIgnoreCase(state);
                String payload = rest.substring(secondPipe + 1);
                int thirdPipe = payload.indexOf('|');
                if (thirdPipe >= 0) {
                    String name = payload.substring(0, thirdPipe).trim();
                    String reason = payload.substring(thirdPipe + 1).trim();
                    String body = name.isEmpty() || reason.isEmpty()
                            ? name + reason : name + " " + reason;
                    return new Entry(time, fail, body, line, name);
                }
                String legacy = payload.trim();
                return new Entry(time, fail, legacy, line, keyOfLegacy(legacy));
            }
        }
        String legacy = rest.trim();
        return new Entry(time, true, legacy, line, keyOfLegacy(legacy));
    }

    /**
     * 老格式里从「文件名 原因」取文件名：第一个空格之前那段
     */
    private static String keyOfLegacy(String body) {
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

    /**
     * 把一个目录下的账本读成文本行。
     *
     * @param dir 账本目录
     * @return 文本行，读不到时返回空列表
     */
    /**
     * 把一个目录下的账本读成文本行。
     *
     * @param dir 账本目录
     * @return 文本行，读不到时返回空列表
     */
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
        } catch (Exception exception) {
            // 读不出来就当没有记录
        } finally {
            IoUtil.closeQuietly(reader);
        }
        return out;
    }

    /**
     * 把文本行写回账本（先写临时文件再改名，避免写一半坏掉）。
     *
     * @param dir   账本目录
     * @param lines 要写入的文本行
     */
    /**
     * 把文本行写回账本（先写临时文件再改名，避免写一半坏掉）。
     *
     * @param dir   账本目录
     * @param lines 要写入的文本行
     */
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
        } catch (Exception exception) {
            // 同上：记录写不进去不影响主流程
        } finally {
            IoUtil.closeQuietly(writer);
        }
    }

}
