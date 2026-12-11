package com.majiang.app.server;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.util.Log;

import com.google.gson.Gson;
import com.majiang.app.server.api.ApiResult;
import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.Room;

import com.majiang.app.majiang.room.RoomSnapshot;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.SocketAddress;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import fi.iki.elonen.NanoHTTPD;

/**
 * 本机 HTTP 服务器。
 *
 * 为什么需要它：
 *   前端代码里写的是 fetch('/api/...') 和 url('/images/...')，
 *   如果直接用 file:///android_asset/index.html 打开：
 *     1) '/api/...' 会解析到文件系统根目录，请求直接失败；
 *     2) file:// 不是安全上下文，localStorage / clipboard 被限制。
 *   在本机起一个 http://127.0.0.1:8888 后，这些问题全部消失，
 *   前端代码与跑在电脑上的 Spring Boot 时完全一致，一行都不用改。
 *
 * 默认只监听回环地址（安全）。调用 {@link #startLan(String)} 后切换到 0.0.0.0，
 * 同时启动 WebSocket (8889) 和 UDP 广播 (8890)，局域网内其他设备可以加入。
 *
 * @author PC
 */
public class LocalServer extends NanoHTTPD {

    private static final String TAG = "LocalServer";

    /** 首选 HTTP 端口。被占用时 MainActivity 会依次往后试，所以这里不是写死的 */
    public static final int DEFAULT_PORT = 8888;
    /** WebSocket 端口（局域网联机的实时事件推送） */
    public static final int WS_PORT = 8889;

    private final Context context;
    private final ApiRouter router;
    /**
     * 房主侧：蓝牙 / 局域网共用的对局服务，BtRelay 也要拿到它
     */
    private final GameService gameService;
    private final int port;
    /** LAN 模式下监听 0.0.0.0 而不是 127.0.0.1 */
    private volatile boolean lanBind;
    /** BUG-105：切回 localhost 三次都没起来 —— 后端已经没了，宿主必须重建 */
    private volatile boolean serverBroken;
    /** 后端彻底起不来时通知宿主（MainActivity 会换一台新实例） */
    private volatile Runnable onServerBroken;

    /**
     * 房主侧蓝牙桥（非空表示蓝牙房间已开）
     */
    private volatile BtRelay btRelay;
    /**
     * 加入者侧蓝牙客户端（非空表示本机请求要经蓝牙转发给房主）
     */
    private volatile BtClient btClient;

    /** LAN 模式下的 WebSocket 服务器（延迟初始化） */
    private WsServer wsServer;
    /** LAN 模式下的 UDP 广播（房主用，延迟初始化） */
    private LanDiscovery.Broadcaster lanBroadcaster;
    /**
     * 多久没轮询算掉线（毫秒）
     */
    private static final long PRESENCE_TIMEOUT_MS = 30_000L;
    /**
     * LAN 模式下的在场巡检：超过 30s 没有 HTTP 轮询才算掉线
     */
    private ScheduledExecutorService presenceSweeper;
    /**
     * LAN 广播线程池：每笔写操作（出牌/碰杠胡等）都要给加入者推房间状态，
     * 用固定 4 线程池比每次 new Thread 稳得多
     */
    private ExecutorService broadcastPool;
    /** Gson，用于 LAN 广播事件序列化 */
    private final Gson gson = new Gson();

    public LocalServer(Context context, GameService gameService, int port) {
        super("127.0.0.1", port);
        this.context = context.getApplicationContext();
        this.gameService = gameService;
        this.router = new ApiRouter(this.context, gameService);
        this.port = port;
        this.lanBind = false;
        // BUG-105：不再靠反射改 NanoHTTPD 的私有 hostname（R8 一改名就废）。
        // 绑到哪个地址由这只 socket 自己决定，切换 LAN 只是换个布尔值再重启监听。
        setServerSocketFactory(new ServerSocketFactory() {
            @Override
            public ServerSocket create() throws IOException {
                return new BindAwareSocket();
            }
        });
    }

    /** BUG-105：按 lanBind 决定绑 0.0.0.0 还是 127.0.0.1，NanoHTTPD 传进来的地址一概不管 */
    private class BindAwareSocket extends ServerSocket {
        BindAwareSocket() throws IOException {
            super();
        }

        @Override
        public void bind(SocketAddress endpoint) throws IOException {
            bind(endpoint, 50);
        }

        @Override
        public void bind(SocketAddress endpoint, int backlog) throws IOException {
            InetAddress host = InetAddress.getByName(lanBind ? "0.0.0.0" : "127.0.0.1");
            super.bind(new InetSocketAddress(host, port), backlog);
        }
    }

    /**
     * 房主侧的对局服务（蓝牙桥接需要）
     */
    public GameService gameService() {
        return gameService;
    }

    /**
     * 房主侧的路由（蓝牙桥接直接调用，不经过 HTTP）
     */
    public ApiRouter apiRouter() {
        return router;
    }

    /**
     * 房主：挂上蓝牙桥；传 null 表示关掉
     */
    public void setBtRelay(BtRelay relay) {
        this.btRelay = relay;
    }

