/* 青岛麻将 · 牌桌：对手区、牌河、回合文案、计时条、整桌渲染 */
'use strict';

var SEAT_COLORS = ['#e3c37b', '#7fd0a8', '#8fb8e8', '#e8a48f'];
var ACT_LABEL = {
    HU: '胡', PENG: '碰', GANG: '杠', CHI: '吃', PASS: '过',
    DISCARD: '出牌', TING: '扣听', NIU_HUA: '扭花',
    NIU_WIND: '扭东南西北', NIU_JI_DONG_NAN: '扭幺鸡东南', NIU_ZFB: '扭中发白',
    NIU_MORE: '续扭'
};

/**
 * 牌桌左侧浮着的「混」：直接摆出混牌这张牌（不是写个「混」字），
 * 牌面自己轻轻浮一下，一眼就知道这局哪张是混。牌没变就不重画。
 */
function renderHunThumb(view) {
    var box = $('hunFloatBox');
    var chip = $('hunChip');
    if (chip) {
        chip.style.display = 'none';
    }
    if (!box) {
        return;
    }
    var code = view.hunCode == null ? -1 : view.hunCode;
    var has = !!view.hunEnabled && code >= 0;
    var key = has ? ('c' + code) : 'none';
    if (box.__key === key) {
        // 牌没变也要重新贴一次位置：提示语长短会变，浮标得跟着挪
        if (has) {
            placeHunFloat(box);
        }
        return;
    }
    box.__key = key;
    if (!has) {
        box.innerHTML = '';
        box.classList.add('hidden');
        return;
    }
    box.classList.remove('hidden');
    // 用真正的牌（白牌底 + 牌面）拼出来，纯贴图没有牌身，缩到桌面尺寸会只剩几条杠
    box.innerHTML = '<span class="hun-thumb">'
        + tileHTML(code, { size: 'mini' })
        + '<i class="hun-badge">混</i>'
        + '</span>';
    placeHunFloat(box);
}

/**
 * 混牌浮标贴在牌桌左上角那块空处（对家副露左边、局数下面）。
 *
 * <p>以前是按牌海中线往左 100px 钉的，牌海一摆满就压在牌上，
 * 老人看不清河里打了什么；现在挂到顶栏那一行的左端——那块地方一直是空的
 * （对家的副露从中间才开始摆），上下不会碰到牌海，也不会被 pool 的框裁掉。
 * <p>纵向跟顶栏垂直居中对齐，横向离左边留 4px。
 */
function placeHunFloat(box) {
    var band = document.querySelector('#game.t2 .t2-top');
    var pool = $('pool');
    if (!box) {
        return;
    }
    var host = box.offsetParent || box.parentElement;
    if (!host) {
        return;
    }
    var hr = host.getBoundingClientRect();
    var br = box.getBoundingClientRect();
    var bw = br.width || 30;
    var bh = br.height || 40;
    var left;
    var top;
    if (band) {
        var fr = band.getBoundingClientRect();
        // 顶栏左端是空的（对家副露在中段），把整张「混」摆进这条空带的正中
        left = fr.left - hr.left + 4;
        top = fr.top - hr.top + (fr.height - bh) / 2;
    } else if (pool) {
        // 兜底：万一顶栏不在，仍贴牌海左侧外面，尽量不压牌
        var pr = pool.getBoundingClientRect();
        left = pr.left - hr.left - bw - 6;
        top = pr.top - hr.top + 4;
    } else {
        return;
    }
    box.style.left = Math.max(2, Math.round(left)) + 'px';
    box.style.top = Math.max(2, Math.round(top)) + 'px';
}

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

/**
 * 只在内容真的变了才写 textContent。
 *
 * <p>牌桌每 380ms 轮询重画一遍，房间号、局数、牌墙张数这些绝大多数轮次都是同一个值；
 * 老机器上反复赋值会白白触发样式重算，攒起来就是肉眼可见的顿挫。
 */
function setText(el, text) {
    if (el && el.textContent !== text) {
        el.textContent = text;
    }
}

/** 玩家当前总分（带入的分数，输赢都记在这里） */
function balanceOf(p) {
    if (!p) {
        return 0;
    }
    return typeof p.totalScore === 'number' ? p.totalScore : (p.score || 0);
}

/**
 * 副露这一帧新添了哪几组：拿上一帧的组数比一下，多出来的打 fresh 标记，
 * 由 CSS 播一下「落桌」动画（吃碰杠扭都有反馈）。
 * 第一帧（刚进桌、刚重连）桌上可能早就吃碰杠过了，不弹。
 */
var meldSeen = {};

function freshMeldIndex(view, seat, len) {
    // 同一帧里对家会被画两次（顶上那排 + 右侧栏），这里按 view 缓存一次，
    // 免得第一处把「新增」用掉了，真正显示的那一处反而不播动画
    if (!view.__meldFresh) {
        view.__meldFresh = {};
    }
    if (!(seat in view.__meldFresh)) {
        var key = handKeyOf(view) + '#' + seat;
        var prev = meldSeen[key];
        meldSeen[key] = len;
        view.__meldFresh[seat] = prev == null ? len : Math.min(prev, len);
    }
    return view.__meldFresh[seat];
}

