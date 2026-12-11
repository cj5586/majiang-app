//
//  WebViewController.swift
//  青岛麻将 · iOS
//
//  对应安卓 MainActivity：起本机 HTTP 服务 -> WKWebView 加载 http://127.0.0.1:port/index.html
//  -> 注入原生桥 -> 页面整体缩放到一屏放得下牌桌。
//
//  与安卓对齐的几处关键行为：
//  1. 只允许留在本机服务里，任何外跳都拦掉；
//  2. 媒体不需要用户手势就能播（安卓 setMediaPlaybackRequiresUserGesture(false)）；
//  3. 页面整体缩放交给内核（WKWebView.pageZoom），不用 CSS zoom —— CSS zoom 会让命中测试
//     和实际绘制错位，表现为「按钮看得见但点不动」；
//  4. 横屏固定（安卓 screenOrientation="sensorLandscape"），刘海与 Home 条靠安全区让开。
//

import UIKit
import WebKit

final class WebViewController: UIViewController {

    /// 启动页与窗口底色，和安卓 SPLASH_BG 同色，不会出现白闪/绿闪
    static let splashBackground = UIColor(red: 0x12 / 255.0,
                                          green: 0x16 / 255.0,
                                          blue: 0x1C / 255.0,
                                          alpha: 1)

    private(set) var webView: WKWebView!
    private var splashView: UIView?
    private var bridge: NativeBridge?
    private var consoleHandler: JsConsoleHandler?
    private var showingErrorPage = false
    /// 启动失败自动重试的剩余次数：失败一次先自己再拉一遍，还不行才把错误页摆给玩家
    private var autoRetryLeft = 1
    private var retryWork: DispatchWorkItem?

    /// 紧凑布局下牌桌需要的最小高度（CSS px），与 responsive.css 的断点对应
    private static let compactNeedHeight: CGFloat = 580

    override var preferredStatusBarStyle: UIStatusBarStyle { .lightContent }
    override var prefersStatusBarHidden: Bool { true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .landscape }
    override var preferredInterfaceOrientationForPresentation: UIInterfaceOrientation { .landscapeRight }

    // MARK: - 生命周期

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = Self.splashBackground
        // 屏幕尺寸只能在主线程读，桥跑在 HTTP 线程（见 NativeBridge.screenPoints）
        NativeBridge.screenPoints = UIScreen.main.bounds.size
        NativeBridge.screenScale = UIScreen.main.scale

