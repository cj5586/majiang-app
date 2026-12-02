/* 青岛麻将 · 结算面板：本局得分、亮牌、借贷 */
'use strict';

function renderResult(view) {
    var r = view.result;
    if (view.phase !== 'FINISHED' || !r) {
        hide($('overlay'));
        return;
    }
    // 记一条本机战绩：轮询会反复重画结算面板，recordResult 内部按手数去重
    if (typeof recordResult === 'function') {
        recordResult(view);
    }
    var winners = r.winners || [];
    // 胡牌 AI 大片：每手只播一次，播完或点了跳过再重新进来弹结算
    if (!r.drawGame && winners.length
        && typeof winFxGate === 'function' && winFxGate(view)) {
        S.fireworkUntil = 0;
        hide($('overlay'));
        return;
    }
    // 刚点完胡：烟花先放完（约 1.4 秒），结算面板再弹出来
    if (S.fireworkUntil && Date.now() < S.fireworkUntil) {
        hide($('overlay'));
        return;
    }
    S.fireworkUntil = 0;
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
            // score 只是牌型分（底 + 加分，已乘扣听/荒庄）：自摸三家各付一份，牵扯庄家的那笔再 ×2
            var pay = w.score;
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
    // 顶上那行「本局结束」小标签：标题本身就是这四个字时不再重复写一遍，
    // 只有标题换成「你胡牌了！」「荒庄」时才留它当页名
    var lab = $('resultLab');
    if (lab) {
        lab.style.display = ($('resultTitle').textContent === '本局结束') ? 'none' : '';
    }
    // 顶上一行只放得下一行字：截断的部分挂在 title 上，长按/悬停还能看全
    $('resultSummary').title = summary;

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
    // 谁胡了：亮牌行换成金黄色，四家里一眼认得出赢家
    var winSeats = winners.map(function (w) {
        return w.seat;
    });

    // 亮牌 + 算账合成一张表：每家的进出一眼跟在牌面后面，省掉上面那张独立算账表
    var handRows = '';
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var fl = p.flowersOut || [];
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
        // 这家的进出和剩余总分，直接跟在牌面后面展示
        var d = huDeltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = left <= 0;
        var deltaCell = r.drawGame
            ? '<span class="left">—</span>'
            : '<span class="' + (d >= 0 ? 'up' : 'down') + '">' + fmtScore(d) + '</span>';
        handRows += '<div class="reveal-row' + (p.isMe ? ' me' : '') + (isWinner ? ' winner' : '')
            + (p.seat === dealerSeat ? ' dealer' : '') + (isBroke ? ' broke' : '') + '">'
            + '<span class="rv-who">' + escapeHtml(p.wind || '') + ' '
            + escapeHtml(p.name) + '</span>'
            + (isBroke ? '<i class="broke-tag">分数见底</i>' : '')
            + '<div class="rv-hand">' + tiles + '</div>'
            + (p.melds && p.melds.length
                // 结算面板所有牌都竖着摆：不传 seat，meldLayIndex 就会返回 -1，
                // 碰/杠里那张「别人给的」也不再横过来，避免左右倒着的牌
                ? '<div class="rv-melds">' + meldsHTML(p.melds, 'small') + '</div>'
                : '')
            + flowerRow
            + '<div class="rv-delta">' + deltaCell + '<span class="left">总 ' + left + '</span></div>'
            + '</div>';
    });
    if ($('resultHands').innerHTML !== handRows) {
        $('resultHands').innerHTML = handRows;
    }

    var meBroke = balanceOf(playerBySeat(view, view.mySeat)) <= 0;
    var loanAmount = view.loanScore || 20;
    $('btnLoan').classList.toggle('hidden', !meBroke);
    $('btnLoan').textContent = '看广告借 ' + loanAmount + ' 分';
    $('btnNextHand').disabled = meBroke;
    $('btnNextHand').textContent = over ? '开新桌' : '继续';
    var hint = $('resultHint');
    if (meBroke) {
        hint.textContent = '分数已经见底了，借分后可以继续，或者返回首页。';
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
        // 普通结算不再多写一行说明：标题和「谁胡了什么」已经并到顶上一行了
        hint.textContent = '';
        hint.classList.add('hidden');
    }
    // 结算面板第一次弹出时播一次入场动画：轮询 380ms 重建一次节点，
    // 只在「原来藏着」这一下加 .show，700ms 后摘掉，后面的重画不会反复闪
    var wasHidden = $('overlay').classList.contains('hidden');
    var title = $('resultTitle');
    title.classList.remove('win-stamp');
    show($('overlay'));
    if (wasHidden) {
        var ov = $('overlay');
        ov.classList.remove('show');
        void ov.offsetWidth;
        ov.classList.add('show');
        setTimeout(function () {
            ov.classList.remove('show');
        }, 700);
        // 自己胡了：标题盖章进来，别人胡就只走普通入场
        if (mine.length && !over && !r.drawGame) {
            void title.offsetWidth;
            title.classList.add('win-stamp');
        }
    }
}
