package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.entity.MeldType;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.HandAnalyzer;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.Wall;
import com.majiang.app.majiang.rule.WinContext;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;
import java.util.function.IntConsumer;

import lombok.Getter;
import lombok.Setter;

/**
 * 一局麻将（青岛麻将）的完整规则与流程。
 * <player>
 * 流程：发牌 → 庄家 14 张 → 摸牌/出牌/响应（吃碰杠胡）→ 胡牌或荒庄结算。
 * 每个操作窗口都有时间限制（默认 15 秒），超时自动随机出一张牌 / 自动过。
 * @author PC
 */
@Getter
@Setter
public class Game {

    public enum Phase {
        /** 摇骰开门、一批一批地抓牌（这一阶段没人能动手，纯过场） */
        DEAL,
        /** 发完牌，等庄家摇骰定混（摇完才摸第 14 张） */
        ROLL_HUN,
        /** 等待当前玩家操作（出牌 / 杠 / 胡…） */
        TURN,
        /** 等待其他玩家响应打出的牌 */
        RESPONSE,
        /** 等待抢杠胡响应 */
        QIANG_GANG,
        /** 已结算 */
        FINISHED
    }

    /**
     * 数牌花色名，平度 8 张的提示要说出是哪一门
     */
    private static final String[] SUIT_NAMES = {"万子", "条子", "筒子"};

    /**
     * 牌墙：138 张 = 69 叠。庄家门前 18 叠，其余三家各 17 叠。
     * 前端按这个数量画墙，多出来的那一叠画在庄家那段。
     */
    public static final int WALL_STACKS_PER_SIDE = 17;
    public static final int WALL_STACKS_DEALER_SIDE = 18;
    public static final int WALL_TOTAL_STACKS = WALL_STACKS_DEALER_SIDE + WALL_STACKS_PER_SIDE * 3;
    /**
     * 牌谱快照：每写一条日志就拍一张四家的手牌照下来。
     * <player>
     * 战绩里的「牌谱回放」要靠它还原每一步每家手里有什么牌、摸了什么、打了什么，
     * 只留文字日志的话复盘时只能看个热闹，看不到牌。
     */
    final List<ReplayStep> replay = new ArrayList<>();
    /** 电脑摸完牌后额外停一下（毫秒）：界面上看得见牌墙少一张、手上多一张，再出牌 */
    static final long DRAW_PAUSE_MS = 620;
    /**
     * 摇完混后电脑额外要等的毫秒数：前端那段过场是「转骰子约 1.2 秒 → 亮出点数 → 停 1.6 秒翻混牌」，
     * 等它走完再让电脑出手，不然玩家看到的是骰子还在转、电脑已经开始扭牌/出牌了。
     */
    static final long HUN_ANIM_MS = 2000;
    /**
     * 扣听玩家「摸什么打什么」的出手间隔（毫秒）。
     * <player>
     * 扣听之后是服务端替玩家出牌。以前是同步递归：摸牌→打→下一家摸牌→打…
     * 全在同一个请求里跑完，牌桌上一口气冒出一排牌，语音也叠成一团。
     * 现在按这个节奏一张一张来，前端每一帧只看到一张。
     */
    static final long TING_DISCARD_GAP_MS = 520;

    final GameSettings settings;
    final List<GamePlayer> players = new ArrayList<>(4);
    final ScheduledExecutorService scheduler;
    /**
     * BUG-038：超时判负用的计时池，与 AI / 骰子节奏那个池分开。
     * <player>为 null 时退回 {@link #scheduler}（单测、老调用都不受影响）。
     */
    ScheduledExecutorService timerScheduler;

    /** 到点判负要用的池：优先独立计时池 */
    ScheduledExecutorService timers() {
        return timerScheduler != null ? timerScheduler : scheduler;
    }

    /** 由 Room 创建对局后注入（BUG-038） */
    public void setTimerScheduler(ScheduledExecutorService timerScheduler) {
        this.timerScheduler = timerScheduler;
    }
    final long aiDelayMs;
    final Random random;
    /** 发牌阶段（开局摇骰、留墩、一批一批地抓） */
    final DealFlow dealFlow = new DealFlow(this);
    final SettleFlow settleFlow = new SettleFlow(this);
    /** 吃碰杠与抢杠 */
    final ClaimFlow claimFlow = new ClaimFlow(this);
    /** 扭花与扭牌 */
    final NiuFlow niuFlow = new NiuFlow(this);
    /** 吃碰杠胡的响应窗口 */
    final ResponseFlow responseFlow = new ResponseFlow(this);
    /** 摸牌与出牌 */
    final TurnFlow turnFlow = new TurnFlow(this);
    /** 电脑出手与超时托管 */
    final AiFlow aiFlow = new AiFlow(this);

    Wall wall;
    Phase phase = Phase.FINISHED;
    int dealerSeat;
    int currentSeat;
    int hunCode = -1;
    TileItem hunIndicator;
    /** 翻开的查混牌所在墩位（0 = 庄家面前第一墩，按摸牌顺序数），-1 表示没有 */
    int hunSlot = -1;
    /** 摇骰定混的两颗骰子点数（点数之和 = 从牌尾往前数的叠数） */
    int hunDiceA;
    int hunDiceB;
    /** 定混重摇了几次（翻到花牌不算，要放回去重摇） */
    int hunRerolls;
    /**
     * 本局摇骰定混走完了没有——扭牌的前置条件。
     * <player>
     * 抓完牌到摇完混之间是 {@link Phase#ROLL_HUN}，庄家还没把骰子摇完、混牌还没翻出来，
     * 牌局不算正式开打，这时候谁（包括电脑）都不能扭牌、不能续扭。
     * 没启用混牌时不用摇，进了庄家回合就等于定过混了。
     */
    boolean hunRolled;
    /**
     * 电脑动手前额外要等的毫秒数（一次性的，等完就清）。
     * <player>
     * 摇完混那一下前端还要播「转骰子 → 亮点数 → 翻混牌」的过场，后端不等就会
     * 出现骰子还在转、电脑已经把四风扭出去了。所以这一手给 AI 加一点等待。
     */
    long aiDelayBoostMs;

