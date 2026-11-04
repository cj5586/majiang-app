/* 青岛麻将 · 我的手牌：排序、手牌渲染、操作按钮、大胡按钮、日志抽屉 */
'use strict';

/** 花色分组：0 万 / 1 条 / 2 筒 / 3 字牌（东南西北中发白） */
function suitOf(code) {
    if (code < 9) {
        return 0;
    }
    if (code < 18) {
        return 1;
    }
    if (code < 27) {
        return 2;
    }
    return 3;
}

var HONOR_ORDER = [27, 28, 29, 30, 31, 32, 33];

function pointOf(code) {
    return code < 27 ? code % 9 : HONOR_ORDER.indexOf(code);
}

/**
 * 理牌顺序：混牌最左 → 万（1-9）→ 条（1-9）→ 筒（1-9）→ 字牌，
 * 刚摸到的那张单独排在最右侧；出牌后不再有“刚摸到”的牌，整手重新排序。
 */
function sortHand(list, hunCode) {
    list.sort(function (a, b) {
        var ah = a.code === hunCode ? 0 : 1;
        var bh = b.code === hunCode ? 0 : 1;
        if (ah !== bh) {
            return ah - bh;
        }
        // 春夏两张花排在最右边，跟普通牌分开看
        var af = a.code >= 34 ? 1 : 0;
        var bf = b.code >= 34 ? 1 : 0;
        if (af !== bf) {
            return af - bf;
        }
        var as = suitOf(a.code);
        var bs = suitOf(b.code);
        if (as !== bs) {
            return as - bs;
        }
        var ap = pointOf(a.code);
        var bp = pointOf(b.code);
        if (ap !== bp) {
            return ap - bp;
        }
        return a.id - b.id;
    });
}

function renderHand(view) {
    var list = (view.myHand || []).slice();
    var drawn = null;
    if (view.drawnTileId >= 0) {
        for (var i = list.length - 1; i >= 0; i--) {
            if (list[i].id === view.drawnTileId) {
                // 混牌永远排最左，即使它是刚摸到的那张
                if (list[i].code !== view.hunCode) {
                    drawn = list.splice(i, 1)[0];
                }
                break;
            }
        }
    }
    sortHand(list, view.hunCode);
    // 扣听之后整手牌扣倒：自己也不许再看，只留刚摸进来的那张（摸什么打什么）
    var meP = playerBySeat(view, view.mySeat) || {};
    var handDown = !!meP.ting;
    // 选中的牌如果已经不在手里（打过/碰掉了/换局了），清掉选中，避免带着旧 id 出牌被拒
    if (S.selectedId !== null) {
        var stillMine = false;
        for (var k = 0; k < list.length; k++) {
            if (list[k].id === S.selectedId) {
                stillMine = true;
                break;
            }
        }
        if (!stillMine && !(drawn && drawn.id === S.selectedId)) {
            S.selectedId = null;
        }
    }
    // 刚摸到的那张默认就选中：废牌直接按「出牌」（或空格）扔掉，不想打它再点手上那张。
    // 只有换了一张新的摸牌才重新默认选中，不抢玩家自己刚点的那张。
    var canDiscard = view.phase === 'TURN' && view.currentSeat === view.mySeat
        && (view.options || []).indexOf('DISCARD') >= 0;
    // 摸到的是花牌就别自动选中：花牌打不出去，点了只会被拒
    if (canDiscard && drawn && drawn.code < 34) {
        if (drawn.id !== S.autoDrawnId) {
            S.autoDrawnId = drawn.id;
            S.selectedId = drawn.id;
        }
    } else {
        // 不是自己出牌的回合就把「默认选中」重置，下一张摸牌照样默认选中
        S.autoDrawnId = null;
    }
    var html = '';
    for (var j = 0; j < list.length; j++) {
        var t = list[j];
        if (handDown) {
            // 扣倒的牌只画个牌背，连自己都看不出是什么
            html += '<i class="back in-hand-back"></i>';
            continue;
        }
        html += tileHTML(t.code, {
            id: t.id,
            cls: 'clickable' + (t.code >= 34 ? ' in-hand-flower' : '')
                + (S.selectedId === t.id ? ' selected' : ''),
            title: t.code >= 34 ? '花牌，点一下扭花' : (t.name || tileName(t.code))
        });
    }
    if (drawn) {
        // 扣听时唯一看得见的就是刚摸进来的这张：摸什么打什么，不用挑
        html += tileHTML(drawn.code, {
            id: drawn.id,
            cls: 'clickable just-drawn' + (drawn.code >= 34 ? ' in-hand-flower' : '')
                + (S.selectedId === drawn.id ? ' selected' : ''),
            title: drawn.code >= 34 ? '花牌，点一下扭花' : (drawn.name || tileName(drawn.code))
        });
    }
    // 内容没变就不重画：避免轮询时把手牌 DOM 换掉，导致点击落在被移除的节点上（点了没反应）
    var box = $('myHand');
    if (box.__html !== html) {
        box.innerHTML = html;
        box.__html = html;
    }
}

