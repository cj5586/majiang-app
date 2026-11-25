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
    /** 是否允许重连（disconnect 时设 false 彻底停） */
    var shouldReconnect = true;
    /** 收到事件时调用的外部回调 */
    var onEventCallback = null;
    /** 保活定时器：模拟器之间的 NAT / 端口转发会静默回收空闲长连接，必须定期发小包 */
    var pingTimer = null;
    /** 最近一次收到房主任何消息的时间（看门狗用） */
    var lastRecvAt = 0;
    /** 保活间隔：15s。小于 emulator NAT 的 ~25s 空闲回收时间 */
    var PING_INTERVAL_MS = 15000;
    /** 超过 45s 一个包都没收到 → 认为连接已被中间层静默掐断，强制重连 */
    var WATCHDOG_MS = 45000;
    /** 本次连接建立的时间（判断是不是“连上就断”的抖动） */
    var openedAt = 0;
    /** 连续「连上不到 3s 就断」的次数 */
    var shortFailures = 0;
    /** 连续抖动这么多次就放弃 WS，改用状态轮询（轮询本来就在跑） */
    var MAX_SHORT_FAILURES = 5;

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
                console.warn('[LanWs] 45s 未收到房主消息，强制重连');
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
                console.log('[LanWs] 已连接 ' + wsUrl);
                openedAt = Date.now();
                lastRecvAt = Date.now();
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
                    console.warn('[LanWs] 消息解析失败:', ev.data, e);
                }
            };
            ws.onclose = function (ev) {
                console.log('[LanWs] 连接关闭 code=' + (ev && ev.code) + ' reason=' + (ev && ev.reason)
                    + ' clean=' + (ev && ev.wasClean));
                ws = null;
                if (!shouldReconnect) {
                    return;
                }
                // 模拟器互连链路上 WS 可能反复「连上就断」，重连只会一直刷。
                // 连上不到 3s 就断算一次抖动；连续 5 次就放弃 WS，
                // 反正客户端每 1s 还在轮询 /state，状态照样实时更新。
                if (openedAt && Date.now() - openedAt < 3000) {
                    shortFailures++;
                } else {
                    shortFailures = 0;
                }
                if (shortFailures >= MAX_SHORT_FAILURES) {
                    shouldReconnect = false;
                    stopKeepAlive();
                    console.warn('[LanWs] 连接持续抖动，停止 WS，改用状态轮询');
                    return;
                }
                scheduleReconnect();
            };
            ws.onerror = function (e) {
                console.warn('[LanWs] 错误:', e);
            };
        } catch (e) {
            console.warn('[LanWs] new WebSocket 失败:', e);
            scheduleReconnect();
        }
    }

    /**
     * 告诉房主"我是这个房间的这个玩家"。
     * 房主收到 bind 后：1) 后续广播只推给这个客户端；2) 如果这个玩家之前掉线了，调 markReconnected。
     */
    function bind(roomId, token) {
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
            token: bindToken
        }));
        console.log('[LanWs] bind 发送 room=' + bindRoomId);
    }

    /**
     * 处理房主推过来的事件。
     * 目前只接收 {type:'room-state', roomId, data} — 房主把完整房间状态广播过来，
     * 客户端收到后：1) 如果当前正在玩的就是这个房间，立即 fetch /api/rooms/{id}/state
     * 补最新状态（引擎可能有中间状态）；2) 简单点也可以直接用广播过来的 state 更新 UI。
     */
    function handleEvent(data) {
        if (!data || !data.type) return;
        if (onEventCallback) {
            try { onEventCallback(data); } catch (e) { console.warn('[LanWs] callback error:', e); }
        }
        // 默认行为：收到 room-state 就触发一次刷新
        if (data.type === 'room-state' && typeof refreshIfCurrentRoom === 'function') {
            refreshIfCurrentRoom(data.roomId);
        }
    }

    /** 指数退避重连：1s → 2s → 4s → ... 上限 30s */
    function scheduleReconnect() {
        if (!shouldReconnect) return;
        if (reconnectTimer) clearTimeout(reconnectTimer);
        reconnectTimer = setTimeout(function () {
            console.log('[LanWs] 重连尝试（间隔 ' + backoff + 'ms）');
            tryOpen();
            backoff = Math.min(backoff * 2, 30000);
        }, backoff);
    }

    /** 主动断开（退出房间、离开页面时调，不再重连） */
    function disconnect() {
        shouldReconnect = false;
        stopKeepAlive();
        if (reconnectTimer) { clearTimeout(reconnectTimer); reconnectTimer = null; }
        if (ws) { try { ws.close(); } catch (e) {} ws = null; }
    }

    /** 当前是否连着 */
    function isOpen() { return ws && ws.readyState === WebSocket.OPEN; }

    return {
        connect: connect,
        bind: bind,
        disconnect: disconnect,
        isOpen: isOpen,
        set onEvent(cb) { onEventCallback = cb; }
    };
})();