    /** 开门：庄家先摇骰，按出牌顺序数到的那一家（它再摇一次），牌墙从这家的墙开始抓 */
    int openSeat = -1;
    /** 庄家第一把骰子 */
    int openDiceA;
    int openDiceB;
    /** 开门家（二次摇骰的那一家）的第二把骰子 */
    int dealDice2A;
    int dealDice2B;
    /** 开门第一把骰子亮出来了没：两把骰子分开播，一把播完再摇第二把 */
    boolean openDice1Shown;
    /** 开门第二把骰子亮出来了没 */
    boolean openDice2Shown;
    /** 摇骰开门的日志有没有写过：等玩家真的投了骰子再写，别提前剧透 */
    boolean dealDice1Logged;
    boolean dealDice2Logged;
    /** 两把骰子合计 = 从开门家门前数过去的叠数（这几叠留在牌尾），牌头从第 total+1 叠开始 */
    int dealTotalStacks;
    /** 发牌计划：一批 = {发给谁, 几张, 是不是跳牌那一批}，一批一批地发才看得见过程 */
    final List<int[]> dealPlan = new ArrayList<>();
    int dealStep;
    /** 这一批发给了谁、发了几张：前端据此把牌飞给对应那家 */
    int dealSeat = -1;
    int dealBatch;
    /** 庄家跳牌抓在手里的第 14 张（发牌走完再交给 lastDrawTile） */
    TileItem dealerExtraTile;

    TileItem lastDiscardTile;
    int lastDiscardSeat = -1;
    /**
     * 本局所有弃牌，按打出的先后排成一条线，不区分座位。
     *
     * 前端不再把四家的牌河摊在四个方向（手机横屏上左右两侧根本看不全），
     * 改成一个中央公共牌河，所以需要这条不分座位的顺序。
     * 被吃碰杠要走的那张会由 ClaimFlow 从这里同步撤掉。
     */
    public final List<TileItem> discardLine = new ArrayList<>();
    TileItem lastDrawTile;
    boolean lastDrawFromGang;
    int lastGangSeat = -1;
    /** 扭牌后紧接着的那手出牌，其他玩家只能碰/杠/胡，不能吃 */
    boolean noChiOnDiscard;
    /**
     * 本局是否已经有人打出过牌（牌海里有牌）。
     * <player>
     * 只作状态记录：扭牌能不能开新组看的是<b>这个人自己</b>还没出过牌（{@code GamePlayer.firstDraw}），
     * 不是看牌海里有没有牌——否则刚吃碰完那一手就扭不了了。
     */
    boolean anyDiscard;

    /** 结算后亮牌用的手牌快照（座位 → 手牌，接炮胡的那张也算进去） */
    public final Map<Integer, List<TileItem>> revealHands = new LinkedHashMap<>();
    /** 本局各家胡牌时的那张牌（接炮的那张不在手里，亮牌时要补上） */
    public final Map<Integer, TileItem> winTiles = new LinkedHashMap<>();

    final List<String> logs = new ArrayList<>();

    /**
     * @param firstDealDelayMs 开局摇骰动画要播多久才抓第一把牌（毫秒，0 = 用默认值）；
     *                         开桌那局还要先播定庄骰，等得久一点，不然抓牌过程全被骰子盖住了
     */
    public synchronized void start(int dealerSeat, boolean huangZhuangDouble, long firstDealDelayMs) {
        this.dealerSeat = dealerSeat;
        this.currentSeat = dealerSeat;
        this.huangZhuangDoubleActive = huangZhuangDouble;
        this.result = null;
        this.pending = null;
        this.anyDiscard = false;
        this.revealHands.clear();
        this.winTiles.clear();
        this.logs.clear();
        this.replay.clear();
        this.discardLine.clear();
        for (GamePlayer player : players) {
            player.getHand().clear();
            player.getFlowers().clear();
            player.getFlowersOut().clear();
            player.getMelds().clear();
            player.getDiscards().clear();
            player.setTing(false);
            player.setTingLocked(false);
            player.setDrawnOnce(false);
            player.setScore(0);
            player.setFlowerScore(0);
            player.setGangScore(0);
            player.setFirstDraw(true);
        }
        wall = new Wall(random);
        // 开局先摇两把骰子：庄家摇 → 数到的那家再摇 → 两把合计就是从开门家门前数过去的叠数
        dealFlow.rollDealDice();
        // 数过去的那几叠是留墩（牌尾），牌头从第 N+1 叠开始：把牌墙转一下，让牌头就是列表第 0 张，
        // 之后正面摸牌照旧从第 0 张走，留墩自然落在牌尾那一边（杠补牌就从这头往回取）
        wall.skipFrontStacks(dealTotalStacks);
        // 摇骰定混不在发牌时摇：抓完牌由庄家摇，每局重新摇，混牌位置每局都不一样
        hunDiceA = 0;
        hunDiceB = 0;
        hunRerolls = 0;
        hunIndicator = null;
        hunCode = -1;
        hunSlot = -1;
        // 摇混是抓完牌以后的事：这之前不许扭牌（见 hunRolled 的说明）
        hunRolled = false;
        aiDelayBoostMs = 0;
        settings.setHunCode(-1);
        lastDrawTile = null;
        lastDrawFromGang = false;
        lastGangSeat = -1;
        dealerExtraTile = null;
        deadline = 0;
        phase = Phase.DEAL;
        currentSeat = dealerSeat;
        turnToken++;
        dealFlow.runDeal(firstDealDelayMs);
    }
    int turnToken;
    long deadline;
    /** 轮到人动手的兜底秒数，取房间规则里的 turnSeconds（设置页 5~60，默认 15）。 */
    int actionTimeoutSeconds = 15;
    /**
     * 现在桌上还剩几个真人。
     * <player>
     * 倒计时本来是给联机用的——一个人愣住，别让另外三个真人干等。
     * 桌上只剩一个真人（单机，或联机里别人都退了）时，等多久都不会拖住别人，
     * 就不该替他动手：老人看一眼牌型、想一下打哪张，牌自己飞出去了。
     * <player>
     * BUG-068：这里必须**每拍现算**，不能像 2.0.122 那样在构造时数一次就定死——
     * 联机退到只剩一个人时，{@code setAi(true)} 是后来才发生的，快照判断会一直当「还有同桌」，
     * 15 秒照样抢牌。座位表里的 {@link GamePlayer} 就是 Room 那四个对象，改了就立刻反映过来。
     *
     * @return 桌上活着的真人不超过一个
     */
    boolean singleHumanNow() {
        int humans = 0;
        for (GamePlayer player : players) {
            if (player != null && !player.isAi()) {
                humans++;
            }
        }
        return humans <= 1;
    }
    boolean aiPumping;
    /**
     * BUG-070：单机等真人等到 3 分钟还没动静时，交给房间去「转托管」。
     * <player>以前这里直接替他随机打一张 —— 人回来发现牌自己飞了，还每次只走一步，
     * 卡一整局。现在只负责喊一声，托管、扣分口径、收回都由 Room 管。
     * 没接这个回调（单测里直接开 Game）时仍退回原来的随机打一张。
     */
    public IntConsumer idleTakeover;
    /** 是否为开局第一巡（用于天胡判定） */
    boolean firstTurnOfGame;