/** 三侧座位带里，座位卡 / 副露 / 牌背三件各挂在哪（id 一一对应，见 views/table.js） */
var OPP_PARTS = {
    oppTop: ['oppTopMelds', 'oppTopBacks'],
    oppLeft: ['meldLeft', 'oppLeftBacks'],
    oppRight: ['meldRight', 'oppRightBacks']
};

/**
 * 画一家对手。原型把「座位卡 / 副露 / 牌背」摆成三件并列，
 * 所以一次调用写三处：el（座位卡）、melds 容器、backs 容器。
 */
/**
 * 正在「四家摇骰定庄」、还没摇完：这时候不能把庄家亮出来。
 *
 * <p>定庄的点数在服务端开局就算好了（diceA/diceB 一起生成），前端要是一直按
 * dealerSeat 涂金、HUD 写庄名，就等于还没投骰先报了结果。
 */
function dealerPending(view) {
    return !!(view && view.awaitRoll && view.rollKind === 'DEALER');
}

function renderOpp(el, p, view, active) {
    if (!el) {
        return;
    }
    var parts = OPP_PARTS[el.id] || [];
    var meldBox = parts[0] ? $(parts[0]) : null;
    var backBox = parts[1] ? $(parts[1]) : null;
    if (!p || p.empty) {
        if (el.__html !== '') {
            el.innerHTML = '';
            el.__html = '';
        }
        if (meldBox) {
            meldBox.innerHTML = '';
            meldBox.__html = '';
            meldBox.classList.add('hidden');
        }
        if (backBox) {
            backBox.innerHTML = '';
            backBox.__html = '';
            backBox.classList.add('hidden');
        }
        return;
    }
    if (meldBox) {
        meldBox.classList.remove('hidden');
    }
    if (backBox) {
        backBox.classList.remove('hidden');
    }

    // 庄家和风位是两件事：风位固定、庄家在轮转。庄不再写字，整张信息框换金底（dealer，
    // 判定见 v2.css v2.56 块），风位角标照旧跟着庄家换金
    var isDealer = !dealerPending(view) && p.seat === view.dealerSeat;
    // BUG-070：谁被电脑托管 / 谁掉线了，直接在胶囊上挂一个小标，
    // 老人不用翻日志也知道这一家现在不是人在打
    var tag = '';
    if (p.managed) {
        tag = '<span class="t2-seat-tag pc"><i class="ic-pc"></i>托管</span>';
    } else if (p.disconnected) {
        tag = '<span class="t2-seat-tag off"><i class="ic-off"></i>掉线</span>';
    }
    var html = '<div class="t2-seat' + (active ? ' acting' : '')
        + (isDealer ? ' dealer' : '') + '">'
        + '<span class="t2-wind">' + escapeHtml(p.wind || '') + '</span>'
        + '<span class="t2-ava">' + escapeHtml((p.name || '?').slice(0, 1)) + '</span>'
        + '<div class="t2-seat-txt"><b>' + escapeHtml(p.name) + '</b>' + tag + '</div>'
        + '<span class="t2-score">' + balanceOf(p) + '<em>分</em></span>'
        + '</div>';
    if (el.__html !== html) {
        el.innerHTML = html;
        el.__html = html;
    }

    var melds = meldsHTML(p.melds, 'tiny', p.seat,
        freshMeldIndex(view, p.seat, (p.melds || []).length)) + flowersHTML(p, 'tiny');
    if (meldBox && meldBox.__html !== melds) {
        meldBox.innerHTML = melds;
        meldBox.__html = melds;
    }

    // 手牌从 13 变 14 张就是刚摸了一张：让最后那张闪一下，对手摸牌也看得见
    var n = p.handCount || 0;
    var grew = n > (backBox ? (backBox.__handCount || 0) : 0);
    var backs = '';
    for (var i = 0; i < n; i++) {
        backs += '<i class="bk' + (grew && i === n - 1 ? ' drawn' : '') + '"></i>';
    }
    if (backBox) {
        backBox.__handCount = n;
        if (backBox.__html !== backs) {
            backBox.innerHTML = backs;
            backBox.__html = backs;
        }
    }
}

/** 公共牌河已经画过的张数：比上一帧多出来的那张才播滑入动画 */
var riverSeen = 0;

/**
 * 四家的弃牌合并成一条，摆在桌面正中间。
 *
 * 不标是谁打的 —— 以前按东南西北摊在四个方向，手机横屏上左右两条基本在
 * 可视区之外，等于白画。现在只按打出的先后排，排满一行换行。
 * 被吃碰杠走的那张服务端已经从序列里撤掉，这里自然就少一张。
 */
