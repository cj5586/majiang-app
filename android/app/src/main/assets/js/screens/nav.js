/* 青岛麻将 · 页面导航：三块屏幕切换、单机/联机模式、房间轮询与渲染入口 */
'use strict';

/* ------------------------------------------------------------------ */
/* 页面切换                                                            */
/* ------------------------------------------------------------------ */

/* 当前停在哪个屏幕：只有真的换屏才播转场，牌局轮询里的重复调用不动画 */
var currentScreen = null;

function showScreen(name) {
    var changed = currentScreen !== name;
    currentScreen = name;
    ['home', 'lobby', 'game', 'link', 'solitaire', 'pengpeng', 'memory'].forEach(function (id) {
        if (id === name) {
            show($(id));
        } else {
            hide($(id));
        }
    });
    // 装饰动效（呼吸/流光/圆环/托管提示）由调度器按低帧驱动，
    // 离开这些页面立即停，否则定时器会在看不见的地方空转。
    if (window.MjFx) {
        // 换屏等于所有弹窗都已经不在了：遮盖计数不清零的话，只要有一次
        // 漏调 uncover（离开房间、重建弹窗这类路径），后面整屏就再也不动
        if (changed) {
            window.MjFx.resetCover();
        }
        if (name === 'home' || name === 'lobby' || name === 'game') {
            window.MjFx.resume();
        } else {
            window.MjFx.stop();
        }
    }
    // display:none 不会停止解码：只恢复当前场景的组，离开后立即真正 pause
    if (window.VideoKit) {
        if (name === 'home') {
            VideoKit.resumeGroup('home');
        } else {
            VideoKit.suspendGroup('home');
        }
        if (name === 'game') {
            VideoKit.resumeGroup('game');
        } else {
            VideoKit.suspendGroup('game');
        }
    }
    // 每次回首页都按当前设置重写牌匾下面那行规则：设置里改过开关，回来就是新的
    if (name === 'home' && typeof refreshHomeRules === 'function') {
        refreshHomeRules();
    }
    if (name !== 'game') {
        hide($('overlay'));
        // 离开牌桌顺手收掉胡牌视频，别让它盖在首页/等待页上
        if (typeof stopWinFx === 'function') {
            stopWinFx();
        }
    } else if (typeof preloadDiceFx === 'function') {
        // 进牌桌前先把 1~6 点骰子 GIF 拉进缓存，第一次摇骰两颗都能立刻出图
        preloadDiceFx();
    }
    // 切屏转场：加了类才会播一次；动画结束摘掉，免得 transform 影响布局测量
    var el = $(name);
    if (changed && el) {
        el.classList.remove('screen-enter');
        void el.offsetWidth;
        el.classList.add('screen-enter');
        setTimeout(function () {
            el.classList.remove('screen-enter');
        }, 420);
    }
    // 背景音乐从进页面起就一直放着，切屏幕不停它（要关只能把音乐滑杆拉到 0）
}

function stopPolling() {
    if (S.pollTimer) {
        clearTimeout(S.pollTimer);
        S.pollTimer = null;
    }
}

/**
 * 座位凭据：房间号 + token 存在 sessionStorage 里。
 * <p>
 * 联机打牌时刷一下页面（或者手机锁屏回来浏览器把页面重载了）不用重新输房间号，
 * 页面起来自己就回到座位；关掉标签页才作废。
 */
var SEAT_KEY = 'mj_seat';

function rememberSeat(roomId, token, ticket) {
    try {
        sessionStorage.setItem(SEAT_KEY, JSON.stringify({roomId: roomId, token: token, ticket: ticket || null}));
    } catch (e) {
        // 隐私模式下存不了：不影响本局，只是刷新后要重新进
    }
}

function forgetSeat() {
    try {
        sessionStorage.removeItem(SEAT_KEY);
    } catch (e) {
        // 同上
    }
}

/**
 * 页面刚起来时试着回到上次的房间。
 * <p>
 * 服务端认 token：token 还在房间里就直接接着打（牌局中也能回），
 * 房间没了 / 座位被清掉就悄悄清掉凭据，当没这回事。
 */
function tryResumeSeat() {
    var raw = null;
    try {
        raw = sessionStorage.getItem(SEAT_KEY);
    } catch (e) {
        return;
    }
    if (!raw) {
        return;
    }
    var seat;
    try {
        seat = JSON.parse(raw);
    } catch (e) {
        forgetSeat();
        return;
    }
    if (!seat || !seat.roomId || !seat.token) {
        forgetSeat();
        return;
    }
    api('/api/rooms/' + seat.roomId + '/state?token=' + encodeURIComponent(seat.token)
            + '&ticket=' + encodeURIComponent(seat.ticket || ''))
        .then(function (view) {
            enterRoom(seat.roomId, seat.token, seat.ticket);
            toast('已回到房间 ' + seat.roomId);
            render(view);
        })
        .catch(function () {
            forgetSeat();
        });
}

