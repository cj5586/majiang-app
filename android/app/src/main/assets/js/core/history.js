/* 青岛麻将 · 最近战绩：打完的牌局记到本机文件（local-history.json），localStorage 兜底 */
'use strict';

var HISTORY_KEY = 'mj_history_v1';
var HISTORY_MAX = 50;
/* 战绩也存服务端一份：跟设置、皮肤一样，localStorage 按端口分，端口一变就没了 */
var HISTORY_API = '/api/local/history';
/* 当前展示的战绩列表：点某一行时按下标取那一手的牌谱 */
var historyList = [];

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
        // 隐私模式 / 空间不够：牌谱快照最占地方，去掉它再试一次，实在不行就放弃本地这份
        try {
            var slim = trimmed.map(function (h) {
                var copy = {};
                for (var k in h) {
                    if (h.hasOwnProperty(k) && k !== 'steps' && k !== 'logs') {
                        copy[k] = h[k];
                    }
                }
                return copy;
            });
            localStorage.setItem(HISTORY_KEY, JSON.stringify(slim));
        } catch (e2) {
            /* 这一局不记本地，不影响打牌 */
        }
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
    // 牌谱：服务端结算后会给一份结构化快照（每步四家手牌），回放时能看清每家有什么牌；
    // 旧版本没有这份数据，就退回文字日志
    var steps = [];
    if (view.replay && view.replay.length) {
        steps = view.replay.map(function (st) {
            return {t: st.t, h: st.h || [], m: st.m || []};
        });
    }
    list.unshift({
        t: Date.now(),
        sig: sig,
        roomId: roomKey,
        handNo: myHandTurn,
        draw: !!r.drawGame,
        winners: winners,
        mySeat: mySeat,
        myDelta: (r.huDeltas || [])[mySeat] || 0,
        myScore: balanceOf(playerBySeat(view, mySeat)),
        // 四家的名字和混牌：回放抬头要按座位写「上家 / 对家 / 下家」，混牌要标出来
        seats: (view.players || []).map(function (p) {
            return p.name;
        }),
        hunCode: view.hunCode == null ? -1 : view.hunCode,
        steps: steps,
        // 这一手的对局日志留一份，战绩里点开就能回放；只留最近 260 行，够看完整一手
        logs: (view.logs || []).slice(-260)
    });
    // 牌谱比摘要大得多：结构化快照只给最近 12 局留，文字日志给 20 局，更早的只保留输赢摘要
    for (var keep = 12; keep < list.length; keep++) {
        if (list[keep] && list[keep].steps) {
            delete list[keep].steps;
        }
    }
    for (var keep2 = 20; keep2 < list.length; keep2++) {
        if (list[keep2] && list[keep2].logs) {
            delete list[keep2].logs;
        }
    }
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
    $('historyBody').innerHTML = '<p class="history-empty">战绩加载中…</p>';
    var list = await loadHistory();
    historyList = list || [];
    renderHistoryPanel(0);
    show($('historyModal'));
    $('historyBody').scrollTop = 0;
}

/* 当前筛选：全部 / 胜 / 负 / 荒庄 */
var HIST_FILTER = 'all';
/* 当前选中的那一手（-1 表示还没选） */
var HIST_ROW = -1;

/** 这一手的归类：赢、输、荒庄 */
function histKind(h) {
    if (!h) { return 'huang'; }
    if (h.huang || h.draw || h.kind === 'huang') { return 'huang'; }
    var d = h.myDelta || 0;
    if (d > 0) { return 'win'; }
    if (d < 0) { return 'lose'; }
    return 'huang';
}

function histFiltered() {
    var all = historyList || [];
    if (HIST_FILTER === 'all') { return all; }
    return all.filter(function (h) { return histKind(h) === HIST_FILTER; });
}

