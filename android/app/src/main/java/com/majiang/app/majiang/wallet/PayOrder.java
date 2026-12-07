package com.majiang.app.majiang.wallet;

import java.util.Locale;

/**
 * 一笔充值订单。
 *
 * <p>玩家点「去支付」之后先有订单，钱到了才有分：金额、渠道、折算好的分数都记在订单里，
 * 到账通知验过、金额对得上，才把分打到钱包或座位上。
 * 没确认到账之前订单一直是 {@link #STATUS_PENDING}，谁也不能凭它加分。
 *
 * @author PC
 */
public class PayOrder {

    /** 待支付 */
    public static final String STATUS_PENDING = "PENDING";

    /** 已到账 */
    public static final String STATUS_PAID = "PAID";

    /** 已关闭（超时未付、人工关单） */
    public static final String STATUS_CLOSED = "CLOSED";

    /** 订单号：本机生成，回调/确认靠它找回订单 */
    public String orderNo;

    /** 玩家昵称：钱包按名字记账 */
    public String playerName;

    /** 下单时所在的房间号，空表示不在牌局里 */
    public String roomId;

    /** 下单时的座位凭据，牌局里充值要直接加到座位上 */
    public String token;

    /** 支付渠道：wechat / alipay */
    public String channel;

    /** 金额，单位「分」：整数记账，免得浮点算出 0.009999 */
    public long amountFen;

    /** 折算后的分数，下单时按 1 元 = 20 分算好存下来 */
    public int points;

    /** 订单状态，取值见本类的 STATUS_* */
    public String status;

    /** 下单时间（毫秒） */
    public long createdAt;

    /** 到账时间（毫秒），没到账是 0 */
    public long paidAt;

    /** 支付平台的交易号，对账用 */
    public String tradeNo;

    /**
     * 这笔订单收的钱（元），只用于展示与对账。
     *
     * @return 元，两位小数
     */
    public String yuanText() {
        return String.format(Locale.CHINA, "%.2f", amountFen / 100.0);
    }
}
