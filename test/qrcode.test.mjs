/**
 * 二维码生成（OO-06 扫码进房）的单测。
 *
 * <p>二维码最容易出的错是「看着像码、但扫不出来」——编码、纠错、掩码任何一步错位，
 * 人眼都看不出来。所以这里不比「大致形状」，而是把整张矩阵压成一个指纹：
 * 同一段文字必须给出同一张矩阵。指纹是对着标准库（npm qrcode）逐格比对后
 * 0 差异、并用 jsQR 解码回原文确认过的，改坏了这条就会红。
 */
import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import { load } from './harness.mjs';

const ctx = load('core/qrcode.js');

/** 把整张矩阵压成「边长:指纹」，指纹取 sha256 前 16 位 */
function fingerprint(text) {
    const matrix = ctx.qrMakeMatrix(text);
    let bits = '';
    for (let row = 0; row < matrix.size; row++) {
        for (let col = 0; col < matrix.size; col++) {
            bits += matrix.modules[row][col] ? '1' : '0';
        }
    }
    const digest = crypto.createHash('sha256').update(bits).digest('hex').slice(0, 16);
    return matrix.size + ':' + digest;
}

test('纯字母 26 字节 → 版本 2（25×25），矩阵与标准库一致', () => {
    assert.equal(fingerprint('abcdefghijklmnopqrstuvwxyz'), '25:477aac1a0b01c991');
});

test('典型扫码网址 → 版本 3（29×29），矩阵与标准库一致', () => {
    assert.equal(fingerprint('http://192.168.1.5:8888/?room=482913'), '29:c64ae01d018fcf0d');
});

test('短网址（20 位以内的地址 + 房号）落到版本 2', () => {
    assert.equal(fingerprint('http://10.0.2.2:18888/?room=1'), '25:cb0503c9882f45e9');
});

test('没有内容也给出满静区的空码，不抛异常', () => {
    const matrix = ctx.qrMakeMatrix('');
    assert.equal(matrix.size, 21);
    // 三个角的定位图形必须都在：左上、右上、左下各一个 7×7 黑框
    assert.equal(matrix.modules[0][0], true);
    assert.equal(matrix.modules[0][20], true);
    assert.equal(matrix.modules[20][0], true);
    // 右下角没有定位图形，那个角是数据区
    assert.equal(matrix.modules[20][20] === true || matrix.modules[20][20] === false, true);
});

test('内容超过版本 6 的容量时明确报错，不给出错误码', () => {
    // 版本 6（纠错 L、两块各 68 字节）最多放 136 字节，这里给 150 字节
    const tooLong = new Array(150).fill('a').join('');
    assert.throws(() => ctx.qrMakeMatrix(tooLong), /内容太长/);
});

test('中文按 UTF-8 编成多字节，长度按字节算', () => {
    // 「扫码进房」4 个汉字 = 12 字节，加模式与计数 12 位，版本 1（19 字节）刚好放得下
    const matrix = ctx.qrMakeMatrix('扫码进房');
    assert.equal(matrix.size, 21);
});
