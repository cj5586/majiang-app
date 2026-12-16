/* 青岛麻将 · 局间小游戏：麻将接龙（Mahjong Solitaire）
 *
 * 单人解谜：144 张牌叠成五层立体牌阵（乌龟阵 / 金字塔 / 城楼三种形状可选）。
 * 一张牌能点，必须同时满足：上面没有任何牌压住它，左边或右边至少有一边空着。
 * 两张自由的牌，牌面完全相同就能消掉；例外是花牌「梅兰竹菊」之间互配、
 * 季牌「春夏秋冬」之间互配。清空全部牌即通关，场上还有牌却没有任何一对
 * 自由且相同的牌可消时卡死结束（还有洗牌次数就能继续洗）。
 *
 * 发牌不是纯随机乱摆：先把 72 对牌按「每次从当前自由牌里挑两张拿走」的顺序
 * 倒推消牌过程，再把对应的牌对填进去，保证开盘一定有解。洗牌同样会保证
 * 洗完至少有一对可消，不会白扣一次次数。
 */
'use strict';

var SOL_HINT_TIMES = 5;
var SOL_SHUFFLE_TIMES = 3;
var SOL_UNDO_TIMES = 5;
/** 牌高宽比：跟真牌一致（1.42），牌面才不变形 */
var SOL_TILE_RATIO = 1.42;
/** 消除翻转 / 淡出的时长（毫秒），与 solitaire.css 的动画时长对齐 */
var SOL_FLIP_MS = 440;
var SOL_FADE_MS = 250;

/** 牌码：普通牌沿用 0~33；34~37 是季牌（春夏秋冬）；38~41 是花牌（梅兰竹菊） */
var SOL_SEASON_MIN = 34;
var SOL_SEASON_MAX = 37;
var SOL_FLOWER_MIN = 38;
var SOL_FLOWER_MAX = 41;
var SOL_SEASON_TEXTS = ['春', '夏', '秋', '冬'];
var SOL_FLOWER_TEXTS = ['梅', '兰', '竹', '菊'];
var SOL_SEASON_COLORS = ['#b23a2c', '#1a7245', '#b26a1f', '#2a5b8c'];
var SOL_FLOWER_COLORS = ['#b23a2c', '#6b4c9a', '#1a7245', '#b26a1f'];

var SOL = {
    shape: 'turtle',
    tiles: [],
    bounds: null,
    sel: null,
    hints: SOL_HINT_TIMES,
    shuffles: SOL_SHUFFLE_TIMES,
    undos: SOL_UNDO_TIMES,
    history: [],
    left: 0,
    pairs: 0,
    /** 当前这一局里正在翻转/淡出的那一对，动画期间锁住点击和道具 */
    busy: false,
    running: false,
    finished: false,
    startedAt: 0,
    tileW: 0,
    tileH: 0,
    lift: 4,
    roundId: 0,
    hintPair: null,
    hintTimer: null
};

/* ------------------------------------------------------------------ */
/* 牌阵形状                                                            */
/* ------------------------------------------------------------------ */

/** 形状显示名，同时充当合法形状白名单 */
function solShapeName(shapeId) {
    if (shapeId === 'turtle') {
        return '乌龟阵';
    }
    if (shapeId === 'pyramid') {
        return '金字塔';
    }
    if (shapeId === 'castle') {
        return '城楼';
    }
    return '';
}

/**
 * 坐标单位是「半张牌」：一张牌占 2×2 的矩形，所以相差 2 就是紧挨着，
 * 相差 1 就是错开半张牌。五层之间靠 z 区分，层号越大越在上面。
 */
function solAddRect(positions, z, xStart, yStart, columns, rows) {
    for (var rowOffset = 0; rowOffset < rows; rowOffset++) {
        for (var columnOffset = 0; columnOffset < columns; columnOffset++) {
            positions.push({
                x: xStart + columnOffset * 2,
                y: yStart + rowOffset * 2,
                z: z
            });
        }
    }
}

/** 生成指定形状的 144 个位置 */
function solBuildShape(shapeId) {
    var positions = [];
    if (shapeId === 'pyramid') {
        // 8×9 → 6×7 → 4×5 → 2×3 → 2×2：72 + 42 + 20 + 6 + 4 = 144
        solAddRect(positions, 0, 0, 0, 8, 9);
        solAddRect(positions, 1, 2, 2, 6, 7);
        solAddRect(positions, 2, 4, 4, 4, 5);
        solAddRect(positions, 3, 6, 6, 2, 3);
        solAddRect(positions, 4, 6, 7, 2, 2);
        return positions;
    }
    if (shapeId === 'castle') {
        // 12×8 底层 → 6×6 → 2×4 塔身 → 2×2 顶：96 + 36 + 8 + 4 = 144
        solAddRect(positions, 0, 0, 0, 12, 8);
        solAddRect(positions, 1, 6, 2, 6, 6);
        solAddRect(positions, 2, 10, 4, 2, 4);
        solAddRect(positions, 3, 10, 6, 2, 2);
        return positions;
    }
    // 经典乌龟阵：底层 8 行 8/10/12/12/12/12/10/8 = 84，加左侧 1 张头、右侧 2 张尾 = 87，
    // 上层 6×6、4×4、2×2、顶端 1 张：87 + 36 + 16 + 4 + 1 = 144
    var rowWidths = [8, 10, 12, 12, 12, 12, 10, 8];
    for (var rowIndex = 0; rowIndex < rowWidths.length; rowIndex++) {
        var rowWidth = rowWidths[rowIndex];
        var startX = 12 - rowWidth;
        for (var columnIndex = 0; columnIndex < rowWidth; columnIndex++) {
            positions.push({
                x: startX + columnIndex * 2,
                y: rowIndex * 2,
                z: 0
            });
        }
    }
    positions.push({x: -2, y: 7, z: 0});
    positions.push({x: 24, y: 6, z: 0});
    positions.push({x: 24, y: 8, z: 0});
    solAddRect(positions, 1, 6, 2, 6, 6);
    solAddRect(positions, 2, 8, 4, 4, 4);
    solAddRect(positions, 3, 10, 6, 2, 2);
    solAddRect(positions, 4, 11, 7, 1, 1);
    return positions;
}

