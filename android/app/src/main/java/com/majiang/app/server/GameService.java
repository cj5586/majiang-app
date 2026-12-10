package com.majiang.app.server;

import android.util.Log;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.security.RunLog;

import java.util.ArrayList;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 房间管理：创建 / 加入 / 开始 / 清理。
 *
 * 与 Spring 版 RoomService 的唯一差别：
 * 原来的 @PostConstruct / @PreDestroy 换成显式的 start() / stop()，
 * 由 MajiangApp.onCreate / onTerminate 调用。
 *
 * @author PC
 */
public class GameService {

    /** 电脑思考时间（毫秒）：吃、碰、杠、出牌前都等这么久，让玩家看清是谁在动 */
    private static final long AI_DELAY_MS = 2000;
    /** 单机模式电脑思考时间（同样留 2 秒，别催得人眼花） */
    private static final long AI_DELAY_SINGLE_MS = 2000;
    /** 房间空闲回收时间 */
    private static final long ROOM_TTL_MS = 60 * 60 * 1000L;

    /**
     * OO-17：一局打到一半、真人却整整 30 分钟没动过手，也当僵尸房收掉。
     * <p>只管「全员托管卡在 PLAYING」这种极端情况：hasHuman() 把托管算成人在，
     * 上面那条 stale 又只收非 PLAYING 的房间，两条路都进不去，房就一直挂着。
     * <p>平时不触发 —— 只要有一个真人出过牌，计时就重来；正常一局也就几分钟。
     */
    private static final long PLAYING_IDLE_MS = 30 * 60 * 1000L;
    /**
     * O-04：每房独立调度池的房数上限。
     *
     * <p>每房两条单线程（节奏 / 判负各一条），48 房也就 96 条守护线程，
     * 对本机开的这间小服务器够了；多出来的房退回共享池，不至于把线程数顶爆。
     */
    private static final int ROOM_POOL_MAX = 48;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    /** O-04：房间自己的两条调度线程（节奏、判负），拆房时整对收掉 */
    private final Map<String, ScheduledExecutorService[]> roomPools = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private volatile ScheduledExecutorService scheduler;
    /**
     * BUG-038：超时 / 断线托管这类「到点必须动」的计时单独一个池。
     *
     * <p>以前 AI 思考、骰子节奏、出牌间隔、超时判负全挤在同一个 8 线程池里，
     * 一局 AI 任务在锁上等着，别家的超时就跟着排队，看着像「超时不生效」。
     * 现在按用途拆开：节奏类走 {@link #scheduler}，判负/托管类走这个池，
     * 互不占线程；清理任务再单独一条线程，免得周期任务被卡死。
     */
    private volatile ScheduledExecutorService timerScheduler;
    /** 房间空闲回收：独立单线程，异常也不会连累牌局计时 */
    private volatile ScheduledExecutorService cleanupScheduler;
    /** 本机积分账本：房间创建时交给 Room，入座恢复、分数变动落盘 */
    private final ScoreArchive scoreArchive;

    /** 不带账本也能建（单元测试、临时对局）；正式运行时用下面那个构造 */
    public GameService() {
        this(null);
    }

    /**
     * @param scoreArchive 本机积分账本，可为 null
     */
    public GameService(ScoreArchive scoreArchive) {
        this.scoreArchive = scoreArchive;
    }

    /** 账本对外可见：查分、充值、改名都要用它 */
    public ScoreArchive scoreArchive() {
        return scoreArchive;
    }

    /** 替代 @PostConstruct：创建定时器线程池并挂上房间清理任务 */
    public void start() {
        if (scheduler != null) {
            return;
        }
        scheduler = Executors.newScheduledThreadPool(8, item -> {
            Thread worker = new Thread(item, "mahjong-timer");
            worker.setDaemon(true);
            return worker;
        });
        // BUG-038：判负/托管计时与节奏分开，各自 4 线程足够——任务都是「到点抢锁做一下」
        timerScheduler = Executors.newScheduledThreadPool(4, item -> {
            Thread worker = new Thread(item, "mahjong-deadline");
            worker.setDaemon(true);
            return worker;
        });
        cleanupScheduler = Executors.newSingleThreadScheduledExecutor(item -> {
            Thread worker = new Thread(item, "mahjong-cleanup");
            worker.setDaemon(true);
            return worker;
        });
        cleanupScheduler.scheduleWithFixedDelay(this::cleanupSafe, 5, 5, TimeUnit.MINUTES);
        // OO-08：启动自检 —— 托管差额的实际账和影子账对一下，不平就留痕（设置页也会看到）
        if (scoreArchive != null) {
            int diff = scoreArchive.auditTwoBook(Room.MANAGED_POOL_KEY, Room.MANAGED_RAW_KEY);
            if (diff != 0) {
                Log.w("LEDGER", "账本自检不平：托管差额两本账差 " + diff + " 分");
            }
        }
    }

    /** 周期任务吞掉异常：一次清理炸了不能把后面的回收全停掉 */
    private void cleanupSafe() {
        try {
            cleanup();
        } catch (Throwable throwable) {
            Log.w("GameService", "房间回收失败，下一轮再试", throwable);
        }
    }

