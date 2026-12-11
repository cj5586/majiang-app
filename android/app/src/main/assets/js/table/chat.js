/* 青岛麻将 · 牌桌聊天：快捷语 + 自定义输入，按 seq 增量轮询 */
'use strict';

var CHAT_QUICK_KEY = 'mj_chat_quick_v1';
var CHAT_DEFAULT_QUICK = ['快点啦', '稳住别浪', '手气不错', '这把要胡了', '再来一局'];

/* 聊天状态：消息列表、已收到的最大 seq、抽屉开没开、红点 */
var CHAT = {
    messages: [],
    seq: 0,
    open: false,
    lastPoll: 0,
    unread: 0,
    quick: [],
    /* 快捷语是否处于编辑态（编辑态点一下是删除，不是发送） */
    editing: false
};

/** 读快捷语；本机没存过就用默认那几条 */
function loadQuickPhrases() {
    var saved = null;
    try {
        saved = JSON.parse(localStorage.getItem(CHAT_QUICK_KEY) || 'null');
    } catch (e) {
        saved = null;
    }
    if (saved && saved.length) {
        CHAT.quick = saved.slice(0, 8);
    } else {
        CHAT.quick = CHAT_DEFAULT_QUICK.slice();
    }
}

/** 存快捷语 */
function saveQuickPhrases() {
    try {
        localStorage.setItem(CHAT_QUICK_KEY, JSON.stringify(CHAT.quick));
    } catch (e) {
        /* 隐私模式下存不上就只在本次有效 */
    }
}

/** 按当前状态重画快捷语那一排：平时点一下直接发，编辑态能删、能把输入框里的话存成快捷语 */
function renderQuickPhrases() {
    var box = $('chatQuick');
    if (!box) {
        return;
    }
    box.textContent = '';
    for (var index = 0; index < CHAT.quick.length; index++) {
        var chip = document.createElement('button');
        chip.type = 'button';
        chip.className = 'chat-chip' + (CHAT.editing ? ' del' : '');
        chip.textContent = (CHAT.editing ? '× ' : '') + CHAT.quick[index];
        chip.setAttribute('data-quick', String(index));
        box.appendChild(chip);
    }
    var tail = document.createElement('button');
    tail.type = 'button';
    tail.className = 'chat-chip add';
    if (CHAT.editing) {
        var addChip = document.createElement('button');
        addChip.type = 'button';
        addChip.className = 'chat-chip add';
        addChip.textContent = '＋存输入框';
        addChip.setAttribute('data-quick-add', '1');
        box.appendChild(addChip);
        tail.textContent = '完成';
        tail.setAttribute('data-quick-done', '1');
    } else {
        tail.textContent = '编辑';
        tail.setAttribute('data-quick-edit', '1');
    }
    box.appendChild(tail);
}

/** 把输入框里正在打的字存成快捷语（最多 12 字，最多 8 条） */
function addQuickPhrase() {
    var input = $('chatInput');
    var text = input ? input.value.trim() : '';
    if (!text) {
        toast('先在输入框里打字，再点「＋存快捷语」');
        return;
    }
    if (CHAT.quick.length >= 8) {
        toast('快捷语最多 8 条，删一条再加');
        return;
    }
    CHAT.quick.push(text.slice(0, 12));
    saveQuickPhrases();
    renderQuickPhrases();
    toast('已存为快捷语');
}

/** 编辑态删掉某条快捷语 */
function removeQuickPhrase(index) {
    if (!CHAT.quick[index]) {
        return;
    }
    CHAT.quick.splice(index, 1);
    saveQuickPhrases();
    renderQuickPhrases();
    toast('已删除快捷语');
}

