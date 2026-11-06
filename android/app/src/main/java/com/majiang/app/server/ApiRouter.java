package com.majiang.app.server;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.GameView;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.wallet.WalletStore;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API 路由：把原来 Spring 的 GameController / RulesController 手写实现一遍。
 *
 * 前端调用方式与网页版完全一致，返回体同样是 {success, data, message} 三段式，
 * 所以 assets 里的前端代码一行都不用改。
 *
 * @author PC
 */
public class ApiRouter {

    private static final String TAG = "ApiRouter";
    /** 充值比例：1 元 = 20 分，跟网页版 WalletController 保持一致 */
    private static final int POINTS_PER_YUAN = 20;
    /** 单笔下限（元） */
    private static final int MIN_YUAN = 1;
    /** 单笔上限（元），防手滑 */
    private static final int MAX_YUAN = 10000;

    private final GameService gameService;
    private final Context context;
    private final Gson gson;
    /** 本机钱包：不在牌局里充的分先存这儿，坐进牌桌时再上分 */
    private final WalletStore walletStore;

    public ApiRouter(Context context, GameService gameService) {
        this.context = context.getApplicationContext();
        this.gameService = gameService;
        this.walletStore = new WalletStore(this.context);
        // 不要序列化 null，和 Spring 的 Jackson 默认行为保持一致，省流量也更干净
        this.gson = new GsonBuilder().serializeNulls().create();
    }

    /** 路由结果：正文 + MIME 类型 */
    public static class Result {
        public final String body;
        public final String mimeType;

        Result(String body, String mimeType) {
            this.body = body;
            this.mimeType = mimeType;
        }
    }

    /* ================================================================== */
    /* 统一入口                                                            */
    /* ================================================================== */

    /**
     * @param method HTTP 方法（GET / POST）
     * @param path   不带 query 的路径，例如 /api/rooms/123456/state
     * @param query  query 参数（token 等）
     * @param body   POST 的原始请求体（可能是 null）
     */
    public Result handle(String method, String path, Map<String, List<String>> query, String body) {
        try {
            return dispatch(method, path, query, body);
        } catch (ApiException e) {
            return json(fail(e.getMessage()));
        } catch (Exception e) {
            Log.e(TAG, "接口处理异常: " + method + " " + path, e);
            return json(fail("服务器异常：" + e.getMessage()));
        }
    }

    private Result dispatch(String method, String path, Map<String, List<String>> query, String body) {
        String[] p = path.split("/");
        // p[0] 是空串，p[1] = "api"

        if (p.length < 3) {
            return json(fail("接口不存在"));
        }

        /* ---------------------------- 文档 ---------------------------- */
        if ("rules".equals(p[2]) && p.length == 3) {
            return new Result(readAsset("README.md", "# 规则暂不可用"), "text/markdown; charset=utf-8");
        }
        if ("changelog".equals(p[2]) && p.length == 3) {
            return new Result(readAsset("CHANGELOG.md", "# 变更日志暂不可用"), "text/markdown; charset=utf-8");
        }

        /* ---------------------- 本机设置存档 -------------------------- */
        if ("local".equals(p[2]) && p.length == 4 && "settings".equals(p[3])) {
            if ("POST".equals(method)) {
                return saveLocalSettings(body);
            }
            return loadLocalSettings();
        }

        /* ---------------------------- 钱包 ---------------------------- */
        if ("wallet".equals(p[2])) {
            if (p.length == 3) {
                return walletInfo(first(query, "playerName"), first(query, "roomId"), first(query, "token"));
            }
            if (p.length == 4 && "recharge".equals(p[3])) {
                if (!"POST".equals(method)) {
                    return json(fail("请用 POST 提交充值"));
                }
                return recharge(body);
            }
            return json(fail("接口不存在"));
        }

        if (!"rooms".equals(p[2])) {
            return json(fail("接口不存在"));
        }

        /* ------------------------- /api/rooms ------------------------- */
        if (p.length == 3) {
            if ("POST".equals(method)) {
                return createRoom(body);
            }
            return listRooms();
        }

        /* ---------------------- /api/rooms/join ----------------------- */
        if (p.length == 4 && "join".equals(p[3])) {
            return joinRoom(body);
        }

        if (p.length < 4) {
            return json(fail("接口不存在"));
        }

        String roomId = p[3];

        /* ------------------- /api/rooms/{id}/exists ------------------- */
        if (p.length == 5 && "exists".equals(p[4])) {
            return exists(roomId);
        }

        /* ------------------- /api/rooms/{id}/{op} -------------------- */
        if (p.length == 5) {
            String op = p[4];
            if ("state".equals(op)) {
                return state(roomId, first(query, "token"));
            }
            if ("start".equals(op)) {
                return start(roomId, body);
            }
            if ("addAi".equals(op)) {
                return addAi(roomId, body);
            }
            if ("roll".equals(op)) {
                return roll(roomId, body);
            }
            if ("next".equals(op)) {
                return next(roomId, body);
            }
            if ("loan".equals(op)) {
                return loan(roomId, body);
            }
            if ("leave".equals(op)) {
                return leave(roomId, body);
            }
            if ("action".equals(op)) {
                return action(roomId, body);
            }
        }

        return json(fail("接口不存在"));
    }

