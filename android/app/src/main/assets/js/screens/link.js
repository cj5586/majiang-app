/* 青岛麻将 · 局间休息：麻将牌连连看
 *
 * 23×6 棋盘，138 张牌 = 69 对：万 / 条 / 筒 各 9 种 + 字牌 7 种（共 34 种，每种 2 对），
 * 再加春夏两张花牌（花牌之间可以互消，正好凑一对）。
 * 两张一样的牌，连接路线最多拐两个弯、路上不能压别的牌，就能消掉。
 * 单局不限时，提示 1 次、洗牌 1 次，消光即结算；洗牌用完又卡住就只能重开一局。
 * 清盘后把成绩报到服务端，奖励（固定 2 分、每天前 3 局）由服务端入账。
 */
'use strict';

var LINK_ROWS = 6;
var LINK_COLS = 23;
var LINK_HINT_TIMES = 1;
var LINK_SHUFFLE_TIMES = 1;
/** 棋盘外留一圈空位：连线允许绕出棋盘边缘，不然贴边的牌很难连上 */
var LINK_PAD = 1;
/** 格子高宽比：按真牌的比例来（1.42），牌面才不变形 */
var LINK_RATIO = 1.42;
/** 每对牌摆几张：34 种牌 × 2 对 = 68 对，再加春夏花牌 1 对 = 69 对 = 138 张 */
var LINK_PAIRS_PER_KIND = 2;
/** 花牌：34 春、35 夏，只有这两张，彼此能消 */
var LINK_FLOWER_MIN = 34;

/** 结算时上报用了多长时间，留给服务端做记录 */
var LINK = {
    tiles: [],
    sel: null,
    hints: LINK_HINT_TIMES,
    shuffles: LINK_SHUFFLE_TIMES,
    left: 0,
    pairs: 0,
    startedAt: 0,
    running: false,
    finished: false,
    cellW: 0,
    cellH: 0,
    gap: 0,
    dailyLimit: 3,
    playedToday: 0
};

/* ------------------------------------------------------------------ */
/* 开一局 / 收一局                                                     */
/* ------------------------------------------------------------------ */

/** 从首页进连连看：先问今日次数，再摆一副新牌 */
function openLinkGame() {
    showScreen('link');
    refreshLinkDaily();
    newLinkGame();
}

/** 退出连连看回首页：停手、收起结算层 */
function closeLinkGame() {
    LINK.running = false;
    LINK.sel = null;
    hide($('linkEnd'));
    showScreen('home');
    // 这一局要是有加分，首页的分要跟着变
    if (typeof refreshWallet === 'function') {
        refreshWallet(true);
    }
}

/** 摆一副新牌，重新开始（不限时） */
function newLinkGame() {
    if (!$('link') || $('link').classList.contains('hidden')) {
        return;
    }
    hide($('linkEnd'));
    LINK.sel = null;
    LINK.hints = LINK_HINT_TIMES;
    LINK.shuffles = LINK_SHUFFLE_TIMES;
    LINK.pairs = 0;
    LINK.left = LINK_ROWS * LINK_COLS;
    LINK.finished = false;
    LINK.tiles = linkDeal();
    linkLayout(true);
    setLinkTip('点两张一样的牌，路线拐弯不超过两个就能消掉');
    // BUG-130：running 要先置真再渲染 HUD —— renderLinkHud 的判据是
    // 「次数用完 or 还没开局」，顺序反了开局两个按钮就是灰的。
    LINK.running = true;
    LINK.startedAt = Date.now();
    renderLinkHud();
    // BUG-026：开局先跟服务端领一张一次性票据，结算时原样带回去。
    // 没票 / 票对不上 / 不够 45 秒，这一局都不计次数——脚本连调上报也拿不到分。
    LINK.ticket = null;
    api('/api/link/start', {body: {playerName: walletPlayerName()}})
        .then(function (d) {
            if (d && d.ticket) {
                LINK.ticket = d.ticket;
            }
        })
        .catch(function () {
            // 领票失败就当这局不计分，玩照玩
        });
    // 刚切过来时窗口尺寸可能还没落定，量到 0 就下一帧补一次
    setTimeout(function () {
        if (LINK.tiles.length && !$('linkBoard').children.length) {
            linkLayout(true);
        }
    }, 60);
}

/* ------------------------------------------------------------------ */
/* 发牌                                                                */
/* ------------------------------------------------------------------ */

/**
 * 挑这局用哪些牌面。
 *
 * 牌库全上：万 / 条 / 筒 各 9 种、字牌箭牌 7 种，一共 34 种，
 * 每种 2 对，正好 68 对 136 张；再补春夏两张花牌（互为一对），合计 69 对 138 张。
 *
 * @returns {number[]} 牌码列表
 */