/** 把一条消息画进列表；自己的靠右 */
function appendChatMessage(item, atEnd) {
    var list = $('chatList');
    if (!list) {
        return;
    }
    var empty = list.querySelector('.chat-empty');
    if (empty) {
        empty.remove();
    }
    var mine = S.view && item.seat === S.view.mySeat;
    var row = document.createElement('div');
    row.className = 'chat-msg' + (mine ? ' mine' : '');
    var who = document.createElement('b');
    who.textContent = item.name || ('座位 ' + (item.seat + 1));
    var body = document.createElement('span');
    body.textContent = item.text || '';
    row.appendChild(who);
    row.appendChild(body);
    list.appendChild(row);
    if (atEnd !== false) {
        list.scrollTop = list.scrollHeight;
    }
}

/** 全量重画（发送成功后服务端会把整份列表带回来） */
function renderChatMessages() {
    var list = $('chatList');
    if (!list) {
        return;
    }
    list.textContent = '';
    if (!CHAT.messages.length) {
        var tip = document.createElement('div');
        tip.className = 'chat-empty';
        tip.innerHTML = '这里可以和其他玩家聊天<br>点下面的快捷语，或者直接打字';
        list.appendChild(tip);
        return;
    }
    for (var index = 0; index < CHAT.messages.length; index++) {
        appendChatMessage(CHAT.messages[index], false);
    }
    list.scrollTop = list.scrollHeight;
}

/** 打开 / 关闭聊天抽屉 */
function toggleChat(force) {
    var drawer = $('chatDrawer');
    var mask = $('chatMask');
    if (!drawer || !mask) {
        return;
    }
    var open = force === undefined ? !CHAT.open : !!force;
    CHAT.open = open;
    drawer.classList.toggle('open', open);
    mask.classList.toggle('hidden', !open);
    if (open) {
        // 打开就把红点去掉，并立刻拉一次最新消息
        CHAT.unread = 0;
        updateChatDot();
        renderChatMessages();
        pollChat(true);
        var input = $('chatInput');
        if (input) {
            setTimeout(function () {
                input.focus();
            }, 120);
        }
    }
}

/** 顶栏按钮上的小红点（菜单收起时红点挂在「⋯」上，不然看不见有未读） */
function updateChatDot() {
    var on = CHAT.unread > 0;
    var dot = $('chatDot');
    if (dot) {
        dot.classList.toggle('hidden', !on);
    }
    var mini = $('menuDot');
    if (mini) {
        mini.classList.toggle('hidden', !on);
    }
}

/** 拉增量聊天：轮询里顺带调用，内部按 1.5 秒节流 */
async function pollChat(force) {
    if (!S.roomId || !S.token) {
        return;
    }
    var now = Date.now();
    if (!force && now - CHAT.lastPoll < 1500) {
        return;
    }
    CHAT.lastPoll = now;
    var data;
    try {
        data = await api('/api/rooms/' + S.roomId + '/chat?since=' + CHAT.seq
            + '&token=' + encodeURIComponent(S.token)
            + '&ticket=' + encodeURIComponent(S.ticket || ''));
    } catch (e) {
        return;
    }
    var list = (data && data.messages) || [];
    if (!list.length) {
        return;
    }
    var latest = null;
    for (var messageIndex = 0; messageIndex < list.length; messageIndex++) {
        var item = list[messageIndex];
        if (typeof item.seq === 'number' && item.seq > CHAT.seq) {
            CHAT.seq = item.seq;
        }
        CHAT.messages.push(item);
        latest = item;
    }
    // 最多留 60 条，跟服务端一致
    while (CHAT.messages.length > 60) {
        CHAT.messages.shift();
    }
    if (CHAT.open) {
        for (var bubbleIndex = 0; bubbleIndex < list.length; bubbleIndex++) {
            var mine = S.view && list[bubbleIndex].seat === S.view.mySeat;
            if (!mine) {
                appendChatMessage(list[bubbleIndex], true);
            }
            // 抽屉开着也飘气泡，这样不用打开抽屉也知道谁在说
            showChatBubble(list[bubbleIndex].seat, list[bubbleIndex].name, list[bubbleIndex].text);
        }
    } else if (latest && !(S.view && latest.seat === S.view.mySeat)) {
        // 抽屉关着也让人知道有人说话：飘气泡 + 红点，不再只弹 toast
        showChatBubble(latest.seat, latest.name, latest.text);
        CHAT.unread++;
        updateChatDot();
    } else if (latest) {
        CHAT.unread++;
        updateChatDot();
    }
}

