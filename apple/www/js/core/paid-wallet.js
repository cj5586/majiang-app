/* 青岛麻将 · iOS 付费版（买断制）
 *
 * 这个版本是 App Store 一次性买断：没有内购、没有充值、没有广告、没有借分。
 * 所以安卓那份的 wallet.js（下单 / 微信支付宝 / 订单轮询）整份不进这个包，
 * 由本文件顶上同一批全局函数，签名保持一致，别处的调用一个字都不用改：
 *
 *   walletPlayerName()      —— 「我是谁」，开桌/进房/改名前都要用
 *   rememberPlayerName(n)   —— 记住昵称
 *   walletBalance()         —— 当前分数（本机缓存，接口回来会覆盖）
 *   refreshWallet(silent)   —— 刷一次分数，返回 Promise<number>
 *   paintCachedBalance()    —— 先把缓存那份摆到界面上，别让角标空着
 *   renderWalletBalance(v)  —— 把分数画到首页角标上
 *   walletStats()           —— 局数 / 胡牌数 / 胜率（服务端记的）
 *   bindWallet()            —— 付费版没有充值面板，留个空函数防调用报错
 *   openWallet()/closeWallet() —— 同上
 *   renameWallet(from, to)  —— 账本按设备 token 记分，改名不用挪账
 *
 * 分数规则（爸爸 2026-12-09 口径）：
 *   - 分数由本机服务端的积分账本（ScoreArchive）管，键是设备 token，昵称只做显示；
 *   - 一局结算见底（总分 ≤ 0）时，服务端自动补到开局分 20，前端不再自己补；
 *   - 同时服务端按账本记「局数 / 胡牌局数」，胜率 = 胡牌局数 / 局数；
 *   - 本文件只做三件事：缓存一份给页面先画、调 /api/wallet 覆盖、把胜率顺手存下来。
 */
'use strict';

/** 分数缓存键：与安卓 wallet.js 一致，换版本不丢 */
var PAID_SCORE_KEY = 'qingdao.mahjong.balance';
/** 胜率缓存键：局数 / 胡牌数 / 胜率，服务端回来时写这里 */
var PAID_STATS_KEY = 'qingdao.mahjong.stats';
/** 开局分：见底时服务端补回这个数，前端首次装完也先按这个显示 */
var PAID_START_SCORE = 20;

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
 * 当前分数（本机缓存）。没缓存过的机器先按开局分显示，跟服务端首次读账本一致。
 *
 * @returns {number} 分数
 */
function walletBalance() {
    var v = readStore(PAID_SCORE_KEY);
    return typeof v === 'number' ? v : PAID_START_SCORE;
}

/**
 * 局数 / 胡牌数 / 胜率（本机缓存，接口回来会覆盖）。
 *
 * @returns {{hands:number,wins:number,winRate:number}} 战绩
 */
function walletStats() {
    var v = readStore(PAID_STATS_KEY);
    if (v && typeof v.hands === 'number') {
        return {
            hands: v.hands,
            wins: typeof v.wins === 'number' ? v.wins : 0,
            winRate: typeof v.winRate === 'number' ? v.winRate : 0
        };
    }
    return {hands: 0, wins: 0, winRate: 0};
}

/**
 * 把分数画到首页角标上，并写进缓存。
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
 * 把战绩写进缓存（首页/档案下一次起来时先画这份）。
 *
 * @param {{hands:number,wins:number,winRate:number}} stats 战绩
 */
function cacheWalletStats(stats) {
    if (!stats) {
        return;
    }
    writeStore(PAID_STATS_KEY, {
        hands: stats.hands || 0,
        wins: stats.wins || 0,
        winRate: stats.winRate || 0
    });
}

/**
 * 刷一次分数：走本机服务端的 /api/wallet。
 *
 * <p>服务端会顺手把「见底补到 20」做掉，前端拿到的就是补完的分；
 * 买断版没有任何充值 / 借分分支，所以这里也不发这类请求。
 *
 * @param {boolean} silent 静默模式：失败不弹提示（进页面时用 true）
 * @returns {Promise<number>} 分数
 */
function refreshWallet(silent) {
    var query = '/api/wallet?playerName=' + encodeURIComponent(walletPlayerName())
        + '&roomId=' + encodeURIComponent(S.roomId || '')
        + '&token=' + encodeURIComponent(S.token || '');
    return api(query).then(function (data) {
        var v = typeof data.balance === 'number' ? data.balance : walletBalance();
        renderWalletBalance(v);
        cacheWalletStats({
            hands: data.hands,
            wins: data.wins,
            winRate: data.winRate
        });
        return v;
    }).catch(function () {
        if (!silent) {
            toast('分数读取失败，先按本机缓存显示');
        }
        var v = walletBalance();
        renderWalletBalance(v);
        return v;
    });
}

/**
 * 首页刚起来时先摆缓存那份，别让角标空着。
 */
function paintCachedBalance() {
    renderWalletBalance(walletBalance());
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
 * 改名：账本按设备 token 记分（LedgerKey.ofDevice），昵称只做显示，所以不用挪账。
 *
 * @param {string} from 旧昵称
 * @param {string} to   新昵称
 * @returns {Promise<void>}
 */
function renameWallet(from, to) {
    return Promise.resolve();
}
