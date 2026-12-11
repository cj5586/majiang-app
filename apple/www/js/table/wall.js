/* 青岛麻将 · 牌墙：四段牌墙的换算与渲染、摸牌飞牌 */
'use strict';

/**
 * 四家面前的牌墙：一共 138 张 = 69 叠（一叠两张）。
 * 庄家门前 18 叠，其余三家各 17 叠（18 + 17 × 3 = 69）。
 * 抓牌从开门那一家（庄家掷骰数到的那家）的墙开始，按出牌顺序一段一段往前推，
 * 一段摸空才顺延到下一家。服务端只给剩余张数与翻开的混牌在第几叠，这里换算成四条边。
 */
var WALL_STACKS_PER_SIDE = 17;
var WALL_STACKS_DEALER_SIDE = 18;
var WALL_TOTAL_STACKS = WALL_STACKS_DEALER_SIDE + WALL_STACKS_PER_SIDE * 3;
/** 相对座位 0=我（底）1=下家（右）2=对家（顶）3=上家（左） */
var WALL_SIDES = ['wallBottom', 'wallRight', 'wallTop', 'wallLeft'];
/** 上一帧牌墙摸到哪儿了：用来给刚摸走的那一叠演消失动画 */
var wallPrevFrontOff = -1;
var wallPrevTailFrom = -1;
/** 上一帧正面/牌尾各取走几张（按张算，半叠也算一次摸牌） */
var wallPrevFrontTaken = -1;
var wallPrevTailTaken = -1;
/** 上一帧翻开的混牌在哪一叠：换了位置就播一次「从牌尾往回数」的提示 */
var wallPrevHunSlot = -1;

function wallPerSide(view) {
    return typeof view.wallStacksPerSide === 'number' && view.wallStacksPerSide > 0
        ? view.wallStacksPerSide : WALL_STACKS_PER_SIDE;
}

function wallDealerStacks(view) {
    return typeof view.wallStacksDealerSide === 'number' && view.wallStacksDealerSide > 0
        ? view.wallStacksDealerSide : WALL_STACKS_DEALER_SIDE;
}

/** 某一家门前有几叠：庄家 18 叠，其余三家 17 叠 */
function wallStacksOfSeat(seat, view) {
    var dealer = typeof view.dealerSeat === 'number' ? view.dealerSeat : 0;
    return seat === dealer ? wallDealerStacks(view) : wallPerSide(view);
}

/**
 * 墩位绝对序号 → 桌面哪条边。
 * 第一叠在开门那一家，之后按**抓牌方向（顺时针）**一段一段往前走：
 * 座位东南西北是逆时针（出牌方向），抓牌是反着的顺时针，所以轮到的是上家 → 对家 → 下家。
 */
function wallSideOf(slot, view) {
    var start = typeof view.wallStartSeat === 'number'
        ? view.wallStartSeat
        : (typeof view.dealerSeat === 'number' ? view.dealerSeat : 0);
    var seat = start;
    var acc = 0;
    var owner = start;
    for (var seatIndex = 0; seatIndex < 4; seatIndex++) {
        var value = wallStacksOfSeat(seat, view);
        if (slot < acc + value) {
            owner = seat;
            break;
        }
        acc += value;
        // 顺时针：开门那家之后轮到上家（座位号 -1），不是下家
        seat = (seat + 3) % 4;
    }
    var me = typeof view.mySeat === 'number' ? view.mySeat : 0;
    var offset = ((owner - me) % 4 + 4) % 4;
    return WALL_SIDES[offset];
}

/**
 * 牌墙尺寸：一叠是「牌宽（沿墙）× 牌长（进深）」，上下两段的牌竖着立、左右两段横着躺，
 * 四段各自贴着自家门口（左段贴上家、右段贴下家、上下两段贴对家和我），尺寸收在牌堆里。
 */
function fitWalls(view) {
    var pool = document.querySelector('.pool');
    if (!pool) {
        return;
    }
    var value = Math.max(wallPerSide(view), wallDealerStacks(view));
    var gap = 3;
    var margin = 10;
    var headroom = 76;                      // 顶栏、内边距和几段墙之间的空档
    var ratio = 1.42;                       // 牌长 / 牌宽
    var availW = pool.clientWidth - margin * 2;
    var availH = pool.clientHeight - headroom;
    // 左右两段的长度受牌池高度限制，上下两段受宽度限制
    var fitByH = (availH - (value - 1) * gap) / (value + 2 * ratio);
    var fitByW = (availW - (value - 1) * gap) / value;
    // 牌墙放大：以前压到 0.95 再封顶 20px，横屏上看牌墙跟一条线似的；
    // 既然 fitByH/fitByW 已经保证 18 叠画得下，就顶满不缩，上限也放宽
    var value2 = Math.min(fitByH, fitByW);
    value2 = Math.max(10, Math.min(26, value2));      // 牌宽：太小看不清，太大又抢地方
    var len = value2 * ratio;                    // 牌长
    pool.style.setProperty('--wall-row-w', value2.toFixed(1) + 'px');
    pool.style.setProperty('--wall-row-h', len.toFixed(1) + 'px');
    pool.style.setProperty('--wall-col-w', len.toFixed(1) + 'px');
    pool.style.setProperty('--wall-col-h', value2.toFixed(1) + 'px');
    pool.style.setProperty('--wall-scale-row', '1');
    pool.style.setProperty('--wall-scale-col', '1');
}

