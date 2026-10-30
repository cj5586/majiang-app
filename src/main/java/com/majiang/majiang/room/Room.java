package com.majiang.majiang.room;

import com.majiang.majiang.engine.Action;
import com.majiang.majiang.engine.Game;
import com.majiang.majiang.engine.GamePlayer;
import com.majiang.majiang.engine.GameResult;
import com.majiang.majiang.rule.GameSettings;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 房间：4 个座位，可容纳真人与电脑。单机模式即「1 个真人 + 3 个电脑」的房间。
 *
 * @author PC
 */
@Getter
@Setter
public class Room {

    public enum Status {
        WAITING, PLAYING, FINISHED
    }

    /** 一桌打 4 圈（东、南、西、北） */
    public static final int ROUNDS_PER_TABLE = 4;
    /** 一圈 4 个庄次（4 家各坐一次庄） */
    public static final int HANDS_PER_ROUND = 4;
    /** 开局等真人投骰最多等多久（毫秒）：等不到就自动投，牌局不卡住 */
    public static final long ROLL_WAIT_MS = 9000;

    private final String id;
    private String name;
    private final GameSettings settings;
    private final GamePlayer[] seats = new GamePlayer[4];
    private final boolean singlePlayer;
    private final ScheduledExecutorService scheduler;
    private final long aiDelayMs;

    private String ownerToken;
    private Status status = Status.WAITING;
    private Game game;
    private int handNo;
    private int dealerSeat;
    /**
     * 本桌第一局的庄家座位，也就是东家。
     * <p>
     * 东南西北是**固定座次**，一桌里不跟着庄家跑：首局庄家是东家，
     * 之后庄家按「下家坐庄」轮转，东家还是原来那一家。
     * 只有换桌重定庄才重新排座次。-1 表示本桌还没定过庄。
     */
    private int firstDealerSeat = -1;
    /** 本桌第几桌（4 圈打完换桌则 +1） */
    private int tableNo = 1;
    /** 本桌第几圈：1 东、2 南、3 西、4 北 */
    private int roundIndex = 1;
    /** 本圈已经轮过的庄家数（0..3），4 家都坐过庄即进下一圈 */
    private int roundProgress;
    /** 本局庄家是否要摇骰确定（只有开局 / 换新桌才摇骰） */
    private boolean diceDecide = true;
    /** 本桌 4 圈已打完 */
    private boolean tableOver;
    /** 摇骰定庄的两颗骰子点数（庄家） */
    /** 庄家产生的缘由：点大坐庄 / 胡牌连庄 / 下家坐庄 / 荒庄连庄 */
    private String dealerReason = "点大坐庄";
    private int dealerDiceA;
    private int dealerDiceB;
    /** 四家各自摇出的两颗骰子 */
    private final int[] diceA = new int[4];
    private final int[] diceB = new int[4];
    private final java.util.Random diceRandom = new java.util.Random();
    /** 上一局荒庄 → 本局荒庄翻倍 */
    private boolean huangZhuangPending;
    /** 开局等真人点「投骰子」：只出提示不摇骰，点了才摇（等不到就超时自动摇） */
    private volatile boolean awaitRoll;
    /** 等待投骰的令牌：超时任务拿它作废旧的那次等待 */
    private int rollToken;
    private long lastActive = System.currentTimeMillis();
    private String lastEvent = "";

    public Room(String id, String name, GameSettings settings, boolean singlePlayer,
                ScheduledExecutorService scheduler, long aiDelayMs) {
        this.id = id;
        this.name = name;
        this.settings = settings;
        this.singlePlayer = singlePlayer;
        this.scheduler = scheduler;
        this.aiDelayMs = aiDelayMs;
    }

    public synchronized GamePlayer addHuman(String playerName) {
        int seat = freeSeat();
        if (seat < 0) {
            return null;
        }
        String token = UUID.randomUUID().toString().replace("-", "");
        GamePlayer p = new GamePlayer(seat, playerName, token, false);
        p.setTotalScore(settings.getInitialScore());
        seats[seat] = p;
        if (ownerToken == null) {
            ownerToken = token;
        }
        touch();
        return p;
    }

