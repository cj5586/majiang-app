/* 青岛麻将 · 首页交互：开始单机、建房、加入房间 */
'use strict';

function bindHome() {
    // 充值弹窗与首页分数角标：进首页先静默读一次，后端没起来也不弹错
    bindWallet();
    refreshWallet(true);
    refreshHomeRules();

    $('btnSingleStart').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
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

    // ============ WiFi 局域网联机 ============

    // 房主：创建房间 → 切换 LAN 模式 → 拿到 IP → 进入大厅
    var lanHostBtn = $('btnLanHost');
    if (lanHostBtn) {
        lanHostBtn.addEventListener('click', async function () {
            var bridge = window.MajiangNative;
            if (!bridge || !bridge.startLan) {
                toast('当前不是 Android 端，LAN 启动不可用', true);
                return;
            }
            var name = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
            $('inputName').value = name;
            saveProfile();
            var oldText = this.textContent;
            this.disabled = true;
            this.textContent = '创建中...';
            $('homeMsg').textContent = '';
            try {
                var data = await api('/api/rooms', {
                    body: {
                        playerName: name,
                        roomName: name + ' 的联机局',
                        mode: 'lan',
                        settings: loadSettings()
                    }
                });
                var res = bridge.startLan(data.roomId);
                var lanInfo = {};
                try { lanInfo = JSON.parse(res); } catch (e) {}
                if (!lanInfo.ok) {
                    throw new Error((lanInfo.msg || 'LAN 启动失败'));
                }
                S.lanIp = lanInfo.ip;
                S.lanPort = lanInfo.port;
                S.lanWsPort = lanInfo.wsPort;
                $('homeMsg').textContent = '联机已就绪 · 房间号 ' + data.roomId
                    + ' · 地址 ' + (S.lanIp || '') + ':' + (S.lanPort || '') + '（WS ' + (S.lanWsPort || '') + '）';
                enterRoom(data.roomId, data.token);
            } catch (e) {
                $('homeMsg').textContent = e.message;
            } finally {
                this.disabled = false;
                this.textContent = oldText;
            }
        });
    }

    // 加入者：扫描附近房间 → 列表里选 → 进入
    var lanJoinBtn = $('btnLanJoin');
    if (lanJoinBtn) {
        lanJoinBtn.addEventListener('click', async function () {
            var bridge = window.MajiangNative;
            if (!bridge || !bridge.scanLan) {
                toast('当前不是 Android 端，LAN 搜索不可用', true);
                return;
            }
            var oldText = this.textContent;
            this.disabled = true;
            this.textContent = '扫描中...';
            $('homeMsg').textContent = '正在搜索附近房间...';
            try {
                var res = bridge.scanLan('4000');
                var rooms = [];
                try { rooms = JSON.parse(res); } catch (e) {}
                if (!rooms || rooms.length === 0) {
                    $('homeMsg').textContent = '没找到房间 — 请确认两台手机在同一 WiFi 下，或让房主先启动「创建房间」';
                    return;
                }
                var target = rooms[0];
                var ip = target.ip;
                apiBase = 'http://' + ip + ':' + (target.port || 8888);
                var name = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
                $('inputName').value = name;
                saveProfile();
                $('homeMsg').textContent = '连接 ' + ip + ' 中...';
                var joinData = await api('/api/rooms/join', {
                    body: { roomId: target.roomId, playerName: name, deviceToken: myDeviceToken() }
                });
                $('homeMsg').textContent = '已加入 ' + target.roomId;
                enterRoom(target.roomId, joinData.token);
                if (typeof LanWs !== 'undefined') {
                    var wsPort = target.wsPort || 8889;
                    LanWs.connect('ws://' + ip + ':' + wsPort);
                    LanWs.bind(target.roomId, joinData.token);
                }
            } catch (e) {
                var msg = (e && e.message) ? String(e.message) : '';
                if (msg.indexOf('Failed to fetch') >= 0 || msg.indexOf('NetworkError') >= 0) {
                    msg = '连接不上房主的服务器，请确认两台手机在同一 WiFi 下';
                } else if (msg.indexOf('服务器返回异常') >= 0) {
                    msg = '房主那边出了点问题，请让房主重新启动房间';
                } else if (!msg) {
                    msg = '加入失败，请稍后再试';
                }
                $('homeMsg').textContent = msg;
                apiBase = '';
            } finally {
                this.disabled = false;
                this.textContent = oldText;
            }
        });
    }

    // 手动连接：模拟器之间网络隔离、UDP 广播过不去时，用 host 端口转发直连房主
    var manualBtn = $('btnManualJoin');
    if (manualBtn) {
        manualBtn.addEventListener('click', async function () {
            var remember = '';
            try { remember = localStorage.getItem('manualHost') || ''; } catch (e) {}
            var addr = await openPrompt({
                title: '手动连接房主',
                text: '输入房主地址（IP:端口）。两个模拟器互连时，先在电脑执行两条命令（emulator-5554 换成房主的序列号）：'
                    + 'adb -s emulator-5554 forward tcp:18888 tcp:8888；'
                    + 'adb -s emulator-5554 forward tcp:18889 tcp:8889；'
                    + '然后这里填 10.0.2.2:18888',
                value: remember || '10.0.2.2:18888',
                placeholder: '10.0.2.2:18888'
            });
            if (!addr) {
                return;
            }
            addr = addr.replace(/^https?:\/\//, '').replace(/\/+$/, '');
            var host = addr.split(':')[0];
            var port = parseInt(addr.split(':')[1] || '8888', 10);
            if (!host || isNaN(port)) {
                $('homeMsg').textContent = '地址格式不对，应为 IP:端口，例如 10.0.2.2:18888';
                return;
            }
            try { localStorage.setItem('manualHost', addr); } catch (e) {}
            this.disabled = true;
            $('homeMsg').textContent = '连接 ' + host + ':' + port + ' 中...';
            // 加入者所有请求打到房主；失败时在 finally 里还原
            apiBase = 'http://' + host + ':' + port;
            try {
                var rooms = await api('/api/rooms');
                if (!rooms || !rooms.length) {
                    $('homeMsg').textContent = '连上了房主，但对方还没创建房间';
                    apiBase = '';
                    return;
                }
                var target = rooms[0];
                var name = ($('inputName').value || '').trim().slice(0, 5) || '玩家';
                $('inputName').value = name;
                saveProfile();
                var joinData = await api('/api/rooms/join', {
                    body: { roomId: target.roomId, playerName: name, deviceToken: myDeviceToken() }
                });
                $('homeMsg').textContent = '已加入 ' + target.roomId;
                enterRoom(target.roomId, joinData.token);
                // 端口转发时约定 WS 端口 = HTTP 端口 + 1（18888 → 18889）；连不上就靠轮询
                if (typeof LanWs !== 'undefined') {
                    LanWs.connect('ws://' + host + ':' + (port + 1));
                    LanWs.bind(target.roomId, joinData.token);
                }
            } catch (e) {
                var msg = (e && e.message) ? String(e.message) : '';
                if (msg.indexOf('Failed to fetch') >= 0 || msg.indexOf('NetworkError') >= 0) {
                    msg = '连不上该地址，请检查端口转发是否已执行（adb -s emulator-5554 forward tcp:18888 tcp:8888 / tcp:18889 tcp:8889）';
                } else if (!msg) {
                    msg = '加入失败，请稍后再试';
                }
                $('homeMsg').textContent = msg;
                apiBase = '';
            } finally {
                this.disabled = false;
            }
        });
    }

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

    // 准备：四家（电脑自动准备）都点了就直接开局，服务端一开局轮询就切到牌桌
    $('btnReady').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/ready', {body: {token: S.token}});
            pollOnce();
        } catch (e) {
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
        // 牌没打完就走要扣分，走之前把话说清楚，别让人回首页才发现分少了
        var midHand = S.view && S.view.phase && S.view.phase !== 'FINISHED';
        leaveToHome(midHand
            ? '已退出牌局，扣 ' + (S.view.quitPenalty || 2) + ' 分'
            : '已退出房间');
    });

    $('btnToggleLogs').addEventListener('click', function () {
        $('logDrawer').classList.add('open');
        show($('logMask'));
        // 抽屉一拉开就停在最新一条，想看历史自己往上拖
        var box = $('logs');
        if (box) {
            box.scrollTop = box.scrollHeight;
        }
    });
    $('btnCloseLogs').addEventListener('click', hideLogDrawer);
    $('logMask').addEventListener('click', hideLogDrawer);

    // 暂停：停轮询、停语音、停音乐，弹遮罩；再点继续恢复
    $('btnPause').addEventListener('click', function () {
        pauseGame();
    });
    $('btnResume').addEventListener('click', function () {
        resumeGame();
    });

    // 静音：一键关掉所有声音，再点一下恢复原来的音量
    $('btnMute').addEventListener('click', function () {
        toggleMute();
    });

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
        var ticket = adTicket;
        this.disabled = true;
        try {
            if (!ticket) {
                throw new Error('广告已失效，请重新观看');
            }
            // 票是服务端发的：前端跳过广告直接调这个接口也换不到分
            await api('/api/rooms/' + S.roomId + '/loan', {body: {token: S.token, ticket: ticket}});
            stopRewardedAd();
            toast('借分成功，可以继续了');
            pollOnce();
        } catch (e) {
            toast(e.message, true);
            // 票过期或被拒：收起广告页，重新点借分再看一遍
            if (e.message.indexOf('失效') >= 0 || e.message.indexOf('先看完') >= 0) {
                stopRewardedAd();
            }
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

/** 广告要看满多少秒（服务端会回一个更准的值，这里只做兜底） */
var AD_SECONDS = 30;
var adTicker = 0;
/** 到期时间戳：用 Date.now() 算，切后台时把这段时间补回去，后台待着不算看广告 */
var adDeadline = 0;
var adSeconds = AD_SECONDS;
var adHiddenAt = 0;
/** 服务端发的广告票：看完广告拿它换分，单次有效 */
var adTicket = '';

/**
 * 切到后台就暂停计时。
 *
 * <p>不这么做的话，点开广告直接按 Home，后台待 30 秒回来照样能领。
 * 这里把隐藏的那段时间加回到期时间上，等于只在前后台看得见的时候计时。
 */
document.addEventListener('visibilitychange', function () {
    if (!adDeadline) {
        return;
    }
    if (document.hidden) {
        if (!adHiddenAt) {
            adHiddenAt = Date.now();
        }
        return;
    }
    if (adHiddenAt) {
        adDeadline += Date.now() - adHiddenAt;
        adHiddenAt = 0;
    }
    tickAd();
});

/**
 * 放一段广告占位页。
 *
 * <p>真广告 SDK 还没接，但「看广告」得是真要花时间、且绕不过去的事：
 * 先向服务端领一张票，票到期（30 秒）后前端才放关闭按钮，点关闭拿票换分。
 * 切后台不计时，直接调借分接口没有票也换不到分。
 *
 * @param {number} amount 这次借多少分，写在按钮上
 */
async function startRewardedAd(amount) {
    var close = $('btnAdClose');
    var count = $('adCount');
    var tip = $('adTip');
    var bar = $('adBar');
    if (!S.roomId || !S.token) {
        toast('请先进桌再借分', true);
        return;
    }
    // 先领票：分数够、不在房间里会在这里就被挡下来，不白弹一次广告
    var roomId = S.roomId;
    stopRewardedAd();
    var data;
    try {
        data = await api('/api/rooms/' + roomId + '/adStart', {body: {token: S.token}});
    } catch (e) {
        toast(e.message, true);
        return;
    }
    // 领票期间已经退桌/换房：这张票作废，别把广告页盖到别的界面上
    if (S.roomId !== roomId) {
        return;
    }
    adTicket = (data && data.ticket) || '';
    adSeconds = data && data.seconds > 0 ? data.seconds : AD_SECONDS;
    adDeadline = Date.now() + adSeconds * 1000;
    adHiddenAt = 0;
    close.classList.add('hidden');
    close.disabled = false;
    close.textContent = '关闭广告，领取 ' + amount + ' 分';
    count.textContent = adSeconds + 's';
    tip.textContent = '广告播放中，看完才能领取借分';
    bar.style.width = '0%';
    show($('adMask'));
    clearInterval(adTicker);
    adTicker = setInterval(tickAd, 250);
}

/** 每 250ms 刷一次：读系统时钟算剩余，后台被节流也不会把时间吞掉 */
function tickAd() {
    if (!adDeadline || document.hidden) {
        return;
    }
    var remain = adDeadline - Date.now();
    var count = $('adCount');
    var bar = $('adBar');
    if (remain <= 0) {
        clearInterval(adTicker);
        adTicker = 0;
        adDeadline = 0;
        count.textContent = '已看完';
        $('adTip').textContent = '广告已看完，点下面领取借分';
        bar.style.width = '100%';
        $('btnAdClose').classList.remove('hidden');
        return;
    }
    count.textContent = Math.ceil(remain / 1000) + 's';
    bar.style.width = ((1 - remain / (adSeconds * 1000)) * 100).toFixed(1) + '%';
}

/** 收起广告页、停掉倒计时（退桌时也要收，票一并作废） */
function stopRewardedAd() {
    if (adTicker) {
        clearInterval(adTicker);
        adTicker = 0;
    }
    adDeadline = 0;
    adHiddenAt = 0;
    adTicket = '';
    var mask = $('adMask');
    if (mask) {
        hide(mask);
    }
}

/* ------------------------------------------------------------------ */
/* 房间与轮询                                                          */
/* ------------------------------------------------------------------ */

