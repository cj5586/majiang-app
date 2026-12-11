package com.majiang.app.server.api;

import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.majiang.app.security.RunLog;
import com.majiang.app.server.DeviceIdentity;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * 本机存档口：设置 / 皮肤 / 战绩，以及自动备份状态和日志导出。
 *
 * <p>这几份东西以前都长在 {@code ApiRouter} 里，跟建房、出牌、支付挤在一个类，
 * 想改一个存档字段得先在一万行里找到位置。现在按「一域一类」拆开：
 * 文件怎么存归 {@link LocalStore}，存档里放什么归这里，路由只负责按路径转进来。
 *
 * <p>战绩文件按设备 token 分：一台机一份，换机码迁入或同机换账号都不会互相覆盖；
 * 老版本的全机单文件在首次访问时按 token 搬一次，老文件不删（回退还能读）。
 *
 * @author PC
 */
public final class LocalArchive {

    private static final String TAG = "LocalArchive";

    /** 本机存档统一用 JSON 后缀 */
    public static final String JSON_SUFFIX = ".json";

    /** 老版本（全机一份、不分玩家）的战绩文件名，只在首次搬迁时读一次 */
    private static final String LEGACY_HISTORY_FILE = "local-history.json";

    /** 老版本（全机一份）的战绩累计文件名，同上 */
    private static final String LEGACY_HISTORY_TOTALS_FILE = "local-history-totals.json";

    private final Context context;

    /** 存档序列化器：同样不要序列化 null，跟响应体保持一致 */
    private final Gson gson = new GsonBuilder().serializeNulls().create();

    /** 本机设备身份：战绩、档案这些文件按它的 token 分 */
    private final DeviceIdentity deviceIdentity;

    public LocalArchive(Context context, DeviceIdentity deviceIdentity) {
        this.context = context.getApplicationContext();
        this.deviceIdentity = deviceIdentity;
    }

    /**
     * 读本机设置（设置页下拉时用）。
     *
     * @return 设置内容；文件坏了返回兜底值
     */
    public ApiResult loadSettings() {
        return ApiResponses.json(gson, ApiResponses.ok(LocalStore.readJson(settingsFile())));
    }

    /**
     * 存本机设置。
     *
     * @param body 设置 JSON
     * @return 保存结果
     */
    public ApiResult saveSettings(String body) {
        return saveDocument(settingsFile(), body, "设置");
    }

    /**
     * 读本机皮肤选择。
     *
     * @return 皮肤选择
     */
    public ApiResult loadSkins() {
        return ApiResponses.json(gson, ApiResponses.ok(LocalStore.readJson(skinsFile())));
    }

    /**
     * 存本机皮肤选择。
     *
     * @param body 皮肤 JSON
     * @return 保存结果
     */
    public ApiResult saveSkins(String body) {
        return saveDocument(skinsFile(), body, "皮肤");
    }

    /**
     * 读本机战绩列表（最近若干局）。
     *
     * @return 战绩列表
     */
    public ApiResult loadHistory() {
        // 战绩是个数组，按对象读会丢掉顺序，这里直接读原文转数组返回
        return ApiResponses.json(gson, ApiResponses.ok(LocalStore.readArray(historyFile())));
    }

    /**
     * 存战绩（整份覆盖），顺带累计总局数与胜局数。
     *
     * @param body 战绩列表 JSON
     * @return 保存结果
     */
    public ApiResult saveHistory(String body) {
        ApiResult saved = saveDocument(historyFile(), body, "战绩");
        try {
            tallyHistory(LocalStore.readArray(historyFile()));
        } catch (Exception exception) {
            Log.w(TAG, "战绩累计更新失败", exception);
        }
        return saved;
    }

