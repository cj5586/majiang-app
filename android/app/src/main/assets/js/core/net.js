/* 青岛麻将 · 接口：统一 fetch 封装（后端统一返回 {success,data,message}） */
'use strict';

/**
 * API 基地址。单机 / 房主模式下为空（同源 fetch 127.0.0.1:8888）；
 * LAN 加入者模式下设为 "http://房主IP:8888"，所有请求打到房主的权威服务器。
 * 初始值为空字符串，页面加载时走同源，切 LAN 加入者时重设。
 */
var apiBase = '';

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
    var res = await fetch(url, init);
    var json;
    try {
        json = await res.json();
    } catch (e) {
        throw new Error('服务器返回异常');
    }
    if (!json.success) {
        throw new Error(json.message || '操作失败');
    }
    return json.data;
}
