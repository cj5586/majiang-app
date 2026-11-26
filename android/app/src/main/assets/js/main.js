/* 青岛麻将 · 启动：版本戳与初始化 */
'use strict';

/* 版本号：每改一次就往上加一格，首页右下角显示，装完机一眼认出是不是新包 */
var APP_VERSION = '1.4.25b';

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
 * <p>核心问题：Chrome 76 WebView + 部分国产 ROM（ColorOS / MIUI）的 WebView
 * 会忽略 muted autoplay，或把 video 静音暂停，页面上留一个原生播放按钮。
 *
 * <p>策略：video 默认完全不显示（CSS opacity:0），底下压着静态麻将牌；
 * 只有确认 currentTime 真在走（timeupdate 回调）才挂 is-playing 露出视频。
 * 播不起来就删掉 video，静态牌一直留着，任何机型都不会出现原生播放按钮。
 *
 * <p>老内核（Chrome 76）额外加固：
 * <ul>
 *   <li>HTML loop 属性在部分内核上失效 → 手动监听 ended 调 currentTime=0 + play()</li>
 *   <li>play() 被静默拒绝不抛错 → 多次 retry 带递增延迟（100/200/500/800ms）</li>
 *   <li>有些内核需要 pause() → play() 才能重新激活 autoplay 管线</li>
 *   <li>preload="auto" 被忽略 → 显式 load() 兜底</li>
 *   <li>hideArt 从 4s 延长到 8s，老内核首帧解码慢</li>
 * </ul>
 */
function bootModeVideos() {
    var vids = document.querySelectorAll('#home video.mode-gif');
    if (!vids.length) {
        return;
    }

    /**
     * 核心：让 video 真跑起来。Chrome 76 / ColorOS / MIUI 上 autoplay 经常被静默拒绝，
     * 所以用 pause→play 重启播放管线 + 递增延迟多次 retry。
     */
    function tryPlay(v, attempt) {
        if (v.__frozen || !v.parentNode) {
            return;
        }
        attempt = attempt || 0;
        var maxAttempts = 8;

        try {
            // 显式设属性：不依赖 HTML 标签，某些内核不认 HTML 属性只认 JS setter
            v.muted = true;
            v.loop = true;
            v.autoplay = true;
            v.playsInline = true;
            if (typeof v.webkitPlaysInline !== 'undefined') {
                v.webkitPlaysInline = true;
            }

            // 还没开始拉流就先 load 一次
            if (v.readyState === 0 && !v.__loaded) {
                v.__loaded = true;
                v.load();
            }

            // 关键：Chrome 76 / ColorOS 需要先 pause() 再 play() 才能激活播放管线
            // 直接调 play() 返回的 Promise 可能永远不 resolve 也不 reject
            try { v.pause(); } catch (e) {}

            var p = v.play();
            if (p && typeof p.catch === 'function') {
                p.catch(function () {
                    // 自动播放被拦：延迟后 retry，递增延迟给内核更多时间
                    if (attempt < maxAttempts && !v.__frozen) {
                        var delay = [100, 200, 500, 800, 1200, 1800, 2500, 3500][attempt];
                        setTimeout(function () { tryPlay(v, attempt + 1); }, delay);
                    }
                });
            }
        } catch (e) { /* 忽略，某些内核 pause()/play() 直接抛 */ }
    }

    /** 确认画面真的在走才露出视频 */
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
        // 根据父元素 class 判断源：mode-solo → images/mode-solo.mp4，mode-online → images/mode-online.mp4
        var card = v.closest('.mode-card');
        var src = card && card.classList.contains('mode-online')
            ? 'images/mode-online.mp4' : 'images/mode-solo.mp4';

        // 用 video.src 赋值（不是 <source> 标签），某些内核对 source 支持不好
        v.src = src;
        v.preload = 'auto';

        // HTML 属性补全（虽然 JS setter 也设了，但某些内核认 HTML 不认 JS）
        v.setAttribute('muted', '');
        v.setAttribute('playsinline', '');
        v.setAttribute('webkit-playsinline', '');
        v.setAttribute('autoplay', '');
        v.setAttribute('loop', '');

        // Chrome 76 loop 属性可能失效 → 手动监听 ended
        // 每次播放结束，立即从头开始，形成无缝循环
        v.addEventListener('ended', function onEnded() {
            if (v.__frozen || !v.parentNode) return;
            try {
                v.currentTime = 0;
                v.play();
            } catch (e) {}
        });

        // 事件链：任何能触发播放的时机都尝试 play()
        if (v.readyState >= 2) {
            tryPlay(v);
        }
        v.addEventListener('loadstart', function () { tryPlay(v); });
        v.addEventListener('loadeddata', function () { tryPlay(v); });
        v.addEventListener('loadedmetadata', function () { tryPlay(v); });
        v.addEventListener('canplay', function () { tryPlay(v); });
        v.addEventListener('durationchange', function () { tryPlay(v); });
        v.addEventListener('error', function () { hideArt(v); });
        v.addEventListener('playing', function () { markPlaying(v); });
        v.addEventListener('timeupdate', function () { markPlaying(v); });
        v.addEventListener('pause', function () {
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

    // 用户手势兜底：某些内核必须用户触摸/点击才允许 autoplay
    document.addEventListener('touchstart', function once() {
        document.removeEventListener('touchstart', once);
        Array.prototype.forEach.call(vids, function (v) { tryPlay(v); });
    }, { passive: true });

    document.addEventListener('click', function onceClick() {
        document.removeEventListener('click', onceClick);
        Array.prototype.forEach.call(vids, function (v) { tryPlay(v); });
    }, true);

    document.addEventListener('visibilitychange', function () {
        if (!document.hidden) {
            Array.prototype.forEach.call(vids, function (v) { tryPlay(v); });
        }
    });

    // 看门狗：前 20 秒每 400ms 兜一次，被系统静默暂停就立刻续播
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
        if (ticks >= 50) {  // 50 * 400ms = 20s
            clearInterval(watchdog);
        }
    }, 400);

    // 8 秒还没出画面就彻底放弃视频，删掉节点，静态牌顶上
    // 老内核首帧解码慢，给足等待时间
    setTimeout(function () {
        Array.prototype.forEach.call(vids, function (v) {
            if (!v.__playing) {
                hideArt(v);
            }
        });
    }, 8000);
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
