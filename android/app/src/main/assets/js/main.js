/* 青岛麻将 · 启动：版本戳与初始化 */
'use strict';

/* 版本号：每改一次就往上加一格，首页右下角显示，装完机一眼认出是不是新包 */
var APP_VERSION = '1.4.24';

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
    // 先把上次的分数摆上，再去认人查分：占位是 "--"，不能让人先看到假的数
    safeInit('paintCachedBalance', paintCachedBalance);
    // 先认人再刷分：昵称是账本的账号，顺序反了会拿旧值去查分
    safeInit('restoreProfile', restoreProfile);
    safeInit('bindHome', bindHome);
    safeInit('bindTable', bindTable);
    // 档案卡与聊天都要等视图挂好、认完人再绑
    safeInit('initProfile', initProfile);
    safeInit('initChat', initChat);
    safeInit('prepareFaces', prepareFaces);
    safeInit('showScreen', function () { showScreen('home'); });
    safeInit('bootModeVideos', bootModeVideos);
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
 * 首页两张模式卡的 mp4 图标播不起来时的兜底。
 *
 * <p>部分国产 ROM（ColorOS / MIUI 等）的 WebView 会忽略 muted autoplay，
 * 或者在页面加载时就把 video 静音暂停，页面上留下一个原生播放按钮。
 * 所以这里反过来做：video 默认完全不显示（CSS 里 opacity:0），
 * 底下压着一张静态麻将牌；只有确认 currentTime 真的在走（timeupdate 回调）
 * 才挂 is-playing 把视频露出来。播不起来就删掉 video，静态牌一直留着，
 * 任何机型都不会出现"一个开始按钮一直摆在那"。
 */
function bootModeVideos() {
    var vids = document.querySelectorAll('#home video.mode-gif');
    if (!vids.length) {
        return;
    }

    function tryPlay(v) {
        if (v.__frozen || !v.parentNode) {
            return;
        }
        try {
            v.muted = true;
            v.loop = true;
            // 还没开始拉流就先 load 一次，部分机型初次不会自动预加载
            if (v.readyState === 0 && !v.__loaded) {
                v.__loaded = true;
                v.load();
            }
            var p = v.play();
            if (p && typeof p.catch === 'function') {
                p.catch(function () { /* 自动播放被拦，等触摸/续播兜底 */ });
            }
        } catch (e) { /* 忽略 */ }
    }

    /** 确认画面真的在走才露出视频；时间没动、或根本解不出画面都不算 */
    function markPlaying(v) {
        if (v.__frozen || !v.parentNode || v.paused || v.currentTime <= 0.15) {
            return;
        }
        if (v.readyState < 2 || v.videoWidth <= 0) {
            return;
        }
        v.__playing = true;
        v.parentNode.classList.add('is-playing');
    }

    /**
     * 彻底播不起来：把 video 删掉，只留底下那张静态麻将牌。
     * 删掉节点才能保证原生播放按钮不可能再冒出来。
     */
    function hideArt(v) {
        if (!v || v.__frozen) {
            return;
        }
        v.__frozen = true;
        v.__playing = false;
        if (v.parentNode) {
            v.parentNode.classList.remove('is-playing');
            v.parentNode.removeChild(v);
        }
    }

    Array.prototype.forEach.call(vids, function (v) {
        v.setAttribute('muted', '');
        v.setAttribute('playsinline', '');
        v.setAttribute('webkit-playsinline', '');
        if (v.readyState >= 2) {
            tryPlay(v);
        }
        v.addEventListener('loadeddata', function () { tryPlay(v); });
        v.addEventListener('canplay', function () { tryPlay(v); });
        v.addEventListener('error', function () { hideArt(v); });
        v.addEventListener('playing', function () { markPlaying(v); });
        // timeupdate 只有画面在推进时才会来，是最可靠的"真的在播"证据
        v.addEventListener('timeupdate', function () { markPlaying(v); });
        v.addEventListener('pause', function () {
            // 被系统暂停立刻收起视频，原生控件跟着一起消失，等续播成功再露
            if (v.parentNode) {
                v.parentNode.classList.remove('is-playing');
            }
            setTimeout(function () {
                if (!document.hidden) {
                    tryPlay(v);
                }
            }, 300);
        });
    });

    document.addEventListener('touchstart', function once() {
        document.removeEventListener('touchstart', once);
        Array.prototype.forEach.call(vids, tryPlay);
    }, { passive: true });

    // 有的机型（含部分桌面/模拟器）不发 touchstart，click 也补一次
    document.addEventListener('click', function onceClick() {
        document.removeEventListener('click', onceClick);
        Array.prototype.forEach.call(vids, tryPlay);
    }, true);

    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) {
            Array.prototype.forEach.call(vids, tryPlay);
        }
    });

    // 看门狗：前 12 秒每 400ms 兜一次，被系统静默暂停就立刻续播
    var ticks = 0;
    var watchdog = setInterval(function () {
        ticks++;
        Array.prototype.forEach.call(vids, function (v) {
            if (!v.parentNode) {
                return;
            }
            if (v.paused || v.ended) {
                if (v.parentNode) {
                    v.parentNode.classList.remove('is-playing');
                }
                tryPlay(v);
                return;
            }
            markPlaying(v);
        });
        if (ticks >= 30) {
            clearInterval(watchdog);
        }
    }, 400);

    // 4 秒还没出画面就彻底放弃视频，删掉节点，静态牌顶上
    setTimeout(function () {
        Array.prototype.forEach.call(vids, function (v) {
            if (!v.__playing) {
                hideArt(v);
            }
        });
    }, 4000);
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
