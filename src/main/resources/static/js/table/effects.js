/* 青岛麻将 · 现场感：关键事件飘字、对局日志、摸牌追踪 */
'use strict';

/** 只在桌子中间飘一下的关键事件（牌局跑得快，碰杠扭花胡得看得见） */
var EVENT_RE = /胡|杠|碰|吃|扭|花|荒庄|流局|抢杠/;
var logCursor = { len: -1, last: '' };

function pushEvent(text) {
    var box = $('evtBox');
    if (!box) {
        return;
    }
    var d = document.createElement('div');
    d.className = 'evt';
    d.textContent = text;
    box.appendChild(d);
    while (box.children.length > 3) {
        box.removeChild(box.firstChild);
    }
    setTimeout(function () {
        if (d.parentNode) {
            d.parentNode.removeChild(d);
        }
    }, 2400);
}

function flashEvents(view) {
    var logs = view.logs || [];
    if (!logs.length) {
        logCursor.len = 0;
        logCursor.last = '';
        return;
    }
    var lastLine = logs[logs.length - 1];
    if (logCursor.len === logs.length && logCursor.last === lastLine) {
        return;
    }
    // 刚进桌/刚重连/开新局：只从最后一条开始，不要把整份历史全飘出来
    var from = (logCursor.len < 0 || logs.length < logCursor.len)
        ? logs.length - 1 : logCursor.len;
    for (var i = Math.max(0, from); i < logs.length; i++) {
        var line = logs[i] || '';
        if (EVENT_RE.test(line)) {
            pushEvent(line);
        }
    }
    logCursor.len = logs.length;
    logCursor.last = lastLine;
}

function renderLogs(view) {
    var logs = view.logs || [];
    var start = Math.max(0, logs.length - 120);
    var html = '';
    for (var i = start; i < logs.length; i++) {
        var line = logs[i] || '';
        var hl = /胡|杠|扭|开花|抢杠/.test(line) ? ' hl' : '';
        html += '<div class="l' + hl + '">' + escapeHtml(line) + '</div>';
    }
    var box = $('logs');
    box.innerHTML = html;
    if ($('logDrawer').classList.contains('open')) {
        box.scrollTop = box.scrollHeight;
    }
}
