/* 青岛麻将 · 首页动效调度器（v2.79）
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
 * 做法：首页的常驻装饰动效不再交给 CSS animation（它按满帧跑），
 * 统一注册到这里，由 requestAnimationFrame 门控按固定帧率驱动：
 *   - 常驻 6fps：呼吸/流光/圆环这类慢动效，人眼分辨不出 8 帧和 60 帧的区别
 *   - burst 45fps：翻牌、入桌这些交互瞬间临时提速，结束立刻回落
 *   - 0fps：关闭（省电模式）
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
        burstTimer: 0
    };

    function runOnce(now) {
        state.raf = 0;
        var seconds = now / 1000;
        for (var taskIndex = 0; taskIndex < state.tasks.length; taskIndex++) {
            try {
                state.tasks[taskIndex](seconds);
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
        if (state.fps <= 0) {
            return;
        }
        state.timer = window.setTimeout(function () {
            state.raf = window.requestAnimationFrame(runOnce);
        }, Math.round(1000 / state.fps));
    }

    function start() {
        if (!state.raf && !state.timer) {
            schedule();
        }
    }

    window.MjFx = {
        ecoFps: ECO_FPS,
        add: function (task) {
            state.tasks.push(task);
            start();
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
        stop: function () {
            state.fps = 0;
            window.clearTimeout(state.timer);
            state.timer = 0;
        },
        resume: function () {
            state.fps = ECO_FPS;
            schedule();
        }
    };
})();
