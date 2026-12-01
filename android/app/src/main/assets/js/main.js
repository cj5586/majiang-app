/* 青岛麻将 · 启动：版本戳与初始化 */
'use strict';

/* 版本号：每改一次就往上加一格，首页右下角显示，装完机一眼认出是不是新包 */
var APP_VERSION = '1.4.38';

/**
 * 初始化分步容错：某个模块在个别机型上抛错时，不能把后面的绑定一起带崩。
 * （曾经出现过设置按钮没反应：前面的步骤在旧 WebView 上抛异常，initSettings 根本没执行到）
 */
function safeInit(name, fn) {
    try {
        fn();
    } catch (e) {
        if (window.console && console.error) {
            console.error('[init] ' + name + ' 失败: ' + (e && e.message ? e.message : e));
        }
    }
}

function init() {    // 内核太老的机器停在说明页，别再往破版面上硬铺
    if (window.__compatBlocked) {
        return;
    }
    // 先把页面结构铺上（结构在 js/views/*.js），下面这些绑定才找得到元素
    safeInit('mountViews', mountViews);
    safeInit('refreshHomeRules', refreshHomeRules);
    safeInit('initSettings', initSettings);
    // 声音要等玩家摸一下才许出声，绑定放在最前面，越早解锁越好
    safeInit('initAudio', initAudio);
    safeInit('bindRules', bindRules);
    safeInit('initConfirm', initConfirm);
    safeInit('initHistory', initHistory);
    safeInit('initTutorial', initTutorial);
    // 先把上次的分数摆上，再去认人查分：占位是 "--"，不能让人先看到假的数
    safeInit('paintCachedBalance', paintCachedBalance);
    // 先认人再刷分：昵称是账本的账号，顺序反了会拿旧值去查分
    safeInit('restoreProfile', restoreProfile);
    safeInit('bindHome', bindHome);
    // 局间休息的连连看：屏幕结构在 views/link.js，玩法与绑定在 screens/link.js
    safeInit('initLinkGame', initLinkGame);
    safeInit('bindTable', bindTable);
    // 档案卡与聊天都要等视图挂好、认完人再绑
    safeInit('initProfile', initProfile);
    safeInit('initChat', initChat);
    safeInit('prepareFaces', prepareFaces);
    safeInit('showScreen', function () { showScreen('home'); });
    safeInit('bootModeVideos', bootModeVideos);
    safeInit('initVersionDebug', initVersionDebug);
    safeInit('bindClickFallback', bindClickFallback);
    // 如果上次是蓝牙加入者，杀进程后重启自动恢复
    safeInit('btAutoRestore', function () {
        if (typeof window.btAutoRestore === 'function') {
            try { window.btAutoRestore(); } catch (e) {}
        }
    });
    // 空格 / 回车：直接打出选中的那张（默认就是刚摸上来的那张，废牌不用再点）
    window.addEventListener('keydown', function (e) {
        if (e.key !== ' ' && e.key !== 'Enter') {
            return;
        }
        if (!$('overlay').classList.contains('hidden')
            || !$('winFx').classList.contains('hidden')
            || !$('settingsModal').classList.contains('hidden')
            || !$('rulesModal').classList.contains('hidden')
            || !$('changelogModal').classList.contains('hidden')
            || !$('historyModal').classList.contains('hidden')
            || !$('shareModal').classList.contains('hidden')
            || !$('confirmModal').classList.contains('hidden')) {
            return;
        }
        var tag = (document.activeElement || {}).tagName || '';
        if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') {
            return;
        }
        var btn = document.querySelector('#actions button[data-act="DISCARD"]');
        if (!btn || S.busy) {
            return;
        }
        e.preventDefault();
        btn.click();
    });
    // 窗口大小一变，牌墙可用的宽高就变了，重新算一次缩放
    var fitTimer = 0;
    window.addEventListener('resize', function () {
        if (fitTimer) {
            clearTimeout(fitTimer);
        }
        fitTimer = setTimeout(function () {
            fitTimer = 0;
            if (S.view) {
                fitWalls(S.view);
            }
        }, 120);
    });
}

/**
 * 隐藏调试面板：连点首页右下角版本号 5 次打开。
 * <p>
 * 单机推送失效时轮询要 4 秒才兜底，玩家只会觉得「AI 卡住了」。
 * 有了这个面板，现场就能看出是 WS 没连上、连上但没收到推送，还是轮询自己停了。
 * 面板只读不影响牌局，点一下面板任意位置即可关闭。
 */
