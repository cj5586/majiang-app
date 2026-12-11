package com.majiang.app.server;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import com.majiang.app.server.api.ApiResult;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.security.IoUtil;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 蓝牙 RFCOMM 桥接服务器：让两台没有 WiFi 的手机通过蓝牙打青岛麻将。
 *
 * 协议（单字节帧头 + 4 字节 BE 长度 + payload）：
 *   0x01 HTTP_REQUEST      客户端→房主  JSON {"method":"GET","path":"/api/...","query":{},"body":"..."}
 *   0x02 HTTP_RESPONSE     房主→客户端  JSON {ApiResult.body}
 *   0x10 WS_BIND           客户端→房主  JSON {"roomId":"...","token":"..."}
 *   0x11 WS_EVENT          房主→客户端  JSON 广播（stateChanged / playerDisconnected 等）
 *   0x20 PING              双向
 *   0x21 PONG              双向
 *
 * 宿主的 ApiRouter 已经是 public static Result handle(method, uri, query, body) 了，
 * 直接调它，不需要再经过 NanoHTTPD。
 */
public class BtRelay {
    private static final String TAG = "BtRelay";
    public static final UUID SDP_UUID = UUID.fromString("a1b2c3d4-1234-5678-1234-56789abcdef0");
    public static final String SERVICE_NAME = "青岛麻将-LAN";

    public static final byte T_HTTP_REQ    = 0x01;
    public static final byte T_HTTP_RESP   = 0x02;
    public static final byte T_WS_BIND     = 0x10;
    public static final byte T_WS_EVENT    = 0x11;
    public static final byte T_PING        = 0x20;
    public static final byte T_PONG        = 0x21;
    /**
     * 加入者问「房主现在开的哪个房间」
     */
    public static final byte T_BT_INFO = 0x30;
    /**
     * 房主回房间信息 {roomId, name, players}
     */
    public static final byte T_BT_INFO_RESP = 0x31;

    private final Context ctx;
    private final GameService gameService;
    private final ApiRouter router;
    private BluetoothServerSocket serverSocket;
    private volatile boolean running;
    private final Set<Session> sessions = new CopyOnWriteArraySet<>();
    /** 房主自己的 GameService 实例（用来 markDisconnected / broadcast 事件） */
    private WsServer wsServerRef; // 可选，桥接用
    /**
     * 房主当前开放的房间号：加入者连上后靠它知道要进哪个房间
     */
    private volatile String hostRoomId = "";

    public BtRelay(Context ctx, GameService gs, ApiRouter apirouter) {
        this.ctx = ctx; this.gameService = gs;
        this.router = apirouter;
    }

    public String getHostRoomId() {
        return hostRoomId;
    }

    /**
     * 房主创建房间后调用：把房间号告诉桥接层，加入者一问就知道
     */
    public void setHostRoomId(String roomId) {
        this.hostRoomId = roomId == null ? "" : roomId;
    }

