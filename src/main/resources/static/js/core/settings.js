/* 青岛麻将 · 本地存储与设置：昵称、模式、规则开关、桌面主题 */
'use strict';

/* ------------------------------------------------------------------ */
/* 设置与主题                                                          */
/* ------------------------------------------------------------------ */

var STORE_KEY = 'qingdao.mahjong.settings';
var THEME_KEY = 'qingdao.mahjong.theme';
/* 本地玩家档案：昵称 / 上次玩的模式 / 上次的房间名，下次打开自动带出来 */
var PROFILE_KEY = 'qingdao.mahjong.profile';

var DEFAULTS = {
    require258: true,
    selfDrawOnly: false,
    pingDu8: false,
    kouTing: false,
    huangZhuangDouble: true,
    hunEnabled: true,
    allowChi: true,
    multiWinMode: 'NEAREST',
    turnSeconds: 15
};

function readStore(key) {
    try {
        return JSON.parse(localStorage.getItem(key) || 'null');
    } catch (e) {
        return null;
    }
}

function writeStore(key, value) {
    try {
        localStorage.setItem(key, JSON.stringify(value));
    } catch (e) {
        /* 忽略隐私模式下的写入失败 */
    }
}

/** 把昵称、模式、房间名存到本地，下次打开直接带出来 */
function saveProfile() {
    writeStore(PROFILE_KEY, {
        name: ($('inputName').value || '').trim(),
        mode: S.mode || 'single',
        roomName: ($('inputRoomName').value || '').trim()
    });
    syncPlayerLabel();
}

/** 设置里的「当前玩家」跟着昵称输入走 */
function syncPlayerLabel() {
    var name = ($('inputName').value || '').trim();
    $('playerNow').textContent = name || '未命名玩家';
}

/** 打开设置并把光标放到昵称上；firstTime 时换成新手引导文案 */
function openNameSetting(firstTime) {
    $('nameHint').textContent = firstTime
        ? '第一次来，先给自己取个昵称吧；以后想换就在这里改。'
        : '昵称只存在本机浏览器，随时可以在这里改。';
    show($('settingsModal'));
    $('inputName').focus();
    $('inputName').select();
}

function restoreProfile() {
    var p = readStore(PROFILE_KEY) || {};
    if (typeof p.name === 'string' && p.name) {
        $('inputName').value = p.name;
    }
    if (typeof p.roomName === 'string' && p.roomName) {
        $('inputRoomName').value = p.roomName;
    }
    selectMode(p.mode === 'online' ? 'online' : 'single');
    syncPlayerLabel();
    $('inputName').addEventListener('change', saveProfile);
    $('inputName').addEventListener('input', syncPlayerLabel);
    $('inputRoomName').addEventListener('change', saveProfile);

    // 第一次玩：直接弹设置，把昵称填了再开局
    if (!(typeof p.name === 'string' && p.name.trim())) {
        openNameSetting(true);
    }
}

function loadSettings() {
    var saved = readStore(STORE_KEY) || {};
    var out = {};
    for (var k in DEFAULTS) {
        out[k] = saved[k] === undefined ? DEFAULTS[k] : saved[k];
    }
    return out;
}

function settingsFromForm() {
    return {
        require258: $('set258').checked,
        selfDrawOnly: $('setSelfDraw').checked,
        pingDu8: $('setPingDu').checked,
        kouTing: $('setKouTing').checked,
        huangZhuangDouble: $('setHuangDouble').checked,
        hunEnabled: $('setHun').checked,
        allowChi: $('setChi').checked,
        multiWinMode: $('setMultiWin').value,
        turnSeconds: Math.max(5, Math.min(60, parseInt($('setTurnSeconds').value, 10) || 15))
    };
}

function fillForm(s) {
    $('set258').checked = !!s.require258;
    $('setSelfDraw').checked = !!s.selfDrawOnly;
    $('setPingDu').checked = !!s.pingDu8;
    $('setKouTing').checked = !!s.kouTing;
    $('setHuangDouble').checked = !!s.huangZhuangDouble;
    $('setHun').checked = !!s.hunEnabled;
    $('setChi').checked = !!s.allowChi;
    $('setMultiWin').value = s.multiWinMode || 'NEAREST';
    $('setTurnSeconds').value = s.turnSeconds || 15;
}

function applyTheme(theme) {
    var list = document.querySelectorAll('#themeGrid .theme-card');
    for (var i = 0; i < list.length; i++) {
        list[i].classList.toggle('active', list[i].getAttribute('data-theme') === theme);
    }
    document.body.setAttribute('data-theme', theme);
    writeStore(THEME_KEY, theme);
}

function initSettings() {
    fillForm(loadSettings());
    applyTheme(readStore(THEME_KEY) || 'sea');

    $('btnOpenSettings').addEventListener('click', function () {
        show($('settingsModal'));
    });
    $('btnCloseSettings').addEventListener('click', function () {
        hide($('settingsModal'));
    });
    $('btnCloseSettingsMask').addEventListener('click', function () {
        hide($('settingsModal'));
    });
    $('btnSaveSettings').addEventListener('click', function () {
        var s = settingsFromForm();
        writeStore(STORE_KEY, s);
        if (!($('inputName').value || '').trim()) {
            $('inputName').value = '玩家';
        }
        $('inputName').value = $('inputName').value.trim();
        saveProfile();
        hide($('settingsModal'));
        toast('设置已保存');
    });
    $('btnResetSettings').addEventListener('click', function () {
        fillForm(DEFAULTS);
        writeStore(STORE_KEY, DEFAULTS);
        applyTheme('sea');
    });
    var cards = document.querySelectorAll('#themeGrid .theme-card');
    for (var i = 0; i < cards.length; i++) {
        cards[i].addEventListener('click', function () {
            applyTheme(this.getAttribute('data-theme'));
        });
    }
    window.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') {
            hide($('settingsModal'));
        }
    });
}
