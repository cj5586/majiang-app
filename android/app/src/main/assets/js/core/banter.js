/* 青岛麻将 · 牌桌嘴替：出牌、碰吃杠胡时插的那几句俏皮话 */

'use strict';

/*
 * 为什么要单独一个文件：语料会越攒越多，跟合成音、语音排队那些活儿不是一回事。
 * 声音那套只管「怎么说」，这里只管「说什么」。
 *
 * 说话频率是这些笑点的命门：一句好话隔三差五冒出来才有意思，每张牌都来一遍
 * 就成了噪音。所以除了点名要的那几种牌（八万、幺鸡、字牌）和杠胡这种大动作，
 * 其余一律小概率 + 冷却，宁可少说，不能烦人。
 */

/** 两句俏皮话之间至少隔这么久（毫秒）：一场牌下来不至于连珠炮 */
var BANTER_GAP = 4500;

/** 普通牌偶尔冒一句的概率 */
var BANTER_TILE_ODDS = 0.12;

/** 碰、吃这种小动作偶尔换成一句俏皮话的概率 */
var BANTER_ACTION_ODDS = 0.25;

/**
 * 语料表。
 *
 * <p>键是触发点：牌名（「8万」「1条」「东」这种）、或者动作名（gang / peng / chi /
 * hu / huang / ting / niu）。`honor` 是字牌共用的，`any` 是随便哪张牌都能配的。
 *
 * <p>没有一句是抄来的段子，都是照着青岛牌桌上那种「一边打一边损」的调子现写的，
 * 用起来没有版权的事。
 */
var BANTER = {
    // 八万在青岛牌桌上是句现成的俏皮话：不知道打啥，打八万总没错
    '8万': [
        '不会打了打八万',
        '八万出手，心里踏实',
        '不知道打啥？那就八万呗'
    ],
    // 幺鸡就是一条
    '1条': [
        '一只鸡',
        '幺鸡一只，谁要谁拿去',
        '打只鸡，给大家补补'
    ],
    '中': [
        '红中，中不中就看这一张了',
        '红中出手，胆子不小'
    ],
    '发': [
        '发财不要，财神爷都替你着急',
        '打张发财，越打越发'
    ],
    '白': [
        '白板一块，谁也别嫌弃',
        '白板落地，清清白白'
    ],
    '东': [
        '东风来了，借个势',
        '东风一打，全场转风向'
    ],
    '南': [
        '南风，顺风顺水',
        '南风一起，手气就来了'
    ],
    '西': [
        '西风起，牌也凉了'
    ],
    '北': [
        '北风那个吹啊',
        '北风一出手，屋里都凉快'
    ],
    // 字牌共用的，挑不出专属那张就用这几句
    honor: [
        '这张字牌，留着也是占地方',
        '字牌打完，专心做牌'
    ],
    // 普通牌偶尔来一句，不点牌名
    any: [
        '好牌留着，烂牌先走',
        '打牌跟过日子一样，得会舍',
        '稳一手，别贪',
        '这张一出，局势就活了'
    ],
    gang: [
        '杠底开',
        '开杠，别眨眼',
        '杠一个，三家掏钱',
        '这杠，杠得响'
    ],
    peng: [
        '碰一个，别拦着',
        '这张我要了，碰'
    ],
    chi: [
        '吃你一张，不客气',
        '吃了啊，你可别后悔'
    ],
    hu: [
        '胡了胡了，给钱给钱',
        '这牌胡得，没跑了',
        '不好意思，又是我'
    ],
    huang: [
        '荒庄，白忙活一场',
        '谁也没胡，牌墙先走一步'
    ],
    ting: [
        '听牌了，就等这一张',
        '扣听了啊，都别乱打'
    ],
    niu: [
        '扭一个，两分到手',
        '扭朵花，攒点零花'
    ]
};

/**
 * 现在轮到说话了没有。
 *
 * @param force 大动作（杠、胡、荒庄）不看冷却，该响就得响
 * @returns {boolean}
 */
function banterReady(force) {
    if (force) {
        return true;
    }
    var now = Date.now();
    return !(SoundBox.banterAt && now - SoundBox.banterAt < BANTER_GAP);
}

/**
 * 从一组里随手挑一句，并记下说过话的时间。
 *
 * @param list 一句话的候选
 * @returns {string} 挑中的那句；空表给空串
 */
function banterUse(list) {
    if (!list || !list.length) {
        return '';
    }
    SoundBox.banterAt = Date.now();
    return list[Math.floor(Math.random() * list.length)];
}

/**
 * 打出一张牌时说点什么。
 *
 * @param raw 日志里的牌名，例如「8万」
 * @returns {string} 要说的话；空串表示这张牌不吭声（只留敲桌声）
 */
function banterForTile(raw) {
    if (!raw) {
        return '';
    }
    if (BANTER[raw]) {
        return banterReady(false) ? banterUse(BANTER[raw]) : '';
    }
    if (SAY_HONOR[raw]) {
        return banterReady(false) ? banterUse(BANTER.honor) : '';
    }
    if (Math.random() < BANTER_TILE_ODDS && banterReady(false)) {
        return banterUse(BANTER.any);
    }
    return '';
}

/**
 * 碰吃杠扭胡荒庄的时候说点什么。
 *
 * <p>杠、胡、荒庄是本局里的大事，不看冷却也不掷骰子，一定出声；
 * 碰和吃每回合都可能来一次，就只给一小半的机会开口。
 *
 * @param kind BANTER 里的动作键
 * @returns {string} 要说的话；空串表示这一下不插话
 */
function banterForAction(kind) {
    var list = BANTER[kind];
    if (!list || !list.length) {
        return '';
    }
    var must = kind === 'hu' || kind === 'gang' || kind === 'huang';
    if (!must && Math.random() > BANTER_ACTION_ODDS) {
        return '';
    }
    if (!banterReady(must)) {
        return '';
    }
    return banterUse(list);
}
