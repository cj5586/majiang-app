/* 青岛麻将 · 摇骰：定庄骰、翻混骰的过场动画 */
'use strict';

var PIPS = {
    1: [[2, 2]],
    2: [[1, 1], [3, 3]],
    3: [[1, 1], [2, 2], [3, 3]],
    4: [[1, 1], [1, 3], [3, 1], [3, 3]],
    5: [[1, 1], [1, 3], [2, 2], [3, 1], [3, 3]],
    6: [[1, 1], [2, 1], [3, 1], [1, 3], [2, 3], [3, 3]]
};

function dieHTML(value) {
    var v = Math.max(1, Math.min(6, value || 1));
    var cells = PIPS[v];
    var out = '<div class="die">';
    for (var i = 0; i < cells.length; i++) {
        out += '<i style="grid-area:' + cells[i][0] + ' / ' + cells[i][1] + '"></i>';
    }
    return out + '</div>';
}

var diceTimers = [];

function clearDiceTimers() {
    for (var i = 0; i < diceTimers.length; i++) {
        clearTimeout(diceTimers[i]);
        clearInterval(diceTimers[i]);
    }
    diceTimers = [];
    // 中断骰子视频：换下一段动画时别让上一段的回落回调再进来
    stopDiceFx();
}

function later(fn, ms) {
    var id = setTimeout(fn, ms);
    diceTimers.push(id);
    return id;
}

/** 有骰子动画在播时别的动画排队等，别互相打断（定庄 → 开门 → 定混 依次来） */
var diceBusy = false;
/** 什么时候占上的：动画回调万一丢了，按这个时间兜底放开，别把骰子层永远卡住 */
var diceBusyAt = 0;

function hideDice() {
    clearDiceTimers();
    diceBusy = false;
    diceBusyAt = 0;
    // 下一段骰子动画（定庄 → 开门 → 定混）可能紧接着就来了：稍等一下再收，
    // 免得两段之间闪一下空白。真没有下一段了，240ms 后这层自己收起来。
    later(function () {
        hide($('diceLayer'));
    }, 240);
}

/* ------------------------------------------------------------------
   骰子动画：1~6 点各一段 MP4 素材，两颗骰子并排播。
   一开始 pair 是空的，视频播够最短时长（1 秒）再换回静态骰面。
   原来用 GIF，WebView 同一时刻只能解一路，两颗常常一颗有图一颗空着；换 MP4 后正常。
   ------------------------------------------------------------------ */
var DICE_FX_SRC = '/fx/dice/dice-';
/** 摇完之后展示的静态骰面：1.png ~ 6.png，是几就摆几 */
var DICE_STOP_SRC = '/fx/dice/';
/** 每颗骰子最短展示时长：视频本身只有一两秒，循环播够 1 秒再定点数 */
var DICE_FX_MS = 1000;
var diceFxGen = 0;
/** 正在播的骰子视频：换下一段动画时统一暂停，别让上一段的声音/解码继续占着 */
var diceFxVideos = [];

/** 作废正在播的骰子动画（回调里会检查代数，作废后不会再切骰面） */
function stopDiceFx() {
    diceFxGen++;
    for (var i = 0; i < diceFxVideos.length; i++) {
        try {
            diceFxVideos[i].pause();
        } catch (e) {
            // 已经停掉就算了
        }
    }
    diceFxVideos = [];
}

/**
 * 在 pair 容器里播两颗骰子的视频，播够时长换成对应点数的静态骰面，再回调 done。
 */
