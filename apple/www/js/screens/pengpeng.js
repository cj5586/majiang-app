/* 青岛麻将 · 麻将碰碰消（滑动连线）：纯逻辑 + 界面 */
'use strict';

var PP_HINT_TIMES = 5;
var PP_SHUFFLE_TIMES = 3;
var PP_TILE_RATIO = 1.42;
var PP_SLIDE_MS = 180;
var PP_FLIP_MS = 440;
var PP_FADE_MS = 250;
var PP_MAX_KIND = 41;
var PP_SEASON_TEXTS = ['春', '夏', '秋', '冬'];
var PP_FLOWER_TEXTS = ['梅', '兰', '竹', '菊'];
var PP_SEASON_COLORS = ['#b23a2c', '#1a7245', '#b26a1f', '#2a5b8c'];
var PP_FLOWER_COLORS = ['#b23a2c', '#6b4c9a', '#1a7245', '#b26a1f'];
var PP_DIRS = {
    left: {dr: 0, dc: -1},
    right: {dr: 0, dc: 1},
    up: {dr: -1, dc: 0},
    down: {dr: 1, dc: 0}
};
var PP = {
    level: 1,
    rows: 0,
    cols: 0,
    grid: [],
    left: 0,
    clearedPairs: 0,
    stepsLeft: 0,
    startSteps: 0,
    hints: 0,
    shuffles: 0,
    history: [],
    running: false,
    finished: false,
    busy: false,
    roundId: 0,
    tileW: 0,
    tileH: 0,
    gap: 4,
    pointer: null,
    hintTimer: null
};

/* ============================ 关卡配置 ============================ */
function ppLevelConfig(level) {
    var lv = Math.max(1, Math.floor(Number(level) || 1));
    if (lv <= 1) {
        return {rows: 6, cols: 14, pairs: 42, locked: 0, steps: 160};
    }
    if (lv === 2) {
        return {rows: 6, cols: 14, pairs: 42, locked: 0, steps: 180};
    }
    if (lv === 3) {
        return {rows: 6, cols: 14, pairs: 42, locked: 2, steps: 200};
    }
    return {
        rows: 6,
        cols: 14,
        pairs: 42,
        locked: Math.min(6, 4 + (lv - 4)),
        steps: 220 + Math.min(60, (lv - 4) * 5)
    };
}

function ppShuffleList(list, random) {
    for (var index = list.length - 1; index > 0; index--) {
        var swapIndex = Math.floor(random() * (index + 1));
        var temp = list[index];
        list[index] = list[swapIndex];
        list[swapIndex] = temp;
    }
    return list;
}

function ppEmptyGrid(rows, cols) {
    var grid = [];
    for (var rowIndex = 0; rowIndex < rows; rowIndex++) {
        var row = [];
        for (var colIndex = 0; colIndex < cols; colIndex++) {
            row.push(null);
        }
        grid.push(row);
    }
    return grid;
}

function ppCountTiles(grid) {
    var count = 0;
    for (var rowIndex = 0; rowIndex < grid.length; rowIndex++) {
        var row = grid[rowIndex];
        for (var colIndex = 0; colIndex < row.length; colIndex++) {
            if (row[colIndex]) {
                count++;
            }
        }
    }
    return count;
}

function ppFindTilePos(grid, tileId) {
    for (var rowIndex = 0; rowIndex < grid.length; rowIndex++) {
        var row = grid[rowIndex];
        for (var colIndex = 0; colIndex < row.length; colIndex++) {
            var tile = row[colIndex];
            if (tile && tile.id === tileId) {
                return {r: rowIndex, c: colIndex, tile: tile};
            }
        }
    }
    return null;
}

/* ============================ 滑动与碰撞逻辑 ============================ */
function ppPlanSlide(grid, rowIndex, colIndex, dir) {
    var tile = grid[rowIndex] && grid[rowIndex][colIndex];
    if (!tile) {
        return {ok: false, reason: 'empty'};
    }
    if (tile.locked) {
        return {ok: false, reason: 'locked'};
    }
    var delta = PP_DIRS[dir];
    if (!delta) {
        return {ok: false, reason: 'dir'};
    }
    var rows = grid.length;
    var cols = grid.length ? grid[0].length : 0;
    var lastRow = rowIndex;
    var lastCol = colIndex;
    var nextRow = rowIndex + delta.dr;
    var nextCol = colIndex + delta.dc;
    var blocker = null;
    var blockerRow = -1;
    var blockerCol = -1;
    while (nextRow >= 0 && nextRow < rows && nextCol >= 0 && nextCol < cols) {
        if (grid[nextRow][nextCol]) {
            blocker = grid[nextRow][nextCol];
            blockerRow = nextRow;
            blockerCol = nextCol;
            break;
        }
        lastRow = nextRow;
        lastCol = nextCol;
        nextRow += delta.dr;
        nextCol += delta.dc;
    }
    var collision = !!(blocker && blocker.code === tile.code);
    var moved = lastRow !== rowIndex || lastCol !== colIndex;
    if (!moved && !collision) {
        return {ok: false, reason: 'blocked'};
    }
    return {
        ok: true,
        collision: collision,
        moved: moved,
        from: {r: rowIndex, c: colIndex},
        to: {r: lastRow, c: lastCol},
        blocker: blocker ? {r: blockerRow, c: blockerCol} : null,
        tileId: tile.id,
        blockerId: blocker ? blocker.id : null
    };
}