    /**
     * 加入者：挂上蓝牙客户端，之后 /api/* 都经蓝牙转发给房主
     */
    public void setBtClient(BtClient client) {
        this.btClient = client;
    }

    /** 实际监听地址，页面加载和同源判断都用它 */
    public String baseUrl() {
        return "http://127.0.0.1:" + port;
    }

    public int port() {
        return port;
    }

    public void startServer() throws IOException {
        start(SOCKET_READ_TIMEOUT, false);
        Log.i(TAG, "本地服务已启动：" + baseUrl());
    }

    /* ================================================================== */
    /* 局域网联机控制                                                       */
    /* ================================================================== */

    private final Map<String, Integer> soloSeqSeen = new HashMap<>();

    /**
     * 起一个定时清理任务：把长时间没心跳的连接判为掉线。
     */
    private synchronized void startPresenceSweeper() {
        stopPresenceSweeper();
        // 广播线程池：每次 startLan 都重建，避免 stopLan 后残留任务
        stopBroadcastPool();
        broadcastPool = Executors.newFixedThreadPool(4, item -> {
            Thread worker = new Thread(item, "lan-broadcast");
            worker.setDaemon(true);
            return worker;
        });
        presenceSweeper = Executors.newSingleThreadScheduledExecutor(item -> {
            Thread worker = new Thread(item, "lan-presence");
            worker.setDaemon(true);
            return worker;
        });
        presenceSweeper.scheduleWithFixedDelay(this::sweepPresence, 10, 5, TimeUnit.SECONDS);
    }

    /**
     * 停掉心跳清理任务（服务关停时调用）。
     */
    private synchronized void stopPresenceSweeper() {
        if (presenceSweeper != null) {
            presenceSweeper.shutdownNow();
            presenceSweeper = null;
        }
    }

    /**
     * 关掉局域网广播用的线程池。
     */
    private synchronized void stopBroadcastPool() {
        if (broadcastPool != null) {
            broadcastPool.shutdownNow();
            broadcastPool = null;
        }
    }

    /**
     * 掉线判定：以「客户端还在不在 HTTP 轮询」为准。
     * <p>
     * 客户端每 1s 拉一次 /api/rooms/{id}/state，ApiRouter.state 里会刷新 lastSeen。
     * 超过 30s 既没有轮询也没有 WS 消息，才认为真的掉线（之后 Room 里 60s 转 AI）。
     */
    private void sweepPresence() {
        try {
            long now = System.currentTimeMillis();
            for (Room room : router.gameService().rooms().values()) {
                if (room.isSinglePlayer()) {
                    continue;
                }
                boolean changed = false;
                for (GamePlayer player : room.getSeats()) {
                    if (player == null || player.isAi() || player.isDisconnected()) {
                        continue;
                    }
                    if (now - player.getLastSeen() <= PRESENCE_TIMEOUT_MS) {
                        continue;
                    }
                    if (room.markDisconnected(player.getToken())) {
                        Log.i(TAG, "✗ 轮询超时，标记掉线: " + player.getName() + " @" + room.getId());
                        changed = true;
                    }
                }
                if (changed) {
                    broadcastRoomState(room.getId(), "{}");
                }
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "在场巡检异常", throwable);
        }
    }

    /**
     * 只停 LAN 组件，不切回 localhost（停 LAN 调用 stopLan() 才会切回）
     */
    /**
     * 停单机推送巡检：不退房就退出的话，这个线程会一直每 200ms 空转，白耗电
     */
    private synchronized void stopSoloPush() {
        if (soloPushSweeper != null) {
            soloPushSweeper.shutdownNow();
            soloPushSweeper = null;
        }
        soloSeqSeen.clear();
    }

    /**
     * 内部关停：停广播、停心跳清理、关监听端口，全部按顺序收干净。
     */
    private synchronized void stopLanInternal() {
        stopPresenceSweeper();
        stopSoloPush();
        if (lanBroadcaster != null) {
            try {
                lanBroadcaster.stop();
            } catch (Exception ignored) {
            }
            lanBroadcaster = null;
        }
        if (wsServer != null) {
            try {
                wsServer.stop();
            } catch (Exception ignored) {
            }
            wsServer = null;
        }
    }

    /** 退出 LAN 模式：停 WS 和 UDP 广播；HTTP 监听继续保持（但回到 localhost） */
    public synchronized void stopLan() {
        stopPresenceSweeper();
        stopSoloPush();
        if (lanBroadcaster != null) {
            lanBroadcaster.stop();
            lanBroadcaster = null;
        }
        if (wsServer != null) {
            wsServer.stop();
            wsServer = null;
        }
        // 把 HTTP 监听也切回 localhost（停掉 0.0.0.0 监听）
        if (lanBind) {
            try { super.stop(); } catch (Exception ignored) {}
            // BUG-105：以前这一步反射失败只留一行 Log.w，之后 WebView 所有 /api 全连不上，
            // 界面看起来就是「全功能失灵」。现在重试三次；还不行就标记后端已坏并通知宿主重建。
            lanBind = false;
            boolean back = false;
            for (int attempt = 0; attempt < 3 && !back; attempt++) {
                try {
                    start(SOCKET_READ_TIMEOUT, false);
                    back = true;
                } catch (Exception exception) {
                    Log.w(TAG, "切回 localhost 失败（第 " + (attempt + 1) + " 次）", exception);
                    try {
                        Thread.sleep(200L);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                    }
                }
            }
            if (!back) {
                serverBroken = true;
                Log.e(TAG, "切回 localhost 三次都失败：后端已停，等宿主重建");
                Runnable cb = onServerBroken;
                if (cb != null) {
                    cb.run();
                }
            } else {
                serverBroken = false;
            }
        }
        lanBind = false;
        Log.i(TAG, "LAN 联机已停止");
    }

