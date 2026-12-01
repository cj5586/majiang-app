package com.majiang.app.security;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.provider.Settings;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * 存档签名密钥。
 *
 * <p>密钥不写在代码里，而是现算：内置盐 + 应用签名证书指纹 + 设备号，取 SHA-256。
 * 这样即使玩家把 APK 拿出来反编译，也换不到「别人的机器上也通用」的密钥；
 * 换了设备号（恢复出厂、换机）算出来的密钥就不一样，旧存档会校验不过。
 *
 * <p>说清楚能防到什么程度：这是本地作弊的「抬高成本」，不是根治。
 * 真正能根治的做法只有把钱包和积分放到服务器上裁决。root 权限下把进程本身
 * 也改了（改内存、Hook 校验函数）仍然拦不住，所以还要配合 {@link EnvGuard}：
 * 识别出高风险环境就把加分口子关掉。
 *
 * @author PC
 */
public final class Integrity {

    /**
     * 内置盐：单改签名或单改设备号都算不出同一个密钥
     */
    private static final String PEPPER = "majiang-local-integrity-v1";

    /**
     * 算一次就够了：整个进程里密钥不会变
     */
    private static volatile String cached;

    private Integrity() {
    }

    /**
     * 本机的存档签名密钥。
     *
     * @param context 应用上下文
     * @return 十六进制 SHA-256；取不到证书时用兜底串，仍能算出稳定的密钥
     */
    public static String key(Context context) {
        String k = cached;
        if (k != null) {
            return k;
        }
        String cert = certSha256(context);
        String device = deviceId(context);
        cached = sha256Hex(PEPPER + "|" + cert + "|" + device);
        return cached;
    }

    /**
     * 应用签名证书的 SHA-256：换签名（重打包）就换密钥
     */
    private static String certSha256(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            PackageInfo info = pm.getPackageInfo(context.getPackageName(),
                    PackageManager.GET_SIGNATURES);
            if (info != null && info.signatures != null && info.signatures.length > 0) {
                Signature sig = info.signatures[0];
                MessageDigest md = MessageDigest.getInstance("SHA-256");
                return hex(md.digest(sig.toByteArray()));
            }
        } catch (Exception e) {
            // 取不到就走兜底
        }
        return "no-cert";
    }

    /**
     * 设备号：一台机器一个值，换机 / 恢复出厂会变
     */
    private static String deviceId(Context context) {
        try {
            String id = Settings.Secure.getString(context.getContentResolver(),
                    Settings.Secure.ANDROID_ID);
            return id == null || id.isEmpty() ? "no-device-id" : id;
        } catch (Exception e) {
            return "no-device-id";
        }
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return hex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // SHA-256 一定存在；真取不到就退化成明文，至少别崩
            return text;
        }
    }

    private static String hex(byte[] raw) {
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }
}
