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

/* ---------------------------- 手牌自适应 ---------------------------- */
/*
 * App 里整页按屏高缩放，横屏的 CSS 视口很宽，固定 40px 的牌看着就小。
 * 这里按「13 张手牌 + 1 张摸牌」这个最宽的情况一次算死牌宽：
 * 整行正好从左到右铺满；牌数变少时牌也不再变大变小。
 * 牌太高时再把容器一起长高，并把向上重叠的那段负 margin 收回来，
 * 免得牌头顶到上面那排副露。
 */
var handFitW = 0;
// 13 张手牌 + 摸到的那 1 张，按最宽的情况定牌宽
var HAND_FIT_SLOTS = 14;
// 摸牌和手牌之间额外让开的距离（tile.css 里 .drawn-slot 的 margin-left）
var HAND_DRAWN_GAP = 18;

function fitHandSize(box) {
    if (!box.children.length) {
        return;
    }
    var cs = getComputedStyle(box);
    var padT = parseFloat(cs.paddingTop) || 0;
    var padB = parseFloat(cs.paddingBottom) || 0;
    var padL = parseFloat(cs.paddingLeft) || 0;
    var padR = parseFloat(cs.paddingRight) || 0;
    // 老内核不认 flex 的 gap：退回用子元素 margin 撑开（me.css 有对应兜底）
    var gap = parseFloat(cs.columnGap);
    var gapCount = HAND_FIT_SLOTS - 1;
    if (!(gap >= 0)) {
        gap = parseFloat(getComputedStyle(box.children[0]).marginRight) || 0;
        // margin-right 每张都有（连最后一张也算），不是 n-1 段间隔
        gapCount = HAND_FIT_SLOTS;
    }
    var avail = box.clientWidth - padL - padR - 1;
    if (avail <= 0) {
        return;
    }
    var value = (avail - gap * gapCount - HAND_DRAWN_GAP) / HAND_FIT_SLOTS;
    // 2.0.0：牌高上限从「屏幕三成 / 100px」放到「屏幕 34% / 150px」，
    // 13 张手牌在手机横屏上能铺满整屏宽，老人隔远也认得出牌面。
    value = Math.min(value, (window.innerHeight || 0) * 0.34 / 1.42, 150);
    value = Math.max(value, 30);
    value = Math.floor(value * 10) / 10;
    if (value === handFitW) {
        return;
    }
    handFitW = value;
    box.style.setProperty('--hand-w', value + 'px');
    box.style.setProperty('--w', value + 'px');

    if (box.__baseH == null) {
        var h0 = box.getBoundingClientRect().height;
        if (h0 > 0) {
            box.__baseH = h0;
        }
    }
    var need = Math.ceil(value * 1.42 + padT + padB) + 2;
    if (box.__baseH != null && need > box.__baseH) {
        var rowGap = parseFloat(getComputedStyle(box.parentNode).rowGap);
        if (!(rowGap >= 0)) {
            rowGap = 0;
        }
        box.style.height = need + 'px';
        box.style.marginTop = (4 - rowGap - padT) + 'px';
    } else {
        box.style.height = '';
        box.style.marginTop = '';
    }
}

var handFitTimer = 0;

function scheduleHandFit() {
    if (handFitTimer) {
        clearTimeout(handFitTimer);
    }
    handFitTimer = setTimeout(function () {
        handFitTimer = 0;
        var box = $('myHand');
        if (box) {
            fitHandSize(box);
        }
    }, 140);
}

