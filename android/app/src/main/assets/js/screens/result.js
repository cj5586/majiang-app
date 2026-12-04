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
        // BUG-078：桌圈数是服务端下发的 roundsPerTable，别再写死「4 圈」
        $('resultTitle').textContent = '本桌 ' + (view.roundsPerTable || 4) + ' 圈打完';
    } else {
        $('resultTitle').textContent = r.drawGame ? '荒庄' : (mine.length ? '你胡牌了！' : '本局结束');
    }
    var summary = r.summary || '';
    if (!r.drawGame && winners.length) {
        summary = winners.map(function (w) {
            // 一句话把「谁胡、胡的谁的什么牌 / 自摸、什么牌型、谁点炮、进多少分」说全：
            // 结算页顶上就这一行，玩家不该再去算账。
            // BUG-066：服务端 payText 自摸那句本身就是「自摸，各家付…共进 N 分」，
            // 前面已经写了「自摸」和牌型，这里只能接后半句 —— 一句话里「自摸」和金额各出现一次。
            var types = (w.types || []).join(' + ') || '平胡';
            var tile = w.winTile >= 0 ? '「' + tileName(w.winTile) + '」' : '';
            var head = w.selfDraw
                ? w.name + '：自摸' + tile + '，'
                : w.name + '：胡 ' + (w.fromName || '对手') + ' 的' + tile + '，';
            head += types;
            if ((w.multiplier || 1) > 1) {
                head += ' ×' + w.multiplier;
            }
            // 传来的是「自摸，各家付 …，共进 N 分」：自摸已经写过了，掐掉开头这两个字
            var pay = w.payText || '';
            if (w.selfDraw && pay.indexOf('自摸') === 0) {
                pay = pay.replace(/^自摸[，,]?\s*/, '');
            }
            if (!pay) {
                pay = w.selfDraw ? '自摸' : ((w.fromName || '对手') + ' 点炮');
            }
            head += '，' + pay;
            // 金额只在 payText 里出现一次：接炮是「付 N 分」，自摸是「共进 N 分」，
            // 不再补「进 +N 分」把同一笔钱说第二遍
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

    // BUG-072：结算行的「我 ±X」以前只取 huDeltas（胡牌那一下），花分、杠分全丢，
    // 跟同一行的「总 X」自相矛盾。服务端 deltas 才是全口径（deltas = flush + hu）。
    var deltas = r.deltas || r.huDeltas || [];
    var flowerD = r.flowerDeltas || [];
    var gangD = r.gangDeltas || [];
    var huD = r.huDeltas || [];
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
    // 按座位查得主，结算行里那行「怎么算的」要用到 base / multiplier / score
    var winBySeat = {};
    winners.forEach(function (w) {
        winBySeat[w.seat] = w;
    });

    // 亮牌 + 算账合成一张表：每家的进出一眼跟在牌面后面，省掉上面那张独立算账表
    var handRows = '';
    // 牌谱最后一步就是「结算那一刻」的四家手牌，服务端漏发某家亮牌时拿它兜底
    var lastSnapHand = null;
    if (view.replay && view.replay.length) {
        var lastStep = view.replay[view.replay.length - 1];
        if (lastStep && lastStep.h && lastStep.h.length === 4) {
            lastSnapHand = lastStep.h;
        }
    }
    (view.players || []).forEach(function (p) {
        if (!p || p.empty) {
            return;
        }
        var fl = p.flowersOut || [];
        // 兜底：服务端没给这一家的亮牌（旧房间 / 散场中途结算）时，
        // 拿牌谱最后一步的快照顶上，结算面板绝不能出现「一家都没有」的空表
        var list = (p.hand || []).slice();
        if (!list.length && p.handCount > 0 && lastSnapHand) {
            list = (lastSnapHand[p.seat] || []).map(function (code) {
                return {code: code};
            });
        }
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
        // 行首只留三样：风位 · 谁 · 庄/闲（庄是金底）。
        // 之前这里还挂「胡 · 张大爷点炮」「碰 张大爷 · 吃 王奶奶」两行小字，
        // 结算页一行只有 132px，挤成一团还挤到牌面上；谁胡了行框变蓝，一眼就够。
        var isDealer = p.seat === dealerSeat;
        var wind = p.wind ? escapeHtml(p.wind) : '';
        var whoCell = '<span class="rv-who">'
            + (wind ? '<b class="rv-wind">' + wind + '</b>' : '')
            + '<span class="rv-name">' + escapeHtml(p.name) + '</span>'
            + '<i class="rv-role' + (isDealer ? ' dealer' : '') + '">' + (isDealer ? '庄' : '闲') + '</i>'
            + '</span>';
        // 这家的进出和剩余总分，直接跟在牌面后面展示。
        // BUG-078：服务端算好的花/杠/胡三笔分项以前一个字都没用，
        // 玩家看到「胡了还减分」只能猜；这里把分项跟在总数下面。
        var d = deltas[p.seat] || 0;
        var left = balanceOf(p);
        var isBroke = left <= 0;
        // O-32 / BUG-072：这一行要能自己解释自己。第一行小字把花、杠、胡三笔摊开，
        // 三笔加起来必须正好等于上面那个 ±X（对不上就把差额单列成「其他」，绝不自相矛盾）；
        // 胡牌那家再加第二行「牌型 · 底分 × 倍数 = 多少分」，翻倍是哪来的也就不用猜了。
        var flower = flowerD[p.seat] || 0;
        var gang = gangD[p.seat] || 0;
        var hu = huD[p.seat] || 0;
        var parts = [];
        if (flower) { parts.push('花 ' + fmtScore(flower)); }
        if (gang) { parts.push('杠 ' + fmtScore(gang)); }
        if (hu) { parts.push('胡 ' + fmtScore(hu)); }
        if (!r.drawGame && d && (flower + gang + hu) !== d) {
            // 兜底：旧房间 / 散场结算可能有一笔没拆开，差额单列出来，别让四行数字互相打架
            parts.push('其他 ' + fmtScore(d - flower - gang - hu));
        }
        var breakdown = parts.length
            ? '<i class="rv-break">' + escapeHtml(parts.join(' · ')) + '</i>' : '';
        var w = winBySeat[p.seat];
        if (w) {
            var calc = (w.types || []).join(' + ') || '平胡';
            calc += ' · 底 ' + (w.base || 0);
            if ((w.multiplier || 1) > 1) {
                // types 里已经写着「扣听」「荒庄翻倍」这些加倍的来源，这里只补倍数本身
                calc += ' ×' + w.multiplier;
            }
            calc += ' = ' + (w.score || 0) + ' 分';
            breakdown += '<i class="rv-break rv-calc">' + escapeHtml(calc) + '</i>';
        }
        var deltaCell = r.drawGame
            ? '<span class="left">—</span>'
            : '<span class="' + (d >= 0 ? 'up' : 'down') + '">' + fmtScore(d) + '</span>';
        handRows += '<div class="reveal-row' + (p.isMe ? ' me' : '') + (isWinner ? ' winner' : '')
            + (isDealer ? ' dealer' : '') + (isBroke ? ' broke' : '') + '">'
            + whoCell
            + (isBroke ? '<i class="broke-tag">分数见底</i>' : '')
            + '<div class="rv-hand">' + tiles + '</div>'
            + (p.melds && p.melds.length
                // 结算面板所有牌都竖着摆：不传 seat，meldLayIndex 就会返回 -1，
                // 碰/杠里那张「别人给的」也不再横过来，避免左右倒着的牌
                ? '<div class="rv-melds">' + meldsHTML(p.melds, 'small') + '</div>'
                : '')
            + flowerRow
            + '<div class="rv-delta">' + deltaCell + breakdown + '<span class="left">总 ' + left + '</span></div>'
            + '</div>';
    });
    if ($('resultHands').innerHTML !== handRows) {
        $('resultHands').innerHTML = handRows;
    }

    // BUG-076：不够开局分（默认 20）就算不能开下一局，不是 0 分才算
    var needScore = view.initialScore || 20;
    var meScore = balanceOf(playerBySeat(view, view.mySeat));
    var meBroke = meScore < needScore;
    var loanAmount = view.loanScore || 20;
    // 欠得多就得多看几次：每次只给 loanAmount 分，按钮上直接写清还差多少、还剩几次
    var meLeft = meBroke ? (needScore - meScore) : 0;
    var meAds = meBroke ? Math.max(1, Math.ceil(meLeft / loanAmount)) : 0;
    $('btnLoan').classList.toggle('hidden', !meBroke);
    $('btnLoan').textContent = meAds > 1
        ? '还差 ' + meLeft + ' 分 · 还要看 ' + meAds + ' 次广告'
        : '看广告借 ' + loanAmount + ' 分';
    $('btnNextHand').disabled = meBroke;
    $('btnNextHand').textContent = over ? '开新桌' : '继续';
    var hint = $('resultHint');
    if (meBroke) {
        hint.textContent = meAds > 1
            ? '还差 ' + meLeft + ' 分：广告一次只给 ' + loanAmount + ' 分，要连看 ' + meAds + ' 次才够开局，也可以去充值。'
            : '分数已经见底了，借分后可以继续，或者返回首页。';
        hint.classList.remove('hidden');
    } else if (anyBroke) {
        hint.textContent = '有玩家分数见底，需要先借分才能继续。';
        hint.classList.remove('hidden');
    } else if (over) {
        hint.textContent = '本桌打了 ' + (view.roundsPerTable || 4)
            + ' 圈（东南西北各一圈），分数已经记下，重新开桌接着算。';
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
    // 赢了就放烟花：只挂在结算面板上，面板一收（换屏、回首页、开下一手）立刻停
    if (mine.length && !over && !r.drawGame) {
        startResultFx(view.handNo + '#' + view.roomHandNo);
    } else {
        stopResultFx();
    }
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

/* ============================ 结算页烟花 ============================
 *
 * 一直在放，不是放几发就停：每轮 3 束 → 1.2 秒后再来一轮，直到面板收起。
 *
 * 为什么用「插入即一绘」而不是逐帧动画：这台机器的 WebView 在结算层之上连续重绘
 * （canvas 每帧重画 / CSS 逐帧动画 / rAF 改 left-top 都试过）时，合成器会卡住
 * 不推新帧 —— JS 跑到 120fps、画布里有像素，屏幕却一直是上一帧。
 * 所以每轮都是「清空节点 + 重新插一批星点」，插一次就能推一帧；
 * 一轮里插三次（炸开→散开→落尽），轮与轮之间留 1.2 秒，看起来就是不停地放。
 *
 *   · 老内核（Chrome 80 以下 / html.legacy）直接不启动；
 *   · 看门狗每 180ms 看一眼 overlay 还在不在、还被不藏着，一收立刻拆层，
 *     换屏之后绝不会在首页/牌桌/别的弹窗上冒出来；
 *   · 一手只起一次循环，轮询把结算面板重画多少次都不会叠出第二套烟花。
 */
var R_FX = { host: null, steps: [], guard: 0, next: 0, key: '', shown: '', plan: [], on: false };

function resultFxAllowed() {
    if (window.__legacyFx) {
        return false;
    }
    return !document.documentElement.classList.contains('legacy');
}

function stopResultFx() {
    R_FX.on = false;
    for (var i = 0; i < R_FX.steps.length; i++) {
        clearTimeout(R_FX.steps[i]);
    }
    R_FX.steps.length = 0;
    if (R_FX.next) {
        clearTimeout(R_FX.next);
        R_FX.next = 0;
    }
    if (R_FX.guard) {
        clearInterval(R_FX.guard);
        R_FX.guard = 0;
    }
    if (R_FX.host && R_FX.host.parentNode) {
        R_FX.host.parentNode.removeChild(R_FX.host);
    }
    R_FX.host = null;
    R_FX.key = '';
    R_FX.plan.length = 0;
}

/** 排三束烟花的位置和每颗火星的方向；每轮重排一次，位置才会换地方 */
function makePlan(w, h) {
    var plan = [];
    for (var b = 0; b < 3; b++) {
        var colors = ['#ffd960', '#ffb347', '#ff7ad9', '#7ce7ff', '#b9ff7c', '#fff2c8'];
        var base = colors[(Math.random() * colors.length) | 0];
        var n = w < 700 ? 12 : 15;
        var dots = [];
        for (var i = 0; i < n; i++) {
            var a = (Math.PI * 2 / n) * i + Math.random() * .24;
            dots.push({
                a: a,
                c: Math.random() < .22 ? '#fff6d8' : base,
                r: 34 + Math.random() * 52,
                s: 4.5 + Math.random() * 4.5
            });
        }
        plan.push({
            x: w * (.2 + b * .3 + Math.random() * .08),
            y: h * (.13 + Math.random() * .16),
            dots: dots
        });
    }
    return plan;
}

/** 画一格：t=0.45 刚炸开，0.8 散开，1 落尽偏下 */
function fxPaint(t) {
    var host = R_FX.host;
    if (!host) {
        return;
    }
    while (host.firstChild) {
        host.removeChild(host.firstChild);
    }
    var frag = document.createDocumentFragment();
    var fall = 10 * t * t;
    for (var b = 0; b < R_FX.plan.length; b++) {
        var burst = R_FX.plan[b];
        for (var i = 0; i < burst.dots.length; i++) {
            var d = burst.dots[i];
            var el = document.createElement('i');
            var size = d.s * (1.35 - .55 * t);
            var rr = d.r * t;
            el.style.left = (burst.x + Math.cos(d.a) * rr) + 'px';
            el.style.top = (burst.y + Math.sin(d.a) * rr + fall) + 'px';
            el.style.width = size + 'px';
            el.style.height = size + 'px';
            el.style.opacity = (1 - .5 * t).toFixed(2);
            el.style.background = 'radial-gradient(circle, #fff 0%, ' + d.c + ' 45%, rgba(0,0,0,0) 72%)';
            frag.appendChild(el);
        }
    }
    host.appendChild(frag);
}

function startResultFx(key) {
    if (!resultFxAllowed()) {
        return;
    }
    // 同一手已经在循环里：轮询重画结算面板时不要再叠一套
    if (R_FX.shown === key && R_FX.on) {
        return;
    }
    R_FX.shown = key;
    stopResultFx();
    var ov = document.getElementById('overlay');
    if (!ov) {
        return;
    }
    var host = document.createElement('div');
    host.className = 'res-fireworks';
    // 必须直接建在结算层里：挂 body、或先挂 body 再搬进来，这台 WebView 都不绘制这一层
    ov.appendChild(host);
    R_FX.host = host;
    R_FX.key = key;
    R_FX.on = true;

    var w = window.innerWidth;
    var h = window.innerHeight;
    // 一轮 = 换一套新位置 + 三绘（炸开 → 散开 → 落尽），下一轮 1.2 秒后接上
    function round() {
        if (!R_FX.on || !R_FX.host) {
            return;
        }
        // 上一轮的三绘早跑完了，先把记下的定时器清掉，别让数组一直长
        for (var c = 0; c < R_FX.steps.length; c++) {
            clearTimeout(R_FX.steps[c]);
        }
        R_FX.steps.length = 0;
        R_FX.plan = makePlan(w, h);
        var steps = [.45, .8, 1];
        for (var s = 0; s < steps.length; s++) {
            R_FX.steps.push(setTimeout((function (t) {
                return function () {
                    if (!R_FX.on || !R_FX.host) {
                        return;
                    }
                    fxPaint(t);
                };
            })(steps[s]), s * 260));
        }
        R_FX.next = setTimeout(round, 1200);
    }
    round();
    // 面板一收 / 换屏 → 立刻拆层，绝不留到别的页面
    R_FX.guard = setInterval(function () {
        if (!R_FX.host || !document.body.contains(R_FX.host)
            || !document.body.contains(ov) || ov.classList.contains('hidden')) {
            stopResultFx();
        }
    }, 180);
}