    public synchronized GamePlayer addAi() {
        int seat = freeSeat();
        if (seat < 0) {
            return null;
        }
        int index = 1;
        for (GamePlayer other : seats) {
            if (other != null && other.isAi()) {
                index++;
            }
        }
        GamePlayer p = new GamePlayer(seat, "电脑" + index, "AI-" + seat, true);
        p.setTotalScore(settings.getInitialScore());
        seats[seat] = p;
        touch();
        return p;
    }

    public int freeSeat() {
        for (int i = 0; i < 4; i++) {
            if (seats[i] == null) {
                return i;
            }
        }
        return -1;
    }

    public int playerCount() {
        int n = 0;
        for (GamePlayer p : seats) {
            if (p != null) {
                n++;
            }
        }
        return n;
    }

    public synchronized boolean removeByToken(String token) {
        for (int i = 0; i < 4; i++) {
            GamePlayer p = seats[i];
            if (p != null && p.getToken().equals(token)) {
                if (status == Status.PLAYING) {
                    return false;
                }
                seats[i] = null;
                if (token.equals(ownerToken)) {
                    ownerToken = null;
                    for (GamePlayer other : seats) {
                        if (other != null) {
                            ownerToken = other.getToken();
                            break;
                        }
                    }
                }
                touch();
                return true;
            }
        }
        return false;
    }

    public synchronized GamePlayer findByToken(String token) {
        for (GamePlayer p : seats) {
            if (p != null && p.getToken().equals(token)) {
                return p;
            }
        }
        return null;
    }

    public synchronized boolean isOwner(String token) {
        return token != null && token.equals(ownerToken);
    }

    public synchronized String start(String token) {
        if (!isOwner(token)) {
            return "只有房主可以开始游戏";
        }
        if (status == Status.PLAYING) {
            return "游戏已经开始";
        }
        if (playerCount() < 4) {
            return "人数不足，需要 4 位玩家（可添加电脑补位）";
        }
        startHand();
        return null;
    }

    private void startHand() {
        List<GamePlayer> list = new ArrayList<>(4);
        for (GamePlayer p : seats) {
            list.add(p);
        }
        handNo++;
        // 只有开局 / 换新桌时才摇骰定庄；庄家连庄、下家坐庄都直接沿用座位
        if (diceDecide) {
            for (int i = 0; i < 4; i++) {
                diceA[i] = diceRandom.nextInt(6) + 1;
                diceB[i] = diceRandom.nextInt(6) + 1;
            }
            int best = -1;
            for (int i = 0; i < 4; i++) {
                int total = diceA[i] + diceB[i];
                if (total > best) {
                    best = total;
                    dealerSeat = i;
                }
            }
            dealerReason = "点大坐庄";
        }
        // 本桌第一局定庄：这一家就是东家，后面庄家轮转时座次不再跟着变
        if (firstDealerSeat < 0) {
            firstDealerSeat = dealerSeat;
        }
        dealerDiceA = diceA[dealerSeat];
        dealerDiceB = diceB[dealerSeat];
        game = new Game(settings, list, new java.util.Random(), scheduler, aiDelayMs);
        status = Status.PLAYING;
        lastEvent = handName() + " 开始（" + (tableNo > 1 ? "第 " + tableNo + " 桌 · " : "")
                + roundWind() + "风圈）";
        touch();
        // 摇骰这一步交给真人：先只弹「请投骰子」，玩家点了才滚骰子。
        // 只有电脑坐庄、又没有真人要摇的局才直接放动画（电脑摇骰不用人点）。
        boolean needHumanRoll = hasHumanSeat() && (diceDecide || !seats[dealerSeat].isAi());
        awaitRoll = needHumanRoll;
        rollToken++;
        // 等投骰时抓牌按「等待上限」往后推，玩家一点就提前到动画时长
        long firstDealDelay = needHumanRoll ? ROLL_WAIT_MS : (diceDecide ? 8000 : 0);
        game.start(dealerSeat, huangZhuangPending, firstDealDelay);
        huangZhuangPending = false;
        if (needHumanRoll) {
            scheduleAutoRoll(rollToken);
        }
        if (game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
        }
    }

