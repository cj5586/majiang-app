package com.majiang.app.server;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 蓝牙 RFCOMM 客户端（加入者用）。
 *
 * <p>一条连接上同时跑两种流量：
 * <ul>
 *   <li>同步请求/响应：{@link #btHttp} 发一帧，等房主回 T_HTTP_RESP；</li>
 *   <li>房主主动推的事件：T_WS_EVENT，交给 {@link Listener#onBroadcast}。</li>
 * </ul>
 *
 * <p>注意：所有读操作只能有一个线程（readerLoop）。之前是「请求线程自己也 read」，
 * 和事件读取线程抢同一个 InputStream，蓝牙这种流式 socket 会互相吃掉对方的帧，
 * 表现为请求偶发超时、状态错乱。现在统一由 readerLoop 收帧再按类型分发。
 *
 * @author PC
 */
public class BtClient {
    private static final String TAG = "BtClient";
    /**
     * 单次请求最多等多久：房主要跑一次牌局引擎，留宽一点
     */
    private static final long REQ_TIMEOUT_MS = 20_000L;
    private final Listener listener;
    private OutputStream out;
    private InputStream in;
    private volatile boolean connected;
    private Thread readerThread;
    private final Object ioLock = new Object();
    private final AtomicBoolean readerRunning = new AtomicBoolean(false);
    private final Object writeLock = new Object();
    private BluetoothSocket socket;
    /**
     * 用户主动 close 时不回调 onDisconnect，避免退出房间后还弹「连接已断开」
     */
    private volatile boolean manualClose;
    private CompletableFuture<String> pendingHttp;
    private CompletableFuture<String> pendingInfo;

    public BtClient(Listener listener) {
        this.listener = listener;
    }

    /**
     * 从蓝牙连接上一个字节一个字节读出一整帧（长度头 + 载荷）。
     *
     * @param in 输入流
     * @return 读到的帧，对端已断开时返回 null
     * @throws IOException 读的过程中连接出错
     */
    private static Frame readFrame(InputStream in) throws IOException {
        if (in == null) {
            return null;
        }
        byte[] hdr = new byte[5];
        int headerBytes = readFully(in, hdr);
        if (headerBytes < 5) {
            return null;
        }
        byte type = hdr[0];
        int len = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        if (len < 0 || len > 8 * 1024 * 1024) {
            return null;
        }
        byte[] payload = new byte[len];
        int payloadBytes = readFully(in, payload);
        if (payloadBytes < len) {
            return null;
        }
        return new Frame(type, payload);
    }

    /**
     * 把缓冲区读满才返回（普通 read 可能只读一半）。
     *
     * @param in  输入流
     * @param buf 目标缓冲区
     * @return 实际读到的字节数，对端提前关流时小于 buf.length
     * @throws IOException 读取出错
     */
    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int readBytes = in.read(buf, total, buf.length - total);
            if (readBytes < 0) {
                return total;
            }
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
        bb.put(type);
        bb.putInt(payload.length);
        bb.put(payload);
        return bb.array();
    }

    /**
     * 连上房主。
     *
     * @param ctx 上下文
     * @param dev 已配对（或系统里可见）的房主设备
     * @return 连上返回 true
     */
    public synchronized boolean connect(Context ctx, BluetoothDevice dev) {
        if (connected) {
            return true;
        }
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm == null || bm.getAdapter() == null) {
            Log.e(TAG, "无蓝牙");
            return false;
        }
        manualClose = false;
        try {
            try {
                socket = dev.createRfcommSocketToServiceRecord(BtRelay.SDP_UUID);
            } catch (Exception exception) {
                socket = dev.createInsecureRfcommSocketToServiceRecord(BtRelay.SDP_UUID);
            }
            // 搜索会拖慢连接，先停掉
            try {
                bm.getAdapter().cancelDiscovery();
            } catch (Exception ignored) {
                // 忽略
            }
            socket.connect();
            out = socket.getOutputStream();
            in = socket.getInputStream();
            connected = true;
            readerRunning.set(true);
            readerThread = new Thread(this::readerLoop, "bt-client-reader");
            readerThread.setDaemon(true);
            readerThread.start();
            Log.i(TAG, "蓝牙已连上 " + dev.getName() + " / " + dev.getAddress());
            return true;
        } catch (IOException iOException) {
            Log.e(TAG, "蓝牙连接失败: " + iOException.getMessage());
            closeQuietly();
            return false;
        }
    }

    /**
     * 同步发一次 HTTP 请求，等房主回包。
     *
     * @param method GET / POST
     * @param path   例如 /api/rooms/123/state
     * @param query  query 参数，可为 null
     * @param body   POST 体，可为 null
     * @return 房主返回的 JSON 原文
     */
    public String btHttp(String method, String path, JSONObject query, String body) throws IOException {
        if (!connected) {
            throw new IOException("蓝牙未连接");
        }
        CompletableFuture<String> future = new CompletableFuture<>();
        synchronized (ioLock) {
            pendingHttp = future;
        }
        JSONObject req = new JSONObject();
        try {
            req.put("method", method);
            req.put("path", path);
            if (query != null) {
                req.put("query", query);
            }
            if (body != null) {
                req.put("body", body);
            }
        } catch (JSONException jSONException) {
            throw new IOException(jSONException);
        }
        send(encode(BtRelay.T_HTTP_REQ, req.toString().getBytes(StandardCharsets.UTF_8)));
        return await(future, true);
    }

    /**
     * 问房主：现在开的是哪个房间（加入者连上后自动进房用）
     */
    public String info() throws IOException {
        if (!connected) {
            throw new IOException("蓝牙未连接");
        }
        CompletableFuture<String> future = new CompletableFuture<>();
        synchronized (ioLock) {
            pendingInfo = future;
        }
        send(encode(BtRelay.T_BT_INFO, new byte[0]));
        return await(future, false);
    }

    /**
     * 告诉房主「我是哪个房间哪个座位」
     */
    public boolean bind(String roomId, String token) {
        if (!connected) {
            return false;
        }
        try {
            JSONObject req = new JSONObject();
            req.put("roomId", roomId);
            req.put("token", token);
            send(encode(BtRelay.T_WS_BIND, req.toString().getBytes(StandardCharsets.UTF_8)));
            return true;
        } catch (Exception exception) {
            return false;
        }
    }

    public boolean isConnected() {
        return connected;
    }

    /** 主动断开：后续不再回调 onDisconnect */
    public synchronized void close() {
        manualClose = true;
        connected = false;
        readerRunning.set(false);
        closeQuietly();
    }

    /**
     * 关掉蓝牙 socket：出错也不往外抛，避免关连接时的异常盖住真正的错误。
     */
    private void closeQuietly() {
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
                // 忽略
            }
        }
        socket = null;
        out = null;
        in = null;
    }

    /**
     * 把一帧写进蓝牙连接。
     *
     * @param frame 已编码好的帧
     * @throws IOException 写出错
     */
    private void send(byte[] frame) throws IOException {
        synchronized (writeLock) {
            OutputStream os = out;
            if (!connected || os == null) {
                throw new IOException("蓝牙未连接");
            }
            os.write(frame);
            os.flush();
        }
    }

    /**
     * 等一个异步结果回来，超时就判失败（蓝牙这条链不能无限等）。
     *
     * @param future 要等的结果
     * @param http   是不是 HTTP 场景，用于挑不同的超时和错误文案
     * @return 结果文本
     * @throws IOException 超时或对端报错
     */
    private String await(CompletableFuture<String> future, boolean http) throws IOException {
        try {
            return future.get(REQ_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interruptedException) {
            Thread.currentThread().interrupt();
            clearPending(future, http);
            throw new IOException("蓝牙请求被中断");
        } catch (ExecutionException executionException) {
            clearPending(future, http);
            throw new IOException("蓝牙请求失败");
        } catch (TimeoutException timeoutException) {
            clearPending(future, http);
            throw new IOException("蓝牙请求超时");
        }
    }

    /* ----------------------- 协议帧 ----------------------- */

    /**
     * 请求结束后把挂着的 future 摘掉，免得读线程再去 complete 一个已经没人等的请求。
     *
     * @param future 本次请求的 future
     * @param http   true = HTTP 那一路，false = 内部信息那一路
     */
    private void clearPending(CompletableFuture<String> future, boolean http) {
        synchronized (ioLock) {
            if (http && pendingHttp == future) {
                pendingHttp = null;
            }
            if (!http && pendingInfo == future) {
                pendingInfo = null;
            }
        }
    }

    /**
     * 唯一的读线程：收帧后按类型交给请求方 / 事件监听
     */
    private void readerLoop() {
        String reason = "蓝牙连接已断开";
        try {
            while (readerRunning.get()) {
                Frame frame = readFrame(in);
                if (frame == null) {
                    break;
                }
                switch (frame.type) {
                    case BtRelay.T_HTTP_RESP: {
                        CompletableFuture<String> done;
                        synchronized (ioLock) {
                            done = pendingHttp;
                            pendingHttp = null;
                        }
                        if (done != null) {
                            done.complete(new String(frame.payload, StandardCharsets.UTF_8));
                        }
                        break;
                    }
                    case BtRelay.T_BT_INFO_RESP: {
                        CompletableFuture<String> done;
                        synchronized (ioLock) {
                            done = pendingInfo;
                            pendingInfo = null;
                        }
                        if (done != null) {
                            done.complete(new String(frame.payload, StandardCharsets.UTF_8));
                        }
                        break;
                    }
                    case BtRelay.T_WS_EVENT: {
                        String json = new String(frame.payload, StandardCharsets.UTF_8);
                        if (listener != null) {
                            listener.onBroadcast(json);
                        }
                        break;
                    }
                    case BtRelay.T_PING: {
                        try {
                            send(encode(BtRelay.T_PONG, new byte[0]));
                        } catch (IOException ignored) {
                            // 下一轮读会失败，交给收尾
                        }
                        break;
                    }
                    default:
                        break;
                }
            }
        } catch (IOException iOException) {
            reason = "蓝牙连接中断";
        } catch (Throwable throwable) {
            Log.w(TAG, "读线程异常: " + throwable.getMessage());
        } finally {
            boolean notify = !manualClose;
            connected = false;
            readerRunning.set(false);
            CompletableFuture<String> pendingHttpFuture;
            CompletableFuture<String> pendingInfoFuture;
            synchronized (ioLock) {
                pendingHttpFuture = pendingHttp;
                pendingInfoFuture = pendingInfo;
                pendingHttp = null;
                pendingInfo = null;
            }
            if (pendingHttpFuture != null) {
                pendingHttpFuture.completeExceptionally(new IOException("蓝牙连接已断开"));
            }
            if (pendingInfoFuture != null) {
                pendingInfoFuture.completeExceptionally(new IOException("蓝牙连接已断开"));
            }
            closeQuietly();
            if (notify && listener != null) {
                listener.onDisconnect(reason);
            }
        }
    }

    public interface Listener {
        /**
         * 房主推的事件（stateChanged 等）
         */
        void onBroadcast(String json);

        /**
         * 断连：意外断开才回调
         */
        void onDisconnect(String reason);
    }

    private static class Frame {
        final byte type;
        final byte[] payload;

        Frame(byte typeCode, byte[] payloadBytes) {
            type = typeCode;
            payload = payloadBytes;
        }
    }
}
