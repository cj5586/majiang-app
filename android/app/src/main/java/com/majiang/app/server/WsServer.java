package com.majiang.app.server;

import android.util.Log;

import com.majiang.app.security.IoUtil;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * 极简 WebSocket 服务器：自己基于 ServerSocket 实现，零第三方依赖。
 * RFC 6455：握手 + 帧解析。自带 30s ping / 60s 超时踢掉。
 */
public class WsServer {

    private static final String TAG = "WsServer";
    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final long PING_INTERVAL_MS = 30_000L;
    private static final long PING_TIMEOUT_MS = 60_000L;

    public interface Listener {
        void onMessage(Client client, String text);
        void onConnect(Client client);
        void onDisconnect(Client client);
    }

    /**
     * 每拍检查一次：太久没收到 pong 的连接直接断开，防止半死连接占着资源。
     */
    private void heartbeatTick() {
        long now = System.currentTimeMillis();
        byte[] pingFrame = encodeFrame(0x9, new byte[0]);
        for (Client client : clients) {
            if (!client.alive || !client.ready) continue;
            long idle = now - client.lastActivity;
            if (idle > PING_TIMEOUT_MS) { try { client.socket.close(); } catch (IOException ignored) {} continue; }
            sendRaw(client, pingFrame);
        }
    }

    private final int port;
    private final Listener listener;
    private ServerSocket server;
    private final Set<Client> clients = new CopyOnWriteArraySet<>();
    private volatile boolean running;
    private ScheduledExecutorService heartbeater;
    /**
     * 实际监听的端口（端口冲突时自动 +1 找到可用的，调用方用这个）
     */
    private int actualPort;

    public WsServer(int port, Listener listener) {
        this.port = port;
        this.actualPort = port;
        this.listener = listener;
    }

    /**
     * 实际监听的端口 —— 端口冲突时返回 fallback 后的端口号
     */
    public int actualPort() {
        return actualPort;
    }

    public boolean isRunning() {
        return running; }

    public synchronized void start() throws IOException {
        if (running) return;
        IOException last = null;
        // 端口被占就自动 +1 重试，最多试 10 个
        for (int tryPort = port; tryPort <= port + 10; tryPort++) {
            try {
                server = new ServerSocket(tryPort);
                actualPort = tryPort;
                running = true;
                new Thread(this::acceptLoop, "ws-accept").start();
                heartbeater = Executors.newSingleThreadScheduledExecutor(item -> {
                    Thread worker = new Thread(item, "ws-heartbeat");
                    worker.setDaemon(true);
                    return worker;
                });
                heartbeater.scheduleAtFixedRate(this::heartbeatTick, PING_INTERVAL_MS, PING_INTERVAL_MS, TimeUnit.MILLISECONDS);
                Log.i(TAG, "WebSocket 监听 0.0.0.0:" + actualPort);
                return;
            } catch (IOException iOException) {
                last = iOException;
                Log.w(TAG, "端口 " + tryPort + " 被占，尝试下一个");
            }
        }
        throw new IOException("WebSocket 启动失败：端口 " + port + "~" + (port + 10) + " 全部被占", last);
    }

    public synchronized void stop() {
        running = false;
        if (heartbeater != null) { heartbeater.shutdownNow(); heartbeater = null; }
        for (Client client : clients) IoUtil.closeQuietly(client.socket);
        clients.clear();
        IoUtil.closeQuietly(server); server = null;
    }

    public Set<Client> clients() { return clients; }

    /**
     * 单个 WebSocket 连接的收包循环：读帧、分发、出错就收尾。
     *
     * @param c 客户端连接
     */
    private void handleClient(Client client) {
        try {
            InputStream in = client.socket.getInputStream();
            OutputStream out = client.socket.getOutputStream();
            if (!doHandshake(in, out)) { IoUtil.closeQuietly(client.socket);
                return;
            }
            client.ready = true;
            try { listener.onConnect(client); } catch (Throwable throwable) {}
            while (running && client.alive) {
                Frame frame = readFrame(in);
                if (frame == null) break;
                client.lastActivity = System.currentTimeMillis();
                switch (frame.opcode) {
                    case 0x1:
                        try { listener.onMessage(client, new String(frame.payload, StandardCharsets.UTF_8)); } catch (Throwable throwable) {}
                        break;
                    case 0x8:
                        writeClose(client, frame.payload);
                        break;
                    case 0x9:
                        writePong(client, frame.payload); break;
                    default: break;
                }
                if (frame.opcode == 0x8) break;
            }
        } catch (Throwable throwable) {
            Log.w(TAG, "client " + client.id + " 崩溃: " + throwable.getMessage());
        } finally {
            client.alive = false;
            IoUtil.closeQuietly(client.socket);
            if (clients.remove(client)) {
                try { listener.onDisconnect(client); } catch (Throwable throwable) {}
            }
        }
    }