/** 牌阵外包框：用于按屏幕大小算每张牌多大 */
function solBounds(tiles) {
    var minX = Infinity;
    var minY = Infinity;
    var maxX = -Infinity;
    var maxY = -Infinity;
    var maxZ = 0;
    for (var index = 0; index < tiles.length; index++) {
        var tile = tiles[index];
        if (tile.x < minX) {
            minX = tile.x;
        }
        if (tile.y < minY) {
            minY = tile.y;
        }
        if (tile.x + 2 > maxX) {
            maxX = tile.x + 2;
        }
        if (tile.y + 2 > maxY) {
            maxY = tile.y + 2;
        }
        if (tile.z > maxZ) {
            maxZ = tile.z;
        }
    }
    return {
        minX: minX,
        minY: minY,
        maxX: maxX,
        maxY: maxY,
        maxZ: maxZ,
        columns: Math.round((maxX - minX) / 2),
        rows: Math.round((maxY - minY) / 2)
    };
}

/* ------------------------------------------------------------------ */
/* 牌组与配对规则                                                      */
/* ------------------------------------------------------------------ */

/** 两张牌是不是同一组（普通牌要牌码一样；季牌组内、花牌组内任意两张互配） */
function solSameKind(firstCode, secondCode) {
    if (firstCode == null || secondCode == null) {
        return false;
    }
    if (firstCode === secondCode) {
        return true;
    }
    if (firstCode >= SOL_SEASON_MIN && firstCode <= SOL_SEASON_MAX
            && secondCode >= SOL_SEASON_MIN && secondCode <= SOL_SEASON_MAX) {
        return true;
    }
    return firstCode >= SOL_FLOWER_MIN && firstCode <= SOL_FLOWER_MAX
        && secondCode >= SOL_FLOWER_MIN && secondCode <= SOL_FLOWER_MAX;
}

/** 分组键：用于洗牌时保证取出来的两张能配成一对 */
function solGroupKey(code) {
    if (code >= SOL_SEASON_MIN && code <= SOL_SEASON_MAX) {
        return 'season';
    }
    if (code >= SOL_FLOWER_MIN && code <= SOL_FLOWER_MAX) {
        return 'flower';
    }
    return String(code);
}

/** 72 对牌的牌码池：34 种普通牌各 2 对（136 张）+ 季牌 2 对 + 花牌 2 对 = 144 张 */
function solPairPool() {
    var pool = [];
    for (var code = 0; code < 34; code++) {
        pool.push([code, code]);
        pool.push([code, code]);
    }
    var seasons = [34, 35, 36, 37];
    solShuffleList(seasons);
    pool.push([seasons[0], seasons[1]]);
    pool.push([seasons[2], seasons[3]]);
    var flowers = [38, 39, 40, 41];
    solShuffleList(flowers);
    pool.push([flowers[0], flowers[1]]);
    pool.push([flowers[2], flowers[3]]);
    return pool;
}

/** 就地打乱一个数组，可传入随机函数便于单测复现 */
function solShuffleList(list, rng) {
    var random = rng || Math.random;
    for (var index = list.length - 1; index > 0; index--) {
        var swapIndex = Math.floor(random() * (index + 1));
        var temp = list[index];
        list[index] = list[swapIndex];
        list[swapIndex] = temp;
    }
    return list;
}

/* ------------------------------------------------------------------ */
/* 自由牌判定 / 发牌 / 洗牌 / 提示                                      */
/* ------------------------------------------------------------------ */

/** 两个半格矩形是否有面积重叠（哪怕只压住一部分也算） */
function solOverlap(first, second) {
    return first.x < second.x + 2 && second.x < first.x + 2
        && first.y < second.y + 2 && second.y < first.y + 2;
}

/**
 * 某张牌是不是「自由牌」：
 * 1. 更高层没有任何牌和它重叠；
 * 2. 同层左右两侧，至少有一侧没有紧贴的牌（垂直方向有重叠才算紧贴）。
 */