/** 把筛选后的牌局算成四张统计 */
function histSummary(list) {
    var n = list.length, wins = 0, net = 0, best = 0, cur = 0, maxFan = 0;
    for (var i = 0; i < n; i++) {
        var h = list[i], d = h.myDelta || 0;
        if (d > 0) { wins++; cur++; if (cur > best) { best = cur; } } else { cur = 0; }
        net += d;
        var f = h.fan || h.maxFan || 0;
        if (f > maxFan) { maxFan = f; }
    }
    return {
        n: n, wins: wins, net: net, best: best, maxFan: maxFan,
        rate: n ? Math.round(wins * 100 / n) : 0,
        avg: n ? Math.round(net / n) : 0
    };
}

/** 选中某一条：行高亮 + 右侧详情跟着变 */
function selectHistRow(list, idx) {
    var rows = document.querySelectorAll('#historyBody .history-row');
    for (var i = 0; i < rows.length; i++) {
        if (i === idx) { rows[i].classList.add('on'); } else { rows[i].classList.remove('on'); }
    }
    HIST_ROW = idx;
    var h = list[idx];
    var title = $('hsDetailTitle'), hint = $('hsDetailHint'), fans = $('hsFans'), bar = $('hsChartPath');
    if (!h) {
        if (title) { title.textContent = '这一手没有记录'; }
        if (hint) { hint.textContent = '换个筛选条件试试'; }
        if (fans) { fans.innerHTML = ''; }
        if (bar) { bar.setAttribute('d', ''); }
        return;
    }
    if (title) {
        title.textContent = (h.handNo ? '第 ' + h.handNo + ' 手 · ' : '')
            + historyWhoText(h) + ' · 我 ' + fmtScore(h.myDelta || 0);
    }
    if (hint) {
        hint.textContent = historyTime(h.t) + ' · 这一手总分 ' + (h.myScore || 0);
    }
    var kind = histKind(h);
    var tags = [];
    if (h.fan) { tags.push('最高番 ' + h.fan); }
    if (h.huTypeName) { tags.push(h.huTypeName); }
    tags.push(kind === 'win' ? '本手赢' : (kind === 'lose' ? '本手输' : '荒庄'));
    if (fans) {
        fans.innerHTML = tags.map(function (t) { return '<span class="hf-chip">' + escapeHtml(t) + '</span>'; }).join('');
    }
    // 走势线：把筛选后的净积分累计画出来，看一眼就知道最近输赢
    if (bar) {
        var list2 = list, acc = 0, pts = [];
        for (var k = 0; k < list2.length; k++) { acc += (list2[k].myDelta || 0); pts.push(acc); }
        var maxV = 1, minV = -1;
        pts.forEach(function (v) { if (v > maxV) { maxV = v; } if (v < minV) { minV = v; } });
        var d = pts.map(function (v, k) {
            var x = pts.length > 1 ? (k * 240 / (pts.length - 1)) : 0;
            var y = 78 - ((v - minV) / (maxV - minV)) * 72;
            return (k ? 'L' : 'M') + x.toFixed(1) + ' ' + y.toFixed(1);
        }).join(' ');
        bar.setAttribute('d', d);
    }
}

