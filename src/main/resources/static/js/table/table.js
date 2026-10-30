/* 青岛麻将 · 牌桌：对手区、牌河、回合文案、计时条、整桌渲染 */
'use strict';

var SEAT_COLORS = ['#e3c37b', '#7fd0a8', '#8fb8e8', '#e8a48f'];
var ACT_LABEL = {
    HU: '胡', PENG: '碰', GANG: '杠', CHI: '吃', PASS: '过',
    DISCARD: '出牌', TING: '扣听', NIU_HUA: '扭花',
    NIU_WIND: '扭 东南西北', NIU_JI_DONG_NAN: '扭 幺鸡东南', NIU_ZFB: '扭 中发白',
    NIU_MORE: '再扭'
};

function playerBySeat(view, seat) {
    var list = view.players || [];
    for (var i = 0; i < list.length; i++) {
        if (list[i] && list[i].seat === seat) {
            return list[i];
        }
    }
    return null;
}

function fmtScore(v) {
    return v > 0 ? '+' + v : String(v);
}

/** 玩家当前总分（带入的分数，输赢都记在这里） */
function balanceOf(p) {
    if (!p) {
        return 0;
    }
    return typeof p.totalScore === 'number' ? p.totalScore : (p.score || 0);
}

function renderOpp(el, p, view, active) {
    if (!p || p.empty) {
        el.innerHTML = '';
        return;
    }
    var backs = '';
    var n = p.handCount || 0;
    // 手牌从 13 变 14 张就是刚摸了一张：让最后那张闪一下，对手摸牌也看得见
    var grew = n > (el.__handCount || 0);
    for (var i = 0; i < n; i++) {
        backs += '<i class="back' + (grew && i === n - 1 ? ' drawn' : '') + '"></i>';
    }
    el.__handCount = n;
    el.innerHTML = '<div class="opp' + (active ? ' active' : '') + '">'
        + '<div class="opp-head"><span class="wind">' + escapeHtml(p.wind || '') + '</span>'
        + '<span class="opp-name">' + escapeHtml(p.name) + '</span>'
        + '<span class="score' + (balanceOf(p) <= 0 ? ' zero' : '') + '">' + balanceOf(p)
        + '</span></div>'
        + '<div class="back-row">' + backs + '</div>'
        + '<div class="melds">' + meldsHTML(p.melds, 'tiny', p.seat) + '</div>'
        + flowersHTML(p, 'tiny')
        + '</div>';
}

/** 各家已经画过的弃牌张数：比上一帧多出来的那张，从出牌人那边滑进自家牌河 */
var riverSeen = {};

/**
 * 四家的弃牌各摊在自家门前：对家在上、上家在左、下家在右、我在下。
 * 按打出的先后一张一张往后排，排满一行就换行；被吃碰杠走的那张服务端已经撤掉，这里自然就少一张。
 */
function renderRivers(view) {
    var me = typeof view.mySeat === 'number' ? view.mySeat : 0;
    renderRiver('riverTop', playerBySeat(view, (me + 2) % 4), view);
    renderRiver('riverLeft', playerBySeat(view, (me + 3) % 4), view);
    renderRiver('riverRight', playerBySeat(view, (me + 1) % 4), view);
    renderRiver('riverMe', playerBySeat(view, me), view);
}

function renderRiver(elId, p, view) {
    var el = $(elId);
    if (!el) {
        return;
    }
    if (!p || !p.discards || !p.discards.length) {
        if (p) {
            riverSeen[p.seat] = 0;
        }
        el.innerHTML = '';
        return;
    }
    var seen = riverSeen[p.seat];
    var total = p.discards.length;
    // 第一帧（刚进桌、刚重连）不上动画，之后每多一张才飞一张
    var fresh = (typeof seen === 'number' && total > seen) ? seen : total;
    riverSeen[p.seat] = total;
    var html = '';
    for (var j = 0; j < total; j++) {
        var isLast = view.lastDiscard && view.lastDiscard.seat === p.seat
            && j === total - 1;
        var cls = [];
        if (isLast) {
            cls.push('last');
        }
        if (j >= fresh) {
            cls.push('in');
        }
        html += tileHTML(p.discards[j].code, {size: 'small', cls: cls.join(' ')});
    }
    el.innerHTML = html;
}

