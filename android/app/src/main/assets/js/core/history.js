/* 青岛麻将 · 最近战绩：打完的牌局记到本机文件（local-history.json），localStorage 兜底 */
'use strict';

var HISTORY_KEY = 'mj_history_v1';
var HISTORY_MAX = 50;
/* 战绩也存服务端一份：跟设置、皮肤一样，localStorage 按端口分，端口一变就没了 */
var HISTORY_API = '/api/local/history';

/** 从服务端读战绩，失败回退 localStorage */
async function loadHistory() {
    try {
        var saved = await api(HISTORY_API);
        if (Array.isArray(saved)) {
            // 服务端是权威来源：顺手把 localStorage 也补上，断网时还能看
            try {
                localStorage.setItem(HISTORY_KEY, JSON.stringify(saved));
            } catch (e) { /* 忽略 */ }
            return saved.slice(0, HISTORY_MAX);
        }
    } catch (e) {
        /* 服务端不通，走 localStorage */
    }
    try {
        var raw = localStorage.getItem(HISTORY_KEY);
        var list = raw ? JSON.parse(raw) : [];
        return Object.prototype.toString.call(list) === '[object Array]' ? list.slice(0, HISTORY_MAX) : [];
    } catch (e) {
        return [];
    }
}

/** 存战绩：先写 localStorage（同步，马上能用），再异步写服务端 */
function saveHistory(list) {
    var trimmed = list.slice(0, HISTORY_MAX);
    try {
        localStorage.setItem(HISTORY_KEY, JSON.stringify(trimmed));
    } catch (e) {
        /* 隐私模式/空间满了：这一局不记本地，不影响打牌 */
    }
    // 服务端这份跟端口无关，下次打开照样有；存不上就算了，本机已经记住
    api(HISTORY_API, {body: trimmed}).catch(function () {});
}

/**
 * 结算面板每轮询一次就会被重画，这里按「房间 + 手数」去重，一局只落一条。
 *
 * @param {Object} view /api/rooms/{id}/state 的返回
 */
async function recordResult(view) {
    if (!view || view.phase !== 'FINISHED' || !view.result) {
        return;
    }
    var r = view.result;
    var sig = String(view.roomId || S.roomId || '') + '#'
        + (view.tableNo == null ? 1 : view.tableNo) + '#'
        + (view.handNo == null ? 0 : view.handNo);
    if (S.historySig === sig) {
        return;
    }
    S.historySig = sig;
    var list = await loadHistory();
    // 双保险：最新的那一条已经是这一局（比如页面被重载过）就不再记
    if (list.length && list[0] && list[0].sig === sig) {
        return;
    }
    var winners = (r.winners || []).map(function (w) {
        return {
            seat: w.seat,
            name: w.name,
            selfDraw: !!w.selfDraw,
            fromName: w.fromName || '',
            types: (w.types || []).slice(),
            handTurn: w.handTurn > 0 ? w.handTurn : 1
        };
    });
    var mySeat = view.mySeat;
    // 记录我这桌的第 X 手胡（不是总第几局）：后端算好 handTurns 直接拿，
    // 没有就退回用 melds + discards + 1 在前端算
    var myHandTurn = 1;
    if (r.handTurns && r.handTurns[mySeat] > 0) {
        myHandTurn = r.handTurns[mySeat];
    } else {
        var me = playerBySeat(view, mySeat);
        if (me) {
            myHandTurn = (me.melds ? me.melds.length : 0) + (me.discards ? me.discards.length : 0) + 1;
        }
    }
    var roomKey = view.roomId || S.roomId || '';
    list.unshift({
        t: Date.now(),
        sig: sig,
        roomId: roomKey,
        handNo: myHandTurn,
        draw: !!r.drawGame,
        winners: winners,
        mySeat: mySeat,
        myDelta: (r.huDeltas || [])[mySeat] || 0,
        myScore: balanceOf(playerBySeat(view, mySeat))
    });
    saveHistory(list);
}

function historyTime(t) {
    var d = new Date(t);
    function pad(n) {
        return n < 10 ? '0' + n : String(n);
    }
    return pad(d.getMonth() + 1) + '-' + pad(d.getDate())
        + ' ' + pad(d.getHours()) + ':' + pad(d.getMinutes());
}

/** 打开「最近战绩」：时间倒序，一条一局 */
async function openHistory() {
    // 入口在设置里时，先把设置收起来，别两个弹窗叠在一起
    hide($('settingsModal'));
    var body = $('historyBody');
    body.innerHTML = '<p class="history-empty">战绩加载中…</p>';
    var list = await loadHistory();
    if (!list.length) {
        body.innerHTML = '<p class="history-empty">还没有打完的牌局。打完一局，这里就能回看输赢。</p>';
    } else {
        var html = '';
        list.forEach(function (h) {
            var who;
            if (h.draw) {
                who = '荒庄';
            } else if (h.winners && h.winners.length) {
                who = h.winners.map(function (w) {
                    var types = (w.types || []).join(' + ') || '平胡';
                    if (w.selfDraw) {
                        return w.name + ' 自摸 · ' + types;
                    }
                    return w.name + ' 胡' + (w.fromName ? ' ' + w.fromName : '') + ' · ' + types;
                }).join('，');
            } else {
                who = '本局结束';
            }
            var delta = h.myDelta || 0;
            // 一行顺序：第几手 → 谁胡的/胡的谁的什么牌型或自摸 → 我这局 → 总分 → 时间
            html += '<div class="history-row">'
                + (h.handNo ? '<span class="history-hand">第 ' + h.handNo + ' 手</span>' : '')
                + '<span class="history-who">' + escapeHtml(who) + '</span>'
                + '<span class="history-mine">我 <b class="' + (delta < 0 ? 'down' : '') + '">'
                + fmtScore(delta) + '</b></span>'
                + '<span class="history-total">总 ' + (h.myScore || 0) + '</span>'
                + '<span class="history-time">' + historyTime(h.t) + '</span>'
                + '</div>';
        });
        body.innerHTML = html;
    }
    show($('historyModal'));
    body.scrollTop = 0;
}

function initHistory() {
    var openers = ['btnOpenHistory', 'btnOpenHistoryFromSettings'];
    for (var i = 0; i < openers.length; i++) {
        var btn = $(openers[i]);
        if (btn) {
            btn.addEventListener('click', openHistory);
        }
    }
    $('btnCloseHistory').addEventListener('click', function () {
        hide($('historyModal'));
    });
    $('btnCloseHistoryMask').addEventListener('click', function () {
        hide($('historyModal'));
    });
}
