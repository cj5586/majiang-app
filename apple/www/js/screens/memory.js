/* 青岛麻将 · 记忆牌挑战：纯逻辑 + 界面 */
'use strict';

var MEM_PAIRS = 12;
var MEM_COLS = 8;
var MEM_ROWS = 3;
var MEM_TILE_RATIO = 1.42;
var MEM_MAX_KIND = 33;
var MEM_MATCH_HOLD = 340;
var MEM_FADE_MS = 280;
var MEM_MISMATCH_HOLD = 860;
var MEM_MISMATCH_BACK = 300;
var MEM = {
    pairs: MEM_PAIRS,
    cols: MEM_COLS,
    rows: MEM_ROWS,
    cards: [],
    left: 0,
    flips: 0,
    firstId: null,
    busy: false,
    running: false,
    finished: false,
    roundId: 0,
    cardW: 0,
    cardH: 0,
    gap: 5
};

/* ============================ 纯逻辑 ============================ */
function memShuffleList(list, random) {
    for (var index = list.length - 1; index > 0; index--) {
        var swapIndex = Math.floor(random() * (index + 1));
        var temp = list[index];
        list[index] = list[swapIndex];
        list[swapIndex] = temp;
    }
    return list;
}

function memDeal(pairs, rng) {
    var random = rng || Math.random;
    var total = Math.max(1, Math.floor(Number(pairs) || MEM_PAIRS));
    if (total > MEM_MAX_KIND + 1) {
        total = MEM_MAX_KIND + 1;
    }
    var pool = [];
    for (var code = 0; code <= MEM_MAX_KIND; code++) {
        pool.push(code);
    }
    memShuffleList(pool, random);
    var cards = [];
    var nextId = 1;
    for (var pairIndex = 0; pairIndex < total; pairIndex++) {
        var face = pool[pairIndex];
        cards.push({id: nextId++, code: face, matched: false});
        cards.push({id: nextId++, code: face, matched: false});
    }
    memShuffleList(cards, random);
    return cards;
}

function memSameFace(cardA, cardB) {
    return !!(cardA && cardB && cardA.id !== cardB.id && cardA.code === cardB.code);
}

function memResolveFlip(firstCard, secondCard) {
    if (!firstCard) {
        return {action: 'open', firstId: secondCard ? secondCard.id : null, secondId: null};
    }
    if (!secondCard || secondCard.id === firstCard.id) {
        return {action: 'ignore', firstId: firstCard.id, secondId: null};
    }
    if (memSameFace(firstCard, secondCard)) {
        return {action: 'match', firstId: firstCard.id, secondId: secondCard.id};
    }
    return {action: 'mismatch', firstId: firstCard.id, secondId: secondCard.id};
}

function memRemainingPairs(cards) {
    var unmatched = 0;
    for (var index = 0; index < cards.length; index++) {
        if (cards[index] && !cards[index].matched) {
            unmatched++;
        }
    }
    return Math.ceil(unmatched / 2);
}

function memFindCard(cards, cardId) {
    for (var index = 0; index < cards.length; index++) {
        if (cards[index] && cards[index].id === cardId) {
            return cards[index];
        }
    }
    return null;
}

/* ============================ 界面 ============================ */
function setMemTip(text) {
    var el = $('memTip');
    if (el) {
        el.textContent = text || '';
    }
}

function memCardNode(cardId) {
    var board = $('memBoard');
    if (!board) {
        return null;
    }
    return board.querySelector('.mem-card[data-id="' + cardId + '"]');
}

function memCardHtml(card) {
    return '<button class="mem-card" data-id="' + card.id + '" type="button" aria-label="未翻开的牌">'
        + '<div class="mem-inner">'
        + '<div class="mem-side mem-back tile face-down"></div>'
        + '<div class="mem-side mem-front tile">' + faceHTML(card.code) + '</div>'
        + '</div></button>';
}

