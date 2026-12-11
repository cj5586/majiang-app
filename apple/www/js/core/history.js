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

/**
 * 战绩汇总（BUG-080）：总局 / 胜场走服务端累计值，不受「只留最近 50 条」的展示上限影响。
 *
 * <p>服务端不通时退回按本地这 50 条算，并把 cumulative 标成 false，
 * 让界面能说清「这是最近 50 局的数」，而不是把封顶值当累计值。
 *
 * @returns {Promise<{played:number,wins:number,winRate:number,recentPlayed:number,recentWins:number,cumulative:boolean}>}
 */
async function loadHistorySummary() {
    try {
        var response = await api(HISTORY_API + '/summary');
        if (response && response.played != null) {
            var played = Number(response.played) || 0;
            var wins = Number(response.wins) || 0;
            return {
                played: played,
                wins: wins,
                winRate: played ? wins / played : 0,
                recentPlayed: response.recentPlayed == null ? played : Number(response.recentPlayed),
                recentWins: response.recentWins == null ? wins : Number(response.recentWins),
                cumulative: true
            };
        }
    } catch (e) {
        /* 老版本服务端没有这个接口，按本地算 */
    }
    var list = [];
    try {
        list = await loadHistory();
    } catch (e2) {
        list = [];
    }
    var itemCount = list.length;
    var count = 0;
    for (var index = 0; index < itemCount; index++) {
        if (histWin(list[index])) { count++; }
    }
    return {
        played: itemCount, wins: count, winRate: itemCount ? count / itemCount : 0,
        recentPlayed: itemCount, recentWins: count, cumulative: false
    };
}

/**
 * 这一手算不算我赢：优先看 winners，老记录没有 winners 就退回「本手进分为正」。
 * BUG-080：以前只认 winners，缺字段的老战绩一律按输，把胜率压低。
 */