/** 重画整个战绩面板（筛选、统计、列表、详情都在这里） */
function renderHistoryPanel(selectIdx) {
    var all = historyList || [];
    var list = histFiltered();
    var sum = histSummary(list);

    function put(id, v) { var e = $(id); if (e) { e.textContent = v; } }
    var allSum = histSummary(all);
    var winN = 0, loseN = 0, huangN = 0;
    all.forEach(function (h) {
        var k = histKind(h);
        if (k === 'win') { winN++; } else if (k === 'lose') { loseN++; } else { huangN++; }
    });
    put('hsCountAll', all.length);
    put('hsCountWin', winN);
    put('hsCountLose', loseN);
    put('hsCountHuang', huangN);
    put('hsStatTotal', sum.n);
    put('hsStatWinRate', sum.rate + '%');
    put('hsStatAvg', (sum.avg >= 0 ? '+' : '') + sum.avg);
    put('hsStatMax', sum.maxFan || 0);

    var body = $('historyBody');
    if (!list.length) {
        body.innerHTML = '<p class="history-empty">' + (all.length
            ? '这个筛选下没有牌局，换个条件看看。'
            : '还没有打完的牌局。打完一局，这里就能回看输赢。') + '</p>';
        selectHistRow([], -1);
    } else {
        var html = '';
        list.forEach(function (h, idx) {
            var delta = h.myDelta || 0;
            var kind = histKind(h);
            html += '<div class="history-row ' + kind + '" data-idx="' + idx + '">'
                + (h.handNo ? '<span class="history-hand">第 ' + h.handNo + ' 手</span>' : '')
                + '<span class="history-who">' + escapeHtml(historyWhoText(h)) + '</span>'
                + '<span class="history-mine">我 <b class="' + (delta < 0 ? 'down' : '') + '">'
                + fmtScore(delta) + '</b></span>'
                + '<span class="history-total">总 ' + (h.myScore || 0) + '</span>'
                + '<span class="history-time">' + historyTime(h.t) + '</span>'
                + '</div>';
        });
        body.innerHTML = html;
        var want = (selectIdx == null || selectIdx >= list.length) ? 0 : selectIdx;
        selectHistRow(list, want);
        body.scrollTop = 0;
    }
    var count = $('historyCount');
    if (count) { count.textContent = all.length ? ('最近 ' + all.length + ' 手') : ''; }
    bindHistControls();
}

/** 筛选按钮与「看结算」只绑一次 */
function bindHistControls() {
    var filter = document.querySelector('#historyModal .hs-filter');
    if (filter && !filter.dataset.bound) {
        filter.dataset.bound = '1';
        filter.addEventListener('click', function (e) {
            var btn = e.target.closest('button[data-filter]');
            if (!btn) { return; }
            HIST_FILTER = btn.getAttribute('data-filter');
            var btns = filter.querySelectorAll('button');
            for (var i = 0; i < btns.length; i++) {
                btns[i].classList.toggle('u', btns[i] === btn);
            }
            renderHistoryPanel(0);
        });
    }
    var body = $('historyBody');
    if (body && !body.dataset.bound) {
        body.dataset.bound = '1';
        body.addEventListener('click', function (e) {
            var row = e.target.closest('.history-row');
            if (!row) { return; }
            selectHistRow(histFiltered(), parseInt(row.getAttribute('data-idx'), 10));
        });
    }
    var sumBtn = $('btnReplayFromHistory');
    if (sumBtn && !sumBtn.dataset.bound) {
        sumBtn.dataset.bound = '1';
        sumBtn.addEventListener('click', function () {
            var list = histFiltered();
            var h = list[HIST_ROW];
            if (!h) { toast('先点左边一条战绩'); return; }
            if (typeof openHandReplay === 'function') {
                openHandReplay(h);
            } else {
                toast('这一手没有存档的牌谱');
            }
        });
    }
}

/* ------------------------------------------------------------------ */
/* 牌谱回放：把这一手记下来的日志一步一步放出来                        */
/* ------------------------------------------------------------------ */

/* 自动播放的步进间隔：一眼能看清一句就行，太快反而看不清 */
var REPLAY_STEP_MS = 700;
var replayState = {
    steps: [], idx: 0, timer: 0, playing: false,
    /* 结构化牌谱（新记录）：每一步四家手牌 + 与上一步的差，null 表示只能放文字 */
    snaps: null,
    names: [],
    mySeat: 0,
    hunCode: -1
};

/**
 * 多重的牌比出「多出来的」：cur 里有几张，minus 里就消掉几张。
 * 相邻两步手牌一减，多出来的就是摸到的牌，少掉的就是打出去的牌。
 */
function replayCodeDiff(cur, minus) {
    var rest = {};
    var i;
    for (i = 0; i < minus.length; i++) {
        rest[minus[i]] = (rest[minus[i]] || 0) + 1;
    }
    var out = [];
    for (i = 0; i < cur.length; i++) {
        var c = cur[i];
        if (rest[c]) {
            rest[c]--;
        } else {
            out.push(c);
        }
    }
    out.sort(function (a, b) {
        return a - b;
    });
    return out;
}