    public synchronized boolean start() {
        if (running) return true;
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter ba = bm == null ? null : bm.getAdapter();
        if (ba == null) { Log.e(TAG, "没有蓝牙"); return false; }
        if (!ba.isEnabled()) {
            try { ctx.startActivity(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
            catch (Exception exception) { Log.w(TAG, "无法自动开蓝牙: " + exception.getMessage()); }
            Log.w(TAG, "蓝牙没开，请先手动打开");
            return false;
        }
        // 确保设备可被发现（给加入者扫到）
        try {
            ba.setName("青岛麻将房主");
            Intent discoverable = new Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            discoverable.putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            discoverable.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(discoverable);
        } catch (Exception ignored) {}
        try {
            serverSocket = ba.listenUsingRfcommWithServiceRecord(SERVICE_NAME, SDP_UUID);
        } catch (IOException iOException) { Log.e(TAG, "listenUsingRfcomm 失败", iOException); return false; }
        running = true;
        new Thread(this::acceptLoop, "bt-accept").start();
        Log.i(TAG, "蓝牙桥接服务器启动，UUID=" + SDP_UUID);
        return true;
    }

    public synchronized void stop() {
        running = false;
        for (Session session : sessions) session.close();
        sessions.clear();
        IoUtil.closeQuietly(serverSocket); serverSocket = null;
    }

    public void setWsServer(WsServer ws) { this.wsServerRef = ws; }

    /** 给所有连接的客户端广播一个事件（stateChanged、playerDisconnected 等） */
    public void broadcast(String json) {
        byte[] frame = encode(T_WS_EVENT, json.getBytes(StandardCharsets.UTF_8));
        for (Session session : sessions) session.sendRaw(frame);
    }

    /**
     * 蓝牙服务端的接收循环：来一个连接就交给单独线程处理，主循环继续接下一个。
     */
    private void acceptLoop() {
        int seq = 0;
        try {
            while (running) {
                BluetoothSocket sock;
                try { sock = serverSocket.accept(); }
                catch (IOException iOException) { if (running) Log.w(TAG, "accept 中断"); break; }
                Session session = new Session("bt-" + (++seq), sock);
                sessions.add(session);
                new Thread(() -> session.run(), "bt-handle-" + seq).start();
            }
        } catch (Throwable type2) { Log.e(TAG, "acceptLoop 崩溃", type2); }
    }

    public Set<Session> sessions() {
        return sessions;
    }

    public void broadcastState(String roomId) {
        // 广播 stateChanged
        try {
            JSONObject evt = new JSONObject();
            evt.put("type", "stateChanged");
            evt.put("roomId", roomId);
            broadcast(evt.toString());
        } catch (Exception ignored) {}
    }

    /** 单个客户端连接会话 */
    public class Session {
        public final String id;
        public final BluetoothSocket socket;
        public String roomId;
        public String token;
        public volatile boolean alive = true;

        Session(String id, BluetoothSocket bluetoothsocket) { this.id = id; this.socket = bluetoothsocket; }

        void run() {
            try {
                InputStream in = socket.getInputStream();
                while (running && alive) {
                    Frame frame = readFrame(in);
                    if (frame == null) break;
                    handleFrame(frame);
                }
            } catch (Throwable type2) {
                Log.w(TAG, "session " + id + " 崩溃: " + type2.getMessage());
            } finally {
                alive = false;
                // 蓝牙一断就把这个座位标记掉线：和 WebSocket 掉线走同一条路，超时后 AI 接管
                if (roomId != null && !roomId.isEmpty() && token != null && !token.isEmpty()) {
                    handleDisconnect(roomId, token);
                }
                close();
                sessions.remove(this);
            }
        }

        /**
         * 处理收到的一帧：按类型分发给对应的处理逻辑。
         *
         * @param frame 收到的帧
         */
        private void handleFrame(Frame frame) {
            byte[] pl = frame.payload;
            try {
                switch (frame.type) {
                    case T_HTTP_REQ: {
                        JSONObject req = new JSONObject(new String(pl, StandardCharsets.UTF_8));
                        String method = req.optString("method", "GET");
                        String path = req.optString("path", "/");
                        JSONObject query = req.optJSONObject("query");
                        String body = req.optString("body");
                        ApiResult result = router.handle(method, path, toMap(query), body);
                        byte[] respFrame = encode(T_HTTP_RESP, result.body.getBytes(StandardCharsets.UTF_8));
                        sendRaw(respFrame);
                        // 房主联机模式下 broadcast
                        if (result.broadcastRoomId != null) broadcastState(result.broadcastRoomId);
                        break;
                    }
                    case T_WS_BIND: {
                        JSONObject req = new JSONObject(new String(pl, StandardCharsets.UTF_8));
                        this.roomId = req.optString("roomId");
                        this.token = req.optString("token");
                        // 如果之前掉线 → markReconnected
                        try {
                            Room room = gameService.find(roomId);
                            if (room != null) room.markReconnected(token);
                        } catch (Exception ignored) {}
                        break;
                    }
                    case T_PING: {
                        sendRaw(encode(T_PONG, pl));
                        break;
                    }
                    case T_BT_INFO: {
                        // 加入者连上后问「我要进哪个房间」：回房间号和名称，不用手工输房号
                        JSONObject info = new JSONObject();
                        info.put("roomId", hostRoomId);
                        try {
                            Room room = gameService.find(hostRoomId);
                            if (room != null) {
                                info.put("name", room.getName());
                                info.put("players", room.playerCount());
                                info.put("status", room.getStatus().name());
                            }
                        } catch (Exception ignored) {
                        }
                        sendRaw(encode(T_BT_INFO_RESP, info.toString().getBytes(StandardCharsets.UTF_8)));
                        break;
                    }
                    default: break;
                }
            } catch (JSONException jSONException) {
                Log.w(TAG, "解析帧 JSON 失败: " + jSONException.getMessage());
            }
        }

        public synchronized void sendRaw(byte[] data) {
            if (!alive) return;
            try {
                OutputStream out = socket.getOutputStream();
                out.write(data); out.flush();
            } catch (IOException iOException) { alive = false; close(); sessions.remove(this); }
        }

        void close() { IoUtil.closeQuietly(socket); }
    }

    /** 加入者掉线：房主在蓝牙断开时调用 */
    public void handleDisconnect(String roomId, String token) {
        try {
            Room room = gameService.find(roomId);
            if (room != null) {
                // 蓝牙断开是明确信号，不是超时巡检 → AI 5 秒接手，别让另一个人干等
                room.markDisconnected(token, true);
                // 如果是房主 → 推房主变动
                try {
                    JSONObject evt = new JSONObject();
                    evt.put("type", "playerDisconnected");
                    evt.put("roomId", roomId);
                    evt.put("token", token);
                    broadcast(evt.toString());
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    /* ----------------------- 协议帧 ----------------------- */

    private static class Frame { byte type; byte[] payload; Frame(byte typeCode, byte[] payloadBytes) { type = typeCode; payload = payloadBytes; } }

    /**
     * 从连接上读一整帧（长度头 + 载荷）。
     *
     * @param in 输入流
     * @return 读到的帧，对端已断开时返回 null
     * @throws IOException 读取出错
     */
    private Frame readFrame(InputStream in) throws IOException {
        byte[] hdr = new byte[5];
        int headerBytes = readFully(in, hdr);
        if (headerBytes < 5) return null;
        byte type = hdr[0];
        int len = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        if (len < 0 || len > 8 * 1024 * 1024) return null;
        byte[] payload = new byte[len];
        int payloadBytes = readFully(in, payload);
        if (payloadBytes < len) return null;
        return new Frame(type, payload);
    }

    /**
     * 把缓冲区读满才返回。
     *
     * @param in  输入流
     * @param buf 目标缓冲区
     * @return 实际读到的字节数
     * @throws IOException 读取出错
     */
    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int readBytes = in.read(buf, total, buf.length - total);
            if (readBytes < 0) return total;
            total += readBytes;
        }
        return total;
    }

    /**
     * 按协议把类型和载荷打包成一帧。
     *
     * @param type    帧类型
     * @param payload 帧内容
     * @return 可发送的字节
     */
    private static byte[] encode(byte type, byte[] payload) {
        ByteBuffer bb = ByteBuffer.allocate(5 + payload.length).order(ByteOrder.BIG_ENDIAN);
        bb.put(type); bb.putInt(payload.length); bb.put(payload);
        return bb.array();
    }

    /**
     * 把 JSON 对象转成「字符串 → 字符串列表」的映射，方便前端直接遍历。
     *
     * @param o 源 JSON 对象
     * @return 转换后的映射，入参为 null 时返回空映射
     */
    private static Map<String, List<String>> toMap(JSONObject jsonobject) {
        Map<String, List<String>> out = new HashMap<>();
        if (jsonobject == null) return out;
        Iterator<String> keys = jsonobject.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            out.put(key, Collections.singletonList(jsonobject.optString(key)));
        }
        return out;
    }

}
