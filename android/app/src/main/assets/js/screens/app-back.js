/* 青岛麻将 · App 返回键与前后台统一入口（Android 壳通过 evaluateJavascript 调用） */
'use strict';

/** 某个弹窗/屏幕是否开着（.hidden 是全局唯一的显隐开关） */
function appLayerOpen(id) {
    var el = $(id);
    return !!(el && !el.classList.contains('hidden'));
}

/**
 * 返回键的唯一入口：先关弹窗，再处理页面，最后才轮到退出 App。
 *
 * @returns {string} 'handled' 表示已经处理掉（原生不要退出）；'exit' 表示可以走退出确认
 */
window.appBack = function () {
    // 新手引导：返回键等同「跳过」
    if ($('tutorialMask')) {
        if (typeof markTutorialDone === 'function') {
            markTutorialDone();
        }
        var tm = $('tutorialMask');
        if (tm.parentNode) {
            tm.parentNode.removeChild(tm);
        }
        return 'handled';
    }
    // 1. 文档类弹窗：按返回只是收起来，不退出
    if (appLayerOpen('rulesModal')) {
        hide($('rulesModal'));
        return 'handled';
    }
    if (appLayerOpen('settingsModal')) {
        hide($('settingsModal'));
        if (typeof stopSpeech === 'function') {
            stopSpeech();
        }
        return 'handled';
    }
    if (appLayerOpen('changelogModal')) {
        hide($('changelogModal'));
        return 'handled';
    }
    if (appLayerOpen('shareModal')) {
        hide($('shareModal'));
        return 'handled';
    }
    // 牌谱回放在战绩上面一层：先收回放，再按才收战绩
    if (appLayerOpen('replayModal')) {
        closeReplay();
        return 'handled';
    }
    if (appLayerOpen('historyModal')) {
        hide($('historyModal'));
        return 'handled';
    }
    if (appLayerOpen('confirmModal')) {
        // 返回键等同于点「取消」
        closeConfirm();
        return 'handled';
    }
    if (appLayerOpen('promptModal')) {
        // 返回键等同于取消输入
        closePrompt();
        return 'handled';
    }
    // 胡牌大片播放中：返回先跳过视频，接着才轮到退出牌局
    if (appLayerOpen('winFx')) {
        if (typeof skipWinFx === 'function') {
            skipWinFx();
        }
        return 'handled';
    }
    // 2. 看广告借分：返回等于关掉广告（票作废，不加分），牌局本身不动
    if (appLayerOpen('adMask')) {
        if (typeof stopRewardedAd === 'function') {
            stopRewardedAd();
        }
        return 'handled';
    }
    // 结算面板：不退出，等玩家自己点面板上的按钮
    if (appLayerOpen('overlay')) {
        return 'handled';
    }
    // 首页小游戏选择弹窗：返回键先关选择框
    if (appLayerOpen('linkPickModal')) {
        closeLinkPicker();
        return 'handled';
    }
    // 局间休息的麻将接龙：返回键直接回首页
    if (appLayerOpen('solitaire')) {
        closeSolitaireGame();
        return 'handled';
    }
    if (appLayerOpen('pengpeng')) {
        closePengPengGame();
        return 'handled';
    }
    if (appLayerOpen('memory')) {
        closeMemoryGame();
        return 'handled';
    }
    // 局间休息的连连看：返回键直接回首页，牌局那边一点不受影响
    if (appLayerOpen('link')) {
        closeLinkGame();
        return 'handled';
    }
    // 3. 牌局进行中：先确认，避免误触直接丢一局
    var inGame = appLayerOpen('game');
    var inLobby = appLayerOpen('lobby');
    if (inGame && S.view && S.view.phase && S.view.phase !== 'FINISHED') {
        openConfirm({
            title: '退出这一局？',
            text: '这一局还没打完，退出会放弃本局（已胡的分数照常入账）。',
            okText: '退出本局',
            cancelText: '继续打',
            onOk: function () {
                leaveToHome('');
            }
        });
        return 'handled';
    }
    // 4. 牌桌/等待页（已结束等待或等开局）：先回首页，再按一次才退出
    if (inGame || inLobby) {
        leaveToHome('', true);
        return 'handled';
    }
    return 'exit';
};

/** 切到后台：停轮询、停语音，BGM 只暂停（keepWant = true，回来接着放） */
window.appPause = function () {
    S.paused = true;
    stopPolling();
    if (typeof stopSpeech === 'function') {
        stopSpeech();
    }
    if (typeof stopVoiceClip === 'function') {
        stopVoiceClip();
    }
    if (typeof stopBgm === 'function') {
        stopBgm(true);
    }
};