/** 把服务端给的四家手牌快照算成「每一步能看到什么」 */
function buildReplaySnaps(steps) {
    var snaps = [];
    var prev = null;
    for (var i = 0; i < steps.length; i++) {
        var hands = steps[i].h || [];
        var add = [];
        var del = [];
        for (var s = 0; s < 4; s++) {
            var cur = hands[s] || [];
            var old = prev ? (prev[s] || []) : [];
            add.push(replayCodeDiff(cur, old));
            del.push(replayCodeDiff(old, cur));
        }
        snaps.push({hands: hands, melds: steps[i].m || [], add: add, del: del});
        prev = hands;
    }
    return snaps;
}

/** 座位在牌桌上的叫法：我 / 下家 / 对家 / 上家 */
function replaySeatLabel(seat) {
    var diff = (seat - replayState.mySeat + 4) % 4;
    return ['我', '下家', '对家', '上家'][diff];
}

/** 一张一张的小牌面：直接用牌桌那套牌图，跟真牌长得一样，不用猜「五万」是哪张 */
function replayTileHTML(code, extra) {
    var cls = 'rs-tile' + (code === replayState.hunCode ? ' hun' : '')
        + (code >= 34 ? ' flower' : '')
        + (extra ? ' ' + extra : '');
    return '<i class="' + cls + '" title="' + escapeHtml(tileName(code)) + '">'
        + faceHTML(code) + '</i>';
}

/** 画四家的「当时手牌」+ 这一步摸了什么、打了什么 */
function renderReplaySeats(snap) {
    var box = $('replaySeats');
    if (!box) {
        return;
    }
    if (!snap) {
        box.innerHTML = '';
        return;
    }
    var html = '';
    for (var s = 0; s < 4; s++) {
        var hand = (snap.hands[s] || []).slice();
        var melds = snap.melds[s] || [];
        var tiles = '';
        var i;
        for (i = 0; i < hand.length; i++) {
            tiles += replayTileHTML(hand[i]);
        }
        if (melds.length) {
            tiles += '<span class="rs-split">副露</span>';
            for (i = 0; i < melds.length; i++) {
                tiles += replayTileHTML(melds[i]).replace('rs-tile', 'rs-tile meld');
            }
        }
        // 这一步的进出：摸了哪些、打了哪些（碰吃杠拿走的那张也算「少掉」）
        var act = '';
        var add = snap.add[s] || [];
        var del = snap.del[s] || [];
        for (i = 0; i < add.length; i++) {
            act += '<b class="rs-in">摸</b>' + replayTileHTML(add[i]);
        }
        for (i = 0; i < del.length; i++) {
            act += '<b class="rs-out">出</b>' + replayTileHTML(del[i]);
        }
        var name = replayState.names[s] || ('座位 ' + (s + 1));
        html += '<div class="replay-seat' + (s === replayState.mySeat ? ' me' : '') + '">'
            + '<span class="rs-name">' + escapeHtml(replaySeatLabel(s))
            + '<em>' + escapeHtml(name) + '</em></span>'
            + '<span class="rs-hand">' + (tiles || '<i class="rs-tile empty">—</i>') + '</span>'
            + (act ? '<span class="rs-act">' + act + '</span>' : '')
            + '</div>';
    }
    box.innerHTML = html;
}

/** 战绩一行里「谁胡的」那一段，回放抬头和列表共用同一套写法 */
function historyWhoText(h) {
    if (h.draw) {
        return '荒庄';
    }
    if (h.winners && h.winners.length) {
        return h.winners.map(function (w) {
            var types = (w.types || []).join(' + ') || '平胡';
            if (w.selfDraw) {
                return w.name + ' 自摸 · ' + types;
            }
            return w.name + ' 胡' + (w.fromName ? ' ' + w.fromName : '') + ' · ' + types;
        }).join('，');
    }
    return '本局结束';
}

/**
 * 打开某一手的牌谱回放。
 *
 * <p>新记录带结构化快照（每家每一步的手牌），上面固定摊开四家的牌；
 * 老记录只有文字日志，就只放文字，别开一张空的白板。
 *
 * @param {Object} h 战绩条目
 */