function renderHand(view) {
    var list = (view.myHand || []).slice();
    var drawn = null;
    if (view.drawnTileId >= 0) {
        for (var index = list.length - 1; index >= 0; index--) {
            if (list[index].id === view.drawnTileId) {
                // 刚摸到的牌一律单独抽出来摆最右边，混牌也不例外：
                // 服务端摸牌（正面摸、杠后从牌尾补、扭牌补牌）都会把这张记成 drawnTileId，
                // 打完这张 draftedId 就没了，整手回到 sortHand 的顺序
                drawn = list.splice(index, 1)[0];
                break;
            }
        }
    }
    sortHand(list, view.hunCode);
    // 扣听之后整手牌扣倒：自己也不许再看，只留刚摸进来的那张（摸什么打什么）
    var meP = playerBySeat(view, view.mySeat) || {};
    var handDown = !!meP.ting;
    // 点一张打一张，不再有「默认选中刚摸的牌」这一步，牌也不会被抬起来
    // 能扣听的那几张角上有金色「听」，点它就是「出这张 + 整手扣倒」
    var tingIds = view.tingDiscardIds || [];
    // 每张能扣听的牌听什么：tileId → {count, names}，用来在牌角写「听3」、标题写明听哪几张
    // 设置里关掉「听牌提示」后就不再显示数量，牌角退回原来的「听」
    var hintOn = true;
    try {
        hintOn = loadSettings().tingHint !== false;
    } catch (e) {
        hintOn = true;
    }
    var tingMap = {};
    var hints = hintOn ? (view.tingHints || []) : [];
    for (var index = 0; index < hints.length; index++) {
        tingMap[hints[index].tileId] = hints[index];
    }
    // 只有轮到自己、服务端也把出牌权交出来了，手牌才画成可点：
    // 定庄、摇骰、定混、等别人出牌这些时候牌是「死」的，不留手型光标，
    // 免得看着像能出、点了没反应
    var touchCls = (view.phase === 'TURN' && view.currentSeat === view.mySeat)
        ? ' clickable' : '';
    var html = '';
    for (var index = 0; index < list.length; index++) {
        var value = list[index];
        if (handDown) {
            // 扣倒的牌只画个牌背，连自己都看不出是什么
            html += '<i class="back in-hand-back"></i>';
            continue;
        }
        var isTing = tingIds.indexOf(value.id) >= 0;
        var hint = tingMap[value.id];
        html += tileHTML(value.code, {
            id: value.id,
            cls: (touchCls || '') + (value.code >= 34 ? ' in-hand-flower' : '')
                + (isTing ? ' can-ting' : ''),
            title: value.code >= 34 ? '花牌，点一下扭花'
                : (isTing && hint
                    ? '打这张扣听，听 ' + hint.names.join('、') + '（' + hint.count + ' 张）'
                    : (value.name || tileName(value.code))),
            attrs: isTing && hint ? ' data-ting="听' + hint.count + '"' : ''
        });
    }
    if (drawn) {
        // 扣听时唯一看得见的就是刚摸进来的这张：摸什么打什么，不用挑。
        // drawn-slot 是「和手牌隔开」的那个类：飞入动画结束后 just-drawn 会被摘掉，
        // 间隔得挂在另一个类上，不然牌一落定就贴回手牌里，看不出哪张是新摸的
        var isTingDrawn = tingIds.indexOf(drawn.id) >= 0;
        var hintDrawn = tingMap[drawn.id];
        html += tileHTML(drawn.code, {
            id: drawn.id,
            cls: 'just-drawn drawn-slot' + touchCls + (drawn.code >= 34 ? ' in-hand-flower' : '')
                + (isTingDrawn ? ' can-ting' : ''),
            title: drawn.code >= 34 ? '花牌，点一下扭花'
                : (isTingDrawn && hintDrawn
                    ? '打这张扣听，听 ' + hintDrawn.names.join('、') + '（' + hintDrawn.count + ' 张）'
                    : (drawn.name || tileName(drawn.code))),
            attrs: isTingDrawn && hintDrawn ? ' data-ting="听' + hintDrawn.count + '"' : ''
        });
    }
    // 内容没变就不重画：避免轮询时把手牌 DOM 换掉，导致点击落在被移除的节点上（点了没反应）
    var box = $('myHand');
    var handChanged = box.__html !== html;
    if (handChanged) {
        box.innerHTML = html;
        box.__html = html;
    }
    // 牌数变了、屏幕变了都可能改可用宽度；只在内容变了或视口尺寸变了才量，
    // 老机器上每次轮询 getComputedStyle + clientWidth 也是一笔开销
    var vw = window.innerWidth || 0;
    var vh = window.innerHeight || 0;
    if (handChanged || box.__lastW !== vw || box.__lastH !== vh) {
        box.__lastW = vw;
        box.__lastH = vh;
        fitHandSize(box);
    }
}

/**
 * 牌面图出问题时清掉手牌缓存，逼下一轮轮询把整手重画一遍。
 * 手牌有「内容没变就不重画」的缓存，图换了 URL 也照样跳过，牌面就会一直卡在旧图上。
 */
