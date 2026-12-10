package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.List;

import lombok.Getter;
import lombok.Setter;

/**
 * 一局游戏中的玩家。
 * @author PC
 */
@Getter
@Setter
public class GamePlayer {

    private int seat;
    private String name;
    private String token;
    /**
     * 账本主键（BUG-056 / O-31）：真人的分按设备 token 记账，昵称只做显示。
     * <p>入座时定下就不再变 —— 中途退出被转成电脑会把 {@link #token} 换成 ai-*，
     * 但这一座的分仍然记在原来那台设备的账上。电脑真座位是 null，不记账。
     */
    private String ledgerKey;
    /**
     * 会话票据（O-06）：入座时服务端发一张随机票，之后每次要动这一座都得带上它。
     *
     * <p>为什么在 token 之外再加一张：token 是设备身份，写在存档里、会跟着请求到处走，
     * 同一个局域网里只要拿到它就能替这个人出牌、看他手里的牌。票据只在这一次入座里有效，
     * 换台机器光有 token 也动不了这一座。
     */
    private String ticket;
    private boolean ai;
    /**
     * 这一座单独的难度（low / mid / high），null = 跟房间设置走。
     * <p>
     * BUG-085 之前难度只看 {@code GameSettings.aiLevel}，整局只有一档，
     * 想测「高级打中级」必须改房间配置，四个座位只能同档，强度回归没法做。
     * 这里留一个单座覆盖：默认 null，线上的行为完全不变。
     */
    private String aiLevelOverride;
    /**
     * BUG-046：这一座本来是真人，牌局中途退出 / 掉线被转成了电脑。
     * <p>只影响**散场那一次**落账：真人退了以后赢输不再记（BUG-030 口径），
     * 但房间散场时这一局按荒庄算出来的进出还得写进账本，不写这几分就凭空蒸发，
     * 四个人的分也对不上零和。
     */
    private boolean tookOverFromHuman;
    /**
     * BUG-070 / BUG-051：这一座现在是**托管**（人掉线了，或者在线但长时间没动静），
     * 牌由电脑接着打，但座位还留着给本人。
     * <p>托管和「退出转电脑」是两回事：
     * <ul>
     *   <li>托管：{@link #reclaimToken} 存着原设备 token，人一有操作就把座位还回去；</li>
     *   <li>退出：本人主动走的，token 直接换成 ai-*，收不回来。</li>
     * </ul>
     */
    private boolean managed;
    /** 这次托管是因为掉线：连轮询都算「人回来了」；在线挂机托管则只认真操作 */
    private boolean managedOffline;
    /** 托管时记下的原设备 token：拿它来认「这个人回来了」 */
    private String reclaimToken;
    /**
     * 托管那一刻的累计分快照。
     * <p>口径（用户定的）：托管期间电脑替他赢的、输的分都不往回加，
     * 退出时已经扣过的分照扣。散场落账按这个快照写，不用打完之后的分。
     */
    private int managedFromScore;
    /**
     * 这次托管已经按「中途退出」扣过 2 分了。
     * <p>2026-12-07 爸爸口径：托管就等于跑了，当场扣分；牌局还没结束人回来就把这 2 分退回，
     * 托管期间电脑替他打的输赢作废。靠这个标记区分「扣过」和「没扣过」，免得重复扣/重复退。
     */
    private boolean managedPenalty;
    /** 等待房间里的「准备」：四家都点了就自动开局（电脑入座即视为已准备） */
    private boolean ready;
    /** 联机模式：此座位的真人客户端掉线了 */
    private boolean disconnected;
    /** 联机模式：掉线的时间戳，60s 超时后托管 */
    private long offlineSince;
    /**
     * 最近一次收到该玩家请求（HTTP 轮询 / WS 消息）的时间。
     * 联机掉线判定以它为准：WS 长连接在模拟器互连时会被中间层静默掐断，
     * 只要客户端还在轮询就不能算掉线。
     */
    private long lastSeen = System.currentTimeMillis();

