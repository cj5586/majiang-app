/* 青岛麻将 · 通用工具：轮询间隔、全局状态 S、DOM 取值/显隐、HTML 转义、顶部提示 */
'use strict';

/* 轮询要跟得上电脑每一步（摸牌、出牌之间后端各停 0.6~0.7 秒） */
var POLL_MS = 380;

var S = {
    token: null,
    roomId: null,
    view: null,
    /* 当前玩家的昵称：账本按名字记分，这就是「我是谁」，起来时由档案恢复 */
    playerName: null,
    mode: 'single',
    selectedId: null,
    autoDrawnId: null,
    pollTimer: null,
    polling: false,
    busy: false,
    /* 借分数额（见各面板的 loanScore），以及「0 分进房时借分广告已经自动弹过」的标记 */
    loanAmount: 20,
    loanAdShown: false,
    /* App 切到后台：暂停轮询与语音，回前台再接着刷 */
    paused: false,
    /* 上一局写进本机战绩的签名（房间 + 手数），用来给轮询重画去重 */
    historySig: null,
    /* 胡牌大片的签名（房间 + 手数）：每手只播一次，轮询不重播 */
    winFxSig: null
};

/* ------------------------------------------------------------------ */
/* 工具                                                                */
/* ------------------------------------------------------------------ */

function $(id) {
    return document.getElementById(id);
}

function show(el) {
    if (el) {
        el.classList.remove('hidden');
    }
}

function hide(el) {
    if (el) {
        el.classList.add('hidden');
    }
}

function escapeHtml(text) {
    return String(text == null ? '' : text).replace(/[&<>"']/g, function (c) {
        return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c];
    });
}

function toast(text, isError) {
    var div = document.createElement('div');
    div.textContent = text;
    div.style.cssText = 'position:fixed;left:50%;top:24px;transform:translateX(-50%);z-index:99;'
        + 'padding:10px 18px;border-radius:10px;font-size:13px;max-width:80vw;text-align:center;'
        + 'background:' + (isError ? 'rgba(179,57,43,.95)' : 'rgba(20,102,63,.95)')
        + ';color:#fff;box-shadow:0 10px 24px rgba(0,0,0,.35)';
    document.body.appendChild(div);
    setTimeout(function () {
        div.style.transition = 'opacity .4s';
        div.style.opacity = '0';
        setTimeout(function () {
            div.remove();
        }, 420);
    }, 1800);
}

