package com.majiang.app.server.api;

import android.util.Log;

import com.google.gson.Gson;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.majiang.wallet.MigrateCode;
import com.majiang.app.majiang.wallet.OrderStore;
import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.server.GameService;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 钱包：余额查询、改名、换手机的移机码导出与导入，以及老存档的重复记账对账。
 *
 * <p>钱的规矩只有一条：<b>积分只认设备 token</b>，昵称是显示名。改名不该动一分钱，
 * 换手机也不该让分变少——所以这里所有读写都走 {@link DeviceLedger}，自己没有加减分的口子。
 *
 * <p>换机码只带「昵称 + 积分 + 称号 + 历史最高分」，战绩留在旧手机（2026-12-10 口径）。
 *
 * @author PC
 */
public class WalletService extends ApiService {

    /** 日志标签 */
    private static final String TAG = "WalletService";

    /** 业务服务：对账要读积分账本 */
    private final GameService gameService;

    /** 设备账本：余额与积分的唯一出口 */
    private final DeviceLedger ledger;

    /** 充值订单账：改名时订单上的名字要一起换（VIP 是充值算出来的） */
    private final OrderStore orderStore;

    /** 本机钱包：不在牌局里充的分先存这儿，对账要清掉重复的那一份 */
    private final WalletStore walletStore;

    /** 玩家档案：改名 / 迁入要落地昵称、称号、历史最高分 */
    private final ProfileService profileService;

    /**
     * @param gson           序列化器
     * @param gameService    业务服务
     * @param ledger         设备账本
     * @param orderStore     充值订单账
     * @param walletStore    本机钱包
     * @param profileService 玩家档案
     */
    public WalletService(Gson gson, GameService gameService, DeviceLedger ledger, OrderStore orderStore,
                         WalletStore walletStore, ProfileService profileService) {
        super(gson);
        this.gameService = gameService;
        this.ledger = ledger;
        this.orderStore = orderStore;
        this.walletStore = walletStore;
        this.profileService = profileService;
    }

    /**
     * 老存档对账：以前的版本充值时会把同一笔分同时写进钱包和账本，
     * 下次坐进牌桌再 {@link DeviceLedger#mergeWallet} 一次，等于加了两遍。
     *
     * <p>两个数完全一样，说明钱包那份是当初重复写的，清掉；不一样（比如打完牌
     * 账本是 35、钱包里另充了 100）就说明是两笔钱，留着不动。
     */
    public void dedupeWalletAgainstArchive() {
        ScoreArchive archive = gameService.scoreArchive();
        if (archive == null) {
            return;
        }
        for (Map.Entry<String, Integer> entry : walletStore.snapshot().entrySet()) {
            Integer pending = entry.getValue();
            if (pending == null || pending <= 0) {
                continue;
            }
            if (archive.peek(entry.getKey()) == pending) {
                walletStore.clear(entry.getKey());
                Log.i(TAG, "钱包与账本重复记账，清掉钱包里的 " + entry.getKey() + " " + pending);
            }
        }
    }

    /**
     * 钱包页要的那一份：余额、充值档、身份名、VIP 等级。
     *
     * <p>房间没了（关过 App、散过场）不能退回开局分：先看本机账本记的上一场。
     *
     * @param playerName 玩家昵称
     * @param roomId     所在房号，可为空
     * @param token      座位令牌，可为空
     * @return 钱包信息
     */
    public ApiResult walletInfo(String playerName, String roomId, String token) {
        String name = WalletStore.cleanName(playerName);
        int seat = ledger.seatBalance(roomId, token);
        int balance = seat >= 0 ? seat : ledger.archivedBalance(ledger.keyOf(token));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("balance", balance);
        data.put("rate", PayService.POINTS_PER_YUAN);
        data.put("minYuan", PayService.MIN_YUAN);
        data.put("maxYuan", PayService.MAX_YUAN);
        return json(ok(data));
    }

