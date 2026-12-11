package com.majiang.app.server.api;

import com.google.gson.Gson;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.wallet.OrderStore;
import com.majiang.app.majiang.wallet.PayConfig;
import com.majiang.app.majiang.wallet.PayOrder;
import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.server.PayOrderRequest;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 充值支付：档位表、下单、查单。
 *
 * <p>核心规矩是「钱到之前一分不加」：下单只生成一张待支付订单，金额、渠道、折算好的分数
 * 全部落在订单里；确认到账时照单加分，不再信外部传进来的参数。
 *
 * <p>档位表由服务端下发、前端照着画按钮——两边各写一份迟早对不上（BUG-034）。
 *
 * @author PC
 */
public class PayService extends ApiService {

    /** 充值比例：1 元 = 20 分，跟网页版 WalletController 保持一致 */
    public static final int POINTS_PER_YUAN = 20;

    /** 单笔下限（元） */
    public static final int MIN_YUAN = 1;

    /** 单笔上限（元），防手滑 */
    public static final int MAX_YUAN = 10000;

    /**
     * 充值赠送档位：充得越多送得越多，198 元封顶翻倍。
     * 和前端 wallet.js 的 WALLET_BONUS_TIERS 一一对应，改一边必须同步改另一边。
     */
    private static final int[] BONUS_MIN_YUAN = {198, 68, 30, 6};
    private static final double[] BONUS_MULT = {2.0, 1.5, 1.2, 1.1};

    /** 订单号里的时间戳格式（SimpleDateFormat 非线程安全，用的时候现 new 一个） */
    private static final String ORDER_TIME = "yyyyMMddHHmmss";

    /** 充值只认这四个档（前端 wallet 弹窗就这四颗按钮，BUG-033/034） */
    private static final int[] PAY_TIERS = {6, 30, 68, 198};

    /** 充值订单账：钱没到账之前，谁也不能凭订单加分 */
    private final OrderStore orderStore;
    /** 设备账本：查单时回报总积分 */
    private final DeviceLedger ledger;

    /**
     * @param gson       序列化器
     * @param orderStore 订单账（与路由共用同一实例，内部有内存订单表）
     * @param ledger     设备账本
     */
    public PayService(Gson gson, OrderStore orderStore, DeviceLedger ledger) {
        super(gson);
        this.orderStore = orderStore;
        this.ledger = ledger;
    }

