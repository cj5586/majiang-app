/* 青岛麻将 · 启动：版本戳与初始化 */
'use strict';

/* 版本号：每改一次就往上加一格，首页牌匾下面显示，装完机一眼认出是不是新包 */
var APP_VERSION = '1.8.9';

/* 前端版本戳：改了脚本就在首页页脚看到新号，一眼分辨是不是浏览器还在用旧缓存 */
var BUILD = '2026-11-18 · 结算提示精简、幺鸡居中、版本号右下角、设置可滑、去掉牌海飘字';

function init() {
    // 先把页面结构铺上（结构在 js/views/*.js），下面这些绑定才找得到元素
    mountViews();
    var stamp = $('appBuild');
    if (stamp) {
        stamp.textContent = BUILD;
    }
    refreshHomeRules();
    initSettings();
    // 声音要等玩家摸一下才许出声，绑定放在最前面，越早解锁越好
    initAudio();
    bindRules();
    // 先把上次的分数摆上，再去认人查分：占位是 "--"，不能让人先看到假的数
    paintCachedBalance();
    // 先认人再刷分：昵称是账本的账号，顺序反了会拿旧值去查分
    restoreProfile();
    bindHome();
    bindTable();
    prepareFaces();
    showScreen('home');
    // 空格 / 回车：直接打出选中的那张（默认就是刚摸上来的那张，废牌不用再点）
    window.addEventListener('keydown', function (e) {
        if (e.key !== ' ' && e.key !== 'Enter') {
            return;
        }
        if (!$('overlay').classList.contains('hidden')
            || !$('settingsModal').classList.contains('hidden')
            || !$('rulesModal').classList.contains('hidden')
            || !$('changelogModal').classList.contains('hidden')) {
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

if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', init);
} else {
    init();
}