function memApplyLayout(force) {
    var wrap = $('memBoardWrap');
    var board = $('memBoard');
    if (!wrap || !board) {
        return;
    }
    var availW = wrap.clientWidth - 16;
    var availH = wrap.clientHeight - 12;
    if (availW <= 0 || availH <= 0) {
        return;
    }
    var gap = 5;
    var widthLimit = (availW - gap * (MEM_COLS - 1)) / MEM_COLS;
    var heightLimit = ((availH - gap * (MEM_ROWS - 1)) / MEM_ROWS) / MEM_TILE_RATIO;
    var cardW = Math.floor(Math.min(widthLimit, heightLimit));
    if (cardW < 16) {
        cardW = 16;
    }
    var cardH = Math.floor(cardW * MEM_TILE_RATIO);
    if (!force && cardW === MEM.cardW && cardH === MEM.cardH && gap === MEM.gap) {
        return;
    }
    MEM.cardW = cardW;
    MEM.cardH = cardH;
    MEM.gap = gap;
    board.style.setProperty('--mem-w', cardW + 'px');
    board.style.setProperty('--mem-h', cardH + 'px');
    board.style.setProperty('--mem-gap', gap + 'px');
    board.style.gridTemplateColumns = 'repeat(' + MEM_COLS + ', ' + cardW + 'px)';
    board.style.gridTemplateRows = 'repeat(' + MEM_ROWS + ', ' + cardH + 'px)';
}

function memRenderBoard() {
    var board = $('memBoard');
    if (!board) {
        return;
    }
    var html = '';
    for (var index = 0; index < MEM.cards.length; index++) {
        html += memCardHtml(MEM.cards[index]);
    }
    board.innerHTML = html;
    memApplyLayout(true);
}

function renderMemHud() {
    var leftEl = $('memLeft');
    var flipsEl = $('memFlips');
    if (leftEl) {
        leftEl.textContent = String(Math.max(0, MEM.left));
    }
    if (flipsEl) {
        flipsEl.textContent = String(MEM.flips);
    }
    var restartBtn = $('btnMemRestart');
    if (restartBtn) {
        restartBtn.disabled = !MEM.running || MEM.finished;
    }
}

function memOnBoardClick(event) {
    if (!MEM.running || MEM.finished || MEM.busy) {
        return;
    }
    var board = $('memBoard');
    var node = event.target;
    while (node && node !== board && !(node.classList && node.classList.contains('mem-card'))) {
        node = node.parentNode;
    }
    if (!node || node === board || !node.classList.contains('mem-card')) {
        return;
    }
    if (node.classList.contains('open') || node.classList.contains('matched')) {
        return;
    }
    var cardId = parseInt(node.getAttribute('data-id'), 10);
    if (isNaN(cardId)) {
        return;
    }
    var card = memFindCard(MEM.cards, cardId);
    if (!card || card.matched) {
        return;
    }
    if (MEM.firstId === null) {
        MEM.firstId = cardId;
        MEM.flips += 1;
        node.classList.add('open');
        node.setAttribute('aria-label', tileName(card.code));
        setMemTip('记住这张，再翻一张看看能不能配上');
        renderMemHud();
        return;
    }
    var firstCard = memFindCard(MEM.cards, MEM.firstId);
    if (!firstCard) {
        MEM.firstId = cardId;
        node.classList.add('open');
        return;
    }
    var result = memResolveFlip(firstCard, card);
    if (result.action !== 'match' && result.action !== 'mismatch') {
        return;
    }
    MEM.busy = true;
    MEM.flips += 1;
    node.classList.add('open');
    node.setAttribute('aria-label', tileName(card.code));
    renderMemHud();
    var firstNode = memCardNode(firstCard.id);
    var roundId = MEM.roundId;
    if (result.action === 'match') {
        card.matched = true;
        firstCard.matched = true;
        MEM.left -= 1;
        MEM.firstId = null;
        setMemTip('配对成功，消掉一对！');
        renderMemHud();
        setTimeout(function () {
            if (roundId !== MEM.roundId) {
                return;
            }
            node.classList.add('matched');
            node.setAttribute('aria-hidden', 'true');
            if (firstNode) {
                firstNode.classList.add('matched');
                firstNode.setAttribute('aria-hidden', 'true');
            }
        }, MEM_MATCH_HOLD);
        setTimeout(function () {
            if (roundId !== MEM.roundId) {
                return;
            }
            MEM.busy = false;
            renderMemHud();
            if (MEM.left <= 0) {
                finishMemoryGame();
                return;
            }
            setMemTip('继续翻牌吧');
        }, MEM_MATCH_HOLD + MEM_FADE_MS);
        return;
    }
    setMemTip('牌面不同，记住它们，马上翻回去');
    setTimeout(function () {
        if (roundId !== MEM.roundId) {
            return;
        }
        node.classList.remove('open');
        node.setAttribute('aria-label', '未翻开的牌');
        if (firstNode) {
            firstNode.classList.remove('open');
            firstNode.setAttribute('aria-label', '未翻开的牌');
        }
    }, MEM_MISMATCH_HOLD);
    setTimeout(function () {
        if (roundId !== MEM.roundId) {
            return;
        }
        MEM.firstId = null;
        MEM.busy = false;
        renderMemHud();
        if (MEM.running && !MEM.finished) {
            setMemTip('翻回去啦，再试一对');
        }
    }, MEM_MISMATCH_HOLD + MEM_MISMATCH_BACK);
}

