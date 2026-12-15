/* 青岛麻将 · 通用工具：轮询间隔、全局状态 S、DOM 取值/显隐、HTML 转义、顶部提示 */
'use strict';

/* 轮询要跟得上电脑每一步（摸牌、出牌之间后端各停 0.6~0.7 秒） */
var POLL_MS = 700;

var S = {
    token: null,
    /* O-06 会话票据：入座时服务端发的，动这一座要带上；换房间就换一张 */
    ticket: null,
    roomId: null,
    view: null,
    /* O-01 状态版本号：上一帧服务端算出来的 seq，下一轮带回 since；一样就只回一小段「没变」 */
    stateSeq: 0,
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
    if (!el) {
        return;
    }
    // 原本就显示着：只补 class，别再做后面的强制重排。
    // 牌桌每 380ms 轮询一次都会走 show()，而 void el.offsetWidth 会逼浏览器
    // 同步排版整张桌子（几十张牌背 + 阴影），老机器上这就是持续掉帧的来源。
    var wasHidden = el.classList.contains('hidden');
    var isModal = el.classList.contains('modal');
    if (isModal) {
        // 旧 WebView 上 DOM 顺序靠后的元素才会画在最上面，只靠 z-index 在部分国产 ROM 上会失效
        if (el.parentNode === document.body) {
            document.body.appendChild(el);
        }
        // 再兜一层内联样式：某些系统 WebView 对 CSS 的 inset / z-index 组合有渲染 bug，
        // 内联写死四个方向 + 最高层级 + display，保证弹窗一定铺满并压在最上面
        el.style.position = 'fixed';
        el.style.top = '0';
        el.style.right = '0';
        el.style.bottom = '0';
        el.style.left = '0';
        el.style.zIndex = '2147483647';
        el.style.display = 'flex';
    }
    el.classList.remove('hidden');
    if (wasHidden && isModal && window.MjFx) {
        // 遮挡闸：弹窗盖上来以后，底下的呼吸/流光谁都看不见，
        // 但浏览器照旧每帧算 —— 白烧算力，切后台都不如这个常见。
        window.MjFx.cover();
    }
    if (wasHidden) {
        // 只有从隐藏切到显示时才需要强制一次重排，避免个别机型首帧不重绘
        void el.offsetWidth;
    }
}

function hide(el) {
    if (el) {
        var wasOpen = !el.classList.contains('hidden');
        el.classList.add('hidden');
        if (wasOpen && el.classList.contains('modal') && window.MjFx) {
            window.MjFx.uncover();
        }
    }
}

function escapeHtml(text) {
    return String(text == null ? '' : text).replace(/[&<>"']/g, function (c) {
        return {'&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;'}[c];
    });
}

/**
 * 短震一下（O-19）。
 *
 * 手机静音、戴着耳机、或者把音效关掉的时候，光看屏幕根本注意不到轮到你了。
 * 这里给三个时点各震 30ms：轮到你出牌、被吃碰杠、托管倒计时快走完。
 *
 * <p>iOS 的 WebView 没有 navigator.vibrate，调用是空操作；设置里关掉「震动反馈」
 * 也直接返回。震动失败不影响出牌，异常一律吞掉。
 *
 * @param {number} [ms] 震动时长（毫秒），默认 30
 */
function haptic(ms) {
    if (!navigator || typeof navigator.vibrate !== 'function') {
        return;
    }
    try {
        if (typeof loadSettings === 'function') {
            var settings = loadSettings();
            if (settings && settings.vibrate === false) {
                return;
            }
        }
        navigator.vibrate(ms || 30);
    } catch (e) {
        /* 震不了就算了，别把出牌带崩 */
    }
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

