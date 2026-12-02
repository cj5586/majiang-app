package com.majiang.app.security;

/**
 * 存档签名器。
 *
 * <p>原来签名密钥是一个字符串（{@link Integrity#key}）：盐在代码里、证书指纹和 ANDROID_ID
 * 本机任何应用都能读到，玩家在同一台机器上就能算出同一个密钥，自己给改过分的数据签个名。
 * 这里把「怎么签、怎么验」抽成接口，让 Android 上可以换成 Keystore 里不可导出的私钥
 * （{@link KeystoreSigner}），而 {@link SecureJsonFile} 不再拿到密钥本体。
 *
 * <p>本接口不碰 Android 类，{@link HmacSigner} 能在 JVM 单测里直接跑。
 *
 * @author PC
 */
public interface ArchiveSigner {

    /**
     * 给 payload 签名。
     *
     * @param payload 原有 JSON 文本
     * @return 十六进制签名串；签不出来返回 {@code null}（调用方必须当作失败，不能当空签名）
     */
    String sign(String payload);

    /**
     * 验签。
     *
     * <p>非对称签名不能「重算一遍比对」，必须走这里；HMAC 在这个实现里就是重算比对。
     *
     * @param payload 原有 JSON 文本
     * @param sig     信封里的签名串
     * @return 对得上 true
     */
    boolean verify(String payload, String sig);

    /**
     * 密钥代际标识，只用于排查日志（例如 hmac-3f2a1b / keystore-ec-v1）
     */
    String id();
}
