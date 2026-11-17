/* 青岛麻将 · 本地存储与设置：昵称、模式、规则开关、桌面主题 */
'use strict';

/* ------------------------------------------------------------------ */
/* 设置与主题                                                          */
/* ------------------------------------------------------------------ */

var STORE_KEY = 'qingdao.mahjong.settings';
var THEME_KEY = 'qingdao.mahjong.theme';
/* 桌面材质与牌面花纹各有各的开关：换桌面不动主题配色，换牌面也不动桌面 */
var DESK_KEY = 'qingdao.mahjong.desk';
var FACE_KEY = 'qingdao.mahjong.face';
/* 整套图片：目录里有几套，设置里就出几张卡片，值就是套系名 */
var SET_KEY = 'qingdao.mahjong.skinSet';
/* 本地玩家档案：昵称 / 上次玩的模式 / 上次的房间名，下次打开自动带出来 */
var PROFILE_KEY = 'qingdao.mahjong.profile';
/* 皮肤也存服务端一份：本地存储会随端口、清缓存丢掉，玩家不想每次重选 */
var SKINS_API = '/api/skins';

/**
 * 四层皮肤：整套图（set）、配色（theme）、桌面（desk）、牌面（face）。
 *
 * <p>每层都只做三件事——记住 localStorage 里的值、给 body 挂一个 data-* 属性、
 * 把设置面板里对应的卡片点亮。样式表按属性选值（见 base.css 与 skins.css），
 * JS 不碰具体颜色，加新皮肤只要补一条 CSS + 一个按钮。
 *
 * <p>set 这层不一样：它的卡片和样式都是启动时按图片目录现生成的（见 skin-sets.js），
 * 选择器写成 {@code html body[data-set="..."]}，特异性压过另外三层。
 * 所以选了整套就整套生效；反过来，一旦在下面三层里点了任何一张，
 * 就把 set 收回 none，回到自己配的组合——不用维护什么联动表。
 */
var SKINS = {
    set: {key: SET_KEY, attr: 'data-set', grid: 'skinSetGrid', fallback: 'none'},
    theme: {key: THEME_KEY, attr: 'data-theme', grid: 'themeGrid', fallback: 'sea'},
    desk: {key: DESK_KEY, attr: 'data-desk', grid: 'deskGrid', fallback: 'felt'},
    face: {key: FACE_KEY, attr: 'data-face', grid: 'faceGrid', fallback: 'ivory'}
};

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
    var name = ($('inputName').value || '').trim();
    var oldName = S.playerName;
    // 首页已经没有房间名输入框了，这里读到空元素就存空串，别让 null.value 把开局流程打断
    var roomEl = $('inputRoomName');
    writeStore(PROFILE_KEY, {
        name: name,
        mode: S.mode || 'single',
        roomName: roomEl ? (roomEl.value || '').trim() : ''
    });
    rememberPlayerName(name);
    syncPlayerLabel();
    // 改名等于换账号：把旧昵称名下的分挪过来，不然首页立刻退回开局分
    if (oldName && name && oldName !== name) {
        renameWallet(oldName, name);
    }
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
    // 新手引导要改名，先切回玩家那一组，别停在别的 tab 上让人找不到输入框
    switchSettingsTab('player');
    $('inputName').focus();
    $('inputName').select();
}