function playDiceFx(pair, a, b, done) {
    if (!pair) {
        if (done) {
            done();
        }
        return;
    }
    var gen = ++diceFxGen;
    diceFxVideos = [];
    // 一开始是空着的，等视频加载并播起来再出点数
    pair.innerHTML = '';
    var items = [];
    var values = [Math.max(1, Math.min(6, a || 1)), Math.max(1, Math.min(6, b || 1))];
    var finished = false;
    var loadedCount = 0;

    function finish() {
        if (finished || gen !== diceFxGen) {
            return;
        }
        finished = true;
        // 摇完换成对应的静态骰面：是几点就摆几点的图片
        for (var i = 0; i < items.length; i++) {
            var it = items[i];
            try {
                it.video.pause();
            } catch (e) {
                // 忽略
            }
            it.video.style.display = 'none';
            it.img.src = DICE_STOP_SRC + values[i] + '.png';
            it.img.style.display = 'block';
            // 兜底走到这里时可能有图还没加载好，先亮出来
            it.img.style.visibility = 'visible';
        }
        if (done) {
            done();
        }
    }

    /**
     * 一颗骰子有了结果（加载成功或失败）：两颗都落定再一起亮出来。
     * 以前谁先加载好谁先显示，另一颗还在路上时就只剩一张牌面，
     * 看起来就是「一个有图一个没图」。
     */
    function settle() {
        loadedCount++;
        if (loadedCount < 2) {
            return;
        }
        for (var i = 0; i < items.length; i++) {
            // 素材缺失的那颗直接用静态骰面顶上
            if (items[i].failed) {
                items[i].img.style.display = 'block';
                items[i].img.style.visibility = 'visible';
            } else {
                items[i].video.style.visibility = 'visible';
            }
        }
        if (gen === diceFxGen) {
            later(finish, DICE_FX_MS);
        }
    }

    for (var k = 0; k < 2; k++) {
        (function (idx) {
            var video = document.createElement('video');
            video.className = 'dice-fx-img';
            video.muted = true;
            video.autoplay = true;
            video.loop = true;
            video.setAttribute('muted', '');
            video.setAttribute('playsinline', '');
            video.preload = 'auto';
            var img = document.createElement('img');
            img.className = 'dice-fx-img';
            img.alt = '';
            img.style.display = 'none';
            img.style.visibility = 'hidden';
            var item = {video: video, img: img, failed: false};
            var settled = false;

            function mark() {
                if (settled) {
                    return;
                }
                settled = true;
                settle();
            }

            function fallback() {
                // 这段视频没出来：先备好静态骰面，但仍旧等两颗都落定再显示
                item.failed = true;
                img.src = DICE_STOP_SRC + values[idx] + '.png';
                mark();
            }

            video.addEventListener('loadeddata', mark);
            video.addEventListener('error', fallback);
            // 先藏着：两颗都加载好了再一起亮，避免一颗先出一颗空着
            video.style.visibility = 'hidden';
            // 用固定地址（不加时间戳）：跟预加载走同一份缓存，进牌桌时就已经拉好了
            video.src = DICE_FX_SRC + values[idx] + '.mp4';
            pair.appendChild(video);
            pair.appendChild(img);
            items.push(item);
            diceFxVideos.push(video);
            var p = video.play();
            if (p && p.catch) {
                // 自动播放被拦：仍然当作已加载，两张一起亮静态骰面兜底
                p.catch(function () {
                    if (gen === diceFxGen) {
                        fallback();
                    }
                });
            }
        })(k);
    }
    // 兜底：万一视频加载卡了，1.5 秒后直接出点数，别让骰子层一直空着
    later(finish, DICE_FX_MS + 500);
}

/**
 * 预加载 1~6 点的骰子视频。
 *
 * <p>进牌桌时先把 6 段视频拉进缓存：第一次摇骰时两颗视频都已就绪，
 * 一起出图，不会再出现「一个有图一个空着」。
 */
function preloadDiceFx() {
    for (var v = 1; v <= 6; v++) {
        var el = document.createElement('video');
        el.preload = 'auto';
        el.muted = true;
        el.src = DICE_FX_SRC + v + '.mp4';
    }
}

function diceRowHTML(r, view) {
    return '<div class="dice-row" data-seat="' + r.seat + '">'
        + '<span class="dice-who">' + escapeHtml(r.name) + '</span>'
        + '<span class="dice-pair-mini"></span>'
        + '<span class="dice-total">…</span>'
        + '</div>';
}

/** 四家依次摇骰：一个一个摇出点数，最后标出庄家 */
function playDealerDice(view, rolls, done) {
    var box = $('diceRows');
    box.innerHTML = rolls.map(function (r) {
        return diceRowHTML(r, view);
    }).join('');
    var rows = box.children;
    var i = 0;

    function next() {
        if (i >= rolls.length) {
            var dealer = playerBySeat(view, view.dealerSeat) || {};
            var max = 0;
            var maxCount = 0;
            for (var k = 0; k < rolls.length; k++) {
                max = Math.max(max, rolls[k].total);
            }
            for (var n = 0; n < rolls.length; n++) {
                if (rolls[n].total === max) {
                    maxCount++;
                }
            }
            for (var m = 0; m < rows.length; m++) {
                if (rolls[m].seat === view.dealerSeat) {
                    rows[m].classList.add('win');
                }
            }
            $('dealerNote').innerHTML = '点大坐庄：<b>' + escapeHtml(dealer.name || '?') + '</b>'
                + (dealer.wind ? '（' + dealer.wind + '家）' : '') + ' 以 <b>' + max + '</b> 点坐庄'
                + (maxCount > 1 ? '，同点由前位坐庄' : '')
                + (view.tableNo > 1
                    ? '<br>第 <b>' + view.tableNo + '</b> 桌开桌，重新摇骰定庄（第 1 圈东风）'
                    : '<br>确认庄家（东风）后，庄家连庄不换庄，输了换下家，4 圈打完换新桌');
            if (done) {
                done();
            }
            return;
        }
        var row = rows[i];
        var pair = row.querySelector('.dice-pair-mini');
        var totalEl = row.querySelector('.dice-total');
        row.classList.add('rolling');
        totalEl.textContent = '摇…';
        var cur = rolls[i];
        var rowStart = Date.now();
        // 两颗骰子各播对应点数的 GIF，落定后冻在当前帧并写点数
        playDiceFx(pair, cur.a, cur.b, function () {
            totalEl.innerHTML = '<b>' + cur.total + '</b> 点';
            row.classList.remove('rolling');
            row.classList.add('done');
            i++;
            // GIF 起播失败会立刻回调：补足最短展示时间，别让四家摇骰一闪就跳过去
            var wait = Math.max(0, 900 - (Date.now() - rowStart));
            later(next, 120 + wait);
        });
    }

    next();
}

