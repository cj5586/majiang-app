package com.majiang.app.server;

import android.util.Log;

import com.majiang.app.security.IoUtil;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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

    /**
     * 解析局域网广播里的一行房间信息。
     *
     * @param msg 广播文本
     * @return 解析出的房间信息，格式不对时返回 null
     */
    private static RoomInfo parse(String msg) {
        if (msg == null || !msg.startsWith(PREFIX)) return null;
        String[] parts = msg.substring(PREFIX.length()).split(":");
        // ip:httpPort:wsPort:roomId:timestamp
        if (parts.length != 5) return null;
        try {
            return new RoomInfo(parts[0], Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                    parts[3], Long.parseLong(parts[4]));
        } catch (Exception exception) {
            return null;
        }
    }

    public interface OnRoomFound { void onRoom(RoomInfo roominfo); }

    /**
     * 取本机局域网 IP：遍历网卡，跳过 loopback / virtual / p2p / 蜂窝网卡，
     * 优先返回 wlan / eth 的私网 IPv4（192.168.x.x、10.x.x.x、172.16~31.x.x）。
     *
     * <p>之前只认 192.168.*，导致 10.x / 172.16.x 网段的路由器和 Android 模拟器（10.0.2.15）
     * 直接返回 null，房主连广播都发不出去。
     */
    public static String getLanIp() {
        String fallback = null;
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            while (ifs != null && ifs.hasMoreElements()) {
                NetworkInterface ni = ifs.nextElement();
                if (!ni.isUp() || ni.isLoopback() || ni.isVirtual() || ni.isPointToPoint())
                    continue;
                String name = ni.getName() == null ? "" : ni.getName().toLowerCase();
                if (name.startsWith("rmnet") || name.startsWith("tun") || name.startsWith("p2p")
                        || name.startsWith("dummy") || name.startsWith("ccmni")) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress inetaddress = addrs.nextElement();
                    if (!(inetaddress instanceof Inet4Address) || inetaddress.isLoopbackAddress()) continue;
                    String ip = inetaddress.getHostAddress();
                    if (!isPrivateIpv4(ip)) continue;
                    // WiFi / 有线优先，其他私网网卡兜底
                    if (name.startsWith("wlan") || name.startsWith("eth")) return ip;
                    if (fallback == null) fallback = ip;
                }
            }
        } catch (SocketException ignored) {
        }
        return fallback;
    }

    /** 加入者用：监听 UDP_PORT 毫秒，返回所有发现的房间 */
    public static List<RoomInfo> scan(int scanMs) {
        Map<String, RoomInfo> best = new ConcurrentHashMap<>();
        try (DatagramSocket socket = new DatagramSocket(UDP_PORT)) {
            socket.setSoTimeout(scanMs);
            byte[] buf = new byte[512];
            long start = System.currentTimeMillis();
            while (System.currentTimeMillis() - start < scanMs) {
                DatagramPacket datagrampacket = new DatagramPacket(buf, buf.length);
                try { socket.receive(datagrampacket); } catch (IOException iOException) { break; }
                String msg = new String(buf, 0, datagrampacket.getLength(), StandardCharsets.UTF_8);
                RoomInfo roominfo = parse(msg);
                if (roominfo != null && System.currentTimeMillis() - roominfo.ts < TTL_MS) {
                    // 同一台手机可能同时发几条广播，保留最新的
                    RoomInfo old = best.get(roominfo.ip);
                    if (old == null || roominfo.ts > old.ts) best.put(roominfo.ip, roominfo);
                }
            }
        } catch (SocketException socketException) {
            Log.w(TAG, "scan 中断: " + socketException.getMessage());
        }
        List<RoomInfo> out = new CopyOnWriteArrayList<>(best.values());
        Collections.sort(out, (firstEntry, secondEntry) -> Long.compare(secondEntry.ts, firstEntry.ts));
        return out;
    }

    /**
     * 是否是私网 IPv4（10/8、172.16/12、192.168/16）
     */
    private static boolean isPrivateIpv4(String ip) {
        if (ip == null) return false;
        if (ip.startsWith("10.") || ip.startsWith("192.168.")) return true;
        if (ip.startsWith("172.")) {
            String[] arguments = ip.split("\\.");
            if (arguments.length == 4) {
                try {
                    int second = Integer.parseInt(arguments[1]);
                    return second >= 16 && second <= 31;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return false;
    }

    public static class RoomInfo {
        /**
         * 房主 IP
         */
        public final String ip;
        /**
         * 房主 HTTP 端口（实际监听端口，可能因占用从 8888 顺延）
         */
        public final int httpPort;
        /** 房主 WebSocket 端口 */
        public final int wsPort;
        public final String roomId;
        public final long ts;

        public RoomInfo(String ip, int httpPort, int wsPort, String roomId, long ts) {
            this.ip = ip;
            this.httpPort = httpPort;
            this.wsPort = wsPort;
            this.roomId = roomId; this.ts = ts;
        }
    }

    /** 房主用：每秒发一条广播。调 stop() 停止 */
    public static class Broadcaster {
        private DatagramSocket socket;
        private String bindIp;
        private final int httpPort;
        private final int wsPort;
        private String roomId;
        private volatile boolean running;
        private Thread thread;

        /**
         * @param httpPort 房主 HTTP 实际监听端口（加入者 fetch 用，必须一起广播，否则会打到错误端口）
         * @param wsPort   房主 WebSocket 实际监听端口
         * @param roomId   房间号
         */
        public Broadcaster(int httpPort, int wsPort, String roomId) {
            this.httpPort = httpPort;
            this.wsPort = wsPort;
            this.roomId = roomId;
        }

        public synchronized void start() {
            if (running) return;
            bindIp = getLanIp();
            if (bindIp == null) { Log.w(TAG, "没连 WiFi，不发广播"); return; }
            try { socket = new DatagramSocket(); socket.setBroadcast(true); }
            catch (SocketException socketException) { Log.e(TAG, "广播 socket 失败", socketException);
                return;
            }
            running = true;
            // 同时发全局广播和网段广播：部分路由器会拦 255.255.255.255，但放行 x.x.x.255
            final List<InetAddress> targets = new ArrayList<>();
            try {
                targets.add(InetAddress.getByName("255.255.255.255"));
                String[] pa = bindIp.split("\\.");
                if (pa.length == 4) {
                    InetAddress subnet = InetAddress.getByName(pa[0] + "." + pa[1] + "." + pa[2] + ".255");
                    if (!targets.contains(subnet)) targets.add(subnet);
                }
            } catch (Exception exception) {
                Log.w(TAG, "组装广播地址失败", exception);
            }
            thread = new Thread(() -> {
                while (running) {
                    try {
                        // 格式：MAJIA:ip:httpPort:wsPort:roomId:timestamp
                        String msg = PREFIX + bindIp + ":" + httpPort + ":" + wsPort + ":"
                                + roomId + ":" + System.currentTimeMillis();
                        byte[] data = msg.getBytes(StandardCharsets.UTF_8);
                        for (InetAddress inetaddress : targets) {
                            socket.send(new DatagramPacket(data, data.length, inetaddress, UDP_PORT));
                        }
                    } catch (IOException iOException) { Log.w(TAG, "广播发送失败: " + iOException.getMessage()); }
                    try { Thread.sleep(1000); } catch (InterruptedException interruptedException) { break; }
                }
            }, "udp-broadcast");
            thread.setDaemon(true);
            thread.start();
        }

        public synchronized void stop() {
            running = false;
            IoUtil.closeQuietly(socket); socket = null;
        }

        public void updateRoomId(String id) { roomId = id; }
    }

}
