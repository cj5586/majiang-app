/* 青岛麻将 · 本地存储与设置：昵称、模式、规则开关、桌面主题 */
'use strict';

/* ------------------------------------------------------------------ */
/* 设置与主题                                                          */
/* ------------------------------------------------------------------ */

var STORE_KEY = 'qingdao.mahjong.settings';
var THEME_KEY = 'qingdao.mahjong.theme';
/* 桌面材质、牌面花纹、牌背花纹各有各的开关：换桌面不动主题配色，换牌背也不动牌面 */
var DESK_KEY = 'qingdao.mahjong.desk';
var FACE_KEY = 'qingdao.mahjong.face';
var BACK_KEY = 'qingdao.mahjong.back';
/*
 * 设置另外存一份到本机服务端（一个 json 文件）。
 * localStorage 是按 origin 分的，APK 的页面跑在 127.0.0.1:8888，
 * 端口被占用时会顺延成 8889，origin 一变这里就读不到了——
 * 玩家看到的就是「设好的 30 秒，下次启动又变回 15 秒」。存文件跟端口无关。
 */
var SETTINGS_API = '/api/local/settings';
/* 皮肤存档接口：跟设置一样存文件，跟端口无关 */
var SKINS_API = '/api/local/skins';
/* 本地玩家档案：昵称 / 上次玩的模式 / 上次的房间名，下次打开自动带出来 */
var PROFILE_KEY = 'qingdao.mahjong.profile';

/**
 * 四层皮肤：配色（theme）、桌面（desk）、牌面（face）、牌背（back）。
 *
 * <p>每层都只做三件事——记住 localStorage 里的值、给 body 挂一个 data-* 属性、
 * 把设置面板里对应的卡片点亮。样式表按属性选值（见 base.css 与 skins.css），
 * JS 不碰具体颜色，加新皮肤只要补一条 CSS + 一个按钮。
 */
var SKINS = {
    theme: {key: THEME_KEY, attr: 'data-theme', grid: 'themeGrid', fallback: 'sea'},
    desk: {key: DESK_KEY, attr: 'data-desk', grid: 'deskGrid', fallback: 'felt'},
    face: {key: FACE_KEY, attr: 'data-face', grid: 'faceGrid', fallback: 'ivory'},
    back: {key: BACK_KEY, attr: 'data-back', grid: 'backGrid', fallback: 'jade'}
};

/**
 * 图片套系：有些主题是一整套图（首页背景 + 台面 + 牌面 + 牌背），
 * 选这一套就该四处一起换，让玩家点四次不合适。
 *
 * <p>值里只写要联动的层，不写 theme —— 写了就成了自己调自己。
 * 联动只在「从主题那组点」的时候发生；玩家想单独换台面或牌面，
 * 直接去下面几组点，那一次只改那一层。
 */