/** 每一局只播一次的动画：定庄（一桌一次）、摇骰开门（每局）、摇骰定混（每局） */
var dealerDiceShown = null;
/** 开门第一把（庄家摇）播过没有 */
var dealDiceShown = null;
/** 开门第二把（数到的那家摇）播过没有 */
var dealDice2Shown = null;
var hunDiceShown = null;

function handKeyOf(view) {
    return (view.roomId || '') + '#' + (view.handNo == null ? 0 : view.handNo)
        + '#' + (view.tableNo || 1);
}

/** 四家摇骰定庄：只在开桌（定庄）那局播 */
function playDealerDiceOverlay(view) {
    var rolls = view.diceRolls || [];
    if (!rolls.length) {
        // 没有骰子数据可播就别占着 busy，不然后续骰子动画、收层全被卡死
        diceBusy = false;
        diceBusyAt = 0;
        return;
    }
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '四家摇骰定庄';
    hideDealerSay();
    $('dealerNote').innerHTML = '依次摇骰中…';
    $('diceRows').innerHTML = '';
    $('hunNote').innerHTML = '';
    $('hunDiceBox').innerHTML = '';
    $('hunDiceBlock').classList.add('hidden');

    playDealerDice(view, rolls, function () {
        // 四家都摇完、庄家也标出来了，再停一会儿让人看清结果，别马上切走
        later(hideDice, 1800);
    });
}

/** 庄家摇骰定混：每局抓完牌后播，骰子点数决定从牌尾往回数第几墩 */
function playHunDiceOverlay(view) {
    var h = view.hunDice || {a: 1, b: 1, total: 2};
    if (!h.total) {
        // 同定庄：没数据就放开 busy
        diceBusy = false;
        diceBusyAt = 0;
        return;
    }
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '庄家摇骰定混';
    hideDealerSay();
    $('diceRows').innerHTML = '';
    var dealer = playerBySeat(view, view.dealerSeat) || {};
    $('dealerNote').innerHTML = '由庄家 <b>' + escapeHtml(dealer.name || '庄家')
        + '</b> 摇骰，每局都重新摇，混牌位置每局都不一样';
    $('hunDiceBlock').classList.remove('hidden');
    $('hunDiceBox').innerHTML = '';
    $('hunNote').innerHTML = '摇骰中…';

    // 摇骰 GIF：点数由服务端随机数决定，播哪段就对应哪一点；播完冻在当前帧
    playDiceFx($('hunDiceBox'), h.a, h.b, function () {
        // 只报翻开的这张牌；混牌是哪张留给玩家自己数，别直接写出来
        // 翻到花牌时后端会重摇（花牌不能定混），这里把这件事说出来
        var rerolls = h.rerolls | 0;
        $('hunNote').innerHTML = (rerolls > 0
                ? '<span class="hun-reroll">翻到花牌，花牌不能定混，重新摇骰 ' + rerolls + ' 次</span><br>'
                : '')
            + '骰子 ' + h.a + ' + ' + h.b + ' = <b>' + h.total
            + '</b>，从牌尾往回数第 <b>' + h.total + '</b> 墩，翻开「<b>'
            + escapeHtml(view.hunIndicator || '无') + '</b>」';
        later(hideDice, 1600);
    });
}

/** 摇骰开门的一行：庄家 / 开门家 各一行，先转后定点数 */
function dealDiceRowHTML(name) {
    return '<div class="dice-row">'
        + '<span class="dice-who">' + escapeHtml(name) + '</span>'
        + '<span class="dice-pair-mini"></span>'
        + '<span class="dice-total">—</span>'
        + '</div>';
}

/**
 * 摇骰开门的顺口溜：老辈人按「两把骰子加起来多少点」押韵记牌尾怎么抓，
 * 庄家念一句，四家就知道留几叠作牌尾、这几叠要抓几把。
 * <p>
 * 两家各投两颗：一家最少 1+1=2、最多 6+6=12，两把合计只会在 **4~24** 之间，就按这个合计查：
 * 4~8 没口诀只能数；9~17 一档一句；18 起念「过几」——一段墙 18 叠留作牌尾，
 * 牌头越过整段还要再数一叠，所以**合计减 17** 就是过几（十八过一 … 二十四过七）。
 * 同一个合计不管哪两颗骰子凑的，念的都是同一句：7+6、8+5、9+4 只要合 13，一律「十三，两把抓干」。
 * <p>
 * 例外是第一把摇出 **5 或 9**：这两个点数从庄家自己数起正好转回自家门口，庄家连投，
 * 自家门前是 18 叠（别家 17 叠），多一叠，老口诀整体走样，得用连投那一套说法。
 */