/* ============================ 开局 / 结算 / 进出 ============================ */
function newMemoryGame() {
    if (!$('memory') || $('memory').classList.contains('hidden')) {
        return;
    }
    MEM.roundId += 1;
    MEM.cards = memDeal(MEM_PAIRS);
    MEM.left = memRemainingPairs(MEM.cards);
    MEM.flips = 0;
    MEM.firstId = null;
    MEM.busy = false;
    MEM.finished = false;
    MEM.running = true;
    MEM.cardW = 0;
    MEM.cardH = 0;
    hide($('memEnd'));
    memRenderBoard();
    renderMemHud();
    setMemTip('翻开两张牌，牌面相同就消除');
    var roundId = MEM.roundId;
    setTimeout(function () {
        if (roundId !== MEM.roundId || !MEM.running) {
            return;
        }
        if (!MEM.cardW) {
            memApplyLayout(true);
        }
    }, 60);
}

function finishMemoryGame() {
    if (MEM.finished) {
        return;
    }
    MEM.finished = true;
    MEM.running = false;
    MEM.busy = false;
    MEM.firstId = null;
    renderMemHud();
    var stats = $('memEndStats');
    if (stats) {
        stats.textContent = '翻牌 ' + MEM.flips + ' 次 · 消除 ' + MEM.pairs + ' 对';
    }
    var reward = $('memEndReward');
    if (reward) {
        reward.textContent = '记性不错，再来一局？';
    }
    show($('memEnd'));
}

function openMemoryGame() {
    showScreen('memory');
    newMemoryGame();
}

function closeMemoryGame() {
    MEM.roundId += 1;
    MEM.running = false;
    MEM.finished = false;
    MEM.busy = false;
    MEM.firstId = null;
    hide($('memEnd'));
    showScreen('home');
}

function memOnResize() {
    var screen = $('memory');
    if (!screen || screen.classList.contains('hidden')) {
        return;
    }
    memApplyLayout(true);
}

function initMemory() {
    var pickBtn = $('btnPickMemory');
    if (pickBtn) {
        pickBtn.addEventListener('click', function () {
            if (typeof closeLinkPicker === 'function') {
                closeLinkPicker();
            }
            openMemoryGame();
        });
    }
    var board = $('memBoard');
    if (board) {
        board.addEventListener('click', memOnBoardClick);
    }
    window.addEventListener('resize', memOnResize);
    var restartBtn = $('btnMemRestart');
    if (restartBtn) {
        restartBtn.addEventListener('click', function () {
            if (!MEM.running || MEM.finished) {
                return;
            }
            newMemoryGame();
        });
    }
    var backBtn = $('btnMemBack');
    if (backBtn) {
        backBtn.addEventListener('click', closeMemoryGame);
    }
    var againBtn = $('btnMemAgain');
    if (againBtn) {
        againBtn.addEventListener('click', function () {
            newMemoryGame();
        });
    }
    var homeBtn = $('btnMemHome');
    if (homeBtn) {
        homeBtn.addEventListener('click', closeMemoryGame);
    }
}