        guard startServer() else { return }
        // 局域网房间发现改常驻收包（iOS-B12）：早一点开，用户走到「加入房间」那一步时
        // 手上已经攒了十几秒的广播，点按钮不用再等。失败只影响附近房间，不影响单机。
        LanMonitor.shared.start()
        setupBridge()
        setupWebView()
        setupSplash()
        loadHome()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        applyPageScale()
    }

    deinit {
        // 不摘掉的话，WKUserContentController 会强引用 handler，页面与 VC 都释放不掉
        webView?.configuration.userContentController.removeScriptMessageHandler(forName: "jsconsole")
    }

    // MARK: - 服务与桥

    private func startServer() -> Bool {
        do {
            try LocalHTTPServer.shared.start()
            return true
        } catch {
            Log.error("HTTP", "本机服务启动失败：\(error)")
            showFatal("本机服务启动失败，请杀掉 App 后重新打开。")
            return false
        }
    }

    private func setupBridge() {
        let bridge = NativeBridge()
        bridge.host = self
        self.bridge = bridge

        // 牌局运行环境：账本 / 胜率 / 房间管理 / 接口路由，整份进程里只建一次
        LocalHTTPServer.shared.apiRouter = GameRuntime.shared.router

        LocalHTTPServer.shared.nativeHandler = { [weak bridge] method, args in
            guard let bridge = bridge else {
                return "{\"ok\":false,\"msg\":\"原生桥已释放\"}"
            }
            return bridge.handle(method: method, args: args)
        }
        // 存相册这类操作的异步回执要从这里回页面（见 ios-bridge.js 的 __iosBridgeResult）
        bridge.emit = { [weak self] script in
            self?.runJS(script)
        }
    }

    // MARK: - WebView

    private func setupWebView() {
        let config = WKWebViewConfiguration()
        // 牌桌音效/语音要能自己响，不能等用户先点一下
        config.allowsInlineMediaPlayback = true
        config.mediaTypesRequiringUserActionForPlayback = []
        config.allowsAirPlayForMediaPlayback = false
        config.preferences.javaScriptCanOpenWindowsAutomatically = false

        let controller = WKUserContentController()
        // 桥对象只在这个标记存在时才挂到 window 上（见 www/js/core/ios-bridge.js）
        controller.addUserScript(WKUserScript(source: "window.__IOS_APP__ = true;",
                                              injectionTime: .atDocumentStart,
                                              forMainFrameOnly: true))
        // 原生桥口令（iOS-B14）：/__native/ 只认带 X-MJ-Token 的请求。
        // 口令在 documentStart 注入，晚于它的页面脚本（含 ios-bridge.js）都能读到；
        // 同一台机器上的其它 App、Safari 里的网页拿不到，于是没法再驱动原生动作。
        let bridgeToken = LocalHTTPServer.shared.nativeToken
        controller.addUserScript(WKUserScript(source: "window.__MJ_TOKEN__ = '\(bridgeToken)';",
                                              injectionTime: .atDocumentStart,
                                              forMainFrameOnly: true))
        // 把页面里的 console 转到 Xcode 控制台，出问题时不用连 Safari 调试器
        controller.addUserScript(WKUserScript(source: Self.consoleForwardScript,
                                              injectionTime: .atDocumentStart,
                                              forMainFrameOnly: true))
        let consoleHandler = JsConsoleHandler()
        controller.add(consoleHandler, name: "jsconsole")
        self.consoleHandler = consoleHandler
        config.userContentController = controller

        let webView = WKWebView(frame: .zero, configuration: config)
        webView.translatesAutoresizingMaskIntoConstraints = false
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.isOpaque = false
        webView.backgroundColor = Self.splashBackground
        webView.scrollView.backgroundColor = Self.splashBackground
        // 牌桌是固定布局，整页不需要回弹和滚动条
        webView.scrollView.bounces = false
        webView.scrollView.alwaysBounceVertical = false
        webView.scrollView.alwaysBounceHorizontal = false
        webView.scrollView.showsVerticalScrollIndicator = false
        webView.scrollView.showsHorizontalScrollIndicator = false
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        // 固定布局的牌桌不接受双指缩放：玩家把整页捏大之后就回不去了
        // （安卓对应 setSupportZoom(false) + setBuiltInZoomControls(false)）
        webView.scrollView.minimumZoomScale = 1.0
        webView.scrollView.maximumZoomScale = 1.0
        webView.scrollView.pinchGestureRecognizer?.isEnabled = false
        webView.allowsBackForwardNavigationGestures = false
        // Safari 检查器只给 DEBUG 包开：Release 包里留着，接上 Mac 就能改 DOM、读 localStorage
        // （分数、设备 token 都在里面），上线包不能这么敞着
        #if DEBUG
        if #available(iOS 16.4, *) {
            webView.isInspectable = true
        }
        #endif

        view.addSubview(webView)
        // 让到安全区：刘海、Home 条都不压牌桌，空白处露的是深色底
        NSLayoutConstraint.activate([
            webView.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor),
            webView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            webView.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor)
        ])

        self.webView = webView
    }

    private func loadHome() {
        let url = URL(string: LocalHTTPServer.shared.baseURL + "/index.html")!
        showingErrorPage = false
        webView.load(URLRequest(url: url, cachePolicy: .useProtocolCachePolicy, timeoutInterval: 20))
    }

    /// 启动失败先自己再试一次：本机服务刚起来的头一秒偶尔会有连接没接住，
    /// 让玩家先看到「再试一次」按钮等于把可自愈的问题甩给他
    private func scheduleRetry() {
        guard autoRetryLeft > 0 else { return }
        autoRetryLeft -= 1
        Log.warn("NAV", "加载失败，1.5 秒后自动重试一次")
        let work = DispatchWorkItem { [weak self] in
            self?.loadHome()
        }
        retryWork?.cancel()
        retryWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + 1.5, execute: work)
    }

    /// 给原生层（SceneDelegate 等）调页面 JS 的入口，前后台切换用
    func runJS(_ script: String) {
        // evaluateJavaScript 只能在主线程调；存相册、扫码这些异步回执是从后台线程回来的，
        // 不切回主线程会触发主线程检查器（真机上表现为随机失效或日志里一片紫）
        if Thread.isMainThread {
            webView?.evaluateJavaScript(script, completionHandler: nil)
        } else {
            DispatchQueue.main.async { [weak self] in
                self?.webView?.evaluateJavaScript(script, completionHandler: nil)
            }
        }
    }

    /// 和安卓 applyPageScale 同一套思路：牌桌要 580px 高，屏幕矮就按比例缩
    ///
    /// 用 pageZoom 而不是 CSS zoom：pageZoom 就是 Safari 的「页面缩放」，
    /// 会把布局视口一起放大（device-width 变成 屏宽/缩放），与安卓 setInitialScale 等价；
    /// CSS zoom 只缩放绘制，命中测试还是按原坐标算，点牌会点空。
    private func applyPageScale() {
        guard webView != nil, view.bounds.height > 0 else { return }
        let percent = Self.zoomPercent(for: view.bounds.height)
        // iOS 不缩放：这套前端全是 vh/百分比布局，自己就会跟着视口走；
        // 一旦开 pageZoom，内核给的 vh 基准和可视区对不上（实测可视 381、100vh 只落地 263），
        // 弹窗会缩小、首页只占半屏，全都歪。安卓那边 69% 是给固定 px 的旧版式留的，这里不需要。
        let zoom: CGFloat = 1.0
        // 旋转/后台回来时内核可能把 pageZoom 复位，直接按当前值比对，别只记百分比
        guard abs(webView.pageZoom - zoom) > 0.001 else { return }
        webView.pageZoom = zoom
        Log.info("SCALE", "视口高 \(Int(view.bounds.height))pt，页面不缩放（安卓档位 \(percent)% 仅供对照）")
    }

    /// 屏高 → 缩放百分比，按机型归到几档（OO-i08）
    ///
    /// 安卓那边是一刀切 `屏高 × 100 / 580`、限 50~100；iOS 上改成查档表：
    /// 同一台机器不管安全区、状态栏差几个点，缩放值都稳定，不会今天 64% 明天 65%。
    /// 档位按横屏（安全区）高度：SE 一代 320、SE 三代/mini 375、标准 6.1 寸 390~402、
    /// Plus 414~428、Max 430~440。表外（iPad、横屏更长的机型）退回公式，夹 76~100。
    private static func zoomPercent(for height: CGFloat) -> Int {
        switch height {
        case ..<345: return 56
        case ..<382: return 64
        case ..<398: return 67
        case ..<407: return 69
        case ..<424: return 71
        case ..<440: return 74
        default: return min(100, max(76, Int((height * 100 / Self.compactNeedHeight).rounded())))
        }
    }

    // MARK: - 启动画面

    private func setupSplash() {
        let box = UIView()
        box.translatesAutoresizingMaskIntoConstraints = false
        box.backgroundColor = Self.splashBackground

        let title = UILabel()
        title.text = "青岛麻将"
        title.textColor = UIColor(red: 0xE3 / 255.0, green: 0xC3 / 255.0, blue: 0x7B / 255.0, alpha: 1)
        title.font = UIFont.systemFont(ofSize: 30, weight: .regular)
        title.textAlignment = .center
        title.translatesAutoresizingMaskIntoConstraints = false

        let hint = UILabel()
        hint.text = "正在启动…"
        hint.textColor = UIColor(red: 0x7E / 255.0, green: 0x9A / 255.0, blue: 0x8C / 255.0, alpha: 1)
        hint.font = UIFont.systemFont(ofSize: 13)
        hint.textAlignment = .center
        hint.translatesAutoresizingMaskIntoConstraints = false

        box.addSubview(title)
        box.addSubview(hint)
        view.addSubview(box)
        NSLayoutConstraint.activate([
            box.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            box.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            box.topAnchor.constraint(equalTo: view.topAnchor),
            box.bottomAnchor.constraint(equalTo: view.bottomAnchor),
            title.centerXAnchor.constraint(equalTo: box.centerXAnchor),
            title.centerYAnchor.constraint(equalTo: box.centerYAnchor, constant: -12),
            hint.centerXAnchor.constraint(equalTo: box.centerXAnchor),
            hint.topAnchor.constraint(equalTo: title.bottomAnchor, constant: 12)
        ])
        splashView = box
    }

    private func hideSplash() {
        guard let splash = splashView else { return }
        splashView = nil
        UIView.animate(withDuration: 0.25, animations: {
            splash.alpha = 0
        }, completion: { _ in
            splash.removeFromSuperview()
        })
    }

    // MARK: - 兜底页

    private func showFatal(_ message: String) {
        let label = UILabel()
        label.text = message
        label.numberOfLines = 0
        label.textAlignment = .center
        label.textColor = UIColor(red: 0xF4 / 255.0, green: 0xE7 / 255.0, blue: 0xC5 / 255.0, alpha: 1)
        label.font = UIFont.systemFont(ofSize: 15)
        label.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(label)
        NSLayoutConstraint.activate([
            label.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            label.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            label.widthAnchor.constraint(lessThanOrEqualTo: view.widthAnchor, multiplier: 0.8)
        ])
    }

    private func loadErrorPage(_ message: String) {
        guard !showingErrorPage else { return }
        showingErrorPage = true
        let base = LocalHTTPServer.shared.baseURL
        let html = """
        <!DOCTYPE html>
        <html lang="zh-CN"><head><meta charset="utf-8">
        <meta name="viewport" content="width=device-width,viewport-fit=cover">
        <style>
        html,body{margin:0;height:100%;background:#12161c;color:#f4e7c5;
          font:15px/1.7 -apple-system,'PingFang SC',sans-serif;}
        .box{padding:14vh 8vw;text-align:center}
        h2{color:#e3c37b;font-size:20px;margin:0 0 14px}
        p{color:#c9b98d;margin:0}
        button{margin-top:24px;padding:12px 34px;border:0;border-radius:10px;
          background:#e3c37b;color:#1b1206;font-size:17px;font-weight:700}
        </style></head>
        <body><div class="box">
        <h2>页面没打开</h2>
        <p>\(message)</p>
        <button onclick="location.href='\(base)/index.html'">再试一次</button>
        </div></body></html>
        """
        webView.loadHTMLString(html, baseURL: URL(string: base))
    }

    // MARK: - 控制台转发脚本

    private static let consoleForwardScript = """
    (function () {
      if (!window.console) { return; }
      ['log', 'warn', 'error'].forEach(function (level) {
        var original = console[level];
        console[level] = function () {
          try {
            var parts = Array.prototype.slice.call(arguments).map(function (a) {
              if (typeof a === 'string') { return a; }
              try { return JSON.stringify(a); } catch (e) { return String(a); }
            });
            window.webkit.messageHandlers.jsconsole.postMessage(level + ' ' + parts.join(' '));
          } catch (e) {}
          if (original) { original.apply(console, arguments); }
        };
      });
    })();
    """
}