    /**
     * 战绩汇总：累计总局 / 累计胜场 + 最近一窗的局数与胜场。
     *
     * @return {@code {played, wins, recentPlayed, recentWins}}
     */
    public ApiResult historySummary() {
        Map<String, Object> totals = LocalStore.readJson(historyTotalsFile());
        List<Object> recent = LocalStore.readArray(historyFile());
        int recentPlayed = recent.size();
        int recentWins = countWinRecords(recent);
        int played = intOf(totals.get("played"));
        int wins = intOf(totals.get("wins"));
        if (!totals.containsKey("played")) {
            // 头一次升级上来：以现有战绩条数为起点，历史更早的局数已经无从得知，
            // 从这里往后只增不减
            played = recentPlayed;
            wins = recentWins;
            totals.put("played", played);
            totals.put("wins", wins);
            totals.put("lastSig", topSig(recent));
            writeTotals(totals);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("played", played);
        data.put("wins", wins);
        data.put("recentPlayed", recentPlayed);
        data.put("recentWins", recentWins);
        return ApiResponses.json(gson, ApiResponses.ok(data));
    }

    /**
     * 自动备份状态（O-22）：设置页那一行小字照这个显示，顺带把「刚恢复过」的话带出去。
     *
     * @return {@code {settings, skins, history, restored?}}
     */
    public ApiResult backupStatus() {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("settings", backupInfo(settingsFile()));
        data.put("skins", backupInfo(skinsFile()));
        data.put("history", backupInfo(historyFile()));
        String note = LocalStore.takeRestoreNote();
        if (note != null) {
            data.put("restored", note);
        }
        return ApiResponses.json(gson, ApiResponses.ok(data));
    }

    /**
     * 导出运行日志（O-29，爸爸要「文件」）：优先落到系统的「下载/麻将App」，
     * 落不进去（个别 ROM 关了 MediaStore 写入）退回应用私有目录，把路径一起返回。
     *
     * @return {@code {name, where, lines}}
     */
    public ApiResult exportRunLog() {
        String version = "";
        try {
            version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            version = "";
        }
        String text = RunLog.dump(version,
                Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE);
        String name = "麻将App日志-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".txt";
        String where = "";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                values.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                values.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/麻将App");
                Uri uri = context.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                if (uri != null) {
                    try (OutputStream output = context.getContentResolver().openOutputStream(uri)) {
                        if (output != null) {
                            output.write(text.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                    where = "下载/麻将App/" + name;
                }
            }
        } catch (Exception exception) {
            RunLog.warn("log", "导出到下载目录失败，改存应用私有目录", exception);
        }
        if (where.isEmpty()) {
            try {
                File file = new File(context.getFilesDir(), "logs/" + name);
                LocalStore.writeTextFile(file, text);
                where = file.getAbsolutePath();
            } catch (Exception exception) {
                return ApiResponses.json(gson, ApiResponses.fail("日志导出失败：" + exception.getMessage()));
            }
        }
        RunLog.info("log", "日志已导出 " + where);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("where", where);
        data.put("lines", text.split("\n").length);
        return ApiResponses.json(gson, ApiResponses.ok(data));
    }

    /**
     * 覆盖写一份本机存档。
     *
     * <p>写之前先让 {@link LocalStore} 把上一版好的挪进 {@code .bak}；
     * 半截 JSON 一律不写，否则下次启动读不出来，等于把玩家的东西清空。
     *
     * @param file  存档文件
     * @param body  前端提交的 JSON 原文
     * @param label 报错时用的名字，比如「设置」
     * @return 接口结果
     */
    public ApiResult saveDocument(File file, String body, String label) {
        if (body == null || body.trim().isEmpty()) {
            return ApiResponses.json(gson, ApiResponses.fail("没有收到" + label + "内容"));
        }
        if (!LocalStore.parsesJson(body)) {
            return ApiResponses.json(gson, ApiResponses.fail(label + "内容格式不对，这次没保存"));
        }
        try {
            LocalStore.backupBeforeWrite(file);
            LocalStore.writeTextFile(file, body);
        } catch (Exception exception) {
            Log.w(TAG, "本机存档写入失败：" + file.getName(), exception);
            RunLog.exception("archive", label + "写入失败 " + file.getName(), exception);
            return ApiResponses.json(gson, ApiResponses.fail(label + "保存失败：" + exception.getMessage()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        return ApiResponses.json(gson, result);
    }

    /**
     * 设置另外存一份文件。
     *
     * <p>WebView 里的 localStorage 是按 origin 分的：本机服务首选 8888，
     * 被占用时会顺延到 8889，origin 一变 localStorage 就读不到了，
     * 玩家会觉得「设好的 30 秒启动后又变回 15 秒」。存文件跟端口无关。
     *
     * @return 设置存档文件
     */
    private File settingsFile() {
        return new File(context.getFilesDir(), "local-settings.json");
    }

    /**
     * 皮肤存档：主题、桌面、牌面，一样存文件，跟端口无关。
     *
     * @return 皮肤存档文件
     */
    private File skinsFile() {
        return new File(context.getFilesDir(), "local-skins.json");
    }

    /**
     * 最近战绩存档：打完的牌局记一份文件，跟端口无关。
     *
     * <p>按本机设备 token 分文件（OO-22，2026-12-10）：以前全机共用
     * {@code local-history.json}，换机码迁入别人的战绩、或一台机上先后两个账号，
     * 战绩会互相覆盖。现在一人一份，老文件在首次访问时搬给本机 token，玩家无感。
     *
     * @return 本机玩家的战绩文件
     */
    private File historyFile() {
        return perDeviceFile(LEGACY_HISTORY_FILE);
    }

    /**
     * 累计战绩计数（BUG-080）：总局 / 胜场单独记一份，不受「只留最近 50 条」影响。
     *
     * <p>以前玩家卡拿战绩列表的条数当总局，而列表固定只留 50 条，
     * 打满 50 局以后数字就不动了；胜率其实只是「最近 ≤50 局」。
     *
     * @return 累计计数文件
     */
    private File historyTotalsFile() {
        return perDeviceFile(LEGACY_HISTORY_TOTALS_FILE);
    }

    /**
     * 按本机设备 token 拼出一个数据文件，顺手把老版本的全机单文件搬过来一次。
     *
     * <p>搬的时候不删老文件：万一回退到老版本，老数据还在原处能读。
     *
     * @param legacyFileName 老版本文件名，如 {@code local-history.json}
     * @return 归本机 token 的那个文件
     */
    private File perDeviceFile(String legacyFileName) {
        String baseName = legacyFileName.endsWith(JSON_SUFFIX)
                ? legacyFileName.substring(0, legacyFileName.length() - JSON_SUFFIX.length())
                : legacyFileName;
        File deviceFile = new File(context.getFilesDir(), baseName + "-" + deviceFileTag() + JSON_SUFFIX);
        if (!deviceFile.exists()) {
            String legacyText = LocalStore.readTextFile(new File(context.getFilesDir(), legacyFileName));
            if (legacyText != null) {
                try {
                    LocalStore.writeTextFile(deviceFile, legacyText);
                } catch (IOException exception) {
                    Log.w(TAG, "老数据按 token 搬迁失败：" + legacyFileName, exception);
                }
            }
        }
        return deviceFile;
    }

    /**
     * 文件名里能用的设备标识：token 里的分隔符一律去掉，只留字母和数字。
     *
     * @return 文件名片段；拿不到 token 时用 {@code nodevice}
     */
    private String deviceFileTag() {
        String token = deviceIdentity.token();
        String tag = token == null ? "" : token.replaceAll("[^A-Za-z0-9]", "");
        return tag.isEmpty() ? "nodevice" : tag;
    }

    /**
     * 保存战绩时顺带累计（BUG-080）：只在新的一条记录（sig 变了）时加一，
     * 轮询重画、重复保存都不会重复计数。
     *
     * @param list 刚存进去的战绩列表
     */
    private void tallyHistory(List<Object> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Map<String, Object> totals = LocalStore.readJson(historyTotalsFile());
        String sig = topSig(list);
        String last = totals.get("lastSig") == null ? "" : String.valueOf(totals.get("lastSig"));
        if (!totals.containsKey("played")) {
            // 没有累计文件：这一份列表就是起点，一条都不重复加
            int recentWins = countWinRecords(list);
            totals.put("played", list.size());
            totals.put("wins", recentWins);
            totals.put("lastSig", sig);
            writeTotals(totals);
            return;
        }
        if (sig.isEmpty() || sig.equals(last)) {
            return;
        }
        totals.put("played", intOf(totals.get("played")) + 1);
        totals.put("wins", intOf(totals.get("wins")) + (isWinRecord(list.get(0)) ? 1 : 0));
        totals.put("lastSig", sig);
        writeTotals(totals);
    }

    /**
     * 把战绩累计写回磁盘，写失败只记日志不打断页面。
     *
     * @param totals 累计数据（played / wins / lastSig）
     */
    private void writeTotals(Map<String, Object> totals) {
        // 汇总坏了不影响打牌，写完就算了；失败只记日志
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(historyTotalsFile()),
                StandardCharsets.UTF_8)) {
            writer.write(gson.toJson(totals));
        } catch (IOException iOException) {
            Log.w(TAG, "战绩汇总写盘失败", iOException);
        }
    }

    /**
     * 数一份战绩列表里有几条是赢的。
     *
     * @param records 战绩记录列表，可为空
     * @return 赢的条数
     */
    private static int countWinRecords(List<Object> records) {
        if (records == null || records.isEmpty()) {
            return 0;
        }
        int winCount = 0;
        for (Object record : records) {
            if (isWinRecord(record)) {
                winCount++;
            }
        }
        return winCount;
    }

    /**
     * 把 JSON 里读出来的数字转成 int，认不出就当 0。
     *
     * @param rawValue 原始值，可能是 Integer / Long / Double 或 null
     * @return 转出来的整数
     */
    private static int intOf(Object rawValue) {
        return rawValue instanceof Number ? ((Number) rawValue).intValue() : 0;
    }

    /**
     * 取战绩列表第一条的指纹，用来判断「有没有新的一局」。
     *
     * @param list 战绩列表
     * @return 指纹串；空列表返回空串
     */
    private static String topSig(List<Object> list) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        Object top = list.get(0);
        if (top instanceof Map) {
            Object sig = ((Map<?, ?>) top).get("sig");
            return sig == null ? "" : String.valueOf(sig);
        }
        return "";
    }

    /**
     * 一条战绩算不算「我赢了」：优先看 winners 里有没有我；老记录没有 winners
     * 就退回「本手进分为正」（BUG-080：以前一律按输，把胜率压低）。
     *
     * @param record 一条战绩
     * @return 算赢返回 true
     */
    private static boolean isWinRecord(Object record) {
        if (!(record instanceof Map)) {
            return false;
        }
        Map<?, ?> map = (Map<?, ?>) record;
        Object mySeat = map.get("mySeat");
        Object winners = map.get("winners");
        if (winners instanceof List) {
            for (Object winner : (List<?>) winners) {
                if (winner instanceof Map
                        && Objects.equals(((Map<?, ?>) winner).get("seat"), mySeat)) {
                    return true;
                }
            }
        }
        Object delta = map.get("myDelta");
        return delta instanceof Number && ((Number) delta).intValue() > 0;
    }

    /**
     * 一份文件的自动备份状态（主文件 / .bak 各自的最后修改时间）。
     *
     * @param file 主文件
     * @return {@code {main, bak, bytes}}
     */
    private Map<String, Object> backupInfo(File file) {
        Map<String, Object> data = new LinkedHashMap<>();
        File bak = LocalStore.bakFile(file);
        data.put("main", file != null && file.isFile() ? LocalStore.formatTime(file.lastModified()) : "");
        data.put("bak", bak != null && bak.isFile() ? LocalStore.formatTime(bak.lastModified()) : "");
        data.put("bytes", file != null && file.isFile() ? file.length() : 0L);
        return data;
    }
}