function ppApplyPlan(grid, plan) {
    if (!plan || !plan.ok) {
        return false;
    }
    var tile = grid[plan.from.r][plan.from.c];
    if (!tile) {
        return false;
    }
    grid[plan.from.r][plan.from.c] = null;
    if (plan.collision) {
        if (plan.blocker) {
            grid[plan.blocker.r][plan.blocker.c] = null;
        }
        return true;
    }
    grid[plan.to.r][plan.to.c] = tile;
    return true;
}

function ppFreeSteps(grid, rowIndex, colIndex, dir) {
    var delta = PP_DIRS[dir];
    if (!delta) {
        return 0;
    }
    var rows = grid.length;
    var cols = grid.length ? grid[0].length : 0;
    var nextRow = rowIndex + delta.dr;
    var nextCol = colIndex + delta.dc;
    var count = 0;
    while (nextRow >= 0 && nextRow < rows && nextCol >= 0 && nextCol < cols && !grid[nextRow][nextCol]) {
        count++;
        nextRow += delta.dr;
        nextCol += delta.dc;
    }
    return count;
}

function ppFindCollisionPair(grid) {
    var rows = grid.length;
    var cols = rows ? grid[0].length : 0;
    for (var rowIndex = 0; rowIndex < rows; rowIndex++) {
        var prevTile = null;
        var prevCol = -1;
        for (var colIndex = 0; colIndex < cols; colIndex++) {
            var tile = grid[rowIndex][colIndex];
            if (!tile) {
                continue;
            }
            if (prevTile && prevTile.code === tile.code && (!prevTile.locked || !tile.locked)) {
                return {a: {r: rowIndex, c: prevCol}, b: {r: rowIndex, c: colIndex}};
            }
            prevTile = tile;
            prevCol = colIndex;
        }
    }
    for (var colScan = 0; colScan < cols; colScan++) {
        var prevColTile = null;
        var prevRow = -1;
        for (var rowScan = 0; rowScan < rows; rowScan++) {
            var current = grid[rowScan][colScan];
            if (!current) {
                continue;
            }
            if (prevColTile && prevColTile.code === current.code && (!prevColTile.locked || !current.locked)) {
                return {a: {r: prevRow, c: colScan}, b: {r: rowScan, c: colScan}};
            }
            prevColTile = current;
            prevRow = rowScan;
        }
    }
    return null;
}

function ppCollinearPairs(grid) {
    var pairs = [];
    var rows = grid.length;
    var cols = rows ? grid[0].length : 0;
    for (var rowIndex = 0; rowIndex < rows; rowIndex++) {
        var prev = null;
        for (var colIndex = 0; colIndex < cols; colIndex++) {
            if (!grid[rowIndex][colIndex]) {
                continue;
            }
            var here = {r: rowIndex, c: colIndex};
            if (prev) {
                pairs.push({a: prev, b: here});
            }
            prev = here;
        }
    }
    for (var colScan = 0; colScan < cols; colScan++) {
        var prevCell = null;
        for (var rowScan = 0; rowScan < rows; rowScan++) {
            if (!grid[rowScan][colScan]) {
                continue;
            }
            var cell = {r: rowScan, c: colScan};
            if (prevCell) {
                pairs.push({a: prevCell, b: cell});
            }
            prevCell = cell;
        }
    }
    return pairs;
}

