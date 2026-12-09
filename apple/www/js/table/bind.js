/* 青岛麻将 · 牌桌交互：按钮、手牌点击、日志抽屉事件绑定 */
'use strict';

/* ------------------------------------------------------------------ */
/* 触摸与点击                                                          */
/* ------------------------------------------------------------------ */

/*
 * 华为 / 荣耀（EMUI，安卓）上「点手牌一点反应都没有」，根子在触摸事件的取法：
 * 只监听 click，靠 WebView 内核把一次触摸合成为 click；老一点的 EMUI 内核
 * 在手牌这种可横滑的容器里会把这一下吃掉，click 永远不来。
 * 这里自己认触摸——手指抬起就算一下，同时在 touchend 里 preventDefault
 * 把随后的合成 click 挡掉，避免一次点击打两张牌。
 */

/** 最近一次自己处理的触摸点击时间：紧接着的合成 click 直接忽略 */
var touchTapAt = 0;
/** 手指移动超过这个距离就当成滑动（横滑看手牌），不往外打牌 */
var TAP_SLOP = 14;

/**
 * 往上找最近的带指定 class 的祖先（包含节点自己）。
 *
 * <p>不用 Element.closest：部分 EMUI 内核里 SVG、文本节点上压根没有这个方法，
 * 一调就抛异常，表现同样是「点了没反应」。自己爬 parentNode 最稳。
 *
 * @param node 起始节点（事件 target）
 * @param cls  要找的 class
 * @param root 找到这里就停（容器本身不算）
 * @return 命中的元素，没有则 null
 */
function findUp(node, cls, root) {
    while (node && node !== root && node.nodeType === 1) {
        if (node.classList && node.classList.contains(cls)) {
            return node;
        }
        node = node.parentNode;
    }
    return null;
}

/**
 * 往上找最近的「操作按钮」：带 data-act 的 button。
 *
 * @param node 起始节点
 * @param root 找到这里就停
 * @return 按钮元素，没有则 null
 */
function findActButton(node, root) {
    while (node && node !== root && node.nodeType === 1) {
        if (node.tagName === 'BUTTON' && node.getAttribute('data-act')) {
            return node;
        }
        node = node.parentNode;
    }
    return null;
}

/**
 * 给一块区域绑「点一下」：电脑走 click，手机走 touchend，两边都只触发一次。
 *
 * @param box     区域容器
 * @param handler 收到一个类事件对象，只用 target 就够了
 */
function bindTap(box, handler) {
    if (!box) {
        return;
    }
    box.addEventListener('click', function (e) {
        // touchend 已经处理过这一次，合成 click 不再重复
        if (Date.now() - touchTapAt < 700) {
            return;
        }
        handler({target: e.target});
    });

    var startX = 0;
    var startY = 0;
    var moved = false;
    var tracking = false;
    box.addEventListener('touchstart', function (e) {
        if (e.touches.length !== 1) {
            tracking = false;
            return;
        }
        startX = e.touches[0].clientX;
        startY = e.touches[0].clientY;
        moved = false;
        tracking = true;
    }, {passive: true});
    box.addEventListener('touchmove', function (e) {
        if (!tracking || e.touches.length !== 1) {
            return;
        }
        if (Math.abs(e.touches[0].clientX - startX) > TAP_SLOP
            || Math.abs(e.touches[0].clientY - startY) > TAP_SLOP) {
            moved = true;
        }
    }, {passive: true});
    box.addEventListener('touchend', function (e) {
        if (!tracking) {
            return;
        }
        tracking = false;
        if (moved || e.changedTouches.length !== 1) {
            return;
        }
        var touch = e.changedTouches[0];
        // 抬手指时的 target 就是压着的那个元素；个别内核这时给不到，按坐标再找一次。
        // 轮询会重画手牌，手指按住的那张可能已经被换掉——节点不在文档里就按坐标重找，
        // 不然这一下会落在一个已经摘下来的元素上，等于点了没反应。
        var target = e.target && e.target.nodeType === 1 ? e.target : null;
        if (!target || !document.documentElement.contains(target)) {
            target = document.elementFromPoint(touch.clientX, touch.clientY);
        }
        if (!target) {
            return;
        }
        touchTapAt = Date.now();
        // 挡掉合成 click 和双击缩放：老内核里这一下被吃掉，后面的 click 也不会来
        if (e.cancelable) {
            e.preventDefault();
        }
        handler({target: target});
    }, {passive: false});
}