function linkPickKinds() {
    var list = [];
    for (var index = 0; index < 34; index++) {
        list.push(index);
    }
    return list;
}

/**
 * 两张牌算不算同一对。
 *
 * 花牌只有春夏两张，牌面上是两个字，但它们是一对，可以互相消掉。
 *
 * @param {number} a 牌码
 * @param {number} b 牌码
 * @returns {boolean} 能不能当一对
 */
function linkSame(a, b) {
    if (a == null || b == null) {
        return false;
    }
    if (a === b) {
        return true;
    }
    return a >= LINK_FLOWER_MIN && b >= LINK_FLOWER_MIN;
}

/**
 * 发一副 23×6 的牌。
 *
 * 随机摆完要是连一对都消不掉（概率不高，但不是零），就把牌重新洗一遍再试；
 * 试够次数还不行，就直接把一对牌摆成相邻的两格，保证一上手有得消。
 *
 * @returns {number[][]} 6 行 × 23 列，每格一个牌码
 */
function linkDeal() {
    var kinds = linkPickKinds();
    var pool = [];
    for (var index = 0; index < kinds.length; index++) {
        for (var index2 = 0; index2 < LINK_PAIRS_PER_KIND; index2++) {
            pool.push(kinds[index]);
            pool.push(kinds[index]);
        }
    }
    // 春夏各一张：两张花牌互为一对
    pool.push(34);
    pool.push(35);
    // 发牌前先把整副牌洗乱：不洗的话 pool 是按牌码排好的，牌面会一行一行顺序出来
    linkShuffleArray(pool);
    var board = linkBoardFrom(pool);
    var tries = 0;
    while (!linkFindPair(board) && tries < 60) {
        linkShuffleArray(pool);
        board = linkBoardFrom(pool);
        tries += 1;
    }
    if (!linkFindPair(board)) {
        linkForcePair(board);
    }
    return board;
}

/**
 * 兜底：硬凑一对相邻的牌。
 *
 * 只交换牌的位置、不改每种牌的张数 —— 改成单张会让某一种牌凑不成对，
 * 整盘就永远消不光了。
 *
 * @param {number[][]} board 棋盘（就地修改）
 */
function linkForcePair(board) {
    var pos = {};
    var rowValue;
    var colValue;
    for (rowValue = 0; rowValue < LINK_ROWS; rowValue++) {
        for (colValue = 0; colValue < LINK_COLS; colValue++) {
            var code = board[rowValue][colValue];
            if (code == null) {
                continue;
            }
            // 春夏两张花牌互为一对，归到同一组
            var key = code >= LINK_FLOWER_MIN ? 'flower' : String(code);
            if (!pos[key]) {
                pos[key] = [];
            }
            pos[key].push([rowValue, colValue]);
        }
    }
    for (var partnerKey in pos) {
        if (!Object.prototype.hasOwnProperty.call(pos, partnerKey) || pos[partnerKey].length < 2) {
            continue;
        }
        var value = pos[partnerKey][0];
        var value2 = pos[partnerKey][1];
        // 把 b 那张换到 a 的右边（贴着），两张就能直连
        var qr = value[0];
        var qc = value[1] + 1 < LINK_COLS ? value[1] + 1 : value[1] - 1;
        if (qc < 0) {
            qc = value[1];
            qr = value[0] + 1 < LINK_ROWS ? value[0] + 1 : value[0] - 1;
        }
        var tmp = board[qr][qc];
        board[qr][qc] = board[value2[0]][value2[1]];
        board[value2[0]][value2[1]] = tmp;
        return;
    }
}

/** 把一维牌堆按行摆成二维棋盘 */
function linkBoardFrom(pool) {
    var board = [];
    var count = 0;
    for (var rowIndex = 0; rowIndex < LINK_ROWS; rowIndex++) {
        var row = [];
        for (var columnIndex = 0; columnIndex < LINK_COLS; columnIndex++) {
            row.push(pool[count]);
            count += 1;
        }
        board.push(row);
    }
    return board;
}

/** 就地打乱一个数组 */
function linkShuffleArray(list) {
    for (var index = list.length - 1; index > 0; index--) {
        var value = Math.floor(Math.random() * (index + 1));
        var value2 = list[index];
        list[index] = list[value];
        list[value] = value2;
    }
    return list;
}

/* ------------------------------------------------------------------ */
/* 棋盘布局与绘制                                                      */
/* ------------------------------------------------------------------ */

