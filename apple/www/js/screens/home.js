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
                S.lanIp = lanInfo.ip;                // 记下这局是联机：离开时要把 LAN 收掉、退进程（2026-12-07 爸爸口径）
                markLanSession(true);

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
        addr = String(addr).trim().replace(/^https?:\/\//, '').replace(/\/+$/, '');
        // OO-02：房间列表接口下线后，光填地址已经不知道要进哪一间。
        // 允许一次填「IP:端口 房号」（房主「复制地址」复制出来就是这个格式），空格或斜杠隔开都认。
        var parts = addr.split(/[\s/]+/);
        if (!roomId && parts.length > 1) {
            roomId = parts[1].replace(/\D/g, '');
            addr = parts[0];
        }
        var host = addr.split(':')[0];
        var port = parseInt(addr.split(':')[1] || '8888', 10);
        if (!host || isNaN(port)) {
            throw new Error('地址格式不对，应为 IP:端口 房号，例如 10.0.2.2:18888 482913');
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
                // OO-02：房间列表下线了，不再「连上就进第一间」——那等于让房主把
                // 这一网段所有房号都报出来，谁扫一遍都知道有哪几桌。没房号就明说要房号。
                throw new Error('还差房号：填成「' + host + ':' + port + ' 房号」再试');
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
            markLanSession(true);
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
        markLanSession(true);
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
                        text: '没搜到附近的房间。让房主在大厅点「复制地址」，把那一整行（IP:端口 房号）发给你，原样填在这里就能直连（跨网段、路由器拦广播时用这条）。',
                        value: remember || '',
                        placeholder: '192.168.1.5:8888 482913'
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

    // 2.0.145：原先首页还有一颗「房间号加入」，第一步同样是广播扫、扫不到才问地址——
    // 和「搜索加入」走的是同一条路，广播被拦时两个按钮一样进不去（爸爸的判断）。
    // 而且「搜索加入」扫不到时本来就允许填房主地址直连，跨网段的能力一点没丢。
    // 所以这个按钮整块撤掉，只留「搜索加入」；joinByAddress 仍被它复用。

    // iOS 独有：房主那张码得在 App 里扫（系统相机扫开只会跳 Safari，那台机器上没有可连的页面）。
    // 安卓壳没有 scanQrCode 这个方法，按钮直接藏掉，不影响安卓。
    var qrJoinBtn = $('btnQrJoin');
    if (qrJoinBtn) {
        var qrBridge = window.MajiangNative;
        if (!qrBridge || typeof qrBridge.scanQrCode !== 'function') {
            qrJoinBtn.classList.add('hidden');
        } else {
            qrJoinBtn.classList.remove('hidden');
            qrJoinBtn.addEventListener('click', async function () {
                var self = this;
                var oldText = self.textContent;
                self.disabled = true;
                self.textContent = '取景中…';
                $('homeMsg').textContent = '对准房主的「扫码进房」二维码';
                try {
                    var res = await qrBridge.scanQrCode();
                    if (!res || !res.ok) {
                        var msg = (res && res.msg) || '扫码失败';
                        $('homeMsg').textContent = msg;
                        // 自己点了取消不用红着脸弹错，留一句「已取消」就够
                        if (msg.indexOf('取消') < 0) {
                            toast(msg, true);
                        }
                        return;
                    }
                    var target = parseQrJoinLink(res.code);
                    if (!target) {
                        toast('这个码不是本游戏的进房码', true);
                        return;
                    }
                    await joinByAddress(target.addr, target.roomId);
                } catch (e) {
                    $('homeMsg').textContent = e && e.message ? e.message : '扫码失败';
                } finally {
                    self.disabled = false;
                    self.textContent = oldText;
                }
            });
        }
    }

    /**
     * 把二维码里的内容拆成「ip:端口」+ 房号。
     * 房主那张码是 http://192.168.1.5:8888/?room=482913；
     * 万一扫到的是「复制地址」那种手写格式（192.168.1.5:8888 482913）也认，
     * 扫到什么都别让人再手输一遍。
     */
    function parseQrJoinLink(code) {
        var text = String(code || '').trim();
        if (!text) {
            return null;
        }
        var withRoom = text.match(/^(?:https?:\/\/)?([^/?#\s]+)[^\s]*?[?&]room=([0-9A-Za-z]+)/i);
        if (withRoom) {
            var hostPort = withRoom[1];
            if (hostPort.indexOf(':') < 0) {
                hostPort += ':8888';
            }
            return {addr: hostPort, roomId: withRoom[2]};
        }
        var plain = text.match(/^([0-9A-Za-z.-]+:[0-9]+)\s*\/?\s*([0-9]{3,})$/);
        if (plain) {
            return {addr: plain[1], roomId: plain[2]};
        }
        return null;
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
            // OO-02：连房号一起复制，对方在「搜索加入」里一次粘贴就能进，不用再来回问房间号
            var code = ($('lobbyCode') ? $('lobbyCode').textContent : '').trim();
            if (code && /^\d+$/.test(code)) {
                addr = addr + ' ' + code;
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

    // OO-06：房主出示二维码，朋友用相机扫一下就进房（按钮只在有对外地址时出现）
    var joinQrButton = $('btnShowJoinQr');
    if (joinQrButton) {
        joinQrButton.addEventListener('click', function () {
            openJoinQr();
        });
    }
    var closeJoinQrButton = $('btnCloseJoinQr');
    if (closeJoinQrButton) {
        closeJoinQrButton.addEventListener('click', closeJoinQr);
    }
    var joinQrMask = $('btnCloseJoinQrMask');
    if (joinQrMask) {
        joinQrMask.addEventListener('click', closeJoinQr);
    }

    // 准备：四家（电脑自动准备）都点了就直接开局，服务端一开局轮询就切到牌桌
    $('btnReady').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/ready', {body: {token: S.token, ticket: S.ticket}});
            pollOnce();
        } catch (e) {
            $('lobbyMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnAddAi').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/addAi', {body: {token: S.token, ticket: S.ticket}});
            pollOnce();
        } catch (e) {
            $('lobbyMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    // O-18：等待房间里点「离开」直接散桌，老人手一抖就把一桌人散了，先问一句
    $('btnLeaveLobby').addEventListener('click', function () {
        openConfirm({
            title: '离开房间？',
            text: '离开后这个座位就空出来了，房间里的人要重新等人。',
            okText: '离开',
            cancelText: '继续等',
            onOk: function () {
                leaveToHome('', true);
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
            if (typeof hideMenuTip === 'function') {
                hideMenuTip();      // 已经把菜单点开了，那句话就别再杵着
            }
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
            : '已退出房间', true);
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
                leaveToHome('', true);
            }
        });
    });

    $('btnNextHand').addEventListener('click', async function () {
        this.disabled = true;
        // BUG-024：以前点完一点反馈都没有，玩家以为没点上就连点；先给个「准备中」的样子
        var oldNextText = this.textContent;
        this.textContent = '准备中…';
        try {
            await api('/api/rooms/' + S.roomId + '/next', {body: {token: S.token, ticket: S.ticket}});
            hide($('overlay'));
            pollOnce();
        } catch (e) {
            toast(e.message, true);
        } finally {
            this.disabled = false;
            this.textContent = oldNextText;
        }
    });

    // 首页插画牌面的翻转彩蛋（纯展示，不影响任何对局逻辑）
    bindHomeShowcase();
}

/* ------------------------------------------------------------------ */
/* 首页展示彩蛋：牌面翻转 + 标题翻转（对齐 PC 端定稿口径）              */
/* ------------------------------------------------------------------ */

/* 首页会重渲染，彩蛋只启一次，避免定时器越挂越多 */
var homeShowcaseStarted = false;

/** 动画时长与类名集中在这里，CSS 那边改时长时只改这一处 */
var HOME_SHOWCASE = {
    tileSelector: '#netMe i, #netFriend i, #linkQuad .lk-card',
    tileClass: 'axis-spin',
    tileDurationMs: 1100,
    tileMinDelayMs: 3000,
    tileMaxDelayMs: 10000,
    titleSelector: '.brand-title',
    titleClass: 'title-x-flip',
    titleMinDelayMs: 7000,
    titleMaxDelayMs: 14000
};

/**
 * 在 [min, max) 之间取一个随机毫秒数。
 * @param {number} min 下限（含）
 * @param {number} max 上限（不含）
 * @returns {number} 随机延迟
 */
function randomDelayBetween(min, max) {
    return min + Math.random() * (max - min);
}

/**
 * 给元素挂上动画类，到点自动摘掉。
 * 不用 animationend：首页切走时动画不播、事件也不来，链条会断在这儿。
 * @param {Element} element 目标元素
 * @param {string} className 动画类名
 * @param {number} durationMs 持续时间
 */
function flashClass(element, className, durationMs) {
    element.classList.add(className);
    window.setTimeout(function () {
        element.classList.remove(className);
    }, durationMs);
}

/**
 * 联机卡角标与连连看卡牌面：每隔 3~10 秒挑 1~2 张绕纵轴翻一圈。
 * 扇牌不参与——它自己有呼吸动画，再翻会显得乱（PC 定稿口径）。
 */
function startHomeTileSpin() {
    /** 收集当前还能翻的牌（正在翻的排除掉） */
    function collectIdleTiles() {
        var tiles = document.querySelectorAll(HOME_SHOWCASE.tileSelector);
        var idle = [];
        for (var index = 0; index < tiles.length; index++) {
            if (!tiles[index].classList.contains(HOME_SHOWCASE.tileClass)) {
                idle.push(tiles[index]);
            }
        }
        return idle;
    }

    /** 挑一批翻，然后排下一次 */
    function spinOneGroup() {
        var idle = collectIdleTiles();
        var count = Math.min(Math.random() < 0.5 ? 1 : 2, idle.length);
        for (var index = 0; index < count; index++) {
            var picked = idle.splice(Math.floor(Math.random() * idle.length), 1)[0];
            flashClass(picked, HOME_SHOWCASE.tileClass, HOME_SHOWCASE.tileDurationMs);
        }
        window.setTimeout(spinOneGroup, randomDelayBetween(
            HOME_SHOWCASE.tileMinDelayMs, HOME_SHOWCASE.tileMaxDelayMs));
    }

    window.setTimeout(spinOneGroup, randomDelayBetween(
        HOME_SHOWCASE.tileMinDelayMs, HOME_SHOWCASE.tileMaxDelayMs));
}

/**
 * 标题「青岛麻将」：每隔 7~14 秒绕横轴翻一圈，底下金线与副标题不动。
 */
function startHomeTitleFlip() {
    /** 翻一次标题，然后排下一次 */
    function flipTitleOnce() {
        var title = document.querySelector(HOME_SHOWCASE.titleSelector);
        if (title && !title.classList.contains(HOME_SHOWCASE.titleClass)) {
            flashClass(title, HOME_SHOWCASE.titleClass, 1000);
        }
        window.setTimeout(flipTitleOnce, randomDelayBetween(
            HOME_SHOWCASE.titleMinDelayMs, HOME_SHOWCASE.titleMaxDelayMs));
    }

    window.setTimeout(flipTitleOnce, randomDelayBetween(
        HOME_SHOWCASE.titleMinDelayMs, HOME_SHOWCASE.titleMaxDelayMs));
}

/**
 * 首页展示彩蛋的统一入口：牌面翻转 + 标题翻转。
 * 老内核（html.legacy，由兼容探针挂上）3D 层叠会闪，整套不启。
 */
function bindHomeShowcase() {
    if (homeShowcaseStarted) {
        return;
    }
    if (document.documentElement.classList.contains('legacy')) {
        return;
    }
    homeShowcaseStarted = true;
    startHomeTileSpin();
    startHomeTitleFlip();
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
    // iOS 的 UA 里没有 Chrome/Android，原样显示会变成「Chrome ? / Android ?」
    var ios = ua.match(/ OS ([\d_]+) /);
    if (ios) {
        lines.push('iOS ' + ios[1].replace(/_/g, '.') + ' / WKWebView');
    } else {
        lines.push('内核 Chrome ' + (chrome ? chrome[1] : '?') + ' / Android ' + (android ? android[1] : '?'));
    }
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