function restoreProfile() {
    var p = readStore(PROFILE_KEY) || {};
    if (typeof p.name === 'string' && p.name) {
        $('inputName').value = p.name;
    }
    // 房间名输入框只在上线版本的首页里存在，安卓这项是空的：有元素才回填、才挂事件，
    // 不然这里抛 TypeError，init 后面的 bindHome 直接跳过，首页按钮全部按不动
    var roomEl = $('inputRoomName');
    if (roomEl && typeof p.roomName === 'string' && p.roomName) {
        roomEl.value = p.roomName;
    }
    selectMode(p.mode === 'online' ? 'online' : 'single');
    syncPlayerLabel();
    // 认下「我是谁」：之后首页查分、开桌、充值都按这个名字，不再临时去读输入框
    rememberPlayerName(($('inputName').value || '').trim());
    $('inputName').addEventListener('change', saveProfile);
    $('inputName').addEventListener('input', syncPlayerLabel);
    if (roomEl) {
        roomEl.addEventListener('change', saveProfile);
    }

    // 第一次玩：直接弹设置，把昵称填了再开局
    if (!(typeof p.name === 'string' && p.name.trim())) {
        openNameSetting(true);
    }
    // 名字定了再查分：反过来的话，首页会先拿浏览器恢复出来的表单值查一次
    refreshWallet(true);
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

/**
 * 应用某一层皮肤：点亮卡片、挂到 body 上、记进 localStorage。
 *
 * @param kind    皮肤层：theme / desk / face
 * @param value   皮肤标识，跟 CSS 里的属性值一一对应
 * @param persist 是否顺手存到服务端；从服务端读回来的那份不用再存一遍
 */
function applySkin(kind, value, persist) {
    var group = SKINS[kind];
    if (!group) {
        return;
    }
    var list = document.querySelectorAll('#' + group.grid + ' .skin-card');
    var skin = knownSkin(list, kind, value) ? value : group.fallback;
    for (var i = 0; i < list.length; i++) {
        list[i].classList.toggle('active', list[i].getAttribute('data-' + kind) === skin);
    }
    document.body.setAttribute(group.attr, skin);
    writeStore(group.key, skin);
    if (persist !== false) {
        saveSkinsToServer();
    }
}

/**
 * 这个皮肤名在设置面板里还有没有对应的卡片。
 *
 * <p>存档里的值可能是旧版本留下的：主题从十套老配色换成新配色之后，
 * 老存档里还写着 pier、jiangnan 这类已经没有样式的名字。认不出来就当作没设过、
 * 走 fallback —— 否则 body 上挂一个 CSS 里不存在的值，页面会变成没有底色的白底。
 *
 * <p>但设置面板还没铺上（卡片一张都没有）时不能这么判：这时候一律认不出来，
 * 存档会被重置成默认值、再写回去，等于每次启动都把玩家的选择抹掉。
 *
 * @param list  该层的卡片节点
 * @param kind  皮肤层：theme / desk / face
 * @param value 存档里的皮肤名
 * @returns {boolean} 卡片里有这个值就是 true
 */
function knownSkin(list, kind, value) {
    if (!value) {
        return false;
    }
    if (!list || list.length === 0) {
        return true;
    }
    for (var i = 0; i < list.length; i++) {
        if (list[i].getAttribute('data-' + kind) === value) {
            return true;
        }
    }
    return false;
}

/**
 * 当前这一套皮肤：存服务端时整份带上，缺哪层按默认值补。
 *
 * @returns {Object} {theme, desk, face}
 */
function currentSkins() {
    var out = {};
    for (var kind in SKINS) {
        var value = readStore(SKINS[kind].key) || SKINS[kind].fallback;
        // 没选整套图就别存这个字段，省得服务端留一堆 none
        if (kind === 'set' && value === SKINS.set.fallback) {
            continue;
        }
        out[kind] = value;
    }
    return out;
}

/**
 * 把玩家挑的皮肤存一份到服务端。
 *
 * <p>localStorage 是按 origin 分的，端口一变或者清一次缓存就没了；
 * 服务端这份跟这些无关，下次打开照样是玩家挑的那套。
 */
async function saveSkinsToServer() {
    try {
        await api(SKINS_API, {body: currentSkins()});
    } catch (e) {
        /* 存不上就算了：本机已经记住，下次打开还是这套 */
    }
}

/**
 * 开机把服务端记着的皮肤读回来，补上本机存储丢掉的那一份。
 *
 * <p>读回来只改 body 与卡片，不再回写服务端（persist=false），免得来回踢。
 */
async function syncSkinsFromServer() {
    var saved;
    try {
        saved = await api(SKINS_API);
    } catch (e) {
        return;
    }
    if (!saved) {
        return;
    }
    for (var kind in SKINS) {
        var value = saved[kind];
        if (value && value !== readStore(SKINS[kind].key)) {
            applySkin(kind, value, false);
        }
    }
}

/** 换主题配色（保留旧入口，别处还在用这个名字） */
function applyTheme(theme) {
    applySkin('theme', theme);
}

/** 设置弹窗当前显示的那一组，下次打开还停在这儿 */
var settingsTab = 'player';

/**
 * 切到某一组设置：点亮对应那颗 tab，下面只留这一组的卡片。
 *
 * <p>各组 DOM 一直都在，只是挂 hidden，所以皮肤卡片的点击绑定、表单取值都不受影响；
 * 也不用在切换时重新渲染，点回来还是原来的样子。
 *
 * @param name 组名，跟 tab 按钮上的 data-tab 一致
 */
function switchSettingsTab(name) {
    if (!name) {
        return;
    }
    settingsTab = name;
    var tabs = document.querySelectorAll('#setTabs .set-tab');
    for (var i = 0; i < tabs.length; i++) {
        tabs[i].classList.toggle('active', tabs[i].getAttribute('data-tab') === name);
    }
    var panels = document.querySelectorAll('#settingsModal .set-panel');
    for (var j = 0; j < panels.length; j++) {
        panels[j].classList.toggle('hidden', panels[j].getAttribute('data-tab') !== name);
    }
}

/** 给设置弹窗顶部那排 tab 挂上点击 */
function bindSettingsTabs() {
    var tabs = document.querySelectorAll('#setTabs .set-tab');
    for (var i = 0; i < tabs.length; i++) {
        tabs[i].addEventListener('click', function () {
            switchSettingsTab(this.getAttribute('data-tab'));
        });
    }
}

/** 把设置面板里各组皮肤卡片都挂上点击 */
function bindSkinGrids() {
    Object.keys(SKINS).forEach(function (kind) {
        var group = SKINS[kind];
        var cards = document.querySelectorAll('#' + group.grid + ' .skin-card');
        for (var i = 0; i < cards.length; i++) {
            cards[i].addEventListener('click', function () {
                var value = this.getAttribute('data-' + kind);
                // 在下面三层里挑东西，意思是「这套图我不想要了」：
                // 先把 set 收回 none，再套这一层，不然整套图的样式压在上面看着像没反应
                if (kind !== 'set' && document.body.getAttribute(SKINS.set.attr) !== SKINS.set.fallback) {
                    applySkin('set', SKINS.set.fallback, false);
                }
                applySkin(kind, value);
            });
        }
    });
}

/** 恢复默认：整套图、配色、桌面、牌面一起回默认那套 */
function resetSkins() {
    applySkin('set', SKINS.set.fallback);
    applySkin('theme', SKINS.theme.fallback);
    applySkin('desk', SKINS.desk.fallback);
    applySkin('face', SKINS.face.fallback);
}

function initSettings() {
    fillForm(loadSettings());
    // 启动这一遍只认本机存的那份，不回写服务端：否则本机刚清过缓存时，
    // 会拿默认值把服务端记着的那套盖掉，syncSkinsFromServer 就再也读不回来了
    applySkin('theme', readStore(THEME_KEY) || SKINS.theme.fallback, false);
    applySkin('desk', readStore(DESK_KEY) || SKINS.desk.fallback, false);
    applySkin('face', readStore(FACE_KEY) || SKINS.face.fallback, false);
    applySkin('set', readStore(SET_KEY) || SKINS.set.fallback, false);

    $('btnOpenSettings').addEventListener('click', function () {
        show($('settingsModal'));
        // 上次看的是哪组，这次还停在哪组
        switchSettingsTab(settingsTab);
        // 朗读音色是系统给的，可能开机后才陆续到齐：每次开面板照当前列表重填一遍
        if (typeof syncSoundControls === 'function') {
            syncSoundControls();
        }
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
        // 首页那行规则跟着这次的开关重画：关掉 258 做将，首页就不能再写着 258
        if (typeof refreshHomeRules === 'function') {
            refreshHomeRules();
        }
        hide($('settingsModal'));
        toast('设置已保存');
    });
    $('btnResetSettings').addEventListener('click', function () {
        fillForm(DEFAULTS);
        writeStore(STORE_KEY, DEFAULTS);
        resetSkins();
        // 规则拨回默认了，首页那行摘要跟着重画
        if (typeof refreshHomeRules === 'function') {
            refreshHomeRules();
        }
        // 声音也是设置的一部分，「恢复默认」不能只把牌面拨回去
        if (typeof resetSound === 'function') {
            resetSound();
        }
    });
    bindSkinGrids();
    bindSettingsTabs();
    // 本机存的先顶上，再去服务端把玩家上次挑的那套读回来（换了端口、清过缓存也不丢）
    syncSkinsFromServer();
    // 图片套系：拉清单、注入样式、画卡片；接口不通就当没有，其它皮肤照常用
    initSkinSets();
    window.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') {
            hide($('settingsModal'));
        }
    });
}