// MARK: - 导航

extension WebViewController: WKNavigationDelegate {

    func webView(_ webView: WKWebView,
                 decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping (WKNavigationActionPolicy) -> Void) {
        guard let url = navigationAction.request.url else {
            decisionHandler(.cancel)
            return
        }
        // 只允许留在本机服务里；外链一律拦掉（和安卓 shouldOverrideUrlLoading 一致）
        if url.absoluteString.hasPrefix(LocalHTTPServer.shared.baseURL) || url.scheme == "about" {
            decisionHandler(.allow)
        } else {
            Log.warn("NAV", "拦截外部跳转：\(url.absoluteString)")
            decisionHandler(.cancel)
        }
    }

    func webView(_ webView: WKWebView, didFinish navigation: WKNavigation!) {
        showingErrorPage = false
        retryWork?.cancel()
        retryWork = nil
        hideSplash()
        // 页面加载完再设一次：pageZoom 在首次加载后可能被内核重置
        applyPageScale()
        #if DEBUG
        // 只在 Debug 里有：页面稳定后量一遍关键容器尺寸打到控制台，
        // CI 跑模拟器时从 app.log 里就能读到，不用连 Xcode 看。
        DispatchQueue.main.asyncAfter(deadline: .now() + 3.0) { [weak self] in
            self?.webView?.evaluateJavaScript(Self.diagScript) { result, error in
                if let text = result as? String {
                    // log stream 会把超长的一条截断（尾部变成 …），分段打才能整条读全
                    var start = text.startIndex
                    while start < text.endIndex {
                        let end = text.index(start, offsetBy: 180, limitedBy: text.endIndex) ?? text.endIndex
                        Log.info("DIAG", String(text[start..<end]))
                        start = end
                    }
                } else if let error = error {
                    Log.warn("DIAG", "测量失败 \(error.localizedDescription)")
                }
            }
        }
        runTourStep()
        #endif
        Log.info("NAV", "页面加载完成")
    }

