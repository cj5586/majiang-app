/* 青岛麻将 · 接口：统一 fetch 封装（后端统一返回 {success,data,message}） */
'use strict';

async function api(path, options) {
    options = options || {};
    var init = {method: options.method || 'GET', headers: {}};
    if (options.body !== undefined) {
        init.method = 'POST';
        init.headers['Content-Type'] = 'application/json';
        init.body = JSON.stringify(options.body);
    }
    var res = await fetch(path, init);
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