function initVersionDebug() {
    var ver = $('homeVersion');
    if (!ver) {
        return;
    }
    var taps = 0;
    var resetTimer = 0;
    var panel = null;
    var tickTimer = 0;

    function ago(ts) {
        if (!ts) {
            return '从未';
        }
        var s = Math.round((Date.now() - ts) / 1000);
        return s <= 1 ? '刚刚' : (s + ' 秒前');
    }

    function line(label, value) {
        return '<div style="display:flex;justify-content:space-between;padding:3px 0;">'
            + '<span style="color:#9aa;">' + label + '</span>'
            + '<span style="color:#fff;">' + value + '</span></div>';
    }

    function paint() {
        if (!panel) {
            return;
        }
        var ws = (window.LanWs && LanWs.stats) ? LanWs.stats() : null;
        var html = ''
            + '<div style="font-weight:bold;color:#ffd479;margin-bottom:6px;">v' + APP_VERSION + ' 运行状态</div>'
            + line('推送模式', S.soloPush ? '单机 WS' : '仅轮询')
            + line('WS 连接', ws ? (ws.open ? '已连接' : '未连接') : '不支持')
            + line('最后收到推送', ws ? ago(ws.lastRecvAt) : '-')
            + line('连续抖动', ws ? String(ws.shortFailures) : '-')
            + line('轮询次数', String(S.pollCount || 0))
            + line('最后轮询成功', ago(S.pollOkAt))
            + line('当前阶段', (S.view && S.view.phase) || '不在牌桌')
            + line('等待出牌座位', S.view && S.view.currentSeat != null ? String(S.view.currentSeat) : '-')
            + line('我的座位', S.view && S.view.mySeat != null ? String(S.view.mySeat) : '-')
            + line('网络异常', S.netDown ? '是' : '否')
            + '<div style="margin-top:8px;color:#789;font-size:11px;text-align:center;">点任意处关闭</div>';
        panel.innerHTML = html;
    }

    function close() {
        if (tickTimer) {
            clearInterval(tickTimer);
            tickTimer = 0;
        }
        if (panel && panel.parentNode) {
            panel.parentNode.removeChild(panel);
        }
        panel = null;
    }

    function open() {
        if (panel) {
            return;
        }
        panel = document.createElement('div');
        // 老内核不认 inset，四边必须分开写
        panel.style.cssText = 'position:fixed;top:0;right:0;bottom:0;left:0;z-index:99999;'
            + 'background:rgba(0,0,0,.88);color:#fff;font-size:13px;line-height:1.5;'
            + 'padding:24px 18px;overflow:auto;-webkit-user-select:none;';
        panel.addEventListener('click', close);
        document.body.appendChild(panel);
        paint();
        tickTimer = setInterval(paint, 500);
    }

    ver.addEventListener('click', function () {
        taps++;
        if (resetTimer) {
            clearTimeout(resetTimer);
        }
        resetTimer = setTimeout(function () {
            taps = 0;
        }, 1200);
        if (taps >= 5) {
            taps = 0;
            open();
        }
    });
}

/**
 * 首页两张模式卡的 mp4 图标：VideoKit 统一负责老内核起播、循环和切屏挂起。 * 视频默认 opacity:0，底下压着静态麻将牌；确认真出帧后才挂 is-playing。
 * 8 秒仍播不起来就删掉 video，任何机型都不会留下原生播放按钮。
 */
function bootModeVideos() {
    var vids = document.querySelectorAll('#home video.mode-gif');
    Array.prototype.forEach.call(vids, function (v) {
        // 根据父元素 class 判断源：mode-solo → images/mode-solo.mp4，mode-online → images/mode-online.mp4
        var card = v.closest('.mode-card');
        var src = card && card.classList.contains('mode-online')
            ? 'images/mode-online.mp4' : 'images/mode-solo.mp4';

        // 暂停只负责收回画面；续播、看门狗和切屏挂起全部由 VideoKit 统一处理
        v.addEventListener('pause', function () {
            if (v.parentNode) {
                v.parentNode.classList.remove('is-playing');
            }
        });
        VideoKit.play(v, {
            src: src,
            loop: true,
            group: 'home',
            giveUpAfterMs: 8000,
            onPlaying: function () {
                // 首帧真的渲染后才露出视频，静态牌在此之前一直垫着
                if (v.parentNode) {
                    v.parentNode.classList.add('is-playing');
                }
            },
            onGiveUp: function () {
                // 删掉节点才能保证原生播放按钮不再冒出来，只留下静态麻将牌
                VideoKit.release(v);
                if (v.parentNode) {
                    v.parentNode.classList.remove('is-playing');
                    v.parentNode.removeChild(v);
                }
            }
        });
    });
}

/**
 * 点击兜底：某个模块在个别机型上初始化失败时，它自己的 click 就没绑上。
 * 这里用事件委托再兜一层，保证「设置」这类入口始终能打开。
 */
function bindClickFallback() {
    document.addEventListener('click', function (e) {
        var node = e.target;
        while (node && node !== document) {
            if (node.id === 'btnOpenSettings') {
                if (!window.__settingsBound && typeof openSettingsPanel === 'function') {
                    openSettingsPanel();
                }
                return;
            }
            node = node.parentNode;
        }
    }, true);
}

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
} else {
    init();
}
