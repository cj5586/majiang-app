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
        tryOpen();
    }

    /** 真正 new WebSocket 并挂事件 */
    function tryOpen() {
        if (ws) { try { ws.close(); } catch (e) {} ws = null; }
        if (!wsUrl) return;
        try {
            ws = new WebSocket(wsUrl);
            ws.onopen = function () {
                console.log('[LanWs] 已连接 ' + wsUrl);
                // 连上后自动重发 bind（如果之前发过）
                if (bindRoomId && bindToken) {
                    sendBind();
                }
            };
            ws.onmessage = function (ev) {
                try {
                    var data = JSON.parse(ev.data);
                    handleEvent(data);
                } catch (e) {
                    console.warn('[LanWs] 消息解析失败:', ev.data, e);
                }
            };
            ws.onclose = function () {
                console.log('[LanWs] 连接关闭');
                ws = null;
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
