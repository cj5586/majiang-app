/* 青岛麻将 · 胡牌 AI 大片：按牌型播对应的视频，播完/跳过再弹结算 */
'use strict';

/* 按牌型选片：从上往下匹配，命中第一条就用它；都不命中播 win-s.mp4。
   素材都放在 fx/ 下，缺哪个就自动回落到 win-s，不用改代码。
   七对系列（七对 / 豪华七对 / 超级豪华七对）→ qixiannv
   青龙、混龙 → qinglong；清凤、混凤 → fenghuang
   十三幺、十三不靠 → shisantaibao
   四混满贯、大/小三元、大/小四喜 → sidatianwang
   神将、混将 → yiduimenshen */
var WIN_FX_BY_TYPE = [
    {re: /七对/, src: '/fx/qixiannv.mp4'},
    {re: /青龙|混龙/, src: '/fx/qinglong.mp4'},
    {re: /清凤|混凤/, src: '/fx/fenghuang.mp4'},
    {re: /十三幺|十三不靠/, src: '/fx/shisantaibao.mp4'},
    {re: /四混|三元|四喜/, src: '/fx/sidatianwang.mp4'},
    {re: /神将|混将/, src: '/fx/yiduimenshen.mp4'}
];
var WIN_FX_DEFAULT = '/fx/win-s.mp4';

/* 兜底：视频最长 4 秒，6 秒还没结束就当它卡住了，直接放结算 */
var WIN_FX_TIMEOUT = 6000;

/* 胡牌喜庆音乐：不用新曲子，直接从牌桌那首 BGM 里剪了第 20 秒起的 8 秒
   （assets/audio/hu.m4a，首尾做了淡入淡出）。正常播完视频就跟着收；
   玩家点「跳过」则让它自己放到这段结束。起播时牌桌 BGM 先让开，
   喜庆段收尾后再接回原来播到的地方。 */
var HU_MUSIC_SRC = 'audio/hu.m4a';

var huMusicAudio = null;
var huBgmWasOn = false;

/** 把牌桌 BGM 先停一下（记着原本是不是开着，结束后好接回去） */
function duckBgmForHu() {
    huBgmWasOn = typeof SoundBox !== 'undefined' && !!SoundBox.bgmOn;
    if (huBgmWasOn && typeof stopBgm === 'function') {
        // 用 false 连 wantBgm 一起压下去：不然玩家在动画里点一下「跳过」，
        // unlockAudio 会顺手把牌桌 BGM 又拉起来，跟喜庆段叠在一起
        stopBgm(false);
    }
}

/** 喜庆段收完了，把牌桌 BGM 接回原来播到的地方 */
function resumeBgmAfterHu() {
    if (huBgmWasOn && typeof startBgm === 'function') {
        startBgm();
    }
    huBgmWasOn = false;
}

/** 从满音量线性降到 0 再停，避免切换时「咔」一声 */
function fadeOutAndStop(a, ms) {
    var from = a.volume;
    var t0 = Date.now();
    var timer = setInterval(function () {
        var value = Math.min(1, (Date.now() - t0) / ms);
        a.volume = Math.max(0, from * (1 - value));
        if (value >= 1) {
            clearInterval(timer);
            try {
                a.pause();
            } catch (e) {
                // 已经停掉就算了
            }
        }
    }, 24);
}

/** 喜庆段多重：跟着音乐滑杆走，比平时的牌桌 BGM 再响一档 */
function huMusicLevel() {
    var lv = typeof trackLevel === 'function' ? trackLevel('music') : 1;
    if (lv <= 0 && typeof trackLevel === 'function' && trackLevel('sfx') > 0) {
        // 牌桌音乐被关掉了，但音效还开着：胡牌这一下还是给点动静，别只剩画面
        lv = trackLevel('sfx') * 0.55;
    }
    return Math.max(0, Math.min(1, BGM_FILE_TRIM * lv * 1.9));
}

/** 音乐和音效全都关了才真的不出声 */
function huMusicAllowed() {
    if (typeof soundOn !== 'function') {
        return true;
    }
    return soundOn('music') || soundOn('sfx');
}

