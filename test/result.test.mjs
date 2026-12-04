/**
 * 结算摘要文案（O-20 的两层结构 + BUG-066 的自摸重复），O-23 落地。
 *
 * <p>只测纯函数 resultSummaryItems：它把服务端 result 变成「大字一行 + 小字一行」的条目，
 * 拼 HTML 的部分留给 renderResult。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load } from './harness.mjs';

const ctx = load('screens/result.js');
// 函数调用时才查全局，这两个桩够用：牌名直接给可读串，转义原样返回
ctx.tileName = (code) => '牌' + code;
ctx.escapeHtml = (s) => String(s);

const items = (r) => ctx.resultSummaryItems(r);

test('自摸：大字写「自摸 + 牌 + 牌型 + 倍数」，小字掐掉重复的「自摸，」', () => {
    const out = items({
        winners: [{
            name: '爸爸', selfDraw: true, winTile: 22, types: ['清一色', '七对'],
            multiplier: 2, payText: '自摸，各家各付 16'
        }]
    });
    assert.equal(out.length, 1);
    assert.equal(out[0].main, '爸爸 自摸「牌22」 · 清一色 + 七对 ×2');
    assert.equal(out[0].sub, '各家各付 16');
});

test('点炮：大字写「胡谁的什么牌」，小字缺 payText 时退回「X 点炮」', () => {
    const out = items({
        winners: [{ name: '爸爸', selfDraw: false, winTile: 5, fromName: '王奶奶', types: [] }]
    });
    assert.equal(out[0].main, '爸爸 胡 王奶奶 的「牌5」 · 平胡');
    assert.equal(out[0].sub, '王奶奶 点炮');
});

test('自摸但没有 payText：小字退回「各家付清」', () => {
    const out = items({ winners: [{ name: '爸爸', selfDraw: true, winTile: -1, types: ['屁胡'] }] });
    assert.equal(out[0].main, '爸爸 自摸 · 屁胡');
    assert.equal(out[0].sub, '各家付清');
});

test('荒庄：只出小字那一行，大字为空', () => {
    const out = items({ drawGame: true, summary: '四家都没胡，荒庄' });
    // vm 里造的数组来自另一个 realm，先过一遍 JSON 再比结构
    assert.deepEqual(JSON.parse(JSON.stringify(out)), [{ main: '', sub: '四家都没胡，荒庄' }]);
});

test('多个赢家各占一条', () => {
    const out = items({
        winners: [
            { name: 'A', selfDraw: true, winTile: 0, types: ['屁胡'] },
            { name: 'B', selfDraw: false, winTile: 1, fromName: 'C', types: ['混一色'] }
        ]
    });
    assert.equal(out.length, 2);
    assert.equal(out[0].main, 'A 自摸「牌0」 · 屁胡');
    assert.equal(out[1].main, 'B 胡 C 的「牌1」 · 混一色');
});

test('result 为空：不抛，返回一条空小字', () => {
    assert.deepEqual(JSON.parse(JSON.stringify(items(null))), [{ main: '', sub: '' }]);
});
