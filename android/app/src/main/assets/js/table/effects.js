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
    // 游标不能拿数组长度当锚：服务端的日志是**固定长度的滑动窗口**（见 Game.log，
    // 满了就从头上摘一条），长度一到上限就不动了，于是 from 永远等于上限，
    // 循环空转，报牌和碰杠胡的音效统统停摆——一局打到三十几手、日志攒满之后
    // 就再也听不见念牌，正是这个原因。
    // 改成记住「上一轮最后一条」这句原文，每一轮在数组里从后往前找它，
    // 找到就从它后面接着念。窗口怎么滑，只要它还在这 300 条里，就接得上。
    // 找不到（刚进桌、刚重连、重开一局、日志被裁掉了）就只念最后一条，
    // 免得一次把整份历史全飘出来。
    var from = logs.length - 1;
    if (logCursor.last) {
        for (var j = logs.length - 1; j >= 0; j--) {
            if (logs[j] === logCursor.last) {
                from = j + 1;
                break;
            }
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