    /** 是否在 LAN 模式下（0.0.0.0 监听 + WS + UDP 都在跑） */
    /** BUG-105：后端彻底起不来时通知宿主（宿主会换一台新实例并重载页面） */
    public void setOnServerBroken(Runnable cb) {
        this.onServerBroken = cb;
    }

    /** 后端是否已经确定不可用（切回 localhost 三次都没起来） */
    public boolean isServerBroken() {
        return serverBroken;
    }
    public boolean isLanMode() { return lanBind;
    }

    /**
     * LAN WebSocket 服务器（可能 null；给 NativeBridge 拿 actualPort 用）
     */
    public WsServer wsServer() {
        return wsServer; }

    /** 暴露给 ApiRouter 用于触发广播 */
    public ApiRouter router() { return router; }
    private ScheduledExecutorService soloPushSweeper;

    /* ================================================================== */
    /* 单机推送：状态由服务端主动推，前端不再 380ms 空轮询                     */
    /* ================================================================== */

    /**
     * 切换到局域网模式：关闭当前 127.0.0.1 监听，重新绑定 0.0.0.0；
     * 同时启动 WebSocket 服务器和 UDP 房间广播。
     *
     * <p>必须先 stop 再 start，因为 NanoHTTPD 的 host 只在构造函数里指定，运行时改不了。
     * 为了让前端不感知这个重启，端口保持不变。
     *
     * @param roomId 房间号，用在 UDP 广播里让加入者能看到
     */
    public synchronized void startLan(String roomId) throws IOException {
        Log.i(TAG, "startLan 调用: roomId=" + roomId + ", lanBind=" + lanBind
                + ", wsServer=" + (wsServer != null)
                + ", lanBroadcaster=" + (lanBroadcaster != null));

        // 半启动状态：之前某次 try 里 WsServer 或 UDP 没起来但 HTTP 已切 0.0.0.0
        // 检测到就彻底清掉 → 再完整走一遍
        boolean halfStarted = lanBind && (wsServer == null || !wsServer.isRunning() || lanBroadcaster == null);
        if (lanBind && wsServer != null && wsServer.isRunning() && lanBroadcaster != null) {
            // 完整启动 → 只更新 roomId
            lanBroadcaster.updateRoomId(roomId);
            Log.i(TAG, "LAN 已在运行，更新 roomId=" + roomId);
            return;
        }
        if (halfStarted) {
            Log.w(TAG, "检测到半启动状态，先彻底清理再重走 LAN 流程");
            stopLanInternal();
        }

        // --- 第一步：把 HTTP 从 127.0.0.1 切到 0.0.0.0 ---
        try {
            super.stop();
        } catch (Exception exception) {
            Log.w(TAG, "停 localhost HTTP 时的小异常", exception);
        }
        // BUG-105：绑 0.0.0.0 由 BindAwareSocket 按 lanBind 决定，不再反射改私有 hostname
        lanBind = true;
        try {
            start(SOCKET_READ_TIMEOUT, false);
        } catch (IOException iOException) {
            // 起不来就别把 lanBind 留在 true，否则 isLanMode() 会骗前端说「已经在联机模式」
            lanBind = false;
            try {
                start(SOCKET_READ_TIMEOUT, false);
            } catch (IOException ignored) {
                // 连本机都起不来，交给宿主兜（onServerBroken 重建）
            }
            throw iOException;
        }
        Log.i(TAG, "✓ LAN HTTP 已启动：0.0.0.0:" + port);

        // --- 第二步：起 WebSocket（端口冲突时自动 +1） ---
        try {
            ensureWsStarted();
            Log.i(TAG, "✓ WebSocket 已启动：" + wsServer.actualPort());
        } catch (IOException iOException) {
            Log.e(TAG, "✗ WebSocket 启动失败", iOException);
            stopLanInternal();
            throw iOException;
        }

        // --- 第三步：起 UDP 广播 ---
        try {
            // 广播必须带上 HTTP 实际端口：8888 被占时会顺延到 8889，加入者不能写死 8888
            lanBroadcaster = new LanDiscovery.Broadcaster(port, wsServer.actualPort(), roomId);
            lanBroadcaster.start();
            Log.i(TAG, "✓ UDP 广播已启动：8890，roomId=" + roomId
                    + ", HTTP=" + port + ", WS=" + wsServer.actualPort());
        } catch (Exception exception) {
            Log.e(TAG, "✗ UDP 广播启动失败", exception);
            stopLanInternal();
            throw new IOException("UDP 广播启动失败", exception);
        }

        Log.i(TAG, "★ LAN 联机全部就绪：HTTP=" + port + " WS=" + wsServer.actualPort() + " UDP=8890");

        // --- 第四步：起在场巡检（HTTP 轮询为准的掉线判定） ---
        startPresenceSweeper();
    }

