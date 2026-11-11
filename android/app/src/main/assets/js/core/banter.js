/* 青岛麻将 · 牌桌嘴替：报牌怎么叫、碰吃杠胡时插的那几句俏皮话 */

'use strict';

/*
 * 为什么要单独一个文件：语料会越攒越多，跟合成音、语音排队那些活儿不是一回事。
 * 声音那套只管「怎么说」，这里只管「说什么」。
 *
 * 报牌和俏皮话是两码事，别混在一起：
 * - 报牌每张都说，说的一定是这张牌或者这张牌的行话，听的人得立刻知道打了什么；
 * - 俏皮话只在碰、杠、胡这些大动作上偶尔来一句，图个热闹，不点牌名。
 * 以前报牌也走俏皮话，结果「北风那个吹啊」念完，没人知道打的是哪张。
 */

/** 两句俏皮话之间至少隔这么久（毫秒）：一场牌下来不至于连珠炮 */
var BANTER_GAP = 4500;

/** 碰、吃这种小动作偶尔换成一句俏皮话的概率 */
var BANTER_ACTION_ODDS = 0.25;

/**
 * 报牌的说法：牌名对牌桌上的叫法。
 *
 * <p>键是日志里的牌名（「1筒」「中」），值是一组候选，随机挑一句念。
 * 一个候选就是固定说法；两个候选就是「有时候这么叫、有时候那么叫」，
 * 想让哪种叫法多一点，把哪一句在表里多写一遍即可。
 *
 * <p>表里没有的牌照老规矩念（「二万」「东风」）。外号不能乱编：念出来的
 * 叫法要是听不出打的是哪张，这声报牌就白报了。
 */
var TILE_SAY = {
    // 一万念成一句损话：万一不好，索性拔腿就跑
    '1万': ['万一不好，拔腿就跑'],
    '5万': ['万无一失'],
    // 八万是牌桌上的万能牌：不知道打啥，打八万总没错
    '8万': ['不会打的打八万'],
    // 条子在牌桌上也起外号：一条幺鸡、二条油条
    '1条': ['幺鸡'],
    '2条': ['油条'],
    // 筒子在牌桌上全是外号：一筒大饼、二筒眼镜、三筒斜眼、九筒麻子
    '1筒': ['大饼'],
    '2筒': ['眼镜'],
    '3筒': ['斜眼'],
    '9筒': ['麻子'],
    // 红中有人喊「红中」，也有人喊成「红锥」，两种都在牌桌上听得见
    '中': ['红中', '红锥'],
    '发': ['发财'],
    '白': ['白脸']
};

/**
 * 这张牌在牌桌上能有的几种叫法。
 *
 * <p>录语音包那条流水线要用：一张牌有两种叫法（红中、红锥）时，两种都得各录一句，
 * 不然随机到没录的那种，电脑牌搭子就掉回合成腔。前端自己说话只用得上
 * {@link tileSayFor}。
 *
 * @param raw 日志里的牌名，例如「1筒」
 * @returns {Array} 候选叫法；表里没有给空数组
 */
function tileSayList(raw) {
    var list = raw ? TILE_SAY[raw] : null;
    return list && list.length ? list.slice() : [];
}

/**
 * 这张牌在牌桌上怎么叫。
 *
 * <p>只查表，不碰冷却也不掷骰子：报牌是每张都要说的，能不能说由
 * {@link sayDiscard} 按档位决定，这里只管「轮到说的时候说什么」。
 *
 * @param raw 日志里的牌名，例如「1筒」
 * @returns {string} 要说出口的叫法；表里没有给空串，由调用方按常规念牌名
 */
function tileSayFor(raw) {
    var list = tileSayList(raw);
    if (!list.length) {
        return '';
    }
    return list[Math.floor(Math.random() * list.length)];
}

/**
 * 动作语料表。
 *
 * <p>键是动作名（gang / peng / chi / hu / huang / ting / niu），值是一组候选。
 * 没有一句是抄来的段子，都是照着青岛牌桌上那种「一边打一边损」的调子现写的。
 */
var BANTER = {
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
