package com.majiang.app.server.api;

import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.majiang.app.security.RunLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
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
import java.util.concurrent.atomic.AtomicReference;

/**
 * 本机存档的读写与自动备份。
 *
 * <p>设置、皮肤、战绩、档案这几份 JSON 都存在 {@code filesDir} 下，读写规则完全一样：
 * 先读主文件，主文件坏了退回 {@code .bak}，写之前把上一版好的挪进 {@code .bak}。
 * 这套规则原来长在 {@code ApiRouter} 里，谁读存档都得绕着走一遍，所以单独搬到这儿。
 *
 * <p>只做文件这一层，不碰业务：要包成 {@code {success, data, message}} 的响应体，
 * 由调用方自己用路由层的结果类包。
 *
 * @author PC
 */
public final class LocalStore {

    private static final String TAG = "LocalStore";

    /** 本机存档统一用 JSON 后缀 */
    public static final String JSON_SUFFIX = ".json";

    /** 备份后缀：主文件后面接这个，跟 SecureJsonFile 一个叫法 */
    private static final String BAK_SUFFIX = ".bak";

    /**
     * 存档用的 Gson：不要序列化 null，和 Spring 的 Jackson 默认行为保持一致。
     *
     * <p>单独 new 一份而不是从 ApiRouter 借：存档解析不该依赖路由实例的生死。
     */
    private static final Gson GSON = new GsonBuilder().serializeNulls().create();

    /**
     * 「刚从备份恢复过」的提示，等设置页来取。
     *
     * <p>用 {@link AtomicReference} 而不是普通字段：读存档发生在多个线程
     * （首屏、设置页、对局结算都会读），提示只能被消费一次，取完即清。
     */
    private static final AtomicReference<String> RESTORE_NOTE = new AtomicReference<>();

    private LocalStore() {
        // 纯工具类，不给实例化
    }

    /**
     * 读一份存档成数组。
     *
     * @param file 存档文件
     * @return 内容数组；文件不在或者读坏了就给空表
     */
    public static List<Object> readArray(File file) {
        List<Object> data = new ArrayList<>();
        String text = readOrRestore(file);
        if (text == null) {
            return data;
        }
        try {
            Object saved = GSON.fromJson(text, Object.class);
            if (saved instanceof List) {
                data.addAll((List<?>) saved);
            }
        } catch (Exception exception) {
            Log.w(TAG, "本机存档解析失败（数组）：" + file.getName(), exception);
        }
        return data;
    }

    /**
     * 读一份存档成对象。
     *
     * @param file 存档文件
     * @return 内容；文件不在或者读坏了就给空表，不能让首页因为一个坏文件打不开
     */
    public static Map<String, Object> readJson(File file) {
        Map<String, Object> data = new LinkedHashMap<>();
        String text = readOrRestore(file);
        if (text == null) {
            return data;
        }
        try {
            Map<?, ?> saved = GSON.fromJson(text, Map.class);
            if (saved != null) {
                for (Map.Entry<?, ?> entry : saved.entrySet()) {
                    data.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
        } catch (Exception exception) {
            Log.w(TAG, "本机存档解析失败（对象）：" + file.getName(), exception);
        }
        return data;
    }

    /**
     * 备份文件路径。
     *
     * @param file 主文件
     * @return 同目录下的 {@code 文件名.bak}；入参为 null 时返回 null
     */
    public static File bakFile(File file) {
        return file == null ? null : new File(file.getParentFile(), file.getName() + BAK_SUFFIX);
    }

    /**
     * 读主存档；主文件不在或被写坏了，自动退回 {@code .bak} 并把它写回主文件。
     *
     * <p>「自动」的意思是玩家什么都不用点：清缓存、写一半断电、升级迁移写坏，
     * 下次启动读到的就是备份里那份好的，同时在前端设置页留一句「已从自动备份恢复」。
     *
     * @param file 主存档
     * @return 可用的 JSON 原文；主备都读不出来返回 null
     */
    public static String readOrRestore(File file) {
        if (file == null) {
            return null;
        }
        String text = readTextFile(file);
        if (parsesJson(text)) {
            return text;
        }
        File bak = bakFile(file);
        String bakText = readTextFile(bak);
        if (!parsesJson(bakText)) {
            return null;
        }
        try {
            writeTextFile(file, bakText);
            RESTORE_NOTE.set(label(file) + "已从自动备份恢复（" + formatTime(bak.lastModified()) + "）");
            RunLog.warn("backup", "主存档不可用，已从备份恢复 " + file.getName());
        } catch (Exception exception) {
            RunLog.warn("backup", "从备份恢复失败 " + file.getName(), exception);
        }
        return bakText;
    }

    /**
     * 写之前把「上一版好的」挪进 {@code .bak}：坏内容不能顶掉备份里真正能用的那份。
     *
     * @param file 即将被写的主文件
     */
    public static void backupBeforeWrite(File file) {
        if (file == null || !file.isFile() || file.length() == 0) {
            return;
        }
        String old = readTextFile(file);
        if (!parsesJson(old)) {
            return;
        }
        try {
            writeTextFile(bakFile(file), old);
        } catch (Exception exception) {
            RunLog.warn("backup", "自动备份失败 " + file.getName(), exception);
        }
    }

    /**
     * 读一个文本文件（UTF-8）。
     *
     * @param file 文件
     * @return 内容；读不到返回 null
     */
    public static String readTextFile(File file) {
        if (file == null || !file.isFile() || file.length() == 0) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            int readBytes;
            while ((readBytes = in.read(buffer)) > 0) {
                out.write(buffer, 0, readBytes);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception exception) {
            return null;
        }
    }

    /**
     * 写文本文件（UTF-8，覆盖）。
     *
     * @param file 目标文件
     * @param text 内容
     * @throws IOException 写失败
     */
    public static void writeTextFile(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(text);
        }
    }

    /**
     * 判断一段文本是不是完整的 JSON 对象 / 数组，用来识别写了一半的存档。
     *
     * @param text 文本
     * @return 是完整 JSON 返回 true
     */
    public static boolean parsesJson(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        try {
            Object parsed = GSON.fromJson(text, Object.class);
            // Gson 在宽松模式下连裸字符串 / 数字都认（写了一半的 {"turnSeconds": 会读成 ""），
            // 存档只可能是对象或数组；别的一律当半截文件，交给 .bak 顶上
            return parsed instanceof Map || parsed instanceof List;
        } catch (Exception exception) {
            return false;
        }
    }

    /**
     * 把本地文件名翻成人话（设置 / 皮肤 / 战绩 …），备份列表里给用户看。
     *
     * @param file 文件
     * @return 中文标签；认不出返回文件名
     */
    public static String label(File file) {
        String fileName = file == null ? "" : file.getName();
        if (fileName.startsWith("local-settings")) {
            return "设置";
        }
        if (fileName.startsWith("local-skins")) {
            return "皮肤";
        }
        if (fileName.startsWith("local-history-totals")) {
            return "战绩总计";
        }
        if (fileName.startsWith("local-history")) {
            return "战绩";
        }
        if (fileName.startsWith("local-profile")) {
            return "档案";
        }
        return fileName;
    }

    /**
     * 时间戳格式化成「月-日 时:分」。
     *
     * @param milliseconds 毫秒时间戳
     * @return 展示用时间串
     */
    public static String formatTime(long milliseconds) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(milliseconds));
    }

    /**
     * 取走「刚从备份恢复过」的提示，取完即清。
     *
     * @return 提示文案；没恢复过返回 null
     */
    public static String takeRestoreNote() {
        return RESTORE_NOTE.getAndSet(null);
    }
}
