package com.majiang.majiang.web;

import com.majiang.majiang.engine.Action;
import com.majiang.majiang.engine.GamePlayer;
import com.majiang.majiang.room.ApiException;
import com.majiang.majiang.room.GameView;
import com.majiang.majiang.room.Room;
import com.majiang.majiang.room.RoomService;
import com.majiang.majiang.rule.GameSettings;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 游戏 REST 接口。前端通过轮询 /api/rooms/{id}/state 获取最新状态。
 * @author PC
 */
@RestController
@RequestMapping("/api")
public class GameController {

    private final RoomService roomService;

    public GameController(RoomService roomService) {
        this.roomService = roomService;
    }

    @ExceptionHandler(ApiException.class)
    public Map<String, Object> handleApiException(ApiException e) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", false);
        r.put("message", e.getMessage());
        return r;
    }

    /* ------------------------------- 创建 / 加入 ------------------------------ */

    public static class CreateRequest {
        public String playerName;
        public String roomName;
        public String mode = "online";
        public GameSettings settings;
    }

    @PostMapping("/rooms")
    public Map<String, Object> create(@RequestBody(required = false) CreateRequest req) {
        if (req == null) {
            req = new CreateRequest();
        }
        String playerName = clean(req.playerName, "玩家");
        boolean single = "single".equalsIgnoreCase(req.mode);
        Room room = roomService.createRoom(req.roomName, playerName, req.settings, single);
        GamePlayer host = room.getSeats()[0] == null ? room.getSeats()[1] : room.getSeats()[0];
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", host.getToken());
        data.put("seat", host.getSeat());
        data.put("single", room.isSinglePlayer());
        data.put("state", GameView.build(room, host));
        return ok(data);
    }

    public static class JoinRequest {
        public String roomId;
        public String playerName;
    }

    @PostMapping("/rooms/join")
    public Map<String, Object> join(@RequestBody JoinRequest req) {
        if (req == null) {
            throw new ApiException("参数错误");
        }
        GamePlayer me = roomService.joinRoom(req.roomId, clean(req.playerName, "玩家"));
        Room room = roomService.require(req.roomId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", me.getToken());
        data.put("seat", me.getSeat());
        data.put("state", GameView.build(room, me));
        return ok(data);
    }

    @GetMapping("/rooms")
    public Map<String, Object> list() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Room r : roomService.rooms().values()) {
            if (r.getStatus() == Room.Status.PLAYING) {
                continue;
            }
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("roomId", r.getId());
            m.put("name", r.getName());
            m.put("players", r.playerCount());
            m.put("status", r.getStatus().name());
            list.add(m);
        }
        return ok(list);
    }

    @GetMapping("/rooms/{id}/exists")
    public Map<String, Object> exists(@PathVariable String id) {
        Room room = roomService.find(id);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exists", room != null);
        if (room != null) {
            data.put("status", room.getStatus().name());
            data.put("players", room.playerCount());
            data.put("name", room.getName());
        }
        return ok(data);
    }

    /* ------------------------------- 房间操作 ------------------------------ */

    @PostMapping("/rooms/{id}/start")
    public Map<String, Object> start(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.require(id);
        String err = room.start(body.get("token"));
        if (err != null) {
            throw new ApiException(err);
        }
        return ok(state(room, body.get("token")));
    }

    @PostMapping("/rooms/{id}/addAi")
    public Map<String, Object> addAi(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.require(id);
        if (!room.isOwner(body.get("token"))) {
            throw new ApiException("只有房主可以添加电脑");
        }
        if (room.getStatus() == Room.Status.PLAYING) {
            throw new ApiException("游戏已开始");
        }
        if (room.freeSeat() < 0) {
            throw new ApiException("房间已满");
        }
        room.addAi();
        room.touch();
        return ok(state(room, body.get("token")));
    }

    /** 玩家点「投骰子」：开局摇骰这一步等真人点了才滚骰子 */
    @PostMapping("/rooms/{id}/roll")
    public Map<String, Object> roll(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.require(id);
        String err = room.rollDice(body.get("token"));
        if (err != null) {
            throw new ApiException(err);
        }
        return ok(state(room, body.get("token")));
    }

    @PostMapping("/rooms/{id}/next")
    public Map<String, Object> next(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.require(id);
        String err = room.nextHand(body.get("token"));
        if (err != null) {
            throw new ApiException(err);
        }
        return ok(state(room, body.get("token")));
    }

    @PostMapping("/rooms/{id}/loan")
    public Map<String, Object> loan(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.require(id);
        String err = room.loan(body.get("token"));
        if (err != null) {
            throw new ApiException(err);
        }
        return ok(state(room, body.get("token")));
    }

    @PostMapping("/rooms/{id}/leave")
    public Map<String, Object> leave(@PathVariable String id, @RequestBody Map<String, String> body) {
        Room room = roomService.find(id);
        if (room != null) {
            room.removeByToken(body.get("token"));
            if (room.isEmpty()) {
                roomService.remove(id);
            }
        }
        return ok(null);
    }

    public static class ActionRequest {
        public String token;
        public String type;
        public Integer tileId;
        public Integer tileCode;
        public Integer chiIndex;
    }

    @PostMapping("/rooms/{id}/action")
    public Map<String, Object> action(@PathVariable String id, @RequestBody ActionRequest req) {
        Room room = roomService.require(id);
        if (req == null || req.type == null) {
            throw new ApiException("参数错误");
        }
        Action action = new Action(parseType(req.type));
        if (req.tileId != null) {
            action.setTileId(req.tileId);
        }
        if (req.tileCode != null) {
            action.setTileCode(req.tileCode);
        }
        if (req.chiIndex != null) {
            action.setChiIndex(req.chiIndex);
        }
        String err = room.act(req.token, action);
        if (err != null) {
            throw new ApiException(err);
        }
        return ok(state(room, req.token));
    }

    @GetMapping("/rooms/{id}/state")
    public Map<String, Object> stateApi(@PathVariable String id, @RequestParam String token) {
        Room room = roomService.require(id);
        return ok(state(room, token));
    }

    private Map<String, Object> state(Room room, String token) {
        room.checkFinished();
        GamePlayer me = room.findByToken(token);
        if (me == null) {
            throw new ApiException("你已不在该房间中");
        }
        return GameView.build(room, me);
    }

    private Action.Type parseType(String type) {
        try {
            return Action.Type.valueOf(type.trim().toUpperCase());
        } catch (Exception e) {
            throw new ApiException("未知操作：" + type);
        }
    }

    private String clean(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) {
            return fallback;
        }
        String n = name.trim();
        return n.length() > 12 ? n.substring(0, 12) : n;
    }

    private Map<String, Object> ok(Object data) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        r.put("data", data);
        return r;
    }
}
