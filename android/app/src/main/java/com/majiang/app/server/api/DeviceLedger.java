package com.majiang.app.server.api;

import android.util.Log;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.majiang.wallet.LedgerKey;
import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.server.DeviceIdentity;
import com.majiang.app.server.GameService;

/**
 * 设备账本：这台手机的积分从哪儿读、往哪儿记。
 *
 * <p>口径（2026-12-10 定）：档案、战绩、积分一律按设备 token 认，昵称只是显示名。
 * 所以这里每个方法只吃 token 或账本键，从不吃昵称。
 *
 * <p>玩家在界面上看到的那一个「分」只有一处合成：账本里下桌剩下的分 + 钱包里充了还没上桌的分。
 * 首页、充值弹窗、支付轮询、局内座位分调的都是这里，保证几处永远是同一个数。
 *
 * @author PC
 */
public class DeviceLedger {

    private static final String TAG = "DeviceLedger";

    /** 牌局与分数存档 */
    private final GameService gameService;
    /** 本机钱包：不在牌局里充的分先存这儿，坐进牌桌时再上分 */
    private final WalletStore walletStore;
    /** 本机设备身份：一台机器一个不可变 token */
    private final DeviceIdentity deviceIdentity;

    /**
     * @param gameService    牌局服务（取分数存档、查房间）
     * @param walletStore    本机钱包（与调用方共用同一个实例，钱包内部有内存余额表）
     * @param deviceIdentity 本机设备身份
     */
    public DeviceLedger(GameService gameService, WalletStore walletStore, DeviceIdentity deviceIdentity) {
        this.gameService = gameService;
        this.walletStore = walletStore;
        this.deviceIdentity = deviceIdentity;
    }

    /**
     * 本机玩家的账本键：这台手机的设备 token。
     *
     * <p>首页、充值、改名、档案这些接口都是本机 WebView 自己调的，
     * 服务端和调用方是同一台机器，直接用 {@link DeviceIdentity} 的 token 就对了。
     *
     * @return 账本键
     */
    public String localKey() {
        return LedgerKey.ofDevice(deviceIdentity.token());
    }

    /**
     * 请求方（或订单）带来的 token → 账本键；没 token 就按本机算。
     *
     * <p>联机时别的手机把状态打到房主这台机上，请求里带的是那台自己的设备 token，
     * 不能拿房主的身份去查别人的分。
     *
     * @param token 设备 / 座位 token，可为 null；给不出来时按本机身份算
     * @return 账本键
     */
    public String keyOf(String token) {
        String byToken = LedgerKey.ofDevice(token);
        return byToken != null ? byToken : localKey();
    }

    /**
     * 玩家的总积分 = 账本里的分（下桌时剩的）+ 钱包余额（充了还没上桌的）。
     *
     * <p>账本没记过（第一次打开 App）才按开局分 {@link WalletStore#OPENING_SCORE} 打底，
     * 这样首页不会显示 0，也不会像以前那样把开局分和余额重复相加。
     *
     * @param ledgerKey 账本键（{@link LedgerKey}）
     * @return 首页和充值弹窗上显示的分
     */
    public int archivedBalance(String ledgerKey) {
        ScoreArchive archive = gameService.scoreArchive();
        int archived = archive == null ? -1 : archive.peek(ledgerKey);
        // 跟 ScoreArchive.restore 一个规矩：只有「压根没记过账」（-1）才按开局分打底。
        // 记过 0 分就是 0：原来 0 分也回落到 20，玩家一发现「输光退出重进又满血」，
        // 看广告借分那条路就白搭了
        int base = archived >= 0 ? archived : WalletStore.OPENING_SCORE;
        return base + walletStore.balance(ledgerKey);
    }

    /**
     * 座位分数：房间还在、凭据也对得上才返回，否则给 -1 表示「不在牌局里」。
     *
     * @param roomId 房间号
     * @param token  座位凭据
     * @return 座位分，或 -1
     */
    public int seatBalance(String roomId, String token) {
        Room room = gameService.find(roomId);
        if (room == null) {
            return -1;
        }
        GamePlayer player = room.findByToken(token);
        return player == null ? -1 : player.getTotalScore();
    }

    /**
     * 往本机账本里记一笔分。
     *
     * <p>BUG-056：账本按设备 token 记账（{@link LedgerKey}），昵称只是显示名。
     *
     * @param ledgerKey 账本键
     * @param score     要记的分
     */
    public void archiveScore(String ledgerKey, int score) {
        ScoreArchive archive = gameService.scoreArchive();
        if (archive != null) {
            archive.put(ledgerKey, score);
        }
    }

    /**
     * 坐进牌桌时把钱包里的分数带上去：取出来就清零，同一笔钱只上一次桌。
     *
     * <p>钱包只认设备 token（用户口径：凡是跟积分挂钩的地方都不许按昵称算）。
     * 没有 token 的请求取不出钱包——宁可不带分，也不能拿别人的昵称去把分领走。
     *
     * @param room       刚创建或刚加入的房间
     * @param playerName 昵称（只用于日志，不参与记账）
     * @param token      座位凭据
     */
    public void mergeWallet(Room room, String playerName, String token) {
        String key = LedgerKey.ofDevice(token);
        if (key == null) {
            Log.w(TAG, "没有设备 token，跳过带分进房：" + playerName);
            return;
        }
        int bonus = walletStore.take(key);
        if (bonus <= 0) {
            return;
        }
        room.addScore(token, bonus, "带分进房");
    }
}