    /**
     * 起 WebSocket（已启动就直接返回）。LAN 与单机推送共用这一份。
     */
    private void ensureWsStarted() throws IOException {
        if (wsServer != null && wsServer.isRunning()) {
            return;
        }
        wsServer = new WsServer(WS_PORT, new WsServer.Listener() {
            @Override
            public void onConnect(WsServer.Client client) {
                Log.i(TAG, "WS 连接: " + client.id);
            }

            @Override
            public void onDisconnect(WsServer.Client client) {
                Log.i(TAG, "WS 断开: " + client.id + " room=" + client.roomId);
                // 故意不在这里 markDisconnected：
                // 模拟器互连（guest→10.0.2.2→adb forward）时 WS 长连接会被中间层静默掐断，
                // 但客户端仍在每秒 HTTP 轮询。掉线判定统一交给 presenceSweeper，
                // 避免「明明还在打牌却被判掉线，60 秒后转 AI」。
            }

            @Override
            public void onMessage(WsServer.Client client, String text) {
                try {
                    Map<?, ?> map = gson.fromJson(text, Map.class);
                    if ("bind".equals(map.get("action"))) {
                        String roomId = String.valueOf(map.get("roomId"));
                        String token = String.valueOf(map.get("token"));
                        client.bind(roomId, token);
                        // 如果 Room 里这个玩家是掉线状态 → 标记已重连
                        try {
                            Room room = router.gameService().find(roomId);
                            if (room != null) {
                                boolean rc = room.markReconnected(token);
                                Log.i(TAG, "WS bind 后 markReconnected: " + (rc) + " roomId=" + roomId);
                            }
                        } catch (Throwable throwable) {
                            Log.w(TAG, "markReconnected 异常", throwable);
                        }
                        wsServer.sendRaw(client, WsServer.encodeText(gson.toJson(Collections.singletonMap("ok", true))));
                    } else if ("ping".equals(map.get("action"))) {
                        // 加入者保活用：回一个 pong，既刷新双向 NAT 映射，也帮客户端看门狗确认链路
                        wsServer.sendRaw(client, WsServer.encodeText("{\"type\":\"pong\"}"));
                    }
                } catch (Exception exception) {
                    Log.w(TAG, "WS 消息解析失败: " + text, exception);
                }
            }
        });
        wsServer.start();
    }

    /**
     * 单机开局时调用：起本机 WebSocket + 状态巡检。
     *
     * @return 实际 WS 端口；失败返回 -1，前端继续走原来的轮询，不影响打牌
     */
    public synchronized int startSoloPush() {
        try {
            ensureWsStarted();
        } catch (IOException iOException) {
            Log.e(TAG, "单机 WS 启动失败", iOException);
            return -1;
        }
        if (soloPushSweeper == null) {
            soloPushSweeper = Executors.newSingleThreadScheduledExecutor(item -> {
                Thread worker = new Thread(item, "solo-push");
                worker.setDaemon(true);
                return worker;
            });
            soloPushSweeper.scheduleWithFixedDelay(this::sweepSoloPush, 200, 200, TimeUnit.MILLISECONDS);
        }
        Log.i(TAG, "✓ 单机推送已就绪：WS=" + wsServer.actualPort());
        return wsServer.actualPort();
    }

    /**
     * 引擎每推进一步 turnToken 就 ++，序号变了立刻推给前端
     */
    private void sweepSoloPush() {
        try {
            Set<String> alive = new HashSet<>();
            for (Room room : router.gameService().rooms().values()) {
                if (!room.isSinglePlayer()) {
                    continue;
                }
                Game game = room.getGame();
                if (game == null) {
                    continue;
                }
                alive.add(room.getId());
                int seq = game.stateSeq();
                Integer seen = soloSeqSeen.get(room.getId());
                if (seen != null && seen == seq) {
                    continue;
                }
                soloSeqSeen.put(room.getId(), seq);
                broadcastRoomStateLite(room.getId());
            }
            // 房间已经被 5 分钟清理掉了，序号表也要跟着收，否则一直涨着
            if (soloSeqSeen.size() > alive.size()) {
                soloSeqSeen.keySet().retainAll(alive);
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "单机推送巡检异常", throwable);
        }
    }

    /**
     * 轻量广播：只发 room-state，不抓快照（单机没有房主被杀接盘的场景，省一次大 JSON）
     */
    private void broadcastRoomStateLite(String roomId) {
        if (wsServer == null) {
            return;
        }
        try {
            Map<String, Object> evt = new LinkedHashMap<>();
            evt.put("type", "room-state");
            evt.put("roomId", roomId);
            evt.put("data", Collections.emptyMap());
            wsServer.broadcast(gson.toJson(evt));
        } catch (Exception exception) {
            Log.w(TAG, "单机推送失败", exception);
        }
    }

