/* 青岛麻将 · 现场感：对局日志、摸牌追踪 */
'use strict';

var logCursor = { len: -1, last: '' };

/* ------------------------------------------------------------------
   吃碰杠扭：日志里一出现就在牌桌中央亮一块喊牌横幅（动作字 + 牌名），
   背后一圈光芒扫过，杠再震一下桌面。只留一块，连着来的直接换掉上一块。
   ------------------------------------------------------------------ */
var actFxEl = null;
var actFxTimer = 0;

/* 吃、碰、杠、扭统一用短视频（放在 fx/act 下）：视频自带暗底和居中构图，
   只放一轮（约 1.5 秒）就收；下面照样挂一行「吃 五万」这类字幕把牌名报清楚。
   原来是 GIF，WebView 里同一时刻只能解一路，连着来会卡住或不出；换 MP4 后没这个问题。
   扭只认开新组的三张/四张字牌（中发白、幺鸡东南、东西南北）和扭花；
   续扭是单张接回老组，日志格式不一样，不会走到这里，也就没有动画。 */
var ACT_VIDEO = {
    chi: 'fx/act/chi.mp4',
    peng: 'fx/act/peng.mp4',
    gang: 'fx/act/gang.mp4',
    niu: 'fx/act/niu.mp4'
};
var actVideoEl = null;
var actVideoTimer = 0;
var actVideoGen = 0;
/* 同一条动作日志 10 秒内只演一次：轮询响应偶尔乱序、或日志游标在滑动窗口里
   找不到上一句时会重放最后一条，不挡的话一次杠能弹两遍 */
var actSeen = {};

function removeActVideo() {
    actVideoGen++;
    if (actVideoTimer) {
        clearTimeout(actVideoTimer);
        actVideoTimer = 0;
    }
    if (actVideoEl) {
        var value = actVideoEl.querySelector('video');
        if (value) {
            try {
                value.pause();
                value.removeAttribute('src');
                value.load();
            } catch (e) {
                // 释放失败不影响后续动作
            }
        }
        if (actVideoEl.parentNode) {
            actVideoEl.parentNode.removeChild(actVideoEl);
        }
    }
    actVideoEl = null;
}

function removeActStamp() {
    if (actFxTimer) {
        clearTimeout(actFxTimer);
        actFxTimer = 0;
    }
    if (actFxEl && actFxEl.parentNode) {
        actFxEl.parentNode.removeChild(actFxEl);
    }
    actFxEl = null;
}

/** 收掉所有喊牌相关的浮层（换下一个动作前先清场） */
function clearActFx() {
    removeActStamp();
    removeActVideo();
}

/**
 * 放吃/碰/杠/扭的动作视频：只放一轮（约 1.5 秒）就收；视频起不来就退回横幅，别让这一下没动静。
 *
 * Chrome 76 兼容：
 * - play() 可能被静默拒绝（不抛错、Promise 永远 pending）→ pause→play 激活管线 + 递增延迟 retry
 * - 用 playing 事件（比 loadeddata 更可靠）确认真的在播
 * - 超时后如果还没 playing，降级到横幅
 */