/* 2026-12-07 爸爸口径：联机这局收摊就不能再把 8888 对全网开着。
 * 建房 / 加入成功时打一个标记（刷新页面也认），离开联机房时据此停 LAN、退进程。 */
var LAN_SESSION_KEY = 'qingdao.mahjong.lanSession';

function markLanSession(on) {
    try {
        if (on) {
            localStorage.setItem(LAN_SESSION_KEY, '1');
        } else {
            localStorage.removeItem(LAN_SESSION_KEY);
        }
    } catch (e) {
        // 隐私模式下 localStorage 可能不可写，退成「本次有效」
    }
}

function isLanSession() {
    try {
        return localStorage.getItem(LAN_SESSION_KEY) === '1';
    } catch (e) {
        return false;
    }
}

/**
 * 回首页。
 *
 * <p>2026-12-10 爸爸口径（S-01 选 C）：不再区分「自己点离开」和「被动掉出」——
 * 两种情况都只关联机服务、把 App 进程留着，回首页重新开一桌就行。
 *
 * @param {string} [notice] 首页顶上那行提示
 */
function leaveToHome(notice) {
    stopPolling();
    S.pollBusy = false;
    forgetSeat();
    // 蓝牙房间不管哪种角色，离开都收尾：房主关服务，加入者断连接
    try {
        if (window.MajiangNative && window.MajiangNative.btStopAll) {
            window.MajiangNative.btStopAll();
        }
    } catch (e) {
        // 浏览器里没有原生桥，忽略
    }
    var token = S.token;
    var ticket = S.ticket;
    var roomId = S.roomId;
    S.token = null;
    S.ticket = null;
    S.roomId = null;
    S.view = null;
    // O-01：出房间就清版本号，下次进来第一帧必定要全量
    S.stateSeq = 0;
    S.selectedId = null;
    S.autoDrawnId = null;
    var leaving = null;
    if (roomId && token) {
        leaving = api('/api/rooms/' + roomId + '/leave', {body: {token: token, ticket: ticket}});
    }
    hide($('overlay'));
    hide($('diceLayer'));
    // 广告页和它的倒计时一起收掉：留着的话，人在首页，计时器还在后面数
    if (typeof stopRewardedAd === 'function') {
        stopRewardedAd();
    }
    // 出了房间就把「借分广告已经自动弹过」忘掉：下次进房还是 0 分的话要再弹一次
    S.loanAdShown = false;
    hideLogDrawer();
    // 聊天抽屉也跟着收：回首页还挂着半截抽屉很怪
    if (typeof toggleChat === 'function') {
        toggleChat(false);
    }
    showScreen('home');
    $('homeMsg').textContent = notice || '';
    // 首页角标要跟着这一局的结果走：退房请求是异步的，等它把座位分落进账本
    // 再查一次分，否则首页显示的还是进桌之前那个数
    var sync = function () {
        refreshWallet(true);
    };
    // 联机房收摊：先让服务端把「离开」处理完，再停 LAN。
    // 2026-12-10 爸爸口径（S-01 选 C）：不管是自己点「离开」，还是房间被别人散了、
    // 被踢、轮询发现房没了，都只关掉 8888 与 UDP 广播，App 进程留着并回首页。
    // 想再开一桌，直接点首页那几个按钮就行，不用重开 App。
    var lanSession = isLanSession();
    var shutLan = function () {
        if (!lanSession) {
            return;
        }
        markLanSession(false);
        try {
            if (!window.MajiangNative) {
                return;
            }
            if (window.MajiangNative.stopLanQuiet) {
                window.MajiangNative.stopLanQuiet();
            }
        } catch (e) {
            // 浏览器里没有原生桥，忽略
        }
    };
    if (leaving && leaving.then) {
        leaving.then(function () { sync(); shutLan(); })
            .catch(function () { sync(); shutLan(); });
    } else {
        sync();
        shutLan();
    }
}

/* ------------------------------------------------------------------ */
/* 首页绑定                                                            */
/* ------------------------------------------------------------------ */

/** 切换单机 / 网络模式（初始化时也会调用，用来恢复上次的选择） */
function selectMode(mode) {
    S.mode = mode === 'online' ? 'online' : 'single';
    var online = S.mode === 'online';
    // 首页现在只摆一张「单机对战」卡片：modeOnline 不存在时不能直接解引用，
    // 否则 selectMode 一炸，init 里后面的 bindHome 就再也执行不到，整页按钮全哑
    var single = $('modeSingle');
    if (single) {
        single.classList.toggle('active', !online);
    }
    var onlineCard = $('modeOnline');
    if (onlineCard) {
        onlineCard.classList.toggle('active', online);
    }
}

