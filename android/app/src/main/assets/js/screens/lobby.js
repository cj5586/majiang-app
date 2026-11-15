/* 青岛麻将 · 房间等待：座位列表与房主操作 */
'use strict';

function renderLobby(view) {
    $('lobbyCode').textContent = view.roomId;
    $('lobbyName').textContent = view.roomName || ('房间 ' + view.roomId);
    var seats = view.players || [];
    var html = '';
    for (var i = 0; i < seats.length; i++) {
        var p = seats[i];
        if (!p || p.empty) {
            html += '<div class="seat empty"><div class="avatar">空</div>'
                + '<div class="who">等待牌友…</div></div>';
        } else {
            html += '<div class="seat"><div class="avatar">' + escapeHtml((p.name || '?').slice(0, 1)) + '</div>'
                + '<div class="who">' + escapeHtml(p.name)
                + (p.ai ? '<span class="tag">电脑</span>' : '')
                + (p.isMe ? '<span class="tag">我</span>' : '')
                + (p.isMe && view.isOwner ? '<span class="tag">房主</span>' : '')
                + '</div></div>';
        }
    }
    $('lobbySeats').innerHTML = html;
    // 自己还剩多少分：见底了就把借分入口顶出来，别等点了「开始游戏」才被服务端打回来
    var me = null;
    for (var k = 0; k < seats.length; k++) {
        if (seats[k] && !seats[k].empty && seats[k].isMe) {
            me = seats[k];
            break;
        }
    }
    var loanAmount = view.loanScore || 20;
    S.loanAmount = loanAmount;
    var meBroke = !!me && (me.totalScore || 0) <= 0;
    $('lobbyLoanRow').classList.toggle('hidden', !meBroke);
    if (meBroke) {
        $('btnLobbyLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    }
    // 0 分就没什么可点的了：直接把广告拉起来，不再先摆一行提示让人自己找按钮。
    // 只自动弹一次——玩家关掉没看完/没领，按钮还留着，自己再点
    if (meBroke && !S.loanAdShown) {
        S.loanAdShown = true;
        startRewardedAd(loanAmount);
    } else if (!meBroke && S.loanAdShown) {
        S.loanAdShown = false;
    }
    $('btnStart').disabled = !view.isOwner || meBroke;
    $('btnAddAi').disabled = !view.isOwner || (view.playerCount || 0) >= 4;
    $('lobbyHint').textContent = meBroke
        ? ''
        : (view.isOwner
            ? '四人到齐后点击「开始游戏」，空位可用电脑补齐。'
            : '等待房主开始游戏…');
}