    /** 替代 @PreDestroy：退出时收起线程池，避免线程泄漏 */
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        if (timerScheduler != null) {
            timerScheduler.shutdownNow();
            timerScheduler = null;
        }
        if (cleanupScheduler != null) {
            cleanupScheduler.shutdownNow();
            cleanupScheduler = null;
        }
        for (String id : new ArrayList<>(roomPools.keySet())) {
            releaseRoomPools(id);
        }
        rooms.clear();
    }

    /**
     * O-04：给新房间配一对专属线程。
     *
     * <p>以前所有房挤同一个 8 线程池，一桌的 AI 思考排在锁上，别桌的超时跟着晚到，
     * 看着就是「倒计时归零、牌桌不动」。现在每房两条单线程：同房内本来就是串行事件，
     * 串着跑不吃亏；跨房彻底互不占线程。
     *
     * @param id 房间号
     * @return 长度 2 的数组 {节奏, 判负}；超过上限或建不起来返回 null（调用方退回共享池）
     */
    private synchronized ScheduledExecutorService[] newRoomPools(String id) {
        // BUG-109：判定「到没到上限」和真正占位必须在同一把锁里。
        // 以前先判 size 再 put，中间没有互斥，并发建房能越过 ROOM_POOL_MAX。
        if (roomPools.size() >= ROOM_POOL_MAX) {
            return null;
        }
        try {
            ScheduledExecutorService rhythm = Executors.newSingleThreadScheduledExecutor(item -> {
                Thread worker = new Thread(item, "mahjong-room-" + id);
                worker.setDaemon(true);
                return worker;
            });
            ScheduledExecutorService deadline = Executors.newSingleThreadScheduledExecutor(item -> {
                Thread worker = new Thread(item, "mahjong-room-" + id + "-dl");
                worker.setDaemon(true);
                return worker;
            });
            ScheduledExecutorService[] pair = new ScheduledExecutorService[]{rhythm, deadline};
            roomPools.put(id, pair);
            return pair;
        } catch (Throwable worker) {
            Log.w("GameService", "房间 " + id + " 建独立调度线程失败，退回共享池", worker);
            return null;
        }
    }

    /**
     * 拆房：把这一对线程收掉，已排队的任务不再执行。
     *
     * <p>用 {@code shutdown()} 不用 {@code shutdownNow()}：这个回调常常正跑在这条线程上，
     * 中断自己会让后面的收尾动作半途而废；队列里都是「到点看一眼」的一次性任务，取消掉就够了。
     */
    private void releaseRoomPools(String id) {
        ScheduledExecutorService[] pair = roomPools.remove(id);
        if (pair == null) {
            return;
        }
        for (ScheduledExecutorService scheduledexecutorservice : pair) {
            if (scheduledexecutorservice != null) {
                scheduledexecutorservice.shutdown();
            }
        }
    }

    /** 这个房有没有自己的调度线程（测试 / 排查用） */
    public boolean hasOwnPools(String roomId) {
        return roomId != null && roomPools.containsKey(roomId.trim());
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    /** 判负 / 断线托管用的计时池（BUG-038）；未启动时退回主池 */
    public ScheduledExecutorService timerScheduler() {
        return timerScheduler != null ? timerScheduler : scheduler;
    }

    /**
     * 定期清理：把长时间没人、也没打完的房间收掉，防止内存越攒越多。
     */
    private void cleanup() {
        long now = System.currentTimeMillis();
        for (Map.Entry<String, Room> entry : new ArrayList<>(rooms.entrySet())) {
            Room room = entry.getValue();
            // 爸爸 2026-12-04：一个真人都不剩的房间不用等一小时，直接删（托管清座后可能停在这里）
            boolean noHuman = !room.hasHuman();
            boolean stale = !noHuman && now - room.getLastActive() > ROOM_TTL_MS
                    && room.getStatus() != Room.Status.PLAYING;
            // OO-17：开着局却没人真动过手（全员托管 + 引擎卡住），也收
            boolean zombiePlaying = !noHuman && !stale
                    && room.idlePlayingTooLong(now, PLAYING_IDLE_MS);
            if (!noHuman && !stale && !zombiePlaying) {
                continue;
            }
            // BUG-109：删房只有一条路径 —— 和 dissolveIfNoHuman 一样先 close() 结账再摘掉。
            // 以前这里直接 remove + 收线程，没走 close()/persistScoresAtClose，上一局的账不落。
            try {
                room.close();
            } catch (Throwable throwable) {
                Log.w("GameService", "房间 " + entry.getKey() + " 关闭落账失败", throwable);
            }
            RunLog.info("ROOM", "room=" + entry.getKey() + " op=purge reason="
                    + (noHuman ? "no-human" : zombiePlaying ? "playing-idle-30m" : "idle-1h"));
            rooms.remove(entry.getKey());
            releaseRoomPools(entry.getKey());
        }
    }

    /* ------------------------------------------------------------------ */

    public Room createRoom(String roomName, String playerName, GameSettings settings, boolean single) {
        return createRoom(roomName, playerName, settings, single, null);
    }

    /**
     * 建房。
     *
     * @param roomName    房间名
     * @param playerName  房主昵称
     * @param settings    规则
     * @param single      是否单机（自带三家电脑）
     * @param deviceToken 房主设备 token，可为 null（退回随机 UUID）
     * @return 新房间
     */
    public Room createRoom(String roomName, String playerName, GameSettings settings,
                           boolean single, String deviceToken) {
        GameSettings st = normalize(settings);
        String id = newRoomId();
        String name = roomName == null || roomName.trim().isEmpty()
                ? (single ? "单机对局" : playerName + " 的房间") : roomName.trim();
        // O-04：这一房自己的两条线程；到上限或建不出来就退回共享池
        ScheduledExecutorService[] own = newRoomPools(id);
        ScheduledExecutorService rhythm = own != null ? own[0] : scheduler;
        ScheduledExecutorService deadline = own != null ? own[1] : timerScheduler;
        Room room = new Room(id, name, st, single, rhythm, single ? AI_DELAY_SINGLE_MS : AI_DELAY_MS);
        // BUG-109：建房中途抛异常（addHuman 失败、房间构造异常）要把刚占的两条线程还回去，
        // 否则房间没建成，线程池里白留一对空转线程。下面整段包在 try 里。
        try {
        // BUG-038：判负 / 断线托管走独立计时池，别跟 AI 节奏抢那 8 个线程
        room.setTimerScheduler(deadline);
        // 爸爸 2026-12-04：房间里一个真人都不剩时，Room 自己结账并喊一声，这里把它从表里摘掉
        room.setOnDissolved(() -> {
            rooms.remove(id);
            releaseRoomPools(id);
        });
        // 账本要在 addHuman 之前挂上：入座那一下就要把上次的分读回来
        room.setScoreArchive(scoreArchive);
        GamePlayer host = room.addHuman(playerName, deviceToken);
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        if (single) {
            // 单机也要先在等待页点「准备」才能开局：三家电脑入座即算准备好，
            // 玩家点一下准备，四家齐了自动开局（避免一进来就发牌、还没看清就开始了）
            room.addAi();
            room.addAi();
            room.addAi();
            room.setLastEvent("人已到齐，点「准备」开始牌局");
        }
        rooms.put(id, room);
        // OO-11：建房留痕（建房是整条时间线的起点，后面按 room= 就能串起来）
        RunLog.info("ROOM", "room=" + id + " op=create single=" + (single ? 1 : 0)
                + " host=" + playerName + " seat0=" + (host == null ? "-" : host.getSeat()));
        return room;
        } catch (RuntimeException ex) {
            releaseRoomPools(id);
            throw ex;
        }
    }

    public GamePlayer joinRoom(String roomId, String playerName) {
        return joinRoom(roomId, playerName, null);
    }

    /**
     * 加入房间。
     *
     * @param roomId      房间号
     * @param playerName  昵称
     * @param deviceToken 加入者设备 token，可为 null（退回随机 UUID）
     * @return 入座的玩家
     */
    public GamePlayer joinRoom(String roomId, String playerName, String deviceToken) {
        Room room = require(roomId);
        if (room.getStatus() == Room.Status.PLAYING) {
            throw new ApiException("该房间已经开始游戏");
        }
        if (room.freeSeat() < 0) {
            throw new ApiException("房间已满（4 人）");
        }
        GamePlayer player = room.addHuman(playerName, deviceToken);
        if (player == null) {
            throw new ApiException("房间已满（4 人）");
        }
        room.setLastEvent(playerName + " 加入房间");
        RunLog.info("ROOM", "room=" + room.getId() + " op=join name=" + playerName + " seat=" + player.getSeat());
        return player;
    }

    public Room require(String roomId) {
        Room room = roomId == null ? null : rooms.get(roomId.trim());
        if (room == null) {
            throw new ApiException("房间不存在或已解散");
        }
        return room;
    }

    public Room find(String roomId) {
        return roomId == null ? null : rooms.get(roomId.trim());
    }

    public void remove(String roomId) {
        if (roomId == null) {
            return;
        }
        rooms.remove(roomId);
        // O-04：关房（踢人 / 房主散场）走的也是这里，顺手把这一房的调度线程收掉
        releaseRoomPools(roomId.trim());
    }

    public Map<String, Room> rooms() {
        return rooms;
    }

    /**
     * 生成一个没被占用的 6 位房号（撞了就重试）。
     *
     * @return 新房号
     */
    private String newRoomId() {
        for (int index = 0; index < 500; index++) {
            String id = String.valueOf(100000 + random.nextInt(900000));
            if (!rooms.containsKey(id)) {
                return id;
            }
        }
        throw new ApiException("房间号已用尽");
    }

    public static GameSettings normalize(GameSettings in) {
        GameSettings st = in == null ? new GameSettings() : in;
        int sec = st.getTurnSeconds();
        if (sec < 5) {
            sec = 5;
        }
        if (sec > 60) {
            sec = 60;
        }
        st.setTurnSeconds(sec);
        if (st.isHunEnabled()) {
            st.setHunCode(-1);
        }
        return st;
    }
}