function ppShuffle(grid, rng) {
    var random = rng || Math.random;
    var rows = grid.length;
    var cols = rows ? grid[0].length : 0;
    if (!rows || !cols) {
        return false;
    }
    var lockedCells = [];
    var lockedMap = {};
    var lockedTilesByKey = {};
    var unlockedTiles = [];
    var unlockedCodes = [];
    var availableCells = [];
    for (var rowIndex = 0; rowIndex < rows; rowIndex++) {
        for (var colIndex = 0; colIndex < cols; colIndex++) {
            var tile = grid[rowIndex][colIndex];
            var cellKey = rowIndex + ':' + colIndex;
            if (tile && tile.locked) {
                lockedCells.push({r: rowIndex, c: colIndex, tile: tile});
                lockedMap[cellKey] = true;
                lockedTilesByKey[cellKey] = tile;
            } else {
                availableCells.push({r: rowIndex, c: colIndex});
                if (tile) {
                    unlockedTiles.push(tile);
                    unlockedCodes.push(tile.code);
                }
            }
        }
    }
    if (!unlockedTiles.length) {
        return false;
    }
    var applyGrid = function (newGrid) {
        for (var applyRow = 0; applyRow < rows; applyRow++) {
            for (var applyCol = 0; applyCol < cols; applyCol++) {
                grid[applyRow][applyCol] = newGrid[applyRow][applyCol];
            }
        }
    };
    for (var attempt = 0; attempt < 60; attempt++) {
        var trialCodes = unlockedCodes.slice();
        ppShuffleList(trialCodes, random);
        for (var codeIndex = 0; codeIndex < unlockedTiles.length; codeIndex++) {
            unlockedTiles[codeIndex].code = trialCodes[codeIndex];
        }
        var cellPool = availableCells.slice();
        ppShuffleList(cellPool, random);
        var newGrid = ppEmptyGrid(rows, cols);
        for (var lockedIndex = 0; lockedIndex < lockedCells.length; lockedIndex++) {
            var lockedCell = lockedCells[lockedIndex];
            newGrid[lockedCell.r][lockedCell.c] = lockedCell.tile;
        }
        for (var placeIndex = 0; placeIndex < unlockedTiles.length; placeIndex++) {
            var placeCell = cellPool[placeIndex];
            newGrid[placeCell.r][placeCell.c] = unlockedTiles[placeIndex];
        }
        if (ppFindCollisionPair(newGrid)) {
            applyGrid(newGrid);
            return true;
        }
    }
    var adjacent = [];
    for (var scanRow = 0; scanRow < rows; scanRow++) {
        for (var scanCol = 0; scanCol < cols; scanCol++) {
            var scanKey = scanRow + ':' + scanCol;
            var scanLocked = !!lockedMap[scanKey];
            if (scanCol + 1 < cols) {
                var rightKey = scanRow + ':' + (scanCol + 1);
                var rightLocked = !!lockedMap[rightKey];
                if (!scanLocked || !rightLocked) {
                    adjacent.push({
                        a: {r: scanRow, c: scanCol},
                        b: {r: scanRow, c: scanCol + 1},
                        aLocked: scanLocked,
                        bLocked: rightLocked
                    });
                }
            }
            if (scanRow + 1 < rows) {
                var downKey = (scanRow + 1) + ':' + scanCol;
                var downLocked = !!lockedMap[downKey];
                if (!scanLocked || !downLocked) {
                    adjacent.push({
                        a: {r: scanRow, c: scanCol},
                        b: {r: scanRow + 1, c: scanCol},
                        aLocked: scanLocked,
                        bLocked: downLocked
                    });
                }
            }
        }
    }
    ppShuffleList(adjacent, random);
    for (var adjacentIndex = 0; adjacentIndex < adjacent.length; adjacentIndex++) {
        var pair = adjacent[adjacentIndex];
        var targetSlots = [];
        var targetCodes = [];
        var remainingCodes = unlockedCodes.slice();
        if (pair.aLocked || pair.bLocked) {
            var lockedCellKey = pair.aLocked ? (pair.a.r + ':' + pair.a.c) : (pair.b.r + ':' + pair.b.c);
            var lockedTile = lockedTilesByKey[lockedCellKey];
            var twinIndex = remainingCodes.indexOf(lockedTile.code);
            if (twinIndex < 0) {
                continue;
            }
            remainingCodes.splice(twinIndex, 1);
            targetSlots.push(pair.aLocked ? pair.b : pair.a);
            targetCodes.push(lockedTile.code);
        } else {
            var counts = {};
            for (var countIndex = 0; countIndex < remainingCodes.length; countIndex++) {
                var countCode = remainingCodes[countIndex];
                counts[countCode] = (counts[countCode] || 0) + 1;
            }
            var codeKeys = Object.keys(counts);
            ppShuffleList(codeKeys, random);
            var pairCode = null;
            for (var keyIndex = 0; keyIndex < codeKeys.length; keyIndex++) {
                if (counts[codeKeys[keyIndex]] >= 2) {
                    pairCode = Number(codeKeys[keyIndex]);
                    break;
                }
            }
            if (pairCode === null) {
                continue;
            }
            var filtered = [];
            var skipped = 0;
            for (var filterIndex = 0; filterIndex < remainingCodes.length; filterIndex++) {
                if (remainingCodes[filterIndex] === pairCode && skipped < 2) {
                    skipped++;
                    continue;
                }
                filtered.push(remainingCodes[filterIndex]);
            }
            remainingCodes = filtered;
            targetSlots.push(pair.a, pair.b);
            targetCodes.push(pairCode, pairCode);
        }
        ppShuffleList(remainingCodes, random);
        var tilesPool = unlockedTiles.slice();
        ppShuffleList(tilesPool, random);
        var builtGrid = ppEmptyGrid(rows, cols);
        for (var fillLocked = 0; fillLocked < lockedCells.length; fillLocked++) {
            var fillLockedCell = lockedCells[fillLocked];
            builtGrid[fillLockedCell.r][fillLockedCell.c] = fillLockedCell.tile;
        }
        var tileCursor = 0;
        var usedSlots = {};
        for (var targetIndex = 0; targetIndex < targetSlots.length; targetIndex++) {
            var slot = targetSlots[targetIndex];
            var targetTile = tilesPool[tileCursor++];
            targetTile.code = targetCodes[targetIndex];
            builtGrid[slot.r][slot.c] = targetTile;
            usedSlots[slot.r + ':' + slot.c] = true;
        }
        var freeCells = [];
        for (var freeIndex = 0; freeIndex < availableCells.length; freeIndex++) {
            var freeCell = availableCells[freeIndex];
            if (!usedSlots[freeCell.r + ':' + freeCell.c]) {
                freeCells.push(freeCell);
            }
        }
        ppShuffleList(freeCells, random);
        var restCodeIndex = 0;
        var freeCursor = 0;
        for (; tileCursor < tilesPool.length; tileCursor++) {
            var restTile = tilesPool[tileCursor];
            restTile.code = remainingCodes[restCodeIndex++];
            var fillCell = freeCells[freeCursor++];
            builtGrid[fillCell.r][fillCell.c] = restTile;
        }
        if (ppFindCollisionPair(builtGrid)) {
            applyGrid(builtGrid);
            return true;
        }
    }
    for (var restoreIndex = 0; restoreIndex < unlockedTiles.length; restoreIndex++) {
        unlockedTiles[restoreIndex].code = unlockedCodes[restoreIndex];
    }
    return false;
}
function ppDeal(level, rng) {
    var random = rng || Math.random;
    var lv = Math.max(1, Math.floor(Number(level) || 1));
    var config = ppLevelConfig(lv);
    var lastGrid = null;
    for (var attempt = 0; attempt < 120; attempt++) {
        var grid = ppEmptyGrid(config.rows, config.cols);
        var kindPool = [];
        for (var code = 0; code <= PP_MAX_KIND; code++) {
            kindPool.push(code);
        }
        ppShuffleList(kindPool, random);
        var chosenCodes = kindPool.slice(0, config.pairs);
        var tiles = [];
        var nextTileId = 1;
        for (var pairIndex = 0; pairIndex < chosenCodes.length; pairIndex++) {
            tiles.push({id: nextTileId++, code: chosenCodes[pairIndex], locked: false});
            tiles.push({id: nextTileId++, code: chosenCodes[pairIndex], locked: false});
        }
        ppShuffleList(tiles, random);
        var cells = [];
        for (var cellRow = 0; cellRow < config.rows; cellRow++) {
            for (var cellCol = 0; cellCol < config.cols; cellCol++) {
                cells.push({r: cellRow, c: cellCol});
            }
        }
        ppShuffleList(cells, random);
        for (var placeIndex = 0; placeIndex < tiles.length; placeIndex++) {
            grid[cells[placeIndex].r][cells[placeIndex].c] = tiles[placeIndex];
        }
        if (config.locked > 0) {
            var lockCodes = chosenCodes.slice();
            ppShuffleList(lockCodes, random);
            var lockTotal = Math.min(config.locked, lockCodes.length);
            for (var lockIndex = 0; lockIndex < lockTotal; lockIndex++) {
                var lockCode = lockCodes[lockIndex];
                var copies = [];
                for (var scanRow = 0; scanRow < config.rows; scanRow++) {
                    for (var scanCol = 0; scanCol < config.cols; scanCol++) {
                        var found = grid[scanRow][scanCol];
                        if (found && found.code === lockCode) {
                            copies.push(found);
                        }
                    }
                }
                if (copies.length === 2) {
                    copies[Math.floor(random() * 2)].locked = true;
                }
            }
        }
        if (ppFindCollisionPair(grid)) {
            return {
                level: lv,
                rows: config.rows,
                cols: config.cols,
                grid: grid,
                stepsLeft: config.steps,
                pairs: config.pairs
            };
        }
        lastGrid = grid;
    }
    if (lastGrid) {
        ppShuffle(lastGrid, random);
        return {
            level: lv,
            rows: config.rows,
            cols: config.cols,
            grid: lastGrid,
            stepsLeft: config.steps,
            pairs: config.pairs
        };
    }
    return null;
}

