/* 青岛麻将 · 牌桌交互：按钮、手牌点击、日志抽屉事件绑定 */
'use strict';

function bindTable() {
    /*
     * 手牌只认一下点击：点哪张就打哪张，跟电脑版同一套手感。
     * 以前是「点一下选中（牌会抬起来）→ 再点底下的出牌按钮」，安卓上这一抬一按特别别扭；
     * 现在打出去能扣听的那几张角上有金色「听」，点它们就是「出这张 + 整手扣倒」。
     */
    $('myHand').addEventListener('click', function (e) {
        var tile = e.target.closest('.tile');
        if (!tile) {
            return;
        }
        var code = parseInt(tile.getAttribute('data-code'), 10);
        if (code >= 34) {
            // 花牌打不出去：点它一下就是「扭花」，亮出门前算分
            if (((S.view && S.view.options) || []).indexOf('NIU_HUA') >= 0) {
                act('NIU_HUA');
            }
            return;
        }
        var view = S.view || {};
        var canDiscard = view.phase === 'TURN' && view.currentSeat === view.mySeat
            && (view.options || []).indexOf('DISCARD') >= 0;
        if (!canDiscard) {
            return;
        }
        var id = parseInt(tile.getAttribute('data-id'), 10);
        if ((view.tingDiscardIds || []).indexOf(id) >= 0) {
            // 这一张打出去就听牌：点了直接扣倒，省掉「先选中再点扣听」
            toast('扣听 · 打出' + tileName(code));
            act('TING', {tileId: id});
            return;
        }
        act('DISCARD', {tileId: id, tileCode: code});
    });

    // 摸牌飞入动画结束就摘掉 just-drawn：动画的 transform 会盖住牌面的阴影与高亮
    $('myHand').addEventListener('animationend', function (e) {
        var tile = e.target.closest ? e.target.closest('.tile.just-drawn') : null;
        if (tile) {
            tile.classList.remove('just-drawn');
        }
    });

    // 牌桌正中那个大金胡按钮
    // 牌桌正中那个大金胡按钮：先放一束烟花，结算面板等烟花放完再出来
    $('huBig').addEventListener('click', function () {
        if (this.classList.contains('hidden')) {
            return;
        }
        this.classList.add('hidden');
        playFirework();
        S.fireworkUntil = Date.now() + 1400;
        act('HU');
    });

    $('actions').addEventListener('click', function (e) {
        var btn = e.target.closest('button[data-act]');
        if (!btn) {
            return;
        }
        var type = btn.getAttribute('data-act');
        if (type === 'CHI') {
            act('CHI', {chiIndex: parseInt(btn.getAttribute('data-idx'), 10)});
        } else if (type === 'AN_GANG' || type === 'BU_GANG' || type === 'NIU_MORE') {
            act(type, {tileCode: parseInt(btn.getAttribute('data-code'), 10)});
        } else {
            act(type);
        }
    });
}
