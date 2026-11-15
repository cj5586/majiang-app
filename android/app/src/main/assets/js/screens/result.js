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

    var deltas = r.deltas || [];
    var flushDeltas = r.flushDeltas || [];
    var huDeltas = r.huDeltas || [];
    var flowerDeltas = r.flowerDeltas || [];
    var gangDeltas = r.gangDeltas || [];
    var broke = r.bankruptSeats || [];
    var rows = '<div class="delta delta-head"><span class="who">玩家</span>'
        + '<span>本局得分</span><span>总分</span></div>';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var d = deltas[p.seat] || 0;
        var hu = huDeltas[p.seat] || 0;
        var fl = flowerDeltas[p.seat] || 0;
        var gg = gangDeltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = broke.indexOf(p.seat) >= 0 || left <= 0;
        rows += '<div class="delta' + (isBroke ? ' broke' : '') + '">'
            + '<span class="who">' + escapeHtml(p.name) + (isBroke ? '<i class="broke-tag">分数见底</i>' : '')
            + '</span>'
            + '<span class="' + (d >= 0 ? 'up' : 'down') + '">' + fmtScore(d) + '</span>'
            + '<span class="left">' + left + '</span></div>';
        // 拆账：胡牌那一下、花分、杠分三笔分开写。
        // 花分/杠分是当场结清的，混在净变化里看不出来，谁被花杠拖下去都说不清
        var parts = [];
        if (hu !== 0) {
            parts.push('胡牌 ' + fmtScore(hu));
        }
        if (fl !== 0) {
            parts.push('花 ' + fmtScore(fl));
        }
        if (gg !== 0) {
            parts.push('杠 ' + fmtScore(gg));
        }
        if (fl !== 0 || gg !== 0) {
            rows += '<div class="delta-extra">↳ ' + parts.join(' ／ ')
                + '（花分、杠分在摸到/杠出时就当场结清了）</div>';
        }
    });
    rows += '<div class="delta-note">杠分、花分在打出时就当场结清了，'
        + '这里的本局得分是这一局的净变化；亮牌里的「花」就是花分的来由</div>';
    $('resultDeltas').innerHTML = rows;

    // 亮牌：一局结束后四家的牌都摊开（吃碰杠扭的副露一并列出）
    var handRows = '';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var fl = p.flowersOut || [];
        if ((!p.hand || !p.hand.length) && !fl.length) {
            return;
        }
        var list = (p.hand || []).slice();
        sortHand(list, view.hunCode);
        var tiles = '';
        for (var i = 0; i < list.length; i++) {
            tiles += tileHTML(list[i].code, {size: 'small'});
        }
        // 花牌单独一栏：扭出去的花一直亮在门前，结算时要能看见哪几张花换来了多少分
        var flowerRow = '';
        if (fl.length) {
            var ftiles = '';
            for (var j = 0; j < fl.length; j++) {
                ftiles += tileHTML(fl[j].code, {size: 'small'});
            }
            var fscore = flowerDeltas[p.seat] || 0;
            flowerRow = '<div class="rv-flowers" title="花分是净额：自家扭花收三家的，别人扭花自家要付">'
                + '<span class="rv-tag">花</span>'
                + ftiles
                + '<span class="rv-fscore ' + (fscore >= 0 ? 'up' : 'down') + '">'
                + fmtScore(fscore) + ' 分</span></div>';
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
            + flowerRow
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
        hint.textContent = '分数已经见底了，借分后可以继续，或者结束牌局。';
        hint.classList.remove('hidden');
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