    /// 量视口 / 页面 / 设置弹窗的实际高度与滚动量，拼成一行给日志
    private static let diagScript = """
    (function () {
      function one(sel) {
        var el = typeof sel === 'string' ? document.querySelector(sel) : sel;
        if (!el) return 'null';
        var r = el.getBoundingClientRect();
        var cs = getComputedStyle(el);
        return 'top' + Math.round(r.top) + ',bot' + Math.round(r.bottom)
          + ',h' + Math.round(r.height) + ',ch' + el.clientHeight + ',sh' + el.scrollHeight
          + ',cssH' + cs.height + ',pos' + cs.position + ',disp' + cs.display;
      }
      var html = document.documentElement, body = document.body;
      return [
        'vp ' + window.innerWidth + 'x' + window.innerHeight + ' dpr' + (window.devicePixelRatio || 1)
          + ' vvScale' + (window.visualViewport ? window.visualViewport.scale.toFixed(2) : '?')
          + ' vvH' + (window.visualViewport ? Math.round(window.visualViewport.height) : '?'),
        'html ' + one(html),
        'body ' + one(body) + ' scrollY' + Math.round(window.scrollY),
        'modal ' + one('#settingsModal'),
        'modalInner ' + one('#settingsModal > *'),
        'card ' + one('#settingsModal .modal-card'),
        'cardIn ' + one('#settingsModal .modal-card > *'),
        'grid ' + one('#settingsModal .st-grid'),
        'side ' + one('#settingsModal .st-side'),
        'panels ' + one('#settingsModal .st-panels'),
        'open=' + (function () {
          var m = document.querySelector('#settingsModal');
          return m ? (m.classList.contains('show') || m.classList.contains('on') || m.classList.contains('active')) : 'none';
        })(),
        // 房间等待页：底部按钮有没有压到座位、左卡按钮有没有压到提示文字
        'lb ' + one('#lobby'),
        'lbFrame ' + one('.lb-frame'),
        'lbGrid ' + one('.lb-grid'),
        'roomCard ' + one('.room-card'),
        'roomBtns ' + one('.room-card .room-btns'),
        'seats ' + one('#lobbySeats'),
        'lbFoot ' + one('.lb-foot'),
        'lbFootBtns ' + one('.lb-foot-btns'),
        // 首页上那些大圆：查清右上角那块米色圆是什么元素
        'circles=' + (function () {
          var out = [], els = document.querySelectorAll('#home *, #lobby *');
          for (var i = 0; i < els.length; i++) {
            var el = els[i], cs = getComputedStyle(el), r = el.getBoundingClientRect();
            if (r.width < 60 || r.height < 60) continue;
            if (cs.borderRadius.indexOf('50%') < 0) continue;
            if (cs.backgroundColor === 'rgba(0, 0, 0, 0)') continue;
            out.push((el.id || el.className || el.tagName) + '@'
              + Math.round(r.left) + ',' + Math.round(r.top) + ' '
              + Math.round(r.width) + 'x' + Math.round(r.height));
            if (out.length > 6) break;
          }
          return out.join(' ; ') || 'none';
        })(),
        // 首页顶部 120px 以内的中大元素：右上那块米色圆到底是谁
        'topEls=' + (function () {
          var out = [], els = document.querySelectorAll('#home *');
          for (var i = 0; i < els.length; i++) {
            var el = els[i], cs = getComputedStyle(el), r = el.getBoundingClientRect();
            if (r.top > 120 || r.width < 50 || r.width > 320 || r.height < 40) continue;
            out.push((el.id || el.className || el.tagName) + '@'
              + Math.round(r.left) + ',' + Math.round(r.top) + ' '
              + Math.round(r.width) + 'x' + Math.round(r.height)
              + ' bg:' + cs.backgroundColor + ' bgi:' + (cs.backgroundImage.slice(0, 24)));
            if (out.length > 6) break;
          }
          return out.join(' ; ') || 'none';
        })(),
        // 牌桌：整块画面有没有铺满视口，底部那块黑是从哪开始的
        'game ' + one('#game'),
        't2bg ' + one('.t2-bg'),
        'shell ' + one('.table-shell'),
        'hud ' + one('.t2-hud'),
        'myArea ' + one('#meBox'),
        'handRow ' + one('.t2-handrow'),
        'river ' + one('#pool'),
        // 皮肤卡缩略图：iOS 上曾经塌成 2px 宽的一条竖线，查它是宽还是高出的问题
        'skin ' + one('#settingsModal .skin-card')
          + ' | thumb ' + one('#settingsModal .skin-card .theme-thumb')
          + ' | pair ' + one('#settingsModal .skin-card .thumb-pair')
          + ' | slot ' + one('#settingsModal .skin-card .thumb-slot'),
        // 战绩：空态下右边详情板收没收掉，统计卡有没有被挤到卡片外
        'hsCard ' + one('#historyModal .hs-card')
          + ' | hsStats ' + one('#historyModal .hs-stats')
          + ' | hsList ' + one('#historyModal .hs-list')
          + ' | hsDetail ' + one('#historyModal .hs-detail'),
        // 座位卡：叉出去那颗小按钮现在压在哪儿
        'seat ' + one('#lobbySeats .seat')
          + ' | kick ' + one('#lobbySeats .seat .kick-btn')
          + ' | score ' + one('#lobbySeats .seat .seat-score'),
        // 底部那条黑带到底是谁画的：在几个高度上问一句「这个点上是谁」
        'probe=' + [[375, 300], [375, 330], [375, 345], [375, 360], [375, 378]].map(function (p) {
          var el = document.elementFromPoint(p[0], p[1]);
          if (!el) return p.join(',') + ':none';
          var cs = getComputedStyle(el);
          return p.join(',') + ':' + (el.id || el.className || el.tagName)
            + ' bg:' + cs.backgroundColor
            + ' bgi:' + String(cs.backgroundImage).slice(0, 34)
            + ' pos:' + cs.position;
        }).join(' | ')
      ].join(' | ');
    })();
    """