    /** 写操作后调这个，把房间状态推给所有 LAN 加入者 */
    public void broadcastRoomState(String roomId, String stateJson) {
        if (wsServer == null || roomId == null) return;
        try {
            Map<String, Object> evt = new LinkedHashMap<>();
            evt.put("type", "room-state");
            evt.put("roomId", roomId);
            evt.put("data", gson.fromJson(stateJson, Object.class));
            wsServer.broadcast(gson.toJson(evt));

            // 额外推完整 Room+Game 快照 — 加入者端存起来，房主被杀后接盘用
            try {
                Room room = router.gameService().find(roomId);
                if (room != null && room.getGame() != null) {
                    RoomSnapshot snap
                            = RoomSnapshot.capture(room);
                    Map<String, Object> snapEvt = new LinkedHashMap<>();
                    snapEvt.put("type", "room-snapshot");
                    snapEvt.put("roomId", roomId);
                    snapEvt.put("data", snap);
                    wsServer.broadcast(gson.toJson(snapEvt));
                }
            } catch (Exception ex) {
                Log.w(TAG, "广播房间快照失败", ex);
            }
        } catch (Exception exception) {
            Log.w(TAG, "广播房间状态失败", exception);
        }
    }

    /* ================================================================== */
    /* 房主被杀后新 ownerToken 加入者接盘 — /api/local/becomeOwner          */
    /* ================================================================== */

    /**
     * 房主被杀 / App 闪退后，新 ownerToken 对应的加入者自动调这个接口。
     * 把 JS 端缓存的 RoomSnapshot JSON 反序列化成活的 Room+Game，
     * 塞给 GameService，然后启动自己的 WS+UDP 当新房主。
     */
    private Response handleBecomeOwner(String body) {
        final String TAG = "LocalServer.becomeOwner";
        Log.i(TAG, "收到接盘请求");
        try {
            JSONObject req = new JSONObject(body == null ? "{}" : body);
            String roomId = req.optString("roomId");
            String token = req.optString("token");
            JSONObject snapObj = req.optJSONObject("snapshot");
            if (snapObj == null || roomId.isEmpty() || token.isEmpty()) {
                return jsonError("参数不完整");
            }

            // 1) 反序列化 RoomSnapshot
            RoomSnapshot snap = gson.fromJson(
                    snapObj.toString(), RoomSnapshot.class);
            if (snap == null || !snap.gameActive || snap.wall == null) {
                return jsonError("快照无效或房间已结束");
            }
            // 安全校验：snapshot 的 ownerToken 必须是调用人的 token
            if (!token.equals(snap.ownerToken)) {
                return jsonError("你不是新的房主（token 不匹配）");
            }

            // 2) 造 Room + Game
            ScheduledExecutorService sched = router.gameService().scheduler();
            Room room = snap.restore(sched, 2000L);

            // 3) 先停蓝牙（如果之前在蓝牙加入者模式）
            try {
                if (btRelay != null) {
                    btRelay.stop();
                    btRelay = null;
                }
                if (btClient != null) {
                    btClient.close();
                    btClient = null;
                }
            } catch (Exception ex) {
                Log.w(TAG, "停蓝牙异常", ex);
            }

            // 4) 把恢复的 Room 塞进 GameService（替换掉原来可能不存在的空房）
            router.gameService().rooms().put(room.getId(), room);
            Log.i(TAG, "恢复房间成功 roomId=" + room.getId() + " gamePhase=" + room.getGame().getPhase());

            // 5) 启动 LAN bind — 自己当房主起 WS + UDP（HTTP 原来就有，不用停）
            //    startLan 内部会检查半启动状态、反射切 0.0.0.0 host、起 WS+UDP
            startLan(room.getId());
            Log.i(TAG, "已切换为房主模式 roomId=" + room.getId());

            return jsonOk();
        } catch (Exception exception) {
            Log.e(TAG, "becomeOwner 异常", exception);
            return jsonError("接盘失败：" + exception.getMessage());
        }
    }