/**
 * 按可用宽高定格子大小：23 列 × 6 行，横屏下宽度才是瓶颈，
 * 所以先按宽度算出格子宽，再按真牌比例（1.42）算高；高度不够再回收一点。
 *
 * @param {boolean} force 尺寸没变也重画（换局、洗牌后要用）
 */
function linkLayout(force) {
    var wrap = $('linkBoardWrap');
    var board = $('linkBoard');
    if (!wrap || !board) {
        return;
    }
    var availW = wrap.clientWidth - 6;
    var availH = wrap.clientHeight - 6;
    if (availW <= 0 || availH <= 0) {
        return;
    }
    // 格子之间的缝只留 3px：23 列时缝一大，牌就小一圈；太小又容易点串
    var gap = 3;
    var maxW = Math.floor((availW - gap * (LINK_COLS - 1)) / LINK_COLS);
    var maxH = Math.floor((availH - gap * (LINK_ROWS - 1)) / LINK_ROWS);
    var cellW = Math.min(maxW, Math.floor(maxH / LINK_RATIO));
    var cellH = Math.floor(cellW * LINK_RATIO);
    // 夹一个下限只为「窗口被挤成竖条」时别撑出棋盘外，正常横屏下这俩值远大于它
    cellW = Math.max(10, cellW);
    cellH = Math.max(14, cellH);
    if (!force && cellW === LINK.cellW && cellH === LINK.cellH) {
        return;
    }
    LINK.cellW = cellW;
    LINK.cellH = cellH;
    LINK.gap = gap;
    var value = LINK_COLS * cellW + (LINK_COLS - 1) * gap;
    var value2 = LINK_ROWS * cellH + (LINK_ROWS - 1) * gap;
    board.style.width = value + 'px';
    board.style.height = value2 + 'px';
    // 路线层把棋盘外那圈空位也包进来，绕出去的线才画得出来
    var svg = $('linkPath');
    if (svg) {
        var padX = cellW + gap;
        var padY = cellH + gap;
        // 棋盘是被 .lk-board 用 flex 居中的，路线层却是它的绝对定位子元素：
        // 两块原点差着一个「居中留白」（真机量到 26px / 8px），
        // 直接写 left:-padX 会把整条线往左上栽，线就画在了牌前面。
        // 这里按两块的实际矩形求差，把路线层原点对齐到棋盘左上角，再退出一圈空位。
        var host = svg.offsetParent || svg.parentElement;
        if (host) {
            var hr = host.getBoundingClientRect();
            var br = board.getBoundingClientRect();
            svg.style.left = Math.round(br.left - hr.left - padX) + 'px';
            svg.style.top = Math.round(br.top - hr.top - padY) + 'px';
        } else {
            svg.style.left = -padX + 'px';
            svg.style.top = -padY + 'px';
        }
        svg.setAttribute('width', String(value + padX * 2));
        svg.setAttribute('height', String(value2 + padY * 2));
        svg.setAttribute('viewBox', '0 0 ' + (value + padX * 2) + ' ' + (value2 + padY * 2));
    }
    linkPaint();
}

/** 格子左上角坐标 */
function linkCellLeft(c) {
    return c * (LINK.cellW + LINK.gap);
}

function linkCellTop(r) {
    return r * (LINK.cellH + LINK.gap);
}

/**
 * 把整盘牌画出来。
 *
 * 138 个格子不算多，但相机快门一样的频繁重画在老人机上会闪，
 * 所以只在「牌面/选中/消掉」真的变了时调用，不跟任何轮询走。
 */
function linkPaint() {
    var board = $('linkBoard');
    if (!board || !LINK.tiles.length) {
        return;
    }
    var html = '';
    for (var index = 0; index < LINK_ROWS; index++) {
        for (var index2 = 0; index2 < LINK_COLS; index2++) {
            var code = LINK.tiles[index][index2];
            if (code == null) {
                continue;
            }
            var sel = LINK.sel && LINK.sel.r === index && LINK.sel.c === index2;
            html += '<div class="link-cell' + (sel ? ' sel' : '') + '"'
                + ' data-r="' + index + '" data-c="' + index2 + '"'
                + ' style="left:' + linkCellLeft(index2) + 'px;top:' + linkCellTop(index) + 'px;'
                + 'width:' + LINK.cellW + 'px;height:' + LINK.cellH + 'px">'
                + '<div class="tile" title="' + tileName(code) + '">' + faceHTML(code) + '</div>'
                + '</div>';
        }
    }
    board.innerHTML = html;
}