function renderRivers(view) {
    var el = $('riverAll');
    if (!el) {
        return;
    }
    var line = discardLineOf(view);
    var total = line.length;
    // 第一帧（刚进桌、刚重连）不播动画，之后每多一张才滑一张
    var fresh = total > riverSeen ? riverSeen : total;
    riverSeen = total;
    var html = '';
    for (var i = 0; i < total; i++) {
        var cls = [];
        // 最新打出的一张描个边：不分座位之后没有「谁的门前」可看，只能靠这个落脚
        if (i === total - 1 && view.lastDiscard) {
            cls.push('last');
        }
        if (i >= fresh) {
            cls.push('in');
        }
        html += tileHTML(line[i].code, {size: 'small', cls: cls.join(' ')});
    }
    // 牌河一场能积到七十来张，380ms 全量重画在老机器上明显卡；
    // 没新牌打出来（绝大多数轮询）就整段不动
    if (el.__html !== html) {
        el.innerHTML = html;
        el.__html = html;
    }
    // 牌多了自动缩小，保证整条牌海都摊在可见区里，不用滑、也不会被手牌压住
    fitRiver(el, total);
}

/**
 * 按牌数把牌海缩到刚好放得下。
 *
 * <p>以前牌宽写死在 CSS 里（22~26px），一局打到后面四家七十来张，
 * 下面几排就超出手牌上沿，只能靠滚动看，等于看不到。这里从 CSS 的基准宽度
 * 往下试，找到「行数 × 行高」放得进可视高度的最大牌宽；实在放不下再降到 12px。
 * 可视高度会避开手牌区上沿，手里的牌不会挡住最后一排。
 *
 * @param {Element} el #riverAll
 * @param {number} count 牌河里一共几张
 */
function fitRiver(el, count) {
    if (!count) {
        return;
    }
    /*
     * 这函数会清 --river-w、再读 getComputedStyle / clientWidth / getBoundingClientRect，
     * 等于每次调用都逼浏览器同步排版一遍整桌。以前每 380ms 轮询都调，
     * 牌河里七十来张牌时老机器上一卡一卡的。牌数和屏幕尺寸都没变就不再量。
     */
    var fitKey = count + '|' + (el.clientWidth | 0) + '|' + (window.innerWidth | 0)
        + 'x' + (window.innerHeight | 0);
    if (el.__fitKey === fitKey) {
        return;
    }
    if (!el.clientWidth) {
        return;
    }
    el.__fitKey = fitKey;
    el.style.removeProperty('--river-w');
    var cs = getComputedStyle(el);
    var gap = parseFloat(cs.gap) || 2;
    var padTop = parseFloat(cs.paddingTop) || 0;
    var padBottom = parseFloat(cs.paddingBottom) || 0;
    var padLeft = parseFloat(cs.paddingLeft) || 0;
    var padRight = parseFloat(cs.paddingRight) || 0;
    var availW = Math.max(20, el.clientWidth - padLeft - padRight);
    var rect = el.getBoundingClientRect();
    var limitBottom = rect.bottom;
    var hand = $('myHand');
    if (hand) {
        // 手牌区压着牌海的下沿，可用的高度只算到手牌上方
        limitBottom = Math.min(limitBottom, hand.getBoundingClientRect().top);
    }
    var availH = Math.max(20, limitBottom - rect.top - padTop - padBottom);
    // CSS 里给这一屏定的基准牌宽：手机横屏一般 22px
    var base = parseFloat(cs.getPropertyValue('--river-w')) || 22;
    var best = 12;
    for (var w = Math.min(base, 34); w >= 12; w--) {
        var perRow = Math.max(1, Math.floor((availW + gap) / (w + gap)));
        var rows = Math.ceil(count / perRow);
        var needH = rows * Math.ceil(w * 1.42) + (rows - 1) * gap;
        if (needH <= availH) {
            best = w;
            break;
        }
    }
    el.style.setProperty('--river-w', best + 'px');
}

/** 优先用服务端的全局顺序；没有这个字段时（老数据、重连）把四家的弃牌拼起来兜底 */
function discardLineOf(view) {
    if (view.discardLine && view.discardLine.length) {
        return view.discardLine;
    }
    var out = [];
    (view.players || []).forEach(function (p) {
        if (p && p.discards && p.discards.length) {
            out = out.concat(p.discards);
        }
    });
    return out;
}

/* ------------------------------------------------------------------ */
/* 两侧副露栏                                                          */
/* ------------------------------------------------------------------ */

/**
 * 副露常驻两侧：左边上家在上一行、我在下一行，右边对家在上一行、下家在下一行。
 *
 * 桌面本身没有方向，风位又是相对庄家算的，所以三家谁是谁、谁坐庄，
 * 只能靠这两条栏讲清楚：风位徽章 + 座位关系 + 名字，庄家标「庄」。
 * 自己的吃碰扭摆进左下角，牌海在正中，不会被自己的副露压住。
 */
function renderMeldSides(view) {
    var me = typeof view.mySeat === 'number' ? view.mySeat : 0;
    renderMeldSide($('meldLeft'), [
        sidePlayer(view, (me + 3) % 4, '上家'),
        sidePlayer(view, me, '我')
    ], view);
    renderMeldSide($('meldRight'), [
        sidePlayer(view, (me + 2) % 4, '对家'),
        sidePlayer(view, (me + 1) % 4, '下家')
    ], view);
}

