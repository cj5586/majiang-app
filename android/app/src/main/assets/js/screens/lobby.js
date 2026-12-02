/* 青岛麻将 · 房间等待：座位列表与房主操作 */
'use strict';

/* 座位卡头像：我自己用真头像，电脑按名字取一只动物，其他真人用姓氏兜底 */
var SEAT_FACES = ['\uD83D\uDC31', '\uD83D\uDC36', '\uD83D\uDC3C', '\uD83E\uDD8A', '\uD83D\uDC30', '\uD83D\uDC2F', '\uD83E\uDD81', '\uD83D\uDC35'];
function seatHash(name) {
    var h = 0;
    for (var i = 0; i < (name || '').length; i++) { h = (h + (name || '').charCodeAt(i) * (i + 7)) % 997; }
    return h;
}
function seatAvatarHTML(p) {
    if (p.isMe && typeof avatarHTML === 'function') {
        return '<div class="avatar avatar-me">' + avatarHTML((PROFILE.data && PROFILE.data.avatar) || 'a1') + '</div>';
    }
    if (p.ai) {
        return '<div class="avatar avatar-ai">' + '<span class="avatar-emoji">'
            + SEAT_FACES[seatHash(p.name) % SEAT_FACES.length] + '</span></div>';
    }
    return '<div class="avatar avatar-letter">' + escapeHtml((p.name || '?').slice(0, 1)) + '</div>';
}
function seatTitle(p) {
    if (p.isMe && typeof currentTitle === 'function') { return '称号 · ' + currentTitle(); }
    if (p.title) { return '称号 · ' + p.title; }
    var AI_TITLES = ['老牌友', '栈桥老客', '摸牌快手', '海底捞月', '一筒先生', '牌桌常客'];
    return '称号 · ' + (p.ai ? AI_TITLES[seatHash(p.name) % AI_TITLES.length] : '牌友');
}
function seatVip(p) {
    if (p.isMe) {
        var myVip = (PROFILE.data && PROFILE.data.vip) || 0;
        return 'VIP' + myVip;
    }
    if (p.vip != null) { return 'VIP' + p.vip; }
    return 'VIP' + (p.ai ? (seatHash(p.name) % 4) : 0);
}

function renderLobby(view) {
    $('lobbyCode').textContent = view.roomId;
    $('lobbyName').textContent = view.roomName || ('房间 ' + view.roomId);
    // 房间里实时列出这桌规则：房主开房时用的设置，加入者也能看到（服务端随房间返回 settings）
    if ($('lobbyRules')) {
        $('lobbyRules').textContent = view.settings
            ? '规则：' + rulesSummary(view.settings)
            : '';
    }
    var seats = view.players || [];
    var html = '';
    for (var i = 0; i < seats.length; i++) {
        var p = seats[i];
        if (!p || p.empty) {
            html += '<div class="seat empty"><div class="avatar">空</div>'
                + '<div class="who">等待牌友…</div></div>';
        } else {
            html += '<div class="seat">' + seatAvatarHTML(p)
                + '<div class="who"><span class="seat-name">' + escapeHtml(p.name) + '</span>'
                + '<span class="seat-sub">' + escapeHtml(seatTitle(p)) + '<i class="seat-vip">' + escapeHtml(seatVip(p)) + '</i></span>'
                + '<span class="seat-tags">'
                + (p.ai ? '<span class="tag">电脑</span>' : '')
                + (p.isMe ? '<span class="tag">我</span>' : '')
                + (p.isMe && view.isOwner ? '<span class="tag">房主</span>' : '')
                // 每个人带多少分直接亮在座位卡上：谁见底了要借分，凑桌时一眼看清
                + (p.totalScore != null ? '<span class="seat-score' + (p.totalScore <= 0 ? ' broke' : '')
                    + '">' + p.totalScore + '<i>分</i></span>' : '')
                + (!p.ai ? '<span class="tag state' + (p.ready ? ' ready' : '') + '">'
                    + (p.ready ? '已准备' : '未准备') + '</span>' : '')
                + '</div>';
            // 房主能踢非自己的玩家（真人 + 电脑都能踢）
            if (view.isOwner && !p.isMe) {
                html += '<button class="btn tiny danger kick-btn" data-token="' + escapeHtml(p.token)
                    + '" data-name="' + escapeHtml(p.name) + '" title="踢出房间">叉出去</button>';
            }
            html += '</div>';
        }
    }
    $('lobbySeats').innerHTML = html;
    // 给刚渲染出来的踢人按钮绑点击事件（每帧重渲染所以必须每次重新绑）
    document.querySelectorAll('.kick-btn').forEach(function (btn) {
        btn.addEventListener('click', function () {
            var targetToken = this.getAttribute('data-token');
            var targetName = this.getAttribute('data-name');
            openConfirm({
                title: '确认踢出',
                text: '确定要把「' + targetName + '」踢出房间吗？',
                okText: '踢出',
                onOk: async function () {
                    try {
                        await api('/api/rooms/' + S.roomId + '/kick', {
                            body: { token: S.token, targetToken: targetToken }
                        });
                        toast('已踢出 ' + targetName, false);
                    } catch (e) {
                        toast(e.message || '踢人失败', true);
                    }
                }
            });
        });
    });
    // 自己还剩多少分：见底了就把借分入口顶出来，别等点了「准备」才被服务端打回来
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
    var allReady = !!view.allReady;
    $('lobbyLoanRow').classList.toggle('hidden', !meBroke);
    if (meBroke) {
        $('btnLobbyLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    }
    // 自己那份准备：点过就锁住，等服务端把状态刷回来
    $('btnReady').textContent = me && me.ready ? '已准备' : '准备';
    $('btnReady').disabled = !me || !!me.ready || meBroke;
    // 能点准备时给个呼吸光环，一眼看到该干什么；准备后自动停
    $('btnReady').classList.toggle('pulse', !$('btnReady').disabled);
    // 0 分就没什么可点的了：直接把广告拉起来，不再先摆一行提示让人自己找按钮。
    // 只自动弹一次——玩家关掉没看完/没领，按钮还留着，自己再点
    if (meBroke && !S.loanAdShown) {
        S.loanAdShown = true;
        startRewardedAd(loanAmount);
    } else if (!meBroke && S.loanAdShown) {
        S.loanAdShown = false;
    }
    // 人都到齐还不够，四家（电脑算自动准备）都点了「准备」，人一齐就自动开局
    $('btnAddAi').disabled = !view.isOwner || (view.playerCount || 0) >= 4;
    var penalty = view.quitPenalty || 2;
    if (meBroke) {
        $('lobbyHint').textContent = '';
    } else if (!allReady) {
        $('lobbyHint').textContent = view.singlePlayer
            ? '三家电脑已经准备好，点「准备」就开局；中途退出扣 ' + penalty + ' 分。'
            : '等四家都点「准备」，人齐就自动开局；中途退出扣 ' + penalty + ' 分。';
    } else if (view.isOwner) {
        $('lobbyHint').textContent = '大家都准备好了，马上开局；中途退出扣 ' + penalty + ' 分。';
    } else {
        $('lobbyHint').textContent = '大家都准备好了，等待开局…';
    }
}