/** 牌桌上那行小字：提示语都走这里，一次只留一句 */
function setLinkTip(text) {
    var el = $('linkTip');
    if (el && el.textContent !== text) {
        el.textContent = text;
    }
}

/** 顶栏数字：剩余张数、已消对数、今日计分、两个道具的次数 */
function renderLinkHud() {
    var left = $('linkLeft');
    if (left) {
        left.textContent = String(LINK.left);
    }
    var pairs = $('linkPairs');
    if (pairs) {
        pairs.textContent = String(LINK.pairs);
    }
    var daily = $('linkDaily');
    if (daily) {
        daily.textContent = LINK.playedToday + '/' + LINK.dailyLimit;
    }
    var hint = $('btnLinkHint');
    if (hint) {
        hint.textContent = LINK.hints > 0 ? '提示 ×' + LINK.hints : '提示 用完';
        hint.disabled = LINK.hints <= 0 || !LINK.running;
    }
    var shuffle = $('btnLinkShuffle');
    if (shuffle) {
        shuffle.textContent = LINK.shuffles > 0 ? '洗牌 ×' + LINK.shuffles : '洗牌 用完';
        shuffle.disabled = LINK.shuffles <= 0 || !LINK.running;
    }
}

/* ------------------------------------------------------------------ */
/* 点牌与消除                                                          */
/* ------------------------------------------------------------------ */

/**
 * 点了一张牌。
 *
 * 已经选了一张：一样的牌就找路，能连上就消；不一样、或者连不上，
 * 就把选中挪到新点的这张 —— 老人连着点两张不一样的，不该还得再点一次取消。
 */
function linkTap(r, c) {
    if (!LINK.running || LINK.finished || LINK.tiles[r][c] == null) {
        return;
    }
    var sel = LINK.sel;
    if (sel && sel.r === r && sel.c === c) {
        LINK.sel = null;
        linkPaint();
        setLinkTip('取消了，重新选两张一样的牌');
        return;
    }
    if (!sel) {
        LINK.sel = {r: r, c: c};
        linkPaint();
        setLinkTip('再点一张一样的，就能连起来');
        return;
    }
    if (!linkSame(LINK.tiles[sel.r][sel.c], LINK.tiles[r][c])) {
        LINK.sel = {r: r, c: c};
        linkPaint();
        setLinkTip('这两张不一样，要消一样的牌');
        return;
    }
    var path = linkFindPath(LINK.tiles, sel.r, sel.c, r, c);
    if (!path) {
        LINK.sel = {r: r, c: c};
        linkPaint();
        setLinkTip('这两张连不上：路线最多拐两个弯，中间不能压牌');
        return;
    }
    linkClearPair(sel, {r: r, c: c}, path);
}

/** 翻转和淡出的时长（毫秒）：翻转对上 link.css 的 .44s，淡出对上 .gone 的 .18s + 一点余量 */
var LK_FLIP_MS = 440;
var LK_FADE_MS = 250;

/**
 * 消掉一对：先亮出连线，两张同时绕纵轴翻一圈，翻完再一起淡出，最后重画并检查输赢。
 *
 * 爸爸 2026-12-15 口径：翻转是「消除」的动作，不是「选中」的动作 —— 选中只做金边 + 呼吸，
 * 点第二张凑成一对、路线也通的时候，两张才同时翻一圈，然后同时消失。
 *
 * @param {{r:number,c:number}} a 第一张
 * @param {{r:number,c:number}} b 第二张
 * @param {number[][]} path 用 padded 坐标表示的路线拐点
 */
function linkClearPair(a, b, path) {
    var board = $('linkBoard');
    // 先把选中态摘掉：两张牌进入「要消了」的状态，金边不该跟着一起翻
    var selCells = document.querySelectorAll('.link-cell.sel');
    for (var picked = 0; picked < selCells.length; picked++) {
        selCells[picked].classList.remove('sel');
    }
    drawLinkPath(path);
    var cellA = markLinkCell(board, a, 'flip');
    var cellB = markLinkCell(board, b, 'flip');
    LINK.tiles[a.r][a.c] = null;
    LINK.tiles[b.r][b.c] = null;
    LINK.sel = null;
    LINK.left -= 2;
    LINK.pairs += 1;
    renderLinkHud();
    setLinkTip('消掉一对，继续！');
    var token = LINK.startedAt;
    // CSS 里翻转是 .44s（LK_FLIP_MS 与 link.css 的 lk-tile-flip 时长必须对上）
    setTimeout(function () {
        if (token !== LINK.startedAt) {
            return;
        }
        if (cellA) {
            cellA.classList.add('gone');
        }
        if (cellB) {
            cellB.classList.add('gone');
        }
    }, LK_FLIP_MS);
    setTimeout(function () {
        if (LINK.finished || token !== LINK.startedAt) {
            return;
        }
        clearLinkPath();
        linkPaint();
        if (LINK.left <= 0) {
            finishLinkGame();
            return;
        }
        if (!linkFindPair(LINK.tiles)) {
            // 不限时，卡住只有两个出口：还有洗牌就洗，洗完了这局就只能重开
            if (LINK.shuffles > 0) {
                setLinkTip('没有能消的对了，点「洗牌」换一换');
            } else {
                finishLinkStuck();
            }
        }
    }, LK_FLIP_MS + LK_FADE_MS);
}

