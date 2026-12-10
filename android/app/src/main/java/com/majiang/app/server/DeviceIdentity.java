package com.majiang.app.server;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/**
 * 本机设备身份：一台机器一个不可变 token。
 *
 * <p>为什么需要它：
 * <ul>
 *   <li>以前 {@code Room.addHuman} 每次加入都用 {@code UUID.randomUUID()} 现生成 token，
 *       同一台手机退出再进就变成另一个身份，掉线重连、房主认人都会乱；</li>
 *   <li>现在改成「设备 token」：第一次启动时用 <b>本机 WiFi IP + 毫秒时间戳 + 随机后缀</b>
 *       拼出一个唯一串，写进 {@code filesDir/device-id.json}，
 *       之后无论重启 App、升级版本、IP 变化，读到的永远是同一个 token，<b>绝不重算</b>。</li>
 * </ul>
 *
 * <p>为什么放在 filesDir：
 * <ul>
 *   <li>filesDir 属于用户数据，升级覆盖安装天然保留；</li>
 *   <li>{@code data_extraction_rules.xml} 已把 filesDir 全量纳入云备份，卸载重装也能恢复；</li>
 *   <li>和积分账本 scores.json、玩家档案 local-profile.json 放在一起，备份/迁移不遗漏。</li>
 * </ul>
 *
 * <p>生成规则（22 位左右，纯十六进制 / 36 进制，方便日志里辨认）：
 * <pre>
 *   IP 四段各转 2 位十六进制（8 位） + 时间戳 36 进制（约 8 位） + 6 位随机十六进制
 *   例：192.168.1.53 → c0a80135 + m2k9x1ab + 4f7c2d  =  c0a80135m2k9x1ab4f7c2d
 * </pre>
 * 同 WiFi 下两台设备 DHCP 分配的 IP 不同，即便极端同 IP，时间戳也不会相同，
 * 因此跨设备不会重复。
 *
 * @author PC
 */
public final class DeviceIdentity {

    private static final String TAG = "DeviceIdentity";
    /**
     * 设备身份存档文件名（放在 filesDir 下，和积分、档案同一层）
     */
    private static final String FILE_NAME = "device-id.json";

    /**
     * 进程内单例：一台设备只有一份身份
     */
    private static volatile DeviceIdentity instance;

    private final String deviceToken;
    private final String ip;
    private final long createdAt;
    private final File file;

    /**
     * 私有构造：优先读存档，读不到才生成新 token 并写盘。
     *
     * <p>注意：只要存档里已有 token，就原样使用，<b>不会因为 IP 或时间变化而重算</b>。
     * 这是「不能修改」的关键 —— 生成一次，终身不变。
     */
    private DeviceIdentity(Context ctx) {
        this.file = new File(ctx.getFilesDir(), FILE_NAME);
        String token = null;
        String savedIp = null;
        long savedAt = 0L;

        if (file.exists()) {
            try {
                String text = readAll(file);
                @SuppressWarnings("unchecked")
                Map<String, Object> map = new Gson().fromJson(text, Map.class);
                if (map != null) {
                    Object tokenValue = map.get("deviceToken");
                    if (tokenValue != null) {
                        String tokenText = String.valueOf(tokenValue).trim();
                        if (!tokenText.isEmpty()) {
                            token = tokenText;
                        }
                    }
                    Object ipValue = map.get("ip");
                    if (ipValue != null) {
                        savedIp = String.valueOf(ipValue);
                    }
                    Object createdValue = map.get("createdAt");
                    if (createdValue instanceof Number) {
                        savedAt = ((Number) createdValue).longValue();
                    }
                }
            } catch (Throwable throwable) {
                Log.w(TAG, "读取设备身份存档失败，将重新生成", throwable);
            }
        }

        if (token == null) {
            // 首次启动：用当前 WiFi IP + 时间戳 + 随机后缀生成唯一 token
            String lanIp = LanDiscovery.getLanIp();
            if (lanIp == null || lanIp.trim().isEmpty() || "127.0.0.1".equals(lanIp)) {
                lanIp = "0.0.0.0";
            }
            long now = System.currentTimeMillis();
            token = buildToken(lanIp, now);
            savedIp = lanIp;
            savedAt = now;
            persist(token, lanIp, now);
            Log.i(TAG, "首次生成设备身份: " + token + " (ip=" + lanIp + ")");
        } else {
            Log.i(TAG, "复用已有设备身份: " + token);
        }

        this.deviceToken = token;
        this.ip = savedIp == null ? "" : savedIp;
        this.createdAt = savedAt;
    }

