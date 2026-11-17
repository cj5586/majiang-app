package com.majiang.app.server;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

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
 * 只监听回环地址，局域网内其他设备无法访问，安全。
 *
 * @author PC
 */
public class LocalServer extends NanoHTTPD {

    private static final String TAG = "LocalServer";

    /** 首选端口。被占用时 MainActivity 会依次往后试，所以这里不是写死的 */
    public static final int DEFAULT_PORT = 8888;

    private final Context context;
    private final ApiRouter router;
    private final int port;

    public LocalServer(Context context, GameService gameService, int port) {
        super("127.0.0.1", port);
        this.context = context.getApplicationContext();
        this.router = new ApiRouter(this.context, gameService);
        this.port = port;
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

    @Override
    public Response serve(IHTTPSession session) {
        String uri = session.getUri();
        if (uri == null) {
            uri = "/";
        }

        // 去掉可能的 query（NanoHTTPD 的 getUri() 一般不含 query，这里兜一层）
        int q = uri.indexOf('?');
        if (q >= 0) {
            uri = uri.substring(0, q);
        }

        if (uri.startsWith("/api/")) {
            return serveApi(session, uri);
        }
        // 皮肤缩略图：本机现缩、缓存在 cacheDir，卡片只拉这张小图
        if (uri.startsWith("/thumbs/")) {
            return serveSkinThumb(uri.substring("/thumbs/".length()));
        }
        return serveStatic(uri);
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
            } catch (Exception e) {
                Log.w(TAG, "缩略图路径解码失败: " + raw, e);
            }
        }
        File f = router.skinThumbFile(name);
        if (f == null) {
            return NotFound();
        }
        try {
            return newFixedLengthResponse(Response.Status.OK, "image/jpeg",
                    new FileInputStream(f), f.length());
        } catch (IOException e) {
            Log.w(TAG, "缩略图读取失败: " + name, e);
            return NotFound();
        }
    }

    /* ------------------------------------------------------------------ */
    /* API                                                                 */
    /* ------------------------------------------------------------------ */

    private Response serveApi(IHTTPSession session, String uri) {
        String body = null;
        if (session.getMethod() == Method.POST) {
            body = readRequestBody(session);
        }

        ApiRouter.Result result = router.handle(
                session.getMethod().name(), uri, session.getParameters(), body);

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
        } catch (NumberFormatException e) {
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
                int n = in.read(buf, off, len - off);
                if (n <= 0) {
                    break;
                }
                off += n;
            }
        } catch (IOException e) {
            Log.w(TAG, "读取请求体失败", e);
            return null;
        }
        return off == 0 ? null : new String(buf, 0, off, StandardCharsets.UTF_8);
    }

    /* ------------------------------------------------------------------ */
    /* 静态资源（来自 assets）                                              */
    /* ------------------------------------------------------------------ */

    private Response serveStatic(String uri) {
        String path = uri.startsWith("/") ? uri.substring(1) : uri;
        if (path.isEmpty()) {
            path = "index.html";
        }

        // 中文文件名（images/skins/宫廷麻将-bg.png）浏览器发过来是 %E5%AE%AB… 这种，
        // assets 里存的是真中文，不解码就一律 404；没有 % 的路径原样不动，避免再多解一次
        if (path.indexOf('%') >= 0) {
            try {
                path = URLDecoder.decode(path.replace("+", "%2B"), StandardCharsets.UTF_8.name());
            } catch (Exception e) {
                Log.w(TAG, "静态资源路径解码失败: " + path, e);
            }
        }

        // 防目录穿越：解码之后再校验，%2e%2e / ..\ 这类编码变体也挡住
        if (path.contains("..") || path.indexOf('\\') >= 0 || path.startsWith("/")) {
            return NotFound();
        }

        try {
            InputStream in = context.getAssets().open(path);
            Response res = newChunkedResponse(Response.Status.OK, mimeOf(path), in);
            // 本地资源，允许缓存但每次都校验，避免改了前端还要清缓存
            res.addHeader("Cache-Control", "no-cache");
            return res;
        } catch (IOException e) {
            Log.w(TAG, "资源不存在: " + path);
            return NotFound();
        }
    }

    private Response NotFound() {
        Response res = newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "404 Not Found");
        // 404 也要明确禁止缓存。之前缺这两张花牌切图时，WebView 把那条 404 记住了，
        // 后来图补进包里，同一个 URL 还是先命中旧 404，牌面一直空着。
        res.addHeader("Cache-Control", "no-store");
        return res;
    }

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
            case "ogg":
            case "oga":
                // 语音包的录音：computer 三副嗓子都是 ogg，给错类型部分 WebView 会拒播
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
}
