/* 青岛麻将 · iOS 同步桥
 *
 * 安卓那边是 webView.addJavascriptInterface(nativeBridge, "MajiangNative")，
 * @JavascriptInterface 的方法可以直接 return 一个 JSON 字符串，前端拿到的就是同步结果：
 *
 *     var res = bridge.startLan(roomId);   // 立刻拿到 '{"ok":true,...}'
 *
 * WKWebView 的 messageHandlers 只有 postMessage，拿不到同步返回值，前端那 40 多处调用
 * 全要改成 await 才行。为了不改前端，这里换一条路：页面本身是从本机 HTTP 服务
 * (http://127.0.0.1:port) 加载的，那就用同步 XHR 打回同一个服务，由 Swift 侧应答。
 * 效果与安卓一致：调用即返回，返回值还是那个 JSON 字符串。
 *
 * 原生会主动推送的事件（__btEvent / __btDisconnected）不用这里管，
 * Swift 侧直接 evaluateJavaScript 调用，和安卓那边一模一样。
 */
(function () {
    'use strict';

    // 只有真正的 iOS 壳里才装桥：网页版/本地直接开 Safari 调试时不该有这个对象，
    // 否则 history.js 里「浏览器退回 <a download>」那条兜底就永远走不到。
    if (!window.__IOS_APP__) {
        return;
    }

    var ENDPOINT = '/__native/';

    // 原生在 documentStart 注入的桥口令；没有它服务端一律 403（见 iOS-B14）。
    // 拿不到口令时这里直接不调用，省得每个方法都跑一趟注定失败的同步 XHR。
    var TOKEN = window.__MJ_TOKEN__ || '';

    /**
     * 同步调用原生方法。
     * @param {string} method 方法名，与安卓 NativeBridge 一一对应
     * @param {Array} args 参数按顺序放，Swift 侧按位取
     * @param {string} fallback 失败时返回的兜底字符串（必须和该方法的正常返回类型一致）
     */
    function call(method, args, fallback) {
        var xhr = new XMLHttpRequest();
        try {
            xhr.open('POST', ENDPOINT + method, false); // false：同步，等原生把 JSON 写回来
            xhr.setRequestHeader('Content-Type', 'application/json; charset=UTF-8');
            if (TOKEN) {
                xhr.setRequestHeader('X-MJ-Token', TOKEN);
            }
            xhr.send(JSON.stringify({args: args || []}));
        } catch (e) {
            if (window.console && console.error) {
                console.error('[ios-bridge] ' + method + ' 调用失败: ' + (e && e.message ? e.message : e));
            }
            return fallback;
        }
        if (xhr.status !== 200) {
            if (window.console && console.error) {
                console.error('[ios-bridge] ' + method + ' HTTP ' + xhr.status + ' ' + (xhr.responseText || ''));
            }
            // 403 是口令不对（多发生在原生刚重启、页面还带着旧口令）；
            // 413 是请求太大，正文里有可读的 msg，原样交回上层去弹提示
            if (xhr.status === 413 && xhr.responseText) {
                return xhr.responseText;
            }
            return fallback;
        }
        var text = xhr.responseText;
        return (text === undefined || text === null) ? fallback : text;
    }

    /**
     * 同源 fetch 统一带口令（iOS-B14 的补刀）。
     *
     * <p>桥走的是同步 XHR，口令在 call() 里自己加；但设置页的「导出运行日志」走的是
     * net.js 的 api() → fetch('/api/log/export')，那条也落在服务端要校验口令的路由上。
     * 与其改 net.js（那是跟安卓共享的同步文件），不如在这里包一层 window.fetch：
     * 只给同源请求补一个 X-MJ-Token，外链、跨域一律不碰。
     */
    (function patchSameOriginFetch() {
        if (!TOKEN || typeof window.fetch !== 'function') {
            return;
        }
        var rawFetch = window.fetch.bind(window);
        window.fetch = function (input, init) {
            try {
                var url = '';
                if (typeof input === 'string') {
                    url = input;
                } else if (input && input.url) {
                    url = input.url;
                }
                var origin = window.location.origin;
                var sameOrigin = (url.indexOf('/') === 0 && url.indexOf('//') !== 0)
                    || (origin && url.indexOf(origin) === 0)
                    || url.indexOf('http://127.0.0.1') === 0;
                if (sameOrigin && typeof input === 'string') {
                    var headers = new Headers((init && init.headers) || {});
                    if (!headers.has('X-MJ-Token')) {
                        headers.set('X-MJ-Token', TOKEN);
                    }
                    init = Object.assign({}, init || {}, {headers: headers});
                }
            } catch (e) {
                // 包装失败就按原样发，宁可少一个头，也别把请求弄挂
            }
            return rawFetch(input, init);
        };
    })();

    // 兜底值：除了 getLocalIp 是裸字符串，其余都是 JSON 字符串，解析失败也不能让调用方炸
    var F_OBJ = '{"ok":false,"msg":"iOS 原生桥未响应"}';
    var F_ARR = '[]';

    /**
     * 原生异步回执入口：存相册结果（成功/失败）由 Swift 侧 evaluateJavaScript 打进来。
     *
     * <p>为什么存相册不返回真结果：那条调用是同步 XHR，跑在 JS 主线程上。首次保存要弹
     * 「允许访问照片」的系统弹窗，玩家犹豫几秒，整个页面就冻几秒。所以原生先回 pending，
     * 真正的结果走这里，由这里弹 toast。
     */
    window.__iosBridgeResult = function (ok, msg) {
        if (typeof window.toast === 'function') {
            window.toast(msg || (ok ? '已完成' : '操作失败'), !ok);
        }
    };

    /**
     * 相机扫码的回执（QRScanner.swift 那边调过来）。
     *
     * <p>扫码要开相机预览、玩家举着手机对码，几秒钟很正常，绝不能占着同步 XHR 等 ——
     * 那条路会把页面主线程和相机预览一起卡死（预览必须由主线程跑）。所以 scanQr 立刻回
     * {pending:true, id}，真结果带着同一个 id 从这里回来。
     * 结果可能比 Promise 挂上去还早到（原生在另一条线程），所以 id 既进 waiters 也进 early。
     */
    var qrWaiters = {};
    var qrEarly = {};

    window.__iosQrResult = function (id, text) {
        var done = qrWaiters[id];
        if (done) {
            delete qrWaiters[id];
            done(text);
            return;
        }
        qrEarly[id] = text;
    };

    /**
     * 设置页里那句「导出运行日志」的说明是安卓版写的（落到「下载 / 麻将App」），
     * iOS 落点是 App 里的「诊断包」目录 + 系统分享面板，这里改成 iOS 的说法。
     *
     * <p>为什么盯着 modal 的 class：设置面板是在 mountViews 之后才插进 DOM 的，
     * 而且按钮的监听是 initSettings 直接绑在函数对象上，包 window.openSettingsPanel 没用。
     * 监听 class 变化 → 面板每开一次就校对一次文案，代价只有一次属性回调。
     */
    function adjustExportHint() {
        var hint = document.getElementById('exportLogHint');
        if (!hint) {
            return;
        }
        var text = '遇到问题（卡住、分数不对、闪退）先点「导出运行日志」，'
            + '会生成一份诊断包（设备信息 + 最近 500 条日志）并弹出分享面板，发给我们就能对上现场。';
        if (hint.textContent !== text) {
            hint.textContent = text;
        }
    }

    function watchSettingsModal(tries) {
        adjustExportHint();
        var modal = document.getElementById('settingsModal');
        // 面板是 mountViews 之后才插进 DOM 的，第一下没找到就再来几次，别一上来就放弃
        if (!modal) {
            if ((tries || 0) < 10) {
                setTimeout(function () { watchSettingsModal((tries || 0) + 1); }, 200);
            }
            return;
        }
        if (!window.MutationObserver || modal.__iosHintWatched) {
            return;
        }
        modal.__iosHintWatched = true;
        new MutationObserver(adjustExportHint).observe(modal, {
            attributes: true,
            attributeFilter: ['class']
        });
    }

    if (document.readyState === 'loading') {
        document.addEventListener('DOMContentLoaded', watchSettingsModal);
    } else {
        watchSettingsModal();
    }

    window.MajiangNative = {
        /* ---- 内核/页面 ---- */
        /** 老内核提示页上的按钮：iOS 没有单独可更新的 WebView，引导去系统更新 */
        openWebViewUpdate: function () {
            call('openWebViewUpdate', [], '');
        },

        /* ---- 单机推送 ---- */
        /** 单机开局：启动本机 WS 推送，返回 {ok, wsPort}；失败前端退回轮询 */
        startSoloPush: function () {
            return call('startSoloPush', [], F_OBJ);
        },

        /* ---- 局域网联机 ---- */
        /** 房主：切 LAN 模式，返回 {ok, ip, port, wsPort} */
        startLan: function (roomId) {
            return call('startLan', [roomId], F_OBJ);
        },

        /** 房主主动收摊：停服务并退出 App（与安卓一致） */
        stopLan: function () {
            return call('stopLan', [], F_OBJ);
        },

        /** 被动掉线：只停服务，进程留着 */
        stopLanQuiet: function () {
            return call('stopLanQuiet', [], F_OBJ);
        },

        /** 加入者：扫附近的房间，返回 [{ip, port, wsPort, roomId}] */
        scanLan: function (ms) {
            return call('scanLan', [ms], F_ARR);
        },

        /** 本机 Wi-Fi IP，裸字符串 */
        getLocalIp: function () {
            return call('getLocalIp', [], '127.0.0.1');
        },

        /** 本机设备 token，返回 {deviceToken, ip, createdAt} */
        getDeviceToken: function () {
            return call('getDeviceToken', [], '{"deviceToken":""}');
        },

        /**
         * 设备档位：high / mid / low，裸字符串。
         *
         * <p>只有一件事要用它：设置里「省电模式」的默认值（低端机装上就是省电，
         * 别指望玩家自己去设置里找这个开关）。拿不到就按 mid，别让少一个方法把设置页打崩。
         */
        getDeviceTier: function () {
            return call('getDeviceTier', [], 'mid');
        },

        /**
         * App 内相机扫码（iOS 独有）：对准房主那张「扫码进房」码，读出里面的网址。
         *
         * <p>为什么 iOS 要自己做而不学安卓「用系统相机扫」：iOS 的页面是本机 App 里
         * 的 127.0.0.1，系统相机扫开只会跳 Safari 打开一个连不通的地址。所以加入方
         * 只能在 App 内扫，扫完把 ip / 端口 / 房号交给 joinByAddress 去连房主。
         *
         * @returns {Promise<{ok:boolean, code?:string, msg?:string}>}
         */
        scanQrCode: function () {
            var ret = call('scanQr', [], F_OBJ);
            var res = {};
            try {
                res = ret ? JSON.parse(ret) : {};
            } catch (e) {
                res = {ok: false, msg: '扫码不可用'};
            }
            if (!res || !res.pending) {
                return Promise.resolve(res || {ok: false, msg: '扫码不可用'});
            }
            var id = res.id;
            return new Promise(function (resolve) {
                function finish(text) {
                    var out = {};
                    try {
                        out = text ? JSON.parse(text) : {};
                    } catch (e) {
                        out = {ok: false, msg: '扫码结果解析失败'};
                    }
                    resolve(out);
                }
                if (qrEarly[id]) {
                    var early = qrEarly[id];
                    delete qrEarly[id];
                    finish(early);
                    return;
                }
                qrWaiters[id] = finish;
            });
        },

        /* ---- 蓝牙一对一联机 ---- */
        /** 已配对设备列表（iOS 走已配对/MultiPeer，见 README 的能力说明） */
        btList: function () {
            return call('btList', [], F_OBJ);
        },

        /** 房主：开蓝牙服务 */
        btHostStart: function (roomId) {
            return call('btHostStart', [roomId], F_OBJ);
        },

        /** 房主：关蓝牙服务 */
        btHostStop: function () {
            return call('btHostStop', [], F_OBJ);
        },

        /** 加入者：连房主（address 在 iOS 上是设备标识，不是 MAC） */
        btConnect: function (address) {
            return call('btConnect', [address], F_OBJ);
        },

        /** 加入者：问房主当前房间，返回 {ok, info:{...}} */
        btInfo: function () {
            return call('btInfo', [], F_OBJ);
        },

        /** 加入者：把自己的座位绑给房主 */
        btBind: function (roomId, token) {
            return call('btBind', [roomId, token], F_OBJ);
        },

        /** 加入者：断开房主 */
        btDisconnect: function () {
            return call('btDisconnect', [], F_OBJ);
        },

        /** 退出房间统一收尾 */
        btStopAll: function () {
            return call('btStopAll', [], F_OBJ);
        },

        /* ---- 战绩分享图 ---- */
        /** dataUrl -> 系统相册。原生存完才回执，这里只把 pending 标记透给上层，别抢着报成功 */
        saveImage: function (dataUrl, fileName) {
            var ret = call('saveImage', [dataUrl, fileName], F_OBJ);
            var res = {};
            try {
                res = ret ? JSON.parse(ret) : {};
            } catch (e) {
                res = {};
            }
            if (res && res.pending) {
                res.silent = true;          // history.js 看到 silent 就不弹「已存到相册」
                if (typeof window.toast === 'function') {
                    window.toast('正在保存…');
                }
                return JSON.stringify(res);
            }
            return ret;
        },

        /** dataUrl -> 系统分享面板，返回 {ok} */
        shareImage: function (dataUrl, fileName) {
            return call('shareImage', [dataUrl, fileName], F_OBJ);
        }
    };
})();