    /**
     * 服务端的接收循环：来一个 TCP 连接就交给单独线程处理。
     */
    private void acceptLoop() {
        int seq = 0;
        try {
            while (running) {
                Socket socket;
                try { socket = server.accept(); } catch (IOException iOException) { if (running) Log.w(TAG, "accept 中断"); break; }
                try {
                    // 关掉 Nagle 算法：联机出牌都是小包，攒包会凭空多出几十毫秒延迟
                    socket.setTcpNoDelay(true);
                } catch (Throwable ignored) {
                }
                Client client = new Client("ws-" + (++seq), socket);
                clients.add(client);
                new Thread(() -> handleClient(client), "ws-handle-" + seq).start();
            }
        } catch (Throwable throwable) { Log.e(TAG, "acceptLoop 崩溃", throwable); }
    }

    /**
     * 回一个 pong 帧（心跳应答）。
     *
     * @param c       客户端连接
     * @param payload 原样带回的心跳内容
     * @throws IOException 写出错
     */
    private void writePong(Client client, byte[] payload) throws IOException {
        synchronized (client.socket) {
            OutputStream out = client.socket.getOutputStream();
            out.write(encodeFrame(0xA, payload));
            out.flush();
        }
    }

    /**
     * 完成 WebSocket 握手：校验请求头，回 101 并算出 Sec-WebSocket-Accept。
     *
     * @param in  输入流
     * @param out 输出流
     * @return 握手成功返回 true
     * @throws IOException 读写请求头出错
     */
    private boolean doHandshake(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[4096];
        int readBytes = readUntilCRLF(in, buf);
        if (readBytes < 0) return false;
        String req = new String(buf, 0, readBytes, StandardCharsets.UTF_8);
        String key = null;
        for (String line : req.split("\r\n")) {
            String lowerLine = line.toLowerCase();
            if (lowerLine.startsWith("sec-websocket-key:")) key = line.substring(line.indexOf(':') + 1).trim();
        }
        if (key == null) return false;
        String accept = base64(sha1((key + WS_GUID).getBytes(StandardCharsets.UTF_8)));
        String resp = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
        out.write(resp.getBytes(StandardCharsets.UTF_8));
        out.flush();
        return true;
    }

    /**
     * 读到 CRLF 换行为止（HTTP 请求头一行一行读用）。
     *
     * @param in  输入流
     * @param buf 复用的缓冲区
     * @return 这一行的字节数，对端断开时返回 -1
     * @throws IOException 读取出错
     */
    private static int readUntilCRLF(InputStream in, byte[] buf) throws IOException {
        int count = 0;
        while (count < buf.length) {
            int firstByte = in.read(); if (firstByte < 0) return -1;
            buf[count++] = (byte) firstByte;
            if (count >= 4 && buf[count-4] == '\r' && buf[count-3] == '\n' && buf[count-2] == '\r' && buf[count-1] == '\n') return count;
        }
        return count;
    }

