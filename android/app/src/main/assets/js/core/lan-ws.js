/* ==========================================================================
 * LAN 联机 WebSocket 客户端
 *
 * 加入者手机连上房主的 WebSocket，接收实时事件广播、断线自动重连、
 * 重连后自动发 bind(roomId, token) 告诉房主"我回来了"。
 *
 * 房主自己的 WebSocket 不连任何人（房主是权威，自己跑 Game 引擎），
 * 所以这个文件只在加入者 enterRoom 时生效。
 *
 * 用法：
 *   LanWs.connect('ws://192.168.0.55:8889');
 *   LanWs.bind('房间号', '我的token');
 *   LanWs.onEvent = function(evt) { ... };
 *   LanWs.disconnect();
 * ========================================================================== */
'use strict';

var LanWs = (function () {
    /** 当前 WebSocket 实例 */
    var ws = null;
    /** 重连定时器 id（setTimeout 返回值） */
    var reconnectTimer = null;
    /** 当前重连间隔（毫秒）：每次翻倍，上限 30 秒 */
    var backoff = 1000;
    /** 要连接的 URL（记住重连用） */
    var wsUrl = '';
    /** 要 bind 的 roomId（重连成功后自动重发 bind） */
    var bindRoomId = null;
    /** 要 bind 的 token */
    var bindToken = null;
    /* O-06：会话票据，和 token 一起从入座响应里拿 */
    var bindTicket = null;
    /** 是否允许重连（disconnect 时设 false 彻底停） */
    var shouldReconnect = true;
    /** 收到事件时调用的外部回调 */
    var onEventCallback = null;
    /** 保活定时器：模拟器之间的 NAT / 端口转发会静默回收空闲长连接，必须定期发小包 */
    var pingTimer = null;
    /** 房主存活检测定时器：WS 断开 8 秒后检查房主是否真死、是否需要接盘。
     *  disconnect 主动退出时必须 clearTimeout，不然离开房间 8 秒后还会误触发接盘逻辑 */
    var takeoverTimer = null;
    /** 最近一次收到房主任何消息的时间（看门狗用） */
    var lastRecvAt = 0;
    /** 保活间隔：15s。小于 emulator NAT 的 ~25s 空闲回收时间 */
    var PING_INTERVAL_MS = 12000;
    /** 超过 45s 一个包都没收到 → 认为连接已被中间层静默掐断，强制重连 */
    var WATCHDOG_MS = 70000;
    /** 本次连接建立的时间（判断是不是“连上就断”的抖动） */
    var openedAt = 0;
    /** 连续「连上不到 3s 就断」的次数 */
    var shortFailures = 0;
    /** 连续抖动这么多次就放弃 WS，改用状态轮询（轮询本来就在跑） */
    var MAX_SHORT_FAILURES = 5;

    /**
     * 房主推过来的完整 Room+Game 最新快照。房主被杀 / App 闪退时，
     * 新 ownerToken 对应的加入者用这份快照接盘。内存一份 + localStorage 备份。
     */
    var snapshotCache = null;
    var SNAPSHOT_LS_PREFIX = 'lan_ws_snapshot_';

    /**
     * 联机日志开关（OO-25）。
     *
     * <p>这些日志平时只是噪音，真出问题时却是唯一能看的东西：页面里的 console
     * 由 MainActivity 转到 logcat（tag=WVConsole）。所以不删掉，改成默认关，
     * 排查时在页面控制台执行 {@code LanWs.debug = true} 再重现，logcat 里就能看到全过程。
     */
    var debugLogEnabled = false;

    /**
     * 打一条联机日志；开关关着就什么都不做。
     *
     * @param {string} level 级别，只有 'log' 和 'warn' 两种
     * @param {string} message 文本
     * @param {...*} rest 附带内容（异常、原始报文等），可选
     */
    function lanLog(level, message) {
        if (!debugLogEnabled || typeof console === 'undefined') {
            return;
        }
        var extra = Array.prototype.slice.call(arguments, 2);
        if (extra.length === 0) {
            console[level](message);
            return;
        }
        console[level].apply(console, [message].concat(extra));
    }

    /**
     * 连上房主 WebSocket。
     * @param url 完整 WS URL，例如 ws://192.168.0.55:8890
     * @param cb  收到事件时的回调，可选
     */
    function connect(url, cb) {
        wsUrl = url;
        if (cb) onEventCallback = cb;
        shouldReconnect = true;
        backoff = 1000;
        shortFailures = 0;
        startKeepAlive();
        tryOpen();
        // 锁屏 / 切到后台时浏览器的定时器会被节流，保活 ping 停掉，
        // 服务端 60s 收不到帧就把连接关掉，回前台第一眼就是"掉线重连"。
        // 回前台立刻补一次重连（指数退避也重置），别干等定时器排队。
        if (!bindVisibilityHook()) {
            /* 老引擎没有 visibilitychange，靠定时器兜底即可 */
        }
    }

    var visibilityHooked = false;

    function bindVisibilityHook() {
        if (visibilityHooked || typeof document === 'undefined' || !document.addEventListener) {
            return visibilityHooked;
        }
        visibilityHooked = true;
        document.addEventListener('visibilitychange', function () {
            if (document.hidden) {
                return;
            }
            if (!shouldReconnect || isOpen() || !wsUrl) {
                return;
            }
            lanLog('log', '[LanWs] 回到前台，立刻重连');
            if (reconnectTimer) {
                clearTimeout(reconnectTimer);
                reconnectTimer = null;
            }
            backoff = 1000;
            shortFailures = 0;
            startKeepAlive();
            tryOpen();
        });
        return true;
    }

    /**
     * 保活 + 看门狗。
     *
     * 两个模拟器互连时链路是 guest → 10.0.2.2 → 电脑 → adb forward → 房主模拟器，
     * 中间 NAT 会悄悄回收空闲 TCP（实测约 25s），而浏览器侧 Socket 仍是 OPEN，
     * 收不到 onclose。表现就是「掉线但界面不知道」，60s 后被房主判掉线踢出。
     * 所以：每 15s 发一个 ping，45s 收不到任何回包就主动重连。
     */
    function startKeepAlive() {
        stopKeepAlive();
        lastRecvAt = Date.now();
        pingTimer = setInterval(function () {
            if (!ws || ws.readyState !== WebSocket.OPEN) return;
            if (Date.now() - lastRecvAt > WATCHDOG_MS) {
                lanLog('warn', '[LanWs] 45s 未收到房主消息，强制重连');
                var dead = ws;
                ws = null;
                try { dead.close(); } catch (e) {}
                tryOpen();
                return;
            }
            try {
                ws.send(JSON.stringify({ action: 'ping' }));
            } catch (e) {
                /* 发送失败交给 onclose / 下一轮看门狗 */
            }
        }, PING_INTERVAL_MS);
    }

    function stopKeepAlive() {
        if (pingTimer) { clearInterval(pingTimer); pingTimer = null; }
    }

    /** 真正 new WebSocket 并挂事件 */
    function tryOpen() {
        if (ws) { try { ws.close(); } catch (e) {} ws = null; }
        if (!wsUrl) return;
        try {
            ws = new WebSocket(wsUrl);
            ws.onopen = function () {
                lanLog('log', '[LanWs] 已连接 ' + wsUrl);
                openedAt = Date.now();
                lastRecvAt = Date.now();
                // 只要这次是真连上并稳住了，之前的抖动计数就清零：
                // 不然一整天攒够 5 次偶发断线，会误判成"链路一直抖"而永久停掉推送
                shortFailures = 0;
                backoff = 1000;
                // 连上后自动重发 bind（如果之前发过）
                if (bindRoomId && bindToken) {
                    sendBind();
                }
            };
            ws.onmessage = function (ev) {
                lastRecvAt = Date.now();
                try {
                    var data = JSON.parse(ev.data);
                    handleEvent(data);
                } catch (e) {
                    lanLog('warn', '[LanWs] 消息解析失败:', ev.data, e);
                }
            };
            ws.onclose = function (ev) {
                lanLog('log', '[LanWs] 连接关闭 code=' + (ev && ev.code) + ' reason=' + (ev && ev.reason)
                    + ' clean=' + (ev && ev.wasClean));
                ws = null;
                if (!shouldReconnect) {
                    return;
                }
                // 模拟器互连链路上 WS 可能反复「连上就断」，重连只会一直刷。
                // 连上不到 5s 就断算一次抖动（原来卡 3s，链路稍慢就误判成抖动）；
                // 连续 5 次才放弃 WS，反正客户端每 1s 还在轮询 /state，状态照样实时更新。
                if (openedAt && Date.now() - openedAt < 5000) {
                    shortFailures++;
                } else {
                    shortFailures = 0;
                }
                if (shortFailures >= MAX_SHORT_FAILURES) {
                    shouldReconnect = false;
                    stopKeepAlive();
                    // 推送停了就别再让轮询降频兜底：不然推送没了、轮询又是 4s 一次，
                    // 界面看着就是"卡住不动 / 掉线了"
                    if (typeof S !== 'undefined') {
                        S.soloPush = false;
                    }
                    lanLog('warn', '[LanWs] 连接持续抖动，停止 WS，改用状态轮询');
                }
                scheduleReconnect();

                // 延迟 8 秒：WS 重连 + HTTP state 轮询，如果都还是拿不到 → 房主真死了
                // 等 8 秒是因为 WS 重连有指数退避（最快 1s 最慢 30s），HTTP 轮询每秒一次
                // timer id 必须存下来，disconnect 主动退出时要 clearTimeout 免得误触发
                if (takeoverTimer) clearTimeout(takeoverTimer);
                takeoverTimer = setTimeout(checkHostDeadAndTakeover, 8000);
            };
            ws.onerror = function (e) {
                lanLog('warn', '[LanWs] 错误:', e);
            };
        } catch (e) {
            lanLog('warn', '[LanWs] new WebSocket 失败:', e);
            scheduleReconnect();
        }
    }

    /**
     * 告诉房主"我是这个房间的这个玩家"。
     * 房主收到 bind 后：1) 后续广播只推给这个客户端；2) 如果这个玩家之前掉线了，调 markReconnected。
     */
    function bind(roomId, token, ticket) {
        bindTicket = ticket || null;
        bindRoomId = roomId;
        bindToken = token;
        sendBind();
    }

    /** 实际发 bind 消息（如果还没连上就等 onopen 里自动发） */
    function sendBind() {
        if (!ws || ws.readyState !== WebSocket.OPEN) return;
        ws.send(JSON.stringify({
            action: 'bind',
            roomId: bindRoomId,
            token: bindToken,
            ticket: bindTicket
        }));
        lanLog('log', '[LanWs] bind 发送 room=' + bindRoomId);
    }

    /**
     * 处理房主推过来的事件。
     * 目前接收 {type:'room-state', roomId, data} 和 {type:'room-snapshot', roomId, data}
     */
    function handleEvent(data) {
        if (!data || !data.type) return;
        if (onEventCallback) {
            try { onEventCallback(data); } catch (e) { lanLog('warn', '[LanWs] callback error:', e); }
        }
        if (data.type === 'room-state' && typeof refreshIfCurrentRoom === 'function') {
            refreshIfCurrentRoom(data.roomId);
        }
        if (data.type === 'room-snapshot') {
            snapshotCache = data.data;
            // 存 localStorage 备份（App 被杀后恢复）
            try {
                localStorage.setItem(SNAPSHOT_LS_PREFIX + (data.roomId || ''), JSON.stringify(data.data));
            } catch (e) { /* localStorage 满了就算了 */ }
        }
    }

    /** 指数退避重连：1s → 2s → 4s → ... 上限 30s */
    function scheduleReconnect() {
        if (!shouldReconnect) return;
        if (reconnectTimer) clearTimeout(reconnectTimer);
        reconnectTimer = setTimeout(function () {
            lanLog('log', '[LanWs] 重连尝试（间隔 ' + backoff + 'ms）');
            tryOpen();
            backoff = Math.min(backoff * 2, 30000);
        }, backoff);
    }

    /** 主动断开（退出房间、离开页面时调，不再重连） */
    function disconnect() {
        shouldReconnect = false;
        stopKeepAlive();
        if (reconnectTimer) { clearTimeout(reconnectTimer); reconnectTimer = null; }
        // 关键：主动退出房间必须清掉 8 秒接盘定时器，
        // 不然玩家点"返回首页"后过 8 秒还会偷偷发 becomeOwner 请求
        if (takeoverTimer) { clearTimeout(takeoverTimer); takeoverTimer = null; }
        if (ws) { try { ws.close(); } catch (e) {} ws = null; }
    }

    /** 当前是否连着 */
    function isOpen() { return ws && ws.readyState === WebSocket.OPEN; }

    /**
     * WS 断开后 8 秒调用：检查房主是不是真死了。
     * 如果是 + 我是新 owner → 启动本地房主模式接盘。
     *
     * @param {boolean=} skipStateCheck 跳过 HTTP state 拉取（主动退出房间时调用，直接判断）
     */
    async function checkHostDeadAndTakeover(skipStateCheck) {
        // 1) 先看看 WS 有没有在 8 秒内自己重连上
        if (isOpen()) {
            lanLog('log', '[LanWs] 8 秒内重连成功，房主没死');
            return;
        }
        // 2) 拉一次 state（房主还活着的话 HTTP 应该能通）
        if (!skipStateCheck && bindRoomId) {
            var httpAlive = false;
            try {
                var response = await fetch('/api/rooms/' + bindRoomId + '/state?token=' + (bindToken || '') + '&ticket=' + encodeURIComponent(bindTicket || ''));
                if (response.ok) httpAlive = true;
            } catch (e) { /* fetch 失败说明连不上 */ }
            if (httpAlive) {
                lanLog('log', '[LanWs] HTTP state 能拉到，房主没死，不用接盘');
                return;
            }
        }
        // 3) 恢复 snapshot — 内存里没有就从 localStorage 拿备份
        var snap = snapshotCache;
        if (!snap && bindRoomId) {
            try {
                var raw = localStorage.getItem(SNAPSHOT_LS_PREFIX + bindRoomId);
                if (raw) snap = JSON.parse(raw);
            } catch (e) {}
        }
        if (!snap || !snap.gameActive) {
            lanLog('log', '[LanWs] 没有有效 snapshot，放弃接盘');
            return;
        }
        // 4) 我是不是新的 owner？
        var myToken = bindToken || (typeof S !== 'undefined' && S.token) || null;
        if (!myToken || snap.ownerToken !== myToken) {
            lanLog('log', '[LanWs] 我不是新 owner（我=' + myToken + ', owner=' + snap.ownerToken + '），不接盘');
            return;
        }
        // 5) 调 Java 层 becomeOwner — 让 LocalServer 停止转发、加载 snapshot、对外提供本地游戏
        lanLog('warn', '[LanWs] 房主已死，我是新 owner，启动本地房主模式接盘 room=' + bindRoomId);
        try {
            var resp = await fetch('/api/local/becomeOwner', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    roomId: bindRoomId,
                    token: myToken,
                    snapshot: snap
                })
            });
            var result = await resp.json();
            if (result && result.ok) {
                // 断开 WS，因为现在我是房主了，不再需要加入者 WS
                disconnect();
                if (typeof toast === 'function') toast('房主已离线，已自动接管牌局', false);
                // 刷新前端状态 — 现在我是房主，页面应该能正常操作了
                if (typeof refreshIfCurrentRoom === 'function') {
                    refreshIfCurrentRoom(bindRoomId);
                }
            } else {
                lanLog('warn', '[LanWs] becomeOwner 返回失败:', result);
            }
        } catch (e) {
            lanLog('warn', '[LanWs] becomeOwner 调用异常:', e);
        }
    }

    /** 主动退出房间时清 snapshot（防止下次进来误接盘） */
    function clearSnapshot() {
        snapshotCache = null;
        if (bindRoomId) {
            try { localStorage.removeItem(SNAPSHOT_LS_PREFIX + bindRoomId); } catch (e) {}
        }
    }

    return {
        connect: connect,
        bind: bind,
        disconnect: disconnect,
        isOpen: isOpen,
        /** 调试面板用：把连接状态一次性摊开，出问题不用再猜是没连上还是没收到推送 */
        stats: function () {
            return {
                open: !!isOpen(),
                url: wsUrl || '',
                roomId: bindRoomId || '',
                openedAt: openedAt || 0,
                lastRecvAt: lastRecvAt || 0,
                shortFailures: shortFailures || 0,
                reconnect: !!shouldReconnect,
                now: Date.now()
            };
        },
        getSnapshot: function () { return snapshotCache; },
        restoreSnapshot: function () {
            if (!bindRoomId) return null;
            try {
                var raw = localStorage.getItem(SNAPSHOT_LS_PREFIX + bindRoomId);
                return raw ? JSON.parse(raw) : null;
            } catch (e) { return null; }
        },
        clearSnapshot: clearSnapshot,
        set onEvent(cb) { onEventCallback = cb; },
        /** 联机日志开关（OO-25）：排查时置 true，logcat 里就能看到重连、接盘全过程 */
        get debug() { return debugLogEnabled; },
        set debug(on) { debugLogEnabled = !!on; }
    };
})();

