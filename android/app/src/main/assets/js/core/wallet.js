/* 青岛麻将 · 充值：1 元 = 20 分；先下单、走微信或支付宝付款，到账之后才加分 */
'use strict';

/** 充值比例：1 元 = 20 分；服务端按同一个比例算，这里只负责预览和提示 */
var WALLET_RATE = 20;
/** 单笔上限（元），跟服务端的校验对齐，免得填个天文数字 */
var WALLET_MAX_YUAN = 10000;
/**
 * 充值赠送档位：充得越多送得越多，198 元封顶翻倍。
 * 服务端 ApiRouter.pointsFor 用的是同一张表，改这里必须同步改那边，否则预览和到账会对不上。
 */
var WALLET_BONUS_TIERS = [
    {min: 198, mult: 2},
    {min: 68, mult: 1.5},
    {min: 30, mult: 1.2},
    {min: 6, mult: 1.1}
];
/** 正在下单：防连点，免得一次点击生成好几张订单 */
var walletBusy = false;
/** 当前选中的充值金额（元）：用模块变量替代已删除的 input#walletYuan */
var walletYuanVal = 1;
/** 选中的支付渠道：wechat / alipay */
var walletChannel = 'wechat';
/** 正在等付款的订单号，付完靠它轮询到账 */
var walletPendingOrder = null;
/** 订单轮询定时器 */
var walletPollTimer = null;

/** 上次查到的分数：存在本机，页面刚起来就能先显示真数，不至于先闪一个对不上的占位 */
var WALLET_CACHE_KEY = 'qingdao.mahjong.balance';

/**
 * 当前玩家的昵称。
 *
 * <p>钱包是按昵称记账的，这就是「我是谁」：开桌、进房、查分、充值都得用同一个名字。
 * 所以不直接读输入框 —— 玩家可能刚在设置里改过名，读到的名字一旦和账本对不上，
 * 21 分就能查成开局分 20。名字统一由 {@link S.playerName} 持有（来自本地档案），
 * 输入框只是它的一份拷贝。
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
 * 记住当前昵称：档案与全局状态一起改，之后查分、充值都用它。
 *
 * @param {string} name 昵称
 */
function rememberPlayerName(name) {
    S.playerName = (name || '').trim() || '玩家';
}

/**
 * 读一眼钱包里的分数，顺手刷到首页与充值弹窗上。
 *
 * <p>牌局里以座位分为准：服务端会先看当前房间，能对上人就返回座位分。
 * 拿不到就保持界面上原来的数（本地缓存的那一份），不要把 0 写回去 ——
 * 一次网络抖动就让人以为分没了。
 *
 * @param {boolean} silent 静默模式：首页刚起来、后端没就绪时不弹错误提示
 * @returns {Promise<number>} 当前分数（拿不到就是缓存值）
 */
async function refreshWallet(silent) {
    var name = walletPlayerName();
    try {
        var data = await api('/api/wallet?playerName=' + encodeURIComponent(name)
            + '&roomId=' + encodeURIComponent(S.roomId || '')
            + '&token=' + encodeURIComponent(S.token || ''));
        renderWalletBalance(data.balance || 0);
        return data.balance || 0;
    } catch (e) {
        if (!silent) {
            toast(e.message || '查分数失败', true);
        }
        return cachedBalance();
    }
}

/**
 * 本机记着的上次分数。
 *
 * @returns {number} 分数；没记过就是 0
 */
function cachedBalance() {
    var cached = readStore(WALLET_CACHE_KEY);
    return typeof cached === 'number' ? cached : 0;
}

/**
 * 先把上次查到的分数摆上去，再去问服务端。
 *
 * <p>首页占位写死数字会骗人：账本上 21 分、占位写 20，请求稍慢一点玩家就先看到 20。
 * 所以占位留 "--"，这里用本机缓存先顶一下，等接口回来再覆盖成真数。
 */
function paintCachedBalance() {
    var value = readStore(WALLET_CACHE_KEY);
    if (typeof value === 'number') {
        renderWalletBalance(value);
    }
}

/**
 * 改名之后把旧昵称名下的分数挪到新昵称上。
 *
 * <p>账本按昵称认人，改完名如果不同步挪账，首页的分立刻退回开局分 ——
 * 玩家会以为分丢了。挪失败也不拦着玩家：名字已经改好，分留在旧名下，
 * 下次改回去还能找回。
 *
 * @param {string} from 旧昵称
 * @param {string} to   新昵称
 */
async function renameWallet(from, to) {
    try {
        var data = await api('/api/wallet/rename', {body: {from: from, to: to}});
        renderWalletBalance(data.balance || 0);
    } catch (e) {
        /* 挪账失败就算了，不影响改名本身 */
    }
}

