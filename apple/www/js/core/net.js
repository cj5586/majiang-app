/* 青岛麻将 · 接口：统一 fetch 封装（后端统一返回 {success,data,message}） */
'use strict';

/**
 * API 基地址。单机 / 房主模式下为空（同源 fetch 127.0.0.1:8888）；
 * LAN 加入者模式下设为 "http://房主IP:8888"，所有请求打到房主的权威服务器。
 * 初始值为空字符串，页面加载时走同源，切 LAN 加入者时重设。
 */
var apiBase = '';

/** 浏览器版设备 token 的落盘键（扫码进房走的就是这条路） */
var BROWSER_DEVICE_TOKEN_KEY = 'mj_browser_device_token';

/**
 * 取本机设备 token（Android 壳通过 MajiangNative 暴露）。
 *
 * 联机加入时房主的服务器就是 API 服务端，它拿到的 deviceIdentity 是「房主自己」的。
 * 加入者必须把自己的 token 带在请求体里，否则会被当成房主本人（同一个 token 直接命中
 * 已在座的房主，永远占不到新座位）。
 *
 * <p>扫码进房时页面是拿浏览器打开的，没有 MajiangNative——以前这里直接返回空串，
 * 服务端就退回「房主自己的 deviceIdentity」，扫码那人等于顶着房主的身份进桌，
 * 座位和分数都被接管。所以浏览器里必须自己造一个身份：随机一次、落 localStorage，
 * 刷新后还是同一个人（不落盘的话每刷新一次就多占一个座）。
 */
function myDeviceToken() {
    try {
        var bridge = window.MajiangNative;
        if (bridge && bridge.getDeviceToken) {
            var info = JSON.parse(bridge.getDeviceToken());
            if (info && info.deviceToken) {
                return info.deviceToken;
            }
        }
    } catch (error) {
        /* 忽略：桥接对象在浏览器里本来就不存在，往下走浏览器身份 */
    }
    try {
        var stored = localStorage.getItem(BROWSER_DEVICE_TOKEN_KEY);
        if (stored) {
            return stored;
        }
    } catch (error) {
        /* 隐私模式下读不到，退回临时身份（刷新会换人，可接受） */
    }
    var browserToken = 'web-' + Date.now().toString(36) + '-'
        + Math.random().toString(36).slice(2, 10);
    try {
        localStorage.setItem(BROWSER_DEVICE_TOKEN_KEY, browserToken);
    } catch (error) {
        /* 存不了就只为这一次请求用 */
    }
    return browserToken;
}

async function api(path, options) {
    options = options || {};
    var url = (path && path.indexOf('http') === 0) ? path : (apiBase + path);
    var init = {method: options.method || 'GET', headers: {}};
    if (options.body !== undefined) {
        init.method = 'POST';
        // 必须带上 charset：服务端若按 Content-Type 里的字符集解码 body，
        // 缺省时可能退回 US-ASCII，中文昵称会直接变成 U+FFFD（不可逆）。
        init.headers['Content-Type'] = 'application/json; charset=UTF-8';
        init.body = JSON.stringify(options.body);
    }
    /*
     * 超时保险：老手机 + 局域网抖动时，fetch 有可能一直挂着不 resolve 也不 reject。
     * 出牌走的是 act()，那里用 S.busy 挡住并发请求——请求一挂住，S.busy 就永远不复位，
     * 之后每一次点牌都会被当成「上一个动作还没回来」丢掉，表现就是「打不出去牌」。
     */
    var timeout = options.timeout == null ? 10000 : options.timeout;
    var timedOut = false;
    var timer = 0;
    var ctrl = null;
    var race = null;
    if (timeout > 0) {
        if (typeof AbortController === 'function') {
            ctrl = new AbortController();
            init.signal = ctrl.signal;
        }
        race = new Promise(function (_, reject) {
            timer = setTimeout(function () {
                timedOut = true;
                if (ctrl) { try { ctrl.abort(); } catch (error) {} }
                reject(new Error('网络超时，请重试'));
            }, timeout);
        });
    }
    try {
        var res = await (race ? Promise.race([fetch(url, init), race]) : fetch(url, init));
        var json;
        try {
            json = await res.json();
        } catch (error) {
            throw new Error('服务器返回异常');
        }
        if (!json.success) {
            throw new Error(json.message || '操作失败');
        }
        return json.data;
    } catch (error) {
        if (timedOut) {
            throw new Error('网络超时，请重试');
        }
        throw error;
    } finally {
        if (timer) {
            clearTimeout(timer);
        }
    }
}