function solTileFree(tiles, index) {
    var tile = tiles[index];
    if (!tile || tile.removed) {
        return false;
    }
    var leftBlocked = false;
    var rightBlocked = false;
    for (var scanIndex = 0; scanIndex < tiles.length; scanIndex++) {
        if (scanIndex === index) {
            continue;
        }
        var other = tiles[scanIndex];
        if (other.removed) {
            continue;
        }
        if (other.z > tile.z && solOverlap(tile, other)) {
            return false;
        }
        if (other.z === tile.z && other.y < tile.y + 2 && tile.y < other.y + 2) {
            if (other.x === tile.x + 2) {
                rightBlocked = true;
            } else if (other.x === tile.x - 2) {
                leftBlocked = true;
            }
        }
    }
    return !leftBlocked || !rightBlocked;
}

/** 当前所有自由牌的序号 */
function solFreeIndexes(tiles) {
    var result = [];
    for (var index = 0; index < tiles.length; index++) {
        if (solTileFree(tiles, index)) {
            result.push(index);
        }
    }
    return result;
}

/** 找一对当前可消的自由牌，找不到返回 null */
function solFindFreePair(tiles) {
    var freeList = solFreeIndexes(tiles);
    for (var firstPos = 0; firstPos < freeList.length; firstPos++) {
        for (var secondPos = firstPos + 1; secondPos < freeList.length; secondPos++) {
            if (solSameKind(tiles[freeList[firstPos]].code, tiles[freeList[secondPos]].code)) {
                return [freeList[firstPos], freeList[secondPos]];
            }
        }
    }
    return null;
}

/**
 * 发一副保证有解的牌。
 *
 * 做法是从满盘开始，每一步从「当前自由牌」里随机挑两张拿走，按这个顺序把
 * 72 对牌依次填进去。这样反过来按记录的顺序点，就能一路消光；如果中途
 * 出现自由牌不足两张（最后两张叠在一起这种死局），就整副重发再试。
 */
function solDeal(shapeId, rng) {
    var random = rng || Math.random;
    for (var attempt = 0; attempt < 200; attempt++) {
        var positions = solBuildShape(shapeId);
        var tiles = [];
        for (var buildIndex = 0; buildIndex < positions.length; buildIndex++) {
            var buildPos = positions[buildIndex];
            tiles.push({x: buildPos.x, y: buildPos.y, z: buildPos.z, code: -1, removed: false});
        }
        var pairPool = solPairPool();
        solShuffleList(pairPool, random);
        var alive = [];
        for (var aliveIndex = 0; aliveIndex < tiles.length; aliveIndex++) {
            alive.push(aliveIndex);
        }
        var complete = true;
        for (var step = 0; step < pairPool.length; step++) {
            var freeList = [];
            for (var scanIndex = 0; scanIndex < alive.length; scanIndex++) {
                if (solTileFree(tiles, alive[scanIndex])) {
                    freeList.push(alive[scanIndex]);
                }
            }
            if (freeList.length < 2) {
                complete = false;
                break;
            }
            var firstPick = Math.floor(random() * freeList.length);
            var firstIndex = freeList[firstPick];
            freeList.splice(firstPick, 1);
            var secondIndex = freeList[Math.floor(random() * freeList.length)];
            var pair = pairPool[step];
            tiles[firstIndex].code = pair[0];
            tiles[secondIndex].code = pair[1];
            tiles[firstIndex].removed = true;
            tiles[secondIndex].removed = true;
            var nextAlive = [];
            for (var remainIndex = 0; remainIndex < alive.length; remainIndex++) {
                if (alive[remainIndex] !== firstIndex && alive[remainIndex] !== secondIndex) {
                    nextAlive.push(alive[remainIndex]);
                }
            }
            alive = nextAlive;
        }
        if (complete && alive.length === 0) {
            for (var resetIndex = 0; resetIndex < tiles.length; resetIndex++) {
                tiles[resetIndex].removed = false;
            }
            return tiles;
        }
    }
    // 理论上 200 次足够；万一没碰上可解顺序，退回随机摆牌（至少张数完全正确）
    var fallbackPositions = solBuildShape(shapeId);
    var fallbackCodes = [];
    var fallbackPairs = solPairPool();
    for (var fallbackPairIndex = 0; fallbackPairIndex < fallbackPairs.length; fallbackPairIndex++) {
        fallbackCodes.push(fallbackPairs[fallbackPairIndex][0]);
        fallbackCodes.push(fallbackPairs[fallbackPairIndex][1]);
    }
    solShuffleList(fallbackCodes, random);
    var fallbackTiles = [];
    for (var fallbackIndex = 0; fallbackIndex < fallbackPositions.length; fallbackIndex++) {
        var fallbackPos = fallbackPositions[fallbackIndex];
        fallbackTiles.push({
            x: fallbackPos.x,
            y: fallbackPos.y,
            z: fallbackPos.z,
            code: fallbackCodes[fallbackIndex],
            removed: false
        });
    }
    return fallbackTiles;
}

/**
 * 重新打乱剩余牌的位置（只交换牌码，不改形状和剩余张数）。
 *
 * 先随机挑两张自由牌，再从剩余牌里找一组至少还有两张同组的牌码填给它们，
 * 剩下的牌码洗乱填到其余位置 —— 洗完一定至少有一对自由且相同的牌可消。
 */