function enterRoom(roomId, token, ticket) {
    S.roomId = roomId;
    S.token = token;
    // O-06：这一座的会话票据，来自入座/建房响应；没有就说明是老服务端
    S.ticket = ticket || null;
    S.roomId = roomId;
    S.token = token;
    S.selectedId = null;
    S.autoDrawnId = null;
    S.netDown = false;
    // O-01：换了房间，上一桌的状态版本号作废，别拿旧号码去问新房间
    S.stateSeq = 0;
    // P1：动作序号也从服务端起点重新起步（第一帧 state 回来时用 view.actSeq 填）
    S.actSeq = 0;
    // 默认不当成单机推送局：只有 home.js 单机开局、且 WS 真连上了才会置 true
    S.soloPush = false;
    // 进新房间先把上一桌的聊天清干净
    if (typeof resetChat === 'function') {
        resetChat();
    }
    if (typeof resetGameRenderCache === 'function') {
        resetGameRenderCache();
    }
    // 记住座位：刷新页面、断网重连都靠它回到原位
    rememberSeat(roomId, token, S.ticket);
    stopPolling();
    S.pollBusy = false;
    pollOnce();
}

/**
 * WebSocket 推送到达时调用（lan-ws.js 里触发）。
 * 如果推的就是当前房间，立刻拉一次状态，不用干等下一个轮询周期，
 * 加入者看到的出牌/摸牌反馈能快近一个 POLL_MS。
 *
 * @param roomId 广播里的房间号
 */
function refreshIfCurrentRoom(roomId) {
    if (!S.roomId || !S.token) {
        return;
    }
    if (roomId && roomId !== S.roomId) {
        return;
    }
    if (S.paused || S.pollBusy) {
        return;
    }
    if (S.pollTimer) {
        clearTimeout(S.pollTimer);
        S.pollTimer = null;
    }
    pollOnce();
}

