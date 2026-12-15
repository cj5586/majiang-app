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
                /* 单机推送不可用：什么都不用做，轮询本来就在跑，照样打牌 */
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
    /** 因为「搜索加入」没搜到房间才来扫码：扫码取消或失败时要自动退回手动填地址 */
    var joinFallbackPending = false;

    /**
     * 拉起原生扫一扫。
     * <p>只有安卓壳有 MajiangNative.scanQr（iOS 走 ios-bridge 的 scanQrCode，这里不掺和）；
     * 没有这个桥就返回 false，调用方自己退回手动填地址，不要让用户点了没反应。
     *
     * @returns {boolean} 相机是否已经打开
     */
    function startQrScanFromPage() {
        var bridge = window.MajiangNative;
        if (!bridge || typeof bridge.scanQr !== 'function') {
            return false;
        }
        $('homeMsg').textContent = '正在打开相机…对准房主的二维码';
        try {
            bridge.scanQr();
            return true;
        } catch (error) {
            toast('相机打不开：' + (error && error.message ? error.message : error), true);
            return false;
        }
    }

    /** 手动填房主地址：跨网段、路由器拦广播时用，「搜索加入」的老退路 */
    async function openManualJoinPrompt() {
        var remember = '';
        try {
            remember = localStorage.getItem('manualHost') || '';
        } catch (error) {
            remember = '';
        }
        var address = await openPrompt({
            title: '手动连接房主',
            text: '没搜到附近的房间，也没扫到码。让房主在房间里点「复制地址」，把那一整行（IP:端口 房号）发给你，原样填在这里就能直连。',
            value: remember,
            placeholder: '192.168.1.5:8888 482913'
        });
        if (address) {
            await joinByAddress(address);
        }
    }

    /**
     * 原生扫到码以后从这里回来。
     * <p>码里是一条网址（`http://IP:端口/?room=房号`），兼容房主「复制地址」那种
     * 「IP:端口 房号」文本；解析出地址和房号后复用 joinByAddress，不再另写一条加入路。
     */
    window.onQrScanned = function (payload) {
        var data = payload || {};
        if (typeof payload === 'string') {
            try { data = JSON.parse(payload); } catch (error) { data = {}; }
        }
        if (!data.ok || !data.text) {
            // 扫码取消 / 没扫到：如果这一趟是「搜索加入没搜到」引过来的，
            // 直接接上手动填地址，别让用户停在首页不知道下一步点哪
            if (joinFallbackPending) {
                joinFallbackPending = false;
                $('homeMsg').textContent = '没扫到二维码，改用房主地址直连';
                openManualJoinPrompt().catch(function (error) {
                    $('homeMsg').textContent = (error && error.message) ? error.message : '加入失败';
                });
                return;
            }
            $('homeMsg').textContent = data.msg || '没扫到二维码，再扫一次';
            return;
        }
        joinFallbackPending = false;
        var scanned = String(data.text).trim();
        // 换机码（MJ1- 开头）：交给钱包的迁入流程，别当成房间二维码去解析房号
        if (scanned.indexOf('MJ1-') === 0) {
            if (typeof window.onMigrateScanned === 'function') {
                window.onMigrateScanned(scanned);
            } else {
                $('homeMsg').textContent = '这是换机码，请在钱包里点「扫码迁入」';
            }
            return;
        }
        var hostMatch = scanned.match(/([0-9]{1,3}(?:\.[0-9]{1,3}){3}):([0-9]{2,5})/);
        var roomMatch = scanned.match(/[?&]room=([0-9]{3,8})/);
        var host = hostMatch ? hostMatch[1] : '';
        var port = hostMatch ? hostMatch[2] : '';
        var roomId = roomMatch ? roomMatch[1] : '';
        if (!roomId) {
            // 「IP:端口 房号」的老格式：地址后面直接跟房号
            var tailMatch = scanned.match(/\s(?:房号)?([0-9]{3,8})\b/);
            if (tailMatch) { roomId = tailMatch[1]; }
        }
        if (!host || !roomId) {
            $('homeMsg').textContent = '这张码里没有房号，让房主在房间里重新出示一次';
            return;
        }
        $('homeMsg').textContent = '正在加入房间 ' + roomId + '…';
        joinByAddress(host + ':' + port, roomId).catch(function (error) {
            $('homeMsg').textContent = (error && error.message) ? error.message : '加入失败，请再扫一次';
        });
    };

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
                    // 广播扫不到（路由器拦广播 / 跨网段 / 房主刚开房）：先试扫房主的二维码，
                    // 相机打不开、扫码被取消再落回手动填地址，两条路都不丢
                    $('homeMsg').textContent = '没搜到附近的房间，试试扫房主的二维码';
                    joinFallbackPending = true;
                    if (startQrScanFromPage()) {
                        return;
                    }
                    joinFallbackPending = false;
                    await openManualJoinPrompt();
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
            await api('/api/rooms/' + S.roomId + '/addAi', {body: {token: S.token, ticket: S.ticket}});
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
                leaveToHome('');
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
                leaveToHome('');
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
            await api('/api/rooms/' + S.roomId + '/next', {body: {token: S.token, ticket: S.ticket}});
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

    // 首页插画牌面的翻转彩蛋（纯展示，不影响任何对局逻辑）
    bindHomeShowcase();
    startHomeAmbientFx();
}

