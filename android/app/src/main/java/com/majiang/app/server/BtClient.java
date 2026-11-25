package com.majiang.app.server;

import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.json.JSONObject;

import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 蓝牙 RFCOMM 客户端（加入者用）。
 * 连上房主之后：
 *   btHttp(method, path, query, body) → 同步走一帧请求/响应
 *   setBroadcastListener → 后台线程收房主推的 WS_EVENT 帧
 *   close() → 断开
 */
public class BtClient {
    private static final String TAG = "BtClient";

    private BluetoothDevice device;
    private android.bluetooth.BluetoothSocket socket;
    private OutputStream out;
    private InputStream in;
    private volatile boolean connected;
    private Thread readerThread;
    private Listener listener;
    private final AtomicBoolean readerRunning = new AtomicBoolean(false);

    public interface Listener {
        void onBroadcast(String json);      // 房主推的事件
        void onDisconnect(String reason);   // 断连
    }

    public BtClient(Listener l) { this.listener = l; }

    /** 连上房主 */
    public synchronized boolean connect(Context ctx, BluetoothDevice dev) {
        if (connected) return true;
        this.device = dev;
        BluetoothManager bm = (BluetoothManager) ctx.getSystemService(Context.BLUETOOTH_SERVICE);
        if (bm == null || bm.getAdapter() == null) { Log.e(TAG, "无蓝牙"); return false; }
        try {
            // 优先用已配对的连接，没配对就 try insecure
            try { socket = dev.createRfcommSocketToServiceRecord(BtRelay.SDP_UUID); }
            catch (Exception ignored) { socket = dev.createInsecureRfcommSocketToServiceRecord(BtRelay.SDP_UUID); }
            // 取消 discovery 再连
            try { bm.getAdapter().cancelDiscovery(); } catch (Exception ignored) {}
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
        } catch (IOException e) {
            Log.e(TAG, "蓝牙连接失败: " + e.getMessage());
            closeQuietly();
            return false;
        }
    }

    /**
     * 同步发 HTTP 请求。房主可能要跑几百毫秒处理（麻将引擎），阻塞线程是可接受的。
     */
    public synchronized String btHttp(String method, String path, JSONObject query, String body) throws IOException {
        if (!connected) throw new IOException("蓝牙未连接");
        JSONObject req = new JSONObject();
        try {
            req.put("method", method);
            req.put("path", path);
            if (query != null) req.put("query", query);
            if (body != null) req.put("body", body);
        } catch (JSONException e) { throw new IOException(e); }
        byte[] frame = encode(BtRelay.T_HTTP_REQ, req.toString().getBytes(StandardCharsets.UTF_8));
        out.write(frame); out.flush();
        Frame f = readFrame(in);
        if (f == null) throw new IOException("连接断开");
        if (f.type != BtRelay.T_HTTP_RESP) throw new IOException("协议错误，收到 type=" + f.type);
        return new String(f.payload, StandardCharsets.UTF_8);
    }

    /** 告诉房主"我是哪个房间哪个座位" */
    public synchronized boolean bind(String roomId, String token) {
        if (!connected) return false;
        try {
            JSONObject req = new JSONObject();
            req.put("roomId", roomId); req.put("token", token);
            byte[] frame = encode(BtRelay.T_WS_BIND, req.toString().getBytes(StandardCharsets.UTF_8));
            out.write(frame); out.flush();
            return true;
        } catch (Exception e) { return false; }
    }

    public synchronized void close() {
        connected = false;
        readerRunning.set(false);
        closeQuietly();
    }

    private void closeQuietly() {
        if (socket != null) { try { socket.close(); } catch (IOException ignored) {} }
        socket = null; out = null; in = null;
    }

    /** 收房主推的 WS_EVENT 帧，回调给前端 */
    private void readerLoop() {
        while (readerRunning.get()) {
            Frame f;
            try { f = readFrame(in); }
            catch (IOException e) { break; }
            if (f == null) break;
            switch (f.type) {
                case BtRelay.T_WS_EVENT:
                    String json = new String(f.payload, StandardCharsets.UTF_8);
                    if (listener != null) listener.onBroadcast(json);
                    break;
                case BtRelay.T_PING:
                    try { out.write(encode(BtRelay.T_PONG, new byte[0])); out.flush(); } catch (IOException ignored) {}
                    break;
                default: break;
            }
        }
        connected = false;
        if (listener != null) listener.onDisconnect("蓝牙连接已断开");
    }

    /* ----------------------- 协议帧 ----------------------- */

    private static class Frame { byte type; byte[] payload; Frame(byte t, byte[] p) { type = t; payload = p; } }

    private Frame readFrame(InputStream in) throws IOException {
        byte[] hdr = new byte[5];
        int n = readFully(in, hdr);
        if (n < 5) return null;
        byte type = hdr[0];
        int len = ByteBuffer.wrap(hdr, 1, 4).order(ByteOrder.BIG_ENDIAN).getInt();
        if (len < 0 || len > 8 * 1024 * 1024) return null;
        byte[] payload = new byte[len];
        int r = readFully(in, payload);
        if (r < len) return null;
        return new Frame(type, payload);
    }

    private static int readFully(InputStream in, byte[] buf) throws IOException {
        int total = 0;
        while (total < buf.length) {
            int r = in.read(buf, total, buf.length - total);
            if (r < 0) return total;
            total += r;
        }
        return total;
    }

    private static byte[] encode(byte type, byte[] payload) {
        ByteBuffer bb = ByteBuffer.allocate(5 + payload.length).order(ByteOrder.BIG_ENDIAN);
        bb.put(type); bb.putInt(payload.length); bb.put(payload);
        return bb.array();
    }
}