/* ============================ 界面状态 ============================ */
function setPpTip(text) {
    var el = $('ppTip');
    if (el) {
        el.textContent = text || '';
    }
}

function ppSnapshot() {
    var copy = [];
    for (var rowIndex = 0; rowIndex < PP.grid.length; rowIndex++) {
        var source = PP.grid[rowIndex];
        var row = [];
        for (var colIndex = 0; colIndex < source.length; colIndex++) {
            var tile = source[colIndex];
            row.push(tile ? {id: tile.id, code: tile.code, locked: tile.locked} : null);
        }
        copy.push(row);
    }
    return {grid: copy, stepsLeft: PP.stepsLeft, clearedPairs: PP.clearedPairs};
}

function ppStepX() {
    return PP.tileW + PP.gap;
}

function ppStepY() {
    return PP.tileH + PP.gap;
}

function ppCellTranslate(rowIndex, colIndex) {
    var posX = colIndex * ppStepX();
    var posY = rowIndex * ppStepY();
    return 'translate3d(' + posX.toFixed(1) + 'px,' + posY.toFixed(1) + 'px,0)';
}

function ppOffsetTranslate(rowIndex, colIndex, offsetX, offsetY) {
    var posX = colIndex * ppStepX() + offsetX;
    var posY = rowIndex * ppStepY() + offsetY;
    return 'translate3d(' + posX.toFixed(1) + 'px,' + posY.toFixed(1) + 'px,0)';
}

function ppTileNode(tileId) {
    var board = $('ppBoard');
    if (!board) {
        return null;
    }
    return board.querySelector('.pp-tile[data-id="' + tileId + '"]');
}

function ppCodeTitle(code) {
    if (code < 34) {
        return tileName(code);
    }
    if (code <= 37) {
        return PP_SEASON_TEXTS[code - 34] + '季';
    }
    return PP_FLOWER_TEXTS[code - 38] + '牌';
}

