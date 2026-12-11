package com.majiang.app.server.api;

import android.content.Context;

import com.google.gson.Gson;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.wallet.LinkGameStore;
import com.majiang.app.majiang.wallet.WalletStore;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 连连看休息局：局间小游戏的计分与防刷。
 *
 * <p>规则：玩多少局都行，只有每天前三局各记 2 分。奖励金额固定在服务端，
 * 前端上报的分数只作记录、不参与折算——改前端也刷不出更多分。
 *
 * <p>防刷有三道：每天次数上限、单局时长与消对数下限、以及服务端签发的开局票据
 * （开局领票、上报核销一次）。前两道的数据是前端自己报的，凑得出来，票凑不出来。
 *
 * @author PC
 */
public class LinkService extends ApiService {

    /** 上下文：查设备环境风险要用 */
    private final Context context;
    /** 本机钱包：奖励到账后先进这里，坐进牌桌再上分 */
    private final WalletStore walletStore;
    /** 设备账本：读总余额 */
    private final DeviceLedger ledger;
    /** 次数与票据：每天一清零，票据只认最近一张 */
    private final LinkGameStore linkStore;

    /**
     * @param context     上下文
     * @param gson        序列化器
     * @param walletStore 本机钱包（与路由共用同一实例，内部有内存余额表）
     * @param ledger      设备账本
     */
    public LinkService(Context context, Gson gson, WalletStore walletStore, DeviceLedger ledger) {
        super(gson);
        this.context = context.getApplicationContext();
        this.walletStore = walletStore;
        this.ledger = ledger;
        this.linkStore = new LinkGameStore(this.context);
    }

    /**
     * 领一张开局票据（BUG-026）：每局开始先来这一下，结算上报时原样带回去。
     *
     * <p>票只认最近一张、只核销一次，所以「连点三次上报」拿不到三次奖励。
     *
     * @param body {@code {playerName}}
     * @return {playerName, ticket, minSeconds, minPairs}
     */
    public ApiResult linkStart(String body) {
        LinkStartRequest req = parse(body, LinkStartRequest.class);
        String name = WalletStore.cleanName(req == null ? null : req.playerName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("ticket", linkStore.issueTicket(name));
        data.put("minSeconds", LinkGameStore.MIN_MS / 1000);
        data.put("minPairs", 20);
        return json(ok(data));
    }

    /**
     * 今日状态：还能领几次、每次多少分（进小游戏时问一次，用来写「今日计分 x/3」）。
     *
     * @param playerName 玩家昵称（次数按名字记，见 {@link LinkGameStore}）
     * @return {playerName, reward, dailyLimit, playedToday, remaining}
     */
    public ApiResult linkStatus(String playerName) {
        String name = WalletStore.cleanName(playerName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("reward", LinkGameStore.REWARD);
        data.put("dailyLimit", LinkGameStore.DAILY_LIMIT);
        data.put("playedToday", linkStore.played(name));
        data.put("remaining", linkStore.remaining(name));
        return json(ok(data));
    }

    /**
     * 上报连连看一局：有没有分只看「今天打了第几局」，跟局内消了多少对无关。
     *
     * <p>到账的分进钱包（待上桌余额），跟充值同一本账：首页立刻能看到，
     * 下次坐进牌桌时由 {@code DeviceLedger.mergeWallet} 带上桌。
     *
     * @param body {playerName, pairs, cleared, durationMs, ticket}
     * @return {playerName, pairs, cleared, awarded, balance, playedToday, remaining, dailyLimit, message}
     */
    public ApiResult linkReport(String body) {
        LinkReportRequest req = parse(body, LinkReportRequest.class);
        if (req == null) {
            throw new ApiException("请上报本局成绩");
        }
        String name = WalletStore.cleanName(req.playerName);
        // 上报的消对数只作记录：夹到 0~50 之间，别让它把界面撑坏
        int pairs = req.pairs == null ? 0 : Math.max(0, Math.min(50, req.pairs));
        // 高风险环境（root / 调试器 / 注入框架）只关加分口子：局照玩，奖励不给，
        // 当天次数也不扣，免得「环境问题」白白吃掉玩家的三次机会
        List<String> risk = EnvRisk.reasons(context);
        int awarded = 0;
        // BUG-026：以前只数「今天第几局」，脚本连调三次 /link/report 就把奖励领完了。
        // 光加「20 对 + 45 秒」还不行——这两样都是前端自己报的，凑得出来。
        // 现在再加一道服务端签发的局票据：开局领票、上报核销一次，时长也按签发时刻自己算。
        long age = linkStore.ticketAgeMs();
        String reject = null;
        if (risk.isEmpty()) {
            if (req.ticket == null || req.ticket.isEmpty()) {
                reject = "这一局没有开局票据，不计次数（回游戏里重新开一局）";
            } else if (age < 0) {
                reject = "开局票据已经用掉了，这局不计次数";
            } else if (age < LinkGameStore.MIN_MS) {
                reject = "这局不到 " + (LinkGameStore.MIN_MS / 1000) + " 秒，不算次数";
            } else if (pairs < 20) {
                reject = "消对数不足 20 对，这局不算次数";
            } else if (!linkStore.consumeTicket(name, req.ticket)) {
                reject = "开局票据对不上，这局不算次数";
            } else {
                awarded = linkStore.report(name);
                if (awarded > 0) {
                    walletStore.recharge(ledger.localKey(), awarded);
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("pairs", pairs);
        data.put("cleared", req.cleared != null && req.cleared);
        data.put("awarded", awarded);
        data.put("balance", ledger.archivedBalance(ledger.localKey()));
        data.put("playedToday", linkStore.played(name));
        data.put("remaining", linkStore.remaining(name));
        data.put("dailyLimit", LinkGameStore.DAILY_LIMIT);
        data.put("risk", !risk.isEmpty());
        data.put("message", !risk.isEmpty()
                ? "当前设备环境存在风险（" + EnvRisk.describe(risk) + "），本局不计分，次数也不扣"
                : reject != null
                ? reject
                : awarded > 0
                ? "本局 +" + awarded + " 分已到账"
                : "今天 " + LinkGameStore.DAILY_LIMIT + " 局计分已经打满，这局不加分");
        return json(ok(data));
    }

    /** 领开局票据的请求体 */
    public static class LinkStartRequest {
        /** 玩家昵称 */
        public String playerName;
    }

    /** 上报本局成绩的请求体 */
    public static class LinkReportRequest {
        /** 玩家昵称 */
        public String playerName;
        /** 消掉的对数，只作记录 */
        public Integer pairs;
        /** 是否清空整盘 */
        public Boolean cleared;
        /** 本局耗时（毫秒），只作记录 */
        public Long durationMs;
        /** 开局时从 /api/link/start 领到的一次性票据（BUG-026） */
        public String ticket;
    }
}