/** 发一条聊天 */
async function sendChatText(text) {
    var msg = (text || '').trim();
    if (!msg) {
        return;
    }
    if (!S.roomId || !S.token) {
        toast('还没进房间，发不了消息');
        return;
    }
    var data;
    try {
        data = await api('/api/rooms/' + S.roomId + '/chat', {
            body: {token: S.token, ticket: S.ticket, text: msg}
        });
    } catch (e) {
        toast(e.message || '发送失败');
        return;
    }
    var list = (data && data.messages) || [];
    CHAT.messages = list;
    for (var index = 0; index < list.length; index++) {
        if (typeof list[index].seq === 'number' && list[index].seq > CHAT.seq) {
            CHAT.seq = list[index].seq;
        }
    }
    renderChatMessages();
    // 自己发的消息也飘一下气泡：从手牌那边冒出来，确认发出去了
    if (S.view && typeof S.view.mySeat === 'number') {
        var myLatest = list[list.length - 1];
        if (myLatest) showChatBubble(myLatest.seat, myLatest.name, myLatest.text);
    }
}

/** 聊天气泡计时器：清掉旧的再出一条，免得多条叠在一起 */
var chatBubbleTimers = [];

/**
 * 聊天飘气泡：消息弹出现在**发消息的那家附近**，箭头冲着它，
 * 自己发的从手牌那边冒，别家从各自的头像/手牌冒，3 秒自动收。
 *
 * 定位沿用 showDealerSay 的那套 PLAYER_ANCHORS：seat 是服务端坐次（0~3），
 * 先转成相对坐次再查锚点。
 */
function showChatBubble(seat, name, text) {
    var view = S.view;
    if (!view) return;
    var meSeat = typeof view.mySeat === 'number' ? view.mySeat : 0;
    var rel = (typeof seat === 'number') ? (((seat - meSeat) % 4 + 4) % 4) : 0;
    // 头像 / seat-* 那套 DOM 在精简牌桌里是隐藏的（宽高为 0），
    // 直接拿它当锚点会导致气泡永远不显示。优先用侧栏里带 data-seat 的玩家块。
    var anchor = null;
    if (rel !== 0) {
        anchor = document.querySelector('.side-block[data-seat="' + seat + '"] .side-head')
            || document.querySelector('.side-block[data-seat="' + seat + '"]');
    }
    if (!anchor) {
        var sel = (typeof PLAYER_ANCHORS !== 'undefined' ? PLAYER_ANCHORS[rel] : '') || '#myHand';
        anchor = document.querySelector(sel);
    }
    if (!anchor) return;
    var anchorRect = anchor.getBoundingClientRect();
    if (anchorRect.width <= 0 || anchorRect.height <= 0) {
        anchor = document.querySelector('#myHand') || anchor;
    }
    // 懒创建气泡 DOM：只在第一次用时插，不影响初始加载
    var box = $('chatBubbleFloat');
    if (!box) {
        box = document.createElement('div');
        box.id = 'chatBubbleFloat';
        box.className = 'chat-bubble-float hidden';
        document.body.appendChild(box);
    }
    // 清掉旧气泡：新消息一来旧的就别占位置了
    for (var index = 0; index < chatBubbleTimers.length; index++) clearTimeout(chatBubbleTimers[index]);
    chatBubbleTimers = [];
    box.innerHTML = '<b>' + escapeHtml(name || '牌友') + '</b>'
        + '<span>' + escapeHtml(text || '') + '</span>'
        + '<i class="chat-bubble-tail"></i>';
    box.classList.remove('hidden', 'out', 'below');
    // 定位：贴着锚点那一侧，尾巴冲着锚点
    var vw = window.innerWidth;
    var vh = window.innerHeight;
    var value = Math.min(280, Math.max(180, vw - 40));
    box.style.width = value + 'px';
    var rect = anchor.getBoundingClientRect();
    if (rect.width <= 0) return;
    var cx = rect.left + rect.width / 2;
    var cy = rect.top + rect.height / 2;
    var value2 = box.offsetHeight || 40;
    var left = Math.min(Math.max(10, cx - value / 2), vw - value - 10);
    var below = cy > vh * 0.5; // 锚点在下半屏：气泡浮在它上面，尾巴朝下
    var top = below ? rect.top - value2 - 10 : rect.bottom + 10;
    top = Math.min(Math.max(10, top), vh - value2 - 10);
    box.style.left = left + 'px';
    box.style.top = top + 'px';
    box.classList.toggle('below', below);
    // 尾巴对准锚点
    var tail = box.querySelector('.chat-bubble-tail');
    if (tail) tail.style.left = Math.min(Math.max(14, cx - left - 6), value - 28) + 'px';
    chatBubbleTimers.push(setTimeout(function () { box.classList.add('out'); }, 2700));
    chatBubbleTimers.push(setTimeout(function () { box.classList.add('hidden'); }, 3000));
}