async function pollOnce() {
    if (!S.roomId || !S.token) {
        return;
    }
    // 上一轮请求还在路上就别再叠一个，避免 WS 推送 + 轮询同时打过来
    if (S.pollBusy) {
        return;
    }
    S.pollBusy = true;
    stopPolling();
    var delay = POLL_MS;
    try {
        // O-01：带上上一帧的版本号，服务端内容没变就只回 {unchanged:true, seq}，
        // 这一小段不重绘、不重排，发热和流量都跟着降下来
        var view = await api('/api/rooms/' + S.roomId + '/state?token=' + encodeURIComponent(S.token)
            + '&ticket=' + encodeURIComponent(S.ticket || '')
            + (S.stateSeq ? '&since=' + S.stateSeq : ''));
        // 请求飞在路上时切到了后台：这一份先不画，回前台会立刻重新拉一次
        if (S.paused) {
            S.pollBusy = false;
            return;
        }
        // 抓到一帧「正在发牌」就开一个窗口：一局抓牌 16 批、每批 620ms，十几秒结束，
        // 窗口留点余量。抓牌期间轮询一律不降频（见文件末尾那段）。
        // 收到任何别的阶段就立刻关窗，回到平时的降频策略。
        if (view && view.phase === 'DEAL') {
            S.dealPhaseUntil = Date.now() + 20000;
        } else if (view && view.phase) {
            S.dealPhaseUntil = 0;
        }
        if (view && view.unchanged) {
            // 一帧都没变：只更新版本号和「还活着」的时间戳，界面一个像素都不动。
            // 聊天不算在房间状态里（单独一个接口），所以照样要拉一次，不然安静桌面上聊天会停住
            S.stateSeq = view.seq || S.stateSeq;
            // 牌面没变，但读秒要跟上：只校准计时器，不重画牌桌
            if (typeof applyLightTimer === 'function') {
                applyLightTimer(view);
            }
            S.pollFail = 0;
            S.pollCount = (S.pollCount || 0) + 1;
            S.pollOkAt = Date.now();
            if (S.netDown) {
                S.netDown = false;
                S.netDownSince = 0;
            }
            if (typeof pollChat === 'function') {
                pollChat();
            }
            S.pollBusy = false;
            if (!S.paused) {
                S.pollTimer = setTimeout(pollOnce, delay);
            }
            return;
        }
        if (view && typeof view.seq === 'number') {
            S.stateSeq = view.seq;
        }
        if (S.netDown) {
            // 恢复时别每次都喊：抖一下（不到 8 秒）静默续上，断得久了才给一句交代
            var downFor = Date.now() - (S.netDownSince || S.pollOkAt || Date.now());
            S.netDown = false;
            S.netDownSince = 0;
            if (downFor > 8000) {
                toast('已重新连上，牌局继续');
            }
        }
        S.pollFail = 0;
        // P1：动作序号跟着服务端走 —— 刷新 / 重进房间后本地从 1 数起会被当成重复请求丢回快照
        if (typeof view.actSeq === 'number' && view.actSeq > (S.actSeq || 0)) {
            S.actSeq = view.actSeq;
        }
        S.view = view;
        // 调试面板用：轮询次数与最后一次成功时间，用来判断推送失效后兜底有没有在工作
        S.pollCount = (S.pollCount || 0) + 1;
        S.pollOkAt = Date.now();
        // 调试出口：自动化脚本靠它读牌墙/座位，不影响界面
        window.__mv = view;
        render(view);
        // 聊天跟着状态轮询一起拉，内部自己按 1.5 秒节流
        if (typeof pollChat === 'function') {
            pollChat();
        }
        if (view.phase === 'RESPONSE') {
            delay = 300;
        } else if (view.phase === 'DEAL') {
            // 抓牌是一批一批地发（每批 4 张 = 两叠），轮询得比发牌快，
            // 不然一次跳过两批，看着就像一口气抓了四叠
            delay = 180;
        } else if (view.phase === 'TURN' && view.currentSeat === view.mySeat) {
            // 轮到我、等我出牌：这段时间服务端不会自己动，问得再勤内容也一样。
            // BUG-112：基线是 util.js 的 POLL_MS（700ms），这里放慢到 900ms。
            // 读秒是前端本地 250ms 自己走的表（不靠轮询），问得慢一点也不影响数字跳动。
            delay = 900;
        }
    } catch (e) {
        if (/房间|不存在|失效/.test(e.message)) {
            S.pollBusy = false;
            leaveToHome(e.message);
            return;
        }
        // 不是服务端拒绝，是网络断了（WiFi 抖、手机切网）：留在房间里自己重试，
        // 别把玩家踢回首页——局域网打牌难免碰上一两下抖动
        if (!$('home').classList.contains('hidden')) {
            $('homeMsg').textContent = e.message;
        }
        // 单次抖动不弹窗、不报「断开」：连续两次拉不到才提示一次，
        // 否则界面上就是「断开—重连」来回闪，其实牌一直在走
        S.pollFail = (S.pollFail || 0) + 1;
        S.pollErr = e.message;
        if (S.pollFail >= 2 && !S.netDown) {
            S.netDown = true;
            S.netDownSince = Date.now();
            toast('网络断了，正在重连…', true);
        }
        delay = 900;
    }
    // 后台待着时不排下一轮：回前台 appResume 会立刻补一次
    S.pollBusy = false;
    if (S.paused) {
        return;
    }
    // 单机推送在线时轮询只做兜底对账；WS 一断（锁屏/被回收）自动回到原频率。
        // 抓牌阶段（DEAL）是例外：那一批一批的牌只靠轮询看得见，降频就变成
        // 四秒才刷一次，一局抓牌十几秒被压成两三帧——玩家看到的就是「只抓了两手」。
        // 这里看的是「还在抓牌窗口内」，不看本帧 phase：抓牌间隙服务端会回
        // {unchanged:true}，那种帧没有 phase，按本帧判会误降频。
        var dealing = S.dealPhaseUntil && Date.now() < S.dealPhaseUntil;
        if (S.soloPush && window.LanWs && LanWs.isOpen() && delay < 4000 && !dealing) {
            delay = 4000;
        }
    S.pollTimer = setTimeout(pollOnce, delay);
}

function render(view) {
    if (view.phase === 'WAITING') {
        showScreen('lobby');
        renderLobby(view);
        return;
    }
    showScreen('game');
    renderGame(view);
}
/* 「托管中」提示的脉冲：改由 MjFx 低频驱动（v2.84）
   原来 CSS 用 filter: brightness 满帧跑，牌桌对局中单它一个就吃掉 90% CPU。
   这里换成 opacity 呼吸（0.82 ↔ 1，1.8 秒一个来回），走合成不走滤镜。 */
(function () {
    if (!window.MjFx) { return; }
    window.MjFx.add(function (seconds) {
        var label = document.getElementById('meManaged');
        if (!label || label.classList.contains('hidden')) { return; }
        var phase = (seconds % 1.8) / 1.8;
        var alpha = 0.82 + 0.18 * (0.5 - 0.5 * Math.cos(phase * 6.283185307));
        label.style.opacity = alpha.toFixed(3);
    }, function () {
        return typeof currentScreen === 'string' && currentScreen === 'game';
    });
})();
