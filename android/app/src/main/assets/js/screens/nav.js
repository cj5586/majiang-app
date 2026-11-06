/* 青岛麻将 · 页面导航：三块屏幕切换、单机/联机模式、房间轮询与渲染入口 */
'use strict';

/* ------------------------------------------------------------------ */
/* 页面切换                                                            */
/* ------------------------------------------------------------------ */

function showScreen(name) {
    ['home', 'lobby', 'game'].forEach(function (id) {
        if (id === name) {
            show($(id));
        } else {
            hide($(id));
        }
    });
    if (name !== 'game') {
        hide($('overlay'));
    }
}

function stopPolling() {
    if (S.pollTimer) {
        clearTimeout(S.pollTimer);
        S.pollTimer = null;
    }
}

function leaveToHome(notice) {
    stopPolling();
    var token = S.token;
    var roomId = S.roomId;
    S.token = null;
    S.roomId = null;
    S.view = null;
    S.selectedId = null;
    S.autoDrawnId = null;
    if (roomId && token) {
        api('/api/rooms/' + roomId + '/leave', {body: {token: token}}).catch(function () {
        });
    }
    hide($('overlay'));
    hide($('diceLayer'));
    hideLogDrawer();
    if (typeof diceShownKey === 'string') {
        diceShownKey = null;
    }
    showScreen('home');
    $('homeMsg').textContent = notice || '';
    // 回首页要把角标换成钱包余额：牌局里的座位分只在本局有效，退出来就不算数了
    refreshWallet(true);
}

/* ------------------------------------------------------------------ */
/* 首页绑定                                                            */
/* ------------------------------------------------------------------ */

/**
 * 现在只剩单机模式，联机入口已经去掉。
 * 函数保留是因为初始化流程还在调它，留着以后要加模式时再扩展。
 */
function selectMode() {
    S.mode = 'single';
    var card = $('modeSingle');
    if (card) {
        card.classList.add('active');
    }
}

function enterRoom(roomId, token) {
    S.roomId = roomId;
    S.token = token;
    S.selectedId = null;
    S.autoDrawnId = null;
    stopPolling();
    pollOnce();
}

async function pollOnce() {
    if (!S.roomId || !S.token) {
        return;
    }
    stopPolling();
    var delay = POLL_MS;
    try {
        var view = await api('/api/rooms/' + S.roomId + '/state?token=' + encodeURIComponent(S.token));
        S.view = view;
        // 调试出口：自动化脚本靠它读牌墙/座位，不影响界面
        window.__mv = view;
        render(view);
        if (view.phase === 'RESPONSE') {
            delay = 300;
        } else if (view.phase === 'DEAL') {
            // 抓牌是一批一批地发（每批 4 张 = 两叠），轮询得比发牌快，
            // 不然一次跳过两批，看着就像一口气抓了四叠
            delay = 180;
        }
    } catch (e) {
        $('homeMsg').textContent = e.message;
        if (/房间|不存在|失效/.test(e.message)) {
            leaveToHome(e.message);
            return;
        }
        delay = 1500;
    }
    S.pollTimer = setTimeout(pollOnce, delay);
}

function render(view) {
    if (view.phase === 'WAITING') {
        showScreen('lobby');
        renderLobby(view);
        return;
    }
    showScreen('game');
    renderGame(view);
}