var DEAL_RHYMES = {
    9: {text: '九，家家有', plain: '留 9 叠作牌尾，四家门前都有份'},
    10: {text: '十，三把不干', plain: '留 10 叠作牌尾，分三把抓完还剩一叠'},
    11: {text: '十一，三把干', plain: '留 11 叠作牌尾，分三把抓完'},
    12: {text: '十二，抓把剩三', plain: '留 12 叠作牌尾，抓一把还剩 3 叠'},
    13: {text: '十三，两把抓干', plain: '留 13 叠作牌尾，分两把抓完'},
    14: {text: '十四，抓把剩一', plain: '留 14 叠作牌尾，抓一把还剩 1 叠'},
    15: {text: '十五，抱着一头哭', plain: '留 15 叠作牌尾，最后那叠得抱着一头补'},
    16: {text: '十六，两家一凑', plain: '留 16 叠作牌尾，一家最后一叠配另一家第一叠凑着抓'},
    17: {text: '十七，从头开始抓', plain: '留 17 叠作牌尾，数到头再从牌头接着抓'}
};

/**
 * 庄家连投（第一把 5 或 9）：自家门前是 18 叠，比别家多一叠。
 * 同样的叠数落在庄家这里要**往下一档**念——17 起换成「两家一凑 / 从头开始抓 / 过几」，
 * 9~16 也各降一档（比如 17 叠在别家念「从头开始抓」，在庄家只够「两家一凑」）。
 */
var DEAL_RHYMES_AGAIN = {
    9: {text: '九，家家有，留一手', plain: '庄家自家 18 叠，留 9 叠，四家各抓一把还多留一手'},
    10: {text: '十，家家有', plain: '庄家自家 18 叠，留 10 叠，剩下 8 叠四家各抓一把正好抓完'},
    11: {text: '十一，三把不干', plain: '庄家自家 18 叠，留 11 叠，剩下 7 叠三把抓完还剩一叠'},
    12: {text: '十二，三把干', plain: '庄家自家 18 叠，留 12 叠，剩下 6 叠三把抓完'},
    13: {text: '十三，抓把剩三', plain: '庄家自家 18 叠，留 13 叠，剩下 5 叠抓一把还剩 3 叠'},
    14: {text: '十四，两把抓干', plain: '庄家自家 18 叠，留 14 叠，剩下 4 叠两把抓完'},
    15: {text: '十五，抓把剩一', plain: '庄家自家 18 叠，留 15 叠，剩下 3 叠抓一把还剩 1 叠'},
    16: {text: '十六，两把干', plain: '庄家自家 18 叠，留 16 叠，剩下两叠两把抓干'}
};

/**
 * 庄家该念哪句：两把合计 13 就念「十三，两把抓干」，4 + 8 和 7 + 5 一样。
 * 第一把是 5 或 9（庄家连投）时走连投那一套：自家 18 叠，比别家多一叠，
 * 17 念「两家一凑」、18 念「从头开始抓」，19 起「过几」= 合计 - 18（十九过一 … 二十四过六）；
 * 9~16 查连投表，表里没有的档位再落回普通口诀。
 * 合计 4~8 返回 null——这几档本来就没口诀，只能数。
 */
function dealRhymeOf(d) {
    var s = d.sum;
    if (s < 9 || s > 24) {
        return null;
    }
    if (d.total === 5 || d.total === 9) {
        if (s === 17) {
            return {
                text: '十七，两家一凑',
                plain: '庄家自家 18 叠，留 17 叠，剩下一叠跟下家第一叠凑一把抓'
            };
        }
        if (s === 18) {
            return {
                text: '十八，从头开始抓',
                plain: '庄家自家 18 叠正好数满一段，牌头从自家第一叠接着抓'
            };
        }
        if (s >= 19) {
            // 庄家这段是 18 叠，比别家多一叠，所以过几 = 合计 - 18：十九过一 … 二十四过六
            var overDealer = cnNum(s - 18);
            return {
                text: cnNum(s) + '，过' + overDealer,
                plain: '庄家自家 18 叠，留 ' + s + ' 叠作牌尾，数满一段 18 叠再过' + overDealer
                    + '叠，牌头从第 ' + (s + 1) + ' 叠起'
            };
        }
        var again = DEAL_RHYMES_AGAIN[s];
        if (again) {
            return again;
        }
    }
    if (s >= 18) {
        // 一段墙 18 叠留作牌尾，牌头越过整段还要再数一叠，所以过几 = 合计 - 17：
        // 十八过一、二十过三、二十四过七。十八这一档不单列「正好一段」，跟后面几档一个口径
        var over = cnNum(s - 17);
        return {
            text: cnNum(s) + '，过' + over,
            plain: '留 ' + s + ' 叠作牌尾，数满一段 18 叠再过' + over + '叠，牌头从第 ' + (s + 1) + ' 叠起'
        };
    }
    return DEAL_RHYMES[s] || null;
}

/**
 * 庄家念口诀的说话框：投完骰直接在牌桌上冒出来（不在骰子面板里），
 * 箭头冲着庄家那一侧，说满 3 秒自己收，收完那边正好开始抓牌。
 */
var dealerSayTimers = [];

/** 换别的骰子动画（定庄 / 定混）时把说话框收掉，别串场 */
function hideDealerSay() {
    for (var i = 0; i < dealerSayTimers.length; i++) {
        clearTimeout(dealerSayTimers[i]);
    }
    dealerSayTimers = [];
    var box = $('dealerSay');
    if (!box) {
        return;
    }
    box.classList.add('hidden');
    box.classList.remove('below', 'out');
    box.innerHTML = '';
}

