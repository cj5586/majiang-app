package com.majiang.app.majiang.room;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.AiFlow;
import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.wallet.LedgerKey;
import com.majiang.app.security.RunLog;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

import lombok.Getter;
import lombok.Setter;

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
    public static final long ROLL_WAIT_MS = 15000;
    /**
     * 桌上只剩一个真人时，投骰子等多久才兜底。
     * <p>单机不催人，但客户端切后台被冻结时得有人把牌局推下去，所以留 3 分钟（BUG-068）。
     * <p>BUG-068 收口：数值只在 {@link AiFlow#IDLE_FALLBACK_MS}
     * 定义一次，这里不再抄第二份，免得调一处漏一处。
     */
    private static final long IDLE_FALLBACK_MS = AiFlow.IDLE_FALLBACK_MS;
    /** 借分广告要看满多少秒：票到期才允许换分 */
    private static final int LOAN_AD_SECONDS = 30;
    /** 牌局没打完就退出，扣多少分（每退一次扣一次） */
    public static final int QUIT_PENALTY = 2;
    /**
     * 托管差额的公共科目键（2026-12-07）：托管 / 中途退出的人，电脑替他打的输赢不记本人，
     * 但账本必须仍然平，这笔差额就记在这里，不摊给其他三家。
     */
    public static final String MANAGED_POOL_KEY = LedgerKey.ofSystem("managed-diff");
    /**
     * OO-08：托管差额的「影子账」—— 每次散场把 -diff 原样累加，不读现值、不做任何处理。
     *
     * <p>和 {@link #MANAGED_POOL_KEY} 那一本必须恒等。两本对不上，就说明中间有人钳位、覆盖，
     * 或者账被裁掉了一条 —— 这正是 BUG-113 那种「账悄悄被划平」的形态。
     */
    public static final String MANAGED_RAW_KEY = LedgerKey.ofSystem("managed-diff-raw");
    /** 广告票有效期：领了票一直不用（中途退桌又回来）就作废，得重新看 */
    private static final long LOAN_TICKET_TTL_MS = 10 * 60 * 1000L;

    private final String id;
    private String name;
    private final GameSettings settings;
    private final GamePlayer[] seats = new GamePlayer[4];
    /** 每个座位当前有效的广告票：看完广告才拿它换分，前端跳过广告直接调接口也换不到 */
    private final String[] loanTickets = new String[4];

    /** 本局每家已经借过几次分（开局清零）：只用于日志和提示，不再当成上限 */
    private final int[] loanUsed = new int[4];

    /** 每家上一条聊天的时间，用来限速（BUG-039） */
    private final long[] chatAt = new long[4];

    /**
     * 每个座位「最后一次真的动手」的时间：出牌、过、吃碰杠胡、摇骰、聊天都算一次。
     * <p>不能拿 {@code lastSeen} 顶替——那是轮询心跳，人只要开着页面就一直在刷新，
     * 拿它判「3 分钟没动」永远判不到点，托管就形同虚设。
     * <p>0 表示这一座还没动过手，由 {@link #lastActAt(int)} 懒记成当前时刻，
     * 免得开局第一次判就当成「已经 3 分钟没动」。
     */
    private final long[] seatActAt = new long[4];

    /**
     * 本房间「最后一次真人动手」的时间戳，给清理任务判僵尸房用（OO-17）。
     * <p>和 {@link #seatActAt} 的区别是：这本账只认真人，托管座位（{@code isAi() == true}）
     * 不记。全员托管、代打引擎又卡在 PLAYING 的时候，靠它才能判出
     * 「这桌已经 30 分钟没人真动过手」，否则两条清理路径都进不去，房间一直挂着。
     * <p>0 表示还没有真人动过手；开局 {@code startHand()} 会先记成开局那一刻。
     */
    private volatile long lastHumanActAt;

    /**
     * BUG-029 时代限过「一局只能借一次」，爸爸 2026-12-04 改了口径：
     * 欠得多就多看几次广告，每看一段只给一份借分，所以这个上限作废。
     */
    private final long[] loanTicketAt = new long[4];
    private final long[] loanTicketReadyAt = new long[4];
    private final boolean singlePlayer;
    private final ScheduledExecutorService scheduler;
    /** BUG-038：断线转托管的计时单独走这个池，跟 AI 节奏分开；为空则退回 {@link #scheduler} */
    private ScheduledExecutorService timerScheduler;
    private final long aiDelayMs;

    /**
     * 房间解散回调（爸爸 2026-12-04 口径）：只剩电脑、一个真人都不剩时，整间直接删掉。
     * <p>由 {@code GameService} 注入，回调里把自己从房间表里摘掉。
     */
    private Runnable onDissolved;

    /** 由 GameService 注入判负/托管计时池（BUG-038） */
    public void setTimerScheduler(ScheduledExecutorService timerScheduler) {
        this.timerScheduler = timerScheduler;
    }

    /** 注入「房间已经解散，把我也从表里删掉」的回调 */
    public void setOnDissolved(Runnable onDissolved) {
        this.onDissolved = onDissolved;
    }

    /**
     * OO-11：房间生命周期埋点。
     *
     * <p>一行一条，形如 {@code room=123456 op=deal hand=3 dealer=1 seats=4}，导出运行日志后
     * 按 {@code room=} 一搜就是这间房的完整时间线 ——「房间突然没了」「App 自己退了」这类
     * 问题不用再靠猜时间点。
     *
     * <p>只记一局一条级别的大事（建房 / 开局 / 托管 / 收回 / 结算 / 解散 / 退进程），
     * 不记每一张出牌：日志得留出地方给真正的异常。埋点写不进去也不许影响牌局。
     *
     * @param op     动作，如 deal / managed / reclaim / settle / dissolve
     * @param detail 补充信息，可空
     */
    private void trace(String op, String detail) {
        try {
            RunLog.info("ROOM", "room=" + id + " op=" + op + (detail == null ? "" : " " + detail));
        } catch (Throwable ignore) {
            // 埋点只是辅助手段，写不进去就算了
        }
    }

    /**
     * 取当前可用的定时器。
     * <p>房间被重新接管时会换一个定时器，换了就用新的，没换就用构造时那个。
     *
     * @return 用来排延时任务的定时器
     */
    private ScheduledExecutorService timers() {
        return timerScheduler != null ? timerScheduler : scheduler;
    }

    private String ownerToken;
    private Status status = Status.WAITING;
    private Game game;
    private int handNo;
    /** 本房间累计打过的局数：换桌也不清零，战绩里的「第几手」按这个显示 */
    private int handSeq;
    private int dealerSeat;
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
    /**
     * 定庄那一步，哪几家已经把自己的骰子摇出去了。
     * <p>
     * 四家定庄是「各家摇各家的」：真人一人点一次，电脑开局就算摇过，
     * 四个座位都摇完才播定庄结果、进开门。
     */
    private final boolean[] dealerRolled = new boolean[4];
    private final Random diceRandom = new Random();
    /** 上一局荒庄 → 本局荒庄翻倍 */
    private boolean huangZhuangPending;
    /** 开局等真人点「投骰子」：只出提示不摇骰，点了才摇（等不到就超时自动摇） */
    private volatile boolean awaitRoll;

    /**
     * 定庄结果是否已经亮出来。
     * <p>
     * 四家摇骰定庄的过场要走约 4.2 秒：自己那一颗点完之后服务端就把 {@code awaitRoll} 收掉了，
     * 但前端还在摇屏幕上那四行。这段时间庄家虽然早就算好了（点数开局就生成），
     * 也只能显示「待定」——以前只靠 awaitRoll 判断，结局就是骰子还没走完，
     * 抬头一看庄家已经标出来了。定庄骰播完（进开门那一步）才置 true。
     */
    private volatile boolean dealerRevealed = true;
    /** 等待投骰的令牌：超时任务拿它作废旧的那次等待 */
    private int rollToken;
    /**
     * 摇骰走到第几段：0 不用摇 / 1 定庄 / 2 开门第一把 / 3 开门第二把。
     * <p>
     * 四家定庄、庄家摇开门、数到的那家再摇开门，是三段三拨人，
     * 点一下不能把三段一起摇完——谁的那一颗就谁摇。
     */
    private volatile int rollStage;
    /** 本机积分账本：入座时恢复、分数变动时落盘（由 GameService 注入，测试里可以为空） */
    private ScoreArchive scoreArchive;
    private long lastActive = System.currentTimeMillis();
    private String lastEvent = "";

    /** 牌桌聊天：按 seq 递增，最多留 60 条，只活在内存里，散桌即清 */
    private final List<Map<String, Object>> chats =
            Collections.synchronizedList(new ArrayList<>());
    private int chatSeq;

    /**
     * 座位档案摘要（头像引用 / 称号 / VIP），联机时由各人入座时上报（BUG-073）。
     *
     * <p>以前这三样前端全靠编：称号写「牌友」、VIP 随机，头像只有自己是真的。
     * 服务端从来没有这些字段，前端却一直在读。这里按座位存一份，随 state 下发。
     * 头像只存「引用」：内置 a1~a12，或本机服务给的 blob id——不把 data URL
     * 塞进每 380ms 一帧的状态里。
     */
    private final Map<Integer, String[]> seatProfiles =
            Collections.synchronizedMap(new HashMap<>());

    /**
     * 每个座位「最后处理过的动作序号」（O-07 动作幂等）。
     *
     * <p>弱网下一个动作发出去没收到回包，玩家会再点一次；以前服务端老老实实执行第二遍，
     * 表现就是「一张牌打出去又弹回来」「碰了两次」。现在前端每手带一个只增不减的 {@code seq}，
     * 服务端见过更大的就记下，来了不更新的直接当重复请求，回当前快照，不重复执行。
     *
     * <p>键是 token（换设备/重连换了 token 就是另一个序列，互不干扰），值为最后处理的 seq。
     */
    private final Map<String, Integer> lastActionSeq =
            Collections.synchronizedMap(new HashMap<>());

    /**
     * 这个 seq 是不是已经处理过（或者比处理过的还旧）。
     *
     * @param token 座位凭据
     * @param seq   前端带上来的动作序号，0 / 负数表示老客户端不带序号
     * @return 重复请求给 true，应当直接跳过不执行
     */
    public boolean isReplayAction(String token, int seq) {
        if (token == null || seq <= 0) {
            return false;
        }
        Integer last = lastActionSeq.get(token);
        return last != null && seq <= last;
    }

    /**
     * 记下已经执行过的动作序号。
     *
     * @param token 座位凭据
     * @param seq   动作序号；0 / 负数不记
     */
    public void markActionSeq(String token, int seq) {
        if (token == null || seq <= 0) {
            return;
        }
        lastActionSeq.put(token, seq);
    }

    /**
     * 这一座已经处理到第几个动作序号（P1：重进房间要接着数，不能从 1 重新来）。
     *
     * <p>前端把 seq 只存在页面内存里：刷新、被系统回收、重进房间都会归零，
     * 第一次动作又从 1 发，而服务端已经记到十几 —— 会被 {@link #isReplayAction}
     * 当成「重复请求」直接丢回快照，玩家表现就是点了没反应、牌打不出去。
     * 所以状态接口要把这个起点带下去，前端拿它初始化自己的计数。
     *
     * @param token 座位凭据
     * @return 最后处理过的序号；没处理过给 0
     */
    public int lastActionSeqOf(String token) {
        if (token == null) {
            return 0;
        }
        Integer last = lastActionSeq.get(token);
        return last == null ? 0 : last;
    }

    /**
     * 记一位玩家的档案摘要，只用于显示。
     *
     * @param seat   座位号
     * @param avatar 头像引用（a1~a12 / blob:xxx），可空
     * @param title  称号，可空
     * @param vip    VIP 等级
     */
    public void setSeatProfile(int seat, String avatar, String title, int vip) {
        if (seat < 0 || seat > 3) {
            return;
        }
        seatProfiles.put(seat, new String[]{avatar, title, String.valueOf(vip)});
    }

    /**
     * 取一位玩家的档案摘要。
     *
     * @param seat 座位号
     * @return 长度 3 的数组 {头像引用, 称号, VIP}，没有则给 null
     */
    public String[] seatProfile(int seat) {
        String[] arguments = seatProfiles.get(seat);
        return arguments == null ? new String[]{null, null, "0"} : arguments;
    }

    /** 整份座位档案，接管快照要拿走（BUG-073 / BUG-077 同一批） */
    public Map<Integer, String[]> getSeatProfiles() {
        synchronized (seatProfiles) {
            return new HashMap<>(seatProfiles);
        }
    }

    /**
     * 接管恢复：把上一任房主内存里的聊天记录与 seq 灌回来（BUG-077）。
     *
     * @param items 最近聊天（最多 60 条）
     * @param seq   已用到的最大 seq
     */
    public void restoreChats(List<Map<String, Object>> items, int seq) {
        synchronized (chats) {
            chats.clear();
            if (items != null) {
                chats.addAll(items);
            }
            while (chats.size() > 60) {
                chats.remove(0);
            }
        }
        chatSeq = Math.max(chatSeq, seq);
    }

    /** 聊天快照：接管时一起带走，不能让新房东的聊天抽屉变成空的 */
    public List<Map<String, Object>> chatSnapshot() {
        synchronized (chats) {
            return new ArrayList<>(chats);
        }
    }

    public Room(String id, String name, GameSettings settings, boolean singlePlayer,
                ScheduledExecutorService scheduler, long aiDelayMs) {
        this.id = id;
        this.name = name;
        this.settings = settings;
        this.singlePlayer = singlePlayer;
        this.scheduler = scheduler;
        this.aiDelayMs = aiDelayMs;
    }

    /**
     * 真人入座（兼容老调用）：没有设备 token 时退回随机 UUID。
     *
     * @param playerName 昵称
     * @return 入座的玩家，满员返回 null
     */
    public synchronized GamePlayer addHuman(String playerName) {
        return addHuman(playerName, null);
    }

    /**
     * 真人入座，优先用「设备 token」当作玩家身份。
     *
     * <p>设备 token 由 {@code DeviceIdentity} 生成并落盘，一台机器终身不变。好处：
     * <ul>
     *   <li>掉线重连、退出再进，房主和服务端都认得出是同一个人；</li>
     *   <li>同一台设备重复加入同一房间时直接当作重连，返回已在座的那位，不新占座位。</li>
     * </ul>
     *
     * @param playerName  昵称
     * @param deviceToken 设备 token，可为 null（为 null 时退回随机 UUID）
     * @return 入座的玩家，满员返回 null
     */
    public synchronized GamePlayer addHuman(String playerName, String deviceToken) {
        String fixed = deviceToken == null ? "" : deviceToken.trim();
        // 同一台设备已在座：当成重连，直接返回原来那位，不重复占座
        if (!fixed.isEmpty()) {
            for (GamePlayer other : seats) {
                if (other != null && !other.isAi() && fixed.equals(other.getToken())) {
                    touch();
                    return other;
                }
            }
        }
        int seat = freeSeat();
        if (seat < 0) {
            return null;
        }
        String token = fixed.isEmpty()
                ? UUID.randomUUID().toString().replace("-", "")
                : fixed;
        // BUG-075：真人重名照进，只把显示名加序号区分（玩家 / 玩家1 / 玩家2）。
        // 记账一律按设备 token（LedgerKey），昵称只是显示——两个人同名也各记各的账；
        // 用户口径：「同名进入房间的时候可以进，没问题，加个123区分一下」。
        String displayName = uniqueHumanName(playerName);
        GamePlayer player = new GamePlayer(seat, displayName, token, false);
        // BUG-056：分按设备 token 记账，昵称只做显示。没有 token（老客户端 / 单机测试）
        // 才退回昵称键，绝不再按「前 5 字」猜归属。
        player.setLedgerKey(LedgerKey.of(token, displayName));
        // O-06：给这一座发一张随机会话票据，入座响应里带回去，之后动这一座都要带
        player.setTicket(UUID.randomUUID().toString().replace("-", ""));
        // 上次下桌时剩多少分就接着用；只有新玩家（账本里没这个名字）才给开局分，
        // 输光就是 0 分——退出去再进来不白送分，否则看广告借分这条就形同虚设
        player.setTotalScore(scoreArchive == null
                ? settings.getInitialScore()
                : scoreArchive.restore(player.getLedgerKey(), settings.getInitialScore()));
        seats[seat] = player;
        if (ownerToken == null) {
            ownerToken = token;
        }
        touch();
        return player;
    }

    /**
     * 给真人挑一个房内唯一的名字（BUG-075）。
     *
     * <p>同名时依次试「小王1」「小王2」……（用户口径：玩家、玩家1、玩家2 这样排，
     * 不弹窗拦人、也不要求改名字，进房照进）；名字上限 8 个字，
     * 加后缀时先把原名截短，别让「青岛老王头1」被账本再截一次。
     *
     * @param want 想用的昵称
     * @return 房内唯一的昵称
     */
    private String uniqueHumanName(String want) {
        String base = want == null ? "" : want.trim();
        if (base.isEmpty()) {
            base = "玩家";
        }
        if (!nameTaken(base)) {
            return base;
        }
        for (int attemptNo = 1; attemptNo < 100; attemptNo++) {
            String suffix = String.valueOf(attemptNo);
            // 8 = WalletStore.NAME_MAX（那边是私有常量）：账本按这个长度截，
            // 这里先截好再拼后缀，别让「老王头1」进账本后变成「老王头」跟别人撞
            int keep = Math.max(1, 8 - suffix.length());
            String head = base.length() > keep ? base.substring(0, keep) : base;
            String candidate = head + suffix;
            if (!nameTaken(candidate)) {
                return candidate;
            }
        }
        return base;
    }

    /**
     * 这个名字房里有没有人在用（真人和电脑都算）。
     *
     * @param name 昵称
     * @return 已占用给 true
     */
    private boolean nameTaken(String name) {
        for (GamePlayer other : seats) {
            if (other != null && name.equals(other.getName())) {
                return true;
            }
        }
        return false;
    }

    /**
     * 电脑的昵称：老头、小孩、老太太，外加一副留给玩家自己借嗓子的「妞妞」。
     * <p>
     * 名字就是它的嗓子：前端 {@code AI_PERSONAS} / {@code SELF_PERSONA}（audio.js）
     * 照名字挑语音包和变速变调，谁出牌就用谁的嗓门喊。所以这串名字和前端
     * 那张表必须一字不差——改名要两边一起改，否则电脑一开口就退回默认音色。
     * <p>
     * 单机一桌只加三个电脑，取前三个；第四个「妞妞」是玩家自己出牌时借的嗓子，
     * 让四个人一开口就分得出谁是谁（真人没有自己的录音）。
     */
    private static final String[] AI_NICKNAMES = {"张大爷", "小豆子", "王奶奶", "妞妞"};

    /**
     * 三个电脑的固定 token：三台手机各自加电脑，联机时同一位置的电脑能对上号、数据统一
     */
    private static final String[] AI_TOKENS = {"ai-1", "ai-2", "ai-3"};

    /**
     * 取一个当前没人占用的固定电脑 token（ai-1 / ai-2 / ai-3）。
     * 三个都占满时退回按座位号生成，保证不重号。
     *
     * @param fallbackSeat 兜底用的座位号
     * @return 未被占用的电脑 token
     */
    private String nextAiToken(int fallbackSeat) {
        for (String aiToken : AI_TOKENS) {
            boolean used = false;
            for (GamePlayer other : seats) {
                if (other != null && aiToken.equals(other.getToken())) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return aiToken;
            }
        }
        return "ai-seat-" + fallbackSeat;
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
        // 按 AI_TOKENS 顺序取第一个还没被占用的固定 token；
        // 这样不管在哪个座位、哪台设备上，第一个电脑永远是 ai-1，第二个 ai-2……
        String token = nextAiToken(seat);
        GamePlayer player = new GamePlayer(seat, aiNickname(index), token, true);
        player.setTotalScore(settings.getInitialScore());
        // 电脑不用等人点准备：入座即算准备好
        player.setReady(true);
        seats[seat] = player;
        touch();
        // 补上最后一个空位、而四家又都准备好了（比如原来有真人退座），直接开局
        startWhenAllReady(ownerToken);
        return player;
    }

    /**
     * 给这台电脑挑一个还没人用的昵称。
     * <p>
     * 按 {@link #AI_NICKNAMES} 的顺序取第一个空着的；三个都被占了（踢掉过电脑又补了新的）
     * 就退回老写法「电脑N」——宁可名字土一点，也不能两个人同名，同名会让前端拿同一个嗓子喊两家。
     *
     * @param index 现有电脑数 + 1，只用来拼兜底昵称
     * @return 昵称，保证与在座的都不重名
     */
    private String aiNickname(int index) {
        for (String nick : AI_NICKNAMES) {
            boolean used = false;
            for (GamePlayer other : seats) {
                if (other != null && nick.equals(other.getName())) {
                    used = true;
                    break;
                }
            }
            if (!used) {
                return nick;
            }
        }
        return "电脑" + index;
    }

    public int freeSeat() {
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            if (seats[seatIndex] == null) {
                return seatIndex;
            }
        }
        return -1;
    }

    public int playerCount() {
        int occupiedSeats = 0;
        for (GamePlayer player : seats) {
            if (player != null) {
                occupiedSeats++;
            }
        }
        return occupiedSeats;
    }

    public synchronized boolean removeByToken(String token) {
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = seats[seatIndex];
            if (player != null && player.getToken().equals(token)) {
                if (status == Status.PLAYING) {
                    return false;
                }
                seats[seatIndex] = null;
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

    /**
     * 退出房间：等待中直接挪走座位，打到一半就交给电脑托管。
     * <p>
     * 以前牌局进行中 {@link #removeByToken} 是直接拒绝的——前端点了「退出」看着回了首页，
     * 后台还占着座位、还在等这个人出牌，等于没退。现在牌局中把这一家转成电脑：
     * 手牌、副露都留在原位，别家不用干等。
     * <p>
     * 牌局没打完就退要扣 {@link #QUIT_PENALTY} 分：不然一看出要输就退，
     * 输的分全赖掉了，还没人替他打。扣完立刻落一次账本——这个人接下来会被转成电脑，
     * 而电脑是不记账的。
     *
     * @param token 玩家令牌
     * @return 是否真退掉了
     */
    public synchronized boolean quitByToken(String token) {
        return quitByToken(token, true);
    }

    public synchronized boolean quitByToken(String token, boolean intentional) {
        if (token == null) {
            return false;
        }
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = seats[seatIndex];
            if (player != null && token.equals(player.getToken())) {
                if (status == Status.PLAYING) {
                    if (game != null && game.getPhase() != Game.Phase.FINISHED) {
                        if (intentional) {
                            // 分不够扣也要写成负数：截到 0 等于把这笔账抹掉，四个人的分数就不零和了。
                            // 负数靠看广告借分 / 充值补正，才能继续坐桌（BUG-057 口径）
                            player.setTotalScore(player.getTotalScore() - QUIT_PENALTY);
                            // 2026-12-07：主动退出与托管同一口径 —— 扣完这 2 分，这一局后面
                            // 电脑替他打的输赢都不再记到他头上，散场按这个快照写账。
                            player.setManagedPenalty(true);
                            player.setManagedFromScore(player.getTotalScore());
                            lastEvent = player.getName() + " 中途退出，扣 " + QUIT_PENALTY + " 分";
                            // BUG-036：退出扣分是「不能不落地」的一笔，走立刻写
                            persistScoresNow();
                        } else {
                            // 2026-12-10 爸爸口径：WebSocket 已经断了才算「跑了」，扣 2 分；
                            // 人在线只是没出牌不扣（那条走 markManaged）。
                            // 牌局没结束人又回来，reclaim() 会把这 2 分退回。
                            player.setTotalScore(player.getTotalScore() - QUIT_PENALTY);
                            player.setManagedPenalty(true);
                            persistScoresNow();
                            lastEvent = player.getName() + " 掉线，电脑接管";
                        }
                    }
                    player.setDisconnected(false);
                    player.setOfflineSince(0);
                    // BUG-046：先记一笔「这一座原本是真人」，再转电脑。
                    // 散场落账要靠它把这个人认回来，否则 persistScores 只写非 AI 座位，
                    // 荒庄算出的进出全作废。
                    // 已经是电脑（含已在托管）的座位不重记一遍，免得把 reclaimToken 覆盖成 ai-*
                    boolean wasHuman = !player.isAi();
                    if (wasHuman) {
                        player.setTookOverFromHuman(true);
                        if (intentional) {
                            // 本人主动退的：座位收不回来，散场仍按 BUG-046 把这一局荒庄的进出记到他账上
                            player.setManaged(false);
                            player.setManagedOffline(false);
                            player.setReclaimToken(null);
                        } else {
                            // BUG-070 / BUG-051：掉线不是「不打了」，座位留着给他——
                            // 记下原设备 token 和托管那一刻的分，人一回来就还回去
                            player.setManaged(true);
                            player.setManagedOffline(true);
                            player.setReclaimToken(token);
                            player.setManagedFromScore(player.getTotalScore());
                        }
                    }
                    player.setAi(true);
                    // 真人转电脑后也换成固定电脑 token，和 addAi 加的电脑保持同一套身份
                    player.setToken(nextAiToken(seatIndex));
                } else {
                    seats[seatIndex] = null;
                }
                if (token.equals(ownerToken)) transferOwner();
                touch();
                return true;
            }
        }
        return false;
    }

    /**
     * 房主离开后交接房主。
     * <p>先找在座的真人接任；一个真人都没有时，退而求其次交给还连着的电脑，
     * 保证房间里始终有个 ownerToken，不至于没人能散房。
     */
    private void transferOwner() {
        ownerToken = null;
        for (GamePlayer other : seats) {
            if (other != null && !other.isAi() && !other.isDisconnected()) {
                ownerToken = other.getToken();
                lastEvent = other.getName() + " 接任房主";
                return;
            }
        }
        for (GamePlayer other : seats) {
            if (other != null) { ownerToken = other.getToken(); return; }
        }
    }

    public synchronized boolean markReconnected(String token) {
        if (token == null) return false;
        for (GamePlayer player : seats) {
            if (player != null && token.equals(player.getToken()) && player.isDisconnected()) {
                player.setDisconnected(false);
                player.setOfflineSince(0);
                lastEvent = player.getName() + " 已重连";
                touch();
                return true;
            }
        }
        return false;
    }

    public static final long DISCONNECT_AI_DELAY_MS = 60_000L;
    /**
     * 蓝牙断开是明确信号（不是超时巡检），AI 接手快得多
     */
    public static final long BT_DISCONNECT_AI_DELAY_MS = 5_000L;
    private int disconnectToken;

    /**
     * LAN 模式超时巡检断开：等 60 秒才转 AI（期间可能重连）
     */
    public synchronized boolean markDisconnected(String token) {
        return markDisconnected(token, false);
    }

    /**
     * 标记玩家掉线
     *
     * @param token     玩家令牌
     * @param immediate 是否立即转 AI（蓝牙断开是明确信号，用 true；LAN 超时巡检用 false）
     */
    public synchronized boolean markDisconnected(String token, boolean immediate) {
        if (token == null || singlePlayer) return false;
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi() && token.equals(player.getToken())) {
                if (player.isDisconnected()) return false;
                player.setDisconnected(true);
                player.setOfflineSince(System.currentTimeMillis());
                lastEvent = player.getName() + " 掉线，等待重连…";
                if (token.equals(ownerToken)) transferOwner();
                scheduleDisconnectAi(token, immediate ? BT_DISCONNECT_AI_DELAY_MS : DISCONNECT_AI_DELAY_MS);
                touch();
                return true;
            }
        }
        return false;
    }

    /**
     * 给掉线的真人排一个「到点还没回来就托管」的定时任务。
     * <p>用自增的 disconnectToken 做代次判断：同一个人反复掉线时，只有最后一次排的任务生效，
     * 避免一个人被托管两次。
     *
     * @param token   掉线玩家的身份令牌
     * @param delayMs 等多久（毫秒）还没回来就替他打
     */
    private void scheduleDisconnectAi(final String token, long delayMs) {
        if (scheduler == null) return;
        final int myToken = ++disconnectToken;
        timers().schedule(() -> {
            synchronized (Room.this) {
                if (myToken != disconnectToken) return;
                GamePlayer player = findByToken(token);
                if (player == null || !player.isDisconnected()) return;
                quitByToken(token, false);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
    }

    /**
     * BUG-070：托管只保到本局结束 —— 把「托管中还没回来」的座位清掉。
     * <p>主动退出转成的电脑（{@code managed=false}）不动，那是他真走了、电脑顶上继续打。
     *
     * @return 清掉了几个座位
     */
    public synchronized int dropManagedSeats() {
        int droppedSeats = 0;
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = seats[seatIndex];
            if (player == null || !player.isManaged()) {
                continue;
            }
            lastEvent = player.getName() + " 托管到本局结束还没回来，座位空出来了";
            boolean wasOwner = player.getReclaimToken() != null && player.getReclaimToken().equals(ownerToken);
            seats[seatIndex] = null;
            droppedSeats++;
            if (wasOwner) {
                transferOwner();
            }
        }
        if (droppedSeats > 0) {
            touch();
        }
        return droppedSeats;
    }

    /** 还有没有空位（清掉托管座位后要靠它判断还开不开得了下一局） */
    public synchronized boolean hasEmptySeat() {
        for (GamePlayer player : seats) {
            if (player == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * 人不够开下一局：退回等待房间，等房主拉人 / 补电脑。
     */
    private void resetToWaiting() {
        status = Status.WAITING;
        game = null;
        awaitRoll = false;
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi()) {
                player.setReady(false);
            }
        }
        if (lastEvent == null || !lastEvent.contains("座位空出来")) {
            lastEvent = "有人没回来，座位空出来了，补齐再开下一局";
        }
        touch();
    }

    /**
     * BUG-070：引擎那只 3 分钟假死兜底到点了 —— 不是替他走一步，是整座转托管。
     */
    private void onIdleTakeover(int seat) {
        markManaged(seat, "3 分钟没动");
    }

    /**
     * BUG-070：在线但长时间一点操作都没有（人还在轮询，手没动）也算托管。
     * <p>3 分钟，跟单机那个假死兜底一个数（BUG-068 已经统一过，别各写一份）。
     */
    public static final long IDLE_MANAGE_MS = IDLE_FALLBACK_MS;

    /**
     * BUG-070：把某一家交给电脑托管。座位不挪、牌不动，只是让电脑替他把这一局打完。
     * <p>和 {@link #quitByToken(String, boolean)} 的区别：托管**可收回**，
     * 人一操作（出牌 / 摇骰 / 聊天）立刻还给他；主动退出则收不回来。
     *
     * @param seat   座位号
     * @param reason 提示语里带的原因（「掉线」「一直没动静」），可空
     * @return 是否真的转成了托管
     */
    public synchronized boolean markManaged(int seat, String reason) {
        if (seat < 0 || seat >= 4) {
            return false;
        }
        GamePlayer player = seats[seat];
        if (player == null || player.isAi()) {
            return false;
        }
        player.setManaged(true);
        player.setManagedOffline(false);
        player.setReclaimToken(player.getToken());
        // 2026-12-10 爸爸口径：托管本身不扣分 —— 到时限没出牌，很可能只是去忙了一下。
        // 只有这一座连 WebSocket 都断了（掉线，走 markDisconnected → quitByToken 那条路）
        // 才算「跑了」，按中途退出扣 QUIT_PENALTY；牌局没结束人就回来，这 2 分在 reclaim() 里退回。
        // 只看房间在不在打，不看 game 是否为空：单机还没有游戏实例时也算在局中。
        boolean playing = status == Status.PLAYING
                && (game == null || game.getPhase() != Game.Phase.FINISHED);
        boolean penalized = playing && player.isDisconnected();
        if (penalized) {
            player.setTotalScore(player.getTotalScore() - QUIT_PENALTY);
            player.setManagedPenalty(true);
        }
        // 托管那一刻的分：散场落账按这个写（已经是扣过分的那个数），
        // 电脑替他赢的输的一概不往回加
        player.setManagedFromScore(player.getTotalScore());
        player.setTookOverFromHuman(true);
        String reasonText = reason == null || reason.isEmpty() ? " 一直没动静" : " " + reason;
        lastEvent = player.getName() + reasonText
                + (penalized ? "，掉线按中途退出扣 " + QUIT_PENALTY + " 分（回来再退）" : "，交给电脑托管");
        if (penalized) {
            // 扣的这一笔必须马上落盘：下一句 setAi(true) 之后账本就跳过这一座了
            persistScoresNow();
        }
        player.setAi(true);
        player.setDisconnected(false);
        player.setOfflineSince(0);
        if (game != null) {
            game.onSeatTakenOver();
        }
        trace("managed", "seat=" + seat + " quitPenalty=" + penalized
                + " reason=" + (reason == null || reason.isEmpty() ? "-" : reason));
        touch();
        return true;
    }

    /**
     * 前端超时把这一座交给电脑：吃 / 碰 / 杠 / 扭 那些按钮摆出来没人点，
     * 客户端到点就调这里，不用等到引擎那 3 分钟假死兜底。
     *
     * <p>只认真人座位的设备 token；已经是电脑的座位原样返回 {@code false}，
     * 免得把 ai-* 的 token 又托管一次、把 reclaimToken 覆盖掉。
     *
     * @param token  设备 token
     * @param reason 提示语里的原因，可空
     * @return 是否真的转成了托管
     */
    public synchronized boolean manageByToken(String token, String reason) {
        if (token == null || token.trim().isEmpty()) {
            return false;
        }
        for (GamePlayer player : seats) {
            if (player == null || player.isAi()) {
                continue;
            }
            if (!token.equals(player.getToken())) {
                continue;
            }
            return markManaged(player.getSeat(), reason);
        }
        return false;
    }

    /**
     * BUG-051：托管的人回来了 —— 把座位还给他本人。
     * <p>只认「原设备 token」：掉线转电脑时 token 被换成 ai-*，
     * 靠 {@link GamePlayer#getReclaimToken()} 才认得出来是谁。
     *
     * @param token    请求带来的设备 token
     * @param byAction true = 真的操作了（出牌 / 摇骰 / 聊天）；false = 只是轮询状态
     * @return 是否收回了一座
     */
    public synchronized boolean reclaim(String token, boolean byAction) {
        if (token == null) {
            return false;
        }
        for (GamePlayer player : seats) {
            if (player == null || !player.isManaged()) {
                continue;
            }
            if (!token.equals(player.getReclaimToken())) {
                continue;
            }
            // 在线挂机的人一直在轮询：只看轮询就永远收不回来，这种必须等他真操作
            if (!byAction && !player.isManagedOffline()) {
                continue;
            }
            String original = player.getReclaimToken();
            boolean refund = player.isManagedPenalty();
            player.setToken(original);
            player.setAi(false);
            player.setManaged(false);
            player.setManagedOffline(false);
            player.setReclaimToken(null);
            player.setTookOverFromHuman(false);
            player.setDisconnected(false);
            player.setOfflineSince(0);
            player.setLastSeen(System.currentTimeMillis());
            // 刚把座位收回来，托管计时从这一刻重新算，别一回来就被判 3 分钟没动
            noteSeatAct(player.getSeat());
            if (refund) {
                // 2026-12-07：牌局还没结束就回来了 —— 托管时按退出扣的 2 分退回，
                // 托管期间电脑替他打的输赢作废（回到托管那一刻的分再加回这 2 分）。
                player.setTotalScore(player.getManagedFromScore() + QUIT_PENALTY);
                player.setManagedPenalty(false);
                lastEvent = player.getName() + " 回来了，扣的 " + QUIT_PENALTY + " 分已退回，接着自己打";
            } else {
                lastEvent = player.getName() + " 回来了，接着自己打";
            }
            if (game != null) {
                game.onSeatReclaimed();
            }
            touch();
            trace("reclaim", "seat=" + player.getSeat() + " refund=" + refund
                    + " byAction=" + byAction);
            if (refund) {
                persistScoresNow();
            }
            return true;
        }
        return false;
    }

    /**
     * 某座最后一次动手的时间；从没动过手就先记成现在（懒初始化）。
     *
     * @param seat 座位号，越界时直接给当前时间
     * @return 毫秒时间戳
     */
    private long lastActAt(int seat) {
        long now = System.currentTimeMillis();
        if (seat < 0 || seat >= seatActAt.length) {
            return now;
        }
        if (seatActAt[seat] <= 0) {
            seatActAt[seat] = now;
        }
        return seatActAt[seat];
    }

    /**
     * 记一笔「这一座真的动了手」。
     * <p>托管巡检只看这个时间：出牌、过、吃碰杠胡、摇骰、聊天都算动手。
     *
     * @param seat 座位号
     */
    private void noteSeatAct(int seat) {
        if (seat >= 0 && seat < seatActAt.length) {
            long now = System.currentTimeMillis();
            seatActAt[seat] = now;
            GamePlayer player = seats[seat];
            // 只有真人算数：电脑代打、托管中的座位都不该让「僵尸房」判定重新计时
            if (player != null && !player.isAi() && !player.isManaged()) {
                lastHumanActAt = now;
            }
        }
    }

    /**
     * BUG-070：巡检一遍，谁在线却 3 分钟没动过手，就转托管。
     * <p>由状态轮询顺路调（不另起线程）：有人还在轮询就说明这房间活着。
     * <p>判的是「最后一次动手」而不是「最后一次轮询」：玩家一直盯着屏幕、一直有轮询，
     * 但手上 3 分钟一张牌没出，就该把这一座交给电脑——这正是爸爸要的那条口径。
     *
     * @param now 当前时间
     * @return 这一拍转了几个
     */
    public synchronized int checkIdleManaged(long now) {
        if (status != Status.PLAYING || game == null || game.getPhase() == Game.Phase.FINISHED) {
            return 0;
        }
        int managedSeats = 0;
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = seats[seatIndex];
            if (player == null || player.isAi() || player.isManaged() || player.isDisconnected()) {
                continue;
            }
            if (now - lastActAt(seatIndex) >= IDLE_MANAGE_MS) {
                if (markManaged(seatIndex, "3 分钟没动")) {
                    managedSeats++;
                }
            }
        }
        return managedSeats;
    }

    /**
     * OO-17：一局打了很久、却没有任何真人再动过手 —— 用来收掉「全员托管卡在 PLAYING」的僵尸房。
     *
     * <p>为什么需要这一条：{@code hasHuman()} 现在把托管座位也算成「人还在」（这是对的，
     * 否则一托管就散房），于是清理任务的两条路径（没人 / 非 PLAYING 且超时）都进不去；
     * 万一代打引擎卡住，这间房既不会结束也不会被删，只能等玩家真回来。
     * <p>平时不会触发：只要有一个真人出过牌，计时就重新开始。
     *
     * @param now   当前时间
     * @param ttlMs 允许「真人一直不操作」的最长时长
     * @return true 表示这是一间该收掉的僵尸房
     */
    public synchronized boolean idlePlayingTooLong(long now, long ttlMs) {
        if (status != Status.PLAYING) {
            return false;
        }
        if (lastHumanActAt <= 0) {
            // 还没有真人动过手，判不出「多久没动」，交给其它清理路径
            return false;
        }
        return now - lastHumanActAt >= ttlMs;
    }

    /**
     * 房间里还有没有真人（没有就整间收掉，别留电脑空转）。
     * <p>托管（掉线 / 长时间不动）不算「人不在了」：座位还记着原设备 token，人一操作就收回来。
     * 以前只看 {@code !isAi()}，单机里唯一那个真人被托管后就判成「一个真人都不剩」，
     * 清理任务当场把房间删掉 —— 玩家抬头就是「房间不存在或已解散」，还白扣了 2 分。
     * 主动退出的座位在 {@code quitByToken} 里已经把 managed 清了，不会算在这里。
     */
    public synchronized boolean hasHuman() {
        for (GamePlayer player : seats) {
            if (player == null) {
                continue;
            }
            if (!player.isAi() || player.isManaged()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 一个真人都不剩 → 整间删掉（爸爸 2026-12-04 口径：没真人了就别挂着，直接删房间）。
     *
     * <p>和 {@link #dropManagedSeats()} 的分工：那个只清「托管本局结束还没回来」的座位，
     * 清完还剩真人就退回等待房间重新加人；这里管的是清完以后**一个真人都不剩**
     * （单机房玩家掉线没回来、联机房最后一个人也走了）——这种房间没人会再来看，
     * 留着只会在房间列表里挂着，所以按荒庄结一次账就删掉。
     *
     * <p>手上的牌先按 {@link #close()} 结掉再删：结算这一步落账，比分凭空消失强。
     *
     * @return 真的解散了返回 true
     */
    private boolean dissolveIfNoHuman() {
        if (hasHuman()) {
            return false;
        }
        lastEvent = "房间里没有真人了，房间解散";
        close();
        Runnable cb = onDissolved;
        if (cb != null) {
            cb.run();
        }
        return true;
    }

    /**
     * 牌桌聊一句：只认房里的座位令牌，最长 60 字。
     *
     * @param token 座位令牌
     * @param text  聊天内容
     * @return 错误提示；成功返回 {@code null}
     */
    public synchronized String chat(String token, String text) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "你已不在该房间中";
        }
        String msg = text == null ? "" : text.trim();
        if (msg.isEmpty()) {
            return "想说的话不能为空";
        }
        if (msg.length() > 60) {
            msg = msg.substring(0, 60);
        }
        // BUG-039：长度上限定在 60 字（上面），这里补内容过滤——
        // 牌桌上不需要脏话，也不欢迎拉人加微信、发手机号。
        msg = maskChat(msg);
        // BUG-039：聊天以前不限速，一条长文本连发能把牌桌状态轮询挤掉；
        // 每人一秒一条，够喊「碰」了。
        int chatSeat = player.getSeat();
        long chatNow = System.currentTimeMillis();
        if (chatSeat >= 0 && chatSeat < chatAt.length && chatNow - chatAt[chatSeat] < 1000L) {
            return "别刷屏，一秒只能发一条";
        }
        if (chatSeat >= 0 && chatSeat < chatAt.length) {
            chatAt[chatSeat] = chatNow;
        }
        // 人在牌桌上开口说话，说明没走开：托管计时跟着重置
        noteSeatAct(chatSeat);
        chatSeq++;
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("seq", chatSeq);
        item.put("seat", player.getSeat());
        item.put("name", player.getName());
        item.put("text", msg);
        item.put("t", System.currentTimeMillis());
        chats.add(item);
        while (chats.size() > 60) {
            chats.remove(0);
        }
        return null;
    }

    /**
     * 聊天内容过滤（BUG-039）：脏话、拉人、联系方式一律打码。
     *
     * <p>只做**替换**不做拦截——拦了对方不知道哪句被禁，会反复重发；
     * 打成 *** 一眼就明白。词表故意保守，宁可漏几个也别把「胡了」这种正常话误伤。
     */
    static String maskChat(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String maskedText = text;
        for (String blockWord : CHAT_BLOCK_WORDS) {
            if (maskedText.toLowerCase().contains(blockWord)) {
                maskedText = maskedText.replaceAll("(?i)" + Pattern.quote(blockWord), "***");
            }
        }
        // 手机号（11 位）/ 微信号 / QQ 号：牌桌上不需要留联系方式
        maskedText = maskedText.replaceAll("1[3-9]\\d{9}", "***********");
        maskedText = maskedText.replaceAll("(?i)(微信|weixin|wechat|wx|qq)(号|号码)?\\s*[:：]?\\s*[a-z0-9_-]{5,}", "$1号：***");
        // 光甩一个「abc12345」这种字母+数字混排的串，也要挡：多半是让人加好友
        maskedText = maskedText.replaceAll("(?i)\\b[a-z0-9_-]{6,}\\b", "***");
        return maskedText;
    }

    /** 聊天屏蔽词：脏话 + 拉人引流。词表要短、要准，靠它挡不住决心作弊的人，只是别让牌桌变广告栏 */
    private static final String[] CHAT_BLOCK_WORDS = {
            "傻逼", "傻b", "煞笔", "沙比", "草泥马", "操你妈", "日你妈", "你妈的", "死全家",
            "加微信", "加vx", "加v", "代练", "刷分", "卖挂", "外挂", "博彩", "赌球", "裸聊", "约炮"
    };

    /**
     * 取 seq 之后的聊天（前端轮询增量）。
     *
     * @param since 已经收到的最大 seq
     * @return 新消息列表
     */
    public List<Map<String, Object>> chatSince(int since) {
        List<Map<String, Object>> out = new ArrayList<>();
        synchronized (chats) {
            for (Map<String, Object> item : chats) {
                if (((Number) item.get("seq")).intValue() > since) {
                    out.add(item);
                }
            }
        }
        return out;
    }

    /** 房间散场：先把分记账再摁停牌局，散场之后玩家回首页看到的还是刚才的分 */
    public synchronized void close() {
        // BUG-046：散场前先把没打完的这局结掉。以前直接 abort，本局的花分/杠分/输赢
        // 全停在上一手，账本上就是「只落一次账」；现在按荒庄结一次，结算面板也能说清是散场。
        if (game != null && game.getPhase() != Game.Phase.FINISHED) {
            game.settleForClose("房间散场，本局按荒庄结算");
        }
        // BUG-046：散场这最后一次落账要带上中途退出转电脑的那几座，
        // 沿用 persistScores 会把荒庄算出的进出全丢掉
        persistScoresAtClose();
        if (game != null) {
            game.abort();
        }
        status = Status.FINISHED;
        trace("dissolve", "human=" + hasHuman() + " seats=" + playerCount());
    }

    /**
     * 牌局是否正在进行（已开局、本局还没结束）。
     * <p>
     * BUG-046：开局以后不许踢人——被踢的一方牌都摸到手了，一踢就转电脑，
     * 桌面上的分跟账本对不上；要离开只能本人点退出（未打完扣分）。
     *
     * @return 进行中给 true
     */
    public synchronized boolean isPlaying() {
        return status == Status.PLAYING;
    }

    public synchronized GamePlayer findByToken(String token) {
        for (GamePlayer player : seats) {
            if (player != null && player.getToken().equals(token)) {
                return player;
            }
        }
        return null;
    }

    /**
     * 状态轮询的「一次锁」入口（O-03）。
     *
     * <p>以前拉一帧状态要在房间上排 5 次队：结账检查、认回座位、找座、标记在线、巡检托管。
     * 每一次都可能正好卡在一个动作后面排队，五次排队叠起来就是「出牌之后画面慢半拍」。
     * 这几步本来就该在同一个临界区里做完，这里合并成一次，拿到座位就出来，
     * 真正重的 {@link GameView} 拼装仍留在锁外（只读内存，不在临界区里做 JSON）。
     *
     * @param token 座位凭据（设备 token）
     * @return 这一座；认不出来给 null（调用方按「你已不在该房间中」处理）
     */
    public synchronized GamePlayer prepareState(String token) {
        // 本局打完的那一下要在这儿结账：状态页是玩家看到结算的唯一入口
        checkFinished();
        // BUG-051：掉线被转电脑以后 token 已经换成 ai-*，先按原设备 token 认一次座位
        reclaim(token, false);
        GamePlayer me = findByToken(token);
        if (me == null) {
            return null;
        }
        // 每一次状态轮询都算「还活着」：联机掉线判定看这个时间戳，而不是看 WS 是否连着
        if (!me.isAi()) {
            if (me.isDisconnected()) {
                markReconnected(token);
            }
            me.setLastSeen(System.currentTimeMillis());
        }
        // BUG-070：人还在轮询但手上 3 分钟没动作，就把这一座转托管
        checkIdleManaged(System.currentTimeMillis());
        // 2026-12-07：切后台回来时读秒表已经作废（AiFlow 不给不在看牌的人排表），这里续上
        if (game != null) {
            game.onClientSeen();
        }
        return me;
    }

    /**
     * 这张会话票据对不对得上这一座（O-06）。
     *
     * <p>只认入座时发下去的那一张：光有 token、没有票，或者票是上一局的，都不给动。
     * 座位本身没发票（电脑座位、老存档）时不拦，保持原有行为。
     *
     * @param token  座位凭据
     * @param ticket 请求里带上来的票据
     * @return 允许给 true
     */
    public synchronized boolean checkTicket(String token, String ticket) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        GamePlayer player = findByToken(token);
        if (player == null) {
            return false;
        }
        String want = player.getTicket();
        if (want == null || want.isEmpty()) {
            return true;
        }
        return ticket != null && want.equals(ticket.trim());
    }

    /**
     * BUG-108：带托管的座位也能验票。
     *
     * <p>{@link #checkTicket} 只认「座位上现在的 token」，而座位被托管以后 token 已经换成
     * ai-*、原设备 token 用 findByToken 找不到了。托管座位把原设备 token 存在
     * reclaimToken 里（收回座位就靠它），这里允许拿它比一次票据。
     * 座位在座、票不对的照旧直接拒。
     *
     * @param token  设备 token（可能是 reclaimToken）
     * @param ticket 请求带上来的票据
     * @return 允许给 true
     */
    public synchronized boolean checkTicketLoose(String token, String ticket) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        if (checkTicket(token, ticket)) {
            return true;
        }
        for (GamePlayer player : seats) {
            if (player == null || player.getReclaimToken() == null || !token.equals(player.getReclaimToken())) {
                continue;
            }
            String want = player.getTicket();
            if (want == null || want.isEmpty()) {
                return true;
            }
            return ticket != null && want.equals(ticket.trim());
        }
        return false;
    }

    public synchronized boolean isOwner(String token) {
        return token != null && token.equals(ownerToken);
    }

    /**
     * 玩家点「准备」。
     *
     * <p>准备只在等待房间里算数；最后一个点上准备的，把四家凑齐了就直接开局——
     * 不用再等房主多点一次「开始」。电脑入座即算准备，所以单机也是玩家点一下就开始。
     *
     * @param token 座位凭据
     * @return 出错提示；正常返回 null
     */
    public synchronized String ready(String token) {
        if (status == Status.PLAYING) {
            return "游戏已经开始了";
        }
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "不在房间中";
        }
        if (!player.isReady()) {
            player.setReady(true);
            lastEvent = player.getName() + " 已准备";
            touch();
        }
        return startWhenAllReady(token);
    }

    /** 四家是不是都准备好了：电脑入座即算准备，真人得自己点 */
    public boolean allReady() {
        for (GamePlayer player : seats) {
            if (player == null) {
                return false;
            }
            if (!player.isAi() && !player.isReady()) {
                return false;
            }
        }
        return true;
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
        if (!allReady()) {
            return "还有玩家没准备，等大家都点了「准备」再开局";
        }
        return startWhenAllReady(token);
    }

    /**
     * 四家到齐且都准备了就开局。
     * <p>
     * 分数见底开不了局：花分杠分当场就结，兜里 0 分上桌第一把连本都押不上。
     * 电脑自动借分，真人得自己看广告借分——等待房间里借完会直接接着开局。
     *
     * @param token 触发开局的玩家，用来判断「是你分数见底」还是「别人分数见底」
     * @return 出错提示；正常开局返回 null
     */
    private String startWhenAllReady(String token) {
        // 只从等待房间自动开局；结算页借分（FINISHED）不能顺手把人拽进下一局
        if (status != Status.WAITING || playerCount() < 4 || !allReady()) {
            return null;
        }
        for (GamePlayer player : seats) {
            // BUG-076 口径（爸爸 2026-12-04）：不是「0 分才算见底」，而是**不够一手开局分就不能开局**。
            // 兜里 5 分上桌，第一把花分杠分当场就结，押都押不上。
            if (player == null || player.getTotalScore() >= settings.getInitialScore()) {
                continue;
            }
            if (player.isAi()) {
                // BUG-029：电脑没有钱包，以前这里每次自动补 loanScore，等于永远输不光；
                // 现在不给它借，带负分继续陪打，结算照实记账。
                continue;
            } else if (player.getToken().equals(token)) {
                return loanHint(player);
            } else {
                return player.getName() + " 的分不够开局，还差 "
                        + loanNeeded(player.getTotalScore()) + " 分，需要先借分或充值";
            }
        }
        startHand();
        return null;
    }

    /**
     * 开新的一局：本局序号 +1、清掉借分次数，需要重新定庄时摇骰子，然后把牌局推起来。
     */
    private void startHand() {
        List<GamePlayer> list = new ArrayList<>(4);
        Collections.addAll(list, seats);
        handNo++;
        handSeq++;
        Arrays.fill(loanUsed, 0);
        // 新一局从头算托管计时：上一局动手的旧时间不能带进来
        Arrays.fill(seatActAt, 0L);
        // 开局这一刻本身就有人在操作，僵尸房计时从这儿起算
        lastHumanActAt = System.currentTimeMillis();
        // 只有开局 / 换新桌时才摇骰定庄；庄家连庄、下家坐庄都直接沿用座位
        if (diceDecide) {
            for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                diceA[seatIndex] = diceRandom.nextInt(6) + 1;
                diceB[seatIndex] = diceRandom.nextInt(6) + 1;
                dealerRolled[seatIndex] = false;
            }
            // BUG-019：点数相同时以前是「谁先比到谁坐庄」（等于按座位号定），
            // 规矩是平点比单颗大的那颗，两颗都一样再比座位顺序。
            int best = -1;
            int bestHigh = -1;
            for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                int total = diceA[seatIndex] + diceB[seatIndex];
                int high = Math.max(diceA[seatIndex], diceB[seatIndex]);
                if (total > best || (total == best && high > bestHigh)) {
                    best = total;
                    bestHigh = high;
                    dealerSeat = seatIndex;
                }
            }
            dealerReason = "点大坐庄";
        }
        dealerDiceA = diceA[dealerSeat];
        dealerDiceB = diceB[dealerSeat];
        game = new Game(settings, list, new Random(), scheduler, aiDelayMs, this);
        // BUG-070：单机里 3 分钟没动静，别再替他随机打一张了 —— 整座转托管，人一操作就还回去
        game.idleTakeover = this::onIdleTakeover;
        game.setTimerScheduler(timerScheduler);
        status = Status.PLAYING;
        trace("deal", "hand=" + handNo + " dealer=" + dealerSeat + " seats=" + playerCount()
                + (singlePlayer ? " single=1" : ""));
        lastEvent = handName() + " 开始（" + (tableNo > 1 ? "第 " + tableNo + " 桌 · " : "")
                + roundWind() + "风圈）";
        touch();
        // 摇骰分三段，一段一段摇，谁的那一颗就谁摇，别替人代劳：
        //   ① 定庄（只有开桌那局）：四家各摇两颗，有真人就等他摇自己那一颗；
        //   ② 开门第一把：庄家摇两颗，数到哪家就由那家再摇；
        //   ③ 开门第二把：数到的那家再摇两颗，两把合计定牌尾留几叠。
        // ②③ 里哪一家是真人就弹提示等他点，是电脑就自己摇完接着往下走。
        boolean waitDealer = hasHumanSeat() && diceDecide;
        awaitRoll = waitDealer;
        rollStage = waitDealer ? 1 : 0;
        // 这一局要走定庄骰过场，庄家先不算数：播完在 enterOpenDealerRoll 里放开
        dealerRevealed = !diceDecide;
        rollToken++;
        // 两把骰子得一把一把摇，抓牌要等最后一把：开局先按等待上限按住，摇完才放牌
        game.start(dealerSeat, huangZhuangPending, ROLL_WAIT_MS);
        huangZhuangPending = false;
        if (!paced()) {
            // 不看动画的场合（测试 / 慢速电脑）：两把骰子算一起摇完，牌一次发完
            dealerRevealed = true;
            game.revealOpenDice1();
            game.revealOpenDice2();
        } else {
            // 摇完之前谁也不许搬牌：不然骰子还开着，牌墙已经少了一截
            game.holdDeal();
            if (waitDealer) {
                // 电脑的骰子不用等人点：开局就算摇过，真人各自点一次自己的
                for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                    dealerRolled[seatIndex] = !isHumanSeat(seatIndex);
                }
                lastEvent = "四家摇骰定庄，请各自投骰子";
                scheduleAutoRoll(rollToken);
            } else if (diceDecide) {
                // 纯电脑对局也得把定庄骰播完，播完再进开门
                scheduleStage(rollToken, DEALER_DICE_MS, item -> enterOpenDealerRoll(item, true));
            } else {
                // 没有定庄这一步：直接进开门第一把
                enterOpenDealerRoll(rollToken, true);
            }
        }
        if (game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
        }
    }

    /** 桌上有真人吗：全是电脑就不用等人点投骰 */
    private boolean hasHumanSeat() {
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi()) {
                return true;
            }
        }
        return false;
    }

    /** 这个座位是不是真人（空位不算） */
    private boolean isHumanSeat(int seat) {
        return seat >= 0 && seat < seats.length && seats[seat] != null && !seats[seat].isAi();
    }

    /** 要不要一段一段播动画：跟 DealFlow 的发牌节奏保持一致，测试 / 慢速电脑不看动画 */
    private boolean paced() {
        return scheduler != null && aiDelayMs > 0 && aiDelayMs <= 3000;
    }

    /** 四家摇骰定庄的动画时间：走完再轮到「摇骰开门」那一下（前端约 4.2 秒） */
    private static final long DEALER_DICE_MS = 4200;

    /** 一把骰子播完到下一次该谁摇：前端摇一把约 0.6 秒，留点余量 */
    private static final long OPEN_ROLL_MS = 1400;

    /**
     * 点完骰子到开始抓牌之间留多久：只剩开门骰 + 庄家念口诀。
     * 定庄那一下是分开点的，不再和开门挤在一起，所以这里不用按开桌局加长。
     */
    private long diceAnimMs() {
        return 4200;
    }

    /**
     * 隔一会儿再往下走一段（骰子动画播完才轮到下一个人摇）：
     * 只认当前的令牌，玩家中途点了、或者这局已经结束，这次调度就作废。
     */
    private void scheduleStage(int token, long delay, IntConsumer step) {
        if (scheduler == null) {
            step.accept(token);
            return;
        }
        try {
            scheduler.schedule(() -> {
                synchronized (this) {
                    if (token != rollToken || status != Status.PLAYING) {
                        return;
                    }
                    step.accept(token);
                    touch();
                }
            }, Math.max(1, delay), TimeUnit.MILLISECONDS);
        } catch (Exception exception) {
            // 调度器关了：别卡住开局
            step.accept(token);
        }
    }

    /**
     * ② 开门第一把：庄家摇两颗，数到哪家就由那家再摇。
     * <p>
     * 庄家是真人就弹「请投骰子 · 开门」等他点；庄家是电脑就自己把这一把摇出来，
     * 播完接着问被数中的那家——不劳玩家替电脑掷。
     */
    private void enterOpenDealerRoll(int token, boolean log) {
        // 定庄骰已经播完，从这一步起牌桌可以正常标庄
        dealerRevealed = true;
        if (isHumanSeat(dealerSeat)) {
            awaitRoll = true;
            rollStage = 2;
            lastEvent = "请投骰子开门";
            scheduleAutoRoll(token);
            return;
        }
        awaitRoll = false;
        rollStage = 2;
        if (log) {
            lastEvent = "庄家摇骰开门";
        }
        if (game != null) {
            game.revealOpenDice1();
        }
        scheduleStage(token, OPEN_ROLL_MS, item -> enterOpenPick(item, true));
    }

    /**
     * ③ 开门第二把：庄家数到的那家再摇两颗，两把合计定牌尾留几叠。
     * <p>
     * 那家是真人就弹提示等他点；是电脑就自己摇完，接着开抓。
     */
    private void enterOpenPick(int token, boolean log) {
        if (game != null && isHumanSeat(game.getOpenSeat())) {
            awaitRoll = true;
            rollStage = 3;
            lastEvent = "数到你了，请投骰子";
            scheduleAutoRoll(token);
            return;
        }
        awaitRoll = false;
        rollStage = 0;
        if (log) {
            lastEvent = "摇骰开门";
        }
        if (game != null) {
            game.revealOpenDice2();
            game.ackRollDice(diceAnimMs());
        }
    }

    /**
     * 现在桌上还剩几个真人。
     * <p>退出 / 被托管的人已经 {@code setAi(true)}，所以每拍现算，别用开局时的快照（BUG-068）。
     */
    private int humanCount() {
        int humanSeats = 0;
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi()) {
                humanSeats++;
            }
        }
        return humanSeats;
    }

    /**
     * 桌上只剩一个真人（单机，或联机里别人都退了）。
     * <p>这种局面下不催玩家：投骰不算 15 秒、出牌不起读秒，只留 3 分钟的假死兜底。
     */
    public boolean singleHumanNow() {
        return humanCount() <= 1;
    }
    /**
     * 桌上那个真人，前端最近还在拉状态吗（8 秒内有过一次）。
     * <p>
     * 2026-12-07：单机局现在也读秒（爸爸定 B），但只对正在看牌的人读。
     * 切后台 / 锁屏时没人看得见数字，催出来的「自动一手」纯属白扔牌——
     * 所以「催不催」看这一座最近有没有轮询，而不是看桌上有几个真人。
     */
    public synchronized boolean clientWatching() {
        long now = System.currentTimeMillis();
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi() && now - player.getLastSeen() < AiFlow.CLIENT_ALIVE_MS) {
                return true;
            }
        }
        return false;
    }

    /** 真人迟迟不投骰：到点自动投，牌局不会卡在开局 */
    private void scheduleAutoRoll(int token) {
        if (scheduler == null) {
            awaitRoll = false;
            return;
        }
        // 单机局（桌上只剩一个真人）不催你：没人等着，等你自己点。
        // 以前这里也排 9 秒，玩家还在看提示，骰子就自己滚完了，
        // 紧接着一句「等不到人投骰」——看着就是「我还没投呢，怎么出数了」。
        // BUG-068：不催不等于永远不兜底，客户端切后台时得有人把牌局推下去，所以留 3 分钟。
        // 单机但人在看牌：照联机一样读 15 秒，到点自己摇（2026-12-07 爸爸定 B）
        long waitMs = (singleHumanNow() && !clientWatching()) ? IDLE_FALLBACK_MS : ROLL_WAIT_MS;
        try {
            scheduler.schedule(() -> {
                synchronized (this) {
                    if (token != rollToken || !awaitRoll) {
                        return;
                    }
                    // 等不到人点：剩下的骰子一起替你摇完，别让牌局卡在开局
                    int stage = rollStage;
                    awaitRoll = false;
                    rollStage = 0;
                    if (stage == 1) {
                        // 定庄：没点的真人当作已经摇过，播完结果接着走开门
                        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                            dealerRolled[seatIndex] = true;
                        }
                        rollStage = 2;
                        rollToken++;
                        lastEvent = "等不到人投骰，自动摇完定庄";
                        scheduleStage(rollToken, DEALER_DICE_MS, item -> enterOpenDealerRoll(item, true));
                        touch();
                        return;
                    }
                    lastEvent = "等不到人投骰，自动投骰开局";
                    if (game != null) {
                        game.revealOpenDice1();
                        game.revealOpenDice2();
                        game.ackRollDice(diceAnimMs());
                    }
                    touch();
                }
            }, waitMs, TimeUnit.MILLISECONDS);
        } catch (Exception exception) {
            // 调度器关了：别卡住开局
            awaitRoll = false;
            rollStage = 0;
        }
    }

    /**
     * 真人点了「投骰子」：把属于他那一步的骰子摇出去，播完再轮到下一个人。
     * <p>
     * 开桌那局要点三次（定庄 → 庄家摇开门 → 数到的那家摇开门），其余每局最多两次；
     * 轮到电脑摇的步骤不会等，所以玩家只会点自己该点的那几下。
     * 电脑摇骰或已经投过的局，这里什么都不做（点了也不算错）。
     *
     * @return 出错提示；正常返回 null
     */
    public synchronized String rollDice(String token) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "你已不在该房间中";
        }
        if (!awaitRoll || game == null || status != Status.PLAYING) {
            return null;
        }
        // 骰子是谁的就谁摇：别人点了不改任何状态，只回一句提示，
        // 免得房主手快，替该摇的那家把骰子摇掉
        int needSeat = needRollSeat();
        if (needSeat >= 0 && player.getSeat() != needSeat) {
            GamePlayer owner = seats[needSeat];
            return "这局该 " + (owner == null ? "庄家" : owner.getName()) + " 摇骰子";
        }
        if (rollStage == 1) {
            // ① 定庄：四家各摇各的两颗，真人一人点一次；四家都摇完才播结果、进开门
            int seat = player.getSeat();
            if (seat < 0 || seat >= 4) {
                return null;
            }
            if (dealerRolled[seat]) {
                return "你已经摇过了，等其他人摇完就定庄";
            }
            dealerRolled[seat] = true;
            lastEvent = player.getName() + " 摇出 " + diceTotal(seat) + " 点";
            // 还有真人的骰子没摇：留着提示，等他自己点
            boolean stillWaiting = false;
            for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
                if (isHumanSeat(seatIndex) && !dealerRolled[seatIndex]) {
                    stillWaiting = true;
                    break;
                }
            }
            // 每有人摇一次就重新计 9 秒：几个人轮流点，不会被第一个人的倒计时催走
            rollToken++;
            if (stillWaiting) {
                scheduleAutoRoll(rollToken);
                touch();
                return null;
            }
            awaitRoll = false;
            rollStage = 2;
            lastEvent = "四家摇骰定庄";
            scheduleStage(rollToken, DEALER_DICE_MS, item -> enterOpenDealerRoll(item, true));
            touch();
            return null;
        }
        if (rollStage == 2) {
            // ② 开门第一把：庄家这两颗出去，数到哪家播完再问那家
            awaitRoll = false;
            rollToken++;
            lastEvent = "庄家摇骰开门";
            game.revealOpenDice1();
            scheduleStage(rollToken, OPEN_ROLL_MS, item -> enterOpenPick(item, true));
            touch();
            return null;
        }
        // ③ 开门第二把：数到的那家这两颗出去，两把齐全，开抓
        awaitRoll = false;
        rollStage = 0;
        rollToken++;
        lastEvent = "摇骰开门";
        game.revealOpenDice2();
        game.ackRollDice(diceAnimMs());
        touch();
        return null;
    }

    /**
     * 这一步的骰子该哪个座位摇。
     *
     * <p>骰子是跟着人走的：定庄那一步四家各摇自己那一颗，谁点都推进，返回 {@code -1}；
     * 开门第一把固定是庄家摇；第二把是「从庄家数过去」数到的那家，所以看 {@code openSeat}。
     *
     * @return 该摇的座位；{@code -1} 表示谁点都行
     */
    private int needRollSeat() {
        if (rollStage <= 1) {
            return -1;
        }
        if (rollStage == 3 && game != null && game.getOpenSeat() >= 0) {
            return game.getOpenSeat();
        }
        return dealerSeat;
    }

    /** 再来一局（房主或单机玩家）；本桌 4 圈打满时开新桌并重新摇骰定庄 */
    public synchronized String nextHand(String token) {
        if (status == Status.PLAYING) {
            return "本局还没结束";
        }
        // 点「继续」本身就是一次真实操作：先把这一座从托管里收回来（扣的 2 分一并退回），
        // 再清「本局结束还没回来」的座位。顺序反过来就成了「人明明回来了，座位却被当没回来清掉」，
        // 单机房里唯一那个真人一走这条，房间会被判成没真人当场解散。
        reclaim(token, true);
        // BUG-070 口径（爸爸 2026-12-04）：托管只保到本局结束。
        // 这局打完了人还没回来，座位就收掉，别再让电脑替他打下一局——房主重新加人。
        int dropped = dropManagedSeats();
        if (dropped > 0 && hasEmptySeat()) {
            // 清完一个真人都不剩（单机房玩家掉线没回来）：整间删掉，别挂着
            if (dissolveIfNoHuman()) {
                return null;
            }
            resetToWaiting();
            return null;
        }
        GamePlayer requester = findByToken(token);
        if (requester == null) {
            return "不在房间中";
        }
        if (!singlePlayer && !isOwner(token)) {
            return "只有房主可以开始下一局";
        }
        // BUG-076：分不够开局分就不能开下一局（电脑不借分，BUG-029 不变）
        for (GamePlayer player : seats) {
            if (player == null || player.getTotalScore() >= settings.getInitialScore()) {
                continue;
            }
            if (player.isAi()) {
                // BUG-029：电脑没有钱包，以前这里每次自动补 loanScore，等于永远输不光；
                // 现在不给它借，带负分继续陪打，结算照实记账。
                continue;
            } else if (player.getToken().equals(token)) {
                return loanHint(player);
            } else {
                return "有玩家分不够开局，还差 " + loanNeeded(player.getTotalScore())
                        + " 分，需要先借分或充值";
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
        for (GameResult.Winner winner : res.getWinners()) {
            if (winner.getSeat() == dealerSeat) {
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
        // 新桌从第 1 手重新数：手数只在同一桌里有意义
        handNo = 0;
        roundIndex = 1;
        roundProgress = 0;
        tableOver = false;
        diceDecide = true;
        dealerSeat = 0;
    }

    /** 当前圈风：东 / 南 / 西 / 北 */
    public String roundWind() {
        String winds = "东南西北";
        int windIndex = Math.max(0, Math.min(winds.length() - 1, roundIndex - 1));
        return String.valueOf(winds.charAt(windIndex));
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

    /**
     * 广告票：借分之前先领一张，看满 {@link #LOAN_AD_SECONDS} 秒才允许换分。
     *
     * <p>为什么不在前端算完就直接发分：倒计时是前端写的，切后台、刷新页面都能绕，
     * 直接把接口调一遍更是连广告页都不用开。票和到期时间记在服务端，前端只负责展示。
     */
    public static class LoanAdTicket {
        public final String ticket;
        public final int seconds;
        public final String error;

        LoanAdTicket(String ticket, int seconds, String error) {
            this.ticket = ticket;
            this.seconds = seconds;
            this.error = error;
        }
    }

    /**
     * 还差多少分才够开局，还要看几次广告。
     *
     * <p>爸爸 2026-12-04 口径：广告一次只加 {@link GameSettings#getLoanScore()} 分（20），
     * 分已经扣到 -40 多的话，最起码要看三次才够开局——所以「借分」不能是一次性的，
     * 得能一段接一段看下去，直到分数够 20 为止。
     *
     * @param score 当前分
     * @return 还差的分；已经够就是 0
     */
    public int loanNeeded(int score) {
        return Math.max(0, settings.getInitialScore() - score);
    }

    /**
     * 还要看几次广告才够开局（向上取整）。
     *
     * @param score 当前分
     * @return 次数；已经够就是 0
     */
    public int loanAdCount(int score) {
        int per = Math.max(1, settings.getLoanScore());
        return (loanNeeded(score) + per - 1) / per;
    }

    /** 借分提示语：还差多少、要看几次，说清楚，别让人以为看一次就完事 */
    private String loanHint(GamePlayer player) {
        int need = loanNeeded(player.getTotalScore());
        int ads = loanAdCount(player.getTotalScore());
        return "你的分不够开局（要 " + settings.getInitialScore() + " 分，现在 " + player.getTotalScore()
                + " 分），还差 " + need + " 分，要看 " + ads + " 次广告（每次 "
                + settings.getLoanScore() + " 分），或者去充值";
    }

    /** 开始看借分广告：发一张票，前端倒计时结束后拿它来换分 */
    public synchronized LoanAdTicket startLoanAd(String token) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return new LoanAdTicket(null, 0, "不在房间中");
        }
        if (player.getTotalScore() >= settings.getInitialScore()) {
            return new LoanAdTicket(null, 0, "当前分数充足，不需要借分");
        }
        int seat = player.getSeat();
        if (seat < 0 || seat >= seats.length) {
            return new LoanAdTicket(null, 0, "座位异常，请重新进桌");
        }
        // 爸爸 2026-12-04：不再限「一局只能借一次」——欠 40 分就老老实实看三次广告，
        // 每看完一段拿到的票只换 20 分，够开局为止。
        long now = System.currentTimeMillis();
        String ticket = UUID.randomUUID().toString();
        loanTickets[seat] = ticket;
        loanTicketAt[seat] = now;
        loanTicketReadyAt[seat] = now + LOAN_AD_SECONDS * 1000L;
        touch();
        return new LoanAdTicket(ticket, LOAN_AD_SECONDS, null);
    }

    /** 借分：必须拿看满广告的票来换，分数见底时补一笔，继续打 */
    public synchronized String loan(String token, String ticket) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "不在房间中";
        }
        if (player.getTotalScore() >= settings.getInitialScore()) {
            return "当前分数充足，不需要借分";
        }
        int seat = player.getSeat();
        if (seat < 0 || seat >= seats.length) {
            return "座位异常，请重新进桌";
        }
        String want = loanTickets[seat];
        if (want == null || !want.equals(ticket)) {
            return "请先看完广告再领取";
        }
        long now = System.currentTimeMillis();
        if (now < loanTicketReadyAt[seat]) {
            return "广告还没看完，请稍等";
        }
        if (now - loanTicketAt[seat] > LOAN_TICKET_TTL_MS) {
            loanTickets[seat] = null;
            return "广告已失效，请重新观看";
        }
        loanTickets[seat] = null;
        loanUsed[seat]++;
        player.setTotalScore(player.getTotalScore() + settings.getLoanScore());
        lastEvent = player.getName() + " 借分 " + settings.getLoanScore();
        // BUG-036：借来的分不能等合并写，当场落
        persistScoresNow();
        // 爸爸 2026-12-04：欠得多就一段一段看——这一笔还不够就别说「借分失败」，
        // 前端按座位分自己判断还差几次，接着弹下一段广告
        if (player.getTotalScore() < settings.getInitialScore()) {
            lastEvent = player.getName() + " 借了 " + settings.getLoanScore() + " 分，还差 "
                    + loanNeeded(player.getTotalScore()) + " 分（再看 "
                    + loanAdCount(player.getTotalScore()) + " 次）";
            return null;
        }
        // 等待房间里本来就是「四家都准备好了、只差你这一分」，借完直接开局
        return startWhenAllReady(token);
    }

    /**
     * 给座位加分（充值到账、钱包带分进桌都走这里）。
     *
     * <p>只改座位分数，不动钱包：钱包那只在「不在牌局里充值」时用，
     * 两边各记一次就会重复上分。加完落一次存档，免得中途被系统杀掉丢分。
     *
     * @param token  座位凭据
     * @param points 加多少分，必须为正
     * @param reason 日志里写的原因（充值 / 带分进房）
     * @return 出错提示；正常返回 null
     */
    public synchronized String addScore(String token, int points, String reason) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "不在房间中";
        }
        if (points <= 0) {
            return "分数不合法";
        }
        player.setTotalScore(player.getTotalScore() + points);
        lastEvent = player.getName() + " " + reason + " " + points + " 分";
        // BUG-036：充到座位的分立刻落盘，等合并写会丢
        persistScoresNow();
        return null;
    }

    /**
     * 充值到座位：把折算好的分数直接加到当前座位，当场就能看到分数变了。
     *
     * @param token  座位凭据
     * @param points 到账分数
     * @return 出错提示；正常返回 null
     */
    public synchronized String recharge(String token, int points) {
        return addScore(token, points, "充值");
    }

    /** 每个座位摇出的骰子点数之和 */
    public int diceTotal(int seat) {
        return diceA[seat] + diceB[seat];
    }

    /**
     * 定庄那一步，这个座位是否已经摇过自己的骰子。
     * <p>
     * 电脑座位开局就算摇过，真人要点一次；前端据此知道自己这轮还要不要显示「投骰子」。
     *
     * @param seat 座位号 0~3
     * @return 已摇过返回 true
     */
    public boolean hasDealerRolled(int seat) {
        return seat >= 0 && seat < 4 && dealerRolled[seat];
    }

    public synchronized String act(String token, Action action) {
        GamePlayer player = findByToken(token);
        if (player == null) {
            return "不在这局游戏中";
        }
        // BUG-002：电脑座位的 token 是固定串（ai-1/ai-2/ai-3），谁都能猜到。
        // 电脑只由本地 AI 驱动，不接受客户端代为出牌。
        if (player.isAi()) {
            return "电脑座位不能代操作";
        }
        if (game == null || status != Status.PLAYING) {
            return "游戏未开始";
        }
        if (!game.act(player.getSeat(), action)) {
            return "当前不能执行该操作";
        }
        // 这一手是真的点了（不是引擎替打），把「最后一次动手」往后推
        noteSeatAct(player.getSeat());
        if (game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
            lastEvent = "本局结束";
        }
        touch();
        return null;
    }

    public synchronized void touch() {
        lastActive = System.currentTimeMillis();
        persistScores();
    }

    /**
     * 注入本机积分账本。
     *
     * <p>必须在 {@link #addHuman} 之前调：入座那一下就要按昵称把上次的分读回来，
     * 晚一步注入，玩家已经被按开局分填过了。
     *
     * @param scoreArchive 账本；给 null 表示不记账（单元测试用）
     */
    public void setScoreArchive(ScoreArchive scoreArchive) {
        this.scoreArchive = scoreArchive;
    }

    /**
     * 把四家的分写进本机账本（只记真人，电脑不占名字）。
     *
     * <p>凡是改动分数的地方最后都会调 {@link #touch()}，所以挂在这儿一处就够：
     * 结算、借分、充值、退房、散场全都能落盘。账本自己会比对内容，
     * 分数没变时不重复写文件，轮询再勤也不心疼磁盘。
     *
     * <p>BUG-030 不是缺陷，是口径：真人中途退出 / 掉线转电脑后，这一座**不再记账**。
     * 用户 2026-12-03 拍板原话「他都退了分已经扣了，就算胡了也和他没关系了，除非是回来了」——
     * 退出当场已按 {@link #QUIT_PENALTY} 扣分并落盘，之后这座由电脑接着打，
     * 赢输都不再记到这个人头上；人回来了再重新计分（收回座位见 BUG-051）。
     * 所以这里跳过 isAi 是对的，不要为了「补记」把电脑战绩写进玩家账本。
     */
    public synchronized void persistScores() {
        if (scoreArchive == null) {
            return;
        }
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi()) {
                scoreArchive.putDeferred(player.getLedgerKey(), player.getTotalScore());
            }
        }
        // BUG-036：出牌路径上只改内存，1.2s 内合并成一次写盘；
        // 这里原来每人一次「读盘验签 + 整份覆盖写」，而调用链都持着 Room 的锁，
        // 一步出牌的 IO 就把 4 个客户端的轮询一起堵在锁外面。
        scoreArchive.flushSoon();
    }

    /**
     * 立刻落账（BUG-036）：结算、退房、散场、借分这些「关掉 App 也不能丢」的点用它。
     *
     * <p>和 {@link #persistScores()} 的差别只有一句：前者合并写，这里当场写。
     */
    public synchronized void persistScoresNow() {
        if (scoreArchive == null) {
            return;
        }
        for (GamePlayer player : seats) {
            if (player != null && !player.isAi()) {
                scoreArchive.putDeferred(player.getLedgerKey(), player.getTotalScore());
            }
        }
        scoreArchive.flushNow();
    }

    /**
     * BUG-046：散场专用落账 —— 除了还在座上的真人，**中途退出转成电脑的那几座也要写**。
     *
     * <p>和 {@link #persistScores()} 的差别只有一句：退出的人（{@code tookOverFromHuman}）
     * 也算真人。理由是散场那一刻这一局已经按荒庄结完了，这是这座最后一次落账：
     * 退出时只落了扣分那一笔，散场按荒庄算出来的进出不写就凭空蒸发，
     * 四个人的分在账本上也不再零和。
     *
     * <p>BUG-030 的口径不受影响：那说的是「退出以后接着打的赢输不记」，
     * 这里只在房间散场这一次、把**同一局**的结算写进去，之后没有下一局了。
     */
    public synchronized void persistScoresAtClose() {
        if (scoreArchive == null) {
            return;
        }
        int diff = 0;
        for (GamePlayer player : seats) {
            // 写：还在座上的真人，或者中途转电脑的那几座（BUG-046）；
            // 纯电脑座位不记账
            if (player == null || (player.isAi() && !player.isTookOverFromHuman())) {
                continue;
            }
            int actual = player.getTotalScore();
            // 2026-12-07 爸爸口径：托管 / 中途退出就等于「跑了」——当场已扣 QUIT_PENALTY，
            // 之后电脑替他打的输赢与他无关，账本写托管那一刻的快照。
            int booked = player.isManagedPenalty() ? player.getManagedFromScore() : actual;
            scoreArchive.putDeferred(player.getLedgerKey(), booked);
            diff += booked - actual;
        }
        if (diff != 0) {
            // 这一局托管座位那部分进出不能凭空消失，也不能摊到别家头上：
            // 记进「托管差额」公共科目，四个玩家的账加起来仍然是平的。
            // 注意 peek() 会先按磁盘回灌内存，所以这里要先把玩家那几笔写下去再读，否则刚写的分被冲掉。
            scoreArchive.flushNow();
            // BUG-113：peek 的 -1 是「没记过」的哨兵，不能当余额；记过就原样取（允许为负）。
            // 以前写的是 (pool < 0 ? 0 : pool)，把「记过的负数余额」也当成 0 —— 托管者先输后赢时
            // 那笔欠账就被悄悄划平，账本合计比真实分多出 |pool|。
            // OO-08：两本账的现值必须在同一批写之前读完 —— peek 会按磁盘回灌内存，
            // 先写一本再 peek 另一本，会把刚写还没落盘的那一本冲掉。
            int pool = scoreArchive.has(MANAGED_POOL_KEY) ? scoreArchive.peek(MANAGED_POOL_KEY) : 0;
            int raw = scoreArchive.has(MANAGED_RAW_KEY) ? scoreArchive.peek(MANAGED_RAW_KEY) : 0;
            // 记的是「本该记到他头上、但不记了」的那部分：玩家账本合计 + 这个科目 == 实际合计
            // BUG-113：以前写的是 (pool < 0 ? 0 : pool)，托管者先输后赢时上一次欠的负数被当成 0
            // 再接新差额 —— 等于把那笔欠账悄悄划平，账本合计比真实分多出 |pool|。公共科目允许为负，原样累加。
            scoreArchive.putDeferred(MANAGED_POOL_KEY, pool - diff);
            // OO-08：影子账按 -diff 原样累加（不读现值），给启动自检留一份可比对的依据
            scoreArchive.putDeferred(MANAGED_RAW_KEY, raw - diff);
        }
        // 散场这一笔必须当场落（BUG-036）：房间马上要没了，等合并写就等于不写
        scoreArchive.flushNow();
        trace("settle", "diff=" + diff + " hands=" + handNo);
    }

    public synchronized void checkFinished() {
        if (status == Status.PLAYING && game != null && game.getPhase() == Game.Phase.FINISHED) {
            status = Status.FINISHED;
            // 结算这一下落盘：玩家看完结算页直接关 App，分也不能丢
            persistScoresNow();
            // 爸爸 2026-12-04：这局结束了人还没回来（座位都是 / 只剩电脑），房间到这里就结束，
            // 直接删掉重新加人，别留着空转
            dissolveIfNoHuman();
        }
    }

    public boolean isEmpty() {
        return playerCount() == 0;
    }
}

