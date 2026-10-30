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
    $('btnStart').disabled = !view.isOwner;
    $('btnAddAi').disabled = !view.isOwner || (view.playerCount || 0) >= 4;
    $('lobbyHint').textContent = view.isOwner
        ? '四人到齐后点击「开始游戏」，空位可用电脑补齐。'
        : '等待房主开始游戏…';
}
