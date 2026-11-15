package com.majiang.app.server;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.majiang.rule.GameSettings;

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

    /** 电脑思考时间（毫秒），让前端能看到过程（太短的话一次轮询就跳过好几步） */
    private static final long AI_DELAY_MS = 700;
    /** 单机模式电脑思考时间（快一点，体验更紧凑） */
    private static final long AI_DELAY_SINGLE_MS = 700;
    /** 房间空闲回收时间 */
    private static final long ROOM_TTL_MS = 60 * 60 * 1000L;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private volatile ScheduledExecutorService scheduler;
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
        scheduler = Executors.newScheduledThreadPool(8, r -> {
            Thread t = new Thread(r, "mahjong-timer");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::cleanup, 5, 5, TimeUnit.MINUTES);
    }

    /** 替代 @PreDestroy：退出时收起线程池，避免线程泄漏 */
    public void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
            scheduler = null;
        }
        rooms.clear();
    }

    public ScheduledExecutorService scheduler() {
        return scheduler;
    }

    private void cleanup() {
        long now = System.currentTimeMillis();
        rooms.entrySet().removeIf(e -> {
            Room r = e.getValue();
            boolean stale = now - r.getLastActive() > ROOM_TTL_MS;
            return stale && r.getStatus() != Room.Status.PLAYING;
        });
    }

    /* ------------------------------------------------------------------ */

    public Room createRoom(String roomName, String playerName, GameSettings settings, boolean single) {
        GameSettings st = normalize(settings);
        String id = newRoomId();
        String name = roomName == null || roomName.trim().isEmpty()
                ? (single ? "单机对局" : playerName + " 的房间") : roomName.trim();
        Room room = new Room(id, name, st, single, scheduler, single ? AI_DELAY_SINGLE_MS : AI_DELAY_MS);
        // 账本要在 addHuman 之前挂上：入座那一下就要把上次的分读回来
        room.setScoreArchive(scoreArchive);
        GamePlayer host = room.addHuman(playerName);
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        if (single) {
            room.addAi();
            room.addAi();
            room.addAi();
            String err = room.start(host.getToken());
            // 分数见底不算建房失败：房间留在等待状态，前端一进来就把借分广告拉起来。
            // 借分接口挂在房间上（/api/rooms/{id}/loan），在建房这一步把人挡回去就没地方记账了，
            // 玩家只能对着首页一行提示发愣
            if (err != null && !err.contains("见底")) {
                throw new ApiException(err);
            }
            room.setLastEvent(err == null ? "单机对局开始" : err);
        }
        rooms.put(id, room);
        return room;
    }

    public GamePlayer joinRoom(String roomId, String playerName) {
        Room room = require(roomId);
        if (room.getStatus() == Room.Status.PLAYING) {
            throw new ApiException("该房间已经开始游戏");
        }
        if (room.freeSeat() < 0) {
            throw new ApiException("房间已满（4 人）");
        }
        GamePlayer p = room.addHuman(playerName);
        if (p == null) {
            throw new ApiException("房间已满（4 人）");
        }
        room.setLastEvent(playerName + " 加入房间");
        return p;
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
        rooms.remove(roomId);
    }

    public Map<String, Room> rooms() {
        return rooms;
    }

    private String newRoomId() {
        for (int i = 0; i < 500; i++) {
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
        String mode = st.getMultiWinMode() == null ? "NEAREST" : st.getMultiWinMode().toUpperCase();
        if (!"NEAREST".equals(mode) && !"ALL".equals(mode) && !"FIRST".equals(mode)) {
            mode = "NEAREST";
        }
        st.setMultiWinMode(mode);
        if (st.isHunEnabled()) {
            st.setHunCode(-1);
        }
        return st;
    }
}
