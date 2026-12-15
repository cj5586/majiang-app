/* 青岛麻将 · 房间等待：座位列表与房主操作 */
'use strict';

/* 座位卡头像：我自己用真头像，电脑按名字取一只动物，其他真人用姓氏兜底 */
var SEAT_FACES = ['\uD83D\uDC31', '\uD83D\uDC36', '\uD83D\uDC3C', '\uD83E\uDD8A', '\uD83D\uDC30', '\uD83D\uDC2F', '\uD83E\uDD81', '\uD83D\uDC35'];
function seatHash(name) {
    var count = 0;
    for (var index = 0; index < (name || '').length; index++) { count = (count + (name || '').charCodeAt(index) * (index + 7)) % 997; }
    return count;
}
/**
 * 别人的头像图片缓存（BUG-073）。
 *
 * <p>房间状态 380ms 一帧，头像不能整张塞进去，所以服务端只发引用：
 * 内置的 a1~a12 直接用，自定义头像发 {@code blob:avN}，前端第一次见到时
 * 来这里取一次 data URL 存进内存，之后每帧直接命中。
 */
var SEAT_AVATAR_CACHE = {};
function avatarBlobSrc(ref) {
    if (!ref || ref.indexOf('blob:') !== 0) {
        return '';
    }
    var id = ref.slice(5);
    var hit = SEAT_AVATAR_CACHE[id];
    if (hit) {
        return hit;
    }
    if (!SEAT_AVATAR_CACHE['pending:' + id]) {
        SEAT_AVATAR_CACHE['pending:' + id] = 1;
        var base = (typeof apiBase === 'string') ? apiBase : '';
        fetch(base + '/api/local/avatar/' + id).then(function (r) {
            return r.text();
        }).then(function (text) {
            if (text && text.indexOf('data:image/') === 0) {
                // 存下来，下一帧轮询重画时就能显示
                SEAT_AVATAR_CACHE[id] = text;
            }
        }).catch(function () {
            // 取不到就保持姓氏兜底，不再重试
        });
    }
    return '';
}