    /**
     * 构造一个「成功」的 JSON 响应。
     *
     * @return HTTP 200 + {"ok":true}
     */
    private Response jsonOk() {
        byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8",
                new ByteArrayInputStream(body), body.length);
    }

    /**
     * 构造一个「失败」的 JSON 响应。
     *
     * @param msg 给前端看的失败原因
     * @return HTTP 200 + {"ok":false,"error":...}
     */
    private Response jsonError(String msg) {
        byte[] body = ("{\"ok\":false,\"message\":" + JSONObject.quote(msg) + "}")
                .getBytes(StandardCharsets.UTF_8);
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8",
                new ByteArrayInputStream(body), body.length);
    }

    /* ================================================================== */
    /* HTTP 路由                                                            */
    /* ================================================================== */

    /**
     * 解析 {@code Range: bytes=a-b} 请求头。
     *
     * @param header 原始请求头，可能为 null
     * @param total  资源总长度，未知时传负数
     * @return {起, 止}（含两端）；不需要分段或解析失败返回 null
     */
    private static long[] parseRange(String header, long total) {
        if (header == null || total <= 0) {
            return null;
        }
        String lowerHeader = header.trim().toLowerCase(Locale.ROOT);
        if (!lowerHeader.startsWith("bytes=")) {
            return null;
        }
        String spec = lowerHeader.substring(6).trim();
        int comma = spec.indexOf(',');
        if (comma >= 0) {
            // 多段请求只服务第一段，播放器实际也只用一段
            spec = spec.substring(0, comma).trim();
        }
        int dash = spec.indexOf('-');
        if (dash < 0) {
            return null;
        }
        try {
            String from = spec.substring(0, dash).trim();
            String to = spec.substring(dash + 1).trim();
            long start;
            long end;
            if (from.isEmpty()) {
                // bytes=-500：最后 500 字节
                long suffix = Long.parseLong(to);
                if (suffix <= 0) {
                    return null;
                }
                start = Math.max(0, total - suffix);
                end = total - 1;
            } else {
                start = Long.parseLong(from);
                end = to.isEmpty() ? total - 1 : Math.min(Long.parseLong(to), total - 1);
            }
            if (start < 0 || start > end || start >= total) {
                return null;
            }
            return new long[]{start, end};
        } catch (NumberFormatException numberFormatException) {
            return null;
        }
    }

    /** LAN 模式下给每个响应加跨域头，否则加入者手机 fetch 会被浏览器拦掉 */
    private void addCorsHeaders(Response response) {
        response.addHeader("Access-Control-Allow-Origin", "*");
        response.addHeader("Access-Control-Allow-Methods", "GET,POST,OPTIONS");
        response.addHeader("Access-Control-Allow-Headers", "Content-Type");
    }

    /**
     * 皮肤缩略图：文件名里带中文，浏览器发过来是 %E5%AE%AB… 这种，先解码再交给路由器。
     * 原图不在、名字不合法都按 404 处理，前端会退回原图兜底。
     */
    private Response serveSkinThumb(String raw) {
        String name = raw;
        if (name.indexOf('%') >= 0) {
            try {
                name = URLDecoder.decode(name.replace("+", "%2B"), StandardCharsets.UTF_8.name());
            } catch (Exception exception) {
                Log.w(TAG, "缩略图路径解码失败: " + raw, exception);
            }
        }
        File file = router.skinThumbFile(name);
        if (file == null) {
            return NotFound();
        }
        try {
            return newFixedLengthResponse(Response.Status.OK, "image/jpeg",
                    new FileInputStream(file), file.length());
        } catch (IOException iOException) {
            Log.w(TAG, "缩略图读取失败: " + name, iOException);
            return NotFound();
        }
    }

    /* ------------------------------------------------------------------ */
    /* API                                                                 */
    /* ------------------------------------------------------------------ */

    /**
     * 本机 HTTP 的 API 入口：读 body、拦「成为房主」、蓝牙转发，最后交给 {@link ApiRouter}。
     *
     * @param session NanoHTTPD 的这一次请求
     * @param uri     已去掉查询串的路径
     * @return 可直接写回的响应
     */
    private Response serveApi(IHTTPSession session, String uri) {
        String body = null;
        if (session.getMethod() == Method.POST) {
            body = readRequestBody(session);
        }

        // === becomeOwner：房主被杀后，新 ownerToken 对应的加入者接盘 ===
        // 必须在蓝牙转发判断之前拦截，因为 becomeOwner 是本地操作，不能转给房主
        if ("/api/local/becomeOwner".equals(uri) && session.getMethod() == Method.POST) {
            return handleBecomeOwner(body);
        }

        // 蓝牙加入者模式：除了本机身份/档案这类接口，其余全部经蓝牙转给房主。
        // 前端仍然 fetch 127.0.0.1，一行代码都不用改，看起来就像在打本机服务。
        BtClient bt = btClient;
        if (bt != null && !uri.startsWith("/api/local/")) {
            try {
                JSONObject query = new JSONObject();
                for (Map.Entry<String, List<String>> entry : session.getParameters().entrySet()) {
                    List<String> vals = entry.getValue();
                    query.put(entry.getKey(), vals == null || vals.isEmpty() ? "" : vals.get(0));
                }
                String respBody = bt.btHttp(session.getMethod().name(), uri, query, body);
                byte[] respBytes = respBody.getBytes(StandardCharsets.UTF_8);
                return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8",
                        new ByteArrayInputStream(respBytes), respBytes.length);
            } catch (Exception exception) {
                Log.w(TAG, "蓝牙转发失败: " + uri, exception);
                String err = "{\"success\":false,\"message\":\"蓝牙连接已断开，请重新连接房主\"}";
                byte[] errBytes = err.getBytes(StandardCharsets.UTF_8);
                return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8",
                        new ByteArrayInputStream(errBytes), errBytes.length);
            }
        }

        // OO-13：把来源地址一起带进去 —— 撞号限频要知道是谁在试
        ApiResult result = router.handle(
                session.getMethod().name(), uri, session.getParameters(), body,
                session.getRemoteIpAddress());

        // LAN 模式下，如果写操作标记了需要广播，把新房间状态推给所有加入者
        if (lanBind && result.broadcastRoomId != null && wsServer != null) {
            final String roomId = result.broadcastRoomId;
            final String stateBody = result.body;
            // 线程池执行广播，避免每次写操作都 new Thread 造成线程数飙升
            ExecutorService pool = broadcastPool;
            if (pool != null && !pool.isShutdown()) {
                pool.submit(() -> broadcastRoomState(roomId, stateBody));
            }
        } else if (!lanBind && result.broadcastRoomId != null && wsServer != null) {
            // 单机：自己的操作（出牌/摇骰/扭花）也立刻推一份，不等巡检的 200ms
            broadcastRoomStateLite(result.broadcastRoomId);
        }
        // 蓝牙房间也一样：房主的写操作立刻推给蓝牙加入者，不必干等下一次轮询
        BtRelay relay = btRelay;
        if (relay != null && result.broadcastRoomId != null) {
            relay.broadcastState(result.broadcastRoomId);
        }

        // 显式按 UTF-8 输出字节：不让 NanoHTTPD 从 Content-Type 反推字符集，
        // 否则中文昵称、牌名可能在响应里被按 ISO-8859-1 编码成乱码。
        byte[] bytes = result.body == null
                ? new byte[0]
                : result.body.getBytes(StandardCharsets.UTF_8);
        return newFixedLengthResponse(Response.Status.OK, result.mimeType,
                new ByteArrayInputStream(bytes), bytes.length);
    }

    /**
     * 直接按 UTF-8 读取原始请求体，绕开 NanoHTTPD 的解码。
     *
     * 这里不能用 session.parseBody()，原因是：
     * NanoHTTPD 2.3.1 解码 body 时取的是 Content-Type 里的 charset，
     * 而前端发的是 "application/json"（不带 charset），ContentType 于是退回
     * US-ASCII —— 每个中文字节都被替换成 U+FFFD，信息在这时就永久丢失了，
     * 后面再怎么转码都还原不回来。之前尝试在事后按 ISO-8859-1 还原，
     * 因为拿到的已经是 U+FFFD 而完全无效。
     *
     * 所以这里按 content-length 从原始流里读字节，自己用 UTF-8 解码。
     */
    private static String readRequestBody(IHTTPSession session) {
        String raw = session.getHeaders().get("content-length");
        if (raw == null) {
            raw = session.getHeaders().get("Content-Length");
        }
        int len;
        try {
            len = raw == null ? -1 : Integer.parseInt(raw.trim());
        } catch (NumberFormatException numberFormatException) {
            return null;
        }
        if (len <= 0) {
            return null;
        }

        byte[] buf = new byte[len];
        int off = 0;
        try {
            InputStream in = session.getInputStream();
            while (off < len) {
                int readBytes = in.read(buf, off, len - off);
                if (readBytes <= 0) {
                    break;
                }
                off += readBytes;
            }
        } catch (IOException iOException) {
            Log.w(TAG, "读取请求体失败", iOException);
            return null;
        }
        return off == 0 ? null : new String(buf, 0, off, StandardCharsets.UTF_8);
    }

    /* ------------------------------------------------------------------ */
    /* 静态资源（来自 assets）                                              */
    /* ------------------------------------------------------------------ */

    /** MIME 类型：自己维护一份，避免不同 NanoHTTPD 版本表现不一致 */
    private static String mimeOf(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        int dot = lower.lastIndexOf('.');
        String ext = dot >= 0 ? lower.substring(dot + 1) : "";
        switch (ext) {
            case "html":
            case "htm":
                return "text/html; charset=utf-8";
            case "js":
                return "application/javascript; charset=utf-8";
            case "css":
                return "text/css; charset=utf-8";
            case "json":
                return "application/json; charset=utf-8";
            case "md":
                return "text/markdown; charset=utf-8";
            case "svg":
                return "image/svg+xml";
            case "png":
                return "image/png";
            case "jpg":
            case "jpeg":
                return "image/jpeg";
            case "webp":
                return "image/webp";
            case "ico":
                return "image/x-icon";
            // 首页图标是 mp4：类型给错（octet-stream）部分内核会直接当未知文件、不播
            case "mp4":
            case "m4v":
                return "video/mp4";
            case "webm":
                return "video/webm";
            case "ogv":
                return "video/ogg";
            case "ogg":
            case "oga":
                return "audio/ogg";
            case "mp3":
                return "audio/mpeg";
            case "wav":
                return "audio/wav";
            case "m4a":
                return "audio/mp4";
            case "woff":
                return "font/woff";
            case "woff2":
                return "font/woff2";
            case "ttf":
                return "font/ttf";
            case "txt":
                return "text/plain; charset=utf-8";
            default:
                return "application/octet-stream";
        }
    }

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (uri == null) {
            uri = "/";
        }

        // CORS preflight —— LAN 模式下，加入者手机跨域请求时会先打 OPTIONS
        if (Method.OPTIONS == session.getMethod()) {
            Response response = newFixedLengthResponse(Response.Status.OK, "text/plain", "");
            addCorsHeaders(response);
            return response;
        }

        // 去掉可能的 query（NanoHTTPD 的 getUri() 一般不含 query，这里兜一层）
        int queryPos = uri.indexOf('?');
        if (queryPos >= 0) {
            uri = uri.substring(0, queryPos);
        }

        Response resp;
        if (uri.startsWith("/api/")) {
            resp = serveApi(session, uri);
        } else if (uri.startsWith("/thumbs/")) {
            resp = serveSkinThumb(uri.substring("/thumbs/".length()));
        } else {
            resp = serveStatic(uri, session);
        }
        if (lanBind) {
            addCorsHeaders(resp);
        }
        return resp;
    }

    /**
     * 构造 404 响应：请求的接口或静态文件不存在。
     *
     * @return 404 响应
     */
    private Response NotFound() {
        Response res = newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "404 Not Found");
        // 404 也要明确禁止缓存。之前缺这两张花牌切图时，WebView 把那条 404 记住了，
        // 后来图补进包里，同一个 URL 还是先命中旧 404，牌面一直空着。
        res.addHeader("Cache-Control", "no-store");
        return res;
    }

    /**
     * 静态资源响应（含 mp4 这类媒体）。
     *
     * <p>媒体不能只回 200 + chunked：Android 的播放器（WebView 里的 MediaPlayer / ExoPlayer）
     * 打开 mp4 时通常先发一个 {@code Range: bytes=0-}，服务器不回 206 也不告诉它总长度，
     * 它就认为这个地址不可拖动、直接放弃，页面上留下的就是一个原生播放按钮。
     * 所以这里按 assets 里的真实长度回 Content-Length，并支持 Range 分段。
     *
     * @param uri     请求路径
     * @param session 用来读 Range 请求头，可为 null（内部调用时）
     */
    private Response serveStatic(String uri, IHTTPSession session) {
        String path = uri.startsWith("/") ? uri.substring(1) : uri;
        if (path.isEmpty()) {
            path = "index.html";
        }

        // 中文文件名（images/skins/宫廷麻将-bg.png）浏览器发过来是 %E5%AE%AB… 这种，
        // assets 里存的是真中文，不解码就一律 404；没有 % 的路径原样不动，避免再多解一次
        if (path.indexOf('%') >= 0) {
            try {
                path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name());
            } catch (Exception exception) {
                Log.w(TAG, "静态资源路径解码失败: " + path, exception);
            }
        }

        // 防目录穿越：解码之后再校验，%2e%2e / ..\ 这类编码变体也挡住
        if (path.contains("..") || path.indexOf('\\') >= 0 || path.startsWith("/")) {
            return NotFound();
        }

        // assets 里 mp4/png 这类是不压缩存储的，能拿到真实长度；拿不到（压缩条目）就退回流式响应
        long total = -1;
        try (AssetFileDescriptor afd = context.getAssets().openFd(path)) {
            total = afd.getLength();
        } catch (IOException iOException) {
            // 压缩存储在 assets 里的条目没有 fd，属于正常情况，不是错误
        }

        InputStream in;
        try {
            in = context.getAssets().open(path);
        } catch (IOException iOException) {
            Log.w(TAG, "资源不存在: " + path);
            return NotFound();
        }

        String mime = mimeOf(path);
        String rangeHeader = session == null ? null : session.getHeaders().get("range");
        long[] range = parseRange(rangeHeader, total);
        try {
            if (range != null) {
                long start = range[0];
                long end = range[1];
                long remaining = start;
                while (remaining > 0) {
                    long skipped = in.skip(remaining);
                    if (skipped <= 0) {
                        break;
                    }
                    remaining -= skipped;
                }
                Response res = newFixedLengthResponse(Response.Status.PARTIAL_CONTENT, mime,
                        in, end - start + 1);
                res.addHeader("Accept-Ranges", "bytes");
                res.addHeader("Content-Range", "bytes " + start + "-" + end + "/" + total);
                res.addHeader("Cache-Control", "no-cache");
                return res;
            }
            if (total >= 0) {
                Response res = newFixedLengthResponse(Response.Status.OK, mime, in, total);
                res.addHeader("Accept-Ranges", "bytes");
                res.addHeader("Cache-Control", "no-cache");
                return res;
            }
            // 兜底：长度未知时仍给流式响应，至少别 404
            Response res = newChunkedResponse(Response.Status.OK, mime, in);
            res.addHeader("Accept-Ranges", "bytes");
            res.addHeader("Cache-Control", "no-cache");
            return res;
        } catch (Exception exception) {
            Log.w(TAG, "静态资源响应失败: " + path, exception);
            try {
                in.close();
            } catch (IOException ignored) {
                // 忽略
            }
            return NotFound();
        }
    }
}