/** 给某个格子挂个状态类（老内核没有 dataset 之外的花哨 API，用 querySelector 兜底），返回该格子 */
function markLinkCell(board, at, cls) {
    if (!board) {
        return null;
    }
    var el = board.querySelector('.link-cell[data-r="' + at.r + '"][data-c="' + at.c + '"]');
    if (el) {
        el.classList.add(cls);
    }
    return el;
}

/** 把路线画出来：一条亮金色的折线，消完就收 */
function drawLinkPath(path) {
    var svg = $('linkPath');
    if (!svg || !path || path.length < 2) {
        return;
    }
    var padX = LINK.cellW + LINK.gap;
    var padY = LINK.cellH + LINK.gap;
    var points = [];
    for (var index = 0; index < path.length; index++) {
        var value = padX + (path[index][1] - LINK_PAD) * (LINK.cellW + LINK.gap) + LINK.cellW / 2;
        var value2 = padY + (path[index][0] - LINK_PAD) * (LINK.cellH + LINK.gap) + LINK.cellH / 2;
        points.push(value + ',' + value2);
    }
    // 老内核不一定认 SVG 元素的 innerHTML，用 createElementNS 最稳
    while (svg.firstChild) {
        svg.removeChild(svg.firstChild);
    }
    var line = document.createElementNS('http://www.w3.org/2000/svg', 'polyline');
    line.setAttribute('points', points.join(' '));
    line.setAttribute('fill', 'none');
    line.setAttribute('stroke', '#ffd479');
    line.setAttribute('stroke-width', '4');
    line.setAttribute('stroke-linecap', 'round');
    line.setAttribute('stroke-linejoin', 'round');
    line.setAttribute('opacity', '0.95');
    svg.appendChild(line);
}

function clearLinkPath() {
    var svg = $('linkPath');
    if (!svg) {
        return;
    }
    while (svg.firstChild) {
        svg.removeChild(svg.firstChild);
    }
}

/* ------------------------------------------------------------------ */
/* 寻路：最多拐两个弯                                                  */
/* ------------------------------------------------------------------ */

/**
 * 棋盘占位：外面补一圈空格（{@link LINK_PAD}），连线可以绕出边界。
 *
 * @param {number[][]} tiles 6×23 牌码
 * @returns {number[][]} 8×25 占位表，1 = 有牌挡着
 */
function linkOccupancy(tiles) {
    var rowCount = LINK_ROWS + LINK_PAD * 2;
    var columnCount = LINK_COLS + LINK_PAD * 2;
    var occ = [];
    for (var index = 0; index < rowCount; index++) {
        var row = [];
        for (var index2 = 0; index2 < columnCount; index2++) {
            var rr = index - LINK_PAD;
            var cc = index2 - LINK_PAD;
            var inside = rr >= 0 && rr < LINK_ROWS && cc >= 0 && cc < LINK_COLS;
            row.push(inside && tiles[rr][cc] != null ? 1 : 0);
        }
        occ.push(row);
    }
    return occ;
}

/**
 * 找一条连接两张牌的路线，拐点不超过两个、路上没有别的牌。
 *
 * <p>做法是按「格子 + 来向」记状态、每个状态只管往别的方向直线探到底：
 * 第一个方向不转弯，之后每换一次方向算一个弯，超过两个就丢掉。
 * 棋盘只有 12×12，这点搜索量在老人机上也只是一瞬间。
 *
 * @param {number[][]} tiles 棋盘牌码
 * @param {number} r1 起点行
 * @param {number} c1 起点列
 * @param {number} r2 终点行
 * @param {number} c2 终点列
 * @returns {number[][]|null} 路线拐点（padded 坐标），连不上返回 null
 */
