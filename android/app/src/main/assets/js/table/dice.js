/* 青岛麻将 · 摇骰：定庄骰、翻混骰的过场动画 */
'use strict';

var PIPS = {
    1: [[2, 2]],
    2: [[1, 1], [3, 3]],
    3: [[1, 1], [2, 2], [3, 3]],
    4: [[1, 1], [1, 3], [3, 1], [3, 3]],
    5: [[1, 1], [1, 3], [2, 2], [3, 1], [3, 3]],
    6: [[1, 1], [2, 1], [3, 1], [1, 3], [2, 3], [3, 3]]
};

function dieHTML(value) {
    var v = Math.max(1, Math.min(6, value || 1));
    var cells = PIPS[v];
    var out = '<div class="die">';
    for (var i = 0; i < cells.length; i++) {
        out += '<i style="grid-area:' + cells[i][0] + ' / ' + cells[i][1] + '"></i>';
    }
    return out + '</div>';
}

var diceTimers = [];

function clearDiceTimers() {
    for (var i = 0; i < diceTimers.length; i++) {
        clearTimeout(diceTimers[i]);
        clearInterval(diceTimers[i]);
    }
    diceTimers = [];
    stopDiceFx();
}

function later(fn, ms) {
    var id = setTimeout(fn, ms);
    diceTimers.push(id);
    return id;
}

var diceBusy = false;
var diceBusyAt = 0;
/** 骰子锁的保险丝定时器 */
var diceBusyGuard = 0;

/**
 * 骰子动画卡死时的保险丝。
 *
 * <p>老内核（Chrome 76 + 国产 ROM）上视频的 loadeddata / ended 偶尔不回调，
 * 动画的收尾回调就永远不来，diceBusy 一直挂着 true——手牌被锁住，点哪张都出不去，
 * 玩家只会说「打不出去牌」。这里兜一个上限：到点直接放开，牌可以正常出。
 */
function armDiceGuard() {
    if (diceBusyGuard) {
        clearTimeout(diceBusyGuard);
    }
    diceBusyGuard = setTimeout(function () {
        diceBusyGuard = 0;
        if (diceBusy) {
            diceBusy = false;
            diceBusyAt = 0;
        }
    }, 6000);
}

function hideDice() {
    clearDiceTimers();
    if (diceBusyGuard) {
        clearTimeout(diceBusyGuard);
        diceBusyGuard = 0;
    }
    diceBusy = false;
    diceBusyAt = 0;
    later(function () {
        hide($('diceLayer'));
    }, 240);
}

var DICE_FX_SRC = '/fx/dice/dice-';
var DICE_STOP_SRC = '/fx/dice/';
var DICE_FX_MS = 1400;
var diceFxGen = 0;
var diceFxVideos = [];

function stopDiceFx() {
    diceFxGen++;
    for (var i = 0; i < diceFxVideos.length; i++) {
        try {
            diceFxVideos[i].pause();
        } catch (e) {}
    }
    diceFxVideos = [];
}

