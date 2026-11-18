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
    // 本局坐庄的是谁：结算面板要标「庄」，牵扯庄家的那一笔分数是翻倍的
    var dealerSeat = r.dealerSeat >= 0 ? r.dealerSeat : view.dealerSeat;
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
            // 只念这一手：谁胡、胡的谁的什么牌（或自摸）、什么牌型、多少倍、一家付多少；
            // 每家究竟扣多少，下边那张表里已经列了，这里不再重复
            var types = (w.types || []).join(' + ') || '平胡';
            var tile = w.winTile >= 0 ? '「' + tileName(w.winTile) + '」' : '';
            var head = w.selfDraw
                ? w.name + '：自摸' + tile + '，' + types
                : w.name + '：胡 ' + (w.fromName || '对手') + ' 的' + tile + '，' + types;
            if ((w.multiplier || 1) > 1) {
                head += '（×' + w.multiplier + ' 倍）';
            }
            // score 只是牌型分（底 × 倍数）：自摸闲家每家 ×2、庄家再 ×2；点炮只由放炮的人付
            var pay = w.selfDraw ? w.score * 2 : w.score;
            if (w.selfDraw) {
                if (w.seat === dealerSeat) {
                    head += '，每家 ' + (pay * 2) + ' 分';
                } else {
                    head += '，每家 ' + pay + ' 分（庄家 ' + (pay * 2) + ' 分）';
                }
            } else {
                if (w.fromSeat === dealerSeat || w.seat === dealerSeat) {
                    pay *= 2;
                }
                head += '，点炮付 ' + pay + ' 分';
            }
            return head;
        }).join('\n');
    }
    $('resultSummary').textContent = summary;

    // 只显示胡牌这一下的进出：花分、杠分在打牌过程中已经给过了，这里再加一遍就成了重复计算
    var huDeltas = r.huDeltas || [];
    // 谁分数见底要按「现在还剩多少」算：bankruptSeats 是结算那一刻的名单，
    // 看完广告借到分也还挂在上面，会让人以为只能退出去重开
    var anyBroke = false;
    (view.players || []).forEach(function (p) {
        if (p && !p.empty && balanceOf(p) <= 0) {
            anyBroke = true;
        }
    });
    // 谁胡了：得分行、亮牌行都换成金黄色，四家里一眼认得出赢家
    var winSeats = winners.map(function (w) {
        return w.seat;
    });
    // 2×2 排列以后没有表头的位置：总分那格自带「总」字，进出一眼分得清
    var rows = '';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var d = huDeltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = left <= 0;
        var isWin = winSeats.indexOf(p.seat) >= 0;
        var isDealer = p.seat === dealerSeat;
        // 荒庄没人胡：这一列不是 0 分，是「没有这笔」，写成一横
        var cell = r.drawGame
            ? '<span class="left">—</span>'
            : '<span class="' + (d >= 0 ? 'up' : 'down') + '">' + fmtScore(d) + '</span>';
        rows += '<div class="delta' + (isBroke ? ' broke' : '') + (isWin ? ' winner' : '')
            + (isDealer ? ' dealer' : '') + '">'
            + '<span class="who">' + escapeHtml(p.name)
            + (isDealer ? '<i class="dealer-tag">庄</i>' : '')
            + (isWin ? '<i class="win-tag">胡</i>' : '')
            + (isBroke ? '<i class="broke-tag">分数见底</i>' : '')
            + '</span>'
            + cell
            + '<span class="left">总 ' + left + '</span></div>';
    });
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
        // 花牌单独一栏：只亮出是哪几张花，不写分——花分扭出去那一下就已经进出过了（见 README 九.3）
        var flowerRow = '';
        if (fl.length) {
            var ftiles = '';
            for (var j = 0; j < fl.length; j++) {
                ftiles += tileHTML(fl[j].code, {size: 'small'});
            }
            flowerRow = '<div class="rv-flowers" title="扭出去的花牌，分在扭的那一下就结清了">'
                + '<span class="rv-tag">花</span>'
                + ftiles + '</div>';
        }
        var isWinner = winSeats.indexOf(p.seat) >= 0;
        handRows += '<div class="reveal-row' + (p.isMe ? ' me' : '') + (isWinner ? ' winner' : '')
            + (p.seat === dealerSeat ? ' dealer' : '') + '">'
            + (p.seat === dealerSeat ? '<i class="dealer-tag">庄</i>' : '')
            + '<span class="rv-who">' + escapeHtml(p.wind || '') + ' '
            + escapeHtml(p.name) + '</span>'
            + (isWinner ? '<i class="win-tag">胡</i>' : '')
            + '<div class="rv-hand">' + tiles + '</div>'
            + (p.melds && p.melds.length
                ? '<div class="rv-melds">' + meldsHTML(p.melds, 'small', p.seat) + '</div>'
                : '')
            + flowerRow
            + '</div>';
    });
    $('resultHands').innerHTML = handRows;

    var meBroke = balanceOf(playerBySeat(view, view.mySeat)) <= 0;
    var loanAmount = view.loanScore || 20;
    $('btnLoan').classList.toggle('hidden', !meBroke);
    $('btnLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    $('btnNextHand').disabled = meBroke;
    $('btnNextHand').textContent = over ? '开新桌（重新摇骰定庄）' : '继续下一局';
    var hint = $('resultHint');
    if (meBroke) {
        hint.textContent = '分数已经见底了，借分后可以继续，或者结束牌局。';
        hint.classList.remove('hidden');
    } else if (anyBroke) {
        hint.textContent = '有玩家分数见底，需要先借分才能继续。';
        hint.classList.remove('hidden');
    } else if (over) {
        hint.textContent = '本桌打了 4 圈（东南西北各一圈），分数已经记下，重新开桌接着算。';
        hint.classList.remove('hidden');
    } else if (r.drawGame) {
        hint.textContent = '荒庄：这局没人胡牌，所以胡牌得分都是 0。花分、杠分在打牌过程中已经给过了。';
        hint.classList.remove('hidden');
    } else {
        // 庄家那一行标了「庄」：牵扯庄家的每一笔都翻倍，输赢都一样，这里交代一句
        hint.textContent = '标「庄」的是本局庄家：牵扯到庄家的每一笔分数都 ×2（庄家收也翻、付也翻）。';
        hint.classList.remove('hidden');
    }
    show($('overlay'));
}