function startHuMusic() {
    stopHuMusic(false);
    if (!huMusicAllowed()) {
        return;
    }
    var animation;
    try {
        animation = new Audio(HU_MUSIC_SRC);
    } catch (e) {
        return;
    }
    animation.preload = 'auto';
    animation.volume = 0;
    animation.loop = false;
    huMusicAudio = animation;

    function done() {
        if (huMusicAudio !== animation) {
            return;
        }
        huMusicAudio = null;
        try {
            animation.pause();
        } catch (e) {
            // 忽略
        }
        resumeBgmAfterHu();
    }

    animation.addEventListener('loadedmetadata', function () {
        if (huMusicAudio !== animation) {
            return;
        }
        var playPromise = animation.play();
        if (playPromise && playPromise.catch) {
            playPromise.catch(function () {
                // 没手势/放不了：安静收掉，别耽误牌局
                done();
            });
        }
        // 比牌桌音乐再响一点，且是淡入
        var target = Math.max(0.05, huMusicLevel());
        var t0 = Date.now();
        var ramp = setInterval(function () {
            if (huMusicAudio !== animation) {
                clearInterval(ramp);
                return;
            }
            // 这 260 毫秒里把音量从 0 推到目标值，名字叫音量进度，别再跟上面那个播放 Promise 混
            var volumeProgress = Math.min(1, (Date.now() - t0) / 260);
            animation.volume = target * volumeProgress;
            if (volumeProgress >= 1) {
                clearInterval(ramp);
            }
        }, 24);
    });
    animation.addEventListener('timeupdate', function () {
        // 片段本身有淡出，稍微提前一点收，别留个突兀的尾巴
        if (huMusicAudio === animation && animation.duration && animation.currentTime >= animation.duration - 0.25) {
            done();
        }
    });
    animation.addEventListener('ended', done);
    animation.addEventListener('error', function () {
        if (huMusicAudio === animation) {
            done();
        }
    });

    duckBgmForHu();
    animation.load();
}

/**
 * 收掉胡牌音乐。
 *
 * @param keepTail true = 动画被跳过，让这段曲子自己放完（放到段尾再收、再恢复 BGM）
 */
function stopHuMusic(keepTail) {
    var value = huMusicAudio;
    if (!value) {
        resumeBgmAfterHu();
        return;
    }
    if (keepTail) {
        return;
    }
    huMusicAudio = null;
    fadeOutAndStop(value, 220);
    resumeBgmAfterHu();
}

var winFxState = {playing: false, timer: 0, gen: 0, fallback: null};

function winFxPart(id) {
    return $(id);
}

/** 本手谁的分最高（并列取第一个），连同按牌型挑的视频地址一起返回 */
function pickTopWin(winners) {
    if (!winners || !winners.length) {
        return null;
    }
    var top = winners[0];
    for (var winnerIndex = 1; winnerIndex < winners.length; winnerIndex++) {
        if ((winners[winnerIndex].score || 0) > (top.score || 0)) {
            top = winners[winnerIndex];
        }
    }
    var typeText = (top.types || []).join(' ');
    var src = WIN_FX_DEFAULT;
    for (var effectIndex = 0; effectIndex < WIN_FX_BY_TYPE.length; effectIndex++) {
        if (WIN_FX_BY_TYPE[effectIndex].re.test(typeText)) {
            src = WIN_FX_BY_TYPE[effectIndex].src;
            break;
        }
    }
    return {winner: top, src: src, fallback: src === WIN_FX_DEFAULT ? null : WIN_FX_DEFAULT};
}

/**
 * 结算前的门禁：返回 true 表示这一轮先别弹结算（视频正在播或刚起播）。
 *
 * <p>每手只播一次：签名（房间 + 手数）记在 S.winFxSig 上。轮询 380ms 一次，
 * 视频播放期间会反复进来，签名相同就不会重复起播，只是继续挡住结算。
 */
function winFxGate(view) {
    // 老内核直接跳过胡牌大片：这段是 6 秒 1080p MP4 + 喜庆音乐，
    // 老人机既解不动也放不响，强行播就是「胡了之后卡住六秒」。
    // 返回 false 等于没播过，结算面板立刻出。
    if (window.__legacyFx) {
        return false;
    }
    var value = view.result || {};
    var winners = value.winners || [];
    if (value.drawGame || !winners.length) {
        return false;
    }
    var sig = String(view.roomId || '') + '#' + (view.handNo == null ? 0 : view.handNo);
    if (S.winFxSig === sig) {
        return winFxState.playing;
    }
    if (winFxState.playing) {
        return true;
    }
    var top = pickTopWin(winners);
    if (!top) {
        return false;
    }
    S.winFxSig = sig;
    playWinFx(top);
    return true;
}

