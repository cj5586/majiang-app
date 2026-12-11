/* 青岛麻将 · 蓝牙一对一联机：开房 / 连接 / 加入 */
'use strict';

/**
 * 蓝牙一对一：两台手机先在系统设置里配对，这里只负责「谁当房主、连哪台」。
 *
 * <p>房主：建一个普通联机房间 → 让原生层在当前房间上开 RFCOMM 服务 → 进大厅等人。
 * 加入者：原生层连上房主的蓝牙 → 问出房主当前房间号 → 照常调用 /api/rooms/join。
 *
 * <p>加入者连上后，前端所有 /api/* 仍然打到本机 127.0.0.1，
 * 由 LocalServer 自动经蓝牙转发给房主，所以 apiBase 保持空串即可。
 */

/** 面板是否已建好（动态插到 body 末尾，和别的弹窗一样避开层级问题） */
var btModalInited = false;
/** 防止连点：一次蓝牙建链要几百毫秒到几秒 */
var btBusy = false;

function openBtPanel() {
    var bridge = window.MajiangNative;
    if (!bridge || !bridge.btList) {
        toast('当前不是 Android 端，蓝牙对战不可用', true);
        return;
    }
    ensureBtModal();
    $('btHint').textContent = '蓝牙不需要 WiFi。两台手机先在系统里配对，房主点「我当房主」，另一方点「连朋友手机」。';
    $('btDevices').innerHTML = '';
    hide($('btDevices'));
    $('btHostBtn').disabled = false;
    $('btJoinBtn').disabled = false;
    show($('btModal'));
}

function closeBtPanel() {
    if (btModalInited) {
        hide($('btModal'));
    }
}

function ensureBtModal() {
    if (btModalInited) {
        return;
    }
    btModalInited = true;
    var wrap = document.createElement('div');
    wrap.className = 'modal hidden';
    wrap.id = 'btModal';
    wrap.innerHTML = ''
        + '<div class="modal-mask" id="btCloseMask"></div>'
        + '<div class="modal-card confirm-card">'
        + '  <header class="modal-head"><h2>蓝牙对战</h2></header>'
        + '  <div class="modal-body">'
        + '    <p class="confirm-text" id="btHint"></p>'
        + '    <div class="bt-devices hidden" id="btDevices"></div>'
        + '  </div>'
        + '  <footer class="modal-foot">'
        + '    <button class="btn ghost" id="btCloseBtn" type="button">关闭</button>'
        + '    <button class="btn" id="btJoinBtn" type="button">连朋友手机</button>'
        + '    <button class="btn gold" id="btHostBtn" type="button">我当房主</button>'
        + '  </footer>'
        + '</div>';
    document.body.appendChild(wrap);

    $('btCloseMask').addEventListener('click', closeBtPanel);
    $('btCloseBtn').addEventListener('click', closeBtPanel);
    $('btHostBtn').addEventListener('click', btHostFlow);
    $('btJoinBtn').addEventListener('click', btJoinFlow);
}

/** 房主：建房间 + 开蓝牙服务，然后进大厅 */
async function btHostFlow() {
    var bridge = window.MajiangNative;
    if (btBusy) {
        return;
    }
    btBusy = true;
    $('btHostBtn').disabled = true;
    $('btHint').textContent = '正在开蓝牙房间...';
    try {
        var name = ($('inputName').value || '').trim().slice(0, 8) || '玩家';
        $('inputName').value = name;
        saveProfile();
        // 房主自己走本机服务
        apiBase = '';
        var me = myProfileBrief();
        var data = await api('/api/rooms', {
            body: {
                playerName: name,
                roomName: name + ' 的蓝牙局',
                mode: 'lan',
                settings: loadSettings(),
                avatar: me.avatar,
                title: me.title,
                vip: me.vip
            }
        });
        var res = bridge.btHostStart(data.roomId);
        var info = {};
        try {
            info = JSON.parse(res) || {};
        } catch (e) {
            info = {};
        }
        if (!info.ok) {
            throw new Error(info.msg || '蓝牙开房失败');
        }
        closeBtPanel();
        $('homeMsg').textContent = '蓝牙房间已开 · 房间号 ' + data.roomId
            + '，让朋友配对后点「连朋友手机」';
        enterRoom(data.roomId, data.token, data.ticket);
    } catch (e) {
        $('btHint').textContent = (e && e.message) ? e.message : '蓝牙开房失败';
    } finally {
        btBusy = false;
        if (btModalInited) {
            $('btHostBtn').disabled = false;
        }
    }
}