var SKIN_BUNDLES = {
    stack: {desk: 'stack', face: 'crown', back: 'stack'}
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

/** 把昵称存到本地，下次打开直接带出来 */
function saveProfile() {
    var name = ($('inputName').value || '').trim();
    var oldName = S.playerName;
    writeStore(PROFILE_KEY, {
        name: name,
        mode: 'single'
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
    selectMode();
    syncPlayerLabel();
    // 认下「我是谁」：之后首页查分、开桌、充值都按这个名字，不再临时去读输入框
    rememberPlayerName(($('inputName').value || '').trim());
    $('inputName').addEventListener('change', saveProfile);
    $('inputName').addEventListener('input', syncPlayerLabel);

    // 第一次玩：直接弹设置，把昵称填了再开局
    if (!(typeof p.name === 'string' && p.name.trim())) {
        openNameSetting(true);
    }
    // 名字定了再查分：反过来的话，首页会先拿恢复出来的旧值查一次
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

/** 存设置：本地一份 + 服务端一份，服务端那份换端口也读得到 */
function saveSettings(s) {
    writeStore(STORE_KEY, s);
    api(SETTINGS_API, {body: s}).catch(function () {
        /* 老版本后端没有这个接口，忽略即可，本地那份已经存好了 */
    });
}

/**
 * 启动时把服务端存的设置接回来。
 * 服务端有记录就以它为准：换过端口时 localStorage 是空的，只有它还是上次那份。
 */
function syncSettingsFromServer() {
    api(SETTINGS_API).then(function (remote) {
        if (!remote || typeof remote !== 'object' || !Object.keys(remote).length) {
            return;
        }
        var merged = {};
        for (var k in DEFAULTS) {
            merged[k] = remote[k] === undefined ? DEFAULTS[k] : remote[k];
        }
        writeStore(STORE_KEY, merged);
        fillForm(merged);
    }).catch(function () {
        /* 读不到就沿用本地那份 */
    });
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
 * @param kind  皮肤层：theme / desk / face
 * @param value 皮肤标识，跟 CSS 里的属性值一一对应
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
    // 图片套系：主题挑了带图的这套，台面、牌面、牌背一起换；递归传 false 让最外层统一存一次
    var bundle = kind === 'theme' ? SKIN_BUNDLES[skin] : null;
    if (bundle) {
        for (var layer in bundle) {
            if (bundle.hasOwnProperty(layer)) {
                applySkin(layer, bundle[layer], false);
            }
        }
    }
    // 「整套图」那张卡跟着亮/灭：四层都对上才算整套，单改一层就当作拆开用了
    syncSkinSetCards();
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
 * @param kind  皮肤层：theme / desk / face / back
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
 * @returns {Object} {theme, desk, face, back}
 */
function currentSkins() {
    var out = {};
    for (var kind in SKINS) {
        out[kind] = readStore(SKINS[kind].key) || SKINS[kind].fallback;
    }
    return out;
}

/**
 * 把玩家挑的皮肤存一份到服务端。
 *
 * <p>WebView 的 localStorage 是按端口分的，本地服务换个端口（8888 被占用时）
 * 玩家的选择就全没了；服务端这份存在文件里，跟端口无关。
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

/** 把设置面板里三组皮肤卡片都挂上点击 */
function bindSkinGrids() {
    Object.keys(SKINS).forEach(function (kind) {
        var group = SKINS[kind];
        var cards = document.querySelectorAll('#' + group.grid + ' .skin-card');
        for (var i = 0; i < cards.length; i++) {
            cards[i].addEventListener('click', function () {
                applySkin(kind, this.getAttribute('data-' + kind));
            });
        }
    });
}

/**
 * 「整套图」那组卡：点一下把这一套的几层一起挂上。
 *
 * <p>套系都以主题为入口——主题挑了这套，台面、牌面、牌背由 SKIN_BUNDLES 联动换掉，
 * 所以这里只调 applySkin('theme', ...)，不另写一套换装逻辑；
 * 将来加新套系也还是「补一条 SKIN_BUNDLES + 一张卡」。
 */
function bindSkinSetGrid() {
    var cards = document.querySelectorAll('#skinSetGrid .skin-card');
    for (var i = 0; i < cards.length; i++) {
        cards[i].addEventListener('click', function () {
            applySkin('theme', this.getAttribute('data-set'));
        });
    }
}

/**
 * 点亮「整套图」里当前生效的那张卡。
 *
 * <p>判据看 body 上挂的属性，不看存档：玩家单独把台面换成别的材质之后，
 * 这套图就算拆开用了，卡片跟着灭掉，免得亮着却只换了一半。
 */
function syncSkinSetCards() {
    var cards = document.querySelectorAll('#skinSetGrid .skin-card');
    if (!cards.length) {
        return;
    }
    var theme = document.body.getAttribute('data-theme');
    for (var i = 0; i < cards.length; i++) {
        var id = cards[i].getAttribute('data-set');
        var bundle = SKIN_BUNDLES[id] || {};
        var whole = theme === id;
        for (var layer in bundle) {
            if (bundle.hasOwnProperty(layer)
                && document.body.getAttribute(SKINS[layer].attr) !== bundle[layer]) {
                whole = false;
            }
        }
        cards[i].classList.toggle('active', whole);
    }
}

/** 恢复默认：配色、桌面、牌面、牌背一起回默认那套 */
function resetSkins() {
    Object.keys(SKINS).forEach(function (kind) {
        applySkin(kind, SKINS[kind].fallback);
    });
}

function initSettings() {
    fillForm(loadSettings());
    syncSettingsFromServer();
    Object.keys(SKINS).forEach(function (kind) {
        applySkin(kind, readStore(SKINS[kind].key) || SKINS[kind].fallback);
    });

    $('btnOpenSettings').addEventListener('click', function () {
        show($('settingsModal'));
        // 上次看的是哪组，这次还停在哪组
        switchSettingsTab(settingsTab);
    });
    $('btnCloseSettings').addEventListener('click', function () {
        hide($('settingsModal'));
    });
    $('btnCloseSettingsMask').addEventListener('click', function () {
        hide($('settingsModal'));
    });
    $('btnSaveSettings').addEventListener('click', function () {
        var s = settingsFromForm();
        saveSettings(s);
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
        saveSettings(DEFAULTS);
        resetSkins();
    });
    // 改一项就存一项：很多人改完出牌时限直接关弹窗，不会去点「保存设置」
    var fields = document.querySelectorAll('#settingsModal input, #settingsModal select');
    for (var k = 0; k < fields.length; k++) {
        fields[k].addEventListener('change', function () {
            saveSettings(settingsFromForm());
        });
    }
    bindSkinGrids();
    bindSkinSetGrid();
    bindSettingsTabs();
    // 本机存的先顶上，再去服务端把玩家上次挑的那套读回来（换了端口也不丢）
    syncSkinsFromServer();
    window.addEventListener('keydown', function (e) {
        if (e.key === 'Escape') {
            hide($('settingsModal'));
        }
    });
}