function linkFindPath(tiles, r1, c1, r2, c2) {
    var occ = linkOccupancy(tiles);
    var rowCount = occ.length;
    var columnCount = occ[0].length;
    var sr = r1 + LINK_PAD;
    var sc = c1 + LINK_PAD;
    var tr = r2 + LINK_PAD;
    var tc = c2 + LINK_PAD;
    // 起终点本身也是牌，寻路时当空格看，不然第一步就撞墙
    occ[sr][sc] = 0;
    occ[tr][tc] = 0;
    var dirs = [[-1, 0], [1, 0], [0, -1], [0, 1]];
    var best = [];
    var from = [];
    for (var rowIndex = 0; rowIndex < rowCount; rowIndex++) {
        var bRow = [];
        var fRow = [];
        for (var columnIndex = 0; columnIndex < columnCount; columnIndex++) {
            bRow.push([9, 9, 9, 9]);
            fRow.push([null, null, null, null]);
        }
        best.push(bRow);
        from.push(fRow);
    }
    // 第一段：从起点四个方向直线出去，0 个弯
    var queue = [];
    for (var d0 = 0; d0 < 4; d0++) {
        var rr = sr + dirs[d0][0];
        var cc = sc + dirs[d0][1];
        while (rr >= 0 && rr < rowCount && cc >= 0 && cc < columnCount && !occ[rr][cc]) {
            if (best[rr][cc][d0] > 0) {
                best[rr][cc][d0] = 0;
                from[rr][cc][d0] = [sr, sc, -1];
                queue.push([rr, cc, d0, 0]);
            }
            if (rr === tr && cc === tc) {
                break;
            }
            rr += dirs[d0][0];
            cc += dirs[d0][1];
        }
    }
    // 之后每转一次方向就是一个弯，最多两个
    var head = 0;
    while (head < queue.length) {
        var st = queue[head];
        head += 1;
        var r0 = st[0];
        var c0 = st[1];
        var value = st[2];
        var turns = st[3];
        if (r0 === tr && c0 === tc) {
            continue;
        }
        for (var nd = 0; nd < 4; nd++) {
            if (nd === value) {
                continue;
            }
            var nt = turns + 1;
            if (nt > 2) {
                continue;
            }
            var nr = r0 + dirs[nd][0];
            var nc = c0 + dirs[nd][1];
            while (nr >= 0 && nr < rowCount && nc >= 0 && nc < columnCount && !occ[nr][nc]) {
                if (best[nr][nc][nd] > nt) {
                    best[nr][nc][nd] = nt;
                    from[nr][nc][nd] = [r0, c0, value];
                    queue.push([nr, nc, nd, nt]);
                }
                if (nr === tr && nc === tc) {
                    break;
                }
                nr += dirs[nd][0];
                nc += dirs[nd][1];
            }
        }
    }
    var bestDir = -1;
    var bestTurn = 9;
    for (var dd = 0; dd < 4; dd++) {
        if (best[tr][tc][dd] < bestTurn) {
            bestTurn = best[tr][tc][dd];
            bestDir = dd;
        }
    }
    if (bestDir < 0) {
        return null;
    }
    // 回溯路线：每格的 from 指向「上一次拐弯的那一格」，所以天然只剩拐点
    var pts = [[tr, tc]];
    var dir = bestDir;
    var node = from[tr][tc][bestDir];
    var curR = tr;
    var curC = tc;
    while (node) {
        pts.push([node[0], node[1]]);
        dir = node[2];
        curR = node[0];
        curC = node[1];
        if (dir < 0) {
            break;
        }
        node = from[curR][curC][dir];
    }
    pts.reverse();
    return pts;
}

/**
 * 找一对当前能消的牌。
 *
 * 先按牌码分组，只比同码的两张：138 张牌全两两试一遍是九千多次寻路，
 * 分组之后同码最多 4 张，总次数只剩几百。
 *
 * @param {number[][]} tiles 棋盘牌码
 * @returns {number[][]|null} [[r,c],[r,c]]，没有能消的返回 null
 */