/**
 * 把分数刷到界面上：首页那个「分」的角标，和充值弹窗里的当前分数。
 *
 * @param {number} balance 分数
 */
function renderWalletBalance(balance) {
    var home = $('homeBalance');
    if (home) {
        home.textContent = balance;
    }
    var modal = $('walletBalance');
    if (modal) {
        modal.textContent = balance;
    }
    writeStore(WALLET_CACHE_KEY, balance);
}

/**
 * 当前填的金额（元）：取整、卡在 1 ~ 上限之间，填错字就当 1 元。
 *
 * @returns {number} 金额
 */
function walletYuan() {
    return Math.max(1, Math.min(Math.floor(walletYuanVal || 1), WALLET_MAX_YUAN));
}

/**
 * 某个金额实际到账多少分：基础分 × 档位倍率，向下抹到 10 分，数字好看也方便对账。
 *
 * @param {number} yuan 金额（元）
 * @returns {number} 到账分数
 */
function walletPointsFor(yuan) {
    var mult = 1;
    for (var index = 0; index < WALLET_BONUS_TIERS.length; index++) {
        if (yuan >= WALLET_BONUS_TIERS[index].min) {
            mult = WALLET_BONUS_TIERS[index].mult;
            break;
        }
    }
    return Math.floor(yuan * WALLET_RATE * mult / 10) * 10;
}

/** 把每档按钮上的「多少分 / 多送多少」按档位表重填一遍，避免手写数字和算法对不上 */
/** 金额档位：动态生成 pick 按钮（模板只留空容器） */
// BUG-034：档位跟后端 PAY_TIERS 对齐（6/30/68/198），别一边五档一边四档；
// 以前这里带 1 元档，服务端按 6 元起算赠送，下单直接被打回
var WALLET_PICK_YUAN = [6, 30, 68, 198];
function renderWalletPicks() {
    var box = $('walletPicks');
    if (!box) return;
    var html = '';
    for (var index = 0; index < WALLET_PICK_YUAN.length; index++) {
        var yuan = WALLET_PICK_YUAN[index];
        var base = yuan * WALLET_RATE;
        var points = walletPointsFor(yuan);
        var bonus = points > base ? '多送 ' + (points - base) : '';
        html += '<button type="button" data-yuan="' + yuan + '">'
            + '<b>' + yuan + ' 元</b><span>' + points + ' 分</span>'
            + (bonus ? '<em>' + bonus + '</em>' : '')
            + '</button>';
    }
    box.innerHTML = html;
}

/** 「去支付」按钮上的文案：把金额和到账分亮在按钮上，按下前一眼看清付多少得多少 */
function walletPayLabel(yuan) {
    return '立即支付 ¥' + yuan + ' · 到账 ' + walletPointsFor(yuan) + ' 分';
}

/** 把「赠送梯度」一行行画出来：满多少元 × 几倍，数字全部来自档位表 */
function renderWalletTiers() {
    var box = $('walletTiers');
    if (!box) {
        return;
    }
    var html = '';
    for (var index = WALLET_BONUS_TIERS.length - 1; index >= 0; index--) {
        var value = WALLET_BONUS_TIERS[index];
        var current = walletYuanVal >= value.min;
        html += '<div class="wl-tier-item' + (current ? ' current' : '') + '">'
            + '<b>满 ' + value.min + ' 元</b><u>×' + value.mult.toFixed(1) + '</u>'
            + '</div>';
    }
    box.innerHTML = html;
}

/** 金额变了就把「到账多少分」跟着算一遍，让人一眼看清充多送多 */
function syncWalletPreview() {
    var yuan = walletYuan();
    // 2026-12-15：这个 b 会被下面的 innerHTML 重写掉，第二次进钱包时 $('walletPoints')
    // 已经是 null，原来的写法直接抛 TypeError，整个钱包弹窗都打不开。取不到就跳过。
    var pointsHint = $('walletPoints');
    if (pointsHint) {
        pointsHint.textContent = walletPointsFor(yuan);
    }
    var payBtn = $('btnWalletPay');
    if (payBtn && !walletBusy) {
        payBtn.innerHTML = '<span>立即支付 ¥' + yuan + '</span>'
            + '<em>到账 <b id="walletPoints">' + walletPointsFor(yuan) + '</b> 分 · 1 元 = 20 分</em>';
    }
    // 余额后面的「≈ ¥X」提示
    var yuanHint = $('walletYuanHint');
    if (yuanHint) {
        yuanHint.textContent = Math.floor(cachedBalance() / WALLET_RATE);
    }
    var picks = document.querySelectorAll('#walletPicks button');
    for (var index = 0; index < picks.length; index++) {
        picks[index].classList.toggle('active', parseInt(picks[index].getAttribute('data-yuan'), 10) === yuan);
    }
    renderWalletTiers();
}