var CN_DIGITS = ['零', '一', '二', '三', '四', '五', '六', '七', '八', '九'];

/** 点数念成中文：2 → 二、12 → 十二、24 → 二十四（两家各两颗骰子，两把合计 4~24） */
function cnNum(n) {
    if (n < 10) {
        return CN_DIGITS[n];
    }
    if (n === 10) {
        return '十';
    }
    if (n < 20) {
        return '十' + CN_DIGITS[n - 10];
    }
    if (n === 20) {
        return '二十';
    }
    return '二十' + CN_DIGITS[n - 20];
}

/**
 * 两把得数连起来念：6 点 + 5 点 → 六五，接在口诀前面。
 * 有一把是两位数时连写会粘成另一个数（10 + 7 念成「十七十七」），中间垫个顿号断开。
 */
function spokenDeal(d, r) {
    var a = cnNum(d.total);
    var b = cnNum(d.total2);
    var head = (d.total >= 10 || d.total2 >= 10) ? a + '、' + b + '，' : a + b;
    return head + (r ? r.text : cnNum(d.sum) + '，数数吧');
}

/**
 * 顺口溜整句：两把得数 + 合计 + 口诀——「六五十一，三把干」，不是干巴巴一句「十一，三把干」；
 * 4~8 没口诀就念「二六八，数数吧」。这时骰子层已经收了，话是在牌桌上说的。
 *
 * <p>气泡弹出来的时候顺带念出声（见 audio.js 的 {@code sayDealRhyme}），
 * 牌桌上这句话就不再只有眼睛看得见。
 *
 * @param view   牌桌视图
 * @param d      两把骰子的点数与合计
 * @param dealer 庄家玩家对象，取名字和「是不是电脑」两样
 */
function speakDealRhyme(view, d, dealer) {
    var r = dealRhymeOf(d);
    var dealerName = (dealer && dealer.name) || '庄家';
    var say = spokenDeal(d, r);
    var plain = r ? r.plain
        : '这两把合计 ' + d.sum + '，没有对应的口诀，只能数：' + d.sum
        + ' 叠留作牌尾，牌头从第 ' + (d.sum + 1) + ' 叠起';
    showDealerSay(view, '<em>庄家 ' + escapeHtml(dealerName) + ' 念</em>'
        + '<b>「' + escapeHtml(say) + '」</b>'
        + '<span>' + escapeHtml(plain) + '</span>', 3000);
    // 电脑坐庄用他自己那副嗓子，真人坐庄就用玩家音色。
    // 两把点数另外给一份：整句录音只有合计那半句，「六五」得一个一个念
    sayDealRhyme(say, dealer && dealer.ai ? dealerName : '',
        [cnNum(d.total), cnNum(d.total2)]);
}

/** 弹出说话框，ms 毫秒后自己收（先淡出再清） */
function showDealerSay(view, html, ms) {
    var box = $('dealerSay');
    if (!box) {
        return;
    }
    hideDealerSay();
    box.innerHTML = html + '<i class="dealer-say-tail"></i>';
    box.classList.remove('hidden', 'below', 'out');
    placeDealerSay(view);
    dealerSayTimers.push(setTimeout(function () {
        box.classList.add('out');
    }, Math.max(0, ms - 300)));
    dealerSayTimers.push(setTimeout(hideDealerSay, ms));
}

/**
 * 说话框贴着庄家那一侧：庄家在上半屏就往下说，在下半屏就往上说，
 * 横向夹在屏幕里，尾巴对准庄家的手牌——一眼看出这句话是谁说的。
 */
function placeDealerSay(view) {
    var box = $('dealerSay');
    var meSeat = typeof view.mySeat === 'number' ? view.mySeat : 0;
    var seat = typeof view.dealerSeat === 'number' ? view.dealerSeat : meSeat;
    var sel = (typeof PLAYER_ANCHORS !== 'undefined'
        ? PLAYER_ANCHORS[((seat - meSeat) % 4 + 4) % 4] : '') || '#myHand';
    var anchor = document.querySelector(sel);
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var w = Math.max(240, Math.min(340, vw - 32));
    box.style.width = w + 'px';
    var h = box.offsetHeight || 96;
    var cx = vw / 2;
    var top = vh - h - 24;
    var below = false;
    if (anchor) {
        var a = anchor.getBoundingClientRect();
        if (a.width > 0) {
            cx = a.left + a.width / 2;
            below = (a.top + a.height / 2) < vh * 0.55;
            top = below ? a.bottom + 16 : a.top - h - 16;
        }
    }
    top = Math.min(Math.max(10, top), vh - h - 12);
    var left = Math.min(Math.max(10, cx - w / 2), vw - w - 10);
    // 别糊在自己手牌上：压到了就再往上挪一层
    var hand = document.querySelector('#myHand');
    if (hand) {
        var hr = hand.getBoundingClientRect();
        if (hr.height > 0 && top + h > hr.top && top < hr.bottom && left < hr.right && left + w > hr.left) {
            top = Math.max(10, hr.top - h - 12);
        }
    }
    box.style.left = left + 'px';
    box.style.top = top + 'px';
    box.classList.toggle('below', below);
    var tail = box.querySelector('.dealer-say-tail');
    if (tail) {
        tail.style.left = Math.min(Math.max(14, cx - left - 7), w - 30) + 'px';
    }
}

