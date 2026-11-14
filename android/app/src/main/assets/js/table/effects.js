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
    if (logs.length === logCursor.len) {
        // 服务端日志只留最近 300 条：满了以后长度不再变，整体往前挤。
        // 这时候按长度算差分会以为没有新行，报牌声就一局再也不响（直到开新局日志清空）。
        // 所以改成按上一行内容定位：找到它现在的位置，从它后面接着念。
        from = -1;
        if (logCursor.last) {
            for (var k = logs.length - 1; k >= 0; k--) {
                if (logs[k] === logCursor.last) {
                    from = k + 1;
                    break;
                }
            }
        }
        // 上一行已经被挤出去了：只念最新的一条，补上缺口
        if (from < 0) {
            from = logs.length - 1;
        }
        if (from >= logs.length) {
            return;
        }
    }
    for (var i = Math.max(0, from); i < logs.length; i++) {
        var line = logs[i] || '';
        if (EVENT_RE.test(line)) {
            pushEvent(line);
        }
        // 对手和电脑的动作没有按钮可点，声音只能跟着日志走；
        // 出牌、摸牌不飘字，但牌名要念、桌子要响，所以不套 EVENT_RE 的条件
        sfxForLog(line);
    }
    logCursor.len = logs.length;
    logCursor.last = lastLine;
}

/**
 * 点了胡之后在牌桌中央放一束烟花。
 *
 * <p>粒子是临时插进 DOM 的，CSS 动画跑完（约 1.4 秒）自己删掉，
 * 不占常驻节点；结算面板等这束烟花放完再弹出来，所以调用方要记下
 * 一个截止时间（见 bind.js 的 fireworkUntil）。
 */
function playFirework() {
    var host = document.querySelector('.table-shell');
    if (!host) {
        return;
    }
    var box = document.createElement('div');
    box.className = 'firework';
    var colors = ['#ffd960', '#ff9a3c', '#7ce7ff', '#ff7ad9', '#b9ff7c', '#fff6c8'];
    var total = 32;
    for (var i = 0; i < total; i++) {
        var p = document.createElement('i');
        var ang = (360 / total) * i + (Math.random() * 10 - 5);
        var dist = 90 + Math.random() * 120;
        p.style.setProperty('--ang', ang.toFixed(1) + 'deg');
        p.style.setProperty('--dist', dist.toFixed(0) + 'px');
        p.style.setProperty('--clr', colors[i % colors.length]);
        p.style.animationDelay = (Math.random() * .12).toFixed(2) + 's';
        box.appendChild(p);
    }
    host.appendChild(box);
    setTimeout(function () {
        if (box.parentNode) {
            box.parentNode.removeChild(box);
        }
    }, 1500);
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