    /** 手牌（普通牌，含混牌；花牌单独存放） */
    private final List<TileItem> hand = new ArrayList<>();
    /** 花牌（还没扭出去的，亮在门前等玩家点「扭花」） */
    private final List<TileItem> flowers = new ArrayList<>();
    /** 已经扭出去的花牌（亮在门前一直保留到本局结束，分数已结算） */
    private final List<TileItem> flowersOut = new ArrayList<>();
    /** 副露 */
    private final List<Meld> melds = new ArrayList<>();
    /** 弃牌 */
    private final List<TileItem> discards = new ArrayList<>();

    /** 已扣听 */
    private boolean ting;
    /** 扣听时锁定的牌（不能再换） */
    private boolean tingLocked;
    /** 是否已经摸过牌（地胡判定） */
    private boolean drawnOnce;
    /** 是否还没有打出过牌（地胡判定） */
    private boolean firstDraw = true;

    /** 本局得分 */
    private int score;
    /** 累计得分 */
    private int totalScore;
    /** 本局花分净额（扭花 / 补花 / 清花，当场结清的那部分） */
    private int flowerScore;
    /** 本局杠分净额（直杠 / 暗杠 / 续杠，当场结清的那部分） */
    private int gangScore;

    public GamePlayer() {
    }

    public GamePlayer(int seat, String name, String token, boolean ai) {
        this.seat = seat;
        this.name = name;
        this.token = token;
        this.ai = ai;
    }

    public int[] counts() {
        return counts(-1);
    }

    /**
     * 手牌计数。excludeCode 传混牌编码时，混牌不计数——混牌不能吃、碰、杠，
     * 判断能不能吃碰杠时用这个，避免混牌被当成它牌面上的那张牌用掉。
     */
    public int[] counts(int excludeCode) {
        int[] items = new int[Tile.KIND_COUNT];
        for (TileItem tileitem : hand) {
            int code = tileitem.getCode();
            if (Tile.isFlower(code) || code == excludeCode) {
                continue;
            }
            items[code]++;
        }
        return items;
    }

    /**
     * 摸到 / 分到一张牌。花牌也**算在手牌里**（占一张位置，春夏成对可以做将），
     * 同时记进 flowers 当「还没扭的花」，玩家想算分就点「扭花」把它亮出去。
     */
    public void addTile(TileItem tile) {
        hand.add(tile);
        if (Tile.isFlower(tile.getCode())) {
            flowers.add(tile);
        }
    }

    public boolean removeTileById(int id) {
        for (int index = 0; index < hand.size(); index++) {
            if (hand.get(index).getId() == id) {
                hand.remove(index);
                return true;
            }
        }
        return false;
    }

    public TileItem findById(int id) {
        for (TileItem tileitem : hand) {
            if (tileitem.getId() == id) {
                return tileitem;
            }
        }
        return null;
    }

    public int countCode(int code) {
        int count = 0;
        for (TileItem tileitem : hand) {
            if (tileitem.getCode() == code) {
                count++;
            }
        }
        return count;
    }

    public List<TileItem> takeByCode(int code, int count) {
        return takeByCode(code, count, -1);
    }

    /** excludeCode 为混牌编码时，混牌不会被取走（吃碰杠不能用混） */
    public List<TileItem> takeByCode(int code, int count, int excludeCode) {
        List<TileItem> result = new ArrayList<>();
        for (int index = hand.size() - 1; index >= 0 && result.size() < count; index--) {
            int tileCode = hand.get(index).getCode();
            if (tileCode == code && tileCode != excludeCode) {
                result.add(hand.remove(index));
            }
        }
        return result;
    }

    /**
     * 当场结清：本局得分与累计得分一起动。
     * 杠分、扭花分发生的那一刻就进账，不等结算面板一次性加。
     */
    public void addScore(int delta) {
        this.score += delta;
        this.totalScore += delta;
    }

    public int hunCount(int hunCode) {
        if (hunCode < 0) {
            return 0;
        }
        return countCode(hunCode);
    }

    public int flowerCount() {
        return flowers.size();
    }

    /** 手牌（普通牌）张数 */
    public int handSize() {
        return hand.size();
    }

    public void sortHand() {
        hand.sort((firstTile, secondTile) -> {
            if (firstTile.getCode() != secondTile.getCode()) {
                return firstTile.getCode() - secondTile.getCode();
            }
            return firstTile.getId() - secondTile.getId();
        });
    }

    public String displayName() {
        return name;
    }
}