/**
 * 摇骰开门：**每局**抓牌前都摇一次（定庄才是一桌只摇一次）。
 * 而且是**两个人各摇一把**：庄家先摇两颗 → 从自己数到第 N 家 → 那家再摇两颗
 * → 两把合计就是从开门家门前数过去的叠数（留作牌尾）。
 * <p>
 * 两把骰子服务端是一把一把放出来的（dealDice / dealDice2），这里也一把一把地播：
 * 第一把播完只停在「数到第 N 家，等它摇」，等那一把真摇出来了才念口诀、开始抓牌。
 */
function playDealDiceOverlay(view) {
    var d1 = view.dealDice || {};
    var d2 = view.dealDice2 || {};
    var dealer = playerBySeat(view, view.dealerSeat) || {name: '庄家'};
    var opener = playerBySeat(view, d1.seat2) || {name: '?'};
    var ordinal = ((d1.seat2 - view.dealerSeat) % 4 + 4) % 4 + 1;

    function roll(row, a, b, done) {
        var pair = row.querySelector('.dice-pair-mini');
        var totalEl = row.querySelector('.dice-total');
        row.classList.add('rolling');
        totalEl.textContent = '摇…';
        playDiceFx(pair, a, b, function () {
            totalEl.innerHTML = '<b>' + (a + b) + '</b> 点';
            row.classList.remove('rolling');
            row.classList.add('done');
            done();
        });
    }

    // 骰子层、两行骰子（庄家 / 数到的那家）：第一把就摆好，第二把复用同两行
    function prepare() {
        clearDiceTimers();
        show($('diceLayer'));
        $('diceTitle').textContent = '摇骰开门';
        $('hunNote').innerHTML = '';
        $('hunDiceBox').innerHTML = '';
        $('hunDiceBlock').classList.add('hidden');
        hideDealerSay();
        var box = $('diceRows');
        if (box.children.length !== 2) {
            box.innerHTML = dealDiceRowHTML(dealer.name) + dealDiceRowHTML(opener.name);
        }
        return box.children;
    }

    // ① 庄家这把：摇完只停在「数到第 N 家」，不急着开牌
    if (d1.total > 0 && dealDiceShown !== handKeyOf(view)) {
        dealDiceShown = handKeyOf(view);
        diceBusy = true;
        diceBusyAt = Date.now();
        var rows = prepare();
        $('dealerNote').innerHTML = '每局都重摇，两把骰子两个人摇：庄家先摇两颗，数到谁家就由谁家再摇';
        roll(rows[0], d1.a, d1.b, function () {
            $('dealerNote').innerHTML = '庄家 <b>' + escapeHtml(dealer.name) + '</b> 摇 <b>'
                + d1.a + ' + ' + d1.b + ' = ' + d1.total + '</b>，从自己数到第 <b>' + ordinal + '</b> 家 → <b>'
                + escapeHtml(opener.name) + '</b>' + (opener.ai ? '（电脑）' : '') + ' 摇这一把';
            // 第二把还没摇：层先留着，等它出来再往下走
            diceBusy = false;
        });
        return;
    }

    // ② 数到的那家这把：摇完两把齐全，念口诀、开抓
    if (d2.total2 > 0 && dealDice2Shown !== handKeyOf(view)) {
        dealDice2Shown = handKeyOf(view);
        diceBusy = true;
        diceBusyAt = Date.now();
        var rows2 = prepare();
        // 第一把已经摇过了：冻住的 GIF 还在 row 0 里，不再换回静态骰面、也不再抖一次
        rows2[0].classList.remove('rolling');
        rows2[0].classList.add('done');
        rows2[0].querySelector('.dice-total').innerHTML = '<b>' + d1.total + '</b> 点';
        $('dealerNote').innerHTML = '庄家 <b>' + escapeHtml(dealer.name) + '</b> 摇 <b>' + d1.a + ' + ' + d1.b
            + ' = ' + d1.total + '</b>，数到 <b>' + escapeHtml(opener.name) + '</b>，由它再摇这两颗';
        roll(rows2[1], d2.a2, d2.b2, function () {
            // 两把骰子都出来了：骰子层马上收，口诀改成牌桌上庄家的说话框，
            // 说满 3 秒再开抓（服务端首抓延迟跟这个对齐）
            S.dealCountUntil = Date.now() + 3600;
            hideDice();
            speakDealRhyme(view, {
                a: d1.a, b: d1.b, total: d1.total, seat2: d1.seat2,
                a2: d2.a2, b2: d2.b2, total2: d2.total2, sum: d2.sum
            }, dealer);
        });
    }
}

