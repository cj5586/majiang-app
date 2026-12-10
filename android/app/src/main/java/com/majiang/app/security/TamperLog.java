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
 * 数据异常记录：谁动过存档，就在这里留一条，设置页能看见。
 *
 * <p>为什么单独记一份：存档被改之后我们只能回滚到上一次合法值，
 * 玩家看到的是「分莫名其妙退回去了」。没有这条记录，客服根本没法判断
 * 是玩家自己作弊、手机搬家，还是我们写坏了。
 *
 * <p>只留最近 {@link #KEEP} 条，一行一条「时间|原因」。这个类不依赖 Android，
 * 可以直接在 JVM 单测里跑。
 *
 * @author PC
 */
public final class TamperLog {

    /**
     * 最多留多少条：再多也没人看，只会把文件越写越大
     */
    public static final int KEEP = 20;
    /**
     * 记录文件名，跟存档一起放在应用私有目录
     */
    private static final String FILE_NAME = "security.log";
    /**
     * 追加要串行，不然两条记录会搅在一起
     */
    private static final Object LOCK = new Object();

    /** 工具类，禁止实例化。 */
    /** 工具类，禁止实例化。 */
    private TamperLog() {
    }

    /**
     * 记一条数据异常。
     *
     * <p>跟最后一条完全一样就不记了：校验是在每次读写前做的，同一个坏文件
     * 一次启动能被查出来好几遍，重复记会把有用的旧记录顶掉。
     *
     * @param dir    应用私有目录（存档所在目录）
     * @param reason 原因，例如「scores.json 内容校验失败」
     */
    public static void record(File dir, String reason) {
        if (dir == null || reason == null || reason.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            try {
                String time = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date());
                String line = time + "|" + reason;
                List<String> lines = readLines(dir);
                if (!lines.isEmpty() && lastPart(lines.get(lines.size() - 1)).equals(reason)) {
                    return;
                }
                lines.add(line);
                while (lines.size() > KEEP) {
                    lines.remove(0);
                }
                writeLines(dir, lines);
            } catch (Exception exception) {
                // 记录失败没有补救手段：宁可少一条记录，也不能影响存档正常读写
            }
        }
    }

    /**
     * 读最近的数据异常记录，旧的在前面、新的在最后。
     *
     * @param dir 应用私有目录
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
     * 最近一条异常的时间。
     *
     * @param dir 应用私有目录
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
     * 记录行「时间|原因」里取原因部分
     */
    private static String lastPart(String line) {
        int cut = line.indexOf('|');
        return cut >= 0 ? line.substring(cut + 1) : line;
    }

    /**
     * 把篡改告警日志读成文本行。
     *
     * @param dir 日志目录
     * @return 文本行，读不到时返回空列表
     */
    /**
     * 把篡改告警日志读成文本行。
     *
     * @param dir 日志目录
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
     * 把文本行写回篡改告警日志。
     *
     * @param dir   日志目录
     * @param lines 要写入的文本行
     */
    /**
     * 把文本行写回篡改告警日志。
     *
     * @param dir   日志目录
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