function linkFindPair(tiles) {
    var byCode = {};
    // 第一遍：按牌码分组，顺便记下每张牌的行列
    for (var scanRow = 0; scanRow < LINK_ROWS; scanRow++) {
        for (var scanCol = 0; scanCol < LINK_COLS; scanCol++) {
            var code = tiles[scanRow][scanCol];
            if (code == null) {
                continue;
            }
            // 春夏两张花牌互为一对，归到同一组
            var groupKey = code >= LINK_FLOWER_MIN ? 'flower' : String(code);
            if (!byCode[groupKey]) {
                byCode[groupKey] = [];
            }
            byCode[groupKey].push([scanRow, scanCol]);
        }
    }
    // 第二遍：同一组里两两试寻路，先试出来的那对就是提示
    for (var codeGroup in byCode) {
        if (!Object.prototype.hasOwnProperty.call(byCode, codeGroup)) {
            continue;
        }
        var groupTiles = byCode[codeGroup];
        for (var firstIndex = 0; firstIndex < groupTiles.length; firstIndex++) {
            for (var secondIndex = firstIndex + 1; secondIndex < groupTiles.length; secondIndex++) {
                if (linkFindPath(tiles, groupTiles[firstIndex][0], groupTiles[firstIndex][1],
                        groupTiles[secondIndex][0], groupTiles[secondIndex][1])) {
                    return [groupTiles[firstIndex], groupTiles[secondIndex]];
                }
            }
        }
    }
    return null;
}

/* ------------------------------------------------------------------ */
/* 提示 / 洗牌                                                         */
/* ------------------------------------------------------------------ */

/** 提示：亮一对能消的牌，扣一次次数 */
function useLinkHint() {
    if (!LINK.running || LINK.finished) {
        return;
    }
    if (LINK.hints <= 0) {
        setLinkTip(LINK.shuffles > 0
            ? '提示用完了，自己找找看，或者点「洗牌」'
            : '提示用完了，自己找找看');
        return;
    }
    var pair = linkFindPair(LINK.tiles);
    if (!pair) {
        setLinkTip('现在没有能消的对了，点「洗牌」换一换');
        return;
    }
    LINK.hints -= 1;
    renderLinkHud();
    var board = $('linkBoard');
    markLinkCell(board, {r: pair[0][0], c: pair[0][1]}, 'hint');
    markLinkCell(board, {r: pair[1][0], c: pair[1][1]}, 'hint');
    setTimeout(function () {
        var cells = board ? board.querySelectorAll('.link-cell.hint') : [];
        for (var index = 0; index < cells.length; index++) {
            cells[index].classList.remove('hint');
        }
    }, 2100);
    setLinkTip('这两张能连上，点它们消掉');
}

/** 洗牌：把剩下的牌重新摆一遍，扣一次次数 */
function useLinkShuffle() {
    if (!LINK.running || LINK.finished) {
        return;
    }
    if (LINK.shuffles <= 0) {
        setLinkTip('洗牌也用完了，只能自己找');
        return;
    }
    LINK.shuffles -= 1;
    LINK.sel = null;
    var codes = [];
    var cells = [];
    // 先把还在盘面上的牌码和位置收起来
    for (var shuffleRow = 0; shuffleRow < LINK_ROWS; shuffleRow++) {
        for (var shuffleCol = 0; shuffleCol < LINK_COLS; shuffleCol++) {
            if (LINK.tiles[shuffleRow][shuffleCol] != null) {
                codes.push(LINK.tiles[shuffleRow][shuffleCol]);
                cells.push([shuffleRow, shuffleCol]);
            }
        }
    }
    // 洗完必须至少有一对能消，不然就是白扣一次次数
    var tries = 0;
    do {
        linkShuffleArray(codes);
        for (var cellIndex = 0; cellIndex < cells.length; cellIndex++) {
            LINK.tiles[cells[cellIndex][0]][cells[cellIndex][1]] = codes[cellIndex];
        }
        tries += 1;
    } while (!linkFindPair(LINK.tiles) && tries < 40);
    linkPaint();
    renderLinkHud();
    setLinkTip('牌面重新洗过了，接着找一样的');
}

/* ------------------------------------------------------------------ */
/* 结算                                                                */
/* ------------------------------------------------------------------ */

/** 毫秒转 m:ss（结算时显示「用了多久」，不是倒计时） */
function linkClockText(ms) {
    var sec = Math.max(0, Math.round(ms / 1000));
    var minutePart = Math.floor(sec / 60);
    var secondPart = sec % 60;
    return minutePart + ':' + (secondPart < 10 ? '0' + secondPart : secondPart);
}

/**
 * 清盘结算：不限时，所以只有「全消完」才算一局打完。
 *
 * 先盖结算层，再上报；奖励文案等接口回来才写，免得先写「+2 分」结果没到账。
 */
function finishLinkGame() {
    if (LINK.finished) {
        return;
    }
    LINK.finished = true;
    LINK.running = false;
    LINK.sel = null;
    clearLinkPath();
    linkPaint();
    renderLinkHud();
    var used = Math.max(0, Date.now() - LINK.startedAt);
    var title = $('linkEndTitle');
    if (title) {
        title.textContent = '全消完了，厉害！';
    }
    var stats = $('linkEndStats');
    if (stats) {
        stats.textContent = '这一局 ' + LINK.pairs + ' 对全消完 · 用了 ' + linkClockText(used);
    }
    var reward = $('linkEndReward');
    if (reward) {
        reward.textContent = '正在上报成绩…';
    }
    show($('linkEnd'));
    reportLinkScore(used);
}