/** 「请投骰子」提示层有没有开着 */
var rollPromptShown = false;
/** 提示层是哪一局开的：同一局只开一次，不来回刷 */
var rollPromptKey = null;
/**
 * 「摇骰子」这一下点的是什么：
 * DEAL = 开局投骰（骰子定开门，走 /roll 接口）；HUN = 抓完牌摇骰定混（走普通动作接口）。
 */
var rollMode = 'DEAL';

/**
 * 轮到真人投骰：骰子先不滚，出个提示 + 「投骰子」按钮，点了才摇。
 * 电脑坐庄的局服务端会把 awaitRoll 置成 false，这里根本不会被调用。
 */
function showRollPrompt(view) {
    var deal = view.rollKind === 'DEALER';
    // 开门第二把（庄家数到的那家摇）：轮到的通常是玩家，摇的人是 view.rollSeat
    var pick = view.rollKind === 'OPEN2';
    var who = playerBySeat(view, view.rollSeat) || {name: '庄家'};
    var dealer = playerBySeat(view, view.dealerSeat) || {name: '庄家'};
    var d1 = view.dealDice || {};
    // 一局里可能要点两三次（定庄、庄家摇、数到的那家摇），提示层的去重标记得带上点的是哪一下，
    // 只按局号记的话后面几次会被当成「已经弹过了」直接吞掉
    var promptKey = handKeyOf(view) + '|' + (view.rollKind || '');
    // 提示层一出现，说明服务端正在等人摇骰，这时候不该有骰子动画占着 busy。
    // 上一个动画若被这个提示层的 clearDiceTimers 打断，回调连同兜底计时一起没了，
    // busy 会一直为 true，后面摇完也不出动画、层也收不掉（请投骰子/定混弹窗卡住就是这么来的）。
    diceBusy = false;
    diceBusyAt = 0;
    if (rollPromptShown && rollPromptKey === promptKey) {
        return;
    }
    rollPromptShown = true;
    rollPromptKey = promptKey;
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = deal ? '请投骰子 · 定庄'
        : pick ? '请投骰子 · 数到你了' : '请投骰子 · 开门';
    $('diceRows').innerHTML = '';
    hideDealerSay();
    $('hunDiceBlock').classList.add('hidden');
    $('hunNote').innerHTML = '';
    var lead;
    if (deal) {
        lead = '四家各摇两颗骰子比点数定庄，你也要摇自己那一颗。';
    } else if (pick) {
        // 庄家那把已经摇过：把点数亮在边上，让玩家知道是自己被数中了
        lead = '庄家 <b>' + escapeHtml(dealer.name) + '</b> 摇 <b>'
            + (d1.a || '?') + ' + ' + (d1.b || '?') + ' = ' + (d1.total || '?')
            + '</b>，从自己数到你，这一把由你摇两颗；两把合起来才定牌尾留几叠。';
        var rows = $('diceRows');
        rows.innerHTML = dealDiceRowHTML(dealer.name);
        var row0 = rows.children[0];
        row0.classList.add('done');
        row0.querySelector('.dice-total').innerHTML = '<b>' + d1.total + '</b> 点';
    } else if (view.rollSeat === view.mySeat) {
        lead = '抓牌前先摇骰开门：庄家是你，先摇两颗，数到哪家就由那家再摇两颗。';
    } else {
        lead = '抓牌前每局都要摇一次：庄家 <b>' + escapeHtml(who.name)
            + '</b> 摇两颗骰子，数到哪家就由那家再摇，定从谁家的墙、第几叠开始抓。';
    }
    // 谁摇谁点：定庄是四家各摇（谁点都推进），开门两把只给「该摇的那一家」按钮，
    // 其余三家只出提示——省得三个人都看见按钮、点了没反应
    var mine = deal || view.rollSeat === view.mySeat;
    var btn = $('btnRollDice');
    hide($('btnCloseDice'));
    if (mine) {
        $('dealerNote').innerHTML = lead
            + '点一下掷出去；不投也没事，' + (view.rollWaitSeconds || 9) + ' 秒后自动帮你摇。';
        show(btn);
        btn.disabled = false;
        btn.textContent = '投骰子';
        rollMode = 'DEAL';
    } else {
        $('dealerNote').innerHTML = lead + '等 <b>' + escapeHtml(who.name)
            + '</b> 摇完就好，不用你动手。';
        hide(btn);
    }
}

/** 「请摇骰定混」提示层有没有开着 */
var hunRollPromptShown = false;
/** 提示层是哪一局开的：同一局只开一次 */
var hunRollPromptKey = null;

/**
 * 抓完牌轮到真人庄家摇骰定混：先弹提示 + 「摇骰子」按钮，点了才摇。
 * 原来是只在操作栏里放个小按钮，人一没留意，超时（15 秒）骰子自己就滚了，看着像「自己直接摇」。
 * 电脑坐庄的局不进这里（服务端自己摇）。
 */