function playDiceFx(pair, a, b, done) {
    if (!pair) { if (done) done(); return; }
    var gen = ++diceFxGen;
    diceFxVideos = [];
    pair.innerHTML = '';
    var items = [];
    var values = [Math.max(1, Math.min(6, a || 1)), Math.max(1, Math.min(6, b || 1))];
    var finished = false;
    var loadedCount = 0;

    function finish() {
        if (finished || gen !== diceFxGen) return;
        finished = true;
        for (var i = 0; i < items.length; i++) {
            var it = items[i];
            try { it.video.pause(); } catch (e) {}
            it.video.style.display = 'none';
            it.img.src = DICE_STOP_SRC + values[i] + '.png';
            it.img.style.display = 'block';
            it.img.style.visibility = 'visible';
        }
        if (done) done();
    }

    function settle() {
        loadedCount++;
        if (loadedCount < 2) return;
        for (var i = 0; i < items.length; i++) {
            if (items[i].failed) {
                items[i].img.style.display = 'block';
                items[i].img.style.visibility = 'visible';
            } else {
                items[i].video.style.visibility = 'visible';
            }
        }
        if (gen === diceFxGen) later(finish, DICE_FX_MS);
    }

    for (var k = 0; k < 2; k++) {
        (function (idx) {
            var video = document.createElement('video');
            video.className = 'dice-fx-img';
            video.muted = true;
            video.autoplay = true;
            video.loop = true;
            video.setAttribute('muted', '');
            video.setAttribute('playsinline', '');
            video.setAttribute('webkit-playsinline', '');
            // 不要原生控件：部分 ROM 会在骰子视频上盖播放按钮
            video.controls = false;
            video.removeAttribute('controls');
            video.preload = 'auto';
            // 透明 poster：出帧前内核会画一个带播放三角的灰色占位框，挂上就不闪
            video.poster = '/images/blank.png';
            // 关键：不要设 visibility:hidden 或 opacity:0 — Chrome 76 会对隐藏的
            // video 做性能优化跳过解码，loadeddata 永远不触发
            // video 创建时就可见，播放失败时才降级到 img
            video.style.display = 'block';
            video.style.visibility = 'visible';

            var img = document.createElement('img');
            img.className = 'dice-fx-img';
            img.alt = '';
            img.style.display = 'none';
            img.style.visibility = 'hidden';
            var item = {video: video, img: img, failed: false};
            var settled = false;
            function mark() {
                if (settled) return;
                settled = true;
                settle();
            }
            function fallback() {
                item.failed = true;
                video.__diceDone = true;
                try { video.pause(); } catch (e) {}
                video.style.display = 'none';
                img.src = DICE_STOP_SRC + values[idx] + '.png';
                img.style.display = 'block';
                img.style.visibility = 'visible';
                mark();
            }

            // 赋 src 就会自动加载，别再手动 load()（老内核上会和随后的 pause/play 打架）
            video.src = DICE_FX_SRC + values[idx] + '.mp4';

            // 事件链：playing 是最可靠的"真在播"证据
            video.addEventListener('loadeddata', function () {
                tryPlayDice(video, 0);
            });
            video.addEventListener('canplay', function () {
                tryPlayDice(video, 0);
            });
            video.addEventListener('playing', mark);
            video.addEventListener('error', fallback);

            pair.appendChild(video);
            pair.appendChild(img);
            // 把降级函数挂到 item 上：下面 2.5 秒兜底的那个循环在 IIFE 外面，
            // 拿不到这里的 fallback，只能从 items 里取
            item.fallback = fallback;
            items.push(item);
            diceFxVideos.push(video);

            // 立即尝试第一次 play
            tryPlayDice(video, 0);
        })(k);
    }
    // 兜底：如果播放一直没成功，2.5 秒后强制降级到 img
    setTimeout(function () {
        for (var i = 0; i < items.length; i++) {
            if (gen === diceFxGen && !items[i].failed) {
                items[i].fallback();
            }
        }
    }, 2500);
    later(finish, DICE_FX_MS + 500);
}

/** 骰子 video 的 pause→play + 递增延迟 retry */
function tryPlayDice(video, attempt) {
    if (!video || video.__diceDone) return;
    attempt = attempt || 0;
    var maxAttempts = 6;
    try {
        video.muted = true;
        video.loop = true;
        // 首次直接 play；重试/恢复时才 pause→play，避免老内核把加载中的流掐断
        if (attempt > 0 || !video.paused) {
            try { video.pause(); } catch (e) {}
        }
        var p = video.play();
        if (p && p.catch) {
            p.catch(function () {
                if (attempt < maxAttempts && !video.__diceDone) {
                    var delay = [100, 250, 500, 800, 1300, 2000][attempt];
                    setTimeout(function () { tryPlayDice(video, attempt + 1); }, delay);
                }
            });
        }
    } catch (e) {}
}

function preloadDiceFx() {
    for (var v = 1; v <= 6; v++) {
        var el = document.createElement('video');
        el.preload = 'auto';
        el.muted = true;
        el.src = DICE_FX_SRC + v + '.mp4';
    }
}

function diceRowHTML(r, view) {
    return '<div class="dice-row" data-seat="' + r.seat + '">'
        + '<span class="dice-who">' + escapeHtml(r.name) + '</span>'
        + '<span class="dice-pair-mini"></span>'
        + '<span class="dice-total">…</span>'
        + '</div>';
}