function invalidateHandCache() {
    var box = $('myHand');
    if (box) {
        box.__html = '';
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
        html += '<button class="act peng" data-act="PENG">碰</button>';
    }
    if (has('GANG')) {
        html += '<button class="act gang" data-act="GANG">杠</button>';
    }
    if (has('CHI')) {
        var chis = view.chiOptions || [];
        for (var index = 0; index < chis.length; index++) {
            html += '<button class="act chi" data-act="CHI" data-idx="' + index + '">吃 '
                + escapeHtml(chis[index].names) + '</button>';
        }
    }
    if (has('AN_GANG')) {
        var list = view.anGangCodes || [];
        for (var index = 0; index < list.length; index++) {
            html += '<button class="act gang" data-act="AN_GANG" data-code="' + list[index] + '">暗杠 '
                + tileName(list[index]) + '</button>';
        }
    }
    if (has('BU_GANG')) {
        var bl = view.buGangCodes || [];
        for (var index = 0; index < bl.length; index++) {
            html += '<button class="act gang" data-act="BU_GANG" data-code="' + bl[index] + '">补杠 '
                + tileName(bl[index]) + '</button>';
        }
    }
    // 扭花得自己点。按钮上只写「扭花」两个字：后面跟的「×几」「明花/暗花、每家几分」
    // 在牌桌上一排按钮里挤成一团小字，老人根本看不清，也不影响这一步怎么点
    if (has('NIU_HUA')) {
        html += '<button class="act niu" data-act="NIU_HUA">扭花</button>';
    }
    ['NIU_WIND', 'NIU_JI_DONG_NAN', 'NIU_ZFB'].forEach(function (t) {
        if (has(t)) {
            html += '<button class="act niu" data-act="' + t + '">' + ACT_LABEL[t] + '</button>';
        }
    });
    if (has('NIU_MORE')) {
        var more = view.niuMoreCodes || [];
        for (var index = 0; index < more.length; index++) {
            html += '<button class="act niu" data-act="NIU_MORE" data-code="' + more[index] + '">'
                + ACT_LABEL.NIU_MORE + '</button>';
        }
    }
    // 出牌、扣听都不再放按钮：手牌上点一下就出，能听的那几张角上有「听」。
    // 能胡的时候这个按钮写「不胡」：别人点的炮可以不要，等自摸再胡，别让人只能被迫胡
    if (has('PASS')) {
        var canHu = has('HU');
        html += '<button class="act pass' + (canHu ? ' buhu' : '') + '" data-act="PASS">'
            + (canHu ? '不胡' : '过') + '</button>';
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
    setHuBig(opts.indexOf('HU') >= 0);
    // 这些按钮摆在这儿不会自己走：15 秒没人点，就过这一手并把整座交给电脑
    // 只有「胡」没有「过」的时候 #actions 是空的，牌桌正中那颗大金按钮也算一次等待
    var claiming = !!html || opts.indexOf('HU') >= 0;
    // 2.0.160：桌上只剩自己一个真人（单机）时不排 15 秒托管。
    // 服务端对这种局面本来就是「不催你，最多 3 分钟兜底」，前端却 15 秒抢先把座位交给电脑，
    // 玩家抬头就看到「托管中」，点牌没反应 —— 看着就是牌局卡死、没法继续。
    var humansNow = 0;
    (view.players || []).forEach(function (p) {
        if (p && !p.empty && !p.ai) { humansNow++; }
    });
    // 键 = 按钮串 | 本局第几手 | 这一手第几手牌。服务端下发的是 roomHandNo / handNo，
    // 原先这里读的 view.turnNo 从来没下发过（老代码残留），恒为 0，等于少一层区分。
    startClaimClock(claiming && humansNow > 1
        ? (html || 'hu') + '|' + (view.roomHandNo || 0) + '|' + (view.handNo || 0)
        : '');
}

/** 能胡就把牌桌正中的大金按钮亮出来，点一下就是胡 */
function setHuBig(on) {
    var btn = $('huBig');
    if (!btn) {
        return;
    }
    btn.classList.toggle('hidden', !on);
}

function hideLogDrawer() {
    $('logDrawer').classList.remove('open');
    hide($('logMask'));
}

// 旋转屏幕 / 改变窗口大小时，手牌区宽度变了，重新按宽度铺一遍
window.addEventListener('resize', scheduleHandFit);
