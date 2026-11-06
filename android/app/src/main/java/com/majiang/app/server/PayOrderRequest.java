package com.majiang.app.server;

/**
 * 下单请求体：玩家点了「微信/支付宝」之后前端提交的这几个字段。
 *
 * <p>金额由前端带上，服务端再按上下限校验；分数一律服务端按比例算，
 * 不信前端传来的分数，免得被人改成一分钱充一百分。
 *
 * @author PC
 */
public class PayOrderRequest {

    /** 玩家昵称：钱包按名字记账 */
    public String playerName;

    /** 充值金额（元） */
    public Integer yuan;

    /** 支付渠道：wechat / alipay */
    public String channel;

    /** 所在房间号，不在牌局里可以不传 */
    public String roomId;

    /** 座位凭据，跟 roomId 一起用来把分直接加到座位上 */
    public String token;
}