function ppFaceHtml(code) {
    if (code < 34) {
        return faceHTML(code);
    }
    var text;
    var kind;
    var color;
    if (code <= 37) {
        text = PP_SEASON_TEXTS[code - 34];
        kind = 'season';
        color = PP_SEASON_COLORS[code - 34];
    } else {
        text = PP_FLOWER_TEXTS[code - 38];
        kind = 'flower';
        color = PP_FLOWER_COLORS[code - 38];
    }
    return '<span class="pp-glyph ' + kind + '" style="color:' + color + '">' + text + '</span>';
}

function ppTileHtml(tile) {
    var label = ppCodeTitle(tile.code);
    var lock = tile.locked ? '<span class="pp-lock" aria-label="锁牌">锁</span>' : '';
    return '<div class="pp-tile' + (tile.locked ? ' locked' : '') + '" data-id="' + tile.id + '" title="' + label + '">'
        + '<div class="tile">' + ppFaceHtml(tile.code) + '</div>' + lock + '</div>';
}

function ppApplyLayout(force) {
    var wrap = $('ppBoardWrap');
    var board = $('ppBoard');
    if (!wrap || !board || !PP.rows || !PP.cols) {
        return;
    }
    var availW = wrap.clientWidth - 16;
    var availH = wrap.clientHeight - 12;
    if (availW <= 0 || availH <= 0) {
        return;
    }
    var gap = 4;
    var widthLimit = (availW - gap * (PP.cols - 1)) / PP.cols;
    var heightLimit = ((availH - gap * (PP.rows - 1)) / PP.rows) / PP_TILE_RATIO;
    var tileW = Math.floor(Math.min(widthLimit, heightLimit));
    if (tileW < 12) {
        tileW = 12;
    }
    var tileH = Math.floor(tileW * PP_TILE_RATIO);
    if (!force && tileW === PP.tileW && tileH === PP.tileH && gap === PP.gap) {
        return;
    }
    PP.tileW = tileW;
    PP.tileH = tileH;
    PP.gap = gap;
    board.style.setProperty('--pp-tile-w', tileW + 'px');
    board.style.setProperty('--pp-tile-h', tileH + 'px');
    board.style.setProperty('--pp-glyph', Math.max(10, Math.round(tileH * 0.48)) + 'px');
    board.style.width = (PP.cols * tileW + (PP.cols - 1) * gap) + 'px';
    board.style.height = (PP.rows * tileH + (PP.rows - 1) * gap) + 'px';
    for (var rowIndex = 0; rowIndex < PP.rows; rowIndex++) {
        for (var colIndex = 0; colIndex < PP.cols; colIndex++) {
            var tile = PP.grid[rowIndex] && PP.grid[rowIndex][colIndex];
            if (!tile) {
                continue;
            }
            var node = ppTileNode(tile.id);
            if (node && !node.classList.contains('dragging')) {
                node.style.transform = ppCellTranslate(rowIndex, colIndex);
            }
        }
    }
}

function ppRenderBoard() {
    var board = $('ppBoard');
    if (!board) {
        return;
    }
    var html = '';
    for (var rowIndex = 0; rowIndex < PP.rows; rowIndex++) {
        for (var colIndex = 0; colIndex < PP.cols; colIndex++) {
            var tile = PP.grid[rowIndex] && PP.grid[rowIndex][colIndex];
            if (tile) {
                html += ppTileHtml(tile);
            }
        }
    }
    board.innerHTML = html;
    ppApplyLayout(true);
}

function renderPpHud() {
    var levelEl = $('ppLevel');
    var leftEl = $('ppLeft');
    var stepsEl = $('ppSteps');
    if (levelEl) {
        levelEl.textContent = String(PP.level);
    }
    if (leftEl) {
        leftEl.textContent = String(PP.left);
    }
    if (stepsEl) {
        stepsEl.textContent = String(Math.max(0, PP.stepsLeft));
    }
    var hintBtn = $('btnPpHint');
    if (hintBtn) {
        hintBtn.textContent = '提示 ×' + PP.hints;
        hintBtn.disabled = !PP.running || PP.finished || PP.busy || PP.hints <= 0;
    }
    var shuffleBtn = $('btnPpShuffle');
    if (shuffleBtn) {
        shuffleBtn.textContent = '洗牌 ×' + PP.shuffles;
        shuffleBtn.disabled = !PP.running || PP.finished || PP.busy || PP.shuffles <= 0;
    }
    var undoBtn = $('btnPpUndo');
    if (undoBtn) {
        undoBtn.disabled = !PP.running || PP.finished || PP.busy || !PP.history.length;
    }
}

function ppClearHintClasses() {
    if (PP.hintTimer) {
        clearTimeout(PP.hintTimer);
        PP.hintTimer = null;
    }
    var board = $('ppBoard');
    if (!board) {
        return;
    }
    var hinted = board.querySelectorAll('.pp-tile.hint');
    for (var index = 0; index < hinted.length; index++) {
        hinted[index].classList.remove('hint');
    }
}

function ppMarkHintCell(cell) {
    var tile = PP.grid[cell.r] && PP.grid[cell.r][cell.c];
    if (!tile) {
        return;
    }
    var node = ppTileNode(tile.id);
    if (node) {
        node.classList.add('hint');
    }
}

