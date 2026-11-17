/* 青岛麻将 · 首页交互：开始单机、建房、加入房间 */
'use strict';

function bindHome() {
    // 充值弹窗与首页分数角标：进首页先静默读一次，后端没起来也不弹错
    bindWallet();
    refreshWallet(true);
    refreshHomeRules();

    $('btnSingleStart').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim() || '玩家';
        $('inputName').value = name;
        saveProfile();
        this.disabled = true;
        $('homeMsg').textContent = '';
        try {
            var data = await api('/api/rooms', {
                body: {
                    playerName: name,
                    roomName: name + ' 的单机局',
                    mode: 'single',
                    settings: loadSettings()
                }
            });
            enterRoom(data.roomId, data.token);
        } catch (e) {
            $('homeMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnCopyCode').addEventListener('click', function () {
        var code = $('lobbyCode').textContent;
        if (navigator.clipboard) {
            navigator.clipboard.writeText(code).then(function () {
                toast('房间号已复制');
            }).catch(function () {
                toast('复制失败，请手动记下：' + code, true);
            });
        } else {
            toast('房间号：' + code);
        }
    });

    $('btnStart').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/start', {body: {token: S.token}});
            pollOnce();
        } catch (e) {
            // 分数见底不写提示：直接把借分广告拉起来，看完点领取就开得了局
            if (isBrokeMessage(e.message)) {
                startRewardedAd(S.loanAmount || 20);
            } else {
                $('lobbyMsg').textContent = e.message;
            }
        } finally {
            this.disabled = false;
        }
    });

    $('btnAddAi').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/addAi', {body: {token: S.token}});
            pollOnce();
        } catch (e) {
            $('lobbyMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    // 等待房间里借分：0 分开不了局，先把广告看完再落到座位上。
    // 加分的仍是 btnAdClose 那条路（借完 poll 一次，lobby 里的分数跟着变）
    $('btnLobbyLoan').addEventListener('click', function () {
        startRewardedAd(S.loanAmount || 20);
    });

    $('btnLeaveLobby').addEventListener('click', function () {
        leaveToHome();
    });

    $('btnExitGame').addEventListener('click', function () {
        leaveToHome('已退出房间');
    });

    $('btnToggleLogs').addEventListener('click', function () {
        $('logDrawer').classList.add('open');
        show($('logMask'));
    });
    $('btnCloseLogs').addEventListener('click', hideLogDrawer);
    $('logMask').addEventListener('click', hideLogDrawer);

    $('btnCloseDice').addEventListener('click', hideDice);
    $('btnRollDice').addEventListener('click', rollDiceNow);

    $('btnResultExit').addEventListener('click', function () {
        leaveToHome();
    });

    // 借分：先放一段 30 秒的广告，看完了才给关闭按钮，点了才真正加分。
    // 以前点一下就直接借到手，跟「看了广告」没有半点关系
    $('btnLoan').addEventListener('click', function () {
        startRewardedAd(S.loanAmount || 20);
    });

    $('btnAdClose').addEventListener('click', async function () {
        stopRewardedAd();
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/loan', {body: {token: S.token}});
            toast('借分成功，可以继续了');
            pollOnce();
        } catch (e) {
            toast(e.message, true);
        } finally {
            this.disabled = false;
        }
    });

    $('btnNextHand').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/next', {body: {token: S.token}});
            hide($('overlay'));
            pollOnce();
        } catch (e) {
            // 同上：分数见底直接进广告，别弹一句「请先借分」让人自己去找按钮
            if (isBrokeMessage(e.message)) {
                startRewardedAd(S.loanAmount || 20);
            } else {
                toast(e.message, true);
            }
        } finally {
            this.disabled = false;
        }
    });
}

/* ------------------------------------------------------------------ */
/* 首页规则与版本                                                      */
/* ------------------------------------------------------------------ */

/**
 * 牌匾下面那行规则：按当前设置现拼。
 *
 * <p>关掉的不写（不是写成「不可吃」），玩家一眼看到的就是这桌实际怎么打；
 * 花牌作将、字牌可扭是这套牌的基本盘，没有开关，永远写上。
 *
 * @returns {string} 用「 · 」连起来的规则串
 */