function playDealerDice(view, rolls, done) {
    var box = $('diceRows');
    box.innerHTML = rolls.map(function (r) { return diceRowHTML(r, view); }).join('');
    var rows = box.children;
    var i = 0;
    function next() {
        if (i >= rolls.length) {
            var dealer = playerBySeat(view, view.dealerSeat) || {};
            var max = 0;
            var maxCount = 0;
            for (var k = 0; k < rolls.length; k++) max = Math.max(max, rolls[k].total);
            for (var n = 0; n < rolls.length; n++) if (rolls[n].total === max) maxCount++;
            for (var m = 0; m < rows.length; m++) if (rolls[m].seat === view.dealerSeat) rows[m].classList.add('win');
            $('dealerNote').innerHTML = '点大坐庄：<b>' + escapeHtml(dealer.name || '?') + '</b>'
                + (dealer.wind ? '（' + dealer.wind + '家）' : '') + ' 以 <b>' + max + '</b> 点坐庄'
                + (maxCount > 1 ? '，同点由前位坐庄' : '')
                + (view.tableNo > 1
                    ? '<br>第 <b>' + view.tableNo + '</b> 桌开桌，重新摇骰定庄（第 1 圈东风）'
                    : '<br>确认庄家（东风）后，庄家连庄不换庄，输了换下家，4 圈打完换新桌');
            if (done) done();
            return;
        }
        var row = rows[i];
        var pair = row.querySelector('.dice-pair-mini');
        var totalEl = row.querySelector('.dice-total');
        row.classList.add('rolling');
        totalEl.textContent = '摇…';
        var cur = rolls[i];
        var rowStart = Date.now();
        playDiceFx(pair, cur.a, cur.b, function () {
            totalEl.innerHTML = '<b>' + cur.total + '</b> 点';
            row.classList.remove('rolling');
            row.classList.add('done');
            i++;
            var wait = Math.max(0, 900 - (Date.now() - rowStart));
            later(next, 120 + wait);
        });
    }
    next();
}

var dealerDiceShown = null;
var dealDiceShown = null;
var dealDice2Shown = null;
var hunDiceShown = null;

function handKeyOf(view) {
    return (view.roomId || '') + '#' + (view.handNo == null ? 0 : view.handNo)
        + '#' + (view.tableNo || 1);
}

function playDealerDiceOverlay(view) {
    var rolls = view.diceRolls || [];
    if (!rolls.length) {
        diceBusy = false; diceBusyAt = 0; return;
    }
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '四家摇骰定庄';
    hideDealerSay();
    $('dealerNote').innerHTML = '依次摇骰中…';
    $('diceRows').innerHTML = '';
    $('hunNote').innerHTML = '';
    $('hunDiceBox').innerHTML = '';
    $('hunDiceBlock').classList.add('hidden');
    playDealerDice(view, rolls, function () { later(hideDice, 1800); });
}

function playHunDiceOverlay(view) {
    var h = view.hunDice || {a: 1, b: 1, total: 2};
    if (!h.total) { diceBusy = false; diceBusyAt = 0; return; }
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '庄家摇骰定混';
    hideDealerSay();
    $('diceRows').innerHTML = '';
    var dealer = playerBySeat(view, view.dealerSeat) || {};
    $('dealerNote').innerHTML = '由庄家 <b>' + escapeHtml(dealer.name || '庄家')
        + '</b> 摇骰，每局都重新摇，混牌位置每局都不一样';
    $('hunDiceBlock').classList.remove('hidden');
    $('hunDiceBox').innerHTML = '';
    $('hunNote').innerHTML = '摇骰中…';
    playDiceFx($('hunDiceBox'), h.a, h.b, function () {
        var rerolls = h.rerolls | 0;
        $('hunNote').innerHTML = (rerolls > 0
                ? '<span class="hun-reroll">翻到花牌，花牌不能定混，重新摇骰 ' + rerolls + ' 次</span><br>'
                : '')
            + '骰子 ' + h.a + ' + ' + h.b + ' = <b>' + h.total
            + '</b>，从牌尾往回数第 <b>' + h.total + '</b> 墩，翻开「<b>'
            + escapeHtml(view.hunIndicator || '无') + '</b>」';
        later(hideDice, 1600);
    });
}

function dealDiceRowHTML(name) {
    return '<div class="dice-row">'
        + '<span class="dice-who">' + escapeHtml(name) + '</span>'
        + '<span class="dice-pair-mini"></span>'
        + '<span class="dice-total">—</span>'
        + '</div>';
}