function ppShakeTile(tileId) {
    var node = ppTileNode(tileId);
    if (!node) {
        return;
    }
    node.classList.remove('nope');
    void node.offsetWidth;
    node.classList.add('nope');
    var roundId = PP.roundId;
    setTimeout(function () {
        if (roundId !== PP.roundId) {
            return;
        }
        var still = ppTileNode(tileId);
        if (still) {
            still.classList.remove('nope');
        }
    }, 320);
}

function ppCancelPointer(resetTransform) {
    var pointer = PP.pointer;
    if (!pointer) {
        return;
    }
    PP.pointer = null;
    if (pointer.el) {
        pointer.el.classList.remove('dragging');
        if (resetTransform) {
            pointer.el.style.transform = ppCellTranslate(pointer.fromRow, pointer.fromCol);
        }
    }
}

/* ============================ 操作 ============================ */
function usePpHint() {
    var pair = ppFindCollisionPair(PP.grid);
    if (!pair) {
        setPpTip(PP.shuffles > 0 ? '现在没有能直接撞上的同牌，点「洗牌」换一换' : '现在没有能直接撞上的同牌了，挪一挪试试');
        return;
    }
    ppClearHintClasses();
    PP.hints -= 1;
    ppMarkHintCell(pair.a);
    ppMarkHintCell(pair.b);
    renderPpHud();
    setPpTip('提示：这两张在同一行/列且中间没牌，拖一张撞过去');
    var roundId = PP.roundId;
    PP.hintTimer = setTimeout(function () {
        if (roundId !== PP.roundId) {
            return;
        }
        ppClearHintClasses();
    }, 2300);
}

function usePpShuffle() {
    ppClearHintClasses();
    var snapshot = ppSnapshot();
    if (!ppShuffle(PP.grid)) {
        setPpTip('现在没法洗牌');
        return;
    }
    PP.history.push(snapshot);
    PP.shuffles -= 1;
    PP.pointer = null;
    ppRenderBoard();
    renderPpHud();
    setPpTip('盘面重新洗过了，保证有一对能撞');
}

function usePpUndo() {
    if (!PP.history.length) {
        return;
    }
    ppClearHintClasses();
    var snapshot = PP.history.pop();
    PP.grid = snapshot.grid;
    PP.stepsLeft = snapshot.stepsLeft;
    PP.clearedPairs = snapshot.clearedPairs;
    PP.left = ppCountTiles(PP.grid);
    PP.pointer = null;
    PP.busy = false;
    ppRenderBoard();
    renderPpHud();
    setPpTip('撤回上一步');
}

function ppMoveTile(tileId, dir) {
    var found = ppFindTilePos(PP.grid, tileId);
    if (!found) {
        return;
    }
    var node = ppTileNode(tileId);
    var plan = ppPlanSlide(PP.grid, found.r, found.c, dir);
    if (!plan.ok) {
        if (node) {
            node.style.transform = ppCellTranslate(found.r, found.c);
        }
        if (plan.reason === 'locked') {
            setPpTip('这张牌被锁链锁住了，不能拖');
        } else {
            setPpTip('这个方向动不了，换一边滑试试');
        }
        return;
    }
    ppClearHintClasses();
    PP.history.push(ppSnapshot());
    PP.busy = true;
    var roundId = PP.roundId;
    if (plan.collision) {
        var blockerNode = ppTileNode(plan.blockerId);
        ppApplyPlan(PP.grid, plan);
        PP.left -= 2;
        PP.clearedPairs += 1;
        PP.stepsLeft -= 1;
        if (node) {
            node.style.transform = ppCellTranslate(plan.to.r, plan.to.c);
        }
        setPpTip('撞上了，消掉一对！');
        renderPpHud();
        var beforeFlip = plan.moved ? PP_SLIDE_MS : 0;
        setTimeout(function () {
            if (roundId !== PP.roundId) {
                return;
            }
            if (node) {
                node.classList.add('flip');
            }
            if (blockerNode) {
                blockerNode.classList.add('flip');
            }
        }, beforeFlip);
        setTimeout(function () {
            if (roundId !== PP.roundId) {
                return;
            }
            if (node) {
                node.classList.add('gone');
            }
            if (blockerNode) {
                blockerNode.classList.add('gone');
            }
        }, beforeFlip + PP_FLIP_MS);
        setTimeout(function () {
            if (roundId !== PP.roundId) {
                return;
            }
            if (node && node.parentNode) {
                node.parentNode.removeChild(node);
            }
            if (blockerNode && blockerNode.parentNode) {
                blockerNode.parentNode.removeChild(blockerNode);
            }
            PP.busy = false;
            renderPpHud();
            if (PP.left <= 0) {
                finishPengPengGame(true);
                return;
            }
            if (PP.stepsLeft <= 0) {
                finishPengPengGame(false);
                return;
            }
            if (!ppFindCollisionPair(PP.grid)) {
                setPpTip(PP.shuffles > 0 ? '现在没有能直接撞上的同牌，点「洗牌」换一换' : '现在没有能直接撞上的同牌了，挪一挪或者重开本关');
            }
        }, beforeFlip + PP_FLIP_MS + PP_FADE_MS);
        return;
    }
    ppApplyPlan(PP.grid, plan);
    PP.stepsLeft -= 1;
    if (node) {
        node.style.transform = ppCellTranslate(plan.to.r, plan.to.c);
    }
    setPpTip('滑到位了');
    renderPpHud();
    setTimeout(function () {
        if (roundId !== PP.roundId) {
            return;
        }
        PP.busy = false;
        renderPpHud();
        if (PP.stepsLeft <= 0) {
            finishPengPengGame(false);
        }
    }, PP_SLIDE_MS);
}

