/* 青岛麻将 · 视频统一管理：场景挂起、老内核起播、首帧确认与解码器释放 */
'use strict';

(function () {
    var RETRY_DELAYS = [100, 200, 500, 800, 1200, 1800, 2500, 3500];
    var records = [];
    var suspendedGroups = {};
    var allSuspended = !!document.hidden;

    function findState(video) {
        return video && video.__videoKitState ? video.__videoKitState : null;
    }

    function groupKey(group) {
        return '$' + (group || 'default');
    }

    function isStateSuspended(state) {
        return allSuspended || state.groupSuspended;
    }

    function clearRetry(state) {
        if (state.retryTimer) {
            clearTimeout(state.retryTimer);
            state.retryTimer = 0;
        }
    }

    function clearPauseRetry(state) {
        if (state.pauseTimer) {
            clearTimeout(state.pauseTimer);
            state.pauseTimer = 0;
        }
    }

    function clearGiveUp(state) {
        if (state.giveUpTimer) {
            clearTimeout(state.giveUpTimer);
            state.giveUpTimer = 0;
        }
    }

    function safePause(video) {
        try {
            video.pause();
        } catch (e) {
            // 老 WebView 暂停尚未加载完的元素偶尔会抛错，不能影响切屏
        }
    }

    function on(state, name, fn) {
        state.video.addEventListener(name, fn);
        state.listeners.push([name, fn]);
    }

    function confirmFrame(state) {
        var video = state.video;
        if (state.released || state.givenUp) {
            return;
        }
        // 防御原生 autoplay 或挂起前已经发出的 play() 晚到：挂起时出帧也立刻停掉
        if (isStateSuspended(state)) {
            safePause(video);
            return;
        }
        // playing 只说明播放器开始工作；时间、数据和宽高都到位才算真的渲染了画面
        if (video.paused || video.currentTime <= 0.15
            || video.readyState < 2 || video.videoWidth <= 0) {
            return;
        }
        state.confirmed = true;
        state.attempt = 0;
        clearRetry(state);
        clearGiveUp(state);
        if (state.options.onPlaying) {
            // 每次有效出帧都通知：循环视频从静默暂停恢复后，场景要重新露出画面
            state.options.onPlaying(video);
        }
    }

    function giveUp(state) {
        if (state.released || state.givenUp) {
            return;
        }
        state.givenUp = true;
        clearRetry(state);
        clearPauseRetry(state);
        clearGiveUp(state);
        // 标记先落下，pause 事件和晚到的 Promise 都不能再把它播起来
        safePause(state.video);
        if (state.options.onGiveUp) {
            state.options.onGiveUp(state.video);
        }
    }

    function scheduleRetry(state) {
        if (state.released || state.givenUp || isStateSuspended(state) || state.retryTimer) {
            return;
        }
        if (state.attempt >= RETRY_DELAYS.length) {
            giveUp(state);
            return;
        }
        var delay = RETRY_DELAYS[state.attempt];
        state.attempt++;
        state.retryTimer = setTimeout(function () {
            state.retryTimer = 0;
            attemptPlay(state);
        }, delay);
    }

    function attemptPlay(state) {
        var video = state.video;
        if (state.released || state.givenUp || isStateSuspended(state)) {
            return;
        }
        // 首次 play 已让管线进入非暂停态时，后续 loadeddata/canplay 不要再把它掐断重启
        if (state.playCalls > 0 && !video.paused && !video.ended) {
            return;
        }
        clearPauseRetry(state);
        try {
            // 首次直接 play；重试或恢复时用 pause→play 重启被国产 ROM 静默停掉的管线
            if (state.playCalls > 0) {
                safePause(video);
            }
            state.playCalls++;
            var playPromise = video.play();
            if (playPromise && typeof playPromise.then === 'function') {
                playPromise.then(function () {
                    // play 请求可能在挂起前已发出，晚到的成功回调也必须服从挂起标志
                    if (state.released || state.givenUp || isStateSuspended(state)) {
                        safePause(video);
                    }
                }, function () {
                    scheduleRetry(state);
                });
            }
        } catch (e) {
            // 有的老内核不返回 Promise 而直接抛错，也走同一套递增延迟重试
            scheduleRetry(state);
        }
    }

    function resumeLoop(state) {
        if (state.released || state.givenUp || !state.loop || isStateSuspended(state)) {
            return;
        }
        // Chrome 76 的 loop 并非总可靠；从 ended 恢复必须先手动归零
        if (state.video.ended) {
            try {
                state.video.currentTime = 0;
            } catch (e) {}
        }
        attemptPlay(state);
    }

    function bind(state) {
        if (state.bound) {
            return;
        }
        state.bound = true;
        var video = state.video;
        var names = ['loadstart', 'loadeddata', 'loadedmetadata', 'canplay', 'durationchange'];
        for (var index = 0; index < names.length; index++) {
            on(state, names[index], function () {
                attemptPlay(state);
            });
        }
        on(state, 'playing', function () { confirmFrame(state); });
        on(state, 'timeupdate', function () { confirmFrame(state); });
        on(state, 'ended', function () {
            // 原生 loop 失效时手动接续；挂起期间绝不补播
            resumeLoop(state);
        });
        on(state, 'pause', function () {
            if (state.released || state.givenUp || isStateSuspended(state)
                || !state.loop || video.ended || !video.paused) {
                return;
            }
            // 循环视频被系统静默暂停时续播；主动挂起/释放已在上面被排除
            clearPauseRetry(state);
            state.pauseTimer = setTimeout(function () {
                state.pauseTimer = 0;
                attemptPlay(state);
            }, 300);
        });
        on(state, 'error', function () {
            // 文件缺失或解码失败沿用各场景自己的 onGiveUp 降级
            giveUp(state);
        });
    }

    function register(video, group) {
        if (!video) {
            return null;
        }
        var state = findState(video);
        if (state && !state.released) {
            if (group && group !== state.group) {
                state.group = group;
                state.groupSuspended = !!suspendedGroups[groupKey(group)];
            }
            return state;
        }
        group = group || 'default';
        state = {
            video: video,
            group: group,
            groupSuspended: !!suspendedGroups[groupKey(group)],
            options: {},
            src: null,
            loop: false,
            listeners: [],
            bound: false,
            released: false,
            confirmed: false,
            givenUp: false,
            playCalls: 0,
            attempt: 0,
            retryTimer: 0,
            pauseTimer: 0,
            giveUpTimer: 0
        };
        video.__videoKitState = state;
        records.push(state);
        bind(state);
        return state;
    }

    function detach(state) {
        // 注销也使晚到的 Promise 失效，否则 rejected 回调会越过注册表重新排 retry
        state.released = true;
        clearRetry(state);
        clearPauseRetry(state);
        clearGiveUp(state);
        for (var listenerIndex = 0; listenerIndex < state.listeners.length; listenerIndex++) {
            state.video.removeEventListener(state.listeners[listenerIndex][0], state.listeners[listenerIndex][1]);
        }
        state.listeners = [];
        state.bound = false;
        for (var recordIndex = records.length - 1; recordIndex >= 0; recordIndex--) {
            if (records[recordIndex] === state) {
                records.splice(recordIndex, 1);
                break;
            }
        }
        state.video.__videoKitState = null;
    }

    function unregister(video) {
        var state = findState(video);
        if (state) {
            detach(state);
        }
    }

    function suspendGroup(group) {
        suspendedGroups[groupKey(group)] = true;
        for (var index = 0; index < records.length; index++) {
            var state = records[index];
            if (state.group !== group) {
                continue;
            }
            state.groupSuspended = true;
            clearRetry(state);
            clearPauseRetry(state);
            // display:none 不会停解码，必须真正 pause
            safePause(state.video);
        }
    }

    function resumeGroup(group) {
        suspendedGroups[groupKey(group)] = false;
        for (var index = 0; index < records.length; index++) {
            var state = records[index];
            if (state.group !== group) {
                continue;
            }
            var wasSuspended = state.groupSuspended;
            state.groupSuspended = false;
            // 牌桌轮询会重复 showScreen：只有真正从挂起恢复才重启，别反复掐首帧加载
            if (wasSuspended) {
                // 一次性视频不自动补播；循环视频恢复时走统一播放管线
                resumeLoop(state);
            }
        }
    }

    function suspendAll() {
        allSuspended = true;
        for (var index = 0; index < records.length; index++) {
            clearRetry(records[index]);
            clearPauseRetry(records[index]);
            safePause(records[index].video);
        }
    }

    function resumeAll() {
        // App 的 resume 回调可能早于 visibilitychange，隐藏时不能抢跑
        if (document.hidden) {
            return;
        }
        var wasSuspended = allSuspended;
        allSuspended = false;
        // visibilitychange 与 appResume 可能连着来，第二次不能再重启播放管线
        if (!wasSuspended) {
            return;
        }
        for (var index = 0; index < records.length; index++) {
            resumeLoop(records[index]);
        }
    }

    function isSuspended(video) {
        var state = findState(video);
        return state ? isStateSuspended(state) : allSuspended;
    }

    function play(video, options) {
        if (!video) {
            return;
        }
        options = options || {};
        var state = register(video, options.group);
        var src = options.src || null;
        var srcChanged = src !== state.src;
        clearRetry(state);
        clearPauseRetry(state);
        clearGiveUp(state);
        state.options = options;
        state.loop = !!options.loop;
        state.confirmed = false;
        state.givenUp = false;
        state.attempt = 0;
        if (srcChanged) {
            state.playCalls = 0;
        }

        // JS setter + HTML attribute 双写：不同国产 ROM 认其中一套，不能只靠标签属性
        video.muted = true;
        video.playsInline = true;
        video.autoplay = true;
        video.loop = state.loop;
        if (typeof video.webkitPlaysInline !== 'undefined') {
            video.webkitPlaysInline = true;
        }
        video.setAttribute('muted', '');
        video.setAttribute('playsinline', '');
        video.setAttribute('webkit-playsinline', '');
        video.setAttribute('autoplay', '');
        if (state.loop) {
            video.setAttribute('loop', '');
        } else {
            video.removeAttribute('loop');
        }
        video.controls = false;
        video.removeAttribute('controls');
        video.preload = 'auto';

        if (src && (srcChanged || video.getAttribute('src') !== src)) {
            state.src = src;
            // 直接赋 video.src，不用 <source>；赋完不要紧跟 load()，Chrome 76 会把流掐断
            video.src = src;
        }
        if (options.giveUpAfterMs > 0) {
            state.giveUpTimer = setTimeout(function () {
                state.giveUpTimer = 0;
                giveUp(state);
            }, options.giveUpAfterMs);
        }
        if (isStateSuspended(state)) {
            // 挂起中创建的视频只准备资源，不许起播；autoplay 晚到也由 playing 回调再压停
            safePause(video);
        } else {
            attemptPlay(state);
        }
    }

    function release(video) {
        if (!video) {
            return;
        }
        var state = findState(video);
        if (state) {
            state.released = true;
            detach(state);
        }
        safePause(video);
        try {
            video.removeAttribute('src');
            // 只有释放时主动 load() 清空旧资源；起播路径绝不能这样做
            video.load();
        } catch (e) {
            // 释放失败不影响后续动作或下一局
        }
    }

    window.VideoKit = {
        register: register,
        unregister: unregister,
        suspendGroup: suspendGroup,
        resumeGroup: resumeGroup,
        suspendAll: suspendAll,
        resumeAll: resumeAll,
        isSuspended: isSuspended,
        play: play,
        release: release
    };

    // 前 20 秒每 400ms 检查一次静默暂停；所有续播都先经过挂起标志
    var watchdogTicks = 0;
    var watchdog = setInterval(function () {
        watchdogTicks++;
        for (var index = 0; index < records.length; index++) {
            var state = records[index];
            if (state.loop && !isStateSuspended(state)
                && (state.video.paused || state.video.ended)) {
                resumeLoop(state);
            }
        }
        if (watchdogTicks >= 50) {
            clearInterval(watchdog);
        }
    }, 400);

    document.addEventListener('visibilitychange', function () {
        if (document.hidden) {
            suspendAll();
        } else {
            resumeAll();
        }
    });

    // 用户手势只兜一次自动播放限制；统一入口内部仍会检查场景和全局挂起状态
    function unlockVideos() {
        for (var index = 0; index < records.length; index++) {
            var state = records[index];
            if (!isStateSuspended(state) && (state.video.paused || !state.confirmed)) {
                attemptPlay(state);
            }
        }
    }
    document.addEventListener('touchstart', function once() {
        document.removeEventListener('touchstart', once);
        unlockVideos();
    }, {passive: true});
    document.addEventListener('click', function onceClick() {
        document.removeEventListener('click', onceClick, true);
        unlockVideos();
    }, true);
})();
