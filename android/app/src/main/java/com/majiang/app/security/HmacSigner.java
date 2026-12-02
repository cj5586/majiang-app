package com.majiang.app.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 纯 Java 的 HMAC-SHA256 签名器：给 JVM 单测和 Keystore 不可用时兜底。
 *
 * <p>注意它能被用，就意味着密钥在进程内存里、能由本机信息推导，防护强度有限。
 * 正式运行优先进 {@link KeystoreSigner}。
 *
 * @author PC
 */
public final class HmacSigner implements ArchiveSigner {

    /**
     * HMAC-SHA256 的十六进制固定 64 位
     */
    private static final int SIG_LEN = 64;

    private final String key;

    /**
     * @param key 十六进制密钥；null 当空串处理
     */
    public HmacSigner(String key) {
        this.key = key == null ? "" : key;
    }

    @Override
    public String id() {
        return "hmac-" + shortDigest(key);
    }

    @Override
    public String sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal((payload == null ? "" : payload).getBytes(StandardCharsets.UTF_8));
            return hex(raw);
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public boolean verify(String payload, String sig) {
        // 定长校验先挡掉空串：签不出来时 sign 返回 null，绝不能让「空 sig」跟「空签名」相等混过
        if (sig == null || sig.length() != SIG_LEN) {
            return false;
        }
        String now = sign(payload);
        return now != null && sig.equalsIgnoreCase(now);
    }

    private static String hex(byte[] raw) {
        StringBuilder sb = new StringBuilder(raw.length * 2);
        for (byte b : raw) {
            sb.append(Character.forDigit((b >> 4) & 0xF, 16));
            sb.append(Character.forDigit(b & 0xF, 16));
        }
        return sb.toString();
    }

    /**
     * 密钥的短指纹：日志里只出现指纹，不出现密钥
     */
    private static String shortDigest(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] raw = md.digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 4; i++) {
                sb.append(Character.forDigit((raw[i] >> 4) & 0xF, 16));
                sb.append(Character.forDigit(raw[i] & 0xF, 16));
            }
            return sb.toString();
        } catch (Exception e) {
            return "nokey";
        }
    }
}