    /**
     * 与 Room 共用的锁对象：所有写 Game 状态的入口都必须 synchronized(lock)
     */
    public final Object lock;
    GameResult result;
    boolean huangZhuangDoubleActive;
    public Pending pending;

    /**
     * O-02：每座上一回算听牌用的「手牌指纹」，以及那次算出来的结果。
     * <player>
     * 状态接口 380ms 一帧，每帧都要问「打哪张能听、听什么牌」，可真正变的只有摸牌 / 出牌那一下。
     * {@link HandAnalyzer#tingTiles} 要枚举一遍拆解，四家轮询时就是白烧 CPU。
     * 这里按「手牌编码 + 牌 id + 副露 + 花牌 + 已出牌张数 + 扣听状态 + 混牌 + 规则开关」算一个指纹，
     * 指纹没变就直接把上次的结果给出去，变了才重算。
     */
    private final long[] tingFingerprint = new long[4];
    private final boolean[] tingCached = new boolean[4];
    @SuppressWarnings("unchecked")
    private final List<Map<String, Object>>[] tingCache = new List[4];

    public Game(GameSettings settings, List<GamePlayer> playerList, Random random,
                ScheduledExecutorService scheduler, long aiDelayMs, Object sharedLock) {
        // BUG-020：以前直接持有房间那份 settings 的引用，局内 setHunCode 会写回房间配置，
        // 下一局开局前房间读到的还是上一局的混牌。这里拿一份自己的副本，局内怎么改都不外溢。
        this.settings = settings == null ? new GameSettings() : settings.copy();
        this.players.addAll(playerList);
        this.random = random == null ? new Random() : random;
        this.scheduler = scheduler;
        this.aiDelayMs = aiDelayMs;
        this.actionTimeoutSeconds = Math.max(1, settings.getTurnSeconds());
        this.deadline = 0;
        // O2: 与 Room 共用一把锁 — Room 的 HTTP 请求入口用 synchronized(Room.this)，
        // Game 的 scheduler 回调（AI 决策、超时自动过、发牌节奏）用 synchronized(lock)，
        // 两边必须互斥，否则 HTTP 请求和后台线程可能同时改 Game 状态
        this.lock = sharedLock == null ? this : sharedLock;
    }

    /**
     * 庄家摇两颗骰子定混：点数之和就是从牌尾往回数的叠数，翻出那张牌决定混牌。
     * 每局都重新摇，翻牌位置每局都不一样。
     */
    void doRollHun(int seat) {
        int rerolls = 0;
        int stacks = 0;
        int back = 0;
        hunIndicator = null;
        // 翻到花牌不能定混：把翻开的牌放回牌墙重摇，一直摇到翻开的不是花牌为止
        // （整副牌只有春夏两张花牌，翻不出别的结果）
        // 加安全上限 MAX_REROLLS，避免极端情况无限循环卡死摸牌流程
        final int MAX_REROLLS = 500;
        int totalRolls = 0;
        while (totalRolls++ < MAX_REROLLS) {
            hunDiceA = random.nextInt(6) + 1;
            hunDiceB = random.nextInt(6) + 1;
            stacks = hunDiceA + hunDiceB;
            int liveStacks = Math.max(1, (wall.remaining() + 1) / 2);
            // 点数不能超过牌墙里还剩的叠数（牌墙摸得差不多时才可能撞上）
            back = Math.max(1, Math.min(stacks, liveStacks));
            TileItem flipped = wall.flipFromTail(back);
            if (flipped == null) {
                break;
            }
            if (!Wall.canBeHunIndicator(flipped.getCode())) {
                wall.undoFlip();
                rerolls++;
                log("摇出 " + hunDiceA + " + " + hunDiceB + " = " + stacks + "，翻开「" + flipped.name()
                        + "」是花牌，不能拿来定混，重摇");
                continue;
            }
            hunIndicator = flipped;
            break;
        }
        hunRerolls = rerolls;
        hunCode = hunIndicator == null ? -1 : Wall.hunOf(hunIndicator.getCode());
        settings.setHunCode(hunCode);
        // 墩位由牌墙自己算：翻开的牌留在墙上，按「摸牌顺序」数它在第几叠，前端据此摆牌
        hunSlot = hunIndicator == null ? -1 : wall.getFlippedSlot();
        log("庄家 " + players.get(seat).getName() + " 摇骰定混：" + hunDiceA + " + " + hunDiceB + " = " + stacks
                + "，从牌尾往回数第 " + back + " 叠，翻开「"
                + (hunIndicator == null ? "无" : hunIndicator.name()) + "」，混牌为「"
                + (hunCode < 0 ? "无" : Tile.name(hunCode)) + "」"
                + (rerolls > 0 ? "（花牌不作数，重摇了 " + rerolls + " 次）" : ""));
        // 混牌定下来之后先看一遍：抓牌时就攥着四张混的人，当场胡牌收局
        for (GamePlayer pl : players) {
            if (settleFourHun(pl.getSeat())) {
                return;
            }
        }
        phase = Phase.TURN;
        pending = null;
        // 前端还要播「转骰子 → 亮出点数 → 翻混牌」这段过场（转约 1.2 秒、亮了再停 1.6 秒），
        // 电脑等它播完再动手，不然骰子还在转，四风已经扭出门前了
        aiDelayBoostMs = HUN_ANIM_MS;
        // 庄家起手已经是 14 张，摇完混直接开牌，不再摸牌
        enterDealerTurn();
    }

