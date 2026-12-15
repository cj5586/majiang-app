/* 青岛麻将 · 动效调度器（v2.79 起，v2.87 加闸门，2.1.2 支持按任务分帧）
 *
 * 为什么要有这个东西：
 *   WebView 里只要有「逐帧变化」，哪怕 4x4 像素的小方块，它也会把整块屏每帧重绘一遍。
 *   真机实测（小米13 / 2277x1078 / 120Hz）：
 *     CSS 动画 12 个        -> CPU 129%（吃满一个核，机身发烫）
 *     全部停掉              -> CPU 0.4%
 *     每秒重绘 30 次        -> 74%
 *     每秒重绘 10 次        -> 27%
 *     每秒重绘 2 次         -> 7%
 *   也就是说：贵的是「每秒重绘多少次」，「画多大」几乎不影响。
 *
 * 做法：常驻装饰动效不再交给 CSS animation（它按满帧跑），统一注册到这里，
 * 由 requestAnimationFrame 门控按固定帧率驱动。
 *
 * 2.1.2 起每个任务可以带自己的帧率，因为不同类型的动效对帧率的要求差得很远：
 *   - 明灭 / 呼吸类（透明度来回变）：6fps 人眼就看不出台阶，给高了纯烧电；
 *   - 位移 / 旋转类（金尘上浮、光束慢转、蚂蚁线走格）：12fps 才不显跳；
 *   - burst 45fps：翻牌、入桌这些交互瞬间临时提速，结束立刻回落。
 *
 * 四个闸门（真机实测：牌桌上什么都不动，CPU 仍有 25%，
 * 全停调度器立刻 0.1% —— 说明开销全在「给看不见的元素写样式」上）：
 *   1. 屏幕闸：每个任务带一个 guard，当前不在那个页面就直接跳过，一个属性都不写；
 *   2. 后台闸：document.hidden 时整个停，回前台再接着跑；
 *   3. 遮挡闸：弹窗盖住页面时暂停，关掉再恢复（被遮住的动画还在跑就是白烧算力）；
 *   4. 省电闸：设置里的「省电模式」关掉调度器，但操作动效（CSS 一次性的）照旧。
 */