function solShuffleActive(tiles, rng) {
    var random = rng || Math.random;
    var active = [];
    for (var activeIndex = 0; activeIndex < tiles.length; activeIndex++) {
        if (!tiles[activeIndex].removed) {
            active.push(activeIndex);
        }
    }
    if (active.length < 2) {
        return false;
    }
    var freeList = [];
    for (var freeScan = 0; freeScan < active.length; freeScan++) {
        if (solTileFree(tiles, active[freeScan])) {
            freeList.push(active[freeScan]);
        }
    }
    if (freeList.length < 2) {
        return false;
    }
    var freePick = Math.floor(random() * freeList.length);
    var firstIndex = freeList[freePick];
    freeList.splice(freePick, 1);
    var secondIndex = freeList[Math.floor(random() * freeList.length)];
    var buckets = {};
    for (var bucketScan = 0; bucketScan < active.length; bucketScan++) {
        var code = tiles[active[bucketScan]].code;
        var key = solGroupKey(code);
        if (!buckets[key]) {
            buckets[key] = [];
        }
        buckets[key].push(code);
    }
    var pairKeys = [];
    for (var bucketName in buckets) {
        if (Object.prototype.hasOwnProperty.call(buckets, bucketName) && buckets[bucketName].length >= 2) {
            pairKeys.push(bucketName);
        }
    }
    if (!pairKeys.length) {
        return false;
    }
    var chosenKey = pairKeys[Math.floor(random() * pairKeys.length)];
    var chosenBucket = buckets[chosenKey];
    var firstCodePick = Math.floor(random() * chosenBucket.length);
    var firstCode = chosenBucket.splice(firstCodePick, 1)[0];
    var secondCodePick = Math.floor(random() * chosenBucket.length);
    var secondCode = chosenBucket.splice(secondCodePick, 1)[0];
    var restCodes = [];
    for (var restKey in buckets) {
        if (!Object.prototype.hasOwnProperty.call(buckets, restKey)) {
            continue;
        }
        for (var restIndex = 0; restIndex < buckets[restKey].length; restIndex++) {
            restCodes.push(buckets[restKey][restIndex]);
        }
    }
    solShuffleList(restCodes, random);
    tiles[firstIndex].code = firstCode;
    tiles[secondIndex].code = secondCode;
    var cursor = 0;
    for (var assignIndex = 0; assignIndex < active.length; assignIndex++) {
        var targetIndex = active[assignIndex];
        if (targetIndex === firstIndex || targetIndex === secondIndex) {
            continue;
        }
        tiles[targetIndex].code = restCodes[cursor];
        cursor += 1;
    }
    return true;
}

/* ------------------------------------------------------------------ */
/* 牌面与绘制                                                          */
/* ------------------------------------------------------------------ */

/** 牌面 HTML：普通牌用切图；季牌 / 花牌用文字牌面，两组的颜色和角标分开 */
function solFaceHtml(code) {
    if (code < SOL_SEASON_MIN) {
        return faceHTML(code);
    }
    var text;
    var cls;
    var color;
    if (code <= SOL_SEASON_MAX) {
        text = SOL_SEASON_TEXTS[code - SOL_SEASON_MIN];
        cls = 'season';
        color = SOL_SEASON_COLORS[code - SOL_SEASON_MIN];
    } else {
        text = SOL_FLOWER_TEXTS[code - SOL_FLOWER_MIN];
        cls = 'flower';
        color = SOL_FLOWER_COLORS[code - SOL_FLOWER_MIN];
    }
    return '<span class="sol-glyph ' + cls + '" style="color:' + color + '">' + text + '</span>';
}

/** 牌名（用于 title 提示） */
function solCodeTitle(code) {
    if (code < SOL_SEASON_MIN) {
        return tileName(code);
    }
    if (code <= SOL_SEASON_MAX) {
        return SOL_SEASON_TEXTS[code - SOL_SEASON_MIN] + '季';
    }
    return SOL_FLOWER_TEXTS[code - SOL_FLOWER_MIN] + '花';
}

/** 取某张牌对应的 DOM 节点（节点始终按序号顺序保留，不会删掉重建） */
function solTileNode(index) {
    var board = $('solBoard');
    if (!board) {
        return null;
    }
    var children = board.children;
    if (index < 0 || index >= children.length) {
        return null;
    }
    return children[index];
}

/** 画整副牌（只在新开局时重建一次 DOM） */
function paintSolBoard() {
    var board = $('solBoard');
    if (!board) {
        return;
    }
    var html = '';
    for (var index = 0; index < SOL.tiles.length; index++) {
        var tile = SOL.tiles[index];
        html += '<div class="sol-tile" data-idx="' + index + '">'
            + '<div class="tile" title="' + solCodeTitle(tile.code) + '">'
            + solFaceHtml(tile.code) + '</div></div>';
    }
    board.innerHTML = html;
    solApplyLayout(true);
    solRefreshFreeClasses();
}

/**
 * 按棋盘区域大小算每张牌的像素尺寸和位置。
 * 各层用「往上抬 lift 像素」表现立体关系；点最上层的牌不会超出棋盘。
 */