function showHunRollPrompt(view) {
    // 同「请投骰子」：等人摇骰时不应有动画占着 busy，把上一段被中断留下的 busy 放掉
    diceBusy = false;
    diceBusyAt = 0;
    // 同一局只开一次层，但按钮状态每轮都刷一下（上一下没点动也能再点）
    if (hunRollPromptShown && hunRollPromptKey === handKeyOf(view)) {
        var again = $('btnRollDice');
        if (again && again.disabled) {
            again.disabled = false;
            again.textContent = '摇骰子';
        }
        return;
    }
    hunRollPromptShown = true;
    hunRollPromptKey = handKeyOf(view);
    clearDiceTimers();
    show($('diceLayer'));
    $('diceTitle').textContent = '请摇骰子 · 定混';
    $('diceRows').innerHTML = '';
    hideDealerSay();
    $('hunDiceBlock').classList.add('hidden');
    $('hunNote').innerHTML = '';
    $('dealerNote').innerHTML = '牌抓完了，庄家摇两颗骰子翻混牌——从牌尾往回数，每局位置都不一样。'
        + '点一下掷出去；不投也没事，' + (view.remainingSeconds || 15) + ' 秒后自动帮你摇。';
    hide($('btnCloseDice'));
    var btn = $('btnRollDice');
    show(btn);
    btn.disabled = false;
    btn.textContent = '摇骰子';
    rollMode = 'HUN';
}

/** 点了「投骰子」/「摇骰子」：告诉服务端可以摇骰子了，骰子动画随之滚起来 */
function rollDiceNow() {
    var btn = $('btnRollDice');
    if (!btn || btn.disabled) {
        return;
    }
    if (rollMode === 'HUN') {
        // 摇骰定混就是个普通动作，跟出牌走同一个接口；摇完服务端直接进庄家出牌回合
        btn.disabled = true;
        btn.textContent = '摇骰子中…';
        act('ROLL_HUN');
        // 万一没点上（服务端已经摇过了），三秒后把按钮还回去
        setTimeout(function () {
            var b = $('btnRollDice');
            if (b && b.disabled && S.view && S.view.phase === 'ROLL_HUN') {
                b.disabled = false;
                b.textContent = '摇骰子';
            }
        }, 3000);
        return;
    }
    if (!S.roomId || !S.token) {
        return;
    }
    btn.disabled = true;
    btn.textContent = '摇骰子中…';
    api('/api/rooms/' + S.roomId + '/roll', {body: {token: S.token}})
        .then(function (view) {
            if (view && view.phase) {
                render(view);
            }
        })
        .catch(function (err) {
            btn.disabled = false;
            btn.textContent = '投骰子';
            toast(err && err.message ? err.message : '投骰失败');
        });
}

/** 定庄（一桌一次）、摇骰开门（每局）、摇骰定混（每局）三个动画各播一次，前一个播完再播下一个 */
function syncDice(view) {
    // 轮到自己投骰：只出提示和按钮，点了才滚骰子（电脑摇骰时 awaitRoll 是 false，直接往下走）
    if (view.awaitRoll) {
        showRollPrompt(view);
        return;
    }
    if (rollPromptShown) {
        // 投完骰子就往下走，不用再点「开始打牌」：不是玩家投骰的场合更没有这个按钮。
        rollPromptShown = false;
        hide($('btnRollDice'));
    }
    // 抓完牌等庄家摇骰定混：真人庄家先弹「请摇骰子」，点了才摇；闲家就等着
    if (view.phase === 'ROLL_HUN') {
        if (view.currentSeat === view.mySeat) {
            showHunRollPrompt(view);
        } else if (hunRollPromptShown) {
            hunRollPromptShown = false;
            hide($('btnRollDice'));
        }
        return;
    }
    if (hunRollPromptShown) {
        // 摇完了（或这局没轮到摇混）：把提示层收掉，往下播翻混动画
        hunRollPromptShown = false;
        hide($('btnRollDice'));
    }
    if (diceBusy) {
        // 兜底：动画回调万一没回来（比如视频卡住、被别的层清掉计时器），15 秒后自己放开，
        // 免得 busy 永远为 true，提示层点了没反应、骰子层也收不掉
        if (!diceBusyAt || Date.now() - diceBusyAt < 15000) {
            return;
        }
        diceBusy = false;
        diceBusyAt = 0;
        hideDice();
    }
    var key = handKeyOf(view);
    if (view.diceDecide && dealerDiceShown !== key) {
        dealerDiceShown = key;
        diceBusy = true;
        diceBusyAt = Date.now();
        playDealerDiceOverlay(view);
        return;
    }
    // 摇骰开门是两把：第一把出来先播庄家这把，第二把出来再播数到的那家那把
    if (view.dealDice && view.dealDice.total > 0
        && (dealDiceShown !== key
            || (view.dealDice2 && view.dealDice2.total2 > 0 && dealDice2Shown !== key))) {
        playDealDiceOverlay(view);
        return;
    }
    if (view.hunEnabled && view.hunCode >= 0 && hunDiceShown !== key) {
        hunDiceShown = key;
        diceBusy = true;
        diceBusyAt = Date.now();
        playHunDiceOverlay(view);
    }
    // 提示层和骰子动画都已经过去（牌局进到出牌/响应），层还开着就是遗留的，收掉
    if (!diceBusy && view.phase !== 'DEAL' && view.phase !== 'ROLL_HUN'
        && !$('diceLayer').classList.contains('hidden')) {
        hideDice();
    }
}