    /**
     * 读一整帧 WebSocket 数据：解析操作码、长度、掩码，并把载荷解掩。
     *
     * @param in 输入流
     * @return 读到的帧，对端断开时返回 null
     * @throws IOException 读取出错
     */
    private Frame readFrame(InputStream in) throws IOException {
        int b0 = in.read(); if (b0 < 0) return null;
        int b1 = in.read(); if (b1 < 0) return null;
        int opcode = b0 & 0x0F;
        boolean masked = (b1 & 0x80) != 0;
        long len = b1 & 0x7F;
        if (len == 126) { len = ((in.read() & 0xFF) << 8) | (in.read() & 0xFF); }
        else if (len == 127) { len = 0; for (int lenByteIndex = 0; lenByteIndex < 8; lenByteIndex++) len = (len << 8) | (in.read() & 0xFF); }
        byte[] mask = masked ? new byte[4] : null;
        if (masked) { for (int maskIndex = 0; maskIndex < 4; maskIndex++) mask[maskIndex] = (byte) in.read(); }
        byte[] payload = new byte[(int) len];
        int read = 0;
        while (read < payload.length) {
            int readBytes = in.read(payload, read, payload.length - read);
            if (readBytes < 0) return null;
            read += readBytes;
        }
        if (masked && mask != null) {
            for (int payloadIndex = 0; payloadIndex < payload.length; payloadIndex++) payload[payloadIndex] ^= mask[payloadIndex & 3];
        }
        return new Frame(opcode, payload);
    }

    /**
     * 一帧 WebSocket 数据：操作码 + 原始载荷。
     */
    private static class Frame { int opcode; byte[] payload; Frame(int opcodeValue, byte[] payloadBytes) { opcode = opcodeValue; payload = payloadBytes; } }

    public static byte[] encodeText(String text) { return encodeFrame(0x1, text.getBytes(StandardCharsets.UTF_8)); }

    static byte[] encodeFrame(int opcode, byte[] payload) {
        int len = payload.length;
        int hdr = 2;
        if (len >= 65536) hdr += 8; else if (len >= 126) hdr += 2;
        byte[] out = new byte[hdr + len];
        out[0] = (byte) (0x80 | opcode);
        if (len < 126) out[1] = (byte) len;
        else if (len < 65536) { out[1] = 126; out[2] = (byte)(len >> 8); out[3] = (byte) len; }
        else { out[1] = 127; for (int index = 0; index < 8; index++) out[2+index] = (byte)((len >> (56 - index*8)) & 0xFF); }
        System.arraycopy(payload, 0, out, hdr, len);
        return out;
    }

    /**
     * 回一个关闭帧，告诉对端这次是正常关闭。
     *
     * @param c       客户端连接
     * @param payload 关闭原因（可为空）
     * @throws IOException 写出错
     */
    private void writeClose(Client client, byte[] payload) throws IOException {
        synchronized (client.socket) {
            OutputStream out = client.socket.getOutputStream();
            out.write(encodeFrame(0x8, payload));
            out.flush();
        }
    }

    public void broadcast(String text) {
        byte[] frame = encodeText(text);
        for (Client client : clients) {
            if (!client.ready) continue;
            sendRaw(client, frame);
        }
    }

    public void sendRaw(Client client, byte[] data) {
        try {
            // 心跳 ping、房间广播、pong 回包分别在不同线程写同一个 socket，
            // 不串行化会把帧字节写花，浏览器收到坏帧会直接断开连接
            synchronized (client.socket) {
                OutputStream out = client.socket.getOutputStream();
                out.write(data);
                out.flush();
            }
        }
        catch (IOException iOException) { client.alive = false; IoUtil.closeQuietly(client.socket); clients.remove(client); try { listener.onDisconnect(client); } catch (Throwable throwable) {} }
    }

    public static class Client {
        public final String id;
        public final Socket socket;
        public volatile boolean alive = true;
        /**
         * 握手完成才允许往这个 socket 写数据，否则会把 101 响应写花
         */
        public volatile boolean ready = false;
        public String roomId;
        public String token;
        public volatile long lastActivity = System.currentTimeMillis();

        Client(String id, Socket socket) { this.id = id; this.socket = socket; }
        public void bind(String roomId, String token) { this.roomId = roomId; this.token = token; }
    }

    /**
     * 算 SHA-1（WebSocket 握手必须用，不能换成 SHA-256）。
     *
     * @param data 原文
     * @return 20 字节摘要
     * @throws IOException 算法不可用
     */
    private static byte[] sha1(byte[] data) throws IOException {
        try { return MessageDigest.getInstance("SHA-1").digest(data); } catch (Exception exception) { throw new IOException(exception); }
    }
    /**
     * 标准 Base64 编码（握手应答用）。
     *
     * @param data 原始字节
     * @return Base64 文本
     */
    private static String base64(byte[] data) { return Base64.getEncoder().encodeToString(data); }
}
