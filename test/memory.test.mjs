/**
 * 记忆牌挑战纯逻辑单测。
 *
 * <p>覆盖：发牌只取部分牌面、每种牌面恰好两张、id 唯一；翻两张牌的配对判定；
 * 剩余对数统计。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load } from './harness.mjs';

const ctx = load('screens/memory.js');
const {
    memDeal,
    memSameFace,
    memResolveFlip,
    memRemainingPairs,
    memFindCard
} = ctx;

function seeded(seed) {
    let state = seed >>> 0;
    return function () {
        state = (state * 1664525 + 1013904223) >>> 0;
        return state / 4294967296;
    };
}

test('发牌：12 对共 24 张，只取部分牌面，每种牌面恰好两张，id 唯一', () => {
    const cards = memDeal(12, seeded(7));
    assert.equal(cards.length, 24);
    const ids = new Set(cards.map((card) => card.id));
    assert.equal(ids.size, 24);
    const counts = {};
    for (const card of cards) {
        counts[card.code] = (counts[card.code] || 0) + 1;
        assert.ok(card.code >= 0 && card.code <= 33);
        assert.equal(card.matched, false);
    }
    const kinds = Object.keys(counts);
    assert.equal(kinds.length, 12);
    assert.ok(kinds.length < 34, '不应把全部牌面都拿出来');
    for (const kind of kinds) {
        assert.equal(counts[kind], 2);
    }
});

test('配对面判定：牌面完全相同且不是同一张才算对上', () => {
    assert.equal(memSameFace({id: 1, code: 5}, {id: 2, code: 5}), true);
    assert.equal(memSameFace({id: 1, code: 5}, {id: 2, code: 6}), false);
    assert.equal(memSameFace({id: 1, code: 5}, {id: 1, code: 5}), false);
    assert.equal(memSameFace(null, {id: 2, code: 5}), false);
});

test('翻牌流程：第一张打开、重复点同一张忽略、第二张给出配对或翻回', () => {
    const first = {id: 1, code: 3, matched: false};
    const second = {id: 2, code: 3, matched: false};
    const other = {id: 3, code: 4, matched: false};
    assert.equal(memResolveFlip(null, first).action, 'open');
    assert.equal(memResolveFlip(first, null).action, 'ignore');
    assert.equal(memResolveFlip(first, first).action, 'ignore');
    const matched = memResolveFlip(first, second);
    assert.equal(matched.action, 'match');
    assert.equal(matched.firstId, 1);
    assert.equal(matched.secondId, 2);
    const mismatch = memResolveFlip(first, other);
    assert.equal(mismatch.action, 'mismatch');
    assert.equal(mismatch.firstId, 1);
    assert.equal(mismatch.secondId, 3);
});

test('剩余对数：消一对少一对，全消完为 0，且可以按 id 找到牌', () => {
    const cards = memDeal(6, seeded(21));
    assert.equal(memRemainingPairs(cards), 6);
    assert.equal(memFindCard(cards, cards[3].id), cards[3]);
    assert.equal(memFindCard(cards, 9999), null);
    const firstCode = cards[0].code;
    for (const card of cards) {
        if (card.code === firstCode) {
            card.matched = true;
        }
    }
    assert.equal(memRemainingPairs(cards), 5);
    for (const card of cards) {
        card.matched = true;
    }
    assert.equal(memRemainingPairs(cards), 0);
});