    /// 逐页导览：CI 用 `simctl launch <bundle> -mjTour <step>` 指定要看哪一页，
    /// 加载完点一下对应按钮，等着截图。只在 Debug 里编进去，Release 包不受影响。
    ///
    /// 走的是玩家真实路径（点首页按钮 / 切设置 tab），不是硬改页面状态，
    /// 所以截到的画面和真机点进去看到的是同一套。
    private func runTourStep() {
        let args = ProcessInfo.processInfo.arguments
        guard let key = args.firstIndex(of: "-mjTour"), key + 1 < args.count else { return }
        let step = args[key + 1]
        let script = Self.tourScript(step)
        Log.info("TOUR", "导览步骤 \(step)")
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.2) { [weak self] in
            guard let self = self else { return }
            self.runJS(script)
            // 点到目标页之后再量一遍尺寸：首页那套探针在牌桌/房间页上同样有用
            DispatchQueue.main.asyncAfter(deadline: .now() + 5.0) { [weak self] in
                self?.webView?.evaluateJavaScript(Self.diagScript) { result, error in
                    if let text = result as? String {
                        var start = text.startIndex
                        while start < text.endIndex {
                            let end = text.index(start, offsetBy: 180, limitedBy: text.endIndex) ?? text.endIndex
                            Log.info("DIAG2", "\(step): " + String(text[start..<end]))
                            start = end
                        }
                    } else if let error = error {
                        Log.warn("DIAG2", "\(step) 测量失败 \(error.localizedDescription)")
                    }
                }
            }
        }
    }

    private static func tourScript(_ step: String) -> String {
        // 首启会自动弹设置页，看首页得先把它关掉（点关闭按钮，走玩家那条路径）
        let closeSettings = "var s=document.getElementById('btnCloseSettings'); if(s){s.click();}"
        let openSettings = "var o=document.getElementById('btnOpenSettings'); if(o){o.click();}"
        let clickById = { (id: String) in
            "var b=document.getElementById('\(id)'); if(b){b.click();}"
        }
        switch step {
        case "home":
            return "(function(){\(closeSettings)})();"
        case "settings":
            return "(function(){\(openSettings)})();"
        case "rule", "sound", "color", "desktop", "tile":
            let index: [String: Int] = ["rule": 1, "sound": 2, "color": 3, "desktop": 4, "tile": 5]
            let i = index[step] ?? 0
            return "(function(){\(openSettings) setTimeout(function(){"
                + "var tabs=document.querySelectorAll('#setTabs .set-tab');"
                + "if(!tabs.length){tabs=document.querySelectorAll('#settingsModal .st-tabs button');}"
                + "if(tabs[\(i)]){tabs[\(i)].click();}},1200);})();"
        case "history":
            return "(function(){\(clickById("btnOpenHistory"))})();"
        case "lobby":
            return "(function(){\(clickById("btnLanHost"))})();"
        case "table":
            return "(function(){\(clickById("btnSingleStart"))})();"
        case "table-play":
            // 单机对局：建房 → 点「准备」发牌 → 点掉新手引导 → 见着「投 / 摇骰子」按钮就点，
            // 一路走到发完牌（定庄 + 开门要连着投两次）
            return "(function(){\(clickById("btnSingleStart")) setTimeout(function(){\(clickById("btnReady"))}, 2500);"
                + "setTimeout(function(){\(clickById("btnTutorialSkip"))}, 4500);"
                + "setTimeout(function(){ var n=0; var iv=setInterval(function(){ n+=1;"
                + "var b=document.getElementById('btnRollDice'); if(b && !b.disabled){ b.click(); }"
                + "if(n>19){ clearInterval(iv); } }, 2000); }, 5500);})();"
        default:
            return "0;"
        }
    }

    /// WebContent 进程被系统回收（内存紧张、长时间后台）后，WKWebView 里就是一整块空底色，
    /// 不重载的话玩家只能杀 App。会话凭据在 localStorage 里，重载不会丢座。
    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        Log.warn("NAV", "WebContent 进程被系统回收，重新加载首页")
        showingErrorPage = false
        // 旧页面的定时器随进程一起没了，这里只需把重试次数补回来再拉一次
        autoRetryLeft = 1
        loadHome()
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        handleLoadFailure(error)
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        handleLoadFailure(error)
    }

    private func handleLoadFailure(_ error: Error) {
        let nsError = error as NSError
        // 自己主动取消的导航（-999）不是错误
        if nsError.domain == NSURLErrorDomain && nsError.code == NSURLErrorCancelled { return }
        Log.error("NAV", "加载失败：\(nsError.code) \(nsError.localizedDescription)")
        // 先自己重试一次（1.5 秒后），仍然失败才把错误页交给玩家
        if autoRetryLeft > 0 {
            scheduleRetry()
            return
        }
        hideSplash()
        loadErrorPage("原因：\(nsError.localizedDescription)")
    }
}