/**
 * 混牌摆在手牌上方的浮标里（不再放在牌河下面被手牌盖住）：
 * 翻开的牌 + 混牌名 + 骰点一行说完。
 */
function renderHunPile(view) {
    var box = $('hunFloat');
    if (!box) {
        return;
    }
    if (!view.hunEnabled || view.hunCode < 0) {
        box.innerHTML = '';
        box.classList.add('hidden');
        return;
    }
    var hd = view.hunDice || {};
    var value = hd.a | 0;
    var value2 = hd.b | 0;
    var steps = value + value2;
    var rerolls = hd.rerolls | 0;
    // 只摆「翻开的这张」——混牌是它往后数一张推出来的，画出来容易被当成手里真有一张混，
    // 名字写在旁边就够了
    var html = '';
    if (view.hunIndicatorCode >= 0) {
        html += '<span class="hun-card" title="翻开的牌：' + escapeHtml(view.hunIndicator || '') + '">'
            + tileHTML(view.hunIndicatorCode, {size: 'mini'}) + '<i class="hun-flag">翻</i></span>';
    }
    html += '<span class="hun-note"><b>混 ' + escapeHtml(tileName(view.hunCode)) + '</b>'
        + (steps > 0 ? '<i>骰 ' + value + '+' + value2 + '=' + steps + '</i>' : '')
        + (rerolls > 0 ? '<i>重摇 ' + rerolls + ' 次</i>' : '')
        + '</span>';
    // 翻混这块内容一局只变几次，没变就不重画
    if (box.__html !== html) {
        box.innerHTML = html;
        box.__html = html;
    }
    box.classList.remove('hidden');
}