/** 加入者：已配对只有一台 → 自动连；多台才让用户选 */
function btJoinFlow() {
    var bridge = window.MajiangNative;
    var list;
    try {
        list = JSON.parse(bridge.btList()) || {};
    } catch (e) {
        list = {};
    }
    if (!list.ok) {
        if (list.needEnable) {
            $('btHint').textContent = '蓝牙没开，请先在系统里打开蓝牙，再点一次「连朋友手机」。';
        } else {
            $('btHint').textContent = list.msg || '读取蓝牙列表失败';
        }
        return;
    }
    var devices = list.devices || [];
    if (!devices.length) {
        hide($('btDevices'));
        $('btHint').textContent = '系统里还没有配对的手机。请先到 设置 → 蓝牙 配对房主的手机，再回来连接。';
        return;
    }
    // 只有一台已配对设备 —— 直接连，不用让用户点
    if (devices.length === 1) {
        hide($('btDevices'));
        $('btHint').textContent = '已配对只有一台，自动连接 ' + (devices[0].name || '设备') + '...';
        btConnectAndJoin(devices[0].address, devices[0].name);
        return;
    }
    // 多台已配对 —— 让用户选
    var box = $('btDevices');
    var html = '<p class="bt-device-tip">选择房主的手机（共 ' + devices.length + ' 台已配对）：</p>';
    for (var deviceIndex = 0; deviceIndex < devices.length; deviceIndex++) {
        html += '<button class="bt-device" type="button" data-addr="' + escapeHtml(devices[deviceIndex].address) + '">'
            + '<b>' + escapeHtml(devices[deviceIndex].name || '未知设备') + '</b>'
            + '<span>' + escapeHtml(devices[deviceIndex].address || '') + '</span>'
            + '</button>';
    }
    box.innerHTML = html;
    show(box);
    var btns = box.querySelectorAll('.bt-device');
    for (var deviceButtonIndex = 0; deviceButtonIndex < btns.length; deviceButtonIndex++) {
        btns[deviceButtonIndex].addEventListener('click', function () {
            btConnectAndJoin(this.getAttribute('data-addr'), this.querySelector('b').textContent);
        });
    }
    $('btHint').textContent = '已配对多台，选一台房主的手机。连不上就确认房主已经点了「我当房主」。';
}

/** 加入者：连上指定蓝牙设备，问出房间号后加入 */
async function btConnectAndJoin(address, name) {
    var bridge = window.MajiangNative;
    if (btBusy || !address) {
        return;
    }
    btBusy = true;
    var btns = document.querySelectorAll('#btDevices .bt-device');
    for (var disableIndex = 0; disableIndex < btns.length; disableIndex++) {
        btns[disableIndex].disabled = true;
    }
    $('btHint').textContent = '正在连接 ' + (name || address) + '...';
    try {
        var res = JSON.parse(bridge.btConnect(address) || '{}');
        if (!res.ok) {
            throw new Error(res.msg || '连不上对方');
        }
        var infoRes = JSON.parse(bridge.btInfo() || '{}');
        if (!infoRes.ok) {
            throw new Error(infoRes.msg || '房主还没开房间');
        }
        var roomId = infoRes.info && infoRes.info.roomId;
        if (!roomId) {
            throw new Error('房主还没创建蓝牙房间，请让房主先点「我当房主」');
        }
        // 默认名字加设备后缀，保证两台手机默认名不一样（"玩家A"/"玩家B"）
        var rawName = ($('inputName').value || '').trim().slice(0, 8);
        if (!rawName || rawName === '玩家') {
            rawName = '玩家' + (name ? name.charAt(0) : '');
        }
        var myName = rawName;
        $('inputName').value = myName;
        saveProfile();
        // 所有 /api/* 由本机 LocalServer 经蓝牙转发给房主
        apiBase = '';
        var brief = myProfileBrief();
        var joinData = await api('/api/rooms/join', {
            body: {
                roomId: roomId, playerName: myName, deviceToken: myDeviceToken(),
                avatar: brief.avatar, title: brief.title, vip: brief.vip
            }
        });
        // 保存蓝牙会话 → 杀进程/切后台后回来自动重连
        try {
            localStorage.setItem('__bt_session', JSON.stringify({
                address: address, roomId: roomId, token: joinData.token, ticket: joinData.ticket, name: myName
            }));
        } catch (e) {}
        closeBtPanel();
        enterRoom(roomId, joinData.token);
        // 绑定座位：房主那边才知道这个蓝牙连接对应哪一家，断开后能把座位标记掉线
        try {
            bridge.btBind(roomId, joinData.token);
        } catch (ignore) {
            // 忽略
        }
        toast('已通过蓝牙加入 ' + roomId);
    } catch (e) {
        if (bridge.btDisconnect) {
            try {
                bridge.btDisconnect();
            } catch (ignore) {
                // 忽略
            }
        }
        $('btHint').textContent = (e && e.message) ? e.message : '蓝牙加入失败';
        for (var restoreIndex = 0; restoreIndex < btns.length; restoreIndex++) {
            btns[restoreIndex].disabled = false;
        }
    } finally {
        btBusy = false;
    }
}