/* ------------------------------------------------------------------ */
/* 牌桌绑定                                                            */
/* ------------------------------------------------------------------ */

/**
 * 点了牌先给个视觉反馈。
 *
 * <p>出牌要走一次请求、回来还要整刷一遍，老机器上这一来一回几百毫秒很正常；
 * 这段时间牌面一动不动，玩家会以为「没点上 / 牌打不出去」，然后反复戳。
 * 先把它压暗，等服务端结果回来重画自然就复原了。
 */
function markTilePending(tile) {
    if (!tile || !tile.style) {
        return;
    }
    tile.style.opacity = '.45';
    // 服务端拒了（比如轮次已经变了）手牌内容没变、不会重画，这里兜一个复原，
    // 免得这张牌一直灰着
    setTimeout(function () {
        if (tile.style) {
            tile.style.opacity = '';
        }
    }, 1200);
}

/**
 * 点一张手牌：出牌、扣听、扭花都在这里。
 *
 * @param tile 手牌里的一个 .tile
 */
function tapTile(tile) {
    var code = parseInt(tile.getAttribute('data-code'), 10);
    if (isNaN(code)) {
        return;
    }
    // 骰子/翻混动画还在播就按住手牌（带个时长上限：动画万一半路断了，别把人卡死）
    var diceAnimating = diceBusy && Date.now() - (diceBusyAt || 0) < 5000;
    if (code >= 34) {
        // 花牌打不出去：点它一下就是「扭花」，亮出门前算分
        // 定混那串动画没播完时先按住：那时候服务端还没进 TURN，点了也是白点
        if (diceAnimating) {
            return;
        }
        if (((S.view && S.view.options) || []).indexOf('NIU_HUA') >= 0) {
            act('NIU_HUA');
        }
        return;
    }
    var view = S.view || {};
    // 还没摇骰定混就点牌：明说一句，别让玩家以为牌坏了
    if (view.phase === 'ROLL_HUN') {
        toast('先摇骰定混，定下来才能出牌');
        return;
    }
    // 定混动画（摇骰 → 翻混 → 补花）没走完之前一张都不许出：
    // 服务端这会儿可能刚进 TURN，但玩家眼睛还停在骰子上，抢这一下只会乱
    var canDiscard = !diceAnimating && view.phase === 'TURN' && view.currentSeat === view.mySeat
        && (view.options || []).indexOf('DISCARD') >= 0;
    if (!canDiscard) {
        // 被拦下时立刻补拉一次状态：老机器上轮询偶尔断档，界面停在上一轮就会误报「没轮到你」，
        // 补拉之后若确实轮到自己，再点一下就能出
        if (typeof pollOnce === 'function') {
            pollOnce();
        }
        // 把拦截原因一起亮出来，方便定位到底是轮次、阶段、选项还是动画锁
        var why = diceAnimating ? '骰子动画未结束'
            : view.phase !== 'TURN' ? '阶段=' + (view.phase || '无')
            : view.currentSeat !== view.mySeat ? '当前=' + view.currentSeat + ' 我=' + view.mySeat
            : '服务端没给出牌选项';
        toast((view.phase === 'TURN' ? '还没轮到你出牌' : '现在还不能出牌') + '（' + why + '）', true);
        return;
    }
    var id = parseInt(tile.getAttribute('data-id'), 10);
    var code = parseInt(tile.getAttribute('data-code'), 10);
    var isTingTile = (view.tingDiscardIds || []).indexOf(id) >= 0;
    markTilePending(tile);
    if (isTingTile && typeof openConfirm === 'function') {
        // 能扣听的牌弹确认：给玩家选择权，而不是像之前那样直接扣。
        // 自动扣听会剥夺玩家判断——听口窄、点炮风险大的情况下玩家可能不想锁手牌；
        // AI 是按听口宽窄决定扣不扣的，人类被强行扣听只剩窄听口，自然总输。
        openConfirm({
            title: '扣听',
            text: '打出「' + tileName(code) + '」并扣听？\n扣听后整手牌锁死，此后摸什么打什么，只能自摸胡。',
            okText: '扣听',
            cancelText: '只出牌',
            onOk: function () { act('TING', {tileId: id}); }
        });
    } else {
        act('DISCARD', {tileId: id, tileCode: code});
    }
}