    /**
     * 取本机设备身份（首次调用会生成并落盘）。
     *
     * @param ctx 任意 Context，内部会转成 applicationContext
     * @return 设备身份单例
     */
    public static DeviceIdentity get(Context ctx) {
        if (instance == null) {
            synchronized (DeviceIdentity.class) {
                if (instance == null) {
                    instance = new DeviceIdentity(ctx.getApplicationContext());
                }
            }
        }
        return instance;
    }

    /**
     * 拼 token：IP 展开成 8 位十六进制 + 时间戳 36 进制 + 6 位随机十六进制。
     *
     * @param ip 本机 IP（形如 192.168.1.53）
     * @param ts 毫秒时间戳
     * @return 唯一 token
     */
    private static String buildToken(String ip, long ts) {
        StringBuilder sb = new StringBuilder(24);
        String[] parts = ip == null ? new String[0] : ip.split("\\.");
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            int count = 0;
            if (seatIndex < parts.length) {
                try {
                    count = Integer.parseInt(parts[seatIndex].trim());
                } catch (NumberFormatException ignored) {
                    count = 0;
                }
            }
            sb.append(String.format("%02x", count & 0xFF));
        }
        sb.append(Long.toString(ts, 36));
        Random random = new Random();
        for (int index = 0; index < 6; index++) {
            sb.append(Character.forDigit(random.nextInt(16), 16));
        }
        return sb.toString();
    }

    /**
     * 简单读全文（存档很小，一次读完即可）
     */
    private static String readAll(File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (FileInputStream fis = new FileInputStream(file);
             BufferedReader bufferedreader = new BufferedReader(new InputStreamReader(fis, StandardCharsets.UTF_8))) {
            String line;
            while ((line = bufferedreader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    /**
     * 设备 token：全局唯一、不可变
     */
    public String token() {
        return deviceToken;
    }

    /**
     * 首次生成时记录的 IP（仅用于排查，不代表当前 IP）
     */
    public String originIp() {
        return ip;
    }

    /**
     * 首次生成时间（毫秒时间戳）
     */
    public long createdAt() {
        return createdAt;
    }

    /**
     * 给 NativeBridge / 管理接口用的完整信息
     */
    public Map<String, Object> toMap() {
        Map<String, Object> currentMap = new LinkedHashMap<>();
        currentMap.put("deviceToken", deviceToken);
        currentMap.put("ip", ip);
        currentMap.put("createdAt", createdAt);
        return currentMap;
    }

    /**
     * 把身份写进 filesDir/device-id.json（只在首次生成时调用一次）
     */
    private void persist(String token, String ip, long createdAt) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("deviceToken", token);
        map.put("ip", ip);
        map.put("createdAt", createdAt);
        map.put("version", 1);
        String json = new Gson().toJson(map);
        try (FileOutputStream fos = new FileOutputStream(file);
             OutputStreamWriter outputstreamwriter = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
            outputstreamwriter.write(json);
            outputstreamwriter.flush();
            Log.i(TAG, "设备身份已落盘: " + file.getAbsolutePath());
        } catch (Exception exception) {
            // 写盘失败也不影响本次运行，下次启动会再试；但不能把 token 丢了
            Log.e(TAG, "设备身份写盘失败", exception);
        }
    }
}
