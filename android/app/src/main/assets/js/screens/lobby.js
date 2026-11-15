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
        $('lobbyLoanText').textContent = '你的分数已见底（' + (me.totalScore || 0)
            + ' 分），借 ' + loanAmount + ' 分才能开局';
        $('btnLobbyLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    }
    $('btnStart').disabled = !view.isOwner || meBroke;
    $('btnAddAi').disabled = !view.isOwner || (view.playerCount || 0) >= 4;
    $('lobbyHint').textContent = meBroke
        ? '分数见底不能开局：看完一段广告借分，分数到账就能开。'
        : (view.isOwner
            ? '四人到齐后点击「开始游戏」，空位可用电脑补齐。'
            : '等待房主开始游戏…');
}