// MARK: - 弹窗与 JS 面板

extension WebViewController: WKUIDelegate {

    func webView(_ webView: WKWebView,
                 runJavaScriptAlertPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping () -> Void) {
        let alert = UIAlertController(title: "青岛麻将", message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "好", style: .default) { _ in completionHandler() })
        present(alert, animated: true)
    }

    func webView(_ webView: WKWebView,
                 runJavaScriptConfirmPanelWithMessage message: String,
                 initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping (Bool) -> Void) {
        let alert = UIAlertController(title: "青岛麻将", message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in completionHandler(false) })
        alert.addAction(UIAlertAction(title: "确定", style: .default) { _ in completionHandler(true) })
        present(alert, animated: true)
    }

    func webView(_ webView: WKWebView,
                 runJavaScriptTextInputPanelWithPrompt prompt: String,
                 defaultText: String?,
                 initiatedByFrame frame: WKFrameInfo,
                 completionHandler: @escaping (String?) -> Void) {
        let alert = UIAlertController(title: "青岛麻将", message: prompt, preferredStyle: .alert)
        alert.addTextField { field in field.text = defaultText }
        alert.addAction(UIAlertAction(title: "取消", style: .cancel) { _ in completionHandler(nil) })
        alert.addAction(UIAlertAction(title: "确定", style: .default) { [weak alert] _ in
            completionHandler(alert?.textFields?.first?.text)
        })
        present(alert, animated: true)
    }

    func webView(_ webView: WKWebView,
                 createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction,
                 windowFeatures: WKWindowFeatures) -> WKWebView? {
        // 页面不开新窗口；需要外跳的一律拦
        return nil
    }
}

// MARK: - 控制台

final class JsConsoleHandler: NSObject, WKScriptMessageHandler {

    func userContentController(_ userContentController: WKUserContentController,
                               didReceive message: WKScriptMessage) {
        guard let text = message.body as? String else { return }
        Log.page("WVConsole", text)
    }
}