function histWin(h) {
    if (!h) { return false; }
    var winners = h.winners || [];
    for (var index = 0; index < winners.length; index++) {
        if (winners[index].seat === h.mySeat) { return true; }
    }
    return (h.myDelta || 0) > 0;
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
                for (var propertyName in h) {
                    if (Object.prototype.hasOwnProperty.call(h, propertyName) && propertyName !== 'steps' && propertyName !== 'logs') {
                        copy[propertyName] = h[propertyName];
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
    var result = view.result;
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
    var winners = (result.winners || []).map(function (w) {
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
    if (result.handTurns && result.handTurns[mySeat] > 0) {
        myHandTurn = result.handTurns[mySeat];
    } else {
        var me = playerBySeat(view, mySeat);
        if (me) {
            myHandTurn = (me.melds ? me.melds.length : 0) + (me.discards ? me.discards.length : 0) + 1;
        }
    }
    var roomKey = view.roomId || S.roomId || '';
    // BUG-072：「我 ±X」以前只取 huDeltas（胡牌那一下），花分、杠分全丢了，
    // 跟同一行的「总 X」对不上，赢输判据 / 胜率 / 场均 / 走势也一起失真。
    // 服务端 deltas 本来就是全口径（GameResult：deltas = flush + hu），这里改取它。
    var myDelta = ((result.deltas || result.huDeltas || [])[mySeat]) || 0;
    // BUG-074：战绩落库时没写番数与牌型，展示端读 h.fan / h.huTypeName 永远是空。
    // 番数口径跟结算一致：base × multiplier，取这一手最大的那个赢家
    var fan = 0;
    var huTypeName = '';
    for (var wi = 0; wi < (result.winners || []).length; wi++) {
        var value2 = result.winners[wi];
        var value3 = (value2.base || 0) * (value2.multiplier || 1);
        if (value3 > fan) { fan = value3; }
        if (!huTypeName && value2.types && value2.types.length) { huTypeName = value2.types.join(' + '); }
    }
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
        roomName: view.roomName || '',
        // 规则快照：以后改规则，老战绩也解释得清当时按什么规则打的（O-33 / D-05）
        rules: view.settings && typeof rulesSummary === 'function' ? rulesSummary(view.settings) : '',
        handNo: myHandTurn,
        draw: !!result.drawGame,
        winners: winners,
        mySeat: mySeat,
        myDelta: myDelta,
        fan: fan,
        huTypeName: huTypeName,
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
    var dateValue = new Date(t);
    function pad(n) {
        return n < 10 ? '0' + n : String(n);
    }
    return pad(dateValue.getMonth() + 1) + '-' + pad(dateValue.getDate())
        + ' ' + pad(dateValue.getHours()) + ':' + pad(dateValue.getMinutes());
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
    var value = h.myDelta || 0;
    if (value > 0) { return 'win'; }
    if (value < 0) { return 'lose'; }
    return 'huang';
}

function histFiltered() {
    var all = historyList || [];
    if (HIST_FILTER === 'all') { return all; }
    return all.filter(function (h) { return histKind(h) === HIST_FILTER; });
}

/** 把筛选后的牌局算成四张统计 */
function histSummary(list) {
    var value = list.length, wins = 0, net = 0, best = 0, cur = 0, maxFan = 0;
    for (var index = 0; index < value; index++) {
        var value2 = list[index], d = value2.myDelta || 0;
        if (d > 0) { wins++; cur++; if (cur > best) { best = cur; } } else { cur = 0; }
        net += d;
        var value3 = value2.fan || value2.maxFan || 0;
        if (value3 > maxFan) { maxFan = value3; }
    }
    return {
        n: value, wins: wins, net: net, best: best, maxFan: maxFan,
        rate: value ? Math.round(wins * 100 / value) : 0,
        avg: value ? Math.round(net / value) : 0
    };
}

/** 选中某一条：行高亮 + 右侧详情跟着变 */
function selectHistRow(list, idx) {
    var rows = document.querySelectorAll('#historyBody .history-row');
    for (var index = 0; index < rows.length; index++) {
        if (index === idx) { rows[index].classList.add('on'); } else { rows[index].classList.remove('on'); }
    }
    HIST_ROW = idx;
    var value = list[idx];
    var title = $('hsDetailTitle'), hint = $('hsDetailHint'), fans = $('hsFans'), bar = $('hsChartPath');
    if (!value) {
        if (title) { title.textContent = '这一手没有记录'; }
        if (hint) { hint.textContent = '换个筛选条件试试'; }
        if (fans) { fans.innerHTML = ''; }
        if (bar) { bar.setAttribute('d', ''); }
        return;
    }
    if (title) {
        title.textContent = (value.handNo ? '第 ' + value.handNo + ' 手 · ' : '')
            + historyWhoText(value) + ' · 我 ' + fmtScore(value.myDelta || 0);
    }
    if (hint) {
        hint.textContent = historyTime(value.t) + ' · 这一手总分 ' + (value.myScore || 0);
    }
    var kind = histKind(value);
    var tags = [];
    if (value.fan) { tags.push('最高番 ' + value.fan); }
    if (value.huTypeName) { tags.push(value.huTypeName); }
    tags.push(kind === 'win' ? '本手赢' : (kind === 'lose' ? '本手输' : '荒庄'));
    if (fans) {
        fans.innerHTML = tags.map(function (t) { return '<span class="hf-chip">' + escapeHtml(t) + '</span>'; }).join('');
    }
    // 走势线：把筛选后的净积分累计画出来，看一眼就知道最近输赢
    // 横轴固定铺满 240 宽，纵轴 72 高，把累计分压到 [78, 6] 这段可画区域里
    if (bar) {
        var runningTotal = 0;
        var cumulativePoints = [];
        for (var pointIndex = 0; pointIndex < list.length; pointIndex++) {
            runningTotal += (list[pointIndex].myDelta || 0);
            cumulativePoints.push(runningTotal);
        }
        var highestPoint = 1;
        var lowestPoint = -1;
        cumulativePoints.forEach(function (pointScore) {
            if (pointScore > highestPoint) {
                highestPoint = pointScore;
            }
            if (pointScore < lowestPoint) {
                lowestPoint = pointScore;
            }
        });
        var chartPath = cumulativePoints.map(function (pointScore, segmentIndex) {
            var axisX = cumulativePoints.length > 1
                ? (segmentIndex * 240 / (cumulativePoints.length - 1))
                : 0;
            var axisY = 78 - ((pointScore - lowestPoint) / (highestPoint - lowestPoint)) * 72;
            return (segmentIndex ? 'L' : 'M') + axisX.toFixed(1) + ' ' + axisY.toFixed(1);
        }).join(' ');
        bar.setAttribute('d', chartPath);
    }
}

/** 重画整个战绩面板（筛选、统计、列表、详情都在这里） */
function renderHistoryPanel(selectIdx) {
    var all = historyList || [];
    var list = histFiltered();
    var sum = histSummary(list);

    function put(elementId, textValue) { var element = $(elementId); if (element) { element.textContent = textValue; } }
    var winN = 0, loseN = 0, huangN = 0;
    all.forEach(function (h) {
        var value = histKind(h);
        if (value === 'win') { winN++; } else if (value === 'lose') { loseN++; } else { huangN++; }
    });
    put('hsCountAll', all.length);
    put('hsCountWin', winN);
    put('hsCountLose', loseN);
    put('hsCountHuang', huangN);
    put('hsStatTotal', sum.n);
    put('hsStatWinRate', sum.rate + '%');
    put('hsStatAvg', (sum.avg >= 0 ? '+' : '') + sum.avg);
    put('hsStatMax', sum.maxFan || 0);

    // 一条记录都没有时右侧详情板整块收掉：横屏只有 381pt 高，
    // 左边一片空、右边竖着一块「这一手没有记录」，看着像排版散了。
    var shell = document.querySelector('#historyModal .hs');
    if (shell) {
        if (list.length) {
            shell.classList.remove('hs-empty');
        } else {
            shell.classList.add('hs-empty');
        }
    }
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
            for (var index = 0; index < btns.length; index++) {
                btns[index].classList.toggle('u', btns[index] === btn);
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
            var value = list[HIST_ROW];
            if (!value) { toast('先点左边一条战绩'); return; }
            if (typeof openHandReplay === 'function') {
                openHandReplay(value);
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
    var index;
    for (index = 0; index < minus.length; index++) {
        rest[minus[index]] = (rest[minus[index]] || 0) + 1;
    }
    var out = [];
    for (index = 0; index < cur.length; index++) {
        var value = cur[index];
        if (rest[value]) {
            rest[value]--;
        } else {
            out.push(value);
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
    for (var index = 0; index < steps.length; index++) {
        var hands = steps[index].h || [];
        var add = [];
        var del = [];
        for (var seatIndex = 0; seatIndex < 4; seatIndex++) {
            var cur = hands[seatIndex] || [];
            var old = prev ? (prev[seatIndex] || []) : [];
            add.push(replayCodeDiff(cur, old));
            del.push(replayCodeDiff(old, cur));
        }
        snaps.push({hands: hands, melds: steps[index].m || [], add: add, del: del});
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
    for (var seatIndex = 0; seatIndex < 4; seatIndex++) {
        var hand = (snap.hands[seatIndex] || []).slice();
        var melds = snap.melds[seatIndex] || [];
        var tiles = '';
        var index;
        for (index = 0; index < hand.length; index++) {
            tiles += replayTileHTML(hand[index]);
        }
        if (melds.length) {
            tiles += '<span class="rs-split">副露</span>';
            for (index = 0; index < melds.length; index++) {
                tiles += replayTileHTML(melds[index]).replace('rs-tile', 'rs-tile meld');
            }
        }
        // 这一步的进出：摸了哪些、打了哪些（碰吃杠拿走的那张也算「少掉」）
        var act = '';
        var add = snap.add[seatIndex] || [];
        var del = snap.del[seatIndex] || [];
        for (index = 0; index < add.length; index++) {
            act += '<b class="rs-in">摸</b>' + replayTileHTML(add[index]);
        }
        for (index = 0; index < del.length; index++) {
            act += '<b class="rs-out">出</b>' + replayTileHTML(del[index]);
        }
        var name = replayState.names[seatIndex] || ('座位 ' + (seatIndex + 1));
        html += '<div class="replay-seat' + (seatIndex === replayState.mySeat ? ' me' : '') + '">'
            + '<span class="rs-name">' + escapeHtml(replaySeatLabel(seatIndex))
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
/**
 * 回放从第几步开始（BUG-064 / O-23）。
 *
 * <p>摇骰、抓牌这些过场不放进回放：直接从庄家打的第一手开始。
 * 抓牌没走完时四家的牌是不全的，看着像「要按下一步牌才长出来」，
 * 从第一张出牌切进去，一打开就是四家 13/14 张全摆在那儿。
 *
 * <p>起点按服务端给的动作类型 {@code k} 判（{@code k==='DISCARD'}），不再正则匹配「打出」文案；
 * 老存档没有 {@code k}，才退回按文案找一次。抽成纯函数是为了让 node 单测能直接钉住这段规则
 * （{@code test/history.test.mjs}）。
 *
 * @param {Array} steps 结构化快照；老记录是字符串数组
 * @returns {number} 起始下标，找不到出牌就从头开始
 */
function replayStartIndex(steps) {
    if (!steps || !steps.length) {
        return 0;
    }
    // 老记录（字符串数组 / 没有 k）按文案找
    var structured = typeof steps[0] === 'object' && steps[0] !== null;
    if (!structured) {
        return 0;
    }
    for (var index = 0; index < steps.length; index++) {
        if (steps[index] && steps[index].k === 'DISCARD') {
            return index;
        }
    }
    for (index = 0; index < steps.length; index++) {
        if (steps[index] && !steps[index].k && /打出/.test(steps[index].t || '')) {
            return index;
        }
    }
    return 0;
}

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
    var start = structured ? replayStartIndex(steps) : 0;
    var snaps = structured ? buildReplaySnaps(steps) : null;
    steps = steps.slice(start);
    replayState.steps = steps;
    replayState.idx = 0;
    replayState.names = h.seats || [];
    replayState.mySeat = h.mySeat == null ? 0 : h.mySeat;
    replayState.hunCode = h.hunCode == null ? -1 : h.hunCode;
    replayState.snaps = snaps ? snaps.slice(start) : null;
    replayStop();
    $('replayMeta').textContent = (h.handNo ? '第 ' + h.handNo + ' 手 · ' : '')
        + historyWhoText(h) + ' · 我 ' + fmtScore(h.myDelta || 0)
        + ' · ' + historyTime(h.t);
    $('replaySeats').classList.toggle('hidden', !structured);
    var html = '';
    for (var index = 0; index < steps.length; index++) {
        html += '<div class="replay-step" data-step="' + index + '">'
            + escapeHtml(structured ? steps[index].t : steps[index]) + '</div>';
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
    for (var index = 0; index < nodes.length; index++) {
        nodes[index].className = 'replay-step'
            + (index < i ? ' done' : (index === i ? ' now' : ''));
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
    for (var index = 0; index < openers.length; index++) {
        var btn = $(openers[index]);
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
    var value = String(text == null ? '' : text);
    if (ctx.measureText(value).width <= maxWidth) {
        return value;
    }
    while (value.length > 1 && ctx.measureText(value + '…').width > maxWidth) {
        value = value.slice(0, -1);
    }
    return value + '…';
}

/** 圆角矩形：老内核没有 ctx.roundRect，自己描一圈 */
function shareRoundRect(ctx, x, y, w, h, r) {
    var rr = Math.min(r, w / 2, h / 2);
    ctx.beginPath();
    ctx.moveTo(x + rr, y);
    ctx.lineTo(x + w - rr, y);
    ctx.arcTo(x + w, y, x + w, y + rr, rr);
    ctx.lineTo(x + w, y + h - rr);
    ctx.arcTo(x + w, y + h, x + w - rr, y + h, rr);
    ctx.lineTo(x + rr, y + h);
    ctx.arcTo(x, y + h, x, y + h - rr, rr);
    ctx.lineTo(x, y + rr);
    ctx.arcTo(x, y, x + rr, y, rr);
    ctx.closePath();
}

/** 标题用的金字：上浅下深的一道渐变，比纯色更像金属 */
function shareGoldText(ctx, text, x, y, size) {
    var linearGradientNode = ctx.createLinearGradient(0, y - size, 0, y + size * 0.2);
    linearGradientNode.addColorStop(0, '#fbeec2');
    linearGradientNode.addColorStop(0.55, '#e3c37b');
    linearGradientNode.addColorStop(1, '#b8941f');
    ctx.fillStyle = linearGradientNode;
    ctx.font = 'bold ' + size + 'px sans-serif';
    ctx.fillText(text, x, y);
}

/**
 * 画战绩卡片。
 *
 * <p>逐像素画在一张 canvas 上而不是截图上：老内核（Chrome 76）截图 API 拿不到，
 * canvas 是各版本都稳的路子。
 *
 * <p>版式照结算面板那套：深绿绒面 + 金线双框 + 「雀」印章，数据用大字压住，
 * 一屏能扫完，缩到微信小图里也认得出来。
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
    var index;
    for (index = 0; index < list.length; index++) {
        var value = list[index].myDelta || 0;
        sum += value;
        if (value > 0) {
            wins++;
        }
        if (value > best) {
            best = value;
        }
    }
    var rate = total ? Math.round(wins * 100 / total) : 0;

    var canvasWidth = 720;
    var PAD = 46;
    var rowH = 66;
    var headH = 372;
    var footH = 92;
    var canvasHeight = headH + rows.length * rowH + footH;
    var canvas = document.createElement('canvas');
    canvas.width = canvasWidth;
    canvas.height = canvasHeight;
    var ctx = canvas.getContext('2d');

    /* ---- 绒面底色：中间亮、四角压黑 ---- */
    var bg = ctx.createLinearGradient(0, 0, canvasWidth * 0.35, canvasHeight);
    bg.addColorStop(0, '#123a2c');
    bg.addColorStop(0.5, '#0b241b');
    bg.addColorStop(1, '#05100c');
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, canvasWidth, canvasHeight);
    var glow = ctx.createRadialGradient(canvasWidth / 2, 150, 20, canvasWidth / 2, 150, canvasWidth * 0.8);
    glow.addColorStop(0, 'rgba(212,175,55,.10)');
    glow.addColorStop(1, 'rgba(212,175,55,0)');
    ctx.fillStyle = glow;
    ctx.fillRect(0, 0, canvasWidth, canvasHeight);

    /* ---- 金线双框 + 四角小方块 ---- */
    ctx.strokeStyle = 'rgba(212,175,55,.55)';
    ctx.lineWidth = 2;
    ctx.strokeRect(18, 18, canvasWidth - 36, canvasHeight - 36);
    ctx.strokeStyle = 'rgba(212,175,55,.16)';
    ctx.lineWidth = 1;
    ctx.strokeRect(28, 28, canvasWidth - 56, canvasHeight - 56);
    ctx.fillStyle = 'rgba(212,175,55,.75)';
    var corners = [[18, 18], [canvasWidth - 18, 18], [18, canvasHeight - 18], [canvasWidth - 18, canvasHeight - 18]];
    for (index = 0; index < corners.length; index++) {
        ctx.beginPath();
        ctx.arc(corners[index][0], corners[index][1], 3.5, 0, Math.PI * 2);
        ctx.fill();
    }

    /* ---- 抬头：印章 + 名字 + 战绩单 ---- */
    var sealX = PAD + 40;
    var sealY = 108;
    ctx.beginPath();
    ctx.arc(sealX, sealY, 38, 0, Math.PI * 2);
    ctx.fillStyle = 'rgba(212,175,55,.10)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(226,192,124,.85)';
    ctx.lineWidth = 2.5;
    ctx.stroke();
    ctx.beginPath();
    ctx.arc(sealX, sealY, 30, 0, Math.PI * 2);
    ctx.strokeStyle = 'rgba(226,192,124,.35)';
    ctx.lineWidth = 1;
    ctx.stroke();
    ctx.textAlign = 'center';
    ctx.textBaseline = 'middle';
    shareGoldText(ctx, '雀', sealX, sealY + 2, 38);

    ctx.textAlign = 'left';
    ctx.textBaseline = 'alphabetic';
    shareGoldText(ctx, '青岛麻将', PAD + 96, 100, 38);
    ctx.font = '13px sans-serif';
    ctx.fillStyle = 'rgba(212,175,55,.55)';
    ctx.fillText('QINGDAO MAHJONG', PAD + 98, 126);

    ctx.textAlign = 'right';
    ctx.font = 'bold 20px sans-serif';
    ctx.fillStyle = 'rgba(240,220,168,.9)';
    ctx.fillText('战 绩 单', canvasWidth - PAD, 98);
    ctx.font = '13px sans-serif';
    ctx.fillStyle = 'rgba(255,255,255,.38)';
    ctx.fillText('本机记录 · 打完自动记一手', canvasWidth - PAD, 124);

    /* ---- 分隔线：中间一颗菱形 ---- */
    var lineY = 162;
    ctx.strokeStyle = 'rgba(212,175,55,.28)';
    ctx.lineWidth = 1;
    ctx.beginPath();
    ctx.moveTo(PAD, lineY);
    ctx.lineTo(canvasWidth / 2 - 14, lineY);
    ctx.moveTo(canvasWidth / 2 + 14, lineY);
    ctx.lineTo(canvasWidth - PAD, lineY);
    ctx.stroke();
    ctx.save();
    ctx.translate(canvasWidth / 2, lineY);
    ctx.rotate(Math.PI / 4);
    ctx.fillStyle = 'rgba(212,175,55,.8)';
    ctx.fillRect(-4.5, -4.5, 9, 9);
    ctx.restore();

    /* ---- 我是谁 + 统计区间 ---- */
    ctx.textAlign = 'left';
    ctx.font = 'bold 26px sans-serif';
    ctx.fillStyle = '#f6eeda';
    ctx.fillText(shareClipText(ctx, profileName(), 340), PAD, 204);
    ctx.textAlign = 'right';
    ctx.font = '14px sans-serif';
    ctx.fillStyle = 'rgba(255,255,255,.5)';
    var last = list[list.length - 1];
    var since = last && last.t ? historyTime(last.t) : '';
    ctx.fillText('最近 ' + total + ' 局' + (since ? ' · 自 ' + since : ''), canvasWidth - PAD, 202);

    /* ---- 四格数据：一块横向卡片，竖线隔开 ---- */
    var bandX = PAD;
    var bandY = 226;
    var bandW = canvasWidth - PAD * 2;
    var bandH = 104;
    shareRoundRect(ctx, bandX, bandY, bandW, bandH, 14);
    ctx.fillStyle = 'rgba(255,255,255,.045)';
    ctx.fill();
    ctx.strokeStyle = 'rgba(212,175,55,.18)';
    ctx.lineWidth = 1;
    ctx.stroke();

    var stats = [
        {label: '总局数', value: String(total), color: '#f6eeda'},
        {label: '胜率', value: rate + '%', color: '#7fc8a0'},
        {label: '累计', value: fmtScore(sum), color: sum < 0 ? '#e0917c' : '#e3c37b'},
        {label: '单局最佳', value: best > 0 ? '+' + best : '—', color: '#e3c37b'}
    ];
    var colW = bandW / stats.length;
    for (index = 0; index < stats.length; index++) {
        var cx = bandX + colW * index + colW / 2;
        if (index) {
            ctx.strokeStyle = 'rgba(212,175,55,.14)';
            ctx.beginPath();
            ctx.moveTo(bandX + colW * index, bandY + 20);
            ctx.lineTo(bandX + colW * index, bandY + bandH - 20);
            ctx.stroke();
        }
        ctx.textAlign = 'center';
        ctx.font = 'bold 34px sans-serif';
        ctx.fillStyle = stats[index].color;
        ctx.fillText(stats[index].value, cx, bandY + 58);
        ctx.font = '13px sans-serif';
        ctx.fillStyle = 'rgba(255,255,255,.45)';
        ctx.fillText(stats[index].label, cx, bandY + 84);
    }

    /* ---- 明细：表头一行，往下每局一条 ---- */
    var headRowY = headH - 26;
    ctx.textAlign = 'left';
    ctx.font = '13px sans-serif';
    ctx.fillStyle = 'rgba(255,255,255,.42)';
    ctx.fillText('手 数', PAD + 8, headRowY);
    ctx.fillText('结 果', PAD + 130, headRowY);
    ctx.textAlign = 'right';
    ctx.fillText('我 的 得 失', canvasWidth - PAD - 10, headRowY);
    ctx.strokeStyle = 'rgba(212,175,55,.22)';
    ctx.beginPath();
    ctx.moveTo(PAD, headRowY + 10);
    ctx.lineTo(canvasWidth - PAD, headRowY + 10);
    ctx.stroke();

    for (index = 0; index < rows.length; index++) {
        var rowRecord = rows[index];
        var value2 = headH + index * rowH;
        var who;
        var fans;
        if (rowRecord.draw || rowRecord.huang) {
            who = '荒庄';
            fans = '本局流局';
        } else if (rowRecord.winners && rowRecord.winners.length) {
            who = rowRecord.winners.map(function (w) {
                return w.name + (w.selfDraw ? ' 自摸' : ' 胡');
            }).join('、');
            fans = rowRecord.winners.map(function (w) {
                return (w.types || []).join('+') || '平胡';
            }).join('、');
        } else {
            who = '本局结束';
            fans = '';
        }
        var delta = rowRecord.myDelta || 0;

        if (index % 2 === 1) {
            shareRoundRect(ctx, PAD - 4, value2 + 3, canvasWidth - PAD * 2 + 8, rowH - 6, 10);
            ctx.fillStyle = 'rgba(255,255,255,.03)';
            ctx.fill();
        }
        ctx.textAlign = 'left';
        ctx.font = '15px sans-serif';
        ctx.fillStyle = 'rgba(240,220,168,.85)';
        ctx.fillText(rowRecord.handNo ? '第 ' + rowRecord.handNo + ' 手' : '—', PAD + 8, value2 + 28);
        ctx.font = '12px sans-serif';
        ctx.fillStyle = 'rgba(255,255,255,.38)';
        ctx.fillText(historyTime(rowRecord.t), PAD + 8, value2 + 49);

        ctx.font = 'bold 18px sans-serif';
        ctx.fillStyle = '#f2e8d2';
        ctx.fillText(shareClipText(ctx, who, 300), PAD + 130, value2 + 28);
        ctx.font = '13px sans-serif';
        ctx.fillStyle = 'rgba(212,175,55,.8)';
        ctx.fillText(shareClipText(ctx, fans, 300), PAD + 130, value2 + 49);

        ctx.textAlign = 'right';
        ctx.font = 'bold 27px sans-serif';
        ctx.fillStyle = delta < 0 ? '#e0917c' : (delta > 0 ? '#7fc8a0' : 'rgba(255,255,255,.55)');
        ctx.fillText(fmtScore(delta), canvasWidth - PAD - 10, value2 + 36);
        ctx.font = '12px sans-serif';
        ctx.fillStyle = 'rgba(255,255,255,.36)';
        ctx.fillText('总 ' + (rowRecord.myScore || 0), canvasWidth - PAD - 10, value2 + 55);

        ctx.strokeStyle = 'rgba(255,255,255,.07)';
        ctx.beginPath();
        ctx.moveTo(PAD, value2 + rowH - 1);
        ctx.lineTo(canvasWidth - PAD, value2 + rowH - 1);
        ctx.stroke();
    }

    if (total > rows.length) {
        ctx.textAlign = 'left';
        ctx.font = '13px sans-serif';
        ctx.fillStyle = 'rgba(255,255,255,.35)';
        ctx.fillText('还有 ' + (total - rows.length) + ' 局更早的记录，在「最近战绩」里往下翻', PAD, headH + rows.length * rowH + 26);
    }

    /* ---- 页脚 ---- */
    ctx.textAlign = 'center';
    ctx.font = '13px sans-serif';
    ctx.fillStyle = 'rgba(212,175,55,.55)';
    ctx.fillText('青 岛 麻 将 · 本 机 实 时 记 录', canvasWidth / 2, canvasHeight - 42);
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
        // 竖版长图按宽度铺满就会上下被裁掉；这里按弹窗里真正剩的高度算一遍，
        // 让整张图缩进去（max-height 的百分比在 flex 里解不出来，只能算成像素）
        fitSharePreview();
    });
}

/** 把战绩图缩到弹窗内容区里：整张图都要看得见，不能只露中间一段 */
function fitSharePreview() {
    var img = $('sharePreview');
    var body = document.querySelector('#shareModal .share-body');
    if (!img || !body) {
        return;
    }
    // 等一帧再量：弹窗刚 show 时布局还没落定，量出来是 1px
    var run = function () {
        var avail = body.clientHeight - 8;
        if (!(avail > 40)) {
            avail = 220;
        }
        // 样式表里 max-height 带 !important，只有 important 的内联值才压得住
        img.style.setProperty('max-height', Math.max(120, avail) + 'px', 'important');
        img.style.setProperty('width', 'auto', 'important');
    };
    if (window.requestAnimationFrame) {
        requestAnimationFrame(run);
    } else {
        setTimeout(run, 30);
    }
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
        var elementNode = document.createElement('a');
        elementNode.href = shareImageData;
        elementNode.download = name;
        elementNode.click();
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
        // silent：iOS 存相册是异步的，原生先回 pending、存完再推一条结果，
        // 这里要是再报一次「已存到相册」，玩家会看到「正在保存…」紧跟着两句成功
        if (!res.silent) {
            toast(action === 'saveImage' ? '已存到相册' : '');
        }
        if (action === 'shareImage') {
            closeShareCard();
        }
    } else {
        toast(res.msg || '操作失败，请重试', true);
    }
}
