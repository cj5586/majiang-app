package com.majiang.app.security;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.provider.Settings;

import android.util.Log;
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

    /**
     * 当前进程使用的签名器：优先 Keystore 里不可导出的密钥（BUG-057）
     */
    private static volatile ArchiveSigner cachedSigner;

    /** 工具类，禁止实例化。 */
    /** 工具类，禁止实例化。 */
    private Integrity() {
    }

    /**
     * 正式用的签名器。
     *
     * <p>BUG-057：原来的 {@link #key} 由「代码里的盐 + 证书指纹 + ANDROID_ID」算出，
     * 三者在本机都读得到，玩家能自己算出密钥、给改过分的存档重签名，等于没防护。
     * 这里优先用 {@link KeystoreSigner}（密钥在 Keystore 内生成、不可导出、签名在系统里做），
     * 只有这台机器 Keystore 用不了才退回旧推导密钥，保证 App 仍然能启动。
     *
     * @param context 应用上下文
     * @return 可用的签名器，不为 null
     */
    public static ArchiveSigner signer(Context context) {
        ArchiveSigner s = cachedSigner;
        if (s != null) {
            return s;
        }
        KeystoreSigner ks = KeystoreSigner.create();
        s = ks != null ? ks : new HmacSigner(key(context));
        cachedSigner = s;
        // 现场排查用：一眼看出这台机器用的是 Keystore 密钥还是退回旧推导密钥
        Log.i("Integrity", "signer=" + s.id() + " legacy="
                + (legacySigner0(context) != null ? legacySigner0(context).id() : "none"));
        return s;
    }

    /**
     * 旧密钥签名器：升级上来的存档是它签的，读取时要双验一次才能平滑迁移。
     *
     * @param context 应用上下文
     * @return 旧推导密钥的签名器；当前用的本来就是它时返回 null（省一次验签）
     */
    public static ArchiveSigner legacySigner(Context context) {
        return legacySigner0(context);
    }

    /**
     * 取 0 号历史签名器，用来校验老版本写下的账本（换签名方案后仍要能读旧数据）。
     *
     * @param context 上下文
     * @return 老版本使用的签名器
     */
    /**
     * 取 0 号历史签名器，用来校验老版本写下的账本（换签名方案后仍要能读旧数据）。
     *
     * @param context 上下文
     * @return 老版本使用的签名器
     */
    private static ArchiveSigner legacySigner0(Context context) {
        return cachedSigner instanceof HmacSigner ? null : new HmacSigner(key(context));
    }

    /**
     * 本机的存档签名密钥。
     *
     * @param context 应用上下文
     * @return 十六进制 SHA-256；取不到证书时用兜底串，仍能算出稳定的密钥
     */
    public static String key(Context context) {
        String cachedKey = cached;
        if (cachedKey != null) {
            return cachedKey;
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
                return IoUtil.hex(md.digest(sig.toByteArray()));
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

    /**
     * 对文本做 SHA-256，返回十六进制摘要。
     *
     * @param text 原文
     * @return 十六进制摘要
     */
    /**
     * 对文本做 SHA-256，返回十六进制摘要。
     *
     * @param text 原文
     * @return 十六进制摘要
     */
    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return IoUtil.hex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            // SHA-256 一定存在；真取不到就退化成明文，至少别崩
            return text;
        }
    }

    /**
     * 字节数组转小写十六进制字符串。
     *
     * @param raw 原始字节
     * @return 十六进制文本
     */
}