function openHandReplay(h) {
    if (!h) {
        return;
    }
    var structured = !!(h.steps && h.steps.length);
    var steps = structured ? h.steps : (h.logs || []).slice();
    if (!steps.length) {
        toast('这一局没有留下牌谱（旧记录）');
        return;
    }
    replayState.steps = steps;
    replayState.idx = 0;
    replayState.names = h.seats || [];
    replayState.mySeat = h.mySeat == null ? 0 : h.mySeat;
    replayState.hunCode = h.hunCode == null ? -1 : h.hunCode;
    replayState.snaps = structured ? buildReplaySnaps(steps) : null;
    replayStop();
    $('replayMeta').textContent = (h.handNo ? '第 ' + h.handNo + ' 手 · ' : '')
        + historyWhoText(h) + ' · 我 ' + fmtScore(h.myDelta || 0)
        + ' · ' + historyTime(h.t);
    $('replaySeats').classList.toggle('hidden', !structured);
    var html = '';
    for (var i = 0; i < steps.length; i++) {
        html += '<div class="replay-step" data-step="' + i + '">'
            + escapeHtml(structured ? steps[i].t : steps[i]) + '</div>';
    }
    $('replayBody').innerHTML = html;
    show($('replayModal'));
    replayGo(0, true);
}

/** 跳到第 i 步：之前的置灰、当前这条高亮并滚到中间，四家的牌同步到这一步 */
function replayGo(i, silent) {
    var steps = replayState.steps;
    if (!steps.length) {
        return;
    }
    if (i < 0) {
        i = 0;
    }
    if (i > steps.length - 1) {
        i = steps.length - 1;
    }
    replayState.idx = i;
    var body = $('replayBody');
    var nodes = body.children;
    for (var k = 0; k < nodes.length; k++) {
        nodes[k].className = 'replay-step'
            + (k < i ? ' done' : (k === i ? ' now' : ''));
    }
    var cur = nodes[i];
    if (cur) {
        if (silent) {
            body.scrollTop = 0;
        } else {
            body.scrollTop = Math.max(0, cur.offsetTop - body.clientHeight / 2 + cur.offsetHeight / 2);
        }
    }
    renderReplaySeats(replayState.snaps ? replayState.snaps[i] : null);
    $('replayCount').textContent = (i + 1) + ' / ' + steps.length;
    if (i >= steps.length - 1) {
        replayStop();
    }
}

function replayTick() {
    replayGo(replayState.idx + 1);
}

function replayPlay() {
    if (!replayState.steps.length) {
        return;
    }
    if (replayState.playing) {
        replayStop();
        return;
    }
    if (replayState.idx >= replayState.steps.length - 1) {
        replayGo(0);
    }
    replayState.playing = true;
    $('btnReplayPlay').textContent = '暂停';
    replayState.timer = setInterval(replayTick, REPLAY_STEP_MS);
}

function replayStop() {
    if (replayState.timer) {
        clearInterval(replayState.timer);
        replayState.timer = 0;
    }
    replayState.playing = false;
    var btn = $('btnReplayPlay');
    if (btn) {
        btn.textContent = '播放';
    }
}

function closeReplay() {
    replayStop();
    hide($('replayModal'));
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
    $('btnShareHistory').addEventListener('click', openHistoryShare);
    $('btnCloseShare').addEventListener('click', closeShareCard);
    $('btnCloseShareMask').addEventListener('click', closeShareCard);
    $('btnSaveShare').addEventListener('click', function () {
        sendShareCard('saveImage');
    });
    $('btnSendShare').addEventListener('click', function () {
        sendShareCard('shareImage');
    });
    $('btnCloseReplay').addEventListener('click', closeReplay);
    $('btnCloseReplayMask').addEventListener('click', closeReplay);
    $('btnReplayPrev').addEventListener('click', function () {
        replayStop();
        replayGo(replayState.idx - 1);
    });
    $('btnReplayNext').addEventListener('click', function () {
        replayStop();
        replayGo(replayState.idx + 1);
    });
    $('btnReplayPlay').addEventListener('click', replayPlay);
}