/** 副露分两堆：吃碰杠（最多两行）和扭牌（跟扭花一起排一行） */
function splitMelds(melds, fresh) {
    var out = {normal: [], niu: [], nFresh: 0, uFresh: 0};
    for (var i = 0; i < (melds || []).length; i++) {
        var m = melds[i];
        if (isNiuMeld(m)) {
            if (i < fresh) {
                out.uFresh += 1;
            }
            out.niu.push(m);
        } else {
            if (i < fresh) {
                out.nFresh += 1;
            }
            out.normal.push(m);
        }
    }
    return out;
}

/** 给玩家对象补一个座位关系词：上家 / 对家 / 下家 */
function sidePlayer(view, seat, rel) {
    var p = playerBySeat(view, seat);
    if (!p) {
        return null;
    }
    p.rel = rel;
    return p;
}

function renderMeldSide(el, list, view) {
    if (!el) {
        return;
    }
    var dealer = typeof view.dealerSeat === 'number' ? view.dealerSeat : -1;
    var html = '';
    for (var i = 0; i < list.length; i++) {
        var p = list[i];
        if (!p || p.empty) {
            continue;
        }
        var isDealer = p.seat === dealer;
        var cls = 'side-block';
        if (isDealer) {
            cls += ' is-dealer';
        }
        var melds = p.melds || [];
        var flowers = p.flowersOut || [];
        // 「我」没有副露也没有扭花时不占位，把宽度留给牌海
        if (p.rel === '我' && !melds.length && !flowers.length) {
            continue;
        }
        var split = splitMelds(melds, freshMeldIndex(view, p.seat, melds.length));
        html += '<div class="' + cls + '" data-seat="' + p.seat + '">' + sideHeadHTML(p, isDealer)
            + (split.normal.length
                ? '<div class="melds">' + meldsHTML(split.normal, 'tiny', p.seat, split.nFresh) + '</div>'
                : '')
            // 扭牌和扭出去的花并成一行，侧栏不再纵向挤
            + (split.niu.length || flowers.length
                ? '<div class="flower-row">'
                    + (split.niu.length ? meldsHTML(split.niu, 'tiny', p.seat, split.uFresh) : '')
                    + flowerTilesHTML(p, 'tiny')
                    + '</div>'
                : '')
            + '</div>';
    }
    if (el.__html !== html) {
        el.innerHTML = html;
        el.__html = html;
    }
    el.classList.toggle('hidden', !html);
}