    /**
     * 改名：只换显示名，积分和档案都按设备 token 认，分一个都不用动。
     *
     * <p>要做三件事：档案里记下新名字、充值订单上的名字一起换（VIP 是充值算的）、
     * 把老存档（按昵称存的）搬进 token 键下。
     *
     * @param body {from, to}
     * @return {playerName, balance}
     */
    public ApiResult renameWallet(String body) {
        RenameRequest request = parse(body, RenameRequest.class);
        if (request == null || request.from == null || request.to == null
                || request.from.trim().isEmpty() || request.to.trim().isEmpty()) {
            throw new ApiException("改名要把新旧昵称都带上");
        }
        String oldName = WalletStore.cleanName(request.from);
        String newName = WalletStore.cleanName(request.to);
        String profileKey = ledger.localKey();
        Map<String, Object> allProfiles = profileService.readAllProfiles();
        Map<String, Object> myProfile = ProfileService.copyEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：改名时顺手搬进 token 键下，别让档案留在旧名字那一格里
            myProfile = ProfileService.copyEntry(allProfiles.get(oldName));
        }
        myProfile.put("name", newName);
        allProfiles.put(profileKey, myProfile);
        profileService.saveAllProfiles(allProfiles);
        orderStore.renamePlayer(oldName, newName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", newName);
        data.put("balance", ledger.archivedBalance(profileKey));
        return json(ok(data));
    }

    /**
     * 换手机第一步：旧手机生成一张移机码，把「昵称 + 积分 + 称号 + 历史最高分」签名压成短码。
     *
     * <p>码里带 HMAC 签名，手改一个字就解不出来。
     *
     * @param playerName 昵称（只做显示，新机可以改）
     * @return {code, name, score, peak, title, message}
     */
    public ApiResult exportMigrate(String playerName) {
        String ledgerKey = ledger.localKey();
        int score = ledger.archivedBalance(ledgerKey);
        String name = WalletStore.cleanName(playerName);
        Map<String, Object> myProfile = profileService.readProfile(ledgerKey);
        int peak = myProfile.get("peak") instanceof Number
                ? ((Number) myProfile.get("peak")).intValue() : score;
        String title = myProfile.get("title") == null ? "" : String.valueOf(myProfile.get("title"));
        String code = MigrateCode.encode(name, score, System.currentTimeMillis(), peak, title);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("name", name);
        data.put("score", score);
        data.put("peak", peak);
        data.put("title", title);
        data.put("message", "把这张二维码给新手机扫一下（" + (MigrateCode.TTL_MS / 86400000) + " 天内有效）");
        return json(ok(data));
    }

    /**
     * 换手机第二步：新手机扫到旧机那张码，把积分、昵称、称号、历史最高分写进本机。
     *
     * <p>积分只往高里取（{@code max(本机, 码里)}）：迁入是来救分的，不该把新机上已有的分改小。
     * 钱包里「充了还没上桌」的余额不参与——那是另一笔账，跟着本机走。
     *
     * @param body {code}
     * @return {name, score, peak, title, balance, message}
     */
    public ApiResult importMigrate(String body) {
        Map<?, ?> requestMap = parse(body, Map.class);
        String code = requestMap == null || requestMap.get("code") == null
                ? null : String.valueOf(requestMap.get("code"));
        MigrateCode.Payload payload = MigrateCode.decode(code, System.currentTimeMillis());
        if (payload == null) {
            throw new ApiException("移机码不对或已经过期，请让旧手机重新生成一张");
        }
        String ledgerKey = ledger.localKey();
        ScoreArchive archive = gameService.scoreArchive();
        int archived = archive == null ? -1 : archive.peek(ledgerKey);
        int base = archived >= 0 ? archived : WalletStore.OPENING_SCORE;
        boolean taken = archive != null && payload.score > base;
        if (taken) {
            ledger.archiveScore(ledgerKey, payload.score);
        }
        // 昵称 / 称号 / 历史最高分跟着进本机档案；档案键是设备 token，昵称只做显示
        Map<String, Object> allProfiles = profileService.readAllProfiles();
        Map<String, Object> myProfile = ProfileService.copyEntry(allProfiles.get(ledgerKey));
        myProfile.put("name", payload.name);
        if (!payload.title.isEmpty()) {
            myProfile.put("title", payload.title);
        }
        myProfile.put("peak", Math.max(payload.peak, payload.score));
        allProfiles.put(ledgerKey, myProfile);
        profileService.saveAllProfiles(allProfiles);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", payload.name);
        data.put("score", payload.score);
        data.put("peak", Math.max(payload.peak, payload.score));
        data.put("title", payload.title);
        data.put("balance", ledger.archivedBalance(ledgerKey));
        data.put("message", taken
                ? "已从旧手机迁入 " + payload.score + " 分，昵称和称号也一起带过来了"
                : "旧手机那笔分不比本机多，保持本机 " + base + " 分不变；昵称和称号已带过来");
        return json(ok(data));
    }

    /**
     * 改名的请求体。
     */
    public static class RenameRequest {
        /** 旧昵称 */
        public String from;
        /** 新昵称 */
        public String to;
    }
}