/** 进新房间时清掉所有气泡，别把上一桌的话带过来 */
function resetChat() {
    CHAT.messages = [];
    CHAT.seq = 0;
    CHAT.unread = 0;
    CHAT.lastPoll = 0;
    updateChatDot();
    toggleChat(false);
    renderChatMessages();
    var box = $('chatBubbleFloat');
    if (box) { box.classList.add('hidden'); box.innerHTML = ''; }
}

/** 绑定聊天按钮；牌桌 DOM 是静态挂载的，启动时调一次就够 */
function initChat() {
    loadQuickPhrases();
    renderQuickPhrases();
    var openBtn = $('btnToggleChat');
    if (openBtn) {
        openBtn.addEventListener('click', function () {
            toggleChat();
        });
    }
    var closeBtn = $('btnCloseChat');
    if (closeBtn) {
        closeBtn.addEventListener('click', function () {
            toggleChat(false);
        });
    }
    var mask = $('chatMask');
    if (mask) {
        mask.addEventListener('click', function () {
            toggleChat(false);
        });
    }
    var quick = $('chatQuick');
    if (quick) {
        quick.addEventListener('click', function (e) {
            var add = e.target.closest ? e.target.closest('[data-quick-add]') : null;
            if (add) {
                addQuickPhrase();
                return;
            }
            var done = e.target.closest ? e.target.closest('[data-quick-done]') : null;
            if (done) {
                CHAT.editing = false;
                renderQuickPhrases();
                return;
            }
            var edit = e.target.closest ? e.target.closest('[data-quick-edit]') : null;
            if (edit) {
                CHAT.editing = true;
                renderQuickPhrases();
                return;
            }
            var chip = e.target.closest ? e.target.closest('[data-quick]') : null;
            if (!chip) {
                return;
            }
            var index = parseInt(chip.getAttribute('data-quick'), 10);
            if (CHAT.editing) {
                removeQuickPhrase(index);
            } else {
                sendChatText(CHAT.quick[index]);
            }
        });
    }
    var sendBtn = $('btnSendChat');
    if (sendBtn) {
        sendBtn.addEventListener('click', function () {
            var input = $('chatInput');
            if (input) {
                sendChatText(input.value);
                input.value = '';
            }
        });
    }
    var input = $('chatInput');
    if (input) {
        input.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                sendChatText(input.value);
                input.value = '';
            }
        });
    }
}