function renderWalls(view) {
    var total = typeof view.wallTotalStacks === 'number' && view.wallTotalStacks > 0
        ? view.wallTotalStacks : WALL_TOTAL_STACKS;
    // 一张牌一张牌地算：普通摸牌只从正面少，杠补牌、四风扭补牌只从牌尾少，
    // 碰/吃不碰牌墙，所以牌墙只在有人摸牌（从牌尾取牌）时才动
    var frontTaken = typeof view.wallFrontTaken === 'number' ? view.wallFrontTaken : -1;
    var tailTaken = typeof view.wallTailTaken === 'number' ? view.wallTailTaken : 0;
    // 庄家跳牌隔开的那几叠：少的是上面那张，画成半叠（不是整叠被人摸走）
    var holes = view.wallHoleStacks || [];
    var frontOff, frontHalf, tailOff, tailHalf;
    if (frontTaken >= 0) {
        frontOff = Math.floor(frontTaken / 2);
        frontHalf = frontTaken % 2 === 1;
    } else {
        // 老视图没这两项，退回按墩数算
        var live = typeof view.wallStacks === 'number' ? view.wallStacks : total;
        live = Math.max(0, Math.min(total, live));
        frontOff = total - live;
        frontHalf = false;
    }
    tailOff = Math.floor(Math.max(0, tailTaken) / 2);
    tailHalf = Math.max(0, tailTaken) % 2 === 1;
    var tailFrom = total - tailOff;
    // 摇骰开门：从开门家门前数过 skip 叠（留墩）才是牌头，所以要把槽位换算成
    // 「从牌头起的第几叠」再判断显隐；换算后留墩那段正好落在牌尾那一头
    var skip = typeof view.wallSkipStacks === 'number' ? view.wallSkipStacks : 0;
    if (!(skip > 0) || skip >= total) {
        skip = 0;
    }
    var posOf = skip === 0
        ? function (slot) { return slot; }
        : function (slot) { var wrappedSlot = slot - skip; return wrappedSlot < 0 ? wrappedSlot + total : wrappedSlot; };
    var slotOf = skip === 0
        ? function (wrappedSlot) { return wrappedSlot; }
        : function (wrappedSlot) { var wrappedNext = wrappedSlot + skip; return wrappedNext >= total ? wrappedNext - total : wrappedNext; };
    // 上一帧的牌墙位置：用来找出「这一帧刚被摸走」的槽位，给它们演一下消失动画
    var prevFrontOff = wallPrevFrontOff;
    var prevTailFrom = wallPrevTailFrom;
    var prevFrontTakenCount = wallPrevFrontTaken;
    var prevTailTakenCount = wallPrevTailTaken;
    wallPrevFrontOff = frontOff;
    wallPrevTailFrom = tailFrom;
    wallPrevFrontTaken = frontTaken;
    wallPrevTailTaken = Math.max(0, tailTaken);
    var hunSlot = typeof view.hunSlot === 'number' ? view.hunSlot : -1;
    var showOpen = !!view.hunEnabled && typeof view.hunIndicatorCode === 'number'
        && view.hunIndicatorCode >= 0;
    // 刚摇完骰：牌尾往回数的那几叠依次亮一下，看得见「从牌尾往回数」
    if (showOpen && hunSlot >= 0 && hunSlot !== wallPrevHunSlot) {
        S.hunCountUntil = Date.now() + 3200;
    }
    wallPrevHunSlot = hunSlot;
    var countBack = 0;
    if (S.hunCountUntil && Date.now() < S.hunCountUntil) {
        var hd = view.hunDice || {};
        countBack = Math.max(1, (hd.a | 0) + (hd.b | 0));
    }

    var slots = {};
    for (var sideIndex = 0; sideIndex < WALL_SIDES.length; sideIndex++) {
        slots[WALL_SIDES[sideIndex]] = [];
    }
    // 按顺时针把牌墙上的每一张分到四边
    for (var tileIndex = 0; tileIndex < total; tileIndex++) {
        slots[wallSideOf(tileIndex, view)].push(tileIndex);
    }

    // 这一帧牌墙有没有真的变：没变就别重算尺寸（见函数末尾）
    var wallChanged = false;
    for (var renderSideIndex = 0; renderSideIndex < WALL_SIDES.length; renderSideIndex++) {
        var side = WALL_SIDES[renderSideIndex];
        var list = slots[side];
        // 摸牌顺时针推进：底从右到左、左从下到上、顶从左到右、右从上到下，
        // 底和左两边的 DOM 顺序与摸牌顺序相反，这里反过来摆
        var domOrder = (side === 'wallBottom' || side === 'wallLeft') ? list.slice().reverse() : list;
        var html = '';
        for (var slotIndex = 0; slotIndex < domOrder.length; slotIndex++) {
            var slot = domOrder[slotIndex];
            var pos = posOf(slot);
            var cls = 'wally';
            var style = '';
            if (pos < frontOff || pos >= tailFrom) {
                // 刚被摸走的：先播一下缩小淡出，再彻底隐藏
                var justTaken = (prevFrontOff >= 0 && pos >= prevFrontOff && pos < frontOff)
                    || (prevTailFrom >= 0 && pos >= tailFrom && pos < prevTailFrom);
                cls = justTaken ? 'wally taken' : 'wally off';
            } else {
                if (pos === frontOff && frontHalf) {
                    cls += ' half';
                } else if (pos === tailFrom - 1 && tailHalf) {
                    cls += ' half';
                } else if (holes.indexOf(pos) >= 0) {
                    // 跳牌隔开的那一叠：庄家拿走的是上面那张，剩底下一张，画成矮半截
                    cls += ' half';
                }
                // 牌尾：整副牌的最后一张就在这一叠，摸牌从牌头走、杠补牌从这头往回取
                if (pos === tailFrom - 1) {
                    cls += ' tail';
                }
                // 翻开的那张混牌：只在那一叠上点个金点，牌本身摆进牌堆（中间）看
                if (showOpen && pos === hunSlot) {
                    cls += ' pin';
                }
                // 摇完骰：从开门家门前数过去的这几叠是留墩，依次亮一下看得见
                if (S.dealCountUntil && Date.now() < S.dealCountUntil && skip > 0
                    && pos >= total - skip) {
                    cls += ' count';
                    style = ' style="--i:' + (total - 1 - pos) + '"';
                }
                if (countBack > 0 && pos >= tailFrom - countBack && pos < tailFrom) {
                    cls += ' count';
                    style = ' style="--i:' + (tailFrom - 1 - pos) + '"';
                }
            }
            html += '<i class="' + cls + '"' + style + ' data-slot="' + slot + '"></i>';
        }
        var sideEl = $(side);
        // 一条边一次要摆几十张牌背，380ms 一轮全量重画，老机器上就是持续掉帧。
        // 内容跟上一帧一样（绝大多数轮询）就整段跳过，连排版都不触发。
        if (sideEl.__html !== html) {
            sideEl.innerHTML = html;
            sideEl.__html = html;
            wallChanged = true;
        }
    }
    // 摸牌时让一张牌从牌墙飞向摸牌的人，抓牌这段有过场（一批 4 张就飞一张代表一下）
    var tookFront = prevFrontTakenCount >= 0 ? frontTaken - prevFrontTakenCount : 0;
    var tookTail = prevTailTakenCount >= 0 ? tailTaken - prevTailTakenCount : 0;
    if (tookFront >= 1 && tookFront <= 6) {
        flyWallTile(slotOf(prevFrontOff), view);
    } else if (tookTail >= 1 && tookTail <= 6) {
        flyWallTile(slotOf(prevTailFrom - 1), view);
    }
    // 尺寸只在牌墙真的变了才重算：fitWalls 每次都读 clientWidth，等于逼浏览器同步排版，
    // 每 380ms 来一次在低端机上是实打实的卡顿来源。旋转屏幕时 resize 那边会重新算。
    if (wallChanged) {
        fitWalls(view);
    }
}