    /* ------------------------------------------------------------------ */
    /* 开局                                                                 */
    /* ------------------------------------------------------------------ */

    public synchronized void start(int dealerSeat, boolean huangZhuangDouble) {
        start(dealerSeat, huangZhuangDouble, 0);
    }

    /** extra 为 null 表示自摸（牌已在手中）；否则为别人打出的牌 */
    public WinInfo checkWinWith(int seat, TileItem extra, boolean selfDraw, boolean qiangGang) {
        return checkWinWith(seat, extra, selfDraw, qiangGang, settings);
    }


    /**
     * 真人点了「投骰子」：开局的等待到此为止，骰子动画播 {@code animMs} 之后开始抓牌。
     *
     * @param animMs 骰子动画要播多久（毫秒）；开桌那局先播定庄再播开门，比平时长
     */
    public synchronized void ackRollDice(long animMs) {
        dealFlow.startDealNow(animMs);
    }

    /**
     * 中途散场：玩家退出、房间没人了，把牌局直接摁成已结束。
     * <player>
     * 不摁的话电脑还会按自己的节拍一直打下去（前台早就没人看了），
     * 白白占着调度线程；phase 一旦是 FINISHED，后续的调度全都自己作废。
     */
    public synchronized void abort() {
        this.phase = Phase.FINISHED;
    }

    /**
     * 散场前把没打完的这局结掉（BUG-046）：房间没了也得把局内的花分、杠分、当前进出落进账本。
     * <player>
     * 已经结束的局不重复结算——{@link #abort()} 之后再调也不会多算一次分。
     *
     * @param summary 结算说明，例如「房间散场，本局按荒庄结算」
     */
    public synchronized void settleForClose(String summary) {
        if (phase == Phase.FINISHED) {
            return;
        }
        settleFlow.settleForClose(summary);
    }

    /**
     * 开门第一把（庄家摇的两颗）摇出来了：亮给前端，让它把这一把播出去。
     * <player>
     * 两把骰子是两个人摇的，得一把一把亮——庄家摇完先看第一把数到哪家，
     * 那家再摇第二把，不能一把点完两把骰子一起蹦出来。
     */
    public synchronized void revealOpenDice1() {
        if (openSeat < 0 || openDice1Shown) {
            return;
        }
        openDice1Shown = true;
        dealFlow.logDealDice1();
    }

    /** 开门第二把（数到的那家摇的两颗）摇出来了：亮给前端，两把凑齐才好念口诀 */
    public synchronized void revealOpenDice2() {
        if (openSeat < 0 || openDice2Shown) {
            return;
        }
        openDice2Shown = true;
        dealFlow.logDealDice2();
    }

    /**
     * 真人还没投骰：先按住别抓牌，等 {@link #ackRollDice} 再开抓。
     * <player>
     * 开局和「每局开门」都要玩家自己点骰子，谁点之前牌都不能动——
     * 否则玩家还在看提示，牌墙已经少了一半。
     */
    public synchronized void holdDeal() {
        dealFlow.holdDeal();
    }

    /**
     * 庄家起手 14 张直接开牌：第 14 张是跳牌时抓在手里的，
     * 不能再摸一张（会变 15 张的相公），所以这里不走 beginTurn。
     */
    void enterDealerTurn() {
        GamePlayer player = players.get(dealerSeat);
        currentSeat = dealerSeat;
        pending = null;
        lastGangSeat = -1;
        lastDrawFromGang = false;
        // 走到这里牌局才算正式开打：混牌已经翻出来了（没启用混牌就不用摇），
        // 从这一手起才允许扭牌
        hunRolled = true;
        player.sortHand();
        phase = Phase.TURN;
        turnToken++;
        log(player.getName() + " 起手 14 张，开牌");
        // 天胡：庄家起手 14 张就成胡（drawnOnce 在这里还是 false，检查完再置 true，
        // 之后再胡就是普通的自摸/接炮，不会重复算天胡）
        if (firstTurnOfGame) {
            firstTurnOfGame = false;
            WinInfo tianHu = checkWinWith(dealerSeat, null, true, false);
            if (tianHu.isWin()) {
                settleFlow.settleHu(single(dealerSeat), -1, null, false);
                return;
            }
        }
        player.setDrawnOnce(true);
        aiFlow.scheduleTimeout();
        aiFlow.maybeTriggerAi();
    }

    /**
     * BUG-070 / BUG-051：某一家刚被转托管（掉线 / 长时间不动）。
     * <player>Room 把座位的 {@code ai} 打开以后调一下这个：清了等待中的倒计时，
     * 按「电脑要动」重排一只，牌桌接着往下打，别卡在「等他出牌」。
     */
    public void onSeatTakenOver() {
        synchronized (lock) {
            if (phase == Phase.FINISHED) {
                return;
            }
            aiFlow.scheduleTimeout();
            aiFlow.maybeTriggerAi();
        }
    }

    /**
     * BUG-051：托管的人回来了，座位刚还给他。
     * <player>只把计时重置成正常的人手节奏（没人替他动手），牌面一张不动。
     */
    public void onSeatReclaimed() {
        synchronized (lock) {
            if (phase == Phase.FINISHED) {
                return;
            }
            aiFlow.scheduleTimeout();
        }
    }
    /**
     * 前端又来拉状态了（单机推送时 4 秒一次）。
     * <player>
     * 2026-12-07：单机局也读 15 秒，但只对「正在看牌」的人读——切后台时 AiFlow 不排表，
     * deadline 会过期停在那儿。人回来这一下要把读秒续上，否则牌桌会一直停在
     * 「轮到你出牌」等 3 分钟兜底。表还在走（deadline 未到）就什么都不做，别把数字顶回 15。
     */
    public void onClientSeen() {
        synchronized (lock) {
            if (phase == Phase.FINISHED || deadline > System.currentTimeMillis()) {
                return;
            }
            aiFlow.scheduleTimeout();
        }
    }

