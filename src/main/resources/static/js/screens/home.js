/* 青岛麻将 · 首页交互：开始单机、建房、加入房间 */
'use strict';

function bindHome() {
    $('modeSingle').addEventListener('click', function () {
        selectMode('single');
        saveProfile();
    });

    $('modeOnline').addEventListener('click', function () {
        selectMode('online');
        saveProfile();
    });

    $('btnSingleStart').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim() || '玩家';
        $('inputName').value = name;
        saveProfile();
        this.disabled = true;
        $('homeMsg').textContent = '';
        try {
            var data = await api('/api/rooms', {
                body: {
                    playerName: name,
                    roomName: name + ' 的单机局',
                    mode: 'single',
                    settings: loadSettings()
                }
            });
            enterRoom(data.roomId, data.token);
        } catch (e) {
            $('homeMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnCreateRoom').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim() || '玩家';
        var roomName = ($('inputRoomName').value || '').trim();
        $('inputName').value = name;
        saveProfile();
        this.disabled = true;
        $('homeMsg').textContent = '';
        try {
            var data = await api('/api/rooms', {
                body: {
                    playerName: name,
                    roomName: roomName || (name + ' 的房间'),
                    mode: 'online',
                    settings: loadSettings()
                }
            });
            enterRoom(data.roomId, data.token);
        } catch (e) {
            $('homeMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnJoinRoom').addEventListener('click', async function () {
        var name = ($('inputName').value || '').trim() || '玩家';
        var roomId = ($('inputRoomId').value || '').trim();
        $('inputName').value = name;
        saveProfile();
        if (!roomId) {
            $('homeMsg').textContent = '请输入房间号';
            return;
        }
        this.disabled = true;
        $('homeMsg').textContent = '';
        try {
            var data = await api('/api/rooms/join', {body: {roomId: roomId, playerName: name}});
            enterRoom(data.roomId, data.token);
        } catch (e) {
            $('homeMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnCopyCode').addEventListener('click', function () {
        var code = $('lobbyCode').textContent;
        if (navigator.clipboard) {
            navigator.clipboard.writeText(code).then(function () {
                toast('房间号已复制');
            }).catch(function () {
                toast('复制失败，请手动记下：' + code, true);
            });
        } else {
            toast('房间号：' + code);
        }
    });

    $('btnStart').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/start', {body: {token: S.token}});
            pollOnce();
        } catch (e) {
            $('lobbyMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnAddAi').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/addAi', {body: {token: S.token}});
            pollOnce();
        } catch (e) {
            $('lobbyMsg').textContent = e.message;
        } finally {
            this.disabled = false;
        }
    });

    $('btnLeaveLobby').addEventListener('click', function () {
        leaveToHome();
    });

    $('btnExitGame').addEventListener('click', function () {
        leaveToHome('已退出房间');
    });

    $('btnToggleLogs').addEventListener('click', function () {
        $('logDrawer').classList.add('open');
        show($('logMask'));
    });
    $('btnCloseLogs').addEventListener('click', hideLogDrawer);
    $('logMask').addEventListener('click', hideLogDrawer);

    $('btnCloseDice').addEventListener('click', hideDice);
    $('btnRollDice').addEventListener('click', rollDiceNow);

    $('btnResultExit').addEventListener('click', function () {
        leaveToHome();
    });

    $('btnLoan').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/loan', {body: {token: S.token}});
            toast('借分成功，可以继续了');
            pollOnce();
        } catch (e) {
            toast(e.message, true);
        } finally {
            this.disabled = false;
        }
    });

    $('btnNextHand').addEventListener('click', async function () {
        this.disabled = true;
        try {
            await api('/api/rooms/' + S.roomId + '/next', {body: {token: S.token}});
            hide($('overlay'));
            pollOnce();
        } catch (e) {
            toast(e.message, true);
        } finally {
            this.disabled = false;
        }
    });
}

/* ------------------------------------------------------------------ */
/* 房间与轮询                                                          */
/* ------------------------------------------------------------------ */

