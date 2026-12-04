/* 青岛麻将 · 首页交互：开始单机、建房、加入房间 */
'use strict';

function bindHome() {
    // 充值弹窗与首页分数角标：进首页先静默读一次，后端没起来也不弹错
    bindWallet();
    refreshWallet(true);
    refreshHomeRules();
    bindHomeFoot();
    bindCompatDiag();

    $('btnSingleStart').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim().slice(0, 8) || '玩家';
        $('inputName').value = name;
        saveProfile();
        this.disabled = true;
        $('homeMsg').textContent = '';
        try {
            var me = myProfileBrief();
            var data = await api('/api/rooms', {
                body: {
                    playerName: name,
                    roomName: name + ' 的单机局',
                    mode: 'single',
                    settings: loadSettings(),
                    avatar: me.avatar,
                    title: me.title,
                    vip: me.vip
                }
            });
            enterRoom(data.roomId, data.token, data.ticket);
            // 单机推送：牌局变化由服务端主动推，推送通了轮询就退成 4 秒一次的对账；
            // 推送起不来也没关系，保持原来的轮询，不影响打牌
            try {
                var soloBridge = window.MajiangNative;
                if (soloBridge && soloBridge.startSoloPush && window.LanWs) {
                    var push = JSON.parse(soloBridge.startSoloPush());
                    if (push && push.ok && push.wsPort) {
                        LanWs.connect('ws://127.0.0.1:' + push.wsPort);
                        LanWs.bind(data.roomId, data.token, data.ticket);
                        S.soloPush = true;
                    }
                }
            } catch (pushErr) {
                console.warn('单机推送不可用，继续轮询', pushErr);
            }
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
            var name = ($('inputName').value || '').trim().slice(0, 8) || '玩家';
            $('inputName').value = name;
            saveProfile();
            var oldText = this.textContent;
            this.disabled = true;
            this.textContent = '创建中...';
            $('homeMsg').textContent = '';
            try {
                var me = myProfileBrief();
                var data = await api('/api/rooms', {
                    body: {
                        playerName: name,
                        roomName: name + ' 的联机局',
                        mode: 'lan',
                        settings: loadSettings(),
                        avatar: me.avatar,
                        title: me.title,
                        vip: me.vip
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
                enterRoom(data.roomId, data.token, data.ticket);
            } catch (e) {
                $('homeMsg').textContent = e.message;
            } finally {
                this.disabled = false;
                this.textContent = oldText;
            }
        });
    }

    // 蓝牙一对一：不用 WiFi，两台手机配对后直接连
    var btBtn = $('btnBtBattle');
    if (btBtn) {
        btBtn.addEventListener('click', function () {
            openBtPanel();
        });
    }

    // 直连房主：模拟器 / 跨网段时 UDP 广播过不去，直接按 IP:端口 加入
    // O-35：带上房间号时只认这一个房间；不带就退到「连上以后进第一个等待中的房」老行为
    async function joinByAddress(addr, roomId) {
        addr = String(addr).replace(/^https?:\/\//, '').replace(/\/+$/, '');
        var host = addr.split(':')[0];
        var port = parseInt(addr.split(':')[1] || '8888', 10);
        if (!host || isNaN(port)) {
            throw new Error('地址格式不对，应为 IP:端口，例如 10.0.2.2:18888');
        }
        try { localStorage.setItem('manualHost', addr); } catch (e) {}
        $('homeMsg').textContent = '连接 ' + host + ':' + port + ' 中...';
        // 加入者所有请求打到房主；失败时还原，别让首页后面的请求还指着对面
        apiBase = 'http://' + host + ':' + port;
        try {
            var target = null;
            if (roomId) {
                // 指定的房间号必须真在：填错一位就进别人的桌，或者报一句「还没创建房间」更糟
                var info = await api('/api/rooms/' + encodeURIComponent(roomId));
                if (!info || !info.exists) {
                    throw new Error('房主这台机器上没有房间 ' + roomId + '，让他再念一遍房间号');
                }
                target = {roomId: roomId, ip: host, port: port};
            } else {
                var rooms = await api('/api/rooms');
                if (!rooms || !rooms.length) {
                    throw new Error('连上了房主，但对方还没创建房间');
                }
                target = rooms[0];
            }
            var name = ($('inputName').value || '').trim().slice(0, 8) || '玩家';
            $('inputName').value = name;
            saveProfile();
            var me = myProfileBrief();
            var joinData = await api('/api/rooms/join', {
                body: {
                    roomId: target.roomId, playerName: name, deviceToken: myDeviceToken(),
                    avatar: me.avatar, title: me.title, vip: me.vip
                }
            });
            $('homeMsg').textContent = '已加入 ' + target.roomId;
            enterRoom(target.roomId, joinData.token, joinData.ticket);
            // 端口转发时约定 WS 端口 = HTTP 端口 + 1（18888 → 18889）；连不上就靠轮询
            if (typeof LanWs !== 'undefined') {
                LanWs.connect('ws://' + host + ':' + (port + 1));
                LanWs.bind(target.roomId, joinData.token, joinData.ticket);
            }
        } catch (e) {
            apiBase = '';
            var msg = (e && e.message) ? String(e.message) : '';
            if (msg.indexOf('Failed to fetch') >= 0 || msg.indexOf('NetworkError') >= 0) {
                msg = '连接不上房主的服务器，请确认两台手机在同一 WiFi 下';
            } else if (!msg) {
                msg = '加入失败，请稍后再试';
            }
            throw new Error(msg);
        }
    }

    /**
     * 按广播扫到的那一条加入：扫到的条目自带 ip / port / wsPort / roomId。
     * O-35 把「搜索加入」和「房间号加入」两条路的落地合成一处，免得两边各写一份、改一处漏一处。
     */
    async function joinScanned(target) {
        var ip = target.ip;
        apiBase = 'http://' + ip + ':' + (target.port || 8888);
        var name = ($('inputName').value || '').trim().slice(0, 8) || '玩家';
        $('inputName').value = name;
        saveProfile();
        $('homeMsg').textContent = '连接 ' + ip + ' 中...';
        var me = myProfileBrief();
        var joinData = await api('/api/rooms/join', {
            body: {
                roomId: target.roomId, playerName: name, deviceToken: myDeviceToken(),
                avatar: me.avatar, title: me.title, vip: me.vip
            }
        });
        $('homeMsg').textContent = '已加入 ' + target.roomId;
        enterRoom(target.roomId, joinData.token, joinData.ticket);
        if (typeof LanWs !== 'undefined') {
            var wsPort = target.wsPort || 8889;
            LanWs.connect('ws://' + ip + ':' + wsPort);
            LanWs.bind(target.roomId, joinData.token, joinData.ticket);
        }
    }

    /** 广播扫一遍，扫不到 / 没原生桥都返回空数组（当没搜到处理） */
    function scanRooms(ms) {
        var bridge = window.MajiangNative;
        if (!bridge || !bridge.scanLan) {
            return [];
        }
        try {
            return JSON.parse(bridge.scanLan(String(ms || 4000))) || [];
        } catch (e) {
            return [];
        }
    }

    // 加入者：扫描附近房间 → 进入；扫不到就让玩家填房主地址直连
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
            var rooms = scanRooms(4000);
            try {
                if (!rooms.length) {
                    $('homeMsg').textContent = '没搜到房间，可以手动填写房主地址';
                    var remember = '';
                    try { remember = localStorage.getItem('manualHost') || ''; } catch (e) {}
                    var addr = await openPrompt({
                        title: '手动连接房主',
                        text: '没搜到附近的房间。输入房主地址（IP:端口）直连；两个模拟器互连时，先在电脑执行 adb -s emulator-5554 forward tcp:18888 tcp:8888 与 tcp:18889 tcp:8889，再填 10.0.2.2:18888。',
                        value: remember || '10.0.2.2:18888',
                        placeholder: '10.0.2.2:18888'
                    });
                    if (addr) {
                        await joinByAddress(addr);
                    }
                    return;
                }
                await joinScanned(rooms[0]);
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

    // O-35：按房间号加入。问一句房间号 → 同网段直接广播找（不用教人抄 IP）→
    // 广播不通（跨网段 / 热点 / 模拟器）再让他填房主地址；填错号会被服务端挡回来
    var codeJoinBtn = $('btnJoinByCode');
    if (codeJoinBtn) {
        codeJoinBtn.addEventListener('click', async function () {
            var code = await openPrompt({
                title: '输入房间号',
                text: '房间号写在房主大厅顶上（4 位数字，点一下就能复制）。同一个 WiFi 下会自动找到房主，不用填地址。',
                value: '',
                placeholder: '例如 8888'
            });
            if (!code) {
                return;
            }
            code = String(code).replace(/\s+/g, '');
            if (!code) {
                return;
            }
            var oldText = this.textContent;
            this.disabled = true;
            this.textContent = '找房间...';
            $('homeMsg').textContent = '正在找房间 ' + code + '...';
            try {
                // ① 先广播找：扫到的清单里挑房间号对得上的那一条，ip / 端口都由对方带过来
                var rooms = scanRooms(2500);
                var hit = null;
                for (var i = 0; i < rooms.length; i++) {
                    if (String(rooms[i].roomId) === code) {
                        hit = rooms[i];
                        break;
                    }
                }
                if (hit) {
                    await joinScanned(hit);
                    return;
                }
                // ② 没广播到：填房主地址直连（跨网段、热点、模拟器都走这条）
                var remember = '';
                try { remember = localStorage.getItem('manualHost') || ''; } catch (e) {}
                var addr = await openPrompt({
                    title: '房主地址',
                    text: '没搜到房间 ' + code + '。输入房主的地址（IP:端口，大厅里也能看到）直连；同一 WiFi 却搜不到，多半是路由器拦了广播。',
                    value: remember || '10.0.2.2:18888',
                    placeholder: '10.0.2.2:18888'
                });
                if (addr) {
                    await joinByAddress(addr, code);
                }
            } catch (e) {
                var msg = (e && e.message) ? String(e.message) : '';
                if (msg.indexOf('Failed to fetch') >= 0 || msg.indexOf('NetworkError') >= 0) {
                    msg = '连接不上房主的服务器，请确认两台手机在同一 WiFi 下';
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

    // O-35：房主复制「IP:端口」——跨网段 / 热点直连时对方填这一串就能进
    var copyConn = $('btnCopyConn');
    if (copyConn) {
        copyConn.addEventListener('click', function () {
            var addr = (S.lanIp || '') + ':' + (S.lanPort || 8888);
            if (!S.lanIp) {
                toast('这一桌没有对外地址（加入者视角不用复制）', true);
                return;
            }
            if (navigator.clipboard) {
                navigator.clipboard.writeText(addr).then(function () {
                    toast('地址已复制：' + addr);
                }).catch(function () {
                    toast('复制失败，请手动记下：' + addr, true);
                });
            } else {
                toast('地址：' + addr);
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

    // O-18：等待房间里点「离开」直接散桌，老人手一抖就把一桌人散了，先问一句
    $('btnLeaveLobby').addEventListener('click', function () {
        openConfirm({
            title: '离开房间？',
            text: '离开后这个座位就空出来了，房间里的人要重新等人。',
            okText: '离开',
            cancelText: '继续等',
            onOk: function () {
                leaveToHome();
            }
        });
    });

    // 右上角那个「⋯」：点开对局菜单，点空白处收起
    (function () {
        var btn = $('btnGameMenu');
        var menu = $('gameMenu');
        var mask = $('gameMenuMask');
        var card = $('gameMenuCard');
        if (!btn || !menu) {
            return;
        }
        function openMenu() {
            menu.classList.remove('hidden');
            menu.setAttribute('aria-hidden', 'false');
        }
        function closeMenu() {
            menu.classList.add('hidden');
            menu.setAttribute('aria-hidden', 'true');
        }
        window.closeGameMenu = closeMenu;
        btn.addEventListener('click', function (e) {
            e.stopPropagation();
            if (menu.classList.contains('hidden')) {
                openMenu();
            } else {
                closeMenu();
            }
        });
        if (mask) {
            mask.addEventListener('click', closeMenu);
        }
        if (card) {
            // 点了任一项就收起菜单，接着走它自己的逻辑
            card.addEventListener('click', function (e) {
                var item = e.target.closest ? e.target.closest('.t2-mb') : null;
                if (item) {
                    setTimeout(closeMenu, 0);
                }
            });
        }
    })();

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

    // O-18：结算页「返回首页」也是一下就走，先确认；分已经记下了，走不走都不影响账
    $('btnResultExit').addEventListener('click', function () {
        openConfirm({
            title: '返回首页？',
            text: '本局的分数已经记好了，回首页不影响。房间里的座位会空出来。',
            okText: '回首页',
            cancelText: '留在这桌',
            onOk: function () {
                leaveToHome();
            }
        });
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
            // 爸爸 2026-12-04：一次广告只加一份借分，欠得多就接着看下一段。
            // 把这个标记清掉，等待房间一刷新发现还不够就会自动再拉一段广告
            S.loanAdShown = false;
            toast('借分 +' + (S.loanAmount || 20) + ' 分');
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
        // BUG-024：以前点完一点反馈都没有，玩家以为没点上就连点；先给个「准备中」的样子
        var oldNextText = this.textContent;
        this.textContent = '准备中…';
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
            this.textContent = oldNextText;
        }
    });
}

/* ------------------------------------------------------------------ */
/* 首页规则与版本                                                      */
/* ------------------------------------------------------------------ */

/**
 * 牌匾下面那行规则：按当前设置现拼（拼接逻辑和房间等待页共用 rulesSummary）。
 *
 * @returns {string} 用「 · 」连起来的规则串
 */
function homeRulesText() {
    return rulesSummary(loadSettings());
}

/** 规则行和版本号都刷一遍：进首页、改完设置回首页都要调 */
function refreshHomeRules() {
    var rules = $('homeRules');
    if (rules) {
        var items = homeRulesText().split('·').map(function (s) {
            return s.trim();
        }).filter(function (s) {
            return !!s;
        });
        // 原型：开着的是金色 chip、关着的是灰色 chip，一眼看出这桌怎么打
        var s = loadSettings();
        var defs = [
            {on: !!s.hunEnabled, t: '混牌'},
            {on: !!s.kouTing, t: '扣听'},
            {on: !!s.require258, t: '2-5-8作将'},
            {on: !!s.pingDu8, t: '平度8张'}
        ];
        var html = '<span class="lbl">本桌规则</span>';
        for (var d = 0; d < defs.length; d++) {
            html += '<span class="chip ' + (defs[d].on ? 'gold' : 'off') + '">'
                + defs[d].t + '·' + (defs[d].on ? '开' : '关') + '</span>';
        }
        // 难度文案要跟设置页存的值对上：设置页单选框的 value 是 low/mid/high，
        // 这里以前写的是 easy/mid/hard —— 选「低级」「高级」都落到兜底，首页永远显示「中级」
        var levelTxt = ({ low: '初级', mid: '中级', high: '高级' })[s.aiLevel] || '中级';
        html += '<span class="chip on-plain">出牌 ' + (s.turnSeconds || 15) + ' 秒</span>';
        html += '<span class="chip on-plain">电脑 · ' + levelTxt + '</span>';
        rules.innerHTML = html;
    }
    // 每次刷新规则顺便把底栏入口重新绑一遍（模板重绘后事件不会丢）
    if (typeof bindHomeFoot === 'function') {
        bindHomeFoot();
    }
    var ver = $('homeVersion');
    if (ver) {
        ver.textContent = 'v' + APP_VERSION;
    }
}

/* ------------------------------------------------------------------ */
/* 兼容性诊断（版本号连点 5 下）                                       */
/* ------------------------------------------------------------------ */

var _diagTaps = 0;
var _diagTapTimer = 0;

/** 首页右下角版本号连点 5 下打开诊断面板，方便老机型用户截图反馈 */
function bindCompatDiag() {
    var ver = $('homeVersion');
    if (!ver || ver.__diagBound) {
        return;
    }
    ver.__diagBound = true;
    ver.addEventListener('click', function () {
        clearTimeout(_diagTapTimer);
        _diagTaps++;
        _diagTapTimer = setTimeout(function () { _diagTaps = 0; }, 1500);
        if (_diagTaps >= 5) {
            _diagTaps = 0;
            showCompatDiag();
        }
    });
}

/**
 * 诊断面板：内核版本、缩略图渲染结果、四类视频各自能不能起播、音频占用。
 * 全部写在一屏里，用户截图发过来就能定位。
 */
function showCompatDiag() {
    var old = document.getElementById('compatDiag');
    if (old) {
        old.parentNode.removeChild(old);
    }
    var box = document.createElement('div');
    box.id = 'compatDiag';
    box.style.cssText = 'position:fixed;left:0;top:0;right:0;bottom:0;z-index:3000;'
        + 'background:rgba(8,10,14,.96);color:#e6e6e6;font:11px/1.55 monospace;'
        + 'padding:14px;overflow:auto;-webkit-overflow-scrolling:touch';
    var close = document.createElement('button');
    close.textContent = '关闭';
    close.style.cssText = 'position:fixed;right:18px;top:12px;z-index:3001;padding:6px 14px;'
        + 'border:0;border-radius:6px;background:#c9a24a;color:#111;font:12px monospace';
    close.onclick = function () { box.parentNode.removeChild(box); };
    var pre = document.createElement('div');
    pre.style.cssText = 'margin-top:30px;white-space:pre-wrap;word-break:break-all';
    box.appendChild(pre);
    box.appendChild(close);
    document.body.appendChild(box);

    var ua = navigator.userAgent || '';
    var chrome = ua.match(/Chrome\/([\d.]+)/);
    var android = ua.match(/Android ([\d.]+)/);
    var lines = [];
    lines.push('内核 Chrome ' + (chrome ? chrome[1] : '?') + ' / Android ' + (android ? android[1] : '?'));
    lines.push('屏幕 ' + window.innerWidth + 'x' + window.innerHeight + ' dpr' + (window.devicePixelRatio || 1));
    lines.push('aspect-ratio ' + (window.CSS && CSS.supports && CSS.supports('aspect-ratio', '1/1') ? '支持' : '不支持'));
    lines.push('');
    lines.push('【设置页缩略图】');
    var th = document.querySelector('#themeGrid .theme-thumb');
    if (th) {
        var cs = getComputedStyle(th);
        var rect = th.getBoundingClientRect();
        lines.push('内置 ' + Math.round(rect.width) + 'x' + Math.round(rect.height)
            + ' bg=' + String(cs.backgroundImage || 'none').slice(0, 110));
    } else {
        lines.push('内置缩略图元素未找到');
    }
    var img = document.querySelector('.thumb-img');
    if (img) {
        lines.push('图片 ' + String(img.getAttribute('src') || '').slice(-30)
            + ' ' + img.naturalWidth + 'x' + img.naturalHeight + ' complete=' + img.complete);
    } else {
        lines.push('图片套系卡片未加载');
    }
    lines.push('');
    lines.push('【视频起播自检】');
    pre.textContent = lines.join('\n');

    var tests = [
        ['首页图标', 'images/mode-solo.mp4'],
        ['骰子', 'fx/dice/dice-1.mp4'],
        ['吃碰杠', 'fx/act/chi.mp4'],
        ['胡牌', 'fx/fenghuang.mp4']
    ];
    var tasks = [];
    tests.forEach(function (t) {
        var row = document.createElement('div');
        row.textContent = t[0] + ' 检测中…';
        pre.appendChild(row);
        var v = document.createElement('video');
        v.muted = true;
        v.playsInline = true;
        v.preload = 'auto';
        v.setAttribute('muted', '');
        v.setAttribute('playsinline', '');
        v.setAttribute('webkit-playsinline', '');
        v.style.cssText = 'position:fixed;left:-20px;top:-20px;width:2px;height:2px;opacity:.01';
        v.src = t[1];
        document.body.appendChild(v);
        var p = v.play();
        if (p && p.catch) {
            p.catch(function () {});
        }
        tasks.push({el: v, row: row, name: t[0]});
    });

    setTimeout(function () {
        tasks.forEach(function (x) {
            var v = x.el;
            x.row.textContent = x.name
                + ' rs=' + v.readyState
                + ' net=' + v.networkState
                + ' paused=' + v.paused
                + ' t=' + (v.currentTime || 0).toFixed(1)
                + ' err=' + (v.error ? v.error.code : 0)
                + ' ' + (v.videoWidth ? v.videoWidth + 'x' + v.videoHeight : '无画面');
            try { v.pause(); } catch (e) {}
            v.removeAttribute('src');
            try { v.load(); } catch (e) {}
            if (v.parentNode) {
                v.parentNode.removeChild(v);
            }
        });
        var audios = document.querySelectorAll('audio');
        var extra = '\n【音频】audio 元素 ' + audios.length;
        for (var i = 0; i < audios.length; i++) {
            var src = String(audios[i].currentSrc || audios[i].src || '').split('/').pop();
            extra += '\n ' + src.slice(0, 26) + ' paused=' + audios[i].paused;
        }
        extra += '\n【页面内 video】' + document.querySelectorAll('video').length + ' 个';
        var tail = document.createElement('div');
        tail.textContent = extra;
        pre.appendChild(tail);
    }, 1500);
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

/** 首页底栏四个文字入口：直接转发到已有按钮，不新增逻辑 */
function bindHomeFoot() {
    var k = {
        rules: 'btnOpenRules',
        history: 'btnOpenHistory',
        skin: 'btnOpenSettings',
        voice: 'btnOpenSettings'
    };
    document.querySelectorAll('#home .home-foot .ft').forEach(function (btn) {
        // 用 onclick 覆盖式绑定，refreshHomeRules 每次刷新都会调它也不会重复绑定
        btn.onclick = function () {
            var target = $(k[this.getAttribute('data-foot')]);
            if (target) {
                target.click();
            }
        };
    });
    // 整张「单机」卡片都能点：以前只有按钮能点，插画一块压着按钮就点不动了
    var hero = $('modeSingle');
    if (hero) {
        hero.onclick = function (e) {
            if (e && e.target && e.target.id === 'btnSingleStart') {
                return;
            }
            var btn = $('btnSingleStart');
            if (btn) {
                btn.click();
            }
        };
    }
}