/* ------------------------------------------------------------------ */
/* 首页展示彩蛋：牌面翻转 + 标题翻转（对齐 PC 端定稿口径）              */
/* ------------------------------------------------------------------ */

/* 首页会重渲染，彩蛋只启一次，避免定时器越挂越多 */
var homeShowcaseStarted = false;

/** 动画时长与类名集中在这里，CSS 那边改时长时只改这一处 */
var HOME_SHOWCASE = {
    tileSelector: '#netMe i, #netFriend i, #lkHomeBoard .lk-t',
    tileClass: 'axis-spin',
    tileDurationMs: 1100,
    // 2.1.6：频率从 3~10 秒降到 20 秒（±2 秒），一次随机翻 1~2 张。
    // 原来那档是「要看清效果」的调试节奏，正式观感太吵。
    tileMinDelayMs: 18000,
    tileMaxDelayMs: 22000,
    titleSelector: '.brand-title',
    titleClass: 'title-x-flip',
    // 标题跟牌面同步，也是 20 秒（±2 秒）
    titleMinDelayMs: 18000,
    titleMaxDelayMs: 22000
};

/**
 * 彩蛋只在「首页 + 页面可见」时演。
 * 早先的做法是进首页只演 30 秒就彻底停手（满帧 3D 一直循环会顶满一个核），
 * 但那让 20 秒一次的节奏根本演不出来。改成常驻节奏 + 不可见就不翻：
 * 切到牌桌/后台时元素虽然还在 DOM 里，也不会再去碰它们（定时器空转一次，成本可忽略）。
 * @returns {boolean} 现在该不该翻
 */
function homeShowcaseVisible() {
    if (document.visibilityState && document.visibilityState !== 'visible') {
        return false;
    }
    if (typeof currentScreen !== 'undefined' && currentScreen !== 'home') {
        return false;
    }
    return true;
}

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
        if (!homeShowcaseVisible()) {
            window.setTimeout(spinOneGroup, randomDelayBetween(
                HOME_SHOWCASE.tileMinDelayMs, HOME_SHOWCASE.tileMaxDelayMs));
            return;
        }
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
 * 标题「青岛麻将」：每隔 20 秒绕横轴翻一圈，底下金线与副标题不动。
 */