var DEAL_RHYMES = {
    9: {text: '九，家家有', plain: '留 9 叠作牌尾，四家门前都有份'},
    10: {text: '十，三把不干', plain: '留 10 叠作牌尾，分三把抓完还剩一叠'},
    11: {text: '十一，三把干', plain: '留 11 叠作牌尾，分三把抓完'},
    12: {text: '十二，抓把剩三', plain: '留 12 叠作牌尾，抓一把还剩 3 叠'},
    13: {text: '十三，两把抓干', plain: '留 13 叠作牌尾，分两把抓完'},
    14: {text: '十四，抓把剩一', plain: '留 14 叠作牌尾，抓一把还剩 1 叠'},
    15: {text: '十五，抱着一头哭', plain: '留 15 叠作牌尾，最后那叠得抱着一头补'},
    16: {text: '十六，两家一凑', plain: '留 16 叠作牌尾，一家最后一叠配另一家第一叠凑着抓'},
    17: {text: '十七，从头开始抓', plain: '留 17 叠作牌尾，数到头再从牌头接着抓'}
};
var DEAL_RHYMES_AGAIN = {
    9: {text: '九，家家有，留一手', plain: '庄家自家 18 叠，留 9 叠，四家各抓一把还多留一手'},
    10: {text: '十，家家有', plain: '庄家自家 18 叠，留 10 叠，剩下 8 叠四家各抓一把正好抓完'},
    11: {text: '十一，三把不干', plain: '庄家自家 18 叠，留 11 叠，剩下 7 叠三把抓完还剩一叠'},
    12: {text: '十二，三把干', plain: '庄家自家 18 叠，留 12 叠，剩下 6 叠三把抓完'},
    13: {text: '十三，抓把剩三', plain: '庄家自家 18 叠，留 13 叠，剩下 5 叠抓一把还剩 3 叠'},
    14: {text: '十四，两把抓干', plain: '庄家自家 18 叠，留 14 叠，剩下 4 叠两把抓完'},
    15: {text: '十五，抓把剩一', plain: '庄家自家 18 叠，留 15 叠，剩下 3 叠抓一把还剩 1 叠'},
    16: {text: '十六，两把干', plain: '庄家自家 18 叠，留 16 叠，剩下两叠两把抓干'}
};

function dealRhymeOf(d) {
    var s = d.sum;
    if (s < 9 || s > 24) return null;
    if (d.total === 5 || d.total === 9) {
        if (s === 17) return { text: '十七，两家一凑', plain: '庄家自家 18 叠，留 17 叠，剩下一叠跟下家第一叠凑一把抓' };
        if (s === 18) return { text: '十八，从头开始抓', plain: '庄家自家 18 叠正好数满一段，牌头从自家第一叠接着抓' };
        if (s >= 19) {
            var overDealer = cnNum(s - 18);
            return { text: cnNum(s) + '，过' + overDealer, plain: '庄家自家 18 叠，留 ' + s + ' 叠作牌尾，数满一段 18 叠再过' + overDealer + '叠，牌头从第 ' + (s + 1) + ' 叠起' };
        }
        var again = DEAL_RHYMES_AGAIN[s];
        if (again) return again;
    }
    if (s >= 18) {
        var over = cnNum(s - 17);
        return { text: cnNum(s) + '，过' + over, plain: '留 ' + s + ' 叠作牌尾，数满一段 18 叠再过' + over + '叠，牌头从第 ' + (s + 1) + ' 叠起' };
    }
    return DEAL_RHYMES[s] || null;
}

var dealerSayTimers = [];
function hideDealerSay() {
    for (var i = 0; i < dealerSayTimers.length; i++) clearTimeout(dealerSayTimers[i]);
    dealerSayTimers = [];
    var box = $('dealerSay');
    if (!box) return;
    box.classList.add('hidden');
    box.classList.remove('below', 'out');
    box.innerHTML = '';
}

var CN_DIGITS = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];
function cnNum(n) {
    if (n < 10) return CN_DIGITS[n];
    if (n === 10) return '十';
    if (n < 20) return '十' + CN_DIGITS[n - 10];
    if (n === 20) return '二十';
    return '二十' + CN_DIGITS[n - 20];
}

function spokenDeal(d, r) {
    var a = cnNum(d.total);
    var b = cnNum(d.total2);
    var head = (d.total >= 10 || d.total2 >= 10) ? a + '、' + b + '，' : a + b;
    return head + (r ? r.text : cnNum(d.sum) + '，数数吧');
}

