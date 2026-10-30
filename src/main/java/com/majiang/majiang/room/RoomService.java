package com.majiang.majiang.room;

import com.majiang.majiang.engine.GamePlayer;
import com.majiang.majiang.rule.GameSettings;
import org.springframework.stereotype.Service;

import javax.annotation.PostConstruct;
import javax.annotation.PreDestroy;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 房间管理：创建 / 加入 / 开始 / 清理。
 * @author PC
 */
@Service
public class RoomService {

    /** 电脑思考时间（毫秒），让前端能看到过程（太短的话一次轮询就跳过好几步） */
    private static final long AI_DELAY_MS = 700;
    /** 房间空闲回收时间 */
    private static final long ROOM_TTL_MS = 60 * 60 * 1000L;

    private final Map<String, Room> rooms = new ConcurrentHashMap<>();
    private final Random random = new Random();
    private ScheduledExecutorService scheduler;

    @PostConstruct
    public void init() {
        scheduler = Executors.newScheduledThreadPool(8, r -> {
            Thread t = new Thread(r, "mahjong-timer");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::cleanup, 5, 5, TimeUnit.MINUTES);
    }

    @PreDestroy
    public void destroy() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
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
        Room room = new Room(id, name, st, single, scheduler, single ? 700 : AI_DELAY_MS);
        GamePlayer host = room.addHuman(playerName);
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        if (single) {
            room.addAi();
            room.addAi();
            room.addAi();
            String err = room.start(host.getToken());
            if (err != null) {
                throw new ApiException(err);
            }
            room.setLastEvent("单机对局开始");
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
