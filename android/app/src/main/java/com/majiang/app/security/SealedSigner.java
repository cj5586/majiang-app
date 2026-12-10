package com.majiang.app.security;

/**
 * 「封存」签名器：系统密钥用不了时顶上，能读旧档，但一个字都写不出去。
 *
 * <p>为什么需要它：以前 Keystore 不可用会退回「用本机信息推导的密钥」（{@link HmacSigner}），
 * 那把钥匙的盐写在代码里、证书指纹和 ANDROID_ID 本机谁都能读，
 * 等于玩家可以自己算出钥匙，给改过分数的存档重新签一遍。
 * 2026-12-10 爸爸口径（S-08 选 B）：这种机器上宁可只读不写，也不再用弱密钥写存档。
 *
 * <p>{@link SecureJsonFile} 那边什么都不用改：{@link #sign} 返回 {@code null}，写盘直接失败；
 * 旧存档仍由 legacy 签名器验过照常能读，所以老玩家升级不会丢档，只是改不动数据。
 *
 * @author PC
 */
public final class SealedSigner implements ArchiveSigner {

    /** 日志里认得出的代际标识 */
    private static final String SIGNER_ID = "sealed-readonly";

    /**
     * 不出签名：没有可信密钥就宁可这一次存不进去，也不写出一份弱签名敢认的存档。
     *
     * @param payload 原有 JSON 文本
     * @return 永远是 {@code null}，调用方按「签不出来」处理
     */
    @Override
    public String sign(String payload) {
        return null;
    }

    /**
     * 本代签名一个都验不了：这台机器没有可用密钥，旧档由 legacy 签名器负责。
     *
     * @param payload 原有 JSON 文本
     * @param sig     信封里的签名串
     * @return 永远 false
     */
    @Override
    public boolean verify(String payload, String sig) {
        return false;
    }

    /**
     * 日志用的代际标识。
     *
     * @return {@code sealed-readonly}
     */
    @Override
    public String id() {
        return SIGNER_ID;
    }
}