function solApplyLayout(force) {
    var wrap = $('solBoardWrap');
    var board = $('solBoard');
    if (!wrap || !board || !SOL.tiles.length) {
        return;
    }
    var availW = wrap.clientWidth - 18;
    var availH = wrap.clientHeight - 12;
    if (availW <= 0 || availH <= 0) {
        return;
    }
    var bounds = SOL.bounds || solBounds(SOL.tiles);
    SOL.bounds = bounds;
    var lift = 6;
    var tileW = 12;
    var tileH = 17;
    for (var passIndex = 0; passIndex < 2; passIndex++) {
        var widthLimit = (availW - 4) / bounds.columns;
        var heightLimit = (availH - bounds.maxZ * lift - 16) / (bounds.rows * SOL_TILE_RATIO);
        tileW = Math.floor(Math.min(widthLimit, heightLimit));
        if (tileW < 12) {
            tileW = 12;
        }
        tileH = Math.floor(tileW * SOL_TILE_RATIO);
        lift = Math.max(6, Math.round(tileH * 0.16));
    }
    if (!force && tileW === SOL.tileW && tileH === SOL.tileH && lift === SOL.lift) {
        return;
    }
    SOL.tileW = tileW;
    SOL.tileH = tileH;
    SOL.lift = lift;
    board.style.width = (bounds.columns * tileW + 6) + 'px';
    board.style.height = (bounds.maxZ * lift + bounds.rows * tileH + 16) + 'px';
    board.style.setProperty('--sol-glyph', Math.max(10, Math.round(tileH * 0.5)) + 'px');
    var children = board.children;
    for (var index = 0; index < SOL.tiles.length; index++) {
        var tile = SOL.tiles[index];
        var node = children[index];
        if (!node) {
            continue;
        }
        node.style.left = Math.round((tile.x - bounds.minX) * tileW / 2) + 'px';
        node.style.top = Math.round(bounds.maxZ * lift
            + (tile.y - bounds.minY) * tileH / 2 - tile.z * lift) + 'px';
        node.style.width = tileW + 'px';
        node.style.height = tileH + 'px';
        node.style.zIndex = String(10 + tile.z * 200 + Math.round((tile.y - bounds.minY) * 2));
        node.style.setProperty('--sol-depth', String(tile.z));
    }
}

/** 刷新每张牌「可点 / 被挡住」的样式类 */
function solRefreshFreeClasses() {
    var board = $('solBoard');
    if (!board) {
        return;
    }
    var children = board.children;
    for (var index = 0; index < SOL.tiles.length; index++) {
        var node = children[index];
        if (!node) {
            continue;
        }
        var tile = SOL.tiles[index];
        if (tile.removed) {
            node.classList.remove('free');
            node.classList.add('blocked');
            continue;
        }
        if (solTileFree(SOL.tiles, index)) {
            node.classList.add('free');
            node.classList.remove('blocked');
        } else {
            node.classList.remove('free');
            node.classList.add('blocked');
        }
    }
}

/** 给某张牌的节点切状态类 */
function solSetTileClass(index, className, on) {
    var node = solTileNode(index);
    if (!node) {
        return;
    }
    if (on) {
        node.classList.add(className);
    } else {
        node.classList.remove(className);
    }
}

/** 牌面中间那行字（提示语都走这里，一次只留一句） */
function setSolTip(text) {
    var el = $('solTip');
    if (el && el.textContent !== text) {
        el.textContent = text;
    }
}

/** 顶栏数字与三个道具按钮 */
function renderSolHud() {
    var left = $('solLeft');
    if (left) {
        left.textContent = String(SOL.left);
    }
    var pairs = $('solPairs');
    if (pairs) {
        pairs.textContent = String(SOL.pairs);
    }
    var hint = $('btnSolHint');
    if (hint) {
        hint.textContent = SOL.hints > 0 ? '提示 ×' + SOL.hints : '提示 用完';
        hint.disabled = SOL.hints <= 0 || !SOL.running || SOL.finished;
    }
    var shuffle = $('btnSolShuffle');
    if (shuffle) {
        shuffle.textContent = SOL.shuffles > 0 ? '洗牌 ×' + SOL.shuffles : '洗牌 用完';
        shuffle.disabled = SOL.shuffles <= 0 || !SOL.running || SOL.finished;
    }
    var undo = $('btnSolUndo');
    if (undo) {
        undo.textContent = SOL.undos > 0 ? '撤销 ×' + SOL.undos : '撤销 用完';
        undo.disabled = SOL.undos <= 0 || !SOL.history.length || !SOL.running || SOL.finished;
    }
}

/* ------------------------------------------------------------------ */
/* 开一局 / 收一局                                                     */
/* ------------------------------------------------------------------ */

/** 从首页选择弹窗进入麻将接龙 */
function openSolitaireGame() {
    showScreen('solitaire');
    newSolitaireGame();
}

/** 退出麻将接龙回首页 */
function closeSolitaireGame() {
    SOL.roundId += 1;
    SOL.running = false;
    SOL.finished = false;
    SOL.busy = false;
    SOL.sel = null;
    if (SOL.hintTimer) {
        clearTimeout(SOL.hintTimer);
        SOL.hintTimer = null;
    }
    hide($('solEnd'));
    solShapeMenuOpen(false);
    showScreen('home');
}

