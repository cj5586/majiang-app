/**
 * 连连看的寻路与占位（O-23 第三条）。
 *
 * <p>linkFindPath 是纯函数：吃 6×23 的牌码棋盘，吐一条「拐点不超过两个」的路线。
 * 这里只钉规则边界——直连、一拐、两拐、被挡死、边界外绕行。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load, emptyBoard } from './harness.mjs';

const ctx = load('screens/link.js');
const { linkOccupancy, linkFindPath, LINK_ROWS, LINK_COLS, LINK_PAD } = ctx;

test('占位表：棋盘外多一圈 pad，尺寸 8×25，最外圈永远是空', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    board[0][0] = 7;
    const occ = linkOccupancy(board);
    assert.equal(occ.length, LINK_ROWS + LINK_PAD * 2);
    assert.equal(occ[0].length, LINK_COLS + LINK_PAD * 2);
    assert.equal(occ[LINK_PAD][LINK_PAD], 1);
    assert.equal(occ[0][0], 0);
});

test('左右相邻的两张同牌：直连', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    board[2][3] = 11;
    board[2][4] = 11;
    const path = linkFindPath(board, 2, 3, 2, 4);
    assert.ok(path, '相邻必须能连');
    // 返回的是 padded 坐标：起点 (3,4)、终点 (3,5)。
    // vm 里造的数组原型来自另一个 realm，deepStrictEqual 会判不等，这里逐个数比
    const head = path[0], tail = path[path.length - 1];
    assert.equal(head[0], 2 + LINK_PAD);
    assert.equal(head[1], 3 + LINK_PAD);
    assert.equal(tail[0], 2 + LINK_PAD);
    assert.equal(tail[1], 4 + LINK_PAD);
});

test('中间隔一张牌、从外面绕：一个拐点连上', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    board[3][5] = 9;
    board[3][9] = 9;
    board[3][6] = 1;   // 挡在中间
    board[3][7] = 1;
    board[3][8] = 1;
    // 从上面那一行绕过去：两拐（上、右、下）
    const path = linkFindPath(board, 3, 5, 3, 9);
    assert.ok(path, '外面有空行就能连');
});

test('被整行整列挡死：连不上', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    // 把两块牌分别封在各自的 1×1 里：四周全填满
    board[1][1] = 5;
    board[0][1] = 1; board[2][1] = 1; board[1][0] = 1; board[1][2] = 1;
    board[4][4] = 5;
    board[3][4] = 1; board[5][4] = 1; board[4][3] = 1; board[4][5] = 1;
    assert.equal(linkFindPath(board, 1, 1, 4, 4), null);
});

test('起点终点是同一张牌：不崩，给一条路线或 null', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    board[0][0] = 3;
    assert.doesNotThrow(() => linkFindPath(board, 0, 0, 0, 0));
});

test('两个拐点以内禁止再多：绕三拐的构型连不上', () => {
    const board = emptyBoard(LINK_ROWS, LINK_COLS);
    // 用墙围出一个「凹」字：两张牌在同一个死胡同的两侧，只能靠三次转向才出得去
    board[2][2] = 6;
    board[2][8] = 6;
    // 第 1、3 行与两侧各封一段，留出的唯一通道需要三次拐弯
    for (let c = 1; c <= 9; c++) { board[1][c] = 1; }
    for (let c = 2; c <= 8; c++) { board[3][c] = 1; }
    board[2][5] = 1;   // 中间也堵上，只能往上或往下，都撞墙
    assert.equal(linkFindPath(board, 2, 2, 2, 8), null);
});
