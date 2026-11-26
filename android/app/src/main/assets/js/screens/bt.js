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
        var name = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
        $('inputName').value = name;
        saveProfile();
        // 房主自己走本机服务
        apiBase = '';
        var data = await api('/api/rooms', {
            body: {
                playerName: name,
                roomName: name + ' 的蓝牙局',
                mode: 'lan',
                settings: loadSettings()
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
        enterRoom(data.roomId, data.token);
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
    for (var i = 0; i < devices.length; i++) {
        html += '<button class="bt-device" type="button" data-addr="' + escapeHtml(devices[i].address) + '">'
            + '<b>' + escapeHtml(devices[i].name || '未知设备') + '</b>'
            + '<span>' + escapeHtml(devices[i].address || '') + '</span>'
            + '</button>';
    }
    box.innerHTML = html;
    show(box);
    var btns = box.querySelectorAll('.bt-device');
    for (var k = 0; k < btns.length; k++) {
        btns[k].addEventListener('click', function () {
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
    for (var i = 0; i < btns.length; i++) {
        btns[i].disabled = true;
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
        var myName = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
        $('inputName').value = myName;
        saveProfile();
        // 所有 /api/* 由本机 LocalServer 经蓝牙转发给房主
        apiBase = '';
        var joinData = await api('/api/rooms/join', {
            body: {roomId: roomId, playerName: myName, deviceToken: myDeviceToken()}
        });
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
        for (var j = 0; j < btns.length; j++) {
            btns[j].disabled = false;
        }
    } finally {
        btBusy = false;
    }
}

/** 房主推来的状态变化：立刻拉一次，不用等下一轮轮询 */
window.__btEvent = function (json) {
    try {
        var evt = JSON.parse(json);
        if (evt && evt.roomId && typeof refreshIfCurrentRoom === 'function') {
            refreshIfCurrentRoom(evt.roomId);
        }
    } catch (e) {
        // 忽略
    }
};

/** 蓝牙意外断开 */
window.__btDisconnected = function (reason) {
    if (!S.roomId) {
        return;
    }
    toast(reason || '蓝牙连接已断开', true);
    $('lobbyMsg') && ($('lobbyMsg').textContent = reason || '蓝牙连接已断开');
};