(function () {
    'use strict';

    var DEFAULT_FPS = 6;
    var BURST_FPS = 45;
    /* 单个任务允许的上限：谁写 60 谁就是把整台机器的功耗还回去 */
    var MAX_FPS = 20;

    var state = {
        tasks: [],
        raf: 0,
        timer: 0,
        burstUntil: 0,
        /* 屏幕闸由调用方 stop()/resume() 控制，默认关着，谁注册谁开 */
        enabled: false,
        /* 省电模式 */
        ecoOff: false,
        /* 被弹窗盖住时 >0 */
        covered: 0,
        /* App 切到后台 */
        docHidden: false
    };

    /** 现在屏幕上真的有弹窗盖着吗（不看计数，直接问 DOM）。 */
    function modalVisible() {
        return !!document.querySelector('.modal:not(.hidden)');
    }

    /** 现在到底该不该出帧：四个闸全开才跑。 */
    function active() {
        if (!state.enabled || state.ecoOff || state.docHidden) {
            return false;
        }
        /* 2.1.2：计数和 DOM 对不上时以 DOM 为准。
           之前 leaveToHome / 重建弹窗这类路径漏调 uncover，计数卡在 1，
           首页从此一个动效都不动（实测 covered=1、active=false）。
           这里只在计数 >0 时才查一次 DOM，正常路径零开销。 */
        if (state.covered > 0 && !modalVisible()) {
            state.covered = 0;
        }
        return state.covered === 0;
    }

    function burstOn() {
        return state.burstUntil > 0 && Date.now() < state.burstUntil;
    }

    /** 这一轮该按多快的节奏唤醒：取当前可见任务里最高的那个。 */
    function fpsNow() {
        if (!active()) {
            return 0;
        }
        if (burstOn()) {
            return BURST_FPS;
        }
        var top = 0;
        for (var index = 0; index < state.tasks.length; index++) {
            var item = state.tasks[index];
            if (item.guard && !item.guard()) {
                continue;
            }
            if (item.fps > top) {
                top = item.fps;
            }
        }
        return top;
    }

    function cancel() {
        window.clearTimeout(state.timer);
        state.timer = 0;
        if (state.raf) {
            window.cancelAnimationFrame(state.raf);
            state.raf = 0;
        }
    }

    function runOnce(now) {
        state.raf = 0;
        if (!active()) {
            return;
        }
        var seconds = now / 1000;
        var burst = burstOn();
        for (var index = 0; index < state.tasks.length; index++) {
            var item = state.tasks[index];
            if (item.guard && !item.guard()) {
                /* 不在这个页面：连样式都不写，否则等于给看不见的树做样式重算 */
                continue;
            }
            if (!burst && now - item.last < item.every - 1) {
                continue;
            }
            item.last = now;
            try {
                item.run(seconds, now);
            } catch (error) {
                // 单个动效抛异常不能拖死整条调度，下一页会自己重新注册
            }
        }
        schedule();
    }

    /* 关键：不能常挂 requestAnimationFrame。
       实测一直挂着 rAF（哪怕回调什么都不做）也会让渲染管线按屏幕刷新率
       持续出帧，fps 设成 0 时 CPU 仍有 39~50%；改成「按需唤醒」才真的降到 0.4%。
       所以这里每轮只请求一帧，画完用 setTimeout 隔一个周期再唤醒。 */
    function schedule() {
        window.clearTimeout(state.timer);
        state.timer = 0;
        var fps = fpsNow();
        if (!fps) {
            if (state.raf) {
                window.cancelAnimationFrame(state.raf);
                state.raf = 0;
            }
            return;
        }
        if (state.raf) {
            return;
        }
        state.timer = window.setTimeout(function () {
            state.raf = window.requestAnimationFrame(runOnce);
        }, Math.round(1000 / fps));
    }

    window.MjFx = {
        /** 呼吸类默认帧率，给调用方做个参考 */
        ecoFps: DEFAULT_FPS,
        /**
         * 注册一个常驻动效。
         *
         * @param {Function} task  每帧回调，参数是秒数
         * @param {Function} [guard] 返回 false 时这一帧直接跳过（用来挡「不在这个页面」）
         * @param {number} [fps]   这个任务自己的帧率，默认 6，上限 20
         * @returns {Function} 传进来的那个回调，方便取消
         */
        add: function (task, guard, fps) {
            var rate = Math.max(1, Math.min(MAX_FPS, fps || DEFAULT_FPS));
            state.tasks.push({
                run: task,
                guard: guard || null,
                fps: rate,
                every: 1000 / rate,
                /* 稍微错开一点，避免所有任务挤在同一帧里算 */
                last: 0
            });
            schedule();
            return task;
        },
        clear: function () {
            state.tasks.length = 0;
        },
        burst: function (ms) {
            state.burstUntil = Date.now() + (ms || 1200);
            window.clearTimeout(state.burstTimer);
            state.burstTimer = window.setTimeout(function () {
                state.burstUntil = 0;
                schedule();
            }, (ms || 1200) + 20);
            schedule();
        },
        /** 离开有动效的页面：整条调度停掉 */
        stop: function () {
            state.enabled = false;
            cancel();
        },
        /** 回到有动效的页面：恢复 */
        resume: function () {
            state.enabled = true;
            schedule();
        },
        /** 省电模式开关；关掉时连画面都不该再动 */
        setEco: function (on) {
            state.ecoOff = !!on;
            schedule();
        },
        /** 弹窗盖上页面：被遮住的东西不该继续画 */
        cover: function () {
            state.covered++;
            schedule();
        },
        /** 弹窗关掉：只剩最后一个弹窗关闭时才真正恢复 */
        uncover: function () {
            state.covered = Math.max(0, state.covered - 1);
            schedule();
        },
        /** 换屏时把遮挡计数归零：换页等于所有弹窗都已经不在了 */
        resetCover: function () {
            state.covered = 0;
            schedule();
        },
        /** 调试用：看一眼当前四个闸的状态 */
        debug: function () {
            return {
                enabled: state.enabled,
                ecoOff: state.ecoOff,
                covered: state.covered,
                modalVisible: modalVisible(),
                docHidden: state.docHidden,
                fps: fpsNow(),
                burst: burstOn(),
                tasks: state.tasks.map(function (item) {
                    return item.fps;
                }),
                active: active()
            };
        }
    };

    /* 后台闸：WebView 在后台未必真的停 rAF，主动停掉最稳 */
    document.addEventListener('visibilitychange', function () {
        state.docHidden = document.hidden;
        if (state.docHidden) {
            cancel();
        } else {
            schedule();
        }
    });
})();