package com.majiang.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.ActivityManager;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Base64;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.gson.Gson;
import com.majiang.app.security.RunLog;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import com.majiang.app.server.BtClient;
import com.majiang.app.server.BtRelay;
import com.majiang.app.server.DeviceIdentity;
import com.majiang.app.server.GameService;
import com.majiang.app.server.LanDiscovery;
import com.majiang.app.server.LocalServer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 唯一的 Activity：全屏承载 WebView。
 *
 * 启动顺序：先起本机 HTTP 服务 → 再让 WebView 加载 http://127.0.0.1:8888/index.html。
 * 服务启动是同步的（start() 返回时端口已经 bind 完），所以不会出现抢跑白屏。
 *
 * @author PC
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "MainActivity";
    /** 启动页底色，与 themes.xml 的 windowBackground 一致，切换时看不出接缝 */
    private static final int SPLASH_BG = 0xFF04121A;

    private WebView webView;
    /** BUG-116：返回键回调存一份，注册前先摘掉旧的（重建路径以后挪用也不会叠） */
    private OnBackPressedCallback backCallback;
    private LocalServer server;
    /**
     * 蓝牙权限请求码
     */
    private static final int REQ_BT_PERM = 2001;
    /**
     * 蓝牙房主桥（非空表示本机在开蓝牙房间）
     */
    private BtRelay btRelay;
    /**
     * 蓝牙加入者客户端（非空表示已连上房主）
     */
    private BtClient btClient;
    /** 返回键双击退出的标记 */
    private boolean exitConfirm;
    /** 上一次应用的页面缩放百分比，避免重复 setInitialScale 引起重排闪烁 */
    private int lastScalePercent = -1;
    /** 启动画面：WebView 首帧出来之后淡出移除 */
    private View splashView;
    /** BUG-104：错误页已经贴上去过了，别在同一个页面上反复贴（会遮住重试按钮） */
    private boolean loadErrorShown;
    /** 当前 WebView 内核版本；从应用市场更新完回来，版本一变就自动重载进游戏 */
    private String lastWebViewVersion;
    /** 选头像时系统图片库的回调：页面里的 <input type="file"> 靠它把选中的图片交回去 */
    private ValueCallback<Uri[]> filePathCallback;
    private static final int REQ_PICK_IMAGE = 1001;
    /** 扫一扫页面的请求码 */
    private static final int REQ_QR_SCAN = 2002;
    /** 相机权限的请求码 */
    private static final int REQ_QR_PERM = 2003;
    // 必须 static，防止 WebView GC 回收 bridge 对象导致 "non-injected object"
    private static NativeBridge nativeBridge;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // 打牌时别让屏幕自己黑掉
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 横屏高度本来就紧张，状态栏 + 导航栏会吃掉 60dp，先收起来
        applyImmersiveMode();

        // 首页一屏是几十个常驻动画，系统会把窗口一路抬到 90/120Hz 去合帧。
        // 实测这部机器 90fps 下每帧合整屏要 7ms，app 常年吃一个多核，机身发烫；
        // 钉在 60Hz 热量直接少三分之一，麻将这种慢速呼吸动效看不出差别。

        if (!startLocalServer()) {
            return;
        }
        createWebView();
        webView.loadUrl(server.baseUrl() + "/index.html");
        // 返回键走 OnBackPressedDispatcher：onBackPressed() 从 API 33 起废弃，
        // 而 dispatcher 的回调跟着 Activity 生命周期自动注销，不用自己管引用
        // BUG-116 复核：当前 addCallback 只在 onCreate 里出现这一次，重建 WebView 走
        // rebuildAfterRenderGone（不重跑 onCreate），所以「重建一次多注册一条」在 2.0.165 上不成立。
        // 这里仍然先摘旧引用再注册，免得以后有人把注册挪进 createWebView 时叠起来。
        if (backCallback != null) {
            backCallback.remove();
            backCallback = null;
        }
        backCallback = new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                handleBack();
            }
        };
        getOnBackPressedDispatcher().addCallback(this, backCallback);
        // 兜底：万一页面加载失败，启动画面也不能一直挂着
        webView.postDelayed(new Runnable() {
            @Override
            public void run() {
                hideSplash();
            }
        }, 5000);
    }

    /* ------------------------------------------------------------------ */
    /* 沉浸式全屏                                                          */
    /* ------------------------------------------------------------------ */

    /**
     * 隐藏状态栏和导航栏，把高度全部留给牌桌。
     *
     * 刻意不加 LAYOUT_FULLSCREEN / LAYOUT_HIDE_NAVIGATION：
     * 加了之后网页内容会延伸到刘海和挖孔下面，而前端没有做 safe-area 适配，
     * 牌桌最上一排会被挖孔挡住。只收系统栏、不改内容区边界，最稳妥。
     *
     * 也刻意不用 IMMERSIVE_STICKY：sticky 模式下用户一碰屏幕边缘，系统栏就会
     * 以半透明形式浮出来并吃掉这一次触摸事件，在网页里表现就是「按钮点了没反应」。
     * 去掉之后系统栏收起后保持收起，从边缘滑动才会唤出，不会干扰正常点击。
     */
    private void applyImmersiveMode() {
        // 让窗口铺到屏幕物理边界。
        // 只 hide 系统栏是不够的：decorFitsSystemWindows 默认开着，窗口会按「安全区」往里收；
        // 横屏时再叠加挖孔/圆角的避让，网页拿到的宽度就比屏幕窄一截——跑起来正好是
        // 左右各留一条竖直黑边（真机实测视口 828×392，而 1080×2400 屏按 2.75 该是 872.7×392.7）。
        // 关掉它，内容区直接等于屏幕，网页排版按整屏来算。
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // 挖孔（小米 13 是居中挖孔，横屏时落在左侧短边）不再把窗口顶出去：
            // SHORT_EDGES 允许内容延伸到短边切口区，宽度差出来的那一截就是它造成的。
            WindowManager.LayoutParams attrs = getWindow().getAttributes();
            attrs.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(attrs);
        }
        // 老写法 setSystemUiVisibility + SYSTEM_UI_FLAG_* 从 API 30 起废弃，
        // 换成 WindowInsetsController（核心库向下兼容到 minSdk 26，不用自己分版本）
        WindowInsetsControllerCompat controller =
                WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView());
        // BEHAVIOR_SHOW_BARS_BY_SWIPE：从边缘滑一下把系统栏叫出来，叫出来就留着，
        // 不是滑一下就自己缩回去那种（那正是会吃掉一次触摸的 sticky 行为）
        controller.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_BARS_BY_SWIPE);
        controller.hide(WindowInsetsCompat.Type.systemBars());
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            // 从后台切回来、或用户手动划出系统栏后，重新收起
            applyImmersiveMode();
            // onCreate 时拿到的屏幕尺寸可能还是竖屏，这里方向定了之后校准缩放
            if (webView != null) {
                applyPageScale(webView);
            }
        }
    }

    /* ------------------------------------------------------------------ */
    /* 选图回调                                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 系统图片库 / 文件选择器回来：把选中的一张（或多张）交回给页面里的 file input。
     * 用户取消时必须回 null，否则页面上的 file input 会一直「卡住」，下次点没反应。
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQ_QR_SCAN) {
            deliverScanResult(resultCode, data);
            return;
        }
        if (requestCode != REQ_PICK_IMAGE) {
            super.onActivityResult(requestCode, resultCode, data);
            return;
        }
        if (filePathCallback == null) {
            return;
        }
        Uri[] results = null;
        if (resultCode == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                int count = data.getClipData().getItemCount();
                results = new Uri[count];
                for (int index2 = 0; index2 < count; index2++) {
                    results[index2] = data.getClipData().getItemAt(index2).getUri();
                }
            } else if (data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
        }
        filePathCallback.onReceiveValue(results);
        filePathCallback = null;
    }

    /* ------------------------------------------------------------------ */
    /* 扫一扫（扫房主二维码进房）                                           */
    /* ------------------------------------------------------------------ */

    /**
     * 扫码页面回来：拿到码里的原文就回给页面；取消或失败回一句原因。
     * 页面侧的回调是 window.onQrScanned(json)，解析地址和房号、入座都在那边做。
     */
    private void deliverScanResult(int resultCode, Intent data) {
        String scannedText = null;
        if (resultCode == RESULT_OK && data != null) {
            scannedText = data.getStringExtra(QrScanActivity.EXTRA_TEXT);
        }
        if (scannedText != null && !scannedText.isEmpty()) {
            sendScanPayload("{\"ok\":true,\"text\":" + quoteJson(scannedText) + "}");
            return;
        }
        sendScanPayload("{\"ok\":false,\"msg\":\"没有扫到二维码\"}");
    }

    /**
     * 把扫码结果塞进页面回调。
     * <p>页面还没挂上回调（比如刚启动）就不做任何事，不要抛异常把扫码页面的
     * 返回值吞掉——下一次点按钮还会重新来一遍。
     */
    private void sendScanPayload(final String payload) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.onQrScanned && window.onQrScanned(" + payload + ")", null);
                }
            }
        });
    }

    /** 把任意文本包成 JSON 字符串字面量（引号、反斜杠、控制字符都要转义） */
    private static String quoteJson(String source) {
        StringBuilder builder = new StringBuilder();
        builder.append('"');
        for (int index = 0; index < source.length(); index++) {
            char current = source.charAt(index);
            switch (current) {
                case '"':
                    builder.append("\\\"");
                    break;
                case '\\':
                    builder.append("\\\\");
                    break;
                case '\n':
                    builder.append("\\n");
                    break;
                case '\r':
                    builder.append("\\r");
                    break;
                case '\t':
                    builder.append("\\t");
                    break;
                default:
                    if (current < 0x20) {
                        builder.append(String.format("\\u%04x", (int) current));
                    } else {
                        builder.append(current);
                    }
            }
        }
        builder.append('"');
        return builder.toString();
    }

    /** 打开扫一扫：先查相机权限，没有就先申请，授予后在权限回调里接着打开 */
    private void startQrScan() {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_QR_PERM);
            return;
        }
        launchQrScan();
    }

    /** 真正拉起扫一扫页面；相机打不开的情况由页面自己退出并把原因回给前端 */
    private void launchQrScan() {
        try {
            Intent intent = new Intent(this, QrScanActivity.class);
            startActivityForResult(intent, REQ_QR_SCAN);
        } catch (Throwable launchError) {
            Log.e(TAG, "拉起扫一扫失败", launchError);
            final String payload = "{\"ok\":false,\"msg\":\"扫码页面打不开\"}";
            sendScanPayload(payload);
        }
    }

    /**
     * 权限回来：相机授予了就接着打开扫一扫；拒了就回页面一句人话。
     * 其他权限（蓝牙那类）维持原来的行为，不在这里拦。
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_QR_PERM) {
            boolean granted = grantResults.length > 0
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            if (granted) {
                launchQrScan();
            } else {
                sendScanPayload("{\"ok\":false,\"msg\":\"没有相机权限，扫不了码\"}");
            }
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    /* ------------------------------------------------------------------ */
    /* 本地服务                                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 启动本机服务。
     *
     * 首选 8888，被占用时（比如上一次进程没完全退出）依次往后试，
     * 避免直接 EADDRINUSE 变成白屏。
     */
    private boolean startLocalServer() {
        GameService gameService = ((MajiangApp) getApplication()).gameService();
        IOException lastError = null;
        for (int port = LocalServer.DEFAULT_PORT; port < LocalServer.DEFAULT_PORT + 10; port++) {
            LocalServer candidate = new LocalServer(this, gameService, port);
            try {
                candidate.startServer();
                // BUG-105：切回 localhost 三次都没起来时，这台后端已经不能用了，换一台新的
                candidate.setOnServerBroken(new Runnable() {
                    @Override
                    public void run() {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                restartLocalServer();
                            }
                        });
                    }
                });
                server = candidate;
                return true;
            } catch (IOException iOException) {
                lastError = iOException;
                Log.w(TAG, "端口 " + port + " 启动失败，尝试下一个", iOException);
                try {
                    candidate.stop();
                } catch (Exception ignored) {
                    // 半启动的实例也要关掉，否则会残留 socket
                }
            }
        }
        String msg = lastError == null ? "未知错误" : lastError.getMessage();
        Log.e(TAG, "本地服务启动失败", lastError);
        Toast.makeText(this, "本地服务启动失败：" + msg, Toast.LENGTH_LONG).show();
        server = null;
        return false;
    }

    /**
     * BUG-105：本机 HTTP 后端已经确定起不来了（切回 localhost 三次都失败）。
     * <p>
     * 这时候 WebView 里所有 /api 都是连不上，界面表现为「什么按钮都没反应」。
     * 与其留一个静默死掉的后端，不如整台换掉：停掉旧的、起一台新实例、把页面重新载进首页。
     * 房间数据在 GameService 里（Application 级），换实例不会丢。
     */
    private void restartLocalServer() {
        Toast.makeText(this, "本机服务断了，正在重启", Toast.LENGTH_LONG).show();
        try {
            if (server != null) {
                server.stop();
            }
        } catch (Exception ignored) {
            // 已经死掉了，停不下来也不影响新建
        }
        server = null;
        if (startLocalServer() && webView != null) {
            webView.loadUrl(server.baseUrl() + "/index.html");
        }
    }
    /* ------------------------------------------------------------------ */
    /* WebView                                                             */
    /* ------------------------------------------------------------------ */

    /**
     * 创建承载整个前端的 WebView，并把 JS 桥、下载、权限这些一次性接好。
     * <p>只在这里 new 一次，改配置统一改这个方法的链式调用，别在别处再建第二个 WebView。
     */
    @SuppressLint("SetJavaScriptEnabled")
    private void createWebView() {
        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0D5C36"));
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        // 去掉滚动到边缘时的水波纹，牌桌是固定布局，不需要过度滚动
        webView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);

        // 启动画面盖在 WebView 上面：首帧绘制出来之前，窗口背景会先露出来。
        // 以前露的是一整块纯绿，看着像卡死在绿屏上；现在换成深色底 + 名字，
        // 页面加载完再淡出，观感上就是一次正常的启动。
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(SPLASH_BG);
        root.addView(webView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(buildSplash(), new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);

        WebSettings websettings = webView.getSettings();
        websettings.setJavaScriptEnabled(true);
        // localStorage：设置项、昵称、主题都靠它持久化
        websettings.setDomStorageEnabled(true);
        // 页面全部走 http://127.0.0.1，不需要文件系统浏览；但选头像要能从系统图片库里取一张，
        // 图片库给的是 content:// 地址，所以 content 访问得开着（只在这条链路上用到）
        websettings.setAllowFileAccess(false);
        websettings.setAllowContentAccess(true);
        websettings.setJavaScriptCanOpenWindowsAutomatically(false);
        websettings.setSupportMultipleWindows(false);
        websettings.setUseWideViewPort(true);
        // 关掉 overview：它会把页面又缩回整屏宽度，从而顶掉下面算好的 setInitialScale
        websettings.setLoadWithOverviewMode(false);
        websettings.setSupportZoom(false);
        websettings.setBuiltInZoomControls(false);
        websettings.setDisplayZoomControls(false);
        websettings.setMediaPlaybackRequiresUserGesture(false);
        // 固定文字缩放：系统字体调大时不破坏牌桌布局
        websettings.setTextZoom(100);
        // 缓存策略：本地资源，每次校验，改了前端不用清数据
        websettings.setCacheMode(WebSettings.LOAD_DEFAULT);
        // minSdk 26，不用再判版本
        websettings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        // ---- 渲染性能（老内核如 A35 Chrome 76 需要显式提示） ----
        // 提升渲染优先级：WebView 在主线程上渲染动画时能抢更多 CPU
        websettings.setRenderPriority(WebSettings.RenderPriority.HIGH);
        // 平滑过渡：CSS transition/animation 在老内核上走更优的合成路径
        websettings.setEnableSmoothTransition(true);
        applyPageScale(webView);
        // 内核太旧时页面只剩一块说明 + 一个按钮，按钮通过这个桥把应用市场直接叫起来
        webView.addJavascriptInterface(nativeBridge = new NativeBridge(), "MajiangNative");
        lastWebViewVersion = currentWebViewVersion();

        // 页面里抛的 JS 异常默认只留在 WebView 内部，logcat 里什么都看不到。
        // 打出来（tag=WVConsole）才能在用户说「点了没反应」时直接看到是哪一行炸的。
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onConsoleMessage(ConsoleMessage msg) {
                String where = msg.sourceId() == null ? "" : msg.sourceId() + ":" + msg.lineNumber();
                Log.i("WVConsole", where + " " + msg.message());
                return true;
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                // 页面里点「相册」会走到这里：拉起系统图片库，选完在 onActivityResult 交回给页面。
                // 不实现这个方法的话，<input type="file"> 点了什么都不会发生。
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                try {
                    startActivityForResult(intent, REQ_PICK_IMAGE);
                    return true;
                } catch (Exception exception) {
                    Log.w(TAG, "打不开系统图片库", exception);
                    filePathCallback = null;
                    callback.onReceiveValue(null);
                    Toast.makeText(MainActivity.this, "打不开图片库", Toast.LENGTH_SHORT).show();
                    return false;
                }
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // 只允许留在本机服务里，任何外跳都拦掉。
                // 注意：完整 URL 是 http://127.0.0.1:8888/xxx，直接和 "127.0.0.1" 比前缀
                // 永远不成立，会把连首次加载在内的所有导航都拦掉，必须用 server.baseUrl()。
                String url = request.getUrl().toString();
                String base = server == null ? null : server.baseUrl();
                if (base != null && url.startsWith(base)) {
                    return false;
                }
                Log.w(TAG, "拦截外部跳转: " + url);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                Log.i(TAG, "页面加载完成: " + url);
                loadErrorShown = false;
                hideSplash();
            }

            /**
             * 资源加载失败兜底：某些低版本 WebView 加载 assets 时会悄悄 404，
             * 加上这个能在 logcat 里看到是哪个资源炸了，方便排查白屏
             */
            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request != null && request.isForMainFrame()) {
                    Log.e(TAG, "主框架加载失败: " + request.getUrl()
                            + " err=" + (error == null ? "?" : error.getErrorCode())
                            + " msg=" + (error == null ? "" : error.getDescription()));
                    // BUG-104：只打日志会留一片深绿，这里换成能重试的错误页
                    showLoadErrorPage(view, error);
                } else if (error != null && error.getErrorCode() < 0) {
                    // 资源级错误（网络中断、DNS 失败等），打个警告方便定位
                    Log.w(TAG, "资源加载失败: "
                            + (request == null ? "?" : request.getUrl())
                            + " err=" + error.getErrorCode());
                }
            }

            /**
             * BUG-103：渲染进程崩溃或被系统回收时，Android 8.0+ 默认连宿主进程一起杀掉
             * ——用户看到的就是直接闪退 / 白屏。返回 true 表示「我自己处理」，
             * 这里把旧 WebView 销毁、重建一个并回首页；本机 HTTP 服务不动，
             * 房间和这一局的数据都还在（前端会话恢复见 BUG-106，两条一起才算闭环）。
             */
            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                Log.e(TAG, "渲染进程没了 crash=" + (detail != null && detail.didCrash()));
                rebuildAfterRenderGone(detail != null && detail.didCrash());
                return true;
            }
        });
    }

    /**
     * BUG-103：渲染进程没了以后重建 WebView。
     * <p>
     * 旧的渲染进程已经死了，那个 WebView 实例不能再碰——先把引用摘掉，再 setContentView
     * 换上新的一棵（{@link #createWebView()} 自己会重新 setContentView），最后销毁旧的。
     * 顺序不能反：先 destroy 再建，旧视图还会在屏幕上挂一拍，看起来就是「白屏一下」。
     *
     * @param didCrash 渲染进程是崩溃（true）还是被系统回收（false），只用于日志
     */
    private void rebuildAfterRenderGone(boolean didCrash) {
        WebView old = webView;
        webView = null;
        try {
            createWebView();
        } catch (Exception exception) {
            Log.e(TAG, "重建 WebView 失败", exception);
        }
        if (old != null) {
            try {
                old.destroy();
            } catch (Exception ignored) {
                // 渲染进程已经没了，destroy 时偶尔会抛，这里不影响重建
            }
        }
        if (webView != null && server != null) {
            webView.loadUrl(server.baseUrl() + "/index.html");
            Toast.makeText(this, didCrash ? "页面崩了，已经重新加载" : "页面被系统回收，已经重新加载",
                    Toast.LENGTH_LONG).show();
        }
    }

    /**
     * BUG-104：主框架加载失败不能只留一片深绿。
     * <p>
     * 以前这里只打一行 logcat，启动画面 5 秒后被兜底收掉，露出来就是创建 WebView 时的深绿底，
     * 用户既不知道出了什么事，也没有重试入口，只能杀进程。现在换成一张本地错误页：
     * 一句人话 + 服务地址 + 「重试」按钮（重新请求 index.html，不走 history，不怕循环）。
     */
    private void showLoadErrorPage(WebView view, WebResourceError error) {
        if (loadErrorShown || view == null) {
            return;
        }
        loadErrorShown = true;
        String base = server == null ? "" : server.baseUrl();
        String detail = error == null ? "未知错误"
                : (error.getDescription() + "（" + error.getErrorCode() + "）");
        // BUG-115：先换 & 再换 <，顺序反了会把第一遍插进去的 &lt; 再转义成 &amp;lt;。
        detail = detail.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&#39;");
        String html = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>html,body{margin:0;height:100%;background:#04121A;color:#E8DCC0;"
                + "font-family:sans-serif;-webkit-user-select:none}"
                + "body{display:flex;align-items:center;justify-content:center}"
                + ".box{text-align:center;padding:0 32px;max-width:560px}"
                + "h1{font-size:20px;margin:0 0 14px;color:#E3C37B}"
                + "p{font-size:14px;line-height:1.8;opacity:.78;margin:0 0 10px}"
                + ".tiny{font-size:11px;opacity:.42;margin-bottom:22px}"
                + "button{font-size:16px;padding:12px 40px;border-radius:999px;border:0;"
                + "background:#E8C87A;color:#2A1B06;font-weight:700}</style></head><body>"
                + "<div class='box'><h1>页面没加载出来</h1>"
                + "<p>本机服务还在跑，多半是页面文件没读上来。<br>点下面重试一次，不用重装。</p>"
                + "<p class='tiny'>" + detail + (base.isEmpty() ? "" : " · " + base) + "</p>"
                + (base.isEmpty()
                ? "<button onclick='location.reload()'>重试</button>"
                : "<button onclick=\"location.href='" + base + "/index.html'\">重试</button>")
                + "</div></body></html>";
        view.loadDataWithBaseURL(base.isEmpty() ? null : base, html, "text/html", "utf-8", null);
        hideSplash();
    }
    /* ------------------------------------------------------------------ */
    /* 旧内核：不写升级教程，直接把用户带到应用市场                        */
    /* ------------------------------------------------------------------ */

    /**
     * Android 12+ 的蓝牙权限是运行时权限，第一次用蓝牙时要先问用户。
     *
     * @return 已经有权限返回 true；刚发起申请返回 false（前端提示用户授权后再点一次）
     */
    private boolean ensureBtPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true;
        }
        if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
            return true;
        }
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                requestPermissions(new String[]{
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN
                }, REQ_BT_PERM);
            }
        });
        return false;
    }

    /** 页面里那块提示上的按钮走这里；JS 回调在子线程，必须回主线程再启动 Activity */
    private class NativeBridge {
        private final Gson gson = new Gson();

        /**
         * 设备档位：high / mid / low。前端拿它决定省电模式默认开不开。
         * 拿不到（老版本壳子、非安卓宿主）时前端按 mid 处理，不会因为少一个方法与报错。
         */
        @JavascriptInterface
        public String getDeviceTier() {
            return deviceTier();
        }

        @JavascriptInterface
        public void openWebViewUpdate() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.openWebViewUpdate();
                }
            });
        }

        /**
         * 扫一扫：用相机扫房主出示的二维码进房。
         * 这里同步回一个「已受理」，真结果从 window.onQrScanned(json) 异步回来。
         */
        @JavascriptInterface
        public String scanQr() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    MainActivity.this.startQrScan();
                }
            });
            return "{\"ok\":true}";
        }

        /**
         * 单机开局调用：起本机 WebSocket + 状态推送巡检。
         * 返回 {ok, wsPort}；失败 {ok:false}，前端继续走轮询。
         */
        @JavascriptInterface
        public String startSoloPush() {
            try {
                if (server == null) {
                    return "{\"ok\":false,\"msg\":\"本地服务未启动\"}";
                }
                int wsPort = server.startSoloPush();
                if (wsPort <= 0) {
                    return "{\"ok\":false,\"msg\":\"WS 启动失败\"}";
                }
                return "{\"ok\":true,\"wsPort\":" + wsPort + "}";
            } catch (Throwable throwable) {
                Log.e(TAG, "startSoloPush 异常", throwable);
                return "{\"ok\":false,\"msg\":\"" + throwable.getClass().getSimpleName() + "\"}";
            }
        }

        // === 局域网联机桥接方法 ===

        /**
         * 房主调用：切换到 LAN 模式，启动 0.0.0.0 HTTP + WebSocket + UDP 广播。
         * 返回 {ok, ip, port, wsPort} 或 {ok:false, msg}。
         */
        @JavascriptInterface
        public String startLan(String roomId) {
            try {
                if (server == null) {
                    Log.e(TAG, "startLan: server 为 null");
                    return "{\"ok\":false,\"msg\":\"本地服务未启动\"}";
                }
                Log.i(TAG, "startLan 开始: roomId=" + roomId);
                server.startLan(roomId == null ? "" : roomId);
                String ip = LanDiscovery.getLanIp();
                if (ip == null) ip = "0.0.0.0";
                int wsPort = LocalServer.WS_PORT;
                if (server.isLanMode() && server.wsServer() != null) {
                    wsPort = server.wsServer().actualPort();
                }
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("ok", true);
                resp.put("ip", ip);
                resp.put("port", server.port());
                resp.put("wsPort", wsPort);
                String json = gson.toJson(resp);
                Log.i(TAG, "startLan 成功: " + json);
                return json;
            } catch (IOException iOException) {
                Log.e(TAG, "startLan 失败(IOException)", iOException);
                return "{\"ok\":false,\"msg\":\"启动 LAN 失败: " + iOException.getMessage() + "\"}";
            } catch (Throwable throwable) {
                Log.e(TAG, "startLan 异常", throwable);
                return "{\"ok\":false,\"msg\":\"startLan异常: " + throwable.getClass().getSimpleName() + ": " + throwable.getMessage() + "\"}";
            }
        }

        /**
         * 离开联机房间时唯一要调的一条：只收 8888 / WS / UDP 广播，App 进程留着。
         *
         * <p>2026-12-10 爸爸口径（S-01 选 C）：不管是自己点「离开」，还是房间被解散、被踢、
         * 断线判定房没了，都走这里 —— 停完服务回首页，想再开一桌直接点首页的按钮。
         * 以前房主自己点离开会把整个 App 结束掉，重开一桌还得重开 App。
         */
        @JavascriptInterface
        public String stopLanQuiet() {
            // 日志里统一记一条，排查「回家后 8888 还开着」时好对上
            RunLog.info("APP", "op=lan-stop quiet=1");
            try {
                if (server != null) {
                    server.stopLan();
                }
            } catch (Throwable throwable) {
                Log.e(TAG, "stopLanQuiet 异常", throwable);
                return "{\"ok\":false,\"msg\":\"stopLanQuiet异常: " + throwable.getMessage() + "\"}";
            }
            return "{\"ok\":true}";
        }

        /**
         * 加入者调用：扫描附近的房间。
         * @param ms 扫描时长（毫秒），建议 3000~5000
         * @return JSON 数组，每项 {ip, wsPort, roomId}
         */
        @JavascriptInterface
        public String scanLan(String ms) {
            try {
                int scanMs = 4000;
                if (ms != null) {
                    try { scanMs = Integer.parseInt(ms); } catch (Exception ignored) {}
                }
                List<LanDiscovery.RoomInfo> rooms =
                        LanDiscovery.scan(scanMs);
                List<Map<String, Object>> out = new ArrayList<>();
                for (LanDiscovery.RoomInfo roominfo : rooms) {
                    Map<String, Object> currentMap = new LinkedHashMap<>();
                    currentMap.put("ip", roominfo.ip);
                    currentMap.put("port", roominfo.httpPort);
                    currentMap.put("wsPort", roominfo.wsPort);
                    currentMap.put("roomId", roominfo.roomId);
                    out.add(currentMap);
                }
                return gson.toJson(out);
            } catch (Throwable throwable) {
                Log.e(TAG, "scanLan 异常", throwable);
                return "[]";
            }
        }

        /** 获取本机 WiFi IP，LAN 模式下房主/加入者都能用 */
        @JavascriptInterface
        public String getLocalIp() {
            String ip = LanDiscovery.getLanIp();
            return ip == null ? "127.0.0.1" : ip;
        }

        /**
         * 本机设备 token：IP + 时间戳生成，落盘 device-id.json，终身不变。
         *
         * @return JSON 字符串 {deviceToken, ip, createdAt}
         */
        @JavascriptInterface
        public String getDeviceToken() {
            try {
                return gson.toJson(DeviceIdentity.get(getApplicationContext()).toMap());
            } catch (Throwable throwable) {
                Log.e(TAG, "getDeviceToken 失败", throwable);
                return "{\"deviceToken\":\"\"}";
            }
        }

        // === 蓝牙一对一联机 ===

        /**
         * 列出系统里已配对的蓝牙设备，给加入者挑一台连。
         *
         * @return {ok:true, devices:[{name,address}]}；没权限 / 蓝牙没开时带 needPermission / needEnable
         */
        @SuppressLint("MissingPermission")
        @JavascriptInterface
        public String btList() {
            try {
                if (!ensureBtPermission()) {
                    return "{\"ok\":false,\"needPermission\":true,\"msg\":\"请允许蓝牙权限后重试\"}";
                }
                BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                BluetoothAdapter ba = bm == null ? null : bm.getAdapter();
                if (ba == null) {
                    return "{\"ok\":false,\"msg\":\"这台手机没有蓝牙\"}";
                }
                if (!ba.isEnabled()) {
                    return "{\"ok\":false,\"needEnable\":true,\"msg\":\"请先打开蓝牙\"}";
                }
                List<Map<String, Object>> list = new ArrayList<>();
                for (BluetoothDevice bluetoothdevice : ba.getBondedDevices()) {
                    Map<String, Object> map = new LinkedHashMap<>();
                    map.put("name", bluetoothdevice.getName() == null ? "未知设备" : bluetoothdevice.getName());
                    map.put("address", bluetoothdevice.getAddress());
                    list.add(map);
                }
                Map<String, Object> resp = new LinkedHashMap<>();
                resp.put("ok", true);
                resp.put("devices", list);
                return gson.toJson(resp);
            } catch (Throwable throwable) {
                Log.e(TAG, "btList 异常", throwable);
                return "{\"ok\":false,\"msg\":\"读取蓝牙列表失败\"}";
            }
        }

        /**
         * 房主调用：在当前房间上开蓝牙服务，等朋友连过来。
         *
         * @param roomId 刚创建的房间号；加入者连上后会自动拿到它
         */
        @JavascriptInterface
        public String btHostStart(String roomId) {
            try {
                if (!ensureBtPermission()) {
                    return "{\"ok\":false,\"needPermission\":true,\"msg\":\"请允许蓝牙权限后重试\"}";
                }
                if (server == null) {
                    return "{\"ok\":false,\"msg\":\"本地服务未启动\"}";
                }
                if (btRelay == null) {
                    btRelay = new BtRelay(getApplicationContext(),
                            server.gameService(), server.apiRouter());
                }
                btRelay.setHostRoomId(roomId == null ? "" : roomId);
                boolean ok = btRelay.start();
                server.setBtRelay(btRelay);
                Log.i(TAG, "btHostStart room=" + roomId + " ok=" + ok);
                return ok ? "{\"ok\":true}" : "{\"ok\":false,\"msg\":\"蓝牙启动失败，请确认蓝牙已打开\"}";
            } catch (Throwable throwable) {
                Log.e(TAG, "btHostStart 异常", throwable);
                return "{\"ok\":false,\"msg\":\"蓝牙启动异常：" + throwable.getClass().getSimpleName() + "\"}";
            }
        }

        /**
         * 房主：关掉蓝牙服务
         */
        @JavascriptInterface
        public String btHostStop() {
            try {
                if (btRelay != null) {
                    btRelay.stop();
                    btRelay = null;
                }
                if (server != null) {
                    server.setBtRelay(null);
                }
                return "{\"ok\":true}";
            } catch (Throwable throwable) {
                return "{\"ok\":false,\"msg\":\"关闭蓝牙失败\"}";
            }
        }

        /**
         * 加入者：连房主的蓝牙。
         *
         * <p>必须在后台线程调用（JS 桥本来就是后台线程）：RFCOMM 建链要几百毫秒到几秒，
         * 放到主线程会卡界面。
         *
         * @param address 房主蓝牙 MAC
         */
        @SuppressLint("MissingPermission")
        @JavascriptInterface
        public String btConnect(String address) {
            try {
                if (!ensureBtPermission()) {
                    return "{\"ok\":false,\"needPermission\":true,\"msg\":\"请允许蓝牙权限后重试\"}";
                }
                if (server == null) {
                    return "{\"ok\":false,\"msg\":\"本地服务未启动\"}";
                }
                BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
                BluetoothAdapter ba = bm == null ? null : bm.getAdapter();
                if (ba == null) {
                    return "{\"ok\":false,\"msg\":\"这台手机没有蓝牙\"}";
                }
                if (!ba.isEnabled()) {
                    return "{\"ok\":false,\"needEnable\":true,\"msg\":\"请先打开蓝牙\"}";
                }
                if (btClient != null) {
                    btClient.close();
                    btClient = null;
                }
                final BtClient client =
                        new BtClient(new BtClient.Listener() {
                            @Override
                            public void onBroadcast(final String json) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (webView != null) {
                                            webView.evaluateJavascript(
                                                    "window.__btEvent && window.__btEvent(" + gson.toJson(json) + ")", null);
                                        }
                                    }
                                });
                            }

                            @Override
                            public void onDisconnect(final String reason) {
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (webView != null) {
                                            webView.evaluateJavascript(
                                                    "window.__btDisconnected && window.__btDisconnected("
                                                            + gson.toJson(reason) + ")", null);
                                        }
                                    }
                                });
                            }
                        });
                BluetoothDevice dev = ba.getRemoteDevice(address);
                boolean ok = client.connect(getApplicationContext(), dev);
                if (ok) {
                    btClient = client;
                    server.setBtClient(client);
                    Log.i(TAG, "btConnect 成功: " + address);
                    return "{\"ok\":true}";
                }
                Log.w(TAG, "btConnect 失败: " + address);
                return "{\"ok\":false,\"msg\":\"连不上对方，请确认两台手机已配对、房主已点「蓝牙开房」\"}";
            } catch (Throwable throwable) {
                Log.e(TAG, "btConnect 异常", throwable);
                return "{\"ok\":false,\"msg\":\"蓝牙连接异常\"}";
            }
        }

        /**
         * 加入者：问房主当前开的是哪个房间
         */
        @JavascriptInterface
        public String btInfo() {
            try {
                if (btClient == null || !btClient.isConnected()) {
                    return "{\"ok\":false,\"msg\":\"还没有连上房主\"}";
                }
                String info = btClient.info();
                return "{\"ok\":true,\"info\":" + info + "}";
            } catch (Throwable throwable) {
                Log.w(TAG, "btInfo 失败: " + throwable.getMessage());
                return "{\"ok\":false,\"msg\":\"读取房间信息失败\"}";
            }
        }

        /**
         * 加入者：告诉房主「我坐哪个房间哪个座位」，断开时房主才能把座位标记掉线
         */
        @JavascriptInterface
        public String btBind(String roomId, String token) {
            try {
                if (btClient == null || !btClient.isConnected()) {
                    return "{\"ok\":false,\"msg\":\"还没有连上房主\"}";
                }
                boolean ok = btClient.bind(roomId, token);
                return ok ? "{\"ok\":true}" : "{\"ok\":false,\"msg\":\"绑定座位失败\"}";
            } catch (Throwable throwable) {
                return "{\"ok\":false,\"msg\":\"绑定座位失败\"}";
            }
        }

        /**
         * 加入者：断开房主
         */
        @JavascriptInterface
        public String btDisconnect() {
            try {
                if (btClient != null) {
                    btClient.close();
                    btClient = null;
                }
                if (server != null) {
                    server.setBtClient(null);
                }
                return "{\"ok\":true}";
            } catch (Throwable throwable) {
                return "{\"ok\":false,\"msg\":\"断开失败\"}";
            }
        }

        /**
         * 退出房间时统一收尾：房主关服务、加入者断连接
         */
        @JavascriptInterface
        public String btStopAll() {
            btHostStop();
            btDisconnect();
            return "{\"ok\":true}";
        }

        // === 战绩分享图 ===

        /**
         * 存到相册。
         *
         * <p>Android 10 起走 MediaStore，不需要任何存储权限；再往下（7~9）
         * 只能写应用自己的图片目录，玩家得用文件管理器找。
         *
         * @param dataUrl  形如 data:image/png;base64,xxx
         * @param fileName 文件名，不带路径
         * @return {ok:true,path:"..."} 或 {ok:false,msg:"..."}
         */
        @JavascriptInterface
        public String saveImage(String dataUrl, String fileName) {
            byte[] bytes = decodeImage(dataUrl);
            if (bytes == null) {
                return "{\"ok\":false,\"msg\":\"图片数据无效\"}";
            }
            String name = cleanImageName(fileName);
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                    cv.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                    cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/青岛麻将");
                    Uri uri = getContentResolver().insert(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                    if (uri == null) {
                        return "{\"ok\":false,\"msg\":\"相册写入失败\"}";
                    }
                    OutputStream out = getContentResolver().openOutputStream(uri);
                    if (out == null) {
                        return "{\"ok\":false,\"msg\":\"相册写入失败\"}";
                    }
                    try {
                        out.write(bytes);
                        out.flush();
                    } finally {
                        out.close();
                    }
                    return "{\"ok\":true,\"path\":\"相册/青岛麻将/" + name + "\"}";
                }
                File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
                if (dir == null) {
                    dir = new File(getFilesDir(), "pictures");
                }
                if (!dir.exists() && !dir.mkdirs()) {
                    return "{\"ok\":false,\"msg\":\"目录创建失败\"}";
                }
                File file = new File(dir, name);
                FileOutputStream fos = new FileOutputStream(file);
                try {
                    fos.write(bytes);
                    fos.flush();
                } finally {
                    fos.close();
                }
                return "{\"ok\":true,\"path\":\"" + file.getAbsolutePath() + "\"}";
            } catch (Throwable throwable) {
                Log.e(TAG, "saveImage 失败", throwable);
                return "{\"ok\":false,\"msg\":\"保存失败：" + throwable.getClass().getSimpleName() + "\"}";
            }
        }

        /**
         * 调系统分享面板把图发出去：先落到 cache/share，再由 FileProvider 给个临时可读的 uri。
         */
        @JavascriptInterface
        public String shareImage(String dataUrl, String fileName) {
            byte[] bytes = decodeImage(dataUrl);
            if (bytes == null) {
                return "{\"ok\":false,\"msg\":\"图片数据无效\"}";
            }
            try {
                File dir = new File(getCacheDir(), "share");
                if (!dir.exists() && !dir.mkdirs()) {
                    return "{\"ok\":false,\"msg\":\"临时目录创建失败\"}";
                }
                final File file = new File(dir, cleanImageName(fileName));
                FileOutputStream fos = new FileOutputStream(file);
                try {
                    fos.write(bytes);
                    fos.flush();
                } finally {
                    fos.close();
                }
                final Uri uri = androidx.core.content.FileProvider.getUriForFile(
                        MainActivity.this, getPackageName() + ".fileprovider", file);
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        Intent it = new Intent(Intent.ACTION_SEND);
                        it.setType("image/png");
                        it.putExtra(Intent.EXTRA_STREAM, uri);
                        it.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        try {
                            startActivity(Intent.createChooser(it, "分享战绩"));
                        } catch (Throwable throwable) {
                            Log.w(TAG, "分享面板打不开: " + throwable.getMessage());
                        }
                    }
                });
                return "{\"ok\":true}";
            } catch (Throwable throwable) {
                Log.e(TAG, "shareImage 失败", throwable);
                return "{\"ok\":false,\"msg\":\"分享失败\"}";
            }
        }

        /**
         * data:image/png;base64,xxx -> 字节；不是这种格式就返回 null
         */
        private byte[] decodeImage(String dataUrl) {
            if (dataUrl == null) {
                return null;
            }
            int comma = dataUrl.indexOf(',');
            if (comma < 0) {
                return null;
            }
            try {
                return Base64.decode(dataUrl.substring(comma + 1), Base64.DEFAULT);
            } catch (Throwable throwable) {
                Log.w(TAG, "图片 base64 解析失败: " + throwable.getMessage());
                return null;
            }
        }

        /**
         * 文件名清洗：只留字母数字和点，避免拿玩家输入去拼路径
         */
        private String cleanImageName(String raw) {
            String name = raw == null ? "" : raw.replaceAll("[^A-Za-z0-9._-]", "");
            if (name.length() == 0) {
                name = "majiang-" + System.currentTimeMillis() + ".png";
            }
            return name.length() > 64 ? name.substring(name.length() - 64) : name;
        }
    }

    /** 当前系统 WebView 的包信息；API 26 起有官方接口，24/25 只能按常见包名查 */
    private PackageInfo currentWebViewPackage() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return WebView.getCurrentWebViewPackage();
        }
        String[] names = {
                "com.google.android.webview",
                "com.android.webview",
                "com.huawei.webview",
                "com.huawei.browser"
        };
        for (String name : names) {
            try {
                return getPackageManager().getPackageInfo(name, 0);
            } catch (PackageManager.NameNotFoundException ignored) {
                // 换下一个
            }
        }
        return null;
    }

    /**
     * 读系统 WebView 内核版本号。
     *
     * @return 版本号字符串，读不到时返回「未知」
     */
    private String currentWebViewVersion() {
        PackageInfo info = currentWebViewPackage();
        return info == null ? null : info.versionName;
    }

    /**
     * 打开应用市场里 WebView 的详情页。
     *
     * 各厂商商店认的 scheme 不一样：先用 Android 通用的 market://，
     * 再试华为、小米自己的，最后落到网页商店；全失败才留一句提示。
     */
    private void openWebViewUpdate() {
        PackageInfo info = currentWebViewPackage();
        String id = info == null ? "com.google.android.webview" : info.packageName;
        String[] uris = {
                "market://details?id=" + id,
                "appmarket://details?id=" + id,
                "mimarket://details?id=" + id,
                "https://play.google.com/store/apps/details?id=" + id
        };
        for (String uri : uris) {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(intent);
                return;
            } catch (Exception ignored) {
                // 这台机器不认这个 scheme，换下一个
            }
        }
        Toast.makeText(this, "请打开手机自带的应用市场，搜索 Android System WebView 后更新", Toast.LENGTH_LONG).show();
    }

    /**
     * 把页面整体缩放到一屏放得下整张牌桌。
     *
     * 手机横屏视口只有 360~430dp 高，而牌桌在紧凑布局下仍需约 580px 高，
     * 不缩就会把手牌和操作按钮挤出屏幕。
     *
     * 缩放必须交给 WebView 内核（setInitialScale），不能用 CSS zoom：
     * zoom 会让命中测试和实际绘制位置错位，按钮看得见却点不动，
     * 用户反馈的「按钮是暗的、点了没反应」正是这个表现。
     * 内核缩放只改变显示比例，CSS 坐标系与 getBoundingClientRect 都不受影响，
     * 飞牌动画不需要任何补偿。
     */
    private void applyPageScale(WebView view) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float heightDp = dm.heightPixels / dm.density;
        // 紧凑布局下牌桌需要的最小高度（CSS px），与 responsive.css 的断点对应
        final float need = 580f;
        int percent = Math.round(heightDp * 100f / need);
        if (percent > 100) {
            percent = 100;
        }
        if (percent < 50) {
            percent = 50;
        }
        if (percent == lastScalePercent) {
            return;
        }
        lastScalePercent = percent;
        // setInitialScale 定义在 WebView 上，不在 WebSettings 上
        view.setInitialScale(percent);
        // 排查「页面没铺满、左右留黑边」要看这三个数：物理宽高、密度、最后算出来的缩放。
        // adb logcat -s MajiangActivity 就有，不用连 CDP 去读 window.innerWidth。
        Log.i(TAG, "屏幕 " + dm.widthPixels + "x" + dm.heightPixels + " dpr=" + dm.density
                + "（视口高 " + heightDp + "dp），页面缩放 " + percent + "%");
    }

    /* ------------------------------------------------------------------ */
    /* 设备档位                                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 给前端一个「这机器扛不扛得住满血动效」的判断，省电模式拿它当默认值。
     * <p>
     * 只认客观能拿到、又不随系统版本漂移的三项：可用物理内存、CPU 核心数、系统大版本。
     * 低端机（4GB 及以下、6~8 核、Android 9 及以下）默认开省电模式，
     * 高配机（8GB+、8 核、Android 13+，像小米 13 这种）默认正常模式，
     * 卡在中间的给 mid，前端按正常模式处理、但玩家自己一拨就能开省电。
     * <p>
     * 刻意不用 SoC 型号匹配：各家命名乱七八糟，一个型号列表隔年就过期，
     * 而且 {@code Build.SOC_MODEL} 要到 API 31 才有，老机器上永远拿不到。
     *
     * @return high / mid / low
     */
    private String deviceTier() {
        long totalMem = 0;
        ActivityManager manager = (ActivityManager) getSystemService(Context.ACTIVITY_SERVICE);
        if (manager != null) {
            ActivityManager.MemoryInfo info = new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            totalMem = info.totalMem;
        }
        long ramGb = totalMem / (1024L * 1024L * 1024L);
        int cores = Runtime.getRuntime().availableProcessors();
        int sdk = Build.VERSION.SDK_INT;
        if (ramGb >= 8 && cores >= 8 && sdk >= Build.VERSION_CODES.TIRAMISU) {
            return "high";
        }
        if (ramGb <= 4 || cores <= 6 || sdk <= Build.VERSION_CODES.P) {
            return "low";
        }
        return "mid";
    }

    /* ------------------------------------------------------------------ */
    /* 启动画面                                                            */
    /* ------------------------------------------------------------------ */

    /** 深色底 + 牌名 + 一行提示，和窗口背景同色，所以不会有白闪或绿闪 */
    private View buildSplash() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackgroundColor(SPLASH_BG);

        TextView title = new TextView(this);
        title.setText("青岛麻将");
        title.setTextColor(0xFFE3C37B);
        title.setTextSize(30);
        title.setLetterSpacing(0.3f);
        title.setGravity(Gravity.CENTER);
        box.addView(title);

        TextView hint = new TextView(this);
        hint.setText("正在启动…");
        hint.setTextColor(0xFF7E9A8C);
        hint.setTextSize(13);
        hint.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = Math.round(12 * getResources().getDisplayMetrics().density);
        box.addView(hint, lp);

        splashView = box;
        return box;
    }

    /** 页面首帧已出，淡出并摘掉启动画面；重复调用无副作用 */
    private void hideSplash() {
        final View view = splashView;
        if (view == null) {
            return;
        }
        splashView = null;
        view.animate().alpha(0f).setDuration(280).withEndAction(new Runnable() {
            @Override
            public void run() {
                ViewGroup parent = (ViewGroup) view.getParent();
                if (parent != null) {
                    parent.removeView(view);
                }
            }
        }).start();
    }

    /* ------------------------------------------------------------------ */
    /* 返回键：优先让玩家退回首页，而不是直接退出 App                        */
    /* ------------------------------------------------------------------ */

    /**
     * 返回键：页面能回退就先回退；退不动了交给前端 appBack() 判断，
     * 前端回 exit 才走「再按一次退出」的确认，免得在牌桌上误触退出。
     */
    private void handleBack() {
        if (webView == null) {
            // 页面都没起来，没什么可退的，直接关掉
            finish();
            return;
        }
        if (webView.canGoBack()) {
            webView.goBack();
            return;
        }

        // 统一交给前端 appBack() 判断：先关弹窗，再处理页面，最后才轮到退出 App
        // appBack() 返回 'handled' 表示前端已处理（不用退出），'exit' 才走退出确认
        webView.evaluateJavascript(
                "(window.appBack ? window.appBack() : 'exit')",
                value -> {
                    if (value != null && value.contains("exit")) {
                        confirmExit();
                    } else {
                        exitConfirm = false;
                    }
                });
    }

    /**
     * 按返回键时的退出确认：牌桌 / 表单里先让页面自己处理，页面不要才弹二次确认。
     */
    private void confirmExit() {
        if (exitConfirm) {
            finish();
            return;
        }
        exitConfirm = true;
        Toast.makeText(this, "再按一次退出", Toast.LENGTH_SHORT).show();
        new Handler(Looper.getMainLooper()).postDelayed(() -> exitConfirm = false, 2000);
    }

    /* ------------------------------------------------------------------ */
    /* 生命周期                                                            */
    /* ------------------------------------------------------------------ */

    @Override
    protected void onPause() {
        // 先通知前端进入后台：停轮询、停语音、BGM 暂停
        if (webView != null) {
            webView.evaluateJavascript("window.appPause && appPause()", null);
            webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            webView.onResume();
            // 回前台：恢复 BGM 并立刻刷一次房间状态（不等轮询）
            webView.evaluateJavascript("window.appResume && appResume()", null);
            // 刚从应用市场更新完内核回来：版本变了就重载，省得用户自己退出重进
            String now = currentWebViewVersion();
            if (lastWebViewVersion != null && now != null && !now.equals(lastWebViewVersion)) {
                lastWebViewVersion = now;
                webView.loadUrl(server == null ? "about:blank" : server.baseUrl() + "/index.html");
            }
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.stopLoading();
            webView.setWebViewClient(null);
            ViewGroup parent = (ViewGroup) webView.getParent();
            if (parent != null) {
                parent.removeView(webView);
            }
            webView.destroy();
            webView = null;
        }
        if (server != null) {
            server.stop();
            server = null;
        }
        super.onDestroy();
    }
}