/* ============================ 拖拽手势 ============================ */
function ppOnPointerDown(event) {
    if (!PP.running || PP.finished || PP.busy || PP.pointer) {
        return;
    }
    if (event.pointerType === 'mouse' && event.button !== 0) {
        return;
    }
    var board = $('ppBoard');
    var node = event.target;
    while (node && node !== board && !(node.classList && node.classList.contains('pp-tile'))) {
        node = node.parentNode;
    }
    if (!node || node === board || !node.classList.contains('pp-tile')) {
        return;
    }
    var tileId = parseInt(node.getAttribute('data-id'), 10);
    if (isNaN(tileId)) {
        return;
    }
    var found = ppFindTilePos(PP.grid, tileId);
    if (!found) {
        return;
    }
    if (found.tile.locked) {
        setPpTip('这张牌被锁链锁住了，要让另一张同牌撞过来才能消');
        ppShakeTile(tileId);
        return;
    }
    event.preventDefault();
    PP.pointer = {
        id: tileId,
        pointerId: event.pointerId,
        startX: event.clientX,
        startY: event.clientY,
        axis: null,
        el: node,
        fromRow: found.r,
        fromCol: found.c
    };
    if (node.setPointerCapture && event.pointerId != null) {
        try {
            node.setPointerCapture(event.pointerId);
        } catch (err) {
            /* 忽略个别 WebView 的 pointerCapture 异常 */
        }
    }
}

function ppOnPointerMove(event) {
    var pointer = PP.pointer;
    if (!pointer) {
        return;
    }
    if (pointer.pointerId != null && event.pointerId != null && event.pointerId !== pointer.pointerId) {
        return;
    }
    var dx = event.clientX - pointer.startX;
    var dy = event.clientY - pointer.startY;
    if (!pointer.axis) {
        if (Math.abs(dx) < 7 && Math.abs(dy) < 7) {
            return;
        }
        pointer.axis = Math.abs(dx) >= Math.abs(dy) ? 'x' : 'y';
        pointer.el.classList.add('dragging');
    }
    if (event.cancelable) {
        event.preventDefault();
    }
    if (pointer.axis === 'x') {
        var dirX = dx >= 0 ? 'right' : 'left';
        var maxX = ppFreeSteps(PP.grid, pointer.fromRow, pointer.fromCol, dirX) * ppStepX();
        var offsetX = Math.max(-maxX, Math.min(maxX, dx));
        pointer.el.style.transform = ppOffsetTranslate(pointer.fromRow, pointer.fromCol, offsetX, 0);
    } else {
        var dirY = dy >= 0 ? 'down' : 'up';
        var maxY = ppFreeSteps(PP.grid, pointer.fromRow, pointer.fromCol, dirY) * ppStepY();
        var offsetY = Math.max(-maxY, Math.min(maxY, dy));
        pointer.el.style.transform = ppOffsetTranslate(pointer.fromRow, pointer.fromCol, 0, offsetY);
    }
}

function ppOnPointerUp(event) {
    var pointer = PP.pointer;
    if (!pointer) {
        return;
    }
    if (pointer.pointerId != null && event.pointerId != null && event.pointerId !== pointer.pointerId) {
        return;
    }
    PP.pointer = null;
    var dx = event.clientX - pointer.startX;
    var dy = event.clientY - pointer.startY;
    pointer.el.classList.remove('dragging');
    if (!pointer.axis || (Math.abs(dx) < 10 && Math.abs(dy) < 10)) {
        pointer.el.style.transform = ppCellTranslate(pointer.fromRow, pointer.fromCol);
        return;
    }
    var dir = pointer.axis === 'x' ? (dx >= 0 ? 'right' : 'left') : (dy >= 0 ? 'down' : 'up');
    void pointer.el.offsetWidth;
    ppMoveTile(pointer.id, dir);
}

function ppOnPointerCancel(event) {
    var pointer = PP.pointer;
    if (!pointer) {
        return;
    }
    if (pointer.pointerId != null && event.pointerId != null && event.pointerId !== pointer.pointerId) {
        return;
    }
    ppCancelPointer(true);
}

