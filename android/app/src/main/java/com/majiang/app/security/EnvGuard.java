package com.majiang.app.security;

import android.content.Context;
import android.os.Build;
import android.os.Debug;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 运行环境体检：root、调试器、注入框架、模拟器。
 *
 * <p>已经 root 的手机，改存档文件拦不住——他连签名密钥都能算出来。
 * 但 root 本身是可以看出来的：su 在、Magisk 挂着、进程里注进了 frida/xposed。
 * 一旦命中，按约定不锁死游戏（照常能玩），只关掉「有价值入账」的口子：
 * 连连看这种加分奖励直接不给，并提示原因。
 *
 * <p>结果缓存一次：体检要看文件、扫 maps，没必要每个请求都做一遍。
 * 调试器例外，它是实时的，每次都现查。
 *
 * @author PC
 */
public final class EnvGuard {

    /**
     * root 常见位置：存在任意一个基本就认定越狱过
     */
    private static final String[] SU_PATHS = {
            "/system/app/Superuser.apk", "/system/bin/su", "/system/xbin/su",
            "/sbin/su", "/su/bin/su", "/data/local/bin/su", "/data/local/xbin/su",
            "/data/local/su", "/system/sd/xbin/su", "/system/bin/failsafe/su"
    };

    /**
     * 注入 / 调试框架特征：出现在进程内存映射里就说明被人接管了
     */
    private static final String[] HOOK_MARKS = {
            "frida", "xposed", "lsposed", "substrate", "libsandhook", "magisk"
    };

    private static volatile EnvGuard instance;

    /** 体检结果的有效期：运行中被临时挂上 frida / 后装 Magisk，10 分钟内也要能重检出来 */
    private static final long CACHE_TTL_MS = 10L * 60 * 1000;

    private List<String> cachedReasons;

    /** 上次真正做体检的时间戳（毫秒） */
    private long cachedAt;

    /** 工具类，禁止实例化。 */
    /** 工具类，禁止实例化。 */
    private EnvGuard() {
    }

    /**
     * @param context 应用上下文（这里用不到内容，只保留调用口子，方便以后加设备信息判断）
     * @return 单例
     */
    public static EnvGuard get(Context context) {
        EnvGuard envguard = instance;
        if (envguard == null) {
            synchronized (EnvGuard.class) {
                envguard = instance;
                if (envguard == null) {
                    envguard = new EnvGuard();
                    instance = envguard;
                }
            }
        }
        return envguard;
    }

    /**
     * 设备有没有风险，以及风险是什么。
     *
     * @return 命中的原因，没风险就是空列表
     */
    public synchronized List<String> reasons() {
        // BUG-031：以前一辈子只体检一次，开局后注入的框架永远看不到。
        // 现在缓存只保留 10 分钟，超时就重扫一遍 /proc/self/maps 与 su 路径。
        long now = System.currentTimeMillis();
        if (cachedReasons == null || now - cachedAt > CACHE_TTL_MS) {
            List<String> fresh = new ArrayList<>();
            if (isRooted()) {
                fresh.add("设备已 root");
            }
            if (isHooked()) {
                fresh.add("检测到注入框架");
            }
            if (isEmulator()) {
                fresh.add("运行在模拟器里");
            }
            cachedReasons = fresh;
            cachedAt = now;
        }
        List<String> out = new ArrayList<>(cachedReasons);
        // 调试器是实时状态，不缓存：连着调试器玩一局就该当场判风险
        if (isDebuggerAttached()) {
            out.add("调试器已连接");
        }
        return out;
    }

    /**
     * 高风险：命中任意一项。这类环境只关加分口子，不影响正常玩。
     *
     * @return 有风险返回 true
     */
    public boolean highRisk() {
        return !reasons().isEmpty();
    }

    /**
     * 检测设备是否被 root（查常见 su 路径和可执行性）。
     *
     * @return 疑似被 root 返回 true
     */
    /**
     * 检测设备是否被 root（查常见 su 路径和可执行性）。
     *
     * @return 疑似被 root 返回 true
     */
    private boolean isRooted() {
        for (String path : SU_PATHS) {
            if (new File(path).exists()) {
                return true;
            }
        }
        // test-keys 是工程机的标签，零售机不该有
        String tags = Build.TAGS;
        if (tags != null && tags.contains("test-keys")) {
            return true;
        }
        return mapsContains(Arrays.asList("magisk", "/su/"));
    }

    /**
     * 检测进程里有没有常见的 Xposed / 注入框架痕迹。
     *
     * @return 疑似被 hook 返回 true
     */
    /**
     * 检测进程里有没有常见的 Xposed / 注入框架痕迹。
     *
     * @return 疑似被 hook 返回 true
     */
    private boolean isHooked() {
        return mapsContains(Arrays.asList(HOOK_MARKS));
    }

    /**
     * 检测当前进程是否正在被调试。
     *
     * @return 被调试返回 true
     */
    /**
     * 检测当前进程是否正在被调试。
     *
     * @return 被调试返回 true
     */
    private boolean isDebuggerAttached() {
        return Debug.isDebuggerConnected() || Debug.waitingForDebugger();
    }

    /**
     * 检测是否跑在模拟器上（按机型、指纹、硬件特征判断）。
     *
     * @return 疑似模拟器返回 true
     */
    /**
     * 检测是否跑在模拟器上（按机型、指纹、硬件特征判断）。
     *
     * @return 疑似模拟器返回 true
     */
    private boolean isEmulator() {
        String fp = Build.FINGERPRINT == null ? "" : Build.FINGERPRINT;
        String model = Build.MODEL == null ? "" : Build.MODEL;
        String hardware = Build.HARDWARE == null ? "" : Build.HARDWARE;
        String product = Build.PRODUCT == null ? "" : Build.PRODUCT;
        return fp.startsWith("generic") || fp.startsWith("unknown")
                || model.contains("Emulator") || model.contains("Android SDK built for")
                || hardware.contains("goldfish") || hardware.contains("ranchu")
                || product.contains("sdk_gphone") || product.contains("vbox86");
    }

    /**
     * 扫 /proc/self/maps：进程里加载的 so / 挂载点有没有特征串
     */
    private boolean mapsContains(List<String> marks) {
        BufferedReader reader = null;
        try {
            reader = new BufferedReader(new InputStreamReader(
                    new FileInputStream("/proc/self/maps"), StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                String lower = line.toLowerCase();
                for (String mark : marks) {
                    if (lower.contains(mark)) {
                        return true;
                    }
                }
            }
        } catch (Exception exception) {
            // 读不到 maps 就当没命中：不能因为系统限制把所有人都当风险设备
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                    // 关闭失败没有补救手段，忽略
                }
            }
        }
        return false;
    }
}
