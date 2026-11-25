package com.majiang.app.server;

import android.util.Log;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * UDP 广播发现：房主每秒发一条 "MAJIA:{ip}:{wsPort}:{roomId}:{timestamp}"，
 * 加入者 scan(5000) 收 5 秒，自动列出来附近所有房间。
 */
public class LanDiscovery {
    private static final String TAG = "LanDiscovery";
    public static final int UDP_PORT = 8890;
    public static final int WS_PORT = 8889;
    private static final String PREFIX = "MAJIA:";
    /** 过期阈值：时间戳差超过 TTL 毫秒的广播视为陈旧 */
    private static final long TTL_MS = 4_000L;

    public static class RoomInfo {
        public final String ip;
        public final int wsPort;
        public final String roomId;
        public final long ts;
        public RoomInfo(String ip, int wsPort, String roomId, long ts) {
            this.ip = ip; this.wsPort = wsPort; this.roomId = roomId; this.ts = ts;
        }
    }

    public interface OnRoomFound { void onRoom(RoomInfo r); }

    /** 房主用：每秒发一条广播。调 stop() 停止 */
    public static class Broadcaster {
        private DatagramSocket socket;
        private String bindIp;
        private int wsPort;
        private String roomId;
        private volatile boolean running;
        private Thread t;

        public Broadcaster(int wsPort, String roomId) {
            this.wsPort = wsPort; this.roomId = roomId;
        }

        public synchronized void start() {
            if (running) return;
            bindIp = getLanIp();
            if (bindIp == null) { Log.w(TAG, "没连 WiFi，不发广播"); return; }
            try { socket = new DatagramSocket(); socket.setBroadcast(true); }
            catch (SocketException e) { Log.e(TAG, "广播 socket 失败", e); return; }
            running = true;
            t = new Thread(() -> {
                while (running) {
                    try {
                        String msg = PREFIX + bindIp + ":" + wsPort + ":" + roomId + ":" + System.currentTimeMillis();
                        byte[] data = msg.getBytes(StandardCharsets.UTF_8);
                        socket.send(new DatagramPacket(data, data.length,
                                InetAddress.getByName("255.255.255.255"), UDP_PORT));
                    } catch (IOException e) { Log.w(TAG, "广播发送失败: " + e.getMessage()); }
                    try { Thread.sleep(1000); } catch (InterruptedException e) { break; }
                }
            }, "udp-broadcast");
            t.setDaemon(true);
            t.start();
        }

        public synchronized void stop() {
            running = false;
            closeQuietly(socket); socket = null;
        }

        public void updateRoomId(String id) { roomId = id; }
    }

    /** 加入者用：监听 UDP_PORT 毫秒，返回所有发现的房间 */
    public static List<RoomInfo> scan(int scanMs) {
        Map<String, RoomInfo> best = new ConcurrentHashMap<>();
        try (DatagramSocket s = new DatagramSocket(UDP_PORT)) {
            s.setSoTimeout(scanMs);
            byte[] buf = new byte[512];
            long start = System.currentTimeMillis();
            while (System.currentTimeMillis() - start < scanMs) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try { s.receive(p); } catch (IOException e) { break; }
                String msg = new String(buf, 0, p.getLength(), StandardCharsets.UTF_8);
                RoomInfo r = parse(msg);
                if (r != null && System.currentTimeMillis() - r.ts < TTL_MS) {
                    // 同一台手机可能同时发几条广播，保留最新的
                    RoomInfo old = best.get(r.ip);
                    if (old == null || r.ts > old.ts) best.put(r.ip, r);
                }
            }
        } catch (SocketException e) {
            Log.w(TAG, "scan 中断: " + e.getMessage());
        }
        List<RoomInfo> out = new CopyOnWriteArrayList<>(best.values());
        Collections.sort(out, (a, b) -> Long.compare(b.ts, a.ts));
        return out;
    }

    private static RoomInfo parse(String msg) {
        if (msg == null || !msg.startsWith(PREFIX)) return null;
        String[] parts = msg.substring(PREFIX.length()).split(":");
        if (parts.length != 4) return null;
        try { return new RoomInfo(parts[0], Integer.parseInt(parts[1]), parts[2], Long.parseLong(parts[3])); }
        catch (Exception e) { return null; }
    }

    /**
     * 取本机局域网 IP：遍历所有网卡，跳过 loopback / virtual / p2p，
     * 返回第一个 192.168.x.x 的 IPv4。
     */
    public static String getLanIp() {
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual() || ni.isPointToPoint()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress()) {
                        String ip = a.getHostAddress();
                        if (ip.startsWith("192.168.")) return ip;
                    }
                }
            }
        } catch (SocketException ignored) {}
        return null;
    }

    private static void closeQuietly(AutoCloseable c) { if (c != null) { try { c.close(); } catch (Throwable ignored) {} } }
}