/* ------------------------------------------------------------------ */
/* 战绩分享图：canvas 画一张纵向卡片，可存相册、可走系统分享          */
/* ------------------------------------------------------------------ */

/* 图里最多列几局：再多就没人看了，图还会长得离谱 */
var SHARE_CARD_ROWS = 8;
/* 当前这张图的 data URL，存相册和分享都用它 */
var shareImageData = '';

/** canvas 没有 text-overflow，超出宽度只能自己截断加省略号 */
function shareClipText(ctx, text, maxWidth) {
    var s = String(text == null ? '' : text);
    if (ctx.measureText(s).width <= maxWidth) {
        return s;
    }
    while (s.length > 1 && ctx.measureText(s + '…').width > maxWidth) {
        s = s.slice(0, -1);
    }
    return s + '…';
}

/**
 * 画战绩卡片。
 *
 * <p>逐像素画在一张 canvas 上而不是截图上：老内核（Chrome 76）截图 API 拿不到，
 * canvas 是各版本都稳的路子。
 *
 * @param {Array} list 战绩列表（loadHistory 的返回，最新在前）
 * @returns {HTMLCanvasElement}
 */
function buildShareCard(list) {
    var rows = list.slice(0, SHARE_CARD_ROWS);
    var total = list.length;
    var wins = 0;
    var sum = 0;
    var best = 0;
    var i;
    for (i = 0; i < list.length; i++) {
        var d = list[i].myDelta || 0;
        sum += d;
        if (d > 0) {
            wins++;
        }
        if (d > best) {
            best = d;
        }
    }

    var W = 720;
    var rowH = 54;
    var H = 300 + rows.length * rowH + 80;
    var canvas = document.createElement('canvas');
    canvas.width = W;
    canvas.height = H;
    var ctx = canvas.getContext('2d');

    // 底色：跟牌桌一个色系，深绿打底、四角更黑
    var bg = ctx.createLinearGradient(0, 0, W * 0.5, H);
    bg.addColorStop(0, '#14382a');
    bg.addColorStop(0.55, '#0b241b');
    bg.addColorStop(1, '#061310');
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, W, H);

    ctx.strokeStyle = 'rgba(227,195,123,.5)';
    ctx.lineWidth = 3;
    ctx.strokeRect(16, 16, W - 32, H - 32);

    function font(size, bold) {
        ctx.font = (bold ? 'bold ' : '') + size + 'px sans-serif';
    }

    // 抬头
    ctx.textBaseline = 'alphabetic';
    ctx.textAlign = 'left';
    font(46, true);
    ctx.fillStyle = '#e3c37b';
    ctx.fillText('青岛麻将', 48, 92);
    font(18, false);
    ctx.fillStyle = 'rgba(255,255,255,.55)';
    ctx.textAlign = 'right';
    ctx.fillText('战 绩 单', W - 48, 92);

    // 名字 + 时间段
    ctx.textAlign = 'left';
    font(20, false);
    ctx.fillStyle = '#ffe9b8';
    ctx.fillText(shareClipText(ctx, profileName(), 300), 48, 136);
    font(15, false);
    ctx.fillStyle = 'rgba(255,255,255,.5)';
    var last = list[list.length - 1];
    var when = last && last.t ? historyTime(last.t) : '';
    ctx.fillText('最近 ' + total + ' 局' + (when ? ' · ' + when + ' 起' : ''), 48, 164);

    // 四格数据
    var stats = [
        {label: '总局数', value: String(total)},
        {label: '赢的局', value: String(wins)},
        {label: '累计', value: fmtScore(sum)},
        {label: '单局最佳', value: best > 0 ? '+' + best : '—'}
    ];
    var colW = (W - 96) / stats.length;
    for (i = 0; i < stats.length; i++) {
        var cx = 48 + colW * i;
        font(15, false);
        ctx.fillStyle = 'rgba(255,255,255,.5)';
        ctx.textAlign = 'left';
        ctx.fillText(stats[i].label, cx, 208);
        font(34, true);
        ctx.fillStyle = i === 2 && sum < 0 ? '#ff9c86' : '#e3c37b';
        ctx.fillText(stats[i].value, cx, 254);
    }

    // 明细表头
    var top = 300;
    ctx.strokeStyle = 'rgba(255,255,255,.14)';
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(48, top - 26);
    ctx.lineTo(W - 48, top - 26);
    ctx.stroke();

    for (i = 0; i < rows.length; i++) {
        var h = rows[i];
        var y = top + i * rowH;
        var who;
        if (h.draw) {
            who = '荒庄';
        } else if (h.winners && h.winners.length) {
            who = h.winners.map(function (w) {
                return w.name + (w.selfDraw ? ' 自摸' : ' 胡') + ' · ' + ((w.types || []).join('+') || '平胡');
            }).join('，');
        } else {
            who = '本局结束';
        }
        var delta = h.myDelta || 0;

        font(15, false);
        ctx.textAlign = 'left';
        ctx.fillStyle = 'rgba(255,255,255,.45)';
        ctx.fillText(h.handNo ? '第' + h.handNo + '手' : '', 48, y + 20);
        ctx.fillStyle = 'rgba(255,255,255,.45)';
        ctx.fillText(historyTime(h.t), 48, y + 40);

        font(17, false);
        ctx.fillStyle = '#ffe9b8';
        ctx.fillText(shareClipText(ctx, who, 330), 156, y + 32);

        font(20, true);
        ctx.textAlign = 'right';
        ctx.fillStyle = delta < 0 ? '#ff9c86' : '#e3c37b';
        ctx.fillText(fmtScore(delta), W - 130, y + 32);
        font(15, false);
        ctx.fillStyle = 'rgba(255,255,255,.5)';
        ctx.fillText('总分 ' + (h.myScore || 0), W - 48, y + 32);

        ctx.strokeStyle = 'rgba(255,255,255,.08)';
        ctx.lineWidth = 1;
        ctx.beginPath();
        ctx.moveTo(48, y + rowH - 4);
        ctx.lineTo(W - 48, y + rowH - 4);
        ctx.stroke();
    }

    font(14, false);
    ctx.textAlign = 'center';
    ctx.fillStyle = 'rgba(227,195,123,.6)';
    ctx.fillText('青岛麻将 · 本机实时记录', W / 2, H - 40);
    return canvas;
}

