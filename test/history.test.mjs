/**
 * 战绩回放起点（BUG-064 的验收断言，O-23 落地）。
 *
 * <p>规则：摇骰/抓牌不进回放，从第一张「出牌」开始。结构化快照按 {@code k==='DISCARD'} 判，
 * 老存档没有 k 才退回按「打出」文案找；都找不到就从头放。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import { load } from './harness.mjs';

const { replayStartIndex } = load('core/history.js');

test('结构化快照：从第一条 DISCARD 开始', () => {
    const steps = [
        { k: 'ROLL', t: '摇骰' },
        { k: 'DEAL', t: '抓牌' },
        { k: 'DISCARD', t: '三万' },
        { k: 'DRAW', t: '摸牌' }
    ];
    assert.equal(replayStartIndex(steps), 2);
});

test('结构化快照：只看 Discard 类型，不认「打出」文案', () => {
    // BUG-064：这句文案里带「打出」但不是出牌动作，以前正则会被它带偏
    const steps = [
        { k: 'ROLL', t: '打出骰子 5 点' },
        { k: 'DISCARD', t: '东风' }
    ];
    assert.equal(replayStartIndex(steps), 1);
});

test('老存档无 k：退回按「打出」文案找', () => {
    const steps = [
        { t: '摇骰' },
        { t: '张三 打出 九筒' },
        { t: '李四 碰' }
    ];
    assert.equal(replayStartIndex(steps), 1);
});

test('一条出牌都没有：从头放', () => {
    assert.equal(replayStartIndex([{ k: 'ROLL', t: '摇骰' }, { k: 'DEAL', t: '抓牌' }]), 0);
});

test('纯字符串老牌谱：从头放', () => {
    assert.equal(replayStartIndex(['摇骰', '张三 打出 九筒']), 0);
});

test('空数组 / null：返回 0，不抛', () => {
    assert.equal(replayStartIndex([]), 0);
    assert.equal(replayStartIndex(null), 0);
});