/* ============================ 开局 / 结算 / 进出 ============================ */
function newPengPengGame() {
    if (!$('pengpeng') || $('pengpeng').classList.contains('hidden')) {
        return;
    }
    PP.roundId += 1;
    ppCancelPointer(true);
    ppClearHintClasses();
    var level = Math.max(1, Math.floor(Number(PP.level) || 1));
    var dealt = ppDeal(level);
    if (!dealt) {
        setPpTip('发牌失败，请重试');
        return;
    }
    PP.level = dealt.level;
    PP.rows = dealt.rows;
    PP.cols = dealt.cols;
    PP.grid = dealt.grid;
    PP.left = ppCountTiles(PP.grid);
    PP.clearedPairs = 0;
    PP.stepsLeft = dealt.stepsLeft;
    PP.startSteps = dealt.stepsLeft;
    PP.hints = PP_HINT_TIMES;
    PP.shuffles = PP_SHUFFLE_TIMES;
    PP.history = [];
    PP.pointer = null;
    PP.tileW = 0;
    PP.tileH = 0;
    PP.busy = false;
    PP.finished = false;
    PP.running = true;
    hide($('ppEnd'));
    ppRenderBoard();
    renderPpHud();
    setPpTip(PP.level >= 3 ? '拖动牌滑到尽头或挡住；撞上同款就消，带锁的牌要等另一张同牌来撞' : '拖动牌沿行或列滑到尽头或挡住；撞上同款就一起消掉');
    var roundId = PP.roundId;
    setTimeout(function () {
        if (roundId !== PP.roundId || !PP.running) {
            return;
        }
        if (!PP.tileW) {
            ppApplyLayout(true);
        }
    }, 60);
}

function finishPengPengGame(won) {
    if (PP.finished) {
        return;
    }
    PP.finished = true;
    PP.running = false;
    PP.busy = false;
    ppCancelPointer(true);
    ppClearHintClasses();
    renderPpHud();
    var title = $('ppEndTitle');
    var stats = $('ppEndStats');
    var reward = $('ppEndReward');
    if (title) {
        title.textContent = won ? ('第 ' + PP.level + ' 关通关！') : '步数用完了';
    }
    if (stats) {
        if (won) {
            stats.textContent = '用了 ' + (PP.startSteps - PP.stepsLeft) + ' 步 · 剩余 ' + PP.stepsLeft + ' 步';
        } else {
            stats.textContent = '这一关消掉 ' + PP.clearedPairs + ' 对，还剩 ' + Math.floor(PP.left / 2) + ' 对牌';
        }
    }
    if (reward) {
        if (won) {
            reward.textContent = PP.level < 3 ? '下一关牌更多，继续挑战' : '越往后锁牌越多，先拆堵路的牌';
        } else {
            reward.textContent = '步数用完了，调整路线再试一次';
        }
    }
    var nextBtn = $('btnPpNext');
    if (nextBtn) {
        nextBtn.classList.toggle('hidden', !won);
    }
    show($('ppEnd'));
}

function openPengPengGame() {
    showScreen('pengpeng');
    PP.level = Math.max(1, Math.floor(Number(PP.level) || 1));
    newPengPengGame();
}

function closePengPengGame() {
    PP.roundId += 1;
    PP.running = false;
    PP.finished = false;
    PP.busy = false;
    ppCancelPointer(false);
    PP.pointer = null;
    ppClearHintClasses();
    hide($('ppEnd'));
    showScreen('home');
}

function ppOnResize() {
    var screen = $('pengpeng');
    if (!screen || screen.classList.contains('hidden') || !PP.rows) {
        return;
    }
    ppCancelPointer(true);
    ppApplyLayout(true);
}

function initPengPeng() {
    var pickBtn = $('btnPickPengpeng');
    if (pickBtn) {
        pickBtn.addEventListener('click', function () {
            if (typeof closeLinkPicker === 'function') {
                closeLinkPicker();
            }
            openPengPengGame();
        });
    }
    var board = $('ppBoard');
    if (board) {
        board.addEventListener('pointerdown', ppOnPointerDown);
    }
    window.addEventListener('pointermove', ppOnPointerMove, {passive: false});
    window.addEventListener('pointerup', ppOnPointerUp);
    window.addEventListener('pointercancel', ppOnPointerCancel);
    window.addEventListener('resize', ppOnResize);

    var hintBtn = $('btnPpHint');
    if (hintBtn) {
        hintBtn.addEventListener('click', function () {
            if (!PP.running || PP.finished || PP.busy) {
                return;
            }
            if (PP.hints <= 0) {
                setPpTip('提示次数用完了');
                return;
            }
            usePpHint();
        });
    }
    var shuffleBtn = $('btnPpShuffle');
    if (shuffleBtn) {
        shuffleBtn.addEventListener('click', function () {
            if (!PP.running || PP.finished || PP.busy) {
                return;
            }
            if (PP.shuffles <= 0) {
                setPpTip('洗牌次数用完了');
                return;
            }
            usePpShuffle();
        });
    }
    var undoBtn = $('btnPpUndo');
    if (undoBtn) {
        undoBtn.addEventListener('click', function () {
            if (!PP.running || PP.finished || PP.busy) {
                return;
            }
            if (!PP.history.length) {
                setPpTip('还没有可以撤销的步骤');
                return;
            }
            usePpUndo();
        });
    }
    var backBtn = $('btnPpBack');
    if (backBtn) {
        backBtn.addEventListener('click', closePengPengGame);
    }
    var homeBtn = $('btnPpHome');
    if (homeBtn) {
        homeBtn.addEventListener('click', closePengPengGame);
    }
    var againBtn = $('btnPpAgain');
    if (againBtn) {
        againBtn.addEventListener('click', function () {
            newPengPengGame();
        });
    }
    var nextBtn = $('btnPpNext');
    if (nextBtn) {
        nextBtn.addEventListener('click', function () {
            PP.level += 1;
            newPengPengGame();
        });
    }
}