/** 块头：风位 + 座位关系 + 名字 +「庄」标记 + 积分 */
function sideHeadHTML(p, isDealer) {
    var marks = '';
    if (isDealer) {
        marks += '<span class="side-mark dealer">庄</span>';
    }
    // 积分贴在最右边：看副露的时候顺手就能知道这家还剩多少分
    var score = balanceOf(p);
    return '<div class="side-head">'
        + '<span class="side-wind">' + escapeHtml(p.wind || '?') + '</span>'
        + '<span class="side-rel">' + escapeHtml(p.rel || '') + '</span>'
        + '<span class="side-name">' + escapeHtml(p.name || '') + '</span>'
        + marks
        + '<span class="score side-score' + (score <= 0 ? ' zero' : '') + '">'
        + escapeHtml(String(score)) + '</span>'
        + '</div>';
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

/* ---------------------------- 读秒 ---------------------------- */
/*
 * 倒计时不能跟着轮询跳：单机推送局（WS 在线）时前端 4 秒才回服务端对一次账，
 * 数字就成了 4 秒动一下。这里拿服务端给的秒数在本地对时，自己每 250ms 走一格，
 * 服务端的新值只用来校准：变大了说明是新的一轮（截止时间被重置），
 * 比本地小说明本地慢了，这两种情况才重新对时，否则数字会被拉回去原地打转。
 */
var timerBaseSec = -1;
var timerBaseAt = 0;
var timerLive = false;
var timerTickId = 0;

/** 本地推算这一秒还剩几秒 */
function timerSecLocal() {
    if (timerBaseSec <= 0) {
        return 0;
    }
    var passed = Math.floor((Date.now() - timerBaseAt) / 1000);
    return Math.max(0, timerBaseSec - passed);
}

/** 只刷读秒那个数字和紧急态，别的 DOM 一概不碰 */
function paintClock(sec) {
    var clock = $('turnClock');
    if (!clock) {
        return;
    }
    var show = timerLive && sec > 0;
    clock.classList.toggle('hidden', !show);
    if (!show) {
        clock.classList.remove('urgent');
        $('pool').classList.remove('urgent');
        $('centerTurn').classList.remove('urgent');
        return;
    }
    // 读秒就一个数字，挂在牌海上面那行最右边；最后 5 秒变暖色闪一下
    if (clock.__sec !== sec) {
        clock.__sec = sec;
        $('clockNum').textContent = sec;
    }
    var urgent = sec <= 5;
    clock.classList.toggle('urgent', urgent);
    $('pool').classList.toggle('urgent', urgent);
    $('centerTurn').classList.toggle('urgent', urgent);
}

/** 250ms 一跳：有倒计时的时候自己读表，不用等轮询 */
function tickClock() {
    if (!timerLive) {
        return;
    }
    // 已经回首页（S.view 被清空）就把定时器停掉，别在后台空转
    if (!S.view) {
        timerLive = false;
        timerBaseSec = 0;
        if (timerTickId) {
            clearInterval(timerTickId);
            timerTickId = 0;
        }
        return;
    }
    var sec = timerSecLocal();
    paintClock(sec);
    if (typeof soundOnTimer === 'function') {
        soundOnTimer(S.view, true, sec);
    }
}

function renderTimer(view) {
    var active = view.phase === 'TURN' || view.phase === 'RESPONSE' || view.phase === 'ROLL_HUN';
    var serverSec = Math.max(0, view.remainingSeconds | 0);
    var localSec = timerSecLocal();
    if (!active || serverSec <= 0) {
        timerBaseSec = 0;
        timerBaseAt = Date.now();
    } else if (timerBaseSec <= 0 || serverSec < localSec || serverSec > localSec + 1) {
        timerBaseSec = serverSec;
        timerBaseAt = Date.now();
    }
    timerLive = active && serverSec > 0;
    var sec = timerLive ? timerSecLocal() : 0;
    paintClock(sec);
    // 滴答、最后三秒的急响、轮到自己没出牌时催一句，都在这里挂
    soundOnTimer(view, timerLive, sec);
    if (timerLive && !timerTickId) {
        timerTickId = setInterval(tickClock, 250);
    } else if (!timerLive && timerTickId) {
        clearInterval(timerTickId);
        timerTickId = 0;
    }
}

/* 上一帧牌局签名：牌局没动就不重画，见 renderGame 开头 */
var lastRenderSig = '';

/** 进新房间时清掉签名缓存，免得两桌状态恰好相同就不画 */
function resetGameRenderCache() {
    lastRenderSig = '';
}

/*
 * 牌局签名：把整份 view 序列化，只剔掉纯倒计时字段。
 * 序列化一份几 KB 的 JSON 在老机器上也就 1ms 量级，
 * 而重拼整桌 HTML 字符串 + 逐块比对是几十毫秒，性价比很高。
 */
function renderSigOf(view) {
    var copy = {};
    for (var k in view) {
        if (k === 'remainingSeconds' || k === 'rollWaitSeconds') {
            continue;
        }
        copy[k] = view[k];
    }
    return JSON.stringify(copy);
}

/* 轮到我这手牌是从什么时候开始不动的（O-16：兜底前给个预警，别让牌自己飞了） */
var idleWarnKey = '';
var idleWarnAt = 0;
var idleWarned = false;
/** 兜底前多久提醒：服务端 3 分钟整座托管，这里提前 30 秒说一句 */
var IDLE_WARN_MS = 150000;

/**
 * O-16：轮到自己却一直不动，快到兜底时间时提前说一声。
 *
 * <p>服务端兜底是 3 分钟（`AiFlow.IDLE_FALLBACK_MS`），而且是静默的：
 * 玩家接个电话回来只看到牌少了一张，以为「牌自己飞了」。这里在 2 分 30 秒时提一句，
 * 让「替你走一步」变成一件他知道的事。
 *
 * @param {Object} view 房间视图
 */
function watchIdleFallback(view) {
    if (!view || view.phase !== 'TURN' || view.currentSeat !== view.mySeat) {
        idleWarnKey = '';
        idleWarnAt = 0;
        idleWarned = false;
        return;
    }
    // turnNo 服务端从不下发（恒 0），同一手牌里第二次轮到自己时键不变，发呆计时不会重置，
    // 会被误判成「发呆」直接弹警告。改用真实下发的 handNo + 摸到的牌。
    var key = 'h' + (view.roomHandNo || 0) + '-' + (view.handNo || 0)
        + '-' + (view.drawnTileId == null ? '' : view.drawnTileId) + '-' + view.currentSeat;
    var now = Date.now();
    if (key !== idleWarnKey) {
        idleWarnKey = key;
        idleWarnAt = now;
        idleWarned = false;
        return;
    }
    if (idleWarned || now - idleWarnAt < IDLE_WARN_MS) {
        return;
    }
    idleWarned = true;
    toast('再不动 30 秒，电脑就替你打这一张了', true);
}

function renderGame(view) {
    watchIdleFallback(view);
    // 轮询每 380ms 来一次，但绝大多数时候牌局根本没动过（等别人出牌、等响应）。
    // 以前每一轮都把整桌的 HTML 重拼一遍再逐块比对，老机器上主线程被占满，
    // 表现就是「一卡一卡的」。签名没变就只刷倒计时和骰子层，其它 DOM 一概不碰。
    var sig = renderSigOf(view);
    // 两个例外必须照常全量画：
    // 1) 抓牌过场（dealCountUntil）里牌墙随时间变，签名不变也得画；
    // 2) 结算阶段：烟花放完、胡牌大片播完都靠 renderResult 按时间推进。
    var dealing = S.dealCountUntil && Date.now() < S.dealCountUntil + 300;
    if (sig === lastRenderSig && !dealing && view.phase !== 'FINISHED') {
        renderTimer(view);
        syncDice(view);
        return;
    }
    lastRenderSig = sig;
    var meSeat = view.mySeat;
    trackDraw(view);
    setText($('infoRoom'), view.roomId);
    setText($('infoTable'), view.tableNo || 1);
    setText($('infoHand'), view.handName || '东一局');
    // 圈风比「第几圈」好认：东风圈 / 南风圈 / 西风圈 / 北风圈
    setText($('infoRound'), (view.roundWind || '东') + '风圈');
    setText($('infoWall'), view.wallCount || 0);
    setText($('infoHun'), view.hunName || '无');
    renderHunThumb(view);
    setText($('infoEvent'), view.lastEvent || '');
    var dealer = playerBySeat(view, view.dealerSeat) || {};
    // 定庄这一把还没摇完：庄家服务端开局就算好了，但界面上别提前报，
    // 不然玩家还没投自己那颗骰子，抬头就看见「庄 小豆子」——等于直接出数
    setText($('infoDealer'), dealerPending(view) ? '待定'
        : (dealer.name || '-') + (dealer.wind ? '·' + dealer.wind : ''));
    // BUG-078：服务端一直下发 dealerReason（这次庄是连庄、还是掷骰点数定出来的），
    // 前端一个字都没显示。定庄落定那一拍在牌桌上说一句，一手只说一次。
    if (view.dealerReason && !dealerPending(view)) {
        var reasonKey = 'dealer#' + (view.roomHandNo || 0);
        if (S.dealerReasonKey !== reasonKey) {
            S.dealerReasonKey = reasonKey;
            toast('庄家 ' + (dealer.name || '-') + '：' + view.dealerReason, false);
        }
    }

    renderOpp($('oppTop'), playerBySeat(view, (meSeat + 2) % 4), view, view.currentSeat === (meSeat + 2) % 4);
    renderOpp($('oppLeft'), playerBySeat(view, (meSeat + 3) % 4), view, view.currentSeat === (meSeat + 3) % 4);
    renderOpp($('oppRight'), playerBySeat(view, (meSeat + 1) % 4), view, view.currentSeat === (meSeat + 1) % 4);

    var info = turnInfo(view);
    setText($('centerTurn'), info.text);
    // O-19：轮到自己那一刻震一下。轮询 700ms 会反复重画，用「手数 + 状态」当键去重，
    // 只有真的换到自己才震；不是自己就把键清掉，下一手还能再震。
    if (info.mine) {
        // turnNo / turnToken 服务端从来没有下发过（scripts/check_api_fields.py 抓出来的），
        // 原先这里恒等于 "|PLAYING"，等同于「一手牌里只有第一次轮到自己会震」。
        // 改用真实下发的 handNo + 摸到的牌 + 余牌数：每摸一次牌键必变，每个回合都能震。
        var hk = String(view.handNo == null ? '' : view.handNo)
            + '|' + String(view.drawnTileId == null ? '' : view.drawnTileId)
            + '|' + String(view.wallCount == null ? '' : view.wallCount)
            + '|' + String(view.phase || '');
        if (hk !== S.hapticTurnKey) {
            S.hapticTurnKey = hk;
            haptic(30);
        }
    } else {
        S.hapticTurnKey = '';
    }
    renderTimer(view);

    renderRivers(view);
    var last = view.lastDiscard;
    if (last) {
        var who = playerBySeat(view, last.seat);
        setText($('centerLast'), ((who && who.name) || '对手') + ' 打出 ' + tileName(last.code));
    } else {
        setText($('centerLast'), '');
    }

    var me = playerBySeat(view, meSeat) || {};
    setText($('meName'), me.name || '我');
    var meAvaEl = $('meAva');
    if (meAvaEl) {
        if (typeof avatarHTML === 'function' && typeof PROFILE !== 'undefined' && PROFILE.data && PROFILE.data.avatar) {
            meAvaEl.innerHTML = avatarHTML(PROFILE.data.avatar);
        } else {
            setText(meAvaEl, (me.name || '我').slice(0, 1));
        }
    }
    if (typeof PROFILE !== 'undefined' && PROFILE.data) {
        setText($('meTitle'), PROFILE.data.title || '');
        setText($('meVip'), 'VIP' + (PROFILE.data.vip || 1));
    }
    setText($('meWind'), me.wind || '');
    // 风位徽章跟着庄家换金底，手牌区也能直接看出自己是不是庄
    var iAmDealer = me.seat === view.dealerSeat;
    var meWindEl = $('meWind');
    if (meWindEl) {
        meWindEl.classList.toggle('dealer', iAmDealer);
    }
    // t2 版信息条没有独立的「庄」徽章节点（风位角标已经标了庄/闲），
    // 这里必须判空：以前直接 .classList 一炸，renderGame 整段中断，
    // 手牌、牌河、操作钮全都不画，看着就像「牌桌断了」
    var meDealerEl = $('meDealer');
    if (meDealerEl) {
        meDealerEl.classList.toggle('hidden', !iAmDealer);
    }
    // 庄/闲不再写成字：自己的胶囊整块换金底（#meRole 由 CSS 隐藏）
    var meCapsule = $('meCapsule');
    if (meCapsule) {
        meCapsule.classList.toggle('dealer', iAmDealer);
        // BUG-070：自己这一座被电脑托管时，胶囊上亮「托管中 · 点这里继续」
        meCapsule.classList.toggle('managed', !!me.managed);
        var meManagedEl = $('meManaged');
        if (meManagedEl) {
            meManagedEl.classList.toggle('hidden', !me.managed);
        }
    }
    // 我的副露：副露牌横着倒在手牌左侧（以前漏了这一步，碰杠完看不到自己副露）
    var myMeldsEl = $('myMelds');
    if (myMeldsEl) {
        var myMeldsHTML = (typeof meldsHTML === 'function' && me.melds && me.melds.length) ? meldsHTML(me.melds, 'small') : '';
        // 自己扭出去的花牌也得摆在自己门前：以前这一段只画吃碰杠扭，
        // 花牌一扭就从桌上消失了（对家反倒画得出来），看着像「扭了没算」
        var myFlowersHTML = (typeof flowerTilesHTML === 'function') ? flowerTilesHTML(me, 'small') : '';
        if (myFlowersHTML) {
            myMeldsHTML += '<div class="flower-row">' + myFlowersHTML + '</div>';
        }
        if (myMeldsEl.innerHTML !== myMeldsHTML) {
            myMeldsEl.innerHTML = myMeldsHTML;
        }
        myMeldsEl.classList.toggle('hidden', !myMeldsHTML);
    }
    var myBal = balanceOf(me);
    setText($('meScore'), String(myBal));
    // 只加「见底」的红字，别把原型信息条的样式类冲掉
    $('meScore').className = 't2-cap-score t2-myscore' + (myBal <= 0 ? ' zero' : '');
    var delta = me.score || 0;
    setText($('meDelta'), delta === 0 ? '' : '本局 ' + fmtScore(delta));
    $('meDelta').className = 'score-delta t2-mydelta ' + (delta >= 0 ? 'up' : 'down');
    $('meTing').innerHTML = me.ting ? '<span class="tag">已扣听</span>' : '';
    // 胡不了的原因：牌型已配齐、却被平度 8 张 / 258 将卡住时，服务端会给一句话
    setText($('meHint'), view.winHint || '');
    // 牌墙进度条（原型 HUD 里那根，136 张为满）
    var wallBar = $('wallBar');
    if (wallBar) {
        var leftTiles = view.wallCount || 0;
        var pct = Math.max(0, Math.min(100, Math.round(leftTiles / 136 * 100)));
        wallBar.style.width = pct + '%';
    }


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
/* 吃 / 碰 / 杠 / 扭 的默认时间                                        */
/* ------------------------------------------------------------------ */

/**
 * 动作按钮摆出来之后，没人点就自己走。
 *
 * <p>吃 / 碰 / 杠 / 扭 / 不胡 这些按钮以前会一直挂在牌桌上，另外三家干等着。
 * 现在给 15 秒：到点先把这一手「过」掉（能过就过），再把整座交给电脑托管，
 * 后面摸什么打什么全由它替你出。想接回来点胶囊上的「托管中」，
 * 走的就是 BUG-051 那一套 reclaim。
 */
var CLAIM_IDLE_MS = 15000;
var claimClockKey = '';
var claimClockTimer = null;
var claimClockIv = 0;
var claimClockAt = 0;
/* 兜底预警只震一次：tick 每 500ms 跑一遍，别震成手机打摆子 */
var claimClockWarned = false;

function stopClaimClock() {
    if (claimClockTimer) {
        clearTimeout(claimClockTimer);
        claimClockTimer = null;
    }
    if (claimClockIv) {
        clearInterval(claimClockIv);
        claimClockIv = 0;
    }
    claimClockKey = '';
    claimClockAt = 0;
    showClaimClock(false);
}

/** 按钮旁边那行小字：还剩几秒交给电脑 */
function showClaimClock(on) {
    var el = $('claimClock');
    if (el) {
        el.classList.toggle('hidden', !on);
    }
}

function tickClaimClock() {
    var el = $('claimClock');
    if (!el) {
        return;
    }
    var left = Math.max(0, Math.ceil((claimClockAt + CLAIM_IDLE_MS - Date.now()) / 1000));
    el.textContent = left + ' 秒后交给电脑';
    // O-19：最后 5 秒来一串两短震，提醒「再不动就交给电脑了」
    if (left <= 5 && left > 0 && !claimClockWarned) {
        claimClockWarned = true;
        haptic([20, 60, 20]);
    }
}

/**
 * 有按钮就计时，没按钮就停表。
 *
 * @param key 这一次等待的标识（按钮内容 + 局号 + 手数）；换了等待就重新计
 */
function startClaimClock(key) {
    if (!key) {
        stopClaimClock();
        return;
    }
    if (key === claimClockKey && claimClockTimer) {
        return;
    }
    stopClaimClock();
    claimClockKey = key;
    claimClockAt = Date.now();
    claimClockWarned = false;
    // O-19：吃碰杠扭的按钮一冒出来就短震一下——手里没看屏幕也知道该动手了
    haptic(30);
    tickClaimClock();
    showClaimClock(true);
    claimClockIv = setInterval(tickClaimClock, 500);
    claimClockTimer = setTimeout(onClaimIdle, CLAIM_IDLE_MS);
}

/** 到点了：先过这一手，再整座转托管 */
async function onClaimIdle() {
    stopClaimClock();
    // 2.0.160：骰子阶段不托管。骰子层没有「过」可点，一旦托管，牌局就停在骰子界面，
    // 玩家点哪儿都推不动 —— 真机上看到的就是「摇骰子卡死」。
    if (S.view && S.view.awaitRoll) {
        return;
    }
    var box = $('actions');
    var hu = $('huBig');
    var stillWaiting = (box && box.children.length) || (hu && !hu.classList.contains('hidden'));
    if (!S.roomId || !stillWaiting) {
        return;                        // 这会儿已经点掉了，什么都不用做
    }
    if ($('game') && $('game').classList.contains('hidden')) {
        return;                        // 已经离开牌桌了，别拿旧房间去托管
    }
    var pass = box ? box.querySelector('.act.pass') : null;
    if (pass && !S.busy) {
        S.busy = true;
        S.busyAt = Date.now();
        S.actSeq = (S.actSeq || 0) + 1;
        try {
            await api('/api/rooms/' + S.roomId + '/action', {
                body: {token: S.token, ticket: S.ticket, type: 'PASS', seq: S.actSeq}
            });
        } catch (e) {
            // 这一手本来就没得「过」（比如只能杠），接着转托管就行
        } finally {
            S.busy = false;
            S.busyAt = 0;
        }
    }
    try {
        await api('/api/rooms/' + S.roomId + '/manage', {
            body: {token: S.token, ticket: S.ticket}
        });
        toast('15 秒没动，这一座先交给电脑；点胶囊上的「托管中」就接回来');
    } catch (e) {
        // 托管没成功也别在牌桌上弹红条，下一次轮询还在
    }
    pollOnce();
}

/* ------------------------------------------------------------------ */
/* 操作                                                                */
/* ------------------------------------------------------------------ */

async function act(type, extra, retry) {
    if (!S.roomId) {
        return;
    }
    if (S.busy) {
        // 保险丝：老机器 + 局域网抖动时，上一次请求有可能挂很久（见 net.js 的超时保险）。
        // 卡超过 12 秒就直接放开，不能让整局都点不动。
        if (S.busyAt && Date.now() - S.busyAt > 12000) {
            S.busy = false;
            S.busyAt = 0;
        } else {
            // 上一个动作还在路上（里面带一次整局刷新）。直接丢会让玩家觉得「点了没反应」，
            // 所以等一小会儿重提；老机器上一来一回要几百毫秒，只补一次很容易把这一下丢掉。
            var n = retry | 0;
            if (n < 2) {
                setTimeout(function () {
                    act(type, extra, n + 1);
                }, n === 0 ? 180 : 450);
            } else {
                // 重试两次还挤不进去就别再静默丢掉，玩家得知道这一下没发出去
                toast('上一手还没回来，请再点一次', true);
            }
            return;
        }
    }
    S.busy = true;
    S.busyAt = Date.now();
    // O-07：这一手带一个只增不减的序号。网络一抖、回包丢了，玩家再点一次时
    // 带的还是同一个号，服务端认出来只执行一遍——不会出现「牌打出去又弹回来」。
    var actKey = type + '|' + (extra ? JSON.stringify(extra) : '');
    if (!S.actSeq || S.actKey !== actKey) {
        S.actSeq = (S.actSeq || 0) + 1;
        S.actKey = actKey;
    }
    try {
        var body = {token: S.token, ticket: S.ticket, type: type, seq: S.actSeq};
        if (extra) {
            for (var k in extra) {
                body[k] = extra[k];
            }
        }
        await api('/api/rooms/' + S.roomId + '/action', {body: body});
        // 这一手服务端已经收下了，下一个动作换新号；失败时保留，重试带同一个号
        S.actKey = '';
        if (type === 'DISCARD' || type === 'TING') {
            S.selectedId = null;
        }
        await pollOnce();
    } catch (e) {
        toast(e.message, true);
    } finally {
        S.busy = false;
        S.busyAt = 0;
    }
}