/** 点一个吃 / 碰 / 杠 / 扭 / 过 按钮 */
function tapAction(btn) {
    // touchend 在置灰的按钮上照样会来，click 却不会：这里补上禁用判断
    if (btn.disabled) {
        return;
    }
    var type = btn.getAttribute('data-act');
    // 人动了手就停表，别等到 15 秒把那一下刚点的操作又判成「没人管」
    if (typeof stopClaimClock === 'function') {
        stopClaimClock();
    }
    if (type === 'CHI') {
        act('CHI', {chiIndex: parseInt(btn.getAttribute('data-idx'), 10)});
    } else if (type === 'AN_GANG' || type === 'BU_GANG' || type === 'NIU_MORE') {
        act(type, {tileCode: parseInt(btn.getAttribute('data-code'), 10)});
    } else {
        act(type);
    }
}

function bindTable() {
    /*
     * 手牌只认一下点击：点哪张就打哪张，跟电脑版同一套手感。
     * 以前是「点一下选中（牌会抬起来）→ 再点底下的出牌按钮」，安卓上这一抬一按特别别扭；
     * 现在打出去能扣听的那几张角上有金色「听」，点它们就是「出这张 + 整手扣倒」。
     */
    var hand = $('myHand');
    bindTap(hand, function (e) {
        var tile = findUp(e.target, 'tile', hand);
        if (tile) {
            tapTile(tile);
        }
    });

    // 摸牌飞入动画结束就摘掉 just-drawn：动画的 transform 会盖住牌面的阴影与高亮
    hand.addEventListener('animationend', function (e) {
        var tile = e.target.closest ? e.target.closest('.tile.just-drawn') : null;
        if (tile) {
            tile.classList.remove('just-drawn');
        }
    });

    // 牌桌正中那个大金胡按钮：先放一束烟花，结算面板等烟花放完再出来
    bindTap($('huBig'), function () {
        var btn = $('huBig');
        if (!btn || btn.classList.contains('hidden')) {
            return;
        }
        btn.classList.add('hidden');
        if (typeof stopClaimClock === 'function') {
            stopClaimClock();
        }
        if (!window.__legacyFx) {
            playFirework();
            S.fireworkUntil = Date.now() + 1400;
        }
        act('HU');
    });

    var actions = $('actions');
    bindTap(actions, function (e) {
        var btn = findActButton(e.target, actions);
        if (btn) {
            tapAction(btn);
        }
    });

    // BUG-070 / BUG-051：被托管时点自己的胶囊就把座位收回来（不用等轮到自己出牌）
    var meCapsule = $('meCapsule');
    if (meCapsule) {
        bindTap(meCapsule, function () {
            if (!meCapsule.classList.contains('managed')) {
                return;
            }
            api('/api/rooms/' + S.roomId + '/reclaim', {body: {token: S.token, ticket: S.ticket}})
                .then(function () {
                    toast('已接回来，接着自己打');
                    pollOnce();
                })
                .catch(function (e) {
                    toast((e && e.message) || '收回失败', true);
                });
        });
    }
}