function homeRulesText() {
    var s = loadSettings();
    var list = [];
    if (s.require258) {
        list.push('258 做将');
    }
    list.push('花牌作将');
    if (s.hunEnabled) {
        list.push('混牌');
    }
    if (s.allowChi) {
        list.push('可吃');
    }
    if (s.selfDrawOnly) {
        list.push('只准自摸');
    }
    if (s.pingDu8) {
        list.push('平度 8 张');
    }
    if (s.kouTing) {
        list.push('可扣听');
    }
    if (s.huangZhuangDouble) {
        list.push('荒庄翻倍');
    }
    if (s.multiWinMode === 'ALL') {
        list.push('一炮多响全算');
    } else if (s.multiWinMode === 'FIRST') {
        list.push('一炮多响算第一家');
    }
    list.push('字牌可扭');
    return list.join(' · ');
}

/** 规则行和版本号都刷一遍：进首页、改完设置回首页都要调 */
function refreshHomeRules() {
    var rules = $('homeRules');
    if (rules) {
        rules.textContent = homeRulesText();
    }
    var ver = $('homeVersion');
    if (ver) {
        ver.textContent = 'v' + APP_VERSION;
    }
}

/* ------------------------------------------------------------------ */
/* 看广告借分                                                          */
/* ------------------------------------------------------------------ */

/**
 * 服务端说的是不是「分数见底」。
 *
 * <p>见底了只能靠看广告借分，而提示语本身没有地方可以点，所以碰到这种错
 * （「你的分数已见底，看一段广告借 20 分再开局」「请先借分或结束牌局」）
 * 一律不写提示，直接把广告拉起来。
 *
 * @param {string} message 接口报的错
 * @returns {boolean}
 */
function isBrokeMessage(message) {
    var m = message || '';
    return m.indexOf('见底') >= 0 || m.indexOf('先借分') >= 0;
}

/** 广告要看满多少秒，走完这一整段才给关闭按钮 */
var AD_SECONDS = 30;
var adTicker = 0;
var adLeft = 0;

/**
 * 放一段广告占位页。
 *
 * <p>真广告 SDK 还没接，这里先把「看广告」做成真要花时间的事：
 * 30 秒里只有倒计时和进度条、没有关闭按钮，走完才放人；
 * 点了关闭才去调借分接口。以前点一下立刻到账，和「看了广告」没有半点关系。
 *
 * @param {number} amount 这次借多少分，写在按钮上
 */
function startRewardedAd(amount) {
    var close = $('btnAdClose');
    var count = $('adCount');
    var tip = $('adTip');
    var bar = $('adBar');
    adLeft = AD_SECONDS;
    clearInterval(adTicker);
    close.classList.add('hidden');
    close.disabled = false;
    close.textContent = '关闭广告，领取 ' + amount + ' 分';
    count.textContent = adLeft + 's';
    tip.textContent = '广告播放中，看完才能领取借分';
    bar.style.width = '0%';
    show($('adMask'));
    adTicker = setInterval(function () {
        adLeft--;
        if (adLeft <= 0) {
            clearInterval(adTicker);
            adTicker = 0;
            count.textContent = '已看完';
            tip.textContent = '广告已看完，点下面领取借分';
            bar.style.width = '100%';
            close.classList.remove('hidden');
            return;
        }
        count.textContent = adLeft + 's';
        bar.style.width = ((AD_SECONDS - adLeft) / AD_SECONDS * 100).toFixed(1) + '%';
    }, 1000);
}

/** 收起广告页、停掉倒计时（退桌时也要收，别让计时器在后台空转） */
function stopRewardedAd() {
    if (adTicker) {
        clearInterval(adTicker);
        adTicker = 0;
    }
    hide($('adMask'));
}

/* ------------------------------------------------------------------ */
/* 房间与轮询                                                          */
/* ------------------------------------------------------------------ */

