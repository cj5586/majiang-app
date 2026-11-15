/* 青岛麻将 · 结算面板：本局得分、亮牌、借贷 */
'use strict';

function renderResult(view) {
    var r = view.result;
    if (view.phase !== 'FINISHED' || !r) {
        hide($('overlay'));
        return;
    }
    // 刚点完胡：烟花先放完（约 1.4 秒），结算面板再弹出来
    if (S.fireworkUntil && Date.now() < S.fireworkUntil) {
        hide($('overlay'));
        return;
    }
    S.fireworkUntil = 0;
    var winners = r.winners || [];
    var mine = winners.filter(function (w) {
        return w.seat === view.mySeat;
    });
    var over = !!view.tableOver;
    if (over) {
        $('resultTitle').textContent = '本桌 4 圈打完';
    } else {
        $('resultTitle').textContent = r.drawGame ? '荒庄' : (mine.length ? '你胡牌了！' : '本局结束');
    }
    var summary = r.summary || '';
    if (!r.drawGame && winners.length) {
        summary = winners.map(function (w) {
            // score 只是牌型分（底 × 倍数）：自摸每家 ×2、牵扯庄家再 ×2 都在服务端的 payText 里
            var head = w.name + '：' + (w.types || []).join(' + ') + '（底 ' + w.base + ' × ' + w.multiplier
                + ' = 牌型分 ' + w.score + '）';
            if (w.payText) {
                return head + '，' + w.payText;
            }
            return head + '，' + (w.selfDraw ? '自摸' : ((w.fromName || '点炮者') + ' 点炮'));
        }).join('\n');
    }
    $('resultSummary').textContent = summary;

    var huDeltas = r.huDeltas || [];
    var broke = r.bankruptSeats || [];
    var drawGame = !!r.drawGame;
    // 结算只讲胡牌这一笔：花分、杠分在摸着杠着的那一刻就已经记进分数了，
    // 牌桌上一直看得见，结算再摊一遍只会把「这局到底赢了多少」搅浑
    var rows = '<div class="delta delta-head"><span class="who">玩家</span>'
        + '<span>胡牌得分</span><span>总分</span></div>';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var hu = huDeltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = broke.indexOf(p.seat) >= 0 || left <= 0;
        // 荒庄没人胡，这一列不是 0 分，是「没有这笔」
        var cell = drawGame
            ? '<span class="left">—</span>'
            : '<span class="' + (hu >= 0 ? 'up' : 'down') + '">' + fmtScore(hu) + '</span>';
        rows += '<div class="delta' + (isBroke ? ' broke' : '') + '">'
            + '<span class="who">' + escapeHtml(p.name) + (isBroke ? '<i class="broke-tag">分数见底</i>' : '')
            + '</span>'
            + cell
            + '<span class="left">' + left + '</span></div>';
    });
    $('resultDeltas').innerHTML = rows;

    // 亮牌：一局结束后四家的牌都摊开（吃碰杠扭的副露一并列出）
    var handRows = '';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        if (!p.hand || !p.hand.length) {
            return;
        }
        var list = (p.hand || []).slice();
        sortHand(list, view.hunCode);
        var tiles = '';
        for (var i = 0; i < list.length; i++) {
            tiles += tileHTML(list[i].code, {size: 'small'});
        }
        // 胡牌那家整行铺金 + 名字后面盖个「胡」：四家亮牌一屏看下来，
        // 谁胡的不用再从头数牌型
        var huRow = false;
        for (var wi = 0; wi < winners.length; wi++) {
            if (winners[wi].seat === p.seat) {
                huRow = true;
                break;
            }
        }
        handRows += '<div class="reveal-row' + (p.isMe ? ' me' : '') + (huRow ? ' hu' : '') + '">'
            + '<span class="rv-who">' + escapeHtml(p.wind || '') + ' '
            + escapeHtml(p.name) + '</span>'
            + (huRow ? '<i class="rv-hu">胡</i>' : '')
            + '<div class="rv-hand">' + tiles + '</div>'
            + (p.melds && p.melds.length
                ? '<div class="rv-melds">' + meldsHTML(p.melds, 'small', p.seat) + '</div>'
                : '')
            + '</div>';
    });
    $('resultHands').innerHTML = handRows;

    var meBroke = broke.indexOf(view.mySeat) >= 0
        || balanceOf(playerBySeat(view, view.mySeat)) <= 0;
    var loanAmount = view.loanScore || 20;
    // 广告页上「领取 N 分」要写这个数，按钮点下去读同一份
    S.loanAmount = loanAmount;
    $('btnLoan').classList.toggle('hidden', !meBroke);
    $('btnLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    $('btnNextHand').disabled = meBroke;
    $('btnNextHand').textContent = over ? '开新桌（重新摇骰定庄）' : '继续下一局';
    var hint = $('resultHint');
    if (meBroke) {
        // 借分按钮就在下面一行，「看广告借 N 分」已经把话说完了，不再多写一行提示
        hint.textContent = '';
        hint.classList.add('hidden');
    } else if (broke.length) {
        hint.textContent = '有玩家分数见底，需要先借分才能继续。';
        hint.classList.remove('hidden');
    } else if (over) {
        hint.textContent = '本桌打了 4 圈（东南西北各一圈），重新开桌会重新摇骰定庄。';
        hint.classList.remove('hidden');
    } else {
        hint.textContent = '';
        hint.classList.add('hidden');
    }
    show($('overlay'));
}