function playWinFx(top) {
    var layer = winFxPart('winFx');
    var video = winFxPart('winFxVideo');
    var caption = winFxPart('winFxCaption');
    if (!layer || !video) {
        // 结构没挂上（理论上不会发生）：直接放结算，别把牌局卡死
        S.winFxSig = null;
        return;
    }
    var value = top.winner || {};
    var types = (value.types || []).join(' + ') || '平胡';
    if (caption) {
        caption.textContent = (value.name || '') + ' · ' + types;
    }
    var skip = winFxPart('btnWinFxSkip');
    if (skip && !skip.__bound) {
        skip.__bound = true;
        skip.onclick = skipWinFx;
    }

    winFxState.playing = true;
    show(layer);
    layer.setAttribute('aria-hidden', 'false');
    // 胡牌一露头就起喜庆段，跟视频同时开始
    startHuMusic();
    winFxState.fallback = top.fallback || null;
    startWinFxVideo(top.src);
    winFxState.timer = setTimeout(finishWinFx, WIN_FX_TIMEOUT);
}

/** 起播（也可能是在尝试回落档位）：gen 用来作废旧视频元素上的回调 */
function startWinFxVideo(src) {
    var video = winFxPart('winFxVideo');
    if (!video) {
        finishWinFx();
        return;
    }
    var gen = ++winFxState.gen;
    // 首帧真正开始渲染才把视频露出来，避免闪内核默认的播放图标
    video.classList.remove('playing');
    video.onplaying = function () {
        if (gen === winFxState.gen) {
            video.classList.add('playing');
        }
    };
    video.onended = function () {
        if (gen === winFxState.gen) {
            finishWinFx();
        }
    };
    video.onerror = function () {
        onWinFxVideoFail(gen);
    };
    try {
        video.src = src;
        video.load();
        var playPromise = video.play();
        if (playPromise && playPromise.then) {
            playPromise.then(null, function () {
                onWinFxVideoFail(gen);
            });
        }
    } catch (e) {
        onWinFxVideoFail(gen);
    }
}

/** 这个档位的文件缺失/解码失败：先回落一次，再失败就直接放结算 */
function onWinFxVideoFail(gen) {
    if (!winFxState.playing || gen !== winFxState.gen) {
        return;
    }
    if (winFxState.fallback) {
        var fb = winFxState.fallback;
        winFxState.fallback = null;
        startWinFxVideo(fb);
        return;
    }
    finishWinFx();
}

/** 把视频层收掉，解码器一起释放（暂停 + 清 src + load） */
function clearWinFxLayer() {
    winFxState.fallback = null;
    if (winFxState.timer) {
        clearTimeout(winFxState.timer);
        winFxState.timer = 0;
    }
    var layer = winFxPart('winFx');
    var video = winFxPart('winFxVideo');
    if (video) {
        try {
            video.onplaying = null;
            video.onended = null;
            video.onerror = null;
            video.classList.remove('playing');
            video.pause();
            video.removeAttribute('src');
            video.load();
        } catch (e) {
            // 释放失败不影响后续牌局
        }
    }
    if (layer) {
        hide(layer);
        layer.setAttribute('aria-hidden', 'true');
    }
}

/**
 * 播完 / 跳过 / 超时 / 播放失败：收掉视频，把压着的结算弹出来。
 *
 * @param keepMusic true 表示玩家点了「跳过」：喜庆段不掐断，让它自己放完
 */
function finishWinFx(keepMusic) {
    if (!winFxState.playing) {
        return;
    }
    winFxState.playing = false;
    clearWinFxLayer();
    stopHuMusic(keepMusic === true);
    // 签名已经在起播时记下，这里再进 renderResult 不会重播视频
    if (S.view && S.view.phase === 'FINISHED') {
        renderResult(S.view);
    }
}

/** 返回键：视频期间先跳过，再按才轮到退出确认 */
function skipWinFx() {
    finishWinFx(true);
}

/** 离开牌桌（回首页 / 等待页）：无条件收掉，避免视频盖在新页面上 */
function stopWinFx() {
    winFxState.playing = false;
    S.winFxSig = null;
    clearWinFxLayer();
    stopHuMusic(false);
}