function speakDealRhyme(view, d, dealer) {
    var r = dealRhymeOf(d);
    var dealerName = (dealer && dealer.name) || '庄家';
    var say = spokenDeal(d, r);
    var plain = r ? r.plain
        : '这两把合计 ' + d.sum + '，没有对应的口诀，只能数：' + d.sum
        + ' 叠留作牌尾，牌头从第 ' + (d.sum + 1) + ' 叠起';
    showDealerSay(view, '<em>庄家 ' + escapeHtml(dealerName) + ' 念</em>'
        + '<b>「' + escapeHtml(say) + '」</b>'
        + '<span>' + escapeHtml(plain) + '</span>', 3000);
    sayDealRhyme(say, dealer && dealer.ai ? dealerName : '', [cnNum(d.total), cnNum(d.total2)]);
}

function showDealerSay(view, html, ms) {
    var box = $('dealerSay');
    if (!box) return;
    hideDealerSay();
    box.innerHTML = html + '<i class="dealer-say-tail"></i>';
    box.classList.remove('hidden', 'below', 'out');
    placeDealerSay(view);
    dealerSayTimers.push(setTimeout(function () { box.classList.add('out'); }, Math.max(0, ms - 300)));
    dealerSayTimers.push(setTimeout(hideDealerSay, ms));
}

function placeDealerSay(view) {
    var box = $('dealerSay');
    var meSeat = typeof view.mySeat === 'number' ? view.mySeat : 0;
    var seat = typeof view.dealerSeat === 'number' ? view.dealerSeat : meSeat;
    var sel = (typeof PLAYER_ANCHORS !== 'undefined'
        ? PLAYER_ANCHORS[((seat - meSeat) % 4 + 4) % 4] : '') || '#myHand';
    var anchor = document.querySelector(sel);
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var w = Math.max(240, Math.min(340, vw - 32));
    box.style.width = w + 'px';
    var h = box.offsetHeight || 96;
    var cx = vw / 2;
    var top = vh - h - 24;
    var below = false;
    if (anchor) {
        var a = anchor.getBoundingClientRect();
        if (a.width > 0) {
            cx = a.left + a.width / 2;
            below = (a.top + a.height / 2) < vh * 0.55;
            top = below ? a.bottom + 16 : a.top - h - 16;
        }
    }
    top = Math.min(Math.max(10, top), vh - h - 12);
    var left = Math.min(Math.max(10, cx - w / 2), vw - w - 10);
    var hand = document.querySelector('#myHand');
    if (hand) {
        var hr = hand.getBoundingClientRect();
        if (hr.height > 0 && top + h > hr.top && top < hr.bottom && left < hr.right && left + w > hr.left) {
            top = Math.max(10, hr.top - h - 12);
        }
    }
    box.style.left = left + 'px';
    box.style.top = top + 'px';
    box.classList.toggle('below', below);
    var tail = box.querySelector('.dealer-say-tail');
    if (tail) tail.style.left = Math.min(Math.max(14, cx - left - 7), w - 30) + 'px';
}

/**
 * 摇骰开门：**两把分三次展示**，每次只出一行：
 *   1) 庄家单独投两颗（单独一行） → 展示结果
 *   2) 指明「数到第 N 家 → 某某」（过渡文字，不摆骰子）
 *   3) 开门家单独投两颗（单独一行） → 展示结果 → 念口诀 → 开抓
 * 两把骰子服务端分两次放出来（dealDice / dealDice2），前端也走两次调用，
 * 第一次只摆庄家那一行，第二次只摆开门家那一行——绝不两家同屏。
 */