    /**
     * 等待中的响应窗口 — public 便于 RoomSnapshot 跨包 restore
     */
    public static class Pending {
        public int discardSeat;
        public TileItem tile;
        public Map<Integer, Set<Action.Type>> options = new LinkedHashMap<>();
        public Map<Integer, Action.Type> responses = new LinkedHashMap<>();
        public Map<Integer, Integer> chiChoices = new LinkedHashMap<>();
        public boolean qiangGang;
        public int gangSeat = -1;
        public int code;
    }




    /* ------------------------------------------------------------------ */
    /* 胡牌判定                                                             */
    /* ------------------------------------------------------------------ */

    /**
     * 用指定的一份规则判定能不能胡——{@link #winBlockHint} 靠它「把卡胡的开关先关掉」再看牌型成没成。
     */
    private WinInfo checkWinWith(int seat, TileItem extra, boolean selfDraw, boolean qiangGang,
                                 GameSettings st) {
        GamePlayer player = players.get(seat);
        List<TileItem> all = new ArrayList<>(player.getHand());
        if (extra != null) {
            all.add(extra);
        }
        WinContext ctx = WinContext.of(all, player.getMelds(), st);
        ctx.setSelfDraw(selfDraw);
        // 天胡 / 地胡都看「本人第一手、还没打出过牌」：中间扭牌（扭花、四风、幺鸡东南、中发白）
        // 不算破坏——庄家起手先扭再胡照样是天胡，闲家摸第一张先扭再胡照样是地胡。
        // 吃、碰、杠不算：亮出这些副露就已经不是起手这一手了。
        boolean firstHand = player.isFirstDraw() && niuOnly(player);
        ctx.setTianHu(seat == dealerSeat && firstHand);
        ctx.setDiHu(seat != dealerSeat && selfDraw && firstHand);
        ctx.setGangShangHua(selfDraw && lastGangSeat == seat);
        ctx.setHaiDiLao(selfDraw && wall != null && wall.remaining() == 0);
        ctx.setQiangGangHu(qiangGang);
        ctx.setKouTingHu(player.isTing());
        ctx.setHuangZhuangDouble(huangZhuangDoubleActive);
        // 手把一：4 组副露后手中只剩一张单吊
        boolean shouBaYi = player.getMelds().size() == 4
                && (selfDraw ? player.getHand().size() == 2 : player.getHand().size() == 1);
        ctx.setShouBaYi(shouBaYi);
        return HandAnalyzer.evaluate(ctx);
    }

    /**
     * 「牌都配齐了，怎么还胡不了？」——规则开关卡住时给一句大白话。
     * <player>
     * 只在轮到自己、摸完牌还没出的这一手提示。做法是先把「平度 8 张」「258 做将」
     * 两个开关依次关掉再看牌型成没成：牌型本来就没成（离胡还远）就什么都不说，
     * 免得每一手都报「还差几张」；成牌了才说明是哪个开关卡住的、还差多少。
     *
     * @param seat 座位
     * @return 提示文案；不该提示或没有可提示的返回 {@code null}
     */
    public String winBlockHint(int seat) {
        if (settings == null || phase != Phase.TURN || seat != currentSeat) {
            return null;
        }
        if (!settings.isPingDu8() && !settings.isRequire258()) {
            return null;
        }
        GamePlayer player = players.get(seat);
        // 只在 14-3n 张（摸完还没出）这一刻说得清；扣听之后整手锁死，也不用再提示
        if (player.isTing() || player.getHand().size() % 3 != 2) {
            return null;
        }
        if (checkWinWith(seat, null, true, false).isWin()) {
            return null;
        }
        GameSettings relaxed = settings.copy();
        relaxed.setPingDu8(false);
        relaxed.setRequire258(false);
        if (!checkWinWith(seat, null, true, false, relaxed).isWin()) {
            return null;
        }
        // 先只把平度 8 张放回去：还是胡不了，就是它卡的
        if (settings.isPingDu8()) {
            relaxed.setPingDu8(true);
            if (!checkWinWith(seat, null, true, false, relaxed).isWin()) {
                return pingDu8Hint(player);
            }
            relaxed.setPingDu8(false);
        }
        // 剩下只可能是 258 做将：别的都配齐了，就差一对 2/5/8
        return "258 做将：牌型已配齐，就差一对 2/5/8";
    }

    /**
     * 平度 8 张还差几张：混牌按万能牌补到最多的那门花色上，口径与 HandAnalyzer 一致
     */
    private String pingDu8Hint(GamePlayer player) {
        // counts 里混牌还按牌面记着，先排掉，免得跟下面「混牌补一张」重复算
        int[] all = player.counts(hunExcludeCode());
        for (Meld meld : player.getMelds()) {
            for (TileItem tileitem : meld.getTiles()) {
                if (!Tile.isFlower(tileitem.getCode())) {
                    all[tileitem.getCode()]++;
                }
            }
        }
        int[] suitCount = new int[3];
        for (int tileKindIndex = 0; tileKindIndex < 27; tileKindIndex++) {
            suitCount[tileKindIndex / 9] += all[tileKindIndex];
        }
        int best = 0;
        for (int diceNo = 1; diceNo < 3; diceNo++) {
            if (suitCount[diceNo] > suitCount[best]) {
                best = diceNo;
            }
        }
        int most = suitCount[best] + player.hunCount(hunExcludeCode());
        if (most >= 8) {
            return null;
        }
        return "平度 8 张：" + SUIT_NAMES[best] + "才 " + most + " 张，还差 " + (8 - most) + " 张";
    }

    void log(String text) {
        log(text, "LOG");
    }

    /**
     * 记一条日志，并给这一步打上动作类型。
     * <player>类型只给回放定位用（BUG-064）：出牌 = DISCARD，其余走 LOG。
     */
    void log(String text, String kind) {
        logs.add(text);
        if (logs.size() > 300) {
            logs.remove(0);
        }
        snapshot(text, kind);
    }