function seatAvatarHTML(p) {
    if (p.isMe && typeof avatarHTML === 'function') {
        return '<div class="avatar avatar-me">' + avatarHTML((PROFILE.data && PROFILE.data.avatar) || 'a1') + '</div>';
    }
    // BUG-073：别人也用他们的真头像（服务端下发的是引用）
    if (p.avatar) {
        if (p.avatar.indexOf('blob:') === 0) {
            var src = avatarBlobSrc(p.avatar);
            if (src) {
                return '<div class="avatar"><img class="avatar-img" src="' + src + '" alt=""></div>';
            }
        } else if (typeof avatarHTML === 'function') {
            return '<div class="avatar">' + avatarHTML(p.avatar) + '</div>';
        }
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
    // BUG-073：真人没设称号就显示默认的「初来乍到」，别再拿「牌友」糊过去
    return '称号 · ' + (p.ai ? AI_TITLES[seatHash(p.name) % AI_TITLES.length] : '初来乍到');
}
function seatVip(p) {
    if (p.isMe) {
        var myVip = (PROFILE.data && PROFILE.data.vip) || 0;
        return 'VIP' + myVip;
    }
    // BUG-073：VIP 由服务端按真实充值档位下发，不再按名字哈希随机编一个
    if (p.vip != null) { return 'VIP' + p.vip; }
    return 'VIP0';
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
    // O-35：房主把这一行念给朋友就够——同 WiFi 报房间号，跨网段再报地址；
    // 没有地址（加入者视角 / 单机）就整行不显示，别留一条空白
    var conn = $('lobbyConn');
    var copyConn = $('btnCopyConn');
    var joinQrBtn = $('btnShowJoinQr');
    if (conn) {
        var ip = S.lanIp || '';
        var port = S.lanPort || 8888;
        if (ip) {
            // OO-02：写成「地址 房号」一整行，跟「复制地址」复制出去的内容一模一样，
            // 对方在「搜索加入」里粘贴就能进，不用再拆成两项来回问
            conn.textContent = '进房填：' + ip + ':' + port + ' ' + view.roomId;
            conn.classList.remove('hidden');
            if (copyConn) {
                copyConn.classList.remove('hidden');
            }
            // OO-06：有对外地址才谈得上扫码（加入者视角 / 单机没有地址）
            if (joinQrBtn) {
                joinQrBtn.classList.remove('hidden');
            }
        } else {
            conn.textContent = '';
            conn.classList.add('hidden');
            if (copyConn) {
                copyConn.classList.add('hidden');
            }
            if (joinQrBtn) {
                joinQrBtn.classList.add('hidden');
            }
        }
    }
    var seats = view.players || [];
    var html = '';
    for (var index = 0; index < seats.length; index++) {
        var value = seats[index];
        if (!value || value.empty) {
            html += '<div class="seat empty"><div class="avatar">空</div>'
                + '<div class="who">等待牌友…</div></div>';
        } else {
            html += '<div class="seat">' + seatAvatarHTML(value)
                + '<div class="who"><span class="seat-name">' + escapeHtml(value.name) + '</span>'
                + '<span class="seat-sub">' + escapeHtml(seatTitle(value)) + '<i class="seat-vip">' + escapeHtml(seatVip(value)) + '</i></span>'
                + '<span class="seat-tags">'
                + (value.ai ? '<span class="tag">电脑</span>' : '')
                + (value.isMe ? '<span class="tag">我</span>' : '')
                + (value.isMe && view.isOwner ? '<span class="tag">房主</span>' : '')
                // 每个人带多少分直接亮在座位卡上：谁见底了要借分，凑桌时一眼看清
                + (value.totalScore != null ? '<span class="seat-score' + (value.totalScore <= 0 ? ' broke' : '')
                    + '">' + value.totalScore + '<i>分</i></span>' : '')
                + (!value.ai ? '<span class="tag state' + (value.ready ? ' ready' : '') + '">'
                    + (value.ready ? '已准备' : '未准备') + '</span>' : '')
                + '</div>';
            // 房主能踢非自己的玩家（真人 + 电脑都能踢）。
            // BUG-071：按「座位号」寻址，不再取 p.token——token 只发给本人（BUG-001），
            // 别人那一座拿到的永远是 undefined，踢人必然失败
            if (view.isOwner && !value.isMe) {
                html += '<button class="btn tiny danger kick-btn" data-seat="' + value.seat
                    + '" data-name="' + escapeHtml(value.name) + '" title="踢出房间">叉出去</button>';
            }
            html += '</div>';
        }
    }
    $('lobbySeats').innerHTML = html;
    // 给刚渲染出来的踢人按钮绑点击事件（每帧重渲染所以必须每次重新绑）
    document.querySelectorAll('.kick-btn').forEach(function (btn) {
        btn.addEventListener('click', function () {
            var targetSeat = parseInt(this.getAttribute('data-seat'), 10);
            var targetName = this.getAttribute('data-name');
            openConfirm({
                title: '确认踢出',
                text: '确定要把「' + targetName + '」踢出房间吗？',
                okText: '踢出',
                onOk: async function () {
                    try {
                        // BUG-108：踢人要带票，光有 token 服务端会拒
                        await api('/api/rooms/' + S.roomId + '/kick', {
                            body: { token: S.token, ticket: S.ticket, targetSeat: targetSeat }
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
    for (var seatIndex = 0; seatIndex < seats.length; seatIndex++) {
        if (seats[seatIndex] && !seats[seatIndex].empty && seats[seatIndex].isMe) {
            me = seats[seatIndex];
            break;
        }
    }
    var loanAmount = view.loanScore || 20;
    S.loanAmount = loanAmount;
    // BUG-076：兜里的分不够一手开局分（默认 20）就不许开局，直接顶出借分入口
    var needScore = view.initialScore || 20;
    var meBroke = !!me && (me.totalScore || 0) < needScore;
    // 还差多少分、要看几次广告：欠 40 多分就得连看三次，先说清楚别让人以为看一次就完事
    var meLeft = meBroke ? (needScore - (me.totalScore || 0)) : 0;
    var meAds = meBroke ? Math.max(1, Math.ceil(meLeft / loanAmount)) : 0;
    var allReady = !!view.allReady;
    $('lobbyLoanRow').classList.toggle('hidden', !meBroke);
    if (meBroke) {
        $('btnLobbyLoan').textContent = meAds > 1
            ? '还差 ' + meLeft + ' 分 · 还要看 ' + meAds + ' 次广告'
            : '看广告借 ' + loanAmount + ' 分';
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
/**
 * OO-06：把「本机地址 + 当前房号」画成二维码挂出来，房主出示给朋友用相机扫。
 * <p>
 * 码里是一条网址：扫开后浏览器直接打开的就是这一页（页面本来就是从房主这台
 * 机器上加载的，同源），进去后按房号自动加入，不用再填地址、也不用手输房号。
 */
function openJoinQr() {
    var ip = S.lanIp || '';
    if (!ip) {
        toast('这一桌没有对外地址，扫不了码（加入者视角用不着）', true);
        return;
    }
    if (typeof qrMakeMatrix !== 'function' || typeof qrDrawToCanvas !== 'function') {
        toast('二维码组件没加载上，先用「复制地址」发给他', true);
        return;
    }
    var port = S.lanPort || 8888;
    var joinLink = 'http://' + ip + ':' + port + '/?room=' + encodeURIComponent(S.roomId);
    try {
        qrDrawToCanvas($('joinQrCanvas'), qrMakeMatrix(joinLink), 240);
    } catch (error) {
        toast('二维码生成失败：' + (error && error.message ? error.message : error), true);
        return;
    }
    $('joinQrLink').textContent = joinLink;
    show($('joinQrModal'));
}

/** 关掉「扫码进房」弹窗 */
function closeJoinQr() {
    hide($('joinQrModal'));
}
/* 「准备」按钮的金色呼吸光环：改由 MjFx 低频驱动（v2.83）
   与 CSS 里 readyPulse 同一节奏（1.7 秒一个来回、scale 1→1.05），
   但不再让渲染管线满帧重绘；按钮不可点（没有 pulse 类）时自动不动。 */
(function () {
    if (!window.MjFx) { return; }
    window.MjFx.add(function (seconds) {
        var button = document.getElementById('btnReady');
        if (!button || !button.classList.contains('pulse')) { return; }
        var phase = (seconds % 1.7) / 1.7;
        var scale = 1 + 0.05 * (0.5 - 0.5 * Math.cos(phase * 6.283185307));
        button.style.transform = 'scale(' + scale.toFixed(3) + ')';
    }, function () {
        return typeof currentScreen === 'string' && currentScreen === 'lobby';
    });
})();
