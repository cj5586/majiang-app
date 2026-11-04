/* 青岛麻将 · 牌桌交互：按钮、手牌点击、日志抽屉事件绑定 */
'use strict';

function bindTable() {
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
        var id = parseInt(tile.getAttribute('data-id'), 10);
        S.selectedId = (S.selectedId === id) ? null : id;
        var all = this.querySelectorAll('.tile');
        for (var i = 0; i < all.length; i++) {
            all[i].classList.toggle('selected',
                parseInt(all[i].getAttribute('data-id'), 10) === S.selectedId);
        }
        // 手点过之后这一张就不再自动抢选中了（点第二下取消选中也要留得住）
        syncDiscardLabel();
        syncTingButton();
    });

    // 摸牌飞入动画结束就摘掉 just-drawn：不然动画的 transform 会压住 .selected 的抬起效果
    $('myHand').addEventListener('animationend', function (e) {
        var tile = e.target.closest ? e.target.closest('.tile.just-drawn') : null;
        if (tile) {
            tile.classList.remove('just-drawn');
        }
    });

    $('myHand').addEventListener('dblclick', function (e) {
        var tile = e.target.closest('.tile');
        if (!tile) {
            return;
        }
        var id = parseInt(tile.getAttribute('data-id'), 10);
        var code = parseInt(tile.getAttribute('data-code'), 10);
        if (code >= 34) {
            // 双击花牌也是扭花，不会当成出牌
            return;
        }
        S.selectedId = id;
        act('DISCARD', {tileId: id, tileCode: code});
    });

    // 牌桌正中那个大金胡按钮
    $('huBig').addEventListener('click', function () {
        if (this.classList.contains('hidden')) {
            return;
        }
        this.classList.add('hidden');
        act('HU');
    });

    $('actions').addEventListener('click', function (e) {
        var btn = e.target.closest('button[data-act]');
        if (!btn) {
            return;
        }
        var type = btn.getAttribute('data-act');
        if (type === 'DISCARD') {
            if (S.selectedId === null || S.selectedId === undefined) {
                toast('请先选一张牌再出牌', true);
                return;
            }
            var selTile = document.querySelector('#myHand .tile.selected');
            var selCode = selTile ? parseInt(selTile.getAttribute('data-code'), 10) : 0;
            act('DISCARD', {tileId: S.selectedId, tileCode: selCode});
        } else if (type === 'TING') {
            if (S.selectedId === null || S.selectedId === undefined) {
                toast('请先选中要打出的牌', true);
                return;
            }
            var tingIds = (S.view && S.view.tingDiscardIds) || [];
            if (tingIds.indexOf(S.selectedId) < 0) {
                toast('这张牌打出去不听，换一张', true);
                return;
            }
            act('TING', {tileId: S.selectedId});
        } else if (type === 'CHI') {
            act('CHI', {chiIndex: parseInt(btn.getAttribute('data-idx'), 10)});
        } else if (type === 'AN_GANG' || type === 'BU_GANG' || type === 'NIU_MORE') {
            act(type, {tileCode: parseInt(btn.getAttribute('data-code'), 10)});
        } else {
            act(type);
        }
    });
}