/** 打开战绩图预览：没有战绩就提醒一句，别给一张空图 */
function openHistoryShare() {
    loadHistory().then(function (list) {
        if (!list.length) {
            toast('还没有打完的牌局，打完一局再来生成');
            return;
        }
        var canvas = buildShareCard(list);
        shareImageData = canvas.toDataURL('image/png');
        $('sharePreview').src = shareImageData;
        show($('shareModal'));
    });
}

function closeShareCard() {
    hide($('shareModal'));
}

/**
 * 把图交给原生：存相册 / 系统分享。
 *
 * <p>浏览器里跑（没有 MajiangNative）就退回 <a download>，至少能存下来。
 *
 * @param {string} action 'saveImage' 或 'shareImage'
 */
function sendShareCard(action) {
    if (!shareImageData) {
        toast('还没生成战绩图', true);
        return;
    }
    var name = 'majiang-history-' + Date.now() + '.png';
    var bridge = window.MajiangNative;
    if (!bridge || !bridge[action]) {
        var a = document.createElement('a');
        a.href = shareImageData;
        a.download = name;
        a.click();
        toast('已保存图片');
        return;
    }
    var ret;
    try {
        ret = bridge[action](shareImageData, name);
    } catch (e) {
        toast('操作失败，请重试', true);
        return;
    }
    var res = {};
    try {
        res = ret ? JSON.parse(ret) : {};
    } catch (e) {
        res = {};
    }
    if (res.ok) {
        toast(action === 'saveImage' ? '已存到相册' : '');
        if (action === 'shareImage') {
            closeShareCard();
        }
    } else {
        toast(res.msg || '操作失败，请重试', true);
    }
}