/** 开一局新的（沿用当前选中的形状），重置次数和撤销记录 */
function newSolitaireGame() {
    if (!$('solitaire') || $('solitaire').classList.contains('hidden')) {
        return;
    }
    var shape = SOL.shape;
    if (!solShapeName(shape)) {
        shape = 'turtle';
        SOL.shape = shape;
        solSyncShapeUi();
    }
    SOL.roundId += 1;
    var roundId = SOL.roundId;
    if (SOL.hintTimer) {
        clearTimeout(SOL.hintTimer);
        SOL.hintTimer = null;
    }
    hide($('solEnd'));
    SOL.tiles = solDeal(shape);
    SOL.bounds = solBounds(SOL.tiles);
    var layerText = $('solLayerText');
    var layerTag = $('solLayerTag');
    var layerCount = SOL.bounds.maxZ + 1;
    if (layerText) {
        layerText.textContent = layerCount + ' 层叠放';
    }
    if (layerTag) {
        layerTag.setAttribute('data-layers', String(layerCount));
    }
    SOL.sel = null;
    SOL.history = [];
    SOL.hintPair = null;
    SOL.hints = SOL_HINT_TIMES;
    SOL.shuffles = SOL_SHUFFLE_TIMES;
    SOL.undos = SOL_UNDO_TIMES;
    SOL.left = SOL.tiles.length;
    SOL.pairs = 0;
    SOL.busy = false;
    SOL.finished = false;
    SOL.running = true;
    SOL.startedAt = Date.now();
    SOL.tileW = 0;
    SOL.tileH = 0;
    paintSolBoard();
    renderSolHud();
    setSolTip('点两张一样的自由牌配对；梅兰竹菊、春夏秋冬各自可互配');
    // 刚切过来时窗口尺寸可能还没落定，下一拍再量一次
    setTimeout(function () {
        if (roundId !== SOL.roundId || !SOL.running) {
            return;
        }
        solApplyLayout(true);
    }, 60);
}

/* ------------------------------------------------------------------ */
/* 点牌、消除、提示、洗牌、撤销                                        */
/* ------------------------------------------------------------------ */

/** 点了一张牌 */
function solTap(index) {
    if (!SOL.running || SOL.finished || SOL.busy || isNaN(index)) {
        return;
    }
    var tile = SOL.tiles[index];
    if (!tile || tile.removed) {
        return;
    }
    if (!solTileFree(SOL.tiles, index)) {
        setSolTip('这张牌被上面压着，或被旁边夹住了，先消掉挡路的那张');
        solShakeTile(index);
        return;
    }
    if (SOL.sel === index) {
        SOL.sel = null;
        solSetTileClass(index, 'sel', false);
        setSolTip('取消了，重新选一张');
        return;
    }
    if (SOL.sel == null) {
        SOL.sel = index;
        solSetTileClass(index, 'sel', true);
        setSolTip('再点一张一样的牌就能消掉');
        return;
    }
    var previousIndex = SOL.sel;
    if (!solSameKind(SOL.tiles[previousIndex].code, tile.code)) {
        solSetTileClass(previousIndex, 'sel', false);
        SOL.sel = index;
        solSetTileClass(index, 'sel', true);
        setSolTip('这两张不一样，要消一样的牌');
        return;
    }
    solClearPair(previousIndex, index);
}

/** 点了一张不能点的牌：轻轻晃一下提醒 */
function solShakeTile(index) {
    var node = solTileNode(index);
    if (!node) {
        return;
    }
    node.classList.remove('shake');
    void node.offsetWidth;
    node.classList.add('shake');
    setTimeout(function () {
        if (node) {
            node.classList.remove('shake');
        }
    }, 240);
}

/** 标记某张牌进入消除动画 */
function solMarkRemoving(node) {
    if (!node) {
        return;
    }
    node.classList.remove('sel');
    node.classList.remove('hint');
    node.classList.remove('free');
    node.classList.remove('blocked');
    node.classList.remove('shake');
    node.classList.add('flip');
}

/** 消掉一对：两张同时翻一圈，翻完一起淡出并隐藏，再检查通关或卡死 */
function solClearPair(firstIndex, secondIndex) {
    var roundId = SOL.roundId;
    SOL.busy = true;
    SOL.sel = null;
    SOL.history.push({first: firstIndex, second: secondIndex});
    SOL.tiles[firstIndex].removed = true;
    SOL.tiles[secondIndex].removed = true;
    SOL.left -= 2;
    SOL.pairs += 1;
    var firstNode = solTileNode(firstIndex);
    var secondNode = solTileNode(secondIndex);
    solMarkRemoving(firstNode);
    solMarkRemoving(secondNode);
    renderSolHud();
    setSolTip('消掉一对，继续！');
    setTimeout(function () {
        if (roundId !== SOL.roundId) {
            return;
        }
        if (firstNode) {
            firstNode.classList.add('gone');
        }
        if (secondNode) {
            secondNode.classList.add('gone');
        }
    }, SOL_FLIP_MS);
    setTimeout(function () {
        if (roundId !== SOL.roundId) {
            return;
        }
        if (firstNode) {
            firstNode.classList.add('removed');
        }
        if (secondNode) {
            secondNode.classList.add('removed');
        }
        SOL.busy = false;
        if (SOL.left <= 0) {
            finishSolitaireGame(true);
            return;
        }
        solRefreshFreeClasses();
        renderSolHud();
        if (!solFindFreePair(SOL.tiles)) {
            if (SOL.shuffles > 0) {
                setSolTip('没有能消的对了，点「洗牌」换一换（还剩 ' + SOL.shuffles + ' 次）');
            } else {
                finishSolitaireGame(false);
            }
        }
    }, SOL_FLIP_MS + SOL_FADE_MS);
}

