/* 青岛麻将 · iOS 付费版（买断制）
 *
 * 这个版本是 App Store 一次性买断：没有内购、没有充值、没有广告、没有借分。
 * 所以安卓那份的 wallet.js（下单 / 微信支付宝 / 订单轮询）整份不进这个包，
 * 由本文件顶上同一批全局函数，签名保持一致，别处的调用一个字都不用改：
 *
 *   walletPlayerName()      —— 「我是谁」，开桌/进房/改名前都要用
 *   rememberPlayerName(n)   —— 记住昵称
 *   walletBalance()         —— 当前分数（本地）
 *   refreshWallet(silent)   —— 刷一次分数，返回 Promise<number>
 *   paintCachedBalance()    —— 先把本地这份摆到界面上，别让角标空着
 *   renderWalletBalance(v)  —— 把分数画到首页角标上
 *   bindWallet()            —— 付费版没有充值面板，留个空函数防调用报错
 *   openWallet()/closeWallet() —— 同上
 *   renameWallet(from, to)  —— 没有服务端账本，改名不需要挪账
 *
 * 分数规则（爸爸 2026-12-07 口径：见底自动补到 500）：
 *   - 分数只存本机 localStorage，字段沿用安卓的 qingdao.mahjong.balance；
 *   - 低于 PAID_REFILL_FLOOR 就静默补回 PAID_REFILL_TARGET，不弹提示、不打断开局；
 *   - 牌局引擎移植进来之后，把 refreshWallet 改成走 /api/wallet、把补分挪到服务端即可。
 */
'use strict';

/** 分数缓存键：与安卓 wallet.js 一致，换版本不丢 */
var PAID_SCORE_KEY = 'qingdao.mahjong.balance';
/** 见底时补到这个数 */
var PAID_REFILL_TARGET = 500;
/** 低于这个数就算「见底」：一局的底分是 20，卡在 20 上不至于开不了局 */
var PAID_REFILL_FLOOR = 20;

/**
 * 当前玩家的昵称：牌局按昵称认人，这就是「我是谁」。
 *
 * @returns {string} 昵称
 */
function walletPlayerName() {
    if (S.playerName) {
        return S.playerName;
    }
    var profile = readStore(PROFILE_KEY);
    if (profile && profile.name) {
        S.playerName = profile.name;
        return S.playerName;
    }
    var input = $('inputName');
    var name = input ? (input.value || '').trim() : '';
    return name || '玩家';
}

/**
 * 记住当前昵称。
 *
 * @param {string} name 昵称
 */
function rememberPlayerName(name) {
    S.playerName = (name || '').trim() || '玩家';
}

/**
 * 当前分数（本地）。
 *
 * @returns {number} 分数
 */
function walletBalance() {
    var v = readStore(PAID_SCORE_KEY);
    return typeof v === 'number' ? v : 0;
}

/**
 * 见底就补：低于 20 分直接补到 500。
 *
 * <p>没有充值也没有广告借分，分数本来就不该拦住玩家开局；
 * 这里只补不扣，结算亏了也是补到 500 为止，不会越打越多。
 *
 * @returns {number} 补完之后的分
 */
function paidEnsureScore() {
    var v = walletBalance();
    if (v < PAID_REFILL_FLOOR) {
        v = PAID_REFILL_TARGET;
        writeStore(PAID_SCORE_KEY, v);
    }
    return v;
}

/**
 * 把分数画到首页角标上。
 *
 * @param {number} balance 分数
 */
function renderWalletBalance(balance) {
    var home = $('homeBalance');
    if (home) {
        home.textContent = balance;
    }
    writeStore(PAID_SCORE_KEY, balance);
}

/**
 * 刷一次分数：付费版不发请求，直接返回本地值（顺手补分）。
 *
 * @param {boolean} silent 静默模式（参数保留，与安卓签名一致）
 * @returns {Promise<number>} 分数
 */
function refreshWallet(silent) {
    var v = paidEnsureScore();
    renderWalletBalance(v);
    return Promise.resolve(v);
}

/**
 * 首页刚起来时先摆本地那份，别让角标空着。
 */
function paintCachedBalance() {
    renderWalletBalance(paidEnsureScore());
}

/**
 * 付费版没有充值面板：这里的按钮都不存在，留空函数防调用报错。
 */
function bindWallet() {
    /* 无充值入口 */
}

/** 兼容：万一还有老调用点喊 openWallet */
function openWallet() {
    toast('已购买完整版，无需再付费');
}

/** 同上 */
function closeWallet() {
    /* 无充值面板 */
}

/**
 * 改名：没有服务端账本，不用挪账。
 *
 * @param {string} from 旧昵称
 * @param {string} to   新昵称
 * @returns {Promise<void>}
 */
function renameWallet(from, to) {
    return Promise.resolve();
}