    /** 桌上有真人吗：全是电脑就不用等人点投骰 */
    private boolean hasHumanSeat() {
        for (GamePlayer p : seats) {
            if (p != null && !p.isAi()) {
                return true;
            }
        }
        return false;
    }

    /** 骰子动画播多久：开桌那局先播定庄再播开门，每局还要念一句顺口溜，都比平时长 */
    private long diceAnimMs() {
        return diceDecide ? 8000 : 4200;
    }

    /** 真人迟迟不投骰：到点自动投，牌局不会卡在开局 */
    private void scheduleAutoRoll(int token) {
        if (scheduler == null) {
            awaitRoll = false;
            return;
        }
        try {
            scheduler.schedule(() -> {
                synchronized (this) {
                    if (token != rollToken || !awaitRoll) {
                        return;
                    }
                    awaitRoll = false;
                    lastEvent = "等不到人投骰，自动投骰开局";
                    if (game != null) {
                        game.ackRollDice(diceAnimMs());
                    }
                    touch();
                }
            }, ROLL_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 调度器关了：别卡住开局
            awaitRoll = false;
        }
    }

    /**
     * 真人点了「投骰子」：骰子开摇，动画播完就抓牌。
     * 电脑摇骰或已经投过的局，这里什么都不做（点了也不算错）。
     *
     * @return 出错提示；正常返回 null
     */
    public synchronized String rollDice(String token) {
        if (findByToken(token) == null) {
            return "你已不在该房间中";
        }
        if (!awaitRoll || game == null || status != Status.PLAYING) {
            return null;
        }
        awaitRoll = false;
        rollToken++;
        lastEvent = "投骰子开局";
        game.ackRollDice(diceAnimMs());
        touch();
        return null;
    }

    /** 再来一局（房主或单机玩家）；本桌 4 圈打满时开新桌并重新摇骰定庄 */
    public synchronized String nextHand(String token) {
        if (status == Status.PLAYING) {
            return "本局还没结束";
        }
        GamePlayer requester = findByToken(token);
        if (requester == null) {
            return "不在房间中";
        }
        if (!singlePlayer && !isOwner(token)) {
            return "只有房主可以开始下一局";
        }
        // 分数见底：电脑自动借分，真人需要点「借分」继续
        for (GamePlayer p : seats) {
            if (p == null || p.getTotalScore() > 0) {
                continue;
            }
            if (p.isAi()) {
                p.setTotalScore(p.getTotalScore() + settings.getLoanScore());
                lastEvent = p.getName() + " 借分 " + settings.getLoanScore();
            } else if (p.getToken().equals(token)) {
                return "你的分数已见底，请先借分或结束牌局";
            } else {
                return "有玩家分数见底，需要先借分";
            }
        }
        if (tableOver) {
            newTable();
        } else {
            advanceDealer();
        }
        startHand();
        return null;
    }

    /**
     * 一局结束后的庄家：庄家赢或荒庄都连庄；庄家输了就换下家坐庄（不摇骰）。
     * 一圈 4 个庄次轮完进下一圈，4 圈打完本桌结束。
     */
    private void advanceDealer() {
        GameResult res = game == null ? null : game.getResult();
        if (res == null) {
            applyHandResult(false, true);
            return;
        }
        boolean dealerWin = false;
        for (GameResult.Winner w : res.getWinners()) {
            if (w.getSeat() == dealerSeat) {
                dealerWin = true;
                break;
            }
        }
        applyHandResult(res.isDrawGame(), dealerWin);
    }

    /**
     * 按上一局的结果推进庄家：荒庄 / 庄家胡 → 连庄；庄家输 → 下家坐庄。
     * 换庄不摇骰，只有开局和 4 圈打完换新桌才摇骰定庄。
     */
    synchronized void applyHandResult(boolean drawGame, boolean dealerWin) {
        diceDecide = false;
        if (drawGame) {
            huangZhuangPending = settings.isHuangZhuangDouble();
            dealerReason = "荒庄连庄";
            return;
        }
        if (dealerWin) {
            dealerReason = "胡牌连庄";
            return;
        }
        dealerSeat = (dealerSeat + 1) % 4;
        dealerReason = "下家坐庄";
        roundProgress++;
        if (roundProgress >= HANDS_PER_ROUND) {
            if (roundIndex >= ROUNDS_PER_TABLE) {
                // 最后一圈打完：本桌结束，局名停在「北四局」，等开新桌
                roundProgress = HANDS_PER_ROUND - 1;
                roundIndex = ROUNDS_PER_TABLE;
                tableOver = true;
            } else {
                roundProgress = 0;
                roundIndex++;
            }
        }
    }

    /** 4 圈打完，重新开一桌：重置圈数，庄家重新摇骰确定 */
    synchronized void newTable() {
        tableNo++;
        roundIndex = 1;
        roundProgress = 0;
        tableOver = false;
        diceDecide = true;
        dealerSeat = 0;
        // 新桌子要重新摇骰定庄，四家的座次也跟着重排
        firstDealerSeat = -1;
    }

    /**
     * 某座位的固定风位：本桌首庄是东家，按出牌方向（座位递增）依次 东 → 南 → 西 → 北。
     * <p>
     * 注意跟庄家无关：庄家轮转时四家的东南西北不动，所以「谁坐庄」和「谁是什么家」是两件事。
     * 本桌还没定过庄时退回用当前庄家算，保证首局定庄前也有个能看的名字。
     */
    public String seatWind(int seat) {
        int base = firstDealerSeat >= 0 ? firstDealerSeat : dealerSeat;
        String winds = "东南西北";
        return String.valueOf(winds.charAt(((seat - base) % 4 + 4) % 4));
    }

    /** 当前圈风：东 / 南 / 西 / 北 */
    public String roundWind() {
        String winds = "东南西北";
        int i = Math.max(0, Math.min(winds.length() - 1, roundIndex - 1));
        return String.valueOf(winds.charAt(i));
    }

    /**
     * 局名：庄家风位 + 该庄家第几次坐庄，例如「东一局」「南一局」「西一局」「北一局」「东二局」。
     * 连庄时局名不变；换下家坐庄就往后推一个风位；四家各坐一次庄算一圈，圈数就是后缀数字。
     */
    public String handName() {
        String winds = "东南西北";
        String nums = "一二三四";
        int wind = Math.max(0, Math.min(3, roundProgress));
        int num = Math.max(1, Math.min(4, roundIndex)) - 1;
        return winds.charAt(wind) + String.valueOf(nums.charAt(num)) + "局";
    }

    /** 借分（模拟看广告）：分数见底时补一笔，继续打 */
    public synchronized String loan(String token) {
        GamePlayer p = findByToken(token);
        if (p == null) {
            return "不在房间中";
        }
        if (p.getTotalScore() > 0) {
            return "当前分数充足，不需要借分";
        }
        p.setTotalScore(p.getTotalScore() + settings.getLoanScore());
        lastEvent = p.getName() + " 借分 " + settings.getLoanScore();
        touch();
        return null;
    }

    /** 每个座位摇出的骰子点数之和 */
    public int diceTotal(int seat) {
        return diceA[seat] + diceB[seat];
    }

    public synchronized String act(String token, Action action) {
        GamePlayer p = findByToken(token);
        if (p == null) {
            return "不在这局游戏中";
        }
        if (game == null || status != Status.PLAYING) {
            return "游戏未开始";
        }
        if (!game.act(p.getSeat(), action)) {
            return "当前不能执行该操作";
        }
        if (game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
            lastEvent = "本局结束";
        }
        touch();
        return null;
    }

    public synchronized void touch() {
        lastActive = System.currentTimeMillis();
    }

    public synchronized void checkFinished() {
        if (status == Status.PLAYING && game != null && game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
        }
    }

    public boolean isEmpty() {
        return playerCount() == 0;
    }
}
