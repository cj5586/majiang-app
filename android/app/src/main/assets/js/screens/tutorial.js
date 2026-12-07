/* 青岛麻将 · 新手引导：第一次进牌桌讲三步（出牌 / 吃碰杠胡 / 扣听） */
'use strict';

/** 看完记在本机，之后进来不再打扰；设置里「新手引导」可以随时重看 */
var TUTORIAL_KEY = 'qingdao.mahjong.tutorial';

/**
 * 三步说明：标题 + 一句大白话。
 * 老人适配：一句话说完一件事，不堆术语，牌名与牌桌上的按钮写法保持一致。
 */
var TUTORIAL_STEPS = [
    {
        title: '出牌',
        text: '轮到你时手牌会亮起来，点一张就打出去。刚摸到的那张单独隔在右边，看清楚了再打。'
    },
    {
        title: '吃 碰 杠 胡',
        text: '别人打出的牌你能用，桌边会冒出按钮，点一下就亮出来。上家打的还能吃；能胡的时候优先点「胡」。'
    },
    {
        title: '扣听',
        text: '还没出过牌时，能扣听的牌角上写着「听3」（3 是听几张）。点它并确认就扣倒整手牌，之后摸什么打什么，胡了分数翻倍。'
    }
];

/** 是不是已经看过新手引导（本机存储读不出来就当作看过，别老弹） */
function tutorialDone() {
    try {
        return localStorage.getItem(TUTORIAL_KEY) === '1';
    } catch (e) {
        return true;
    }
}

/** 标记看过：点「跳过」或最后一步「开始打牌」，以及 Android 返回键都走这里 */
function markTutorialDone() {
    try {
        localStorage.setItem(TUTORIAL_KEY, '1');
    } catch (e) {
        /* 隐私模式下写不进去就算了，下次还会再讲一遍 */
    }
}

/** 收起引导（不标记看过，留给「跳过 / 开始打牌」去标） */
function hideTutorial() {
    var mask = $('tutorialMask');
    if (mask && mask.parentNode) {
        mask.parentNode.removeChild(mask);
    }
}

/**
 * 弹新手引导。
 *
 * @param step 从第几步开始（0 基），默认 0
 */
function showTutorial(step) {
    hideTutorial();
    var value = Math.max(0, Math.min(TUTORIAL_STEPS.length - 1, step | 0));
    var mask = document.createElement('div');
    mask.className = 'tutorial-mask';
    mask.id = 'tutorialMask';

    var card = document.createElement('div');
    card.className = 'tutorial-card';
    card.innerHTML = '<div class="tutorial-step">第 <b>' + (value + 1) + '</b> / ' + TUTORIAL_STEPS.length + ' 步</div>'
        + '<div class="tutorial-title">' + TUTORIAL_STEPS[value].title + '</div>'
        + '<p class="tutorial-text">' + TUTORIAL_STEPS[value].text + '</p>'
        + '<div class="tutorial-dots"></div>'
        + '<div class="tutorial-actions">'
        + '<button class="btn ghost" id="btnTutorialSkip" type="button">跳过</button>'
        + '<button class="btn gold" id="btnTutorialNext" type="button">'
        + (value === TUTORIAL_STEPS.length - 1 ? '开始打牌' : '下一步') + '</button>'
        + '</div>';

    var dots = card.querySelector('.tutorial-dots');
    for (var index = 0; index < TUTORIAL_STEPS.length; index++) {
        var dot = document.createElement('i');
        dot.className = 'tutorial-dot' + (index === value ? ' on' : '');
        dots.appendChild(dot);
    }
    mask.appendChild(card);
    document.body.appendChild(mask);

    var skip = card.querySelector('#btnTutorialSkip');
    var next = card.querySelector('#btnTutorialNext');
    skip.addEventListener('click', function () {
        markTutorialDone();
        hideTutorial();
    });
    next.addEventListener('click', function () {
        if (value >= TUTORIAL_STEPS.length - 1) {
            markTutorialDone();
            hideTutorial();
        } else {
            showTutorial(value + 1);
        }
    });
}

/**
 * 绑定「新手引导」入口，并在第一次进牌桌时自动讲一遍。
 * <p>
 * 自动弹出靠包装 showScreen：切到牌桌且没看过就弹，切走时顺手收掉，
 * 免得引导盖在首页或结算页上。只包一次，重复 init 不会套娃。
 */
function initTutorial() {
    var btn = $('btnReplayTutorial');
    if (btn) {
        btn.addEventListener('click', function () {
            showTutorial(0);
        });
    }
    if (window.__tutorialHooked || typeof showScreen !== 'function') {
        return;
    }
    window.__tutorialHooked = true;
    var rawShow = showScreen;
    window.showScreen = function (name) {
        rawShow.apply(this, arguments);
        // 牌桌这一屏在 nav.js 里叫 'game'
        if (name === 'game') {
            if (!tutorialDone()) {
                showTutorial(0);
            }
            // 进牌桌时按当前桌面图再算一遍明暗，顶栏深浅才不会跟背景对不上
            if (typeof refreshDeskLum === 'function') {
                refreshDeskLum();
            }
            maybeShowMenuTip();
        } else {
            hideTutorial();
            hideMenuTip();
        }
    };
}

/**
 * 右上角「☰ 菜单」第一次出现时，用一句话说明里面装了什么。
 * <p>
 * 只提示一次（记在本地），点开菜单或者 6 秒后自己收掉，
 * 免得老玩家每次进牌局都被这张小纸条挡一下。
 */
var MENU_TIP_KEY = 'qingdao.mahjong.menuTip';

function hideMenuTip() {
    var tip = $('gameMenuTip');
    if (!tip || !tip.classList.contains('show')) {
        return;
    }
    tip.classList.remove('show');
    writeStore(MENU_TIP_KEY, '1');
}

function maybeShowMenuTip() {
    var tip = $('gameMenuTip');
    if (!tip || readStore(MENU_TIP_KEY) === '1') {
        return;
    }
    var tries = 0;
    // 新手引导还盖在上面、或者投骰子/定庄那个大弹窗还没关，就先不冒，等它们收掉再来
    function wait() {
        var dice = $('diceLayer');
        var busy = $('tutorialMask') || (dice && !dice.classList.contains('hidden'));
        if (busy) {
            if (++tries > 40) {
                return;
            }
            setTimeout(wait, 1500);
            return;
        }
        tip.classList.add('show');
        setTimeout(hideMenuTip, 6000);
    }
    setTimeout(wait, 1500);
}