/** 摸牌的人在哪一块（0=我，1=下家，2=对家，3=上家） */
var PLAYER_ANCHORS = ['#myHand', '#oppRight', '#oppTop', '#oppLeft'];

/** 上一帧各家手牌张数：这一帧谁多了一张，谁就是刚摸牌的人 */
var handSeen = {};
var drawerSeat = -1;

/**
 * 抓牌动画要飞给「刚摸牌的那个人」，不是牌墙那一叠的主人——
 * 摸牌的人按逆时针轮（东→南→西→北），牌墙却顺时针转，
 * 所以摸牌人经常跟那一叠不在同一家门前。
 */
function trackDraw(view) {
    var list = view.players || [];
    // 发牌阶段是一批一批地发（一次 4 张），张数差不是 1，只能听服务端说这批发给了谁
    if (view.phase === 'DEAL') {
        drawerSeat = typeof view.dealSeat === 'number' ? view.dealSeat : -1;
        handSeen = {};
        return;
    }
    var grown = -1;
    var count = 0;
    for (var index = 0; index < list.length; index++) {
        var value = list[index];
        if (!value || typeof value.seat !== 'number') {
            continue;
        }
        var value2 = typeof value.handCount === 'number' ? value.handCount : -1;
        var prev = handSeen[value.seat];
        if (value2 >= 0 && typeof prev === 'number' && value2 === prev + 1) {
            grown = value.seat;
            count++;
        }
        if (value2 >= 0) {
            handSeen[value.seat] = value2;
        }
    }
    // 只有一家多牌才算「摸牌」；起手发牌、重连（几家一起变）退回轮到谁就飞给谁
    drawerSeat = count === 1 ? grown
        : (typeof view.currentSeat === 'number' ? view.currentSeat : -1);
}

/** 牌从牌墙那叠"飞"到摸牌的人面前：抓牌有过场，也能看出牌是从哪一头走的 */
function flyWallTile(slot, view) {
    var side = wallSideOf(slot, view);
    var meSeat = typeof view.mySeat === 'number' ? view.mySeat : 0;
    var who = (typeof drawerSeat === 'number' && drawerSeat >= 0)
        ? drawerSeat
        : (typeof view.currentSeat === 'number' ? view.currentSeat : meSeat);
    var anchor = PLAYER_ANCHORS[((who - meSeat) % 4 + 4) % 4] || '#myHand';
    var fromEl = document.querySelector('#' + side + ' .wally[data-slot="' + slot + '"]');
    var toEl = document.querySelector(anchor);
    if (!fromEl || !toEl) {
        return;
    }
    var value = fromEl.getBoundingClientRect();
    var value2 = toEl.getBoundingClientRect();
    if (!(value.width > 0) || !(value2.width > 0)) {
        return;
    }
    var elementNode = document.createElement('i');
    elementNode.className = 'fly-tile';
    elementNode.style.left = value.left + 'px';
    elementNode.style.top = value.top + 'px';
    elementNode.style.width = value.width + 'px';
    elementNode.style.height = value.height + 'px';
    document.body.appendChild(elementNode);
    var tx = (value2.left + value2.width / 2) - (value.left + value.width / 2);
    var ty = (value2.top + value2.height / 2) - (value.top + value.height / 2);
    var anim = elementNode.animate([
        { transform: 'translate(0, 0) scale(1)', opacity: 1 },
        { transform: 'translate(' + (tx * 0.62).toFixed(1) + 'px, '
            + (ty * 0.62).toFixed(1) + 'px) scale(1.45)', opacity: 1, offset: 0.62 },
        { transform: 'translate(' + tx.toFixed(1) + 'px, ' + ty.toFixed(1) + 'px) scale(.55)', opacity: 0 }
    ], { duration: 420, easing: 'cubic-bezier(.3,.9,.3,1)' });
    var done = function () {
        if (elementNode.parentNode) {
            elementNode.parentNode.removeChild(elementNode);
        }
    };
    anim.onfinish = done;
    anim.oncancel = done;
}