function startHomeTitleFlip() {
    /** 翻一次标题，然后排下一次 */
    function flipTitleOnce() {
        if (!homeShowcaseVisible()) {
            window.setTimeout(flipTitleOnce, randomDelayBetween(
                HOME_SHOWCASE.titleMinDelayMs, HOME_SHOWCASE.titleMaxDelayMs));
            return;
        }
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
 * 老内核（Android 7/8 旧 WebView）3D 层叠会闪，整套不启。
 */
function bindHomeShowcase() {
    if (document.documentElement.classList.contains('legacy')) {
        return;
    }
    // 2.1.6：不再「只演 30 秒」，改成常驻 20 秒一次的节奏；
    // 离开首页或页面不可见时由 homeShowcaseVisible() 拦掉，不去碰隐藏的元素。
    if (homeShowcaseStarted) {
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
        var settings = loadSettings();
        var defs = [
            {on: !!settings.hunEnabled, t: '混牌'},
            {on: !!settings.kouTing, t: '扣听'},
            {on: !!settings.require258, t: '2-5-8作将'},
            {on: !!settings.pingDu8, t: '平度8张'}
        ];
        var html = '<span class="lbl">本桌规则</span>';
        for (var index = 0; index < defs.length; index++) {
            html += '<span class="chip ' + (defs[index].on ? 'gold' : 'off') + '">'
                + defs[index].t + '·' + (defs[index].on ? '开' : '关') + '</span>';
        }
        // 难度文案要跟设置页存的值对上：设置页单选框的 value 是 low/mid/high，
        // 这里以前写的是 easy/mid/hard —— 选「低级」「高级」都落到兜底，首页永远显示「中级」
        var levelTxt = ({ low: '初级', mid: '中级', high: '高级' })[settings.aiLevel] || '中级';
        html += '<span class="chip on-plain">出牌 ' + (settings.turnSeconds || 15) + ' 秒</span>';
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
        var elementNode = document.createElement('video');
        elementNode.muted = true;
        elementNode.playsInline = true;
        elementNode.preload = 'auto';
        elementNode.setAttribute('muted', '');
        elementNode.setAttribute('playsinline', '');
        elementNode.setAttribute('webkit-playsinline', '');
        elementNode.style.cssText = 'position:fixed;left:-20px;top:-20px;width:2px;height:2px;opacity:.01';
        elementNode.src = t[1];
        document.body.appendChild(elementNode);
        var playPromise = elementNode.play();
        if (playPromise && playPromise.catch) {
            playPromise.catch(function () {});
        }
        tasks.push({el: elementNode, row: row, name: t[0]});
    });

    setTimeout(function () {
        tasks.forEach(function (x) {
            var el = x.el;
            x.row.textContent = x.name
                + ' rs=' + el.readyState
                + ' net=' + el.networkState
                + ' paused=' + el.paused
                + ' t=' + (el.currentTime || 0).toFixed(1)
                + ' err=' + (el.error ? el.error.code : 0)
                + ' ' + (el.videoWidth ? el.videoWidth + 'x' + el.videoHeight : '无画面');
            try { el.pause(); } catch (e) {}
            el.removeAttribute('src');
            try { el.load(); } catch (e) {}
            if (el.parentNode) {
                el.parentNode.removeChild(el);
            }
        });
        var audios = document.querySelectorAll('audio');
        var extra = '\n【音频】audio 元素 ' + audios.length;
        for (var index = 0; index < audios.length; index++) {
            var src = String(audios[index].currentSrc || audios[index].src || '').split('/').pop();
            extra += '\n ' + src.slice(0, 26) + ' paused=' + audios[index].paused;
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
    var value = message || '';
    return value.indexOf('见底') >= 0 || value.indexOf('先借分') >= 0;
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
        // BUG-108：领借分票据要带票（票据能换分，比开局还敏感）
        data = await api('/api/rooms/' + roomId + '/adStart', {body: {token: S.token, ticket: S.ticket}});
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
    var footTarget = {
        rules: 'btnOpenRules',
        history: 'btnOpenHistory',
        skin: 'btnOpenSettings',
        voice: 'btnOpenSettings'
    };
    document.querySelectorAll('#home .home-foot .ft').forEach(function (btn) {
        // 用 onclick 覆盖式绑定，refreshHomeRules 每次刷新都会调它也不会重复绑定
        btn.onclick = function () {
            var target = $(footTarget[this.getAttribute('data-foot')]);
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
/* 首页常驻装饰动效：从 CSS animation 改由 MjFx 低帧驱动（v2.79）。
   见 js/core/fx-scheduler.js 顶部：WebView 里满帧动画会吃满一个 CPU 核。

   2.1.2：2.1.0 治发热时被整批 animation:none 掉的装饰，全部接回来 ——
   背景暖光斑、光束慢转、金尘上浮、印章浮动、掌柜摇摆、招手光点、
   牌扇柔光明灭、连看卡蚂蚁线与接缝闪光。
   它们不恢复 CSS 动画（那是满帧跑），而是照原关键帧的参数重算，按类型分帧：
     明灭类（透明度来回）6fps —— 人眼分辨不出 6 帧和 60 帧的亮度台阶；
     位移/旋转类 12fps —— 再低就是一格一格地跳了。
   省电模式（MjFx.setEco）下调度器整体停，这些就全静止。 */

/* 金尘：十粒各自的起始延时和周期（照抄 v2.css 里 .fx-dust.d1~.d10 的最终生效值） */
var HOME_DUST = [
    { delay: 0, dur: 11 },
    { delay: 2.4, dur: 15 },
    { delay: 5.1, dur: 13 },
    { delay: 0.6, dur: 16 },
    { delay: 7.3, dur: 14 },
    { delay: 3.6, dur: 12.5 },
    { delay: 3.2, dur: 15.5 },
    { delay: 4.8, dur: 13.5 },
    { delay: 6.6, dur: 16.5 },
    { delay: 11.2, dur: 14.5 }
];

/**
 * 0~1 的往复曲线：0 -> 1 -> 0，正弦缓动，等价于 CSS 的 ease-in-out 半程。
 *
 * @param {number} phase 0~1 的相位
 * @returns {number} 0~1
 */
function homeWave(phase) {
    return 0.5 - 0.5 * Math.cos(phase * Math.PI * 2);
}

/**
 * 金尘的透明度曲线：照 mjDust 关键帧（0% 0 → 22% .8 → 66% .45 → 100% 0）。
 *
 * 2.1.5：原来淡入只占 12% 相位，9fps 下每步亮度跳 0.072 —— 十粒一起出生
 * 时看着就是一片在闪。把淡入拉到 22%、峰值从 .85 收到 .8，单步降到 0.037，
 * 肉眼基本只剩「浮上来」而看不出亮度台阶。
 *
 * @param {number} phase 0~1
 * @returns {number} 透明度
 */
function homeDustOpacity(phase) {
    if (phase < 0.22) {
        return phase / 0.22 * 0.8;
    }
    if (phase < 0.66) {
        return 0.8 - (phase - 0.22) / 0.44 * 0.35;
    }
    return 0.45 * (1 - (phase - 0.66) / 0.34);
}

function startHomeAmbientFx() {
    if (!window.MjFx) {
        return;
    }
    var home = document.getElementById('home');
    if (!home) {
        return;
    }
    var tiles = [];
    var fan = document.getElementById('homeFan');
    if (fan) {
        tiles = Array.prototype.slice.call(fan.querySelectorAll('.tile'));
    }
    var glows = Array.prototype.slice.call(home.querySelectorAll('.home-grid .mode .card-glow'));
    var warm = home.querySelector('.home-fx .fx-warm');
    var brandLine = home.querySelector('.home-top .brand .brand-line');
    var rings = Array.prototype.slice.call(home.querySelectorAll('.mode .net-art .n .n-ring'));

    /* 2.1.2 接回来的这批 */
    var ray = home.querySelector('.home-fx .fx-ray:not(.r2)');
    var dusts = Array.prototype.slice.call(home.querySelectorAll('.home-fx .fx-dust'));
    var orb = home.querySelector('.home-bg .fx-orb');
    var seal = home.querySelector('.home-top .brand .seal');
    var heroBody = home.querySelector('.mode.hero .hero-call .hc-body');
    var heroDots = Array.prototype.slice.call(home.querySelectorAll('.mode.hero .hero-call .hc-dot'));
    var fanGlow = home.querySelector('.mode.hero .fan .fan-glow');
    var holes = Array.prototype.slice.call(document.querySelectorAll('#lkHomeBoard .lk-hole'));
    var spark = document.querySelector('#lkHomeBoard .lk-hole .lk-spark');
    /* 第二批：原先只挂在伪元素 / box-shadow 上的那几处 */
    var modeWarps = Array.prototype.slice.call(home.querySelectorAll('.mode .mode-warm'));
    var btnHalo = home.querySelector('#btnSingleStart .btn-halo');
    var pairGlows = Array.prototype.slice.call(home.querySelectorAll('#lkHomeBoard .lk-pair-glow'));
    var wires = Array.prototype.slice.call(home.querySelectorAll('#lkHomeBoard .lk-hole .lk-wire'));

    var tileData = tiles.map(function (element) {
        var css = window.getComputedStyle(element);
        return {
            element: element,
            r: parseFloat(css.getPropertyValue('--r')) || 0,
            y: parseFloat(css.getPropertyValue('--y')) || 0,
            rIn: parseFloat(css.getPropertyValue('--r-in')) || 0,
            yIn: parseFloat(css.getPropertyValue('--y-in')) || 0,
            delay: parseFloat(css.getPropertyValue('animation-delay')) || 0
        };
    });

    document.body.classList.add('fx-eco');
    window.MjFx.clear();
    window.MjFx.resume();
    // 屏幕闸：不在首页时这些元素是 display:none，照样写样式等于白做样式重算。
    // 真机实测：牌桌上一动不动，CPU 也有 25%，把这里挡住直接掉到 0.1%。
    var homeOnly = function () {
        return typeof currentScreen === 'string' && currentScreen === 'home';
    };

    /* 慢组（8fps）：全是明灭 / 呼吸。
       2.1.5：原来 6fps + 大幅起伏，每步透明度跳 0.1~0.16、牌扇每步位移 1~2px，
       真机上看着就是「一颤一颤」的闪。这里不改功耗路线（还是低帧调度），
       而是把「幅度 × 周期」重新算平：周期拉长 1.4~2 倍、幅度收到一半左右，
       单步变化降到 0.06 以内 —— 台阶还在，但低于人眼在柔和暖光上的分辨阈值。 */
    window.MjFx.add(function (seconds) {
        // 牌扇 4.8 秒一轮轻合轻开，5 张依次错开 0.09 秒；摆幅减半（原来单步 1~2px 会跳）
        var index;
        for (index = 0; index < tileData.length; index++) {
            var data = tileData[index];
            var phase = ((seconds + data.delay) % 4.8) / 4.8;
            var wave = homeWave(phase);
            var rotate = data.r + (data.rIn - data.r) * wave * 0.5;
            var shift = data.y + (data.yIn - data.y) * wave * 0.5;
            data.element.style.transform = 'rotate(' + rotate.toFixed(2) + 'deg) translateY('
                + shift.toFixed(2) + 'px)';
        }
        // 三张卡的呼吸光 9 秒，三张错开 3 秒（幅度 0.62~1.0）
        for (index = 0; index < glows.length; index++) {
            var glowPhase = ((seconds + index * 3) % 9) / 9;
            glows[index].style.opacity = (0.62 + 0.38 * homeWave(glowPhase)).toFixed(3);
        }
        // 底部暖光 12 秒（真实元素，不走 CSS 变量：实测写 root 变量会触发全文档重算，8fps 就 40%+）
        if (warm) {
            var bottomPhase = (seconds % 12) / 12;
            warm.style.opacity = (0.66 + 0.34 * homeWave(bottomPhase)).toFixed(3);
        }
        // 标题金线 7.2 秒缩放+明暗（幅度收到 0.78~1）
        if (brandLine) {
            var titlePhase = (seconds % 7.2) / 7.2;
            var titleWave = homeWave(titlePhase);
            brandLine.style.transform = 'scaleX(' + (0.78 + 0.22 * titleWave).toFixed(3) + ')';
            brandLine.style.opacity = (0.76 + 0.24 * titleWave).toFixed(3);
        }
        // 牌扇后那团柔光 4.2 秒：0.7 -> 1 的明灭 + 极轻微缩放（mjFanGlow）
        if (fanGlow) {
            var fanWave = homeWave((seconds % 4.2) / 4.2);
            fanGlow.style.opacity = (0.7 + 0.3 * fanWave).toFixed(3);
            fanGlow.style.transform = 'translate(-50%, -50%) scale('
                + (0.97 + 0.06 * fanWave).toFixed(3) + ')';
        }
        // 印章 7.8 秒轻轻浮一下：rotate -3deg -> -2.2deg，上浮 0.7vh
        if (seal) {
            var sealWave = homeWave((seconds % 7.8) / 7.8);
            seal.style.transform = 'rotate(' + (-3 + 0.8 * sealWave).toFixed(2) + 'deg) translateY('
                + (-0.7 * sealWave).toFixed(2) + 'vh)';
        }
        // 招手光点 4.5 秒，三个错开 0.75 秒（幅度收小，原来 0.55~0.95 每步跳 0.095）
        for (index = 0; index < heroDots.length; index++) {
            var dotWave = homeWave(((seconds + index * 0.75) % 4.5) / 4.5);
            heroDots[index].style.transform = 'translateY(' + (-0.7 * dotWave).toFixed(2) + 'vh) scale('
                + (1 + 0.1 * dotWave).toFixed(3) + ')';
            heroDots[index].style.opacity = (0.7 + 0.26 * dotWave).toFixed(3);
        }
        // 背景暖光斑已摘到文件末尾的 1fps 独立任务（2.1.9 修整屏闪烁），不要再放回这里
        // 连看卡接缝那颗闪光 3.6 秒（原来 1.8 秒，单步跳 0.155 就是这一颗在「闪」）
        if (spark) {
            var sparkWave = homeWave((seconds % 3.6) / 3.6);
            spark.style.transform = 'scale(' + (0.84 + 0.3 * sparkWave).toFixed(3) + ')';
            spark.style.opacity = (0.72 + 0.28 * sparkWave).toFixed(3);
        }
        // 三张卡的暖光在卡面慢慢漂 12 秒，三张错开 4 秒（mjCardGlowDrift）
        for (index = 0; index < modeWarps.length; index++) {
            var warmWave = homeWave(((seconds + index * 4) % 12) / 12);
            modeWarps[index].style.transform = 'translate3d(' + (-14 + 36 * warmWave).toFixed(2) + '%, '
                + (2 - 6 * warmWave).toFixed(2) + '%, 0) scale(' + (1 + 0.14 * warmWave).toFixed(3) + ')';
            modeWarps[index].style.opacity = (0.68 + 0.28 * warmWave).toFixed(3);
        }
        // 主按钮外圈呼吸 5.4 秒：0.42 -> 0.92（原来 0.18->1，单步跳 0.163）
        if (btnHalo) {
            btnHalo.style.opacity = (0.42 + 0.5 * homeWave((seconds % 5.4) / 5.4)).toFixed(3);
        }
        // 连看卡连上的那一对：金边光晕 4.2 秒一轮（原来 2.4 秒，单步跳 0.135）
        for (index = 0; index < pairGlows.length; index++) {
            pairGlows[index].style.opacity = (0.7 + 0.3 * homeWave((seconds % 4.2) / 4.2)).toFixed(3);
        }
    }, homeOnly, 8);

    /* 快组（9fps）：位移 / 旋转类。实测 12fps 首页要 54% 单核，9fps 掉到 40% 上下，
       金尘每帧挪 4~5px，缓慢上浮看不出台阶，20fps 又太费电 */
    window.MjFx.add(function (seconds) {
        // 联机卡两个空位的虚线圆环 12 秒转一圈（两个错开半圈）。
        // 2.1.5 从慢组挪过来：虚线圆环在 8fps 下每步跳 6 度，看着像「一格一格在闪」。
        var index;
        for (index = 0; index < rings.length; index++) {
            rings[index].style.transform = 'rotate('
                + ((seconds % 12) / 12 * 360 + index * 180).toFixed(1) + 'deg)';
        }
        // 光束 64 秒转一圈（mjRaySpin），translateZ(0) 是原来那条提升合成层的写法，保留
        if (ray) {
            ray.style.transform = 'translateZ(0) rotate(' + ((seconds % 64) / 64 * 360).toFixed(2) + 'deg)';
        }
        // 金尘：从底部浮上去 62vh，横向飘 2vw，同时放大并淡出（mjDust）
        for (index = 0; index < dusts.length && index < HOME_DUST.length; index++) {
            var conf = HOME_DUST[index];
            var phase = ((seconds + conf.delay) % conf.dur) / conf.dur;
            dusts[index].style.opacity = homeDustOpacity(phase).toFixed(3);
            dusts[index].style.transform = 'translate3d(' + (2 * phase).toFixed(2) + 'vw, '
                + (-62 * phase).toFixed(2) + 'vh, 0) scale('
                + (0.75 + 0.4 * phase).toFixed(3) + ')';
        }
        // 背景暖光斑已挪到 6fps 那组（整屏面积，不值得给高帧）
        // 掌柜人像 3.6 秒摇一下：上浮 2px、转 1 度（mjHeroSway）
        if (heroBody) {
            var swayWave = homeWave((seconds % 3.6) / 3.6);
            heroBody.style.transform = 'translateY(' + (-2 * swayWave).toFixed(2) + 'px) rotate('
                + (1 * swayWave).toFixed(2) + 'deg)';
        }
        // 连看卡两个空槽的蚂蚁线 1.6 秒走一格（lkSlot）：只有边框那几条虚线在位移
        if (holes.length) {
            var step = ((seconds % 1.6) / 1.6) * 8;
            var pos = step.toFixed(2) + 'px 0, ' + (-step).toFixed(2) + 'px 100%, 0 '
                + step.toFixed(2) + 'px, 100% ' + (-step).toFixed(2) + 'px, 0 0, 0 0';
            for (index = 0; index < holes.length; index++) {
                holes[index].style.backgroundPosition = pos;
            }
        }
        // 两格之间那道金色虚线 1.05 秒走一格（原 lkWire），只是背景位移，面积很小
        if (wires.length) {
            var wireShift = ((seconds % 1.05) / 1.05) * 11;
            var wirePos = (-wireShift).toFixed(2) + 'px 50%, 0 50%';
            for (index = 0; index < wires.length; index++) {
                wires[index].style.backgroundPosition = wirePos;
            }
        }
    }, homeOnly, 9);

    /* 背景暖光斑（整屏那层暖光）：2.1.9 从 8fps 慢组里单独摘出来，只给 1fps。
       它是首页唯一会引发「整屏闪一下」的动效。真机 1200x542 录屏逐帧差分定位：
       26 秒里稳定闪 4~5 次，每次 2 帧、约 78ms，整屏平均差 14~15/255，热点固定在
       第二张卡附近；异常帧里第二、三张卡的文字/按钮整块没画出来，露出后面的牌桌图。
       逐项排除：停调度器 0 次、隐藏光束/底部暖光仍闪、去掉 will-change 仍闪、
       把这一层冻成静止且不提升层 0 次、单给 1fps 2D translate 0 次 —— 元凶就是这层。
       现在它不挂 will-change、只用 2D transform、每秒写一次，退回普通绘制（不是常驻
       合成层），代价是每秒重绘一次整屏暖光；30 秒周期下每步亮度只差 0.006，看不出台阶。 */
    if (orb) {
        window.MjFx.add(function (seconds) {
            var orbWave = homeWave((seconds % 30) / 30);
            orb.style.transform = 'translate(' + (-3 + 6 * orbWave).toFixed(2) + '%, '
                + (-2 + 5 * orbWave).toFixed(2) + '%) scale('
                + (1 + 0.05 * orbWave).toFixed(3) + ')';
            orb.style.opacity = (0.82 + 0.18 * orbWave).toFixed(3);
        }, homeOnly, 1);
    }
}
