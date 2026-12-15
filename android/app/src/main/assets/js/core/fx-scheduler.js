/* 青岛麻将 · 动效调度器（v2.79 起，v2.87 加闸门）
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
 * 由 requestAnimationFrame 门控按固定帧率驱动：
 *   - 常驻 6fps：呼吸/流光/圆环这类慢动效，人眼分辨不出 6 帧和 60 帧的区别
 *   - burst 45fps：翻牌、入桌这些交互瞬间临时提速，结束立刻回落
 *   - 0fps：关闭（省电模式 / 页面看不见 / App 切后台 / 被弹窗盖住）
 *
 * v2.87 补的四个闸门（真机实测：牌桌上什么都不动，CPU 仍有 25%，
 * 全停调度器立刻 0.1% —— 说明开销全在「给看不见的元素写样式」上）：
 *   1. 屏幕闸：每个任务带一个 guard，当前不在那个页面就直接跳过，一个属性都不写；
 *   2. 后台闸：document.hidden 时整个停，回前台再接着跑；
 *   3. 遮挡闸：弹窗盖住页面时暂停，关掉再恢复（被遮住的动画还在跑就是白烧算力）；
 *   4. 省电闸：设置里的「省电模式」关掉调度器，但操作动效（CSS 一次性的）照旧。
 */
(function () {
    'use strict';

    var ECO_FPS = 6;
    var BURST_FPS = 45;

    var state = {
        fps: ECO_FPS,
        raf: 0,
        timer: 0,
        tasks: [],
        burstTimer: 0,
        /* 屏幕闸由调用方 stop()/resume() 控制，默认关着，谁注册谁开 */
        enabled: false,
        /* 省电模式 */
        ecoOff: false,
        /* 被弹窗盖住时 >0 */
        covered: 0,
        /* App 切到后台 */
        docHidden: false
    };

    /** 现在到底该不该出帧：四个闸全开才跑。 */
    function active() {
        return state.enabled && !state.ecoOff && !state.docHidden && state.covered === 0 && state.fps > 0;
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
        for (var taskIndex = 0; taskIndex < state.tasks.length; taskIndex++) {
            var item = state.tasks[taskIndex];
            if (item.guard && !item.guard()) {
                /* 不在这个页面：连样式都不写，否则等于给看不见的树做样式重算 */
                continue;
            }
            try {
                item.run(seconds);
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
        if (!active()) {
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
        }, Math.round(1000 / state.fps));
    }

    window.MjFx = {
        ecoFps: ECO_FPS,
        /**
         * 注册一个常驻动效。
         *
         * @param {Function} task  每帧回调，参数是秒数
         * @param {Function} [guard] 返回 false 时这一帧直接跳过（用来挡「不在这个页面」）
         * @returns {Function} 传进来的那个回调，方便取消
         */
        add: function (task, guard) {
            state.tasks.push({ run: task, guard: guard || null });
            schedule();
            return task;
        },
        clear: function () {
            state.tasks.length = 0;
        },
        setFps: function (fps) {
            state.fps = fps;
            schedule();
        },
        burst: function (ms) {
            state.fps = BURST_FPS;
            window.clearTimeout(state.burstTimer);
            state.burstTimer = window.setTimeout(function () {
                state.fps = ECO_FPS;
                schedule();
            }, ms || 1200);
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
        /** 调试用：看一眼当前四个闸的状态 */
        debug: function () {
            return {
                enabled: state.enabled,
                ecoOff: state.ecoOff,
                covered: state.covered,
                docHidden: state.docHidden,
                fps: state.fps,
                tasks: state.tasks.length,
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