/**
 * 洗牌用完、又实在没有能连的牌：这局就消不下去了。
 *
 * 不限时也没有「输」，这里只是给个出口（再来一局 / 回首页），不上报、不计分。
 */
function finishLinkStuck() {
    if (LINK.finished) {
        return;
    }
    LINK.finished = true;
    LINK.running = false;
    LINK.sel = null;
    clearLinkPath();
    linkPaint();
    renderLinkHud();
    var title = $('linkEndTitle');
    if (title) {
        title.textContent = '没有能连的牌了';
    }
    var stats = $('linkEndStats');
    if (stats) {
        stats.textContent = '这一局消掉 ' + LINK.pairs + ' 对，还剩 ' + Math.floor(LINK.left / 2) + ' 对没消';
    }
    var reward = $('linkEndReward');
    if (reward) {
        reward.textContent = '洗牌次数用完了，这局不计分';
    }
    show($('linkEnd'));
}

/**
 * 上报本局成绩：奖励多少由服务端说了算（固定 2 分、每天前 3 局）。
 *
 * @param {number} used 本局用了多少毫秒
 */
async function reportLinkScore(used) {
    var reward = $('linkEndReward');
    try {
        var data = await api('/api/link/report', {
            body: {
                playerName: walletPlayerName(),
                pairs: LINK.pairs,
                cleared: true,
                durationMs: used,
                ticket: LINK.ticket || ''
            }
        });
        LINK.playedToday = data.playedToday == null ? LINK.playedToday : data.playedToday;
        LINK.dailyLimit = data.dailyLimit || LINK.dailyLimit;
        renderLinkHud();
        if (data.awarded > 0) {
            if (reward) {
                reward.textContent = '本局 +' + data.awarded + ' 分已到账，今天还能计分 '
                    + data.remaining + ' 局';
            }
            // 首页角标跟着变：分是进钱包的，回来就能看见
            if (typeof refreshWallet === 'function') {
                refreshWallet(true);
            }
        } else if (reward) {
            // 设备环境有风险时（root / 调试器 / 注入框架）服务端不给分也不扣次数，文案以服务端为准
            reward.textContent = data.risk
                ? (data.message || '设备环境异常，本局不计分')
                : '今天 ' + LINK.dailyLimit + ' 局计分已经打满，这局不加分（照样能玩）';
        }
    } catch (e) {
        if (reward) {
            reward.textContent = '成绩没上报成功（' + ((e && e.message) || '网络不稳') + '），这局没加分';
        }
    }
}

/** 今日计分次数：进小游戏时问一次，查不到就按上次的数显示，不影响玩 */
async function refreshLinkDaily() {
    try {
        var data = await api('/api/link/status?playerName=' + encodeURIComponent(walletPlayerName()));
        LINK.playedToday = data.playedToday || 0;
        LINK.dailyLimit = data.dailyLimit || 3;
        renderLinkHud();
    } catch (e) {
        // 查不到就算了：次数以服务端上报结果为准，这里只是写个数字
    }
}

/* ------------------------------------------------------------------ */
/* 绑定                                                                */
/* ------------------------------------------------------------------ */

/** 绑定连连看的所有点击；main.js 的 init 里调一次 */
function initLinkGame() {
    var board = $('linkBoard');
    if (!board) {
        return;
    }
    board.addEventListener('click', function (e) {
        var node = e.target;
        while (node && node !== board) {
            if (node.classList && node.classList.contains('link-cell')) {
                linkTap(parseInt(node.getAttribute('data-r'), 10),
                    parseInt(node.getAttribute('data-c'), 10));
                return;
            }
            node = node.parentNode;
        }
    });
    $('btnLinkGame').addEventListener('click', openLinkGame);
    $('btnLinkBack').addEventListener('click', closeLinkGame);
    $('btnLinkHome').addEventListener('click', closeLinkGame);
    $('btnLinkAgain').addEventListener('click', newLinkGame);
    $('btnLinkHint').addEventListener('click', useLinkHint);
    $('btnLinkShuffle').addEventListener('click', useLinkShuffle);
    // 屏幕尺寸变了（旋转、分屏）就重算格子
    window.addEventListener('resize', function () {
        if (LINK.tiles.length) {
            linkLayout(true);
        }
    });
}