/** 回到前台：恢复 BGM，并立刻刷一次房间状态（不用等下一轮轮询） */
window.appResume = function () {
    // 玩家手动暂停着：别被回前台悄悄解开，遮罩还在、轮询还停着
    if (S.manualPaused) {
        return;
    }
    var wasPaused = !!S.paused;
    S.paused = false;
    if (typeof startBgm === 'function') {
        startBgm();
    }
    if (wasPaused && S.roomId && S.token) {
        pollOnce();
    }
};

/* ---------------- 手动暂停 / 静音 ---------------- */

/** 是不是玩家手动暂停的（区别于切后台的 appPause） */
S.manualPaused = false;

/**
 * 暂停时给玩家看的一句打牌经验。
 *
 * <p>原来这里写的是「轮询和语音都已停下」——那是给写代码的人看的，玩家看不懂。
 * 现在每次暂停随机挑一条大白话的技巧，看完顺手就能用上。
 * 文案要短、要具体、别出现「番种代码」「算法」这类词。
 */
var PAUSE_TIPS = [
    '上家打完牌，别急着碰。碰完就少摸一张，手气正顺的时候不划算。',
    '听牌要听两头。两头听比卡一张多一倍机会，能改就改。',
    '混牌留到最后再定。它到底替哪张，等看清牌路再说。',
    '刚开局先打熟张。牌还生，别一上来就点炮。',
    '桌上打光三张的牌，最后一张别惦记，多半在别人手里凑对。',
    '想做清一色，先看牌墙还剩多少。剩二十张以内就别硬做了。',
    '胡不了的时候，先别放炮。宁可拆搭子打熟张，也不打生张。',
    '扣听之前先算一算：这牌扣下去值不值，别为了小胡扣掉大牌。',
    '碰得多，手牌就短。牌短了反而更难听，碰之前想一下。',
    '荒庄也要扣分。牌做不成的时候早点收手，别为一个大胡点炮。'
];

/** 换一条技巧写进暂停遮罩；随机、不连着重复上一条 */
function rollPauseTip() {
    var el = $('pauseTip');
    if (!el || !PAUSE_TIPS.length) {
        return;
    }
    var last = el.getAttribute('data-last');
    var value = Math.floor(Math.random() * PAUSE_TIPS.length);
    if (PAUSE_TIPS.length > 1 && String(value) === last) {
        value = (value + 1) % PAUSE_TIPS.length;
    }
    el.setAttribute('data-last', String(value));
    el.textContent = PAUSE_TIPS[value];
}

/**
 * 手动暂停：停轮询、停语音、停音乐，弹出暂停遮罩。
 *
 * <p>跟 appPause 不一样：appPause 是切后台时原生调的，回来靠 appResume；
 * 手动暂停是玩家点了按钮，得自己记住「是手动停的」，不然 appResume 会把它悄悄解开。
 */
function pauseGame() {
    if (S.manualPaused) {
        return;
    }
    S.manualPaused = true;
    S.paused = true;
    stopPolling();
    if (typeof stopSpeech === 'function') {
        stopSpeech();
    }
    if (typeof stopVoiceClip === 'function') {
        stopVoiceClip();
    }
    if (typeof stopBgm === 'function') {
        stopBgm(true);
    }
    var mask = $('pauseMask');
    if (mask) {
        rollPauseTip();
        mask.classList.remove('hidden');
    }
}

/** 从手动暂停恢复：恢复轮询和音乐，收起遮罩 */
function resumeGame() {
    if (!S.manualPaused) {
        return;
    }
    S.manualPaused = false;
    S.paused = false;
    if (typeof startBgm === 'function') {
        startBgm();
    }
    if (S.roomId && S.token) {
        pollOnce();
    }
    var mask = $('pauseMask');
    if (mask) {
        mask.classList.add('hidden');
    }
}

/**
 * 静音切换：把三路音量都存下来再拉到 0；再点一下恢复。
 *
 * <p>按钮图标跟着变：🔊 表示有声音、🔇 表示已经静音，点哪个一目了然。
 */
S.mutedBefore = null;

function toggleMute() {
    var btn = $('btnMute');
    if (S.mutedBefore) {
        // 恢复之前记住的音量：有声音了，图标不带斜杠
        saveSoundSettings(S.mutedBefore);
        S.mutedBefore = null;
        if (btn) {
            setMuteIcon(btn, '🔊');
            btn.title = '静音';
        }
    } else {
        S.mutedBefore = soundSettings();
        saveSoundSettings({music: 0, sfx: 0, voice: 0});
        if (btn) {
            // 静音中：图标带斜杠
            setMuteIcon(btn, '🔇');
            btn.title = '取消静音';
        }
    }
}

/** 静音图标：菜单里的按钮是「图标 + 文字」两段，只换图标那一段，
 *  老按钮（整颗只有图标）保持原来写 textContent 的行为 */
function setMuteIcon(btn, txt) {
    if (!btn) {
        return;
    }
    var ico = btn.querySelector ? btn.querySelector('#muteIco') : null;
    if (ico) {
        ico.textContent = txt;
    } else {
        btn.textContent = txt;
    }
}