    /* ================================================================== */
    /* 请求体                                                              */
    /* ================================================================== */

    public static class CreateRequest {
        public String playerName;
        public String roomName;
        public String mode;
        public GameSettings settings;
    }

    public static class JoinRequest {
        public String roomId;
        public String playerName;
    }

    public static class TokenRequest {
        public String token;
    }

    public static class ActionRequest {
        public String token;
        public String type;
        public Integer tileId;
        public Integer tileCode;
        public Integer chiIndex;
    }

    public static class RechargeRequest {
        public String playerName;
        public Integer yuan;
        public String roomId;
        public String token;
    }

    private <T> T parse(String body, Class<T> type) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            return gson.fromJson(body, type);
        } catch (Exception e) {
            throw new ApiException("参数格式错误");
        }
    }

    /* ================================================================== */
    /* 业务                                                                */
    /* ================================================================== */

    private Result createRoom(String body) {
        CreateRequest req = parse(body, CreateRequest.class);
        if (req == null) {
            req = new CreateRequest();
        }
        String playerName = clean(req.playerName, "玩家");
        boolean single = "single".equalsIgnoreCase(req.mode);
        Room room = gameService.createRoom(req.roomName, playerName, req.settings, single);
        GamePlayer host = room.getSeats()[0] == null ? room.getSeats()[1] : room.getSeats()[0];
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        // 之前充的分还在钱包里，坐下就上桌
        mergeWallet(room, playerName, host.getToken());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", host.getToken());
        data.put("seat", host.getSeat());
        data.put("single", room.isSinglePlayer());
        data.put("state", GameView.build(room, host));
        return json(ok(data));
    }

    private Result joinRoom(String body) {
        JoinRequest req = parse(body, JoinRequest.class);
        if (req == null) {
            throw new ApiException("参数错误");
        }
        String playerName = clean(req.playerName, "玩家");
        GamePlayer me = gameService.joinRoom(req.roomId, playerName);
        Room room = gameService.require(req.roomId);
        // 之前充的分还在钱包里，坐下就上桌
        mergeWallet(room, playerName, me.getToken());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", me.getToken());
        data.put("seat", me.getSeat());
        data.put("state", GameView.build(room, me));
        return json(ok(data));
    }

    private Result listRooms() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Room r : gameService.rooms().values()) {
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
        return json(ok(list));
    }

    private Result exists(String roomId) {
        Room room = gameService.find(roomId);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exists", room != null);
        if (room != null) {
            data.put("status", room.getStatus().name());
            data.put("players", room.playerCount());
            data.put("name", room.getName());
        }
        return json(ok(data));
    }

    private Result start(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        String err = room.start(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return json(ok(state(room, token)));
    }

    private Result addAi(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        if (!room.isOwner(token)) {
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
        return json(ok(state(room, token)));
    }

    /** 玩家点「投骰子」：开局摇骰这一步等真人点了才滚骰子 */
    private Result roll(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        String err = room.rollDice(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return json(ok(state(room, token)));
    }

    private Result next(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        String err = room.nextHand(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return json(ok(state(room, token)));
    }

    private Result loan(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        String err = room.loan(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return json(ok(state(room, token)));
    }

    /* ================================================================== */
    /* 钱包                                                                */
    /* ================================================================== */

    /**
     * 查当前分数。
     *
     * <p>在牌局里以座位分为准（充完能当场看见），不在牌局里就报钱包余额。
     *
     * @param playerName 昵称，钱包按名字记账
     * @param roomId     房间号，可为空
     * @param token      座位凭据，可为空
     * @return {playerName, balance, rate, minYuan, maxYuan}
     */
    private Result walletInfo(String playerName, String roomId, String token) {
        String name = WalletStore.cleanName(playerName);
        int seat = seatBalance(roomId, token);
        int balance = seat >= 0 ? seat : walletStore.balance(name);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("balance", balance);
        data.put("rate", POINTS_PER_YUAN);
        data.put("minYuan", MIN_YUAN);
        data.put("maxYuan", MAX_YUAN);
        return json(ok(data));
    }

    /**
     * 充值：按 1 元 = 20 分折算成分数。
     *
     * <p>在牌局里就直接加到座位分上（当场生效），不在牌局里先记进钱包余额，
     * 等坐进牌桌时由 {@link #mergeWallet} 带上去——两边各记一次就会重复上分。
     *
     * @param body {playerName, yuan, roomId?, token?}
     * @return {playerName, yuan, points, balance, rate}
     */
    private Result recharge(String body) {
        RechargeRequest req = parse(body, RechargeRequest.class);
        if (req == null || req.yuan == null) {
            throw new ApiException("请填写充值金额");
        }
        int yuan = req.yuan;
        if (yuan < MIN_YUAN) {
            throw new ApiException("充值金额至少 " + MIN_YUAN + " 元");
        }
        if (yuan > MAX_YUAN) {
            throw new ApiException("单笔最多 " + MAX_YUAN + " 元");
        }
        String name = WalletStore.cleanName(req.playerName);
        int points = yuan * POINTS_PER_YUAN;
        int balance;
        Room room = gameService.find(req.roomId);
        GamePlayer me = room == null ? null : room.findByToken(req.token);
        if (me != null) {
            String err = room.recharge(req.token, points);
            if (err != null) {
                throw new ApiException(err);
            }
            balance = me.getTotalScore();
        } else {
            balance = walletStore.recharge(name, points);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("yuan", yuan);
        data.put("points", points);
        data.put("balance", balance);
        data.put("rate", POINTS_PER_YUAN);
        return json(ok(data));
    }

    /**
     * 座位分数：房间还在、凭据也对得上才返回，否则给 -1 表示「不在牌局里」。
     *
     * @param roomId 房间号
     * @param token  座位凭据
     * @return 座位分，或 -1
     */
    private int seatBalance(String roomId, String token) {
        Room room = gameService.find(roomId);
        if (room == null) {
            return -1;
        }
        GamePlayer p = room.findByToken(token);
        return p == null ? -1 : p.getTotalScore();
    }

    /**
     * 坐进牌桌时把钱包里的分数带上去：取出来就清零，同一笔钱只上一次桌。
     *
     * @param room       刚创建或刚加入的房间
     * @param playerName 昵称
     * @param token      座位凭据
     */
    private void mergeWallet(Room room, String playerName, String token) {
        int bonus = walletStore.take(playerName);
        if (bonus <= 0) {
            return;
        }
        room.addScore(token, bonus, "带分进房");
    }

    private Result leave(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.find(roomId);
        if (room != null) {
            // 牌局中也要能真退：这一家转电脑托管，别家不用干等（removeByToken 在牌局中会直接拒绝）
            room.quitByToken(token);
            if (!room.hasHuman()) {
                // 一个真人都不剩（单机退出就是这种）：整间散掉，别让电脑自己打给自己看
                room.close();
                gameService.remove(roomId);
            }
        }
        return json(ok(null));
    }

    private Result action(String roomId, String body) {
        ActionRequest req = parse(body, ActionRequest.class);
        Room room = gameService.require(roomId);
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
        return json(ok(state(room, req.token)));
    }

    private Result state(String roomId, String token) {
        Room room = gameService.require(roomId);
        return json(ok(state(room, token)));
    }

    private Map<String, Object> state(Room room, String token) {
        room.checkFinished();
        GamePlayer me = room.findByToken(token);
        if (me == null) {
            throw new ApiException("你已不在该房间中");
        }
        return GameView.build(room, me);
    }

    /* ================================================================== */
    /* 工具                                                                */
    /* ================================================================== */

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

    private static String first(Map<String, List<String>> query, String key) {
        if (query == null) {
            return null;
        }
        List<String> v = query.get(key);
        return v == null || v.isEmpty() ? null : v.get(0);
    }

    /** 从 assets 读文档，读不到时返回兜底文案 */
    private String readAsset(String name, String fallback) {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException e) {
            return fallback;
        }
    }

    /* ================================================================== */
    /* 本机设置存档                                                        */
    /* ================================================================== */

    /**
     * 设置另外存一份文件。
     * <p>
     * WebView 里的 localStorage 是按 origin 分的：本机服务首选 8888，
     * 被占用时会顺延到 8889，origin 一变 localStorage 就读不到了，
     * 玩家会觉得「设好的 30 秒启动后又变回 15 秒」。存文件跟端口无关。
     */
    private File settingsFile() {
        return new File(context.getFilesDir(), "local-settings.json");
    }

    private Result loadLocalSettings() {
        Map<String, Object> data = new LinkedHashMap<>();
        File f = settingsFile();
        if (f.isFile()) {
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                }
                Map<?, ?> saved = gson.fromJson(out.toString(StandardCharsets.UTF_8.name()), Map.class);
                if (saved != null) {
                    for (Map.Entry<?, ?> e : saved.entrySet()) {
                        data.put(String.valueOf(e.getKey()), e.getValue());
                    }
                }
            } catch (Exception e) {
                // 存档坏了就当没存过，不能让首页因为一个坏文件打不开
                Log.w(TAG, "本机设置读取失败", e);
            }
        }
        return json(ok(data));
    }

    private Result saveLocalSettings(String body) {
        if (body == null || body.trim().isEmpty()) {
            return json(fail("没有收到设置内容"));
        }
        try {
            File f = settingsFile();
            File parent = f.getParentFile();
            if (parent != null && !parent.exists()) {
                //noinspection ResultOfMethodCallIgnored
                parent.mkdirs();
            }
            try (Writer w = new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8)) {
                w.write(body);
            }
        } catch (Exception e) {
            Log.w(TAG, "本机设置写入失败", e);
            return json(fail("设置保存失败：" + e.getMessage()));
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        return json(r);
    }

    private Result json(Object obj) {
        return new Result(gson.toJson(obj), "application/json; charset=utf-8");
    }

    private Map<String, Object> ok(Object data) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", true);
        r.put("data", data);
        return r;
    }

    private Map<String, Object> fail(String message) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("success", false);
        r.put("message", message == null ? "操作失败" : message);
        return r;
    }
}