/** 房主推来的状态变化：立刻拉一次，不用等下一轮轮询 */
window.__btEvent = function (json) {
    try {
        var evt = JSON.parse(json);
        if (!evt) return;
        // room-state → 触发 HTTP 轮询刷新
        if (evt.type === 'room-state' && typeof refreshIfCurrentRoom === 'function') {
            refreshIfCurrentRoom(evt.roomId);
            return;
        }
        // room-snapshot → 存 localStorage（房主被杀后加入者接盘用）
        if (evt.type === 'room-snapshot' && evt.data) {
            try {
                localStorage.setItem(
                    '__bt_snap_' + (evt.roomId || ''),
                    JSON.stringify(evt.data)
                );
            } catch (e) { /* 满了就算了 */ }
            return;
        }
    } catch (e) {
        // 忽略
    }
};

/** 蓝牙意外断开：自动重连（最多 3 次） */
var btReconnectCount = 0;
var btReconnectTimer = 0;

window.__btDisconnected = function (reason) {
    if (!S.roomId) {
        toast(reason || '蓝牙连接已断开', true);
        return;
    }
    toast(reason || '蓝牙连接已断开，正在重连...', false);
    // 清掉当前房间状态 → 重连成功后 enterRoom 会重新拉
    S.roomId = null;
    S.token = null;
    // 重连（最多 3 次，间隔 2 秒）
    btReconnectCount = 0;
    btTryReconnect();
};

function btTryReconnect() {
    if (btReconnectCount >= 3) {
        // BUG-126：原来这里调的 hideRoom() 全工程从来没定义过，bt.js 又是 'use strict'，
        // 执行到这里直接抛 ReferenceError，后面的收尾一行都跑不到：页面停在蓝牙面板、
        // 按钮还是 disabled，只能强杀 App。改成走已有的回首页入口 —— 它会一并停蓝牙、
        // 清掉座位与轮询，回到首页可以重新连。
        localStorage.removeItem('__bt_session');
        leaveToHome('蓝牙重连失败，请回首页重新连接');
        return;
    }
    btReconnectCount++;
    btReconnectTimer = setTimeout(function () {
        try {
            var bridge = window.MajiangNative;
            var saved = localStorage.getItem('__bt_session');
            if (!saved) { btTryReconnect(); return; }
            var sess = JSON.parse(saved);
            var res = JSON.parse(bridge.btConnect(sess.address) || '{}');
            if (!res.ok) { btTryReconnect(); return; }
            // 重连成功 → 重新 enterRoom（token 可能还有效）
            S.roomId = sess.roomId;
            S.token = sess.token;
            S.ticket = sess.ticket || null;
            apiBase = '';
            toast('蓝牙已重连', false);
            enterRoom(sess.roomId, sess.token, sess.ticket);
            btReconnectCount = 0;
        } catch (e) {
            btTryReconnect();
        }
    }, 2000);
}

/** 首页加载时：如果上次蓝牙会话还在 → 自动恢复 */
window.btAutoRestore = function () {
    try {
        var saved = localStorage.getItem('__bt_session');
        if (!saved) return false;
        var sess = JSON.parse(saved);
        if (!sess.address || !sess.roomId) return false;
        var bridge = window.MajiangNative;
        if (!bridge || !bridge.btConnect) return false;
        var res = JSON.parse(bridge.btConnect(sess.address) || '{}');
        if (!res.ok) return false;
        S.roomId = sess.roomId;
        S.token = sess.token;
        S.ticket = sess.ticket || null;
        apiBase = '';
        enterRoom(sess.roomId, sess.token, sess.ticket);
        toast('已自动恢复蓝牙连接', false);
        return true;
    } catch (e) {
        return false;
    }
};