/** 清掉提示高亮 */
function solClearHintClasses() {
    if (!SOL.hintPair) {
        return;
    }
    solSetTileClass(SOL.hintPair[0], 'hint', false);
    solSetTileClass(SOL.hintPair[1], 'hint', false);
    SOL.hintPair = null;
}

/** 提示：高亮一对当前可消的自由牌 */
function useSolHint() {
    if (!SOL.running || SOL.finished || SOL.busy || SOL.hints <= 0) {
        return;
    }
    var pair = solFindFreePair(SOL.tiles);
    if (!pair) {
        setSolTip(SOL.shuffles > 0 ? '现在没有能消的对子了，点「洗牌」试试' : '现在没有能消的对子了');
        return;
    }
    solClearHintClasses();
    SOL.hintPair = pair;
    SOL.hints -= 1;
    solSetTileClass(pair[0], 'hint', true);
    solSetTileClass(pair[1], 'hint', true);
    renderSolHud();
    setSolTip('提示：亮起来的这两张可以消');
    var roundId = SOL.roundId;
    if (SOL.hintTimer) {
        clearTimeout(SOL.hintTimer);
    }
    SOL.hintTimer = setTimeout(function () {
        if (roundId !== SOL.roundId) {
            return;
        }
        solClearHintClasses();
    }, 2300);
}

/** 牌面变化后把每张还在场上的牌重画一遍（只用于洗牌） */
function solRepaintFaces() {
    for (var index = 0; index < SOL.tiles.length; index++) {
        var tile = SOL.tiles[index];
        if (tile.removed) {
            continue;
        }
        var node = solTileNode(index);
        if (!node) {
            continue;
        }
        var faceNode = node.querySelector('.tile');
        if (!faceNode) {
            continue;
        }
        faceNode.innerHTML = solFaceHtml(tile.code);
        faceNode.setAttribute('title', solCodeTitle(tile.code));
    }
}

/** 洗牌：把剩余牌码打乱位置，保证洗完至少有一对自由牌可消 */
function useSolShuffle() {
    if (!SOL.running || SOL.finished || SOL.busy || SOL.shuffles <= 0) {
        return;
    }
    if (!solShuffleActive(SOL.tiles)) {
        return;
    }
    SOL.shuffles -= 1;
    SOL.history = [];
    SOL.sel = null;
    solClearHintClasses();
    if (SOL.hintTimer) {
        clearTimeout(SOL.hintTimer);
        SOL.hintTimer = null;
    }
    solRepaintFaces();
    solRefreshFreeClasses();
    renderSolHud();
    setSolTip('牌面重新洗过了，再找找一样的');
}

/** 把某张牌从已消状态恢复显示（撤销用） */
function solShowTileAgain(index) {
    var node = solTileNode(index);
    if (!node) {
        return;
    }
    node.classList.remove('gone');
    node.classList.remove('removed');
    node.classList.remove('flip');
    node.classList.remove('sel');
    node.classList.remove('hint');
    node.classList.remove('shake');
}

/** 撤销：回退上一步消掉的那一对，次数减一 */
function useSolUndo() {
    if (!SOL.running || SOL.finished || SOL.busy || SOL.undos <= 0 || !SOL.history.length) {
        return;
    }
    var last = SOL.history.pop();
    var firstTile = SOL.tiles[last.first];
    var secondTile = SOL.tiles[last.second];
    if (!firstTile || !secondTile || !firstTile.removed || !secondTile.removed) {
        renderSolHud();
        return;
    }
    SOL.undos -= 1;
    firstTile.removed = false;
    secondTile.removed = false;
    SOL.left += 2;
    SOL.pairs -= 1;
    SOL.sel = null;
    solClearHintClasses();
    if (SOL.hintTimer) {
        clearTimeout(SOL.hintTimer);
        SOL.hintTimer = null;
    }
    solShowTileAgain(last.first);
    solShowTileAgain(last.second);
    solRefreshFreeClasses();
    renderSolHud();
    setSolTip('撤回上一步，那两张牌回来了');
}

/* ------------------------------------------------------------------ */
/* 结算                                                                */
/* ------------------------------------------------------------------ */

/** 毫秒转 m:ss */
function solClockText(ms) {
    var sec = Math.max(0, Math.round(ms / 1000));
    var minutePart = Math.floor(sec / 60);
    var secondPart = sec % 60;
    return minutePart + ':' + (secondPart < 10 ? '0' + secondPart : secondPart);
}

