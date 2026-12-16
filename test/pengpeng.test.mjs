/**
 * 麻将碰碰消（滑动连线）纯逻辑单测。
 *
 * <p>覆盖：关卡配置、发牌牌池/锁牌/开局有对、滑到尽头、被不同牌挡住、
 * 同牌隔空碰撞、紧邻碰撞、锁牌不可拖但可被同牌撞开、提示对判定、洗牌保牌且保证有对可撞。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load, emptyBoard } from './harness.mjs';

const ctx = load('screens/pengpeng.js');
const {
    ppLevelConfig,
    ppDeal,
    ppPlanSlide,
    ppApplyPlan,
    ppFreeSteps,
    ppFindCollisionPair,
    ppShuffle,
    ppCountTiles
} = ctx;

function plain(value) {
    return JSON.parse(JSON.stringify(value));
}

function seeded(seed) {
    let state = seed >>> 0;
    return function () {
        state = (state * 1664525 + 1013904223) >>> 0;
        return state / 4294967296;
    };
}

test('关卡配置：前两关无锁牌，第 3 关起出现锁牌且数量有上限', () => {
    const lv1 = ppLevelConfig(1);
    assert.deepEqual([lv1.rows, lv1.cols, lv1.pairs, lv1.locked], [6, 14, 42, 0]);
    const lv2 = ppLevelConfig(2);
    assert.deepEqual([lv2.rows, lv2.cols, lv2.pairs, lv2.locked], [6, 14, 42, 0]);
    const lv3 = ppLevelConfig(3);
    assert.deepEqual([lv3.rows, lv3.cols, lv3.pairs, lv3.locked], [6, 14, 42, 2]);
    assert.equal(ppLevelConfig(4).locked, 4);
    assert.equal(ppLevelConfig(20).locked, 6);
    assert.ok(ppLevelConfig(4).steps > ppLevelConfig(3).steps);
});

test('发牌：牌数正确、每种牌面恰好两张、每对最多锁一张、开局必有可撞对', () => {
    for (let level = 1; level <= 5; level++) {
        const deal = ppDeal(level, seeded(level * 17));
        assert.ok(deal, 'level ' + level + ' 发牌失败');
        const config = ppLevelConfig(level);
        assert.equal(deal.rows, config.rows);
        assert.equal(deal.cols, config.cols);
        assert.equal(ppCountTiles(deal.grid), config.pairs * 2);
        const counts = {};
        let locked = 0;
        const lockedCodes = {};
        for (const row of deal.grid) {
            for (const tile of row) {
                if (!tile) {
                    continue;
                }
                counts[tile.code] = (counts[tile.code] || 0) + 1;
                if (tile.locked) {
                    locked++;
                    lockedCodes[tile.code] = (lockedCodes[tile.code] || 0) + 1;
                }
            }
        }
        const kinds = Object.keys(counts);
        assert.equal(kinds.length, config.pairs);
        for (const kind of kinds) {
            assert.equal(counts[kind], 2);
            assert.ok((lockedCodes[kind] || 0) <= 1, '同一对不能两张都锁');
        }
        assert.equal(locked, config.locked);
        assert.ok(ppFindCollisionPair(deal.grid), '开局应保证有一对能直接撞上');
    }
});

test('滑动规则：滑到行尽头 / 被不同牌挡住 / 被墙挡住不动', () => {
    const grid = emptyBoard(3, 5);
    grid[0][2] = {id: 1, code: 1, locked: false};
    const toLeft = ppPlanSlide(grid, 0, 2, 'left');
    assert.equal(toLeft.ok, true);
    assert.equal(toLeft.collision, false);
    assert.deepEqual(plain(toLeft.to), {r: 0, c: 0});
    assert.equal(ppApplyPlan(grid, toLeft), true);
    assert.equal(grid[0][0].id, 1);
    assert.equal(grid[0][2], null);
    assert.equal(ppPlanSlide(grid, 0, 0, 'left').ok, false);

    const grid2 = emptyBoard(3, 5);
    grid2[1][1] = {id: 2, code: 1, locked: false};
    grid2[1][4] = {id: 3, code: 2, locked: false};
    const toRight = ppPlanSlide(grid2, 1, 1, 'right');
    assert.equal(toRight.ok, true);
    assert.equal(toRight.collision, false);
    assert.deepEqual(plain(toRight.to), {r: 1, c: 3});
    ppApplyPlan(grid2, toRight);
    assert.equal(grid2[1][3].id, 2);
    assert.equal(grid2[1][4].id, 3);
    assert.equal(ppFreeSteps(grid2, 1, 4, 'left'), 0);

    const grid3 = emptyBoard(2, 3);
    grid3[0][0] = {id: 4, code: 5, locked: false};
    grid3[0][1] = {id: 5, code: 6, locked: false};
    const blockedImmediate = ppPlanSlide(grid3, 0, 0, 'right');
    assert.equal(blockedImmediate.ok, false);
    assert.equal(blockedImmediate.reason, 'blocked');
});

test('碰撞规则：同牌隔空滑到相邻一起消，紧邻同牌也能撞消', () => {
    const grid = emptyBoard(2, 4);
    grid[0][0] = {id: 1, code: 7, locked: false};
    grid[0][3] = {id: 2, code: 7, locked: false};
    const gapPlan = ppPlanSlide(grid, 0, 0, 'right');
    assert.equal(gapPlan.ok, true);
    assert.equal(gapPlan.collision, true);
    assert.deepEqual(plain(gapPlan.to), {r: 0, c: 2});
    assert.deepEqual(plain(gapPlan.blocker), {r: 0, c: 3});
    ppApplyPlan(grid, gapPlan);
    assert.equal(grid[0][0], null);
    assert.equal(grid[0][3], null);
    assert.equal(ppCountTiles(grid), 0);

    const adjacent = emptyBoard(1, 2);
    adjacent[0][0] = {id: 3, code: 8, locked: false};
    adjacent[0][1] = {id: 4, code: 8, locked: false};
    const bump = ppPlanSlide(adjacent, 0, 0, 'right');
    assert.equal(bump.ok, true);
    assert.equal(bump.collision, true);
    assert.equal(bump.moved, false);
    assert.deepEqual(plain(bump.to), {r: 0, c: 0});
    ppApplyPlan(adjacent, bump);
    assert.equal(ppCountTiles(adjacent), 0);
});

test('锁牌：锁住的牌不能拖，但另一张同牌可以滑过去把它撞消', () => {
    const grid = emptyBoard(1, 3);
    grid[0][0] = {id: 1, code: 9, locked: true};
    grid[0][2] = {id: 2, code: 9, locked: false};
    const lockedMove = ppPlanSlide(grid, 0, 0, 'right');
    assert.equal(lockedMove.ok, false);
    assert.equal(lockedMove.reason, 'locked');
    const hit = ppPlanSlide(grid, 0, 2, 'left');
    assert.equal(hit.ok, true);
    assert.equal(hit.collision, true);
    assert.deepEqual(plain(hit.to), {r: 0, c: 1});
    ppApplyPlan(grid, hit);
    assert.equal(ppCountTiles(grid), 0);
});

test('提示对判定：中间隔着别的牌就不算，双锁不算，一锁一活算', () => {
    const blocked = emptyBoard(1, 3);
    blocked[0][0] = {id: 1, code: 1, locked: false};
    blocked[0][1] = {id: 2, code: 2, locked: false};
    blocked[0][2] = {id: 3, code: 1, locked: false};
    assert.equal(ppFindCollisionPair(blocked), null);

    const clear = emptyBoard(1, 3);
    clear[0][0] = {id: 1, code: 1, locked: false};
    clear[0][2] = {id: 3, code: 1, locked: false};
    const pair = ppFindCollisionPair(clear);
    assert.ok(pair);
    assert.deepEqual(plain(pair.a), {r: 0, c: 0});
    assert.deepEqual(plain(pair.b), {r: 0, c: 2});

    const bothLocked = emptyBoard(1, 2);
    bothLocked[0][0] = {id: 4, code: 3, locked: true};
    bothLocked[0][1] = {id: 5, code: 3, locked: true};
    assert.equal(ppFindCollisionPair(bothLocked), null);

    const oneLocked = emptyBoard(1, 2);
    oneLocked[0][0] = {id: 6, code: 3, locked: true};
    oneLocked[0][1] = {id: 7, code: 3, locked: false};
    assert.ok(ppFindCollisionPair(oneLocked));
});

test('洗牌：锁牌位置和牌面不动、未锁牌面不增不减、洗完必有可撞对（含保底分支）', () => {
    const rngs = [seeded(99), function () { return 0; }];
    for (const rng of rngs) {
        const deal = ppDeal(4, seeded(2026));
        const before = {
            locked: [],
            unlocked: []
        };
        for (let row = 0; row < deal.grid.length; row++) {
            for (let col = 0; col < deal.grid[row].length; col++) {
                const tile = deal.grid[row][col];
                if (!tile) {
                    continue;
                }
                if (tile.locked) {
                    before.locked.push(row + ':' + col + ':' + tile.code + ':' + tile.id);
                } else {
                    before.unlocked.push(tile.code);
                }
            }
        }
        assert.equal(ppShuffle(deal.grid, rng), true);
        const after = {
            locked: [],
            unlocked: []
        };
        for (let row = 0; row < deal.grid.length; row++) {
            for (let col = 0; col < deal.grid[row].length; col++) {
                const tile = deal.grid[row][col];
                if (!tile) {
                    continue;
                }
                if (tile.locked) {
                    after.locked.push(row + ':' + col + ':' + tile.code + ':' + tile.id);
                } else {
                    after.unlocked.push(tile.code);
                }
            }
        }
        assert.deepEqual(after.locked.sort(), before.locked.sort());
        assert.deepEqual(after.unlocked.sort(), before.unlocked.sort());
        assert.ok(ppFindCollisionPair(deal.grid), '洗牌后必须保证有一对能撞');
    }
});
test('洗牌：只剩对角两张时也能重新布局，保证洗出可撞对且不丢牌', () => {
    const grid = emptyBoard(3, 3);
    grid[0][0] = {id: 1, code: 5, locked: false};
    grid[2][2] = {id: 2, code: 5, locked: false};
    assert.equal(ppFindCollisionPair(grid), null);
    assert.equal(ppShuffle(grid, seeded(3)), true);
    assert.ok(ppFindCollisionPair(grid), '对角两张洗牌后应能撞上');
    assert.equal(ppCountTiles(grid), 2);
    const ids = [];
    for (const row of grid) {
        for (const tile of row) {
            if (tile) {
                ids.push(tile.id);
                assert.equal(tile.code, 5);
            }
        }
    }
    assert.deepEqual(ids.sort(), [1, 2]);

    const lockGrid = emptyBoard(3, 3);
    lockGrid[0][0] = {id: 7, code: 12, locked: true};
    lockGrid[2][2] = {id: 8, code: 12, locked: false};
    assert.equal(ppFindCollisionPair(lockGrid), null);
    assert.equal(ppShuffle(lockGrid, function () { return 0; }), true);
    assert.ok(ppFindCollisionPair(lockGrid), '锁牌加同款也应能洗到相邻可撞');
    assert.equal(lockGrid[0][0].locked, true);
    assert.equal(lockGrid[0][0].code, 12);
    assert.equal(lockGrid[0][0].id, 7);
    assert.equal(ppCountTiles(lockGrid), 2);
});