    /** 副露里只有扭牌（四风 / 幺鸡东南 / 中发白），没有吃、碰、杠 */
    private static boolean niuOnly(GamePlayer player) {
        for (Meld meld : player.getMelds()) {
            if (!meld.isNiu()) {
                return false;
            }
        }
        return true;
    }

    /**
     * 四混满贯：手里攥着四张混牌直接胡牌、本局立刻结束（按自摸算）。
     * <player>
     * 混牌只能自己摸到手（不能被吃碰杠、也没人会打出来），所以不存在接炮；
     * 摸到第四张的那一刻就收牌，不用等凑成 14 张，也不看平度8。
     *
     * @param seat 要检查的座位
     * @return 真的结算了四混满贯就给 true
     */
    boolean settleFourHun(int seat) {
        GamePlayer player = players.get(seat);
        if (phase == Phase.FINISHED || !settings.isHunEnabled() || hunCode < 0
                || player.hunCount(hunCode) < 4) {
            return false;
        }
        log(player.getName() + " 手里四张混牌，四混满贯直接胡牌");
        settleFlow.settleHu(single(seat), -1, null, false);
        return true;
    }

    /* ------------------------------------------------------------------ */
    /* 操作入口                                                             */
    /* ------------------------------------------------------------------ */

    public synchronized boolean act(int seat, Action action) {
        if (phase == Phase.FINISHED || action == null || action.getType() == null) {
            return false;
        }
        if (phase == Phase.ROLL_HUN) {
            if (seat != currentSeat || action.getType() != Action.Type.ROLL_HUN) {
                return false;
            }
            turnToken++;
            doRollHun(seat);
            return true;
        }
        if (phase == Phase.TURN) {
            if (seat != currentSeat) {
                return false;
            }
            return turnFlow.handleTurnAction(players.get(seat), action);
        }
        return responseFlow.handleResponseAction(seat, action);
    }

    /**
     * 状态序号：引擎每推进一步（发牌/出牌/响应/扭/结算）turnToken 都会 ++。
     * 单机 WebSocket 推送靠它识别「牌局变了」，不用在每个推进点再埋一遍钩子。
     */
    public int stateSeq() {
        return turnToken;
    }

    boolean isHunCode(int code) {
        return settings.isHunEnabled() && code == hunCode;
    }

    /** 混牌编码（没启用混牌时 -1） */
    int hunExcludeCode() {
        return settings.isHunEnabled() ? hunCode : -1;
    }

    /**
     * 手牌计数，但**混牌不算**：混牌不能参与吃、碰、杠，连当它牌面上的那张牌都不行。
     * 算胡牌、算向听还是用 counts()，混牌在那里是万能牌。
     */
    int[] claimCounts(GamePlayer player) {
        return player.counts(hunExcludeCode());
    }

    boolean hasPeng(GamePlayer player, int code) {
        for (Meld meld : player.getMelds()) {
            if (meld.getType() == MeldType.PENG && meld.code() == code) {
                return true;
            }
        }
        return false;
    }


    /* ------------------------------------------------------------------ */
    /* 前端所需的可选操作                                                    */
    /* ------------------------------------------------------------------ */

    public Set<Action.Type> currentOptions(int seat) {
        Set<Action.Type> set = new LinkedHashSet<>();
        if (phase == Phase.FINISHED) {
            return set;
        }
        if (phase == Phase.ROLL_HUN) {
            if (seat == currentSeat) {
                set.add(Action.Type.ROLL_HUN);
            }
            return set;
        }
        if (phase == Phase.TURN && seat == currentSeat) {
            GamePlayer player = players.get(seat);
            set.add(Action.Type.DISCARD);
            // 胡只认自摸，而且必须是「这一巡刚摸过牌」。
            // 碰 / 吃 完是没法摸牌、只能出牌的一手（ClaimFlow 里 lastDrawTile 已清空），
            // 那种状态即便牌型凑齐了也不给胡按钮——碰就是碰，碰完出牌。
            if (lastDrawTile != null && checkWinWith(seat, null, true, false).isWin()) {
                set.add(Action.Type.HU);
            }
            if (!anGangCodes(seat).isEmpty()) {
                set.add(Action.Type.AN_GANG);
            }
            if (!buGangCodes(seat).isEmpty()) {
                set.add(Action.Type.BU_GANG);
            }
            if (!player.getFlowers().isEmpty()) {
                set.add(Action.Type.NIU_HUA);
            }
            // 扭牌：本人本局还没出过牌才能开新组（别人出过牌不影响）
            set.addAll(niuFlow.niuOptions(seat));
            // 续扭：已经出过牌也不要紧，摸到之前扭出去的那张就能接着扭
            if (!niuFlow.niuMoreCodes(seat).isEmpty()) {
                set.add(Action.Type.NIU_MORE);
            }
            // 扣听：这手牌得真有几张能听才亮按钮，别让人点了才发现无听可扣
            if (settings.isKouTing() && !player.isTing() && !tingDiscardIds(seat).isEmpty()) {
                set.add(Action.Type.TING);
            }
        } else if (pending != null && pending.options.containsKey(seat) && !pending.responses.containsKey(seat)) {
            set.addAll(pending.options.get(seat));
            set.add(Action.Type.PASS);
        }
        return set;
    }

    /** 手里能续扭的牌面（扭牌细节在 {@link NiuFlow}） */
    public List<Integer> niuMoreCodes(int seat) {
        return niuFlow.niuMoreCodes(seat);
    }

