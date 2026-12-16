/**
 * 麻将接龙（Mahjong Solitaire）纯逻辑单测。
 *
 * <p>覆盖：三种 144 张形状的层数与坐标唯一性、自由牌判定（压住 / 左右夹住）、
 * 花牌与季牌互配规则、发牌张数与可消对、洗牌保证有对可消且不丢牌。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load } from './harness.mjs';

const ctx = load('screens/solitaire.js');
const {
    solBuildShape,
    solBounds,
    solSameKind,
    solPairPool,
    solTileFree,
    solFindFreePair,
    solDeal,
    solShuffleActive
} = ctx;

test('三种形状都是 144 张牌，坐标不重复', () => {
    for (const shape of ['turtle', 'pyramid', 'castle']) {
        const positions = solBuildShape(shape);
        assert.equal(positions.length, 144, shape);
        const keys = new Set(positions.map((pos) => pos.z + ':' + pos.x + ':' + pos.y));
        assert.equal(keys.size, 144, shape + ' 坐标有重复');
    }
});

test('经典乌龟阵五层 87 / 36 / 16 / 4 / 1', () => {
    const positions = solBuildShape('turtle');
    const counts = {};
    for (const pos of positions) {
        counts[pos.z] = (counts[pos.z] || 0) + 1;
    }
    assert.deepEqual(counts, {0: 87, 1: 36, 2: 16, 3: 4, 4: 1});
    const bounds = solBounds(positions.map((pos) => ({...pos, code: 0, removed: false})));
    assert.equal(bounds.columns, 14);
    assert.equal(bounds.rows, 8);
});

test('配对规则：同牌可消，花牌组内互配、季牌组内互配，花和季不能互配', () => {
    assert.equal(solSameKind(0, 0), true);
    assert.equal(solSameKind(0, 1), false);
    assert.equal(solSameKind(34, 37), true);   // 春 / 冬
    assert.equal(solSameKind(38, 41), true);   // 梅 / 菊
    assert.equal(solSameKind(34, 38), false);  // 季不能配花
    assert.equal(solSameKind(33, 34), false);
});

test('72 对牌池：普通牌 34 种各 2 对 + 季牌 4 张 + 花牌 4 张', () => {
    const pool = solPairPool();
    assert.equal(pool.length, 72);
    const counts = {};
    for (const pair of pool) {
        assert.equal(pair.length, 2);
        assert.equal(solSameKind(pair[0], pair[1]), true);
        for (const code of pair) {
            counts[code] = (counts[code] || 0) + 1;
        }
    }
    for (let code = 0; code < 34; code++) {
        assert.equal(counts[code], 4, '普通牌 ' + code);
    }
    for (let code = 34; code <= 41; code++) {
        assert.equal(counts[code], 1, '花季牌 ' + code);
    }
});

test('自由牌：顶层单张自由；被上层压住的不能点；左右夹住的不能点', () => {
    const positions = solBuildShape('turtle').map((pos) => ({...pos, code: 0, removed: false}));
    const topIndex = positions.findIndex((pos) => pos.z === 4);
    assert.equal(solTileFree(positions, topIndex), true);
    // 顶层正下方那张 4×4 层的牌被压住
    const coveredIndex = positions.findIndex((pos) => pos.z === 3 && pos.x === 10 && pos.y === 6);
    assert.equal(solTileFree(positions, coveredIndex), false);
    // 左侧伸出去的那张头牌：左边空着，算自由
    const headIndex = positions.findIndex((pos) => pos.z === 0 && pos.x === -2 && pos.y === 7);
    assert.equal(solTileFree(positions, headIndex), true);

    // 同一层三张横排：中间那张左右都被夹住
    const row = [
        {x: 0, y: 0, z: 0, code: 0, removed: false},
        {x: 2, y: 0, z: 0, code: 0, removed: false},
        {x: 4, y: 0, z: 0, code: 0, removed: false}
    ];
    assert.equal(solTileFree(row, 0), true);
    assert.equal(solTileFree(row, 1), false);
    assert.equal(solTileFree(row, 2), true);
});

test('发牌：每种形状 144 张、牌码数量正确、开局至少有一对可消', () => {
    for (const shape of ['turtle', 'pyramid', 'castle']) {
        const tiles = solDeal(shape);
        assert.equal(tiles.length, 144);
        assert.equal(tiles.filter((tile) => tile.removed).length, 0);
        const counts = {};
        for (const tile of tiles) {
            counts[tile.code] = (counts[tile.code] || 0) + 1;
        }
        for (let code = 0; code < 34; code++) {
            assert.equal(counts[code], 4, shape + ' 牌码 ' + code);
        }
        for (let code = 34; code <= 41; code++) {
            assert.equal(counts[code], 1, shape + ' 花季牌 ' + code);
        }
        assert.ok(solFindFreePair(tiles), shape + ' 开局必须有可消的一对');
    }
});

test('洗牌：保留剩余牌码、不改形状，并且洗完一定有自由牌可消', () => {
    const tiles = solDeal('turtle');
    // 先按自由对随便消掉一些，腾出剩余残局
    for (let step = 0; step < 18; step++) {
        const pair = solFindFreePair(tiles);
        if (!pair) {
            break;
        }
        tiles[pair[0]].removed = true;
        tiles[pair[1]].removed = true;
    }
    const before = [];
    for (const tile of tiles) {
        if (!tile.removed) {
            before.push(tile.code);
        }
    }
    before.sort((left, right) => left - right);
    assert.equal(solShuffleActive(tiles), true);
    const after = [];
    for (const tile of tiles) {
        if (!tile.removed) {
            after.push(tile.code);
        }
    }
    after.sort((left, right) => left - right);
    assert.deepEqual(after, before);
    assert.ok(solFindFreePair(tiles), '洗完后必须有可消的一对');
});