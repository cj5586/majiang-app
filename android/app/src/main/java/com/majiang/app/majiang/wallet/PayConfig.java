package com.majiang.app.majiang.wallet;

/**
 * 支付配置：安卓这边没有服务端那套 yml，商户参数先集中写成常量。
 *
 * <p>{@link #ENABLED} 默认 false —— 意思是「没人能自动到账」：
 * 玩家下单只拿到订单号，钱得由管理员确认之后才加分。
 * 等微信开放平台的应用（包名 + 签名）和支付宝应用审下来，
 * 把 APPID / 商户号 / 密钥填到这里，接官方 SDK 之后再把开关打开。
 *
 * <p>接 SDK 时要加依赖（wechatpay-android、alipaysdk-android），
 * 现在的实现刻意不假装能收款，免得点一下按钮就白送分。
 *
 * @author PC
 */
public final class PayConfig {

    /** 微信支付渠道标识 */
    public static final String CHANNEL_WECHAT = "wechat";

    /** 支付宝渠道标识 */
    public static final String CHANNEL_ALIPAY = "alipay";

    /** 线上支付总开关：false 时不允许任何自动到账 */
    public static final boolean ENABLED = false;

    /** 管理员确认到账的口令，留空表示关掉这个入口；要开就改成一段只有你知道的字符串 */
    public static final String ADMIN_KEY = "";

    /** 微信开放平台 AppID，接 SDK 时填 */
    public static final String WECHAT_APP_ID = "";

    /** 微信支付商户号，接 SDK 时填 */
    public static final String WECHAT_MCH_ID = "";

    /** 支付宝 APPID，接 SDK 时填 */
    public static final String ALIPAY_APP_ID = "";

    /**
     * 这个渠道现在能不能真的收到钱。
     *
     * @param channel wechat / alipay
     * @return 能收返回 true
     */
    public static boolean channelReady(String channel) {
        if (!ENABLED) {
            return false;
        }
        if (CHANNEL_WECHAT.equals(channel)) {
            return !WECHAT_APP_ID.trim().isEmpty() && !WECHAT_MCH_ID.trim().isEmpty();
        }
        if (CHANNEL_ALIPAY.equals(channel)) {
            return !ALIPAY_APP_ID.trim().isEmpty();
        }
        return false;
    }

    /**
     * 管理员确认到账的口令开了没有。
     *
     * @return 配了口令返回 true
     */
    public static boolean adminConfirmReady() {
        return ADMIN_KEY != null && !ADMIN_KEY.trim().isEmpty();
    }

    /** 工具类，不实例化 */
    private PayConfig() {
    }
}