function turnInfo(view) {
    var me = view.mySeat;
    if (view.phase === 'DEAL') {
        var who = playerBySeat(view, view.dealSeat);
        var done = (view.dealStep | 0);
        var all = (view.dealBatches | 0);
        return {
            text: '摇骰开门、抓牌中…' + (who ? ' 正给 ' + who.name + ' 抓 ' + (view.dealBatch || 0) + ' 张' : '')
                + (all > 0 ? '（' + Math.min(done, all) + '/' + all + '）' : ''),
            mine: false
        };
    }
    if (view.phase === 'ROLL_HUN') {
        if (view.currentSeat === me) {
            return {text: '请摇骰定混', mine: true};
        }
        var dealer = playerBySeat(view, view.currentSeat);
        return {text: '等待 ' + ((dealer && dealer.name) || '庄家') + ' 摇骰定混', mine: false};
    }
    if (view.phase === 'RESPONSE') {
        return {
            text: view.currentSeat === me ? '请选择：碰 / 杠 / 胡 / 过' : '等待其他玩家响应…',
            mine: view.currentSeat === me
        };
    }
    if (view.phase === 'TURN') {
        if (view.currentSeat === me) {
            return {text: '轮到你出牌', mine: true};
        }
        var p = playerBySeat(view, view.currentSeat);
        return {text: '等待 ' + ((p && p.name) || '对手') + ' 出牌', mine: false};
    }
    return {text: '本局结束', mine: false};
}

function renderTimer(view) {
    var active = view.phase === 'TURN' || view.phase === 'RESPONSE' || view.phase === 'ROLL_HUN';
    var sec = view.remainingSeconds || 0;
    var total = view.turnSeconds || 15;
    var bar = $('timerBar');
    bar.classList.toggle('hidden', !active);
    var ratio = total > 0 ? Math.max(0, Math.min(1, sec / total)) : 0;
    bar.firstElementChild.style.width = (ratio * 100) + '%';
    var urgent = active && sec > 0 && sec <= 5;
    bar.classList.toggle('urgent', urgent);
    bar.classList.toggle('low', active && sec <= Math.max(8, total * 0.45));
    $('pool').classList.toggle('urgent', urgent);
    $('centerTurn').classList.toggle('urgent', urgent);
}

function renderGame(view) {
    var meSeat = view.mySeat;
    trackDraw(view);
    $('infoRoom').textContent = view.roomId;
    $('infoTable').textContent = view.tableNo || 1;
    $('infoHand').textContent = view.handName || '东一局';
    $('infoRound').textContent = view.roundIndex || 1;
    $('infoWall').textContent = view.wallCount || 0;
    $('centerWall').textContent = view.wallCount || 0;
    $('infoHun').textContent = view.hunName || '无';
    $('infoEvent').textContent = view.lastEvent || '';
    var dealer = playerBySeat(view, view.dealerSeat) || {};
    $('infoDealer').textContent = (dealer.name || '-') + (dealer.wind ? '·' + dealer.wind : '');

    renderOpp($('oppTop'), playerBySeat(view, (meSeat + 2) % 4), view, view.currentSeat === (meSeat + 2) % 4);
    renderOpp($('oppLeft'), playerBySeat(view, (meSeat + 3) % 4), view, view.currentSeat === (meSeat + 3) % 4);
    renderOpp($('oppRight'), playerBySeat(view, (meSeat + 1) % 4), view, view.currentSeat === (meSeat + 1) % 4);

    var info = turnInfo(view);
    $('centerTurn').textContent = info.text;
    renderTimer(view);

    renderRivers(view);
    var last = view.lastDiscard;
    if (last) {
        var who = playerBySeat(view, last.seat);
        $('centerLast').textContent = ((who && who.name) || '对手') + ' 打出 ' + tileName(last.code);
    } else {
        $('centerLast').textContent = '';
    }

    var me = playerBySeat(view, meSeat) || {};
    $('meName').textContent = me.name || '我';
    $('meWind').textContent = me.wind || '';
    $('meScore').textContent = String(balanceOf(me));
    $('meScore').className = 'score' + (balanceOf(me) <= 0 ? ' zero' : '');
    var delta = me.score || 0;
    $('meDelta').textContent = delta === 0 ? '' : '本局 ' + fmtScore(delta);
    $('meDelta').className = 'score-delta ' + (delta >= 0 ? 'up' : 'down');
    $('meTing').innerHTML = me.ting ? '<span class="tag">已扣听</span>' : '';
    $('meFlowers').innerHTML = flowersHTML(me, 'tiny');
    $('meMelds').innerHTML = meldsHTML(view.myMelds, 'small', view.mySeat || 0);

    renderHunChip(view);
    renderHunPile(view);
    renderWalls(view);
    renderHand(view);
    renderActions(view);
    renderLogs(view);
    flashEvents(view);
    renderResult(view);

    syncDice(view);
}

/* ------------------------------------------------------------------ */
/* 操作                                                                */
/* ------------------------------------------------------------------ */

async function act(type, extra) {
    if (S.busy || !S.roomId) {
        return;
    }
    S.busy = true;
    try {
        var body = {token: S.token, type: type};
        if (extra) {
            for (var k in extra) {
                body[k] = extra[k];
            }
        }
        await api('/api/rooms/' + S.roomId + '/action', {body: body});
        if (type === 'DISCARD' || type === 'TING') {
            S.selectedId = null;
        }
        await pollOnce();
    } catch (e) {
        toast(e.message, true);
    } finally {
        S.busy = false;
    }
}