    public List<Integer> anGangCodes(int seat) {
        List<Integer> codes = new ArrayList<>();
        if (phase != Phase.TURN || seat != currentSeat) {
            return codes;
        }
        GamePlayer player = players.get(seat);
        // 扣听的玩家手牌已经扣倒锁死，不能再杠
        if (player.isTingLocked()) {
            return codes;
        }
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            if (isHunCode(code)) {
                continue;
            }
            if (player.countCode(code) == 4) {
                codes.add(code);
            }
        }
        return codes;
    }

    public List<Integer> buGangCodes(int seat) {
        List<Integer> codes = new ArrayList<>();
        if (phase != Phase.TURN || seat != currentSeat) {
            return codes;
        }
        GamePlayer player = players.get(seat);
        // 扣听的玩家手牌已经扣倒锁死，不能再杠
        if (player.isTingLocked()) {
            return codes;
        }
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            if (isHunCode(code)) {
                continue;
            }
            if (player.countCode(code) >= 1 && hasPeng(player, code)) {
                codes.add(code);
            }
        }
        return codes;
    }

    /**
     * 手里哪几张牌打出去能扣听（听牌）。
     * <player>
     * 前端拿到这个列表后，按玩家**当前选中的那张牌**决定「扣听」按钮亮不亮——
     * 以前是「只要够 14 张就敢把按钮亮出来」，点了才发现不听牌，白点一次。
     * <player>
     * O-02：这里不再自己算一遍，直接取 {@link #tingHints} 的结论——两张表本来就要求逐条对得上，
     * 各算一遍既费 CPU 又容易算出两份不一样的结果。
     *
     * @return 能用来扣听的牌 id（空表示这手牌怎么打都不听）
     */
    public List<Integer> tingDiscardIds(int seat) {
        List<Map<String, Object>> hints = tingHints(seat);
        List<Integer> ids = new ArrayList<>(hints.size());
        for (Map<String, Object> map : hints) {
            Object id = map.get("tileId");
            if (id instanceof Integer) {
                ids.add((Integer) id);
            }
        }
        return ids;
    }

    /**
     * 算这一座的手牌指纹（O-02 缓存键）。
     * <player>
     * 只认会影响听牌结论的东西：手牌（编码 + 牌 id）、花牌、副露、已经出过几张牌、
     * 有没有扣听、混牌是哪张、以及几条规则开关。手牌顺序变了也算变，
     * 宁可多重算一次，也不要把上一手的提示留在屏幕上。
     *
     * @param seat 座位
     * @return 64 位指纹
     */
    private long tingFingerprintOf(int seat) {
        GamePlayer player = players.get(seat);
        long fp = 1125899906842597L;
        fp = fp * 31 + phase.ordinal();
        fp = fp * 31 + currentSeat;
        fp = fp * 31 + seat;
        fp = fp * 31 + hunCode;
        fp = fp * 31 + (settings.isKouTing() ? 1 : 0);
        fp = fp * 31 + (settings.isRequire258() ? 1 : 0);
        fp = fp * 31 + (settings.isPingDu8() ? 1 : 0);
        fp = fp * 31 + (settings.isSelfDrawOnly() ? 1 : 0);
        fp = fp * 31 + (settings.isHunEnabled() ? 1 : 0);
        fp = fp * 31 + (settings.isAllowChi() ? 1 : 0);
        fp = fp * 31 + (player.isTing() ? 1 : 0);
        fp = fp * 31 + (player.isTingLocked() ? 1 : 0);
        fp = fp * 31 + player.getDiscards().size();
        fp = fp * 31 + player.getFlowers().size();
        for (TileItem tileitem : player.getHand()) {
            fp = fp * 31 + tileitem.getCode();
            fp = fp * 31 + tileitem.getId();
        }
        for (Meld meld : player.getMelds()) {
            fp = fp * 31 + meld.getType().ordinal();
            fp = fp * 31 + meld.getFromSeat();
            for (TileItem tileitem : meld.getTiles()) {
                fp = fp * 31 + tileitem.getCode();
            }
        }
        return fp;
    }

    /**
     * 每张能扣听的牌分别听什么。
     * <player>
     * {@link #tingDiscardIds} 只回答「哪几张打完能听」，这里再补上「听哪些牌、听几张」，
     * 前端据此给玩家提示——新手最痛的就是不知道该打哪张才听。
     * 判据与 {@link #canTingOnDiscard} 完全一致，两处结果必须对得上。
     * <player>
     * O-02：结果按手牌指纹缓存，同一手牌反复轮询只算一次。
     *
     * @return 每项 {tileId, tileCode, waits(牌面编码列表), names(中文名列表), count}
     */
    public List<Map<String, Object>> tingHints(int seat) {
        GamePlayer player = players.get(seat);
        if (!settings.isKouTing() || phase != Phase.TURN || seat != currentSeat) {
            return new ArrayList<>();
        }
        if (player.isTing() || !player.getDiscards().isEmpty()) {
            return new ArrayList<>();
        }
        if (player.getFlowers().size() == 1 || player.getHand().size() % 3 != 2) {
            return new ArrayList<>();
        }
        long fp = tingFingerprintOf(seat);
        if (tingCached[seat] && tingFingerprint[seat] == fp) {
            return tingCache[seat];
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (TileItem tileitem : player.getHand()) {
            if (Tile.isFlower(tileitem.getCode())) {
                continue;
            }
            int[] counts = player.counts();
            if (counts[tileitem.getCode()] <= 0) {
                continue;
            }
            counts[tileitem.getCode()]--;
            List<Integer> raw = HandAnalyzer.tingTiles(
                    counts, player.getFlowers().size(), player.getMelds(), 0, settings);
            // BUG-022：混牌能顶多个位，同一张听牌会被多条路径算出来，
            // 不去重前端就列成「5条 5条」。按编码去重，保持顺序。
            List<Integer> waits = new ArrayList<>(new LinkedHashSet<>(raw));
            if (waits.isEmpty()) {
                continue;
            }
            List<String> names = new ArrayList<>();
            for (int code : waits) {
                names.add(Tile.name(code));
            }
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("tileId", tileitem.getId());
            map.put("tileCode", tileitem.getCode());
            map.put("waits", waits);
            map.put("names", names);
            map.put("count", waits.size());
            out.add(map);
        }
        tingFingerprint[seat] = fp;
        tingCache[seat] = out;
        tingCached[seat] = true;
        return out;
    }

    /**
     * 打掉这张牌之后是不是听牌——扣听唯一的判据（按钮亮不亮、能不能真扣，都用这一个）。
     */
    public boolean canTingOnDiscard(int seat, TileItem tile) {
        if (!settings.isKouTing() || tile == null || Tile.isFlower(tile.getCode())) {
            return false;
        }
        GamePlayer player = players.get(seat);
        if (player.isTing()) {
            return false;
        }
        // 青岛规矩：扣听只在自己「一张牌都还没打出过」的时候开一次——
        // 扣听这一下打出去的，就是自己的第一手牌。起手先扭花、扭东南西北都不算出牌
        // （扭牌见 NiuFlow.niuOptions，不进 discards），扭完照样能扣；
        // 只要已经打出过一张，那就已经是第二手了，往后一律不给扣。
        if (!player.getDiscards().isEmpty()) {
            return false;
        }
        // 手里只剩一张花牌时怎么打都胡不了（花牌进不了牌型，又没有第二张配成将），
        // 别把「扣听」亮给这种手牌；两张花是一对将，照常能听
        if (player.getFlowers().size() == 1) {
            return false;
        }
        // 14-3n 张才谈得上扣听（摸完牌、还没出牌的那一刻）
        if (player.getHand().size() % 3 != 2) {
            return false;
        }
        int[] counts = player.counts();
        if (counts[tile.getCode()] <= 0) {
            return false;
        }
        counts[tile.getCode()]--;
        // counts 里混牌是按牌面记着的（只排除花牌），buildContext 会自己把混牌挑出来
        // 记进 hunCount，所以这里不用再单独传混牌张数
        return !HandAnalyzer.tingTiles(counts, player.getFlowers().size(), player.getMelds(), 0, settings).isEmpty();
    }

    /** 当前可以吃的组合（每项是两张手牌的编码） */    public List<int[]> chiOptions(int seat) {
        List<int[]> result = new ArrayList<>();
        if (pending == null || !pending.options.containsKey(seat)
                || !pending.options.get(seat).contains(Action.Type.CHI)) {
            return result;
        }
        return HandShape.chiCombinations(claimCounts(players.get(seat)), pending.code);
    }

    /** 玩家当前是否在等待操作 */
    public boolean isWaitingFor(int seat) {
        return !currentOptions(seat).isEmpty();
    }

    public GamePlayer playerOf(int seat) {
        return players.get(seat);
    }

    /** 响应窗口中被打出的牌（-1 表示无） */
    public int pendingCode() {
        return pending == null ? -1 : pending.code;
    }

    public int pendingDiscardSeat() {
        return pending == null ? -1 : pending.discardSeat;
    }

    public boolean isQiangGangWindow() {
        return pending != null && pending.qiangGang;
    }

    /** 当前等待响应的玩家 */
    public List<Integer> waitingSeats() {
        List<Integer> list = new ArrayList<>();
        if (phase == Phase.FINISHED) {
            return list;
        }
        if (phase == Phase.ROLL_HUN || phase == Phase.TURN) {
            list.add(currentSeat);
            return list;
        }
        if (pending != null) {
            for (Integer index : pending.options.keySet()) {
                if (!pending.responses.containsKey(index)) {
                    list.add(index);
                }
            }
        }
        return list;
    }

    /* ------------------------------------------------------------------ */
    /* 对外查询（电脑/超时细节都在 AiFlow 里）                                */
    /* ------------------------------------------------------------------ */

    /** 结算后亮牌：这一家本局的手牌（没结算就返回 null） */
    public List<TileItem> revealHandOf(int seat) {
        return aiFlow.revealHandOf(seat);
    }

    /** 当前操作剩余秒数（0 = 没有倒计时） */
    public int remainingSeconds() {
        return aiFlow.remainingSeconds();
    }

    /* ------------------------------------------------------------------ */
    /* 内部小工具                                                           */
    /* ------------------------------------------------------------------ */

    List<Integer> single(int seat) {
        List<Integer> list = new ArrayList<>(1);
        list.add(seat);
        return list;
    }

    /**
     * 写日志的同时拍一张四家手牌的快照，给战绩里的牌谱回放用。
     * <player>
     * 前端拿相邻两步的手牌一对比，就知道这一步谁摸了什么、谁打了什么，
     * 所以这里只存「当时有什么」，不用在每个流程里另外记摸牌 / 出牌。
     */
    private void snapshot(String text) {
        snapshot(text, "LOG");
    }

    /**
     * 拍一张四家手牌快照写进牌谱，供战绩里的回放逐步对比。
     *
     * @param text 这一步的说明文字
     * @param kind 这一步的类别（LOG / ACTION 等），前端据此决定怎么展示
     */
    private void snapshot(String text, String kind) {
        ReplayStep step = new ReplayStep(text, kind);
        for (GamePlayer player : players) {
            List<Integer> hand = new ArrayList<>(player.getHand().size());
            for (TileItem tileitem : player.getHand()) {
                hand.add(tileitem.getCode());
            }
            Collections.sort(hand);
            step.hands.add(hand);
            List<Integer> meldCodes = new ArrayList<>();
            for (Meld meld : player.getMelds()) {
                for (TileItem tileitem : meld.getTiles()) {
                    meldCodes.add(tileitem.getCode());
                }
            }
            step.melds.add(meldCodes);
        }
        replay.add(step);
        if (replay.size() > 300) {
            replay.remove(0);
        }
    }

    /**
     * 牌谱的一步：一条日志 + 这一刻四家的手牌和副露。
     * <player>
     * 手牌只存牌编码（0~35），前端自己按编码念牌名，省得整份牌谱塞满中文。
     */
    public static class ReplayStep {
        /**
         * 这一步的日志原文，比如「张三 摸牌，剩余 62 张」
         */
        public final String text;
        /**
         * 这一步是什么动作（DISCARD / LOG …）。
         * <player>
         * BUG-064：回放起点以前靠在前端正则匹配中文文案「打出」，服务端改一句提示，
         * 回放就静默退回开场。文案只负责显示，定位一律看这个字段。
         */
        public final String kind;
        /**
         * 四家的手牌编码（已排序），下标是座位号
         */
        public final List<List<Integer>> hands = new ArrayList<>(4);
        /**
         * 四家的副露编码（摊平成一串），下标是座位号
         */
        public final List<List<Integer>> melds = new ArrayList<>(4);

        ReplayStep(String text) {
            this(text, "LOG");
        }

        ReplayStep(String text, String kind) {
            this.text = text;
            this.kind = kind == null ? "LOG" : kind;
        }
    }
}