/** 打开充值弹窗：先把余额读出来，再默认选中 1 元那一档 */
function openWallet() {
    walletYuanVal = 1;
    walletPendingOrder = null;
    stopOrderPoll();
    syncWalletPreview();
    show($('walletModal'));
    refreshWallet(true);
}

/** 关掉充值弹窗：顺手把轮询停掉，别在后台一直问服务端 */
function closeWallet() {
    stopOrderPoll();
    hide($('walletModal'));
    $('walletMsg').textContent = '';
}

/**
 * 当前选中的渠道叫什么，只用来拼提示文案。
 *
 * @returns {string} 微信 / 支付宝
 */
function walletChannelName() {
    return walletChannel === 'alipay' ? '支付宝' : '微信';
}

/**
 * 提交充值：只下单，不加分。
 *
 * <p>服务端生成订单号后返回 {@code payReady}：true 表示收银台已经能拉起来，等玩家付款、
 * 页面轮询到账；false 表示支付通道还没开通，把「联系管理员、报订单号」的提示原样摆出来。
 * 两种情况账本此刻都没动 —— 分数只在支付平台回调（或管理员确认）之后才加。
 */
async function submitRecharge() {
    if (walletBusy) {
        return;
    }
    var yuan = walletYuan();
    if (yuan < 1) {
        $('walletMsg').textContent = '充值金额至少 1 元';
        return;
    }
    if (yuan > WALLET_MAX_YUAN) {
        $('walletMsg').textContent = '单笔最多 ' + WALLET_MAX_YUAN + ' 元';
        return;
    }
    var btn = $('btnWalletPay');
    walletBusy = true;
    btn.disabled = true;
    btn.textContent = '下单中…';
    $('walletMsg').textContent = '';
    try {
        var data = await api('/api/pay/orders', {
            body: {
                playerName: walletPlayerName(),
                yuan: yuan,
                channel: walletChannel,
                roomId: S.roomId || null,
                token: S.token || null
            }
        });
        if (!data.payReady) {
            // 通道没开：不给假收银台，直接把单号和下一步告诉玩家
            $('walletMsg').textContent = data.message || '支付通道还没开通，请联系管理员';
            return;
        }
        walletPendingOrder = data.orderNo;
        $('walletMsg').textContent = '订单已创建，请用' + walletChannelName() + '完成支付，到账后自动加分…';
        startOrderPoll();
    } catch (e) {
        $('walletMsg').textContent = e.message || '下单失败';
    } finally {
        walletBusy = false;
        btn.disabled = false;
        btn.textContent = walletPayLabel(walletYuan());
    }
}

/** 开始按 2 秒一轮问订单状态 */
function startOrderPoll() {
    stopOrderPoll();
    walletPollTimer = setInterval(checkPendingOrder, 2000);
}

/** 停掉轮询；弹窗关掉、已经到账都要调 */
function stopOrderPoll() {
    if (walletPollTimer) {
        clearInterval(walletPollTimer);
        walletPollTimer = null;
    }
}

/**
 * 问一次订单状态：只有服务端说 PAID（钱真到账了）才刷新分数并关弹窗。
 *
 * <p>查失败就静默放过，下一轮再问 —— 网络抖一下不该让玩家以为钱没了。
 */
async function checkPendingOrder() {
    var orderNo = walletPendingOrder;
    if (!orderNo) {
        stopOrderPoll();
        return;
    }
    var data;
    try {
        data = await api('/api/pay/orders/' + encodeURIComponent(orderNo)
            + '?playerName=' + encodeURIComponent(walletPlayerName()));
    } catch (e) {
        return;
    }
    if (!data || data.status !== 'PAID') {
        return;
    }
    stopOrderPoll();
    walletPendingOrder = null;
    renderWalletBalance(data.balance || 0);
    toast('充值到账 ' + data.points + ' 分');
    // 在牌局里：分数加到了座位，马上拉一次状态，让分数当场就变
    if (S.roomId && S.token && typeof pollOnce === 'function') {
        pollOnce();
    }
    closeWallet();
}

/**
 * 绑定充值弹窗上的各种点击。
 *
 * <p>金额档位点一下就把金额填进去，预览跟着走；渠道按钮点一下换选中态；
 * 保证「按钮上写的分数」和「真正到账的分数」永远是同一个算法。
 */