function playDealDiceOverlay(view) {
    var d1 = view.dealDice || {};
    var d2 = view.dealDice2 || {};
    var dealer = playerBySeat(view, view.dealerSeat) || {name: '庄家'};
    var opener = playerBySeat(view, d1.seat2) || {name: '?'};
    var ordinal = ((d1.seat2 - view.dealerSeat) % 4 + 4) % 4 + 1;

    function rollOne(row, a, b, done) {
        var pair = row.querySelector('.dice-pair-mini');
        var totalEl = row.querySelector('.dice-total');
        row.classList.add('rolling');
        totalEl.textContent = '摇…';
        playDiceFx(pair, a, b, function () {
            totalEl.innerHTML = '<b>' + (a + b) + '</b> 点';
            row.classList.remove('rolling');
            row.classList.add('done');
            done();
        });
    }

    function prepareOneRow() {
        clearDiceTimers();
        show($('diceLayer'));
        $('hunNote').innerHTML = '';
        $('hunDiceBox').innerHTML = '';
        $('hunDiceBlock').classList.add('hidden');
        hideDealerSay();
    }

    // ① 庄家单独投两颗：屏幕上只摆庄家这一行
    if (d1.total > 0 && dealDiceShown !== handKeyOf(view)) {
        dealDiceShown = handKeyOf(view);
        diceBusy = true;
        diceBusyAt = Date.now();
        armDiceGuard();
        prepareOneRow();
        $('diceTitle').textContent = '摇骰开门 · 第一把';
        $('diceRows').innerHTML = dealDiceRowHTML(dealer.name);
        $('dealerNote').innerHTML = '庄家 <b>' + escapeHtml(dealer.name)
            + '</b> 先投两颗，从自己数到谁家就由谁家再投';
        var dealerRow = $('diceRows').children[0];
        rollOne(dealerRow, d1.a, d1.b, function () {
            later(function () {
                clearDiceTimers();
                $('diceTitle').textContent = '数到第 ' + ordinal + ' 家';
                $('diceRows').innerHTML = '';
                $('dealerNote').innerHTML = '庄家 <b>' + escapeHtml(dealer.name)
                    + '</b> 投出 <b>' + d1.a + ' + ' + d1.b + ' = ' + d1.total
                    + '</b>，从自己数到第 <b>' + ordinal + '</b> 家 → <b>'
                    + escapeHtml(opener.name) + '</b>'
                    + (opener.ai ? '（电脑）' : '') + ' 投下一把';
                diceBusy = false;
            }, 1200);
        });
        return;
    }

    // ② 开门家单独投两颗：屏幕上只摆开门家这一行
    if (d2.total2 > 0 && dealDice2Shown !== handKeyOf(view)) {
        dealDice2Shown = handKeyOf(view);
        diceBusy = true;
        diceBusyAt = Date.now();
        armDiceGuard();
        prepareOneRow();
        $('diceTitle').textContent = '摇骰开门 · 第二把';
        $('diceRows').innerHTML = dealDiceRowHTML(opener.name);
        $('dealerNote').innerHTML = '由 <b>' + escapeHtml(opener.name)
            + '</b> 投这两颗，两把合起来就是牌尾留几叠';
        var openerRow = $('diceRows').children[0];
        rollOne(openerRow, d2.a2, d2.b2, function () {
            S.dealCountUntil = Date.now() + 3600;
            hideDice();
            speakDealRhyme(view, {
                a: d1.a, b: d1.b, total: d1.total, seat2: d1.seat2,
                a2: d2.a2, b2: d2.b2, total2: d2.total2, sum: d2.sum
            }, dealer);
        });
    }
}

var rollPromptShown = false;
var rollPromptKey = null;
var rollMode = 'DEAL';