/** 通关或卡死结算；won 为 true 表示清空全部牌 */
function finishSolitaireGame(won) {
    if (SOL.finished) {
        return;
    }
    SOL.finished = true;
    SOL.running = false;
    SOL.busy = false;
    SOL.sel = null;
    solClearHintClasses();
    solRefreshFreeClasses();
    renderSolHud();
    var used = Math.max(0, Date.now() - SOL.startedAt);
    var title = $('solEndTitle');
    if (title) {
        title.textContent = won ? '全部消完，通关！' : '没有能消的牌了';
    }
    var stats = $('solEndStats');
    if (stats) {
        stats.textContent = won
            ? SOL.pairs + ' 对全消完 · 用了 ' + solClockText(used)
            : '这一局消掉 ' + SOL.pairs + ' 对，还剩 ' + Math.floor(SOL.left / 2) + ' 对没消';
    }
    var reward = $('solEndReward');
    if (reward) {
        reward.textContent = won ? '144 张牌清空，换副牌再来一局' : '洗牌次数用完了，这局到此结束';
    }
    show($('solEnd'));
}

/* ------------------------------------------------------------------ */
/* 选择弹窗与绑定                                                      */
/* ------------------------------------------------------------------ */

/** 首页点「来一局」：先弹选择框，让玩家挑连连看还是麻将接龙 */
function openLinkPicker() {
    show($('linkPickModal'));
}

function closeLinkPicker() {
    hide($('linkPickModal'));
}

/** 同步阵型选择按钮和下拉菜单的当前状态 */
function solSyncShapeUi() {
    var name = solShapeName(SOL.shape);
    if (!name) {
        return;
    }
    var label = $('solShapeLabel');
    if (label) {
        label.textContent = name;
    }
    var ico = $('solShapeIco');
    if (ico) {
        ico.setAttribute('data-shape', SOL.shape);
    }
    var options = document.querySelectorAll('#solShapeMenu .sol-shape-opt');
    for (var index = 0; index < options.length; index++) {
        var active = options[index].getAttribute('data-shape') === SOL.shape;
        options[index].classList.toggle('active', active);
        options[index].setAttribute('aria-selected', active ? 'true' : 'false');
    }
}

/** 展开或收起阵型菜单 */
function solShapeMenuOpen(open) {
    var picker = $('solShapePick');
    var menu = $('solShapeMenu');
    var button = $('btnSolShape');
    if (!picker || !menu || !button) {
        return;
    }
    picker.classList.toggle('open', open);
    menu.classList.toggle('hidden', !open);
    button.setAttribute('aria-expanded', open ? 'true' : 'false');
}

/** 选中一种阵型：切换后立即按新阵型开一局 */
function solPickShape(shape) {
    if (!solShapeName(shape)) {
        return;
    }
    var changed = SOL.shape !== shape;
    SOL.shape = shape;
    solSyncShapeUi();
    solShapeMenuOpen(false);
    if (changed) {
        newSolitaireGame();
    }
}

/** 绑定小游戏选择弹窗与麻将接龙的所有点击；main.js 的 init 里调一次 */
function initSolitaire() {
    var board = $('solBoard');
    if (!board) {
        return;
    }
    solSyncShapeUi();
    board.addEventListener('click', function (event) {
        var node = event.target;
        while (node && node !== board) {
            if (node.classList && node.classList.contains('sol-tile')) {
                solTap(parseInt(node.getAttribute('data-idx'), 10));
                return;
            }
            node = node.parentNode;
        }
    });
    $('btnPickLink').addEventListener('click', function () {
        closeLinkPicker();
        openLinkGame();
    });
    $('btnPickSolitaire').addEventListener('click', function () {
        closeLinkPicker();
        openSolitaireGame();
    });
    $('btnLinkPickClose').addEventListener('click', closeLinkPicker);
    $('linkPickMask').addEventListener('click', closeLinkPicker);
    $('btnSolBack').addEventListener('click', closeSolitaireGame);
    $('btnSolHome').addEventListener('click', closeSolitaireGame);
    $('btnSolAgain').addEventListener('click', newSolitaireGame);
    $('btnSolHint').addEventListener('click', useSolHint);
    $('btnSolShuffle').addEventListener('click', useSolShuffle);
    $('btnSolUndo').addEventListener('click', useSolUndo);
    $('btnSolShape').addEventListener('click', function () {
        var menu = $('solShapeMenu');
        solShapeMenuOpen(!!menu && menu.classList.contains('hidden'));
    });
    $('solShapeMenu').addEventListener('click', function (event) {
        var node = event.target;
        while (node && node !== $('solShapeMenu')) {
            if (node.classList && node.classList.contains('sol-shape-opt')) {
                solPickShape(node.getAttribute('data-shape'));
                return;
            }
            node = node.parentNode;
        }
    });
    document.addEventListener('click', function (event) {
        var picker = $('solShapePick');
        if (!picker || !picker.classList.contains('open')) {
            return;
        }
        if (!picker.contains(event.target)) {
            solShapeMenuOpen(false);
        }
    });
    document.addEventListener('keydown', function (event) {
        if (event.key === 'Escape') {
            solShapeMenuOpen(false);
        }
    });
    window.addEventListener('resize', function () {
        if (SOL.tiles.length && !$('solitaire').classList.contains('hidden')) {
            solApplyLayout(true);
        }
    });
}