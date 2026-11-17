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
            // score 只是牌型分（底 × 倍数）：自摸每家 ×2、牵扯庄家再 ×2 都在服务端的 payText 里
            var head = w.name + '：' + (w.types || []).join(' + ') + '（底 ' + w.base + ' × ' + w.multiplier
                + ' = 牌型分 ' + w.score + '）';
            if (w.payText) {
                return head + '，' + w.payText + dealerNote(w, dealerSeat);
            }
            return head + '，' + (w.selfDraw ? '自摸' : ((w.fromName || '点炮者') + ' 点炮'))
                + dealerNote(w, dealerSeat);
        }).join('\n');
    }
    $('resultSummary').textContent = summary;

    // 只显示胡牌这一下的进出：花分、杠分在打牌过程中已经给过了，这里再加一遍就成了重复计算
    var huDeltas = r.huDeltas || [];
    var broke = r.bankruptSeats || [];
    // 谁胡了：得分行、亮牌行都换成金黄色，四家里一眼认得出赢家
    var winSeats = winners.map(function (w) {
        return w.seat;
    });
    var rows = '<div class="delta delta-head"><span class="who">玩家</span>'
        + '<span>胡牌得分</span><span>总分</span></div>';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var d = huDeltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = broke.indexOf(p.seat) >= 0 || left <= 0;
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
            + '<span class="left">' + left + '</span></div>';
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

    var meBroke = broke.indexOf(view.mySeat) >= 0
        || balanceOf(playerBySeat(view, view.mySeat)) <= 0;
    var loanAmount = view.loanScore || 20;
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

/**
 * 结算摘要里补一句「庄家翻倍」的说明。
 *
 * <p>服务端给的 payText 只有「庄家 4、电脑2 4」这样的数字，数字里已经含了翻倍，
 * 但玩家看不出这个 4 是怎么来的。自摸时翻倍只落在庄家那一份上（庄家自摸则三家每份都翻），
 * 接炮时整笔翻，说法得分开，不能一句「涉及庄家 ×2」了事。
 *
 * @param {Object} w          赢家（结算视图里的一项）
 * @param {number} dealerSeat 本局庄家座位
 * @returns {string} 要追加的说明；跟庄家无关时给空串
 */
function dealerNote(w, dealerSeat) {
    if (!(dealerSeat >= 0)) {
        return '';
    }
    if (w.selfDraw) {
        return w.seat === dealerSeat ? '（庄家自摸，三家各付的都 ×2）' : '（庄家那一份 ×2）';
    }
    if (w.fromSeat === dealerSeat) {
        return '（庄家点炮，付的分数 ×2）';
    }
    return w.seat === dealerSeat ? '（庄家收，进的分 ×2）' : '';
}