function playActVideo(kind, action, tile, who, onFail) {
    // 老内核（Chrome < 80）不播 MP4：老人机解码 1080p 会直接卡成 PPT，
    // 动作本来就有一行「碰 五万」的文字横幅，这里退回横幅就够了。
    if (window.__legacyFx) {
        onFail();
        return;
    }
    var src = ACT_VIDEO[kind];
    var host = document.querySelector('.table-shell');
    if (!src || !host) {
        onFail();
        return;
    }
    clearActFx();
    var gen = actVideoGen;
    var wrap = document.createElement('div');
    wrap.className = 'act-video ' + kind;
    // video 元素先不带 src，下面用 JS 赋值（比 HTML src 属性更可靠）
    // poster 指向一张全透明图：出帧前内核默认会画一个带播放三角的灰色占位框，
    // 挂上 poster 就用这张透明图占位，看起来是「什么都没有」，不会闪播放图标
    wrap.innerHTML = '<video class="act-video-mp4" muted playsinline webkit-playsinline preload="auto"'
        + ' poster="images/blank-16x9.png"></video>'
        + '<span class="act-video-cap">'
        + (who ? '<i class="act-who">' + escapeHtml(who) + '</i>' : '')
        + '<b>' + action + '</b>'
        + (tile ? '<em>' + escapeHtml(tile) + '</em>' : '') + '</span>';
    host.appendChild(wrap);
    actVideoEl = wrap;
    var video = wrap.querySelector('video');
    if (video) {
        var confirmedPlaying = false;

        // 赋 src + load：显式比 HTML 属性更可靠
        video.src = src;
        // 不再手动 load()：src 赋值就会加载，load() 紧跟 pause() 在老内核上会把流掐断

        // 加 HTML 属性兜底（有些 ROM 只认 HTML 属性，不认 JS property）
        video.setAttribute('muted', '');
        video.setAttribute('playsinline', '');
        video.setAttribute('webkit-playsinline', '');
        // 明确不要原生控件：ColorOS 之类的 ROM 会自己盖一层播放条/播放按钮
        video.controls = false;
        video.removeAttribute('controls');

        // playing 事件 = 真在播，给它加 .playing class 让 CSS 亮起来
        video.addEventListener('playing', function () {
            if (gen === actVideoGen) {
                confirmedPlaying = true;
                video.classList.add('playing');
            }
        });
        video.addEventListener('timeupdate', function () {
            if (gen === actVideoGen && !confirmedPlaying && video.currentTime > 0.1) {
                confirmedPlaying = true;
                video.classList.add('playing');
            }
        });
        video.addEventListener('error', function () {
            if (gen === actVideoGen) {
                clearActFx();
                onFail();
            }
        });

        // pause→play + 递增延迟 retry
        function tryPlayAct(attempt) {
            if (gen !== actVideoGen || confirmedPlaying) return;
            attempt = attempt || 0;
            var maxAttempts = 5;
            try {
                video.muted = true;
                // 首次直接 play；只有恢复播放/重试时才 pause→play，别把刚发起的加载掐断
                if (attempt > 0 || !video.paused) {
                    try { video.pause(); } catch (e) {}
                }
                var playPromise = video.play();
                if (playPromise && playPromise.catch) {
                    playPromise.catch(function () {
                        if (attempt < maxAttempts && gen === actVideoGen && !confirmedPlaying) {
                            var delay = [100, 250, 500, 900, 1500][attempt];
                            setTimeout(function () { tryPlayAct(attempt + 1); }, delay);
                        } else if (!confirmedPlaying) {
                            // retry 耗尽：降级到横幅
                            if (gen === actVideoGen) {
                                clearActFx();
                                onFail();
                            }
                        }
                    });
                }
            } catch (e) {
                if (!confirmedPlaying && gen === actVideoGen) {
                    clearActFx();
                    onFail();
                }
            }
        }

        // 立即尝试第一次
        tryPlayAct(0);

        // 2000ms 后收掉（视频约 1.5 秒一轮；老机型解码启动慢，多留一点时间）
        actVideoTimer = setTimeout(function () {
            if (gen === actVideoGen) {
                removeActVideo();
            }
        }, 2000);
    } else {
        // 找不到 video 元素直接降级
        onFail();
    }
}

/**
 * 亮一下喊牌横幅。
 *
 * @param kind   peng / chi / gang / niu，决定配色
 * @param action 动作字：碰、吃、直杠、暗杠、续杠、扭
 * @param tile   牌名（日志里「」里的内容），没有就只显示动作
 * @param who    谁做的这个动作（日志开头的玩家名），没有就不显示
 */
function playActCall(kind, action, tile, who) {
    var host = document.querySelector('.table-shell');
    if (!host) {
        return;
    }
    clearActFx();
    var el = document.createElement('div');
    el.className = 'act-fx ' + kind;
    el.innerHTML = '<i class="act-rays"></i><span class="act-band">'
        + (who ? '<i class="act-who">' + escapeHtml(who) + '</i>' : '')
        + '<b>' + action + '</b>'
        + (tile ? '<em>' + escapeHtml(tile) + '</em>' : '') + '</span>';
    host.appendChild(el);
    actFxEl = el;
    actFxTimer = setTimeout(removeActStamp, 950);
    if (kind === 'gang') {
        // 杠分量重一点：桌面跟着轻震一下
        host.classList.remove('shake');
        void host.offsetWidth;
        host.classList.add('shake');
        setTimeout(function () {
            host.classList.remove('shake');
        }, 460);
    }
}

/** 动作日志都写成「谁 碰「五万」」这样，认这个格式：第 1 段是谁、第 2 段是动作、第 3 段是牌名。
 *  杠按日志里的「直杠 / 暗杠 / 续杠」原样报出去，别一律叫「杠」，不然看不出开的什么杠。 */
var ACT_LINES = [
    {re: /^([^「]{1,12}?)\s*(碰)「([^」]{1,12})」/, kind: 'peng', text: '碰'},
    {re: /^([^「]{1,12}?)\s*(吃)「([^」]{1,12})」/, kind: 'chi', text: '吃'},
    {re: /^([^「]{1,12}?)\s*(直杠|暗杠|续杠|杠)「([^」]{1,12})」/, kind: 'gang'},
    {re: /^([^「]{1,12}?)\s*(扭花|扭牌)「([^」]{1,12})」/, kind: 'niu', text: '扭'},
    // 续扭：只剩一张的扭牌也要演这一下，不然点了没动静
    {re: /^([^「]{1,12}?)\s*(又摸到扭出去的)「([^」]{1,12})」/, kind: 'niu', text: '扭'}
];