function renderActions(view) {
    var opts = view.options || [];
    var html = '';
    var has = function (t) {
        return opts.indexOf(t) >= 0;
    };

    if (has('ROLL_HUN')) {
        html += '<button class="act hu" data-act="ROLL_HUN">摇骰定混</button>';
    }
    // 胡不在这儿放小按钮，能胡的时候牌桌中间砸一个大金按钮（见 setHuBig）
    if (has('PENG')) {
        html += '<button class="act" data-act="PENG">碰</button>';
    }
    if (has('GANG')) {
        html += '<button class="act" data-act="GANG">杠</button>';
    }
    if (has('CHI')) {
        var chis = view.chiOptions || [];
        for (var i = 0; i < chis.length; i++) {
            html += '<button class="act" data-act="CHI" data-idx="' + i + '">吃 '
                + escapeHtml(chis[i].names) + '</button>';
        }
    }
    if (has('AN_GANG')) {
        var list = view.anGangCodes || [];
        for (var j = 0; j < list.length; j++) {
            html += '<button class="act" data-act="AN_GANG" data-code="' + list[j] + '">暗杠 '
                + tileName(list[j]) + '</button>';
        }
    }
    if (has('BU_GANG')) {
        var bl = view.buGangCodes || [];
        for (var k = 0; k < bl.length; k++) {
            html += '<button class="act" data-act="BU_GANG" data-code="' + bl[k] + '">补杠 '
                + tileName(bl[k]) + '</button>';
        }
    }
    ['NIU_HUA', 'NIU_WIND', 'NIU_JI_DONG_NAN', 'NIU_ZFB'].forEach(function (t) {
        if (has(t)) {
            html += '<button class="act niu" data-act="' + t + '">' + ACT_LABEL[t] + '</button>';
        }
    });
    if (has('NIU_MORE')) {
        var more = view.niuMoreCodes || [];
        for (var m = 0; m < more.length; m++) {
            html += '<button class="act niu" data-act="NIU_MORE" data-code="' + more[m] + '">'
                + ACT_LABEL.NIU_MORE + ' ' + tileName(more[m]) + '</button>';
        }
    }
    if (has('TING')) {
        html += '<button class="act ting" data-act="TING">扣听</button>';
    }
    if (has('DISCARD')) {
        html += '<button class="act discard" data-act="DISCARD">出牌</button>';
    }
    if (has('PASS')) {
        html += '<button class="act pass" data-act="PASS">过</button>';
    }
    /*
     * 内容没变就不重画：轮询每 300ms 跑一次，若每次都把 #actions 的节点换掉，
     * 手指按下去的按钮正好被替换，click 就落在一个已经不在文档里的节点上——
     * 表现就是「碰 / 吃 / 杠 / 胡 点了没反应」。所以跟手牌一样缓存一份 html 比较。
     */
    var box = $('actions');
    if (box.__html !== html) {
        box.innerHTML = html;
        box.__html = html;
    }
    syncDiscardLabel();
    syncTingButton();
    setHuBig(opts.indexOf('HU') >= 0);
}

/**
 * 扣听按钮跟着选中的牌走：服务端给了 tingDiscardIds（打掉哪些牌能听），
 * 只有选中的这张在里面才让点，顺便把牌名写在按钮上——
 * 以前是「够张数就亮」，选错牌点下去只会被服务端拒掉。
 */
function syncTingButton() {
    var btn = document.querySelector('#actions button[data-act="TING"]');
    if (!btn) {
        return;
    }
    var ids = (S.view && S.view.tingDiscardIds) || [];
    var sel = S.selectedId;
    var ok = sel !== null && sel !== undefined && ids.indexOf(sel) >= 0;
    btn.disabled = !ok;
    btn.classList.toggle('off', !ok);
    if (!ok) {
        btn.textContent = '扣听';
        btn.title = '选一张打出去能听的牌';
        return;
    }
    var el = document.querySelector('#myHand .tile.selected');
    var code = el ? parseInt(el.getAttribute('data-code'), 10) : -1;
    btn.textContent = code >= 0 ? '扣听 打' + tileName(code) : '扣听';
    btn.title = '打这张出去听牌，整手扣倒，胡牌翻倍';
}

/** 能胡就把牌桌正中的大金按钮亮出来，点一下就是胡 */
function setHuBig(on) {
    var btn = $('huBig');
    if (!btn) {
        return;
    }
    btn.classList.toggle('hidden', !on);
}

/** 出牌按钮跟着选中的牌走：显示「出 3条」，好让默认选中的刚摸牌一眼看得出来 */
function syncDiscardLabel() {
    var btn = document.querySelector('#actions button[data-act="DISCARD"]');
    if (!btn) {
        return;
    }
    var sel = document.querySelector('#myHand .tile.selected');
    if (!sel) {
        btn.textContent = '出牌';
        return;
    }
    btn.textContent = '出 ' + tileName(parseInt(sel.getAttribute('data-code'), 10));
}

function hideLogDrawer() {
    $('logDrawer').classList.remove('open');
    hide($('logMask'));
}