function showRollPrompt(view) {
    var deal = view.rollKind === 'DEALER';
    var pick = view.rollKind === 'OPEN2';
    var who = playerBySeat(view, view.rollSeat) || {name: '庄家'};
    var dealer = playerBySeat(view, view.dealerSeat) || {name: '庄家'};
    var d1 = view.dealDice || {};
    // 定庄是四家各摇各的：我摇过之后提示要变（按钮收起、改等别人），
    // 所以「我摇没摇」也要算进缓存键，不然界面停在"摇骰子中…"不动
    var rolled = !!view.myRolled;
    var promptKey = handKeyOf(view) + '|' + (view.rollKind || '') + (deal ? (rolled ? '|done' : '|wait') : '');
    diceBusy = false;
    diceBusyAt = 0;
    if (rollPromptShown && rollPromptKey === promptKey) {
        // 缓存命中也得确认按钮真的在。服务端「轮到你投」这一拍会先 true 再 false
        // （开门两把之间要落一次结算，下一帧 rollKind 回到 OPEN），
        // false 的那一下会走下面把按钮藏掉；只认缓存，等到再 true 就直接 return，
        // 屏幕上就变成「话说轮到你投，却没有按钮」——2.0.142 真机第一局就卡在这里，
        // 100 秒后房间按假死收走，还扣了 2 分。
        var cachedMine = deal ? !rolled : view.rollSeat === view.mySeat;
        var cachedBtn = $('btnRollDice');
        if (!cachedMine) {
            return;
        }
        if (cachedBtn && !cachedBtn.classList.contains('hidden')) {
            // 2.0.160：按钮还在，但可能被上一拍点成了「摇骰子中…」。
            // 服务端在「点了也不算错」的那一拍会原样返回、rolled 没变，缓存命中就 return，
            // 按钮永远置灰 —— 玩家看到的就是骰子界面点不动。这里把它恢复成能点。
            if (cachedBtn.disabled) {
                cachedBtn.disabled = false;
                cachedBtn.textContent = '投骰子';
            }
            return;
        }
        rollPromptShown = false;
    }
    rollPromptShown = true;
    rollPromptKey = promptKey;
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = deal ? '请投骰子 · 定庄'
        : pick ? '请投骰子 · 数到你了' : '请投骰子 · 开门';
    $('diceRows').innerHTML = '';
    hideDealerSay();
    $('hunDiceBlock').classList.add('hidden');
    $('hunNote').innerHTML = '';
    var lead;
    if (deal) {
        // 还有哪几家没摇：列出来，先摇完的人能看见还等谁
        var pending = [];
        var rolledSeats = view.rolledSeats || [];
        (view.players || []).forEach(function (p) {
            if (!p.empty && !p.ai && rolledSeats.indexOf(p.seat) < 0) {
                pending.push(p.name);
            }
        });
        lead = '四家各摇两颗骰子比点数定庄，你也要摇自己那一颗。'
            + (pending.length ? '还没摇：<b>' + escapeHtml(pending.join('、')) + '</b>。' : '');
    } else if (pick) {
        lead = '庄家 <b>' + escapeHtml(dealer.name) + '</b> 摇 <b>'
            + (d1.a || '?') + ' + ' + (d1.b || '?') + ' = ' + (d1.total || '?')
            + '</b>，从自己数到你，这一把由你摇两颗；两把合起来才定牌尾留几叠。';
    } else if (view.rollSeat === view.mySeat) {
        lead = '抓牌前先摇骰开门：庄家是你，先摇两颗，数到哪家就由那家再摇两颗。';
    } else {
        lead = '抓牌前每局都要摇一次：庄家 <b>' + escapeHtml(who.name)
            + '</b> 摇两颗骰子，数到哪家就由那家再摇，定从谁家的墙、第几叠开始抓。';
    }
    var mine = deal ? !rolled : view.rollSeat === view.mySeat;
    var btn = $('btnRollDice');
    hide($('btnCloseDice'));
    if (mine) {
        $('dealerNote').innerHTML = lead
            + ((view.rollWaitSeconds > 0)
                ? '点一下掷出去；不投也没事，' + view.rollWaitSeconds + ' 秒后自动帮你摇。'
                : '点一下掷出去；不投就等你，最多等 3 分钟（先替你摇完，别让牌局卡住）。');
        show(btn); btn.disabled = false; btn.textContent = '投骰子';
        rollMode = 'DEAL';
    } else if (deal && rolled) {
        // 自己这一颗已经摇出去了：剩的是别人的骰子
        $('dealerNote').innerHTML = lead + '你已经摇过了，等其他人都摇完就定庄。';
        hide(btn);
    } else {
        $('dealerNote').innerHTML = lead + '等 <b>' + escapeHtml(who.name)
            + '</b> 摇完就好，不用你动手。';
        hide(btn);
    }
}

var hunRollPromptShown = false;
var hunRollPromptKey = null;

function showHunRollPrompt(view) {
    diceBusy = false;
    diceBusyAt = 0;
    if (hunRollPromptShown && hunRollPromptKey === handKeyOf(view)) {
        var again = $('btnRollDice');
        if (again && again.disabled) { again.disabled = false; again.textContent = '摇骰子'; }
        // 同上：补播动画可能把按钮藏了，缓存命中也要保证按钮真的在
        if (again && again.classList.contains('hidden')) { show(again); }
        return;
    }
    hunRollPromptShown = true;
    hunRollPromptKey = handKeyOf(view);
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '请摇骰子 · 定混';
    $('diceRows').innerHTML = '';
    hideDealerSay();
    $('hunDiceBlock').classList.add('hidden');
    $('hunNote').innerHTML = '';
    $('dealerNote').innerHTML = '牌抓完了，庄家摇两颗骰子翻混牌——从牌尾往回数，每局位置都不一样。'
        + ((view.remainingSeconds > 0)
            // 桌上只剩一个真人时服务端不催（剩 0 秒），只在 3 分钟后兜底
            ? '点一下掷出去；不投也没事，' + view.remainingSeconds + ' 秒后自动帮你摇。'
            : '点一下掷出去；不投就等你，最多等 3 分钟（先替你摇完，别让牌局卡住）。');
    hide($('btnCloseDice'));
    var btn = $('btnRollDice');
    show(btn); btn.disabled = false; btn.textContent = '摇骰子';
    rollMode = 'HUN';
}