function actFxForLog(line) {
    if (!line) {
        return;
    }
    for (var index = 0; index < ACT_LINES.length; index++) {
        var matched = ACT_LINES[index].re.exec(line);
        if (!matched) {
            continue;
        }
        // 同一条日志 10 秒内只演一次：轮询乱序重放最后一条时不能再弹一遍
        var now = Date.now();
        if (actSeen[line] && now - actSeen[line] < 10000) {
            return;
        }
        actSeen[line] = now;
        var kind = ACT_LINES[index].kind;
        var action = ACT_LINES[index].text || matched[2];
        var tile = matched[3];
        var who = (matched[1] || '').trim();
        if (ACT_VIDEO[kind]) {
            // 吃碰杠扭都放动作视频；视频起不来再退回横幅
            playActVideo(kind, action, tile, who, function () {
                playActCall(kind, action, tile, who);
            });
        } else {
            playActCall(kind, action, tile, who);
        }
        return;
    }
}

function flashEvents(view) {
    var logs = view.logs || [];
    if (!logs.length) {
        logCursor.len = 0;
        logCursor.last = '';
        return;
    }
    var lastLine = logs[logs.length - 1];
    if (logCursor.len === logs.length && logCursor.last === lastLine) {
        return;
    }
    // 游标不能拿数组长度当锚：服务端的日志是**固定长度的滑动窗口**（见 Game.log，
    // 满了就从头上摘一条），长度一到上限就不动了，于是 from 永远等于上限，
    // 循环空转，报牌和碰杠胡的音效统统停摆——一局打到三十几手、日志攒满之后
    // 就再也听不见念牌，正是这个原因。
    // 改成记住「上一轮最后一条」这句原文，每一轮在数组里从后往前找它，
    // 找到就从它后面接着念。窗口怎么滑，只要它还在这 300 条里，就接得上。
    // 找不到（刚进桌、刚重连、重开一局、日志被裁掉了）就只念最后一条，
    // 免得一次把整份历史全飘出来。
    var from = logs.length - 1;
    // 刚进桌/刚重连那一帧只补声音，不补动作大字：不然一进门就砸一个「碰」出来
    var firstFrame = !logCursor.last;
    if (logCursor.last) {
        for (var backIndex = logs.length - 1; backIndex >= 0; backIndex--) {
            if (logs[backIndex] === logCursor.last) {
                from = backIndex + 1;
                break;
            }
        }
    }
    for (var logIndex = Math.max(0, from); logIndex < logs.length; logIndex++) {
        var line = logs[logIndex] || '';
        // 对手和电脑的动作没有按钮可点，声音只能跟着日志走；
        // 牌海不再飘字，牌名照样念、桌子照样响
        sfxForLog(line);
        if (!firstFrame) {
            actFxForLog(line);
        }
    }
    logCursor.len = logs.length;
    logCursor.last = lastLine;
}

/**
 * 点了胡之后在牌桌中央放一束烟花。
 *
 * <p>粒子是临时插进 DOM 的，CSS 动画跑完（约 1.4 秒）自己删掉，
 * 不占常驻节点；结算面板等这束烟花放完再弹出来，所以调用方要记下
 * 一个截止时间（见 bind.js 的 fireworkUntil）。
 */
function playFirework() {
    // 老内核不放烟花：32 个粒子同时做 transform 动画，低端 GPU 掉帧比放得还明显
    if (window.__legacyFx) {
        return;
    }
    var host = document.querySelector('.table-shell');
    if (!host) {
        return;
    }
    var box = document.createElement('div');
    box.className = 'firework';
    var colors = ['#ffd960', '#ff9a3c', '#7ce7ff', '#ff7ad9', '#b9ff7c', '#fff6c8'];
    var total = 32;
    for (var index = 0; index < total; index++) {
        var elementNode = document.createElement('i');
        var ang = (360 / total) * index + (Math.random() * 10 - 5);
        var dist = 90 + Math.random() * 120;
        elementNode.style.setProperty('--ang', ang.toFixed(1) + 'deg');
        elementNode.style.setProperty('--dist', dist.toFixed(0) + 'px');
        elementNode.style.setProperty('--clr', colors[index % colors.length]);
        elementNode.style.animationDelay = (Math.random() * .12).toFixed(2) + 's';
        box.appendChild(elementNode);
    }
    host.appendChild(box);
    setTimeout(function () {
        if (box.parentNode) {
            box.parentNode.removeChild(box);
        }
    }, 1500);
}

function renderLogs(view) {
    var logs = view.logs || [];
    var start = Math.max(0, logs.length - 120);
    var html = '';
    for (var index = start; index < logs.length; index++) {
        var line = logs[index] || '';
        var hl = /胡|杠|扭|开花|抢杠/.test(line) ? ' hl' : '';
        html += '<div class="l' + hl + '">' + escapeHtml(line) + '</div>';
    }
    var box = $('logs');
    // 日志最多一百二十条，每 380ms 重建一次 DOM，抽屉关着也在白干——老机器上很吃 CPU
    if (box.__html !== html) {
        box.innerHTML = html;
        box.__html = html;
        if ($('logDrawer').classList.contains('open')) {
            box.scrollTop = box.scrollHeight;
        }
    }
}