    /**
     * 支付配置：前端据此决定「去支付」能不能点、要不要提示联系管理员。
     *
     * @return {enabled, channels, adminConfirm, rate, minYuan, maxYuan, tiers}
     */
    public ApiResult payConfig() {
        List<Map<String, Object>> channels = new ArrayList<>();
        channels.add(channelInfo(PayConfig.CHANNEL_WECHAT, "微信支付"));
        channels.add(channelInfo(PayConfig.CHANNEL_ALIPAY, "支付宝"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", PayConfig.ENABLED);
        data.put("channels", channels);
        // BUG-004：人工确认到账的入口已下线，口令不可能再编进 APK
        data.put("adminConfirm", false);
        data.put("rate", POINTS_PER_YUAN);
        data.put("minYuan", MIN_YUAN);
        data.put("maxYuan", MAX_YUAN);
        // BUG-034：档位表由服务端下发给前端，别两边各写一份
        data.put("tiers", tiersJson());
        return json(ok(data));
    }

    /**
     * 下单：生成一张待支付订单，钱到之前不加分。
     *
     * <p>金额、渠道、折算好的分数都存进订单，确认到账时照单加分，不再信外部参数。
     *
     * @param body 下单请求体
     * @return {orderNo, yuan, points, channel, status, payReady, message}
     */
    public ApiResult createPayOrder(String body) {
        PayOrderRequest req = parse(body, PayOrderRequest.class);
        if (req == null) {
            throw new ApiException("请填写充值信息");
        }
        String channel = req.channel == null ? "" : req.channel.trim();
        if (!PayConfig.CHANNEL_WECHAT.equals(channel) && !PayConfig.CHANNEL_ALIPAY.equals(channel)) {
            throw new ApiException("请选择微信或支付宝");
        }
        int yuan = req.yuan == null ? 0 : req.yuan;
        if (yuan < MIN_YUAN) {
            throw new ApiException("充值金额至少 " + MIN_YUAN + " 元");
        }
        if (yuan > MAX_YUAN) {
            throw new ApiException("单笔最多 " + MAX_YUAN + " 元");
        }
        // BUG-033：金额以前只卡上下限，7 元、13 元这种都能下单，
        // 赠点按档次算，等于能用零钱凑出高档的赠送比例。只收固定档。
        boolean tier = false;
        for (int tierYuan : PAY_TIERS) {
            if (tierYuan == yuan) {
                tier = true;
                break;
            }
        }
        if (!tier) {
            throw new ApiException("充值档位只有 6 / 30 / 68 / 198 元");
        }
        String name = WalletStore.cleanName(req.playerName);

        PayOrder order = new PayOrder();
        order.orderNo = newOrderNo();
        order.playerName = name;
        order.roomId = req.roomId;
        order.token = req.token;
        order.channel = channel;
        order.amountFen = yuan * 100L;
        order.points = pointsFor(yuan);
        order.status = PayOrder.STATUS_PENDING;
        order.createdAt = System.currentTimeMillis();
        orderStore.create(order);

        boolean ready = PayConfig.channelReady(channel);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.orderNo);
        data.put("yuan", yuan);
        data.put("points", order.points);
        data.put("channel", channel);
        data.put("status", order.status);
        data.put("payReady", ready);
        data.put("message", ready
                ? "请在弹出的收银台完成支付，到账后自动加分"
                : "支付通道还没开通：请联系管理员转账，并把订单号 " + order.orderNo + " 一起发给他");
        return json(ok(data));
    }

    /**
     * 查订单状态：付完款前台轮询这里，看到 PAID 才刷新分数。
     *
     * @param orderNo    订单号
     * @param playerName 玩家昵称，必须是下单人自己
     * @return {orderNo, status, points, yuan, balance, paidAt}
     */
    public ApiResult queryPayOrder(String orderNo, String playerName) {
        String name = WalletStore.cleanName(playerName);
        PayOrder order = orderStore.find(orderNo);
        if (order == null || !name.equals(order.playerName)) {
            throw new ApiException("订单不存在");
        }
        // 轮询回来的是「总积分」，不是钱包里那一截：在牌局里就报座位分
        int seat = ledger.seatBalance(order.roomId, order.token);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.orderNo);
        data.put("status", order.status);
        data.put("points", order.points);
        data.put("yuan", order.yuanText());
        data.put("paidAt", order.paidAt);
        data.put("balance", seat >= 0 ? seat : ledger.archivedBalance(ledger.keyOf(order.token)));
        return json(ok(data));
    }

    /**
     * 充值档位表：{yuan, points} 列表，前端照它画按钮（BUG-034）。
     *
     * @return 四个固定档
     */
    private List<Map<String, Object>> tiersJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int tierYuan : PAY_TIERS) {
            Map<String, Object> tierMap = new LinkedHashMap<>();
            tierMap.put("yuan", tierYuan);
            tierMap.put("points", pointsFor(tierYuan));
            list.add(tierMap);
        }
        return list;
    }

    /**
     * 渠道信息：带一个 ready，前端据此给按钮加「未开通」提示。
     *
     * @param id   渠道标识
     * @param name 渠道名
     * @return {id, name, ready}
     */
    private Map<String, Object> channelInfo(String id, String name) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("id", id);
        info.put("name", name);
        info.put("ready", PayConfig.channelReady(id));
        return info;
    }

    /**
     * 生成订单号：M + 年月日时分秒 + 4 位随机数。
     *
     * <p>不用 UUID：玩家打电话报单号时得能念得出来，也看得出是哪天下的单。
     *
     * @return 订单号
     */
    private String newOrderNo() {
        String stamp = new SimpleDateFormat(ORDER_TIME, Locale.CHINA).format(new Date());
        int salt = ThreadLocalRandom.current().nextInt(1000, 10000);
        return "M" + stamp + salt;
    }

    /**
     * 金额 → 到账分数：先按档次取赠送倍率，再折算成 10 的整数倍。
     *
     * <p>和前端 wallet.js 的 walletPointsFor 是同一套算法：页面上写着多少，到账就是多少。
     *
     * @param yuan 金额（元）
     * @return 到账分数
     */
    private static int pointsFor(int yuan) {
        double mult = 1.0;
        for (int bonusIndex = 0; bonusIndex < BONUS_MIN_YUAN.length; bonusIndex++) {
            if (yuan >= BONUS_MIN_YUAN[bonusIndex]) {
                mult = BONUS_MULT[bonusIndex];
                break;
            }
        }
        return (int) (Math.floor(yuan * POINTS_PER_YUAN * mult / 10.0) * 10);
    }
}