function rollDiceNow() {
    var btn = $('btnRollDice');
    if (!btn || btn.disabled) return;
    if (rollMode === 'HUN') {
        btn.disabled = true; btn.textContent = '摇骰子中…';
        act('ROLL_HUN');
        setTimeout(function () {
            var b = $('btnRollDice');
            if (b && b.disabled && S.view && S.view.phase === 'ROLL_HUN') {
                b.disabled = false; b.textContent = '摇骰子';
            }
        }, 3000);
        return;
    }
    if (!S.roomId || !S.token) return;
    btn.disabled = true; btn.textContent = '摇骰子中…';
    api('/api/rooms/' + S.roomId + '/roll', {body: {token: S.token, ticket: S.ticket}})
        .then(function (view) {
            if (view && view.phase) { render(view); }
            // 2.0.160：服务端没推进（点了也不算错）时把按钮还原，别让它一直转「摇骰子中…」
            var b2 = $('btnRollDice');
            if (b2 && b2.disabled && view && view.awaitRoll) {
                b2.disabled = false; b2.textContent = '投骰子';
            }
        })
        .catch(function (err) { btn.disabled = false; btn.textContent = '投骰子'; toast(err && err.message ? err.message : '投骰失败'); });
}

function syncDice(view) {
    // --- 补播优先：蓝牙加入者晚到 / 房主被杀后接盘，phase 可能已经过了骰子阶段，
    //     但后端 state 里骰子信息还在 → 补播一遍动画，让加入者也看到完整开场 ---
    var key = handKeyOf(view);

    if (view.diceDecide && !view.awaitRoll && dealerDiceShown !== key) {
        // 只在「不用等人投骰」时补播四家骰子。定庄那一步四家的点数在服务端
        // 开局就算好了（diceA/diceB），以前这里不看 awaitRoll，抢在提示前面
        // 把四颗骰子全滚完，玩家根本没机会点自己那一颗，9 秒后只剩一句
        // 「等不到人投骰」——看着就是「我还没投，怎么就出数了」。
        dealerDiceShown = key; diceBusy = true; diceBusyAt = Date.now();
        armDiceGuard();
        playDealerDiceOverlay(view); return;
    }
    if (view.dealDice && view.dealDice.total > 0
        && (dealDiceShown !== key
            || (view.dealDice2 && view.dealDice2.total2 > 0 && dealDice2Shown !== key))) {
        playDealDiceOverlay(view); return;
    }
    if (view.hunEnabled && view.hunCode >= 0 && hunDiceShown !== key) {
        hunDiceShown = key; diceBusy = true; diceBusyAt = Date.now();
        armDiceGuard();
        playHunDiceOverlay(view); return;
    }

    // --- 补播都播完了（或不需要补播），再处理当前阶段的按钮提示 ---
    if (diceBusy) {
        // 2.0.160：已经轮到「我该投」时不能再拿动画忙当挡箭牌——动画回调一旦被打断，
        // 按钮就永远不出现，骰子界面停在那儿不动。
        var mineNow = view.awaitRoll
            && (view.rollKind === 'DEALER' ? !view.myRolled : view.rollSeat === view.mySeat);
        if (mineNow) {
            diceBusy = false; diceBusyAt = 0;
        } else if (!diceBusyAt || Date.now() - diceBusyAt < 15000) {
            return;
        } else {
            diceBusy = false; diceBusyAt = 0; hideDice();
        }
    }

    if (view.awaitRoll) { showRollPrompt(view); return; }
    if (rollPromptShown) { rollPromptShown = false; hide($('btnRollDice')); }
    if (view.phase === 'ROLL_HUN') {
        if (view.currentSeat === view.mySeat) { showHunRollPrompt(view); }
        else if (hunRollPromptShown) { hunRollPromptShown = false; hide($('btnRollDice')); }
        return;
    }
    if (hunRollPromptShown) { hunRollPromptShown = false; hide($('btnRollDice')); }
    if (!diceBusy && view.phase !== 'DEAL' && view.phase !== 'ROLL_HUN'
        && !$('diceLayer').classList.contains('hidden')) {
        hideDice();
    }
}