function bindWallet() {
    renderWalletPicks();
    renderWalletTiers();
    $('btnOpenWallet').addEventListener('click', openWallet);
    $('btnCloseWalletMask').addEventListener('click', closeWallet);
    $('btnWalletCancel').addEventListener('click', closeWallet);
    $('btnWalletPay').addEventListener('click', submitRecharge);
    var picks = document.querySelectorAll('#walletPicks button');
    for (var pickIndex = 0; pickIndex < picks.length; pickIndex++) {
        picks[pickIndex].addEventListener('click', function () {
            walletYuanVal = parseInt(this.getAttribute('data-yuan'), 10) || 1;
            syncWalletPreview();
        });
    }
    var channels = document.querySelectorAll('#walletModal .wl-ch .wl-cht');
    for (var channelIndex = 0; channelIndex < channels.length; channelIndex++) {
        channels[channelIndex].addEventListener('click', function () {
            walletChannel = this.getAttribute('data-channel');
            for (var resetIndex = 0; resetIndex < channels.length; resetIndex++) {
                channels[resetIndex].classList.toggle('active', channels[resetIndex] === this);
            }
        });
    }
    bindMigrate();
}

/**
 * 换手机：旧机生成一张带签名的二维码，新机扫码（或粘贴）迁入。
 *
 * <p>2026-12-10 爸爸口径：换机走二维码，只带「积分 + 昵称 + 称号 + 历史最高分」，
 * 战绩留在旧手机。码是服务端签过名的，前端不用管校验，只管把字符串递过去。
 */
function bindMigrate() {
    var exportButton = $('btnMigExport');
    var importButton = $('btnMigImport');
    var scanButton = $('btnMigScan');
    var codeBox = $('migCode');
    var codeInput = $('migInput');
    var qrCanvas = $('migQrCanvas');

    if (exportButton) {
        exportButton.addEventListener('click', async function () {
            exportButton.disabled = true;
            try {
                var data = await api('/api/wallet/migrate?playerName='
                    + encodeURIComponent(walletPlayerName()));
                if (codeBox) {
                    codeBox.textContent = data.code;
                    codeBox.classList.add('has-code');
                }
                drawMigrateQr(qrCanvas, data.code);
                if (navigator.clipboard) {
                    navigator.clipboard.writeText(data.code).catch(function () { });
                }
                toast('换机码已生成（' + data.score + ' 分），让新手机扫这张码');
            } catch (error) {
                toast(error.message || '生成换机码失败', true);
            } finally {
                exportButton.disabled = false;
            }
        });
    }

    if (importButton) {
        importButton.addEventListener('click', function () {
            applyMigrateCode(codeInput ? (codeInput.value || '').trim() : '');
        });
    }

    if (scanButton) {
        scanButton.addEventListener('click', function () {
            var bridge = window.MajiangNative;
            if (!bridge || typeof bridge.scanQr !== 'function') {
                toast('这台设备没有相机，直接把换机码粘进输入框', true);
                return;
            }
            try {
                bridge.scanQr();
            } catch (error) {
                toast('相机打不开：' + (error && error.message ? error.message : error), true);
            }
        });
    }
}

/**
 * 把换机码画成二维码；码太长画不下就只留文字，照旧能粘。
 *
 * @param {HTMLCanvasElement} canvas 画布
 * @param {string} code 换机码
 */
function drawMigrateQr(canvas, code) {
    if (!canvas || !code || typeof qrDrawToCanvas !== 'function') {
        return;
    }
    try {
        qrDrawToCanvas(canvas, qrMakeMatrix(code), 180);
        canvas.classList.remove('hidden');
    } catch (error) {
        canvas.classList.add('hidden');
    }
}

/**
 * 迁入一张换机码：粘贴和扫码共用这一条路，别各写一遍。
 *
 * @param {string} code 换机码
 */
async function applyMigrateCode(code) {
    if (!code) {
        toast('先把旧手机的换机码扫进来或粘进来', true);
        return;
    }
    var importButton = $('btnMigImport');
    if (importButton) {
        importButton.disabled = true;
    }
    try {
        var data = await api('/api/wallet/migrate', {body: {code: code}});
        toast(data.message || '迁入成功');
        var codeInput = $('migInput');
        if (codeInput) {
            codeInput.value = '';
        }
        await refreshWallet(true);
    } catch (error) {
        toast(error.message || '迁入失败', true);
    } finally {
        if (importButton) {
            importButton.disabled = false;
        }
    }
}

/** 扫到换机码以后从这里回来：home.js 的扫码回调认 MJ1- 前缀就转到这里 */
window.onMigrateScanned = function (payload) {
    var text = typeof payload === 'string' ? payload : (payload && payload.text ? payload.text : '');
    var code = String(text || '').trim();
    if (!/^MJ1-/.test(code)) {
        toast('这张不是换机码', true);
        return;
    }
    var codeInput = $('migInput');
    if (codeInput) {
        codeInput.value = code;
    }
    applyMigrateCode(code);
};
