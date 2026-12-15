/* 青岛麻将 · 本地存储与设置：昵称、模式、规则开关、桌面主题 */
'use strict';

/* ------------------------------------------------------------------ */
/* 设置与主题                                                          */
/* ------------------------------------------------------------------ */

var STORE_KEY = 'qingdao.mahjong.settings';
/* 设置存档版本：v2 起「258 做将」默认关，旧的存档升级时会被拨回默认关一次 */
var SETTINGS_VERSION = 2;
var THEME_KEY = 'qingdao.mahjong.theme';
/* 桌面材质与牌面花纹各有各的开关：换桌面不动主题配色，换牌面也不动桌面 */
var DESK_KEY = 'qingdao.mahjong.desk';
var FACE_KEY = 'qingdao.mahjong.face';
/* 本地玩家档案：昵称 / 上次玩的模式 / 上次的房间名，下次打开自动带出来 */
var PROFILE_KEY = 'qingdao.mahjong.profile';
/* 皮肤也存服务端一份：本地存储会随端口、清缓存丢掉，玩家不想每次重选 */
var SKINS_API = '/api/skins';

/**
 * 三层皮肤：配色（theme）、桌面（desk）、牌面（face）。
 *
 * <p>每层都只做三件事——记住 localStorage 里的值、给 body 挂一个 data-* 属性、
 * 把设置面板里对应的卡片点亮。样式表按属性选值（见 base.css 与 skins.css），
 * JS 不碰具体颜色，加新皮肤只要补一条 CSS + 一个按钮。
 *
 * <p>图片套系（skin-sets.js）现在也按部位拆进这三层：
 * 背景图进配色、台面图进桌面、牌面图连同牌背进牌面，玩家各挑各的。
 */
var SKINS = {
    theme: {key: THEME_KEY, attr: 'data-theme', grid: 'themeGrid', fallback: 'sea'},
    desk: {key: DESK_KEY, attr: 'data-desk', grid: 'deskGrid', fallback: 'felt'},
    face: {key: FACE_KEY, attr: 'data-face', grid: 'faceGrid', fallback: 'ivory'}
};

var DEFAULTS = {
    require258: false,
    selfDrawOnly: false,
    pingDu8: false,
    kouTing: true,
    huangZhuangDouble: true,
    hunEnabled: true,
    allowChi: true,
    /* 听牌提示：能扣听的牌角上写「听N」。纯本地显示，不传给服务端 */
    tingHint: true,
    /* 震动反馈（O-19）：轮到你、被吃碰杠、兜底前各短震一下。纯本地，不传给服务端 */
    vibrate: true,
    /* 省电模式：停掉常驻装饰动效（首页呼吸/流光/圆环、牌桌托管提示），翻牌与出牌这些操作动效保留。纯本地，不传给服务端。
       这里写的只是「拿不到设备档位」时的兜底值，实际默认值看 ecoModeDefault()：老机器默认开、高配机默认关 */
    ecoMode: false,
    /* 精简发牌：跳过一家一家抓牌的过场，开局直接把整手牌发到手。会随建房请求带给服务端 */
    fastDeal: false,
    turnSeconds: 15,
    /* 电脑难度：low / mid / high，默认中级 */
    aiLevel: 'mid'
};

/**
 * 设备档位：high / mid / low，由原生壳子按内存、核心数、系统版本判出来。
 * 拿不到（浏览器里跑、老版本壳子）就按 mid 算，别让少一个桥方法把设置页打崩。
 *
 * @returns {string} high / mid / low
 */
function deviceTier() {
    try {
        if (window.MajiangNative && typeof window.MajiangNative.getDeviceTier === 'function') {
            var tier = window.MajiangNative.getDeviceTier();
            if (tier === 'high' || tier === 'mid' || tier === 'low') {
                return tier;
            }
        }
    } catch (e) {
        /* 桥抛异常就当地档位不明 */
    }
    return 'mid';
}

/**
 * 省电模式的默认值：低端机默认开，中高端默认关。
 * <p>只影响「没存过这项」的机器；玩家自己拨过一次之后，一律按他存的选择来。
 *
 * @returns {boolean} true = 默认开省电
 */
function ecoModeDefault() {
    return deviceTier() === 'low';
}

/**
 * 一整份默认设置：ecoMode 这项要现算，不能直接用 DEFAULTS 里的兜底 false。
 *
 * @returns {Object} 可直接填表、可直接存盘的默认设置
 */
function defaultSettings() {
    var out = {};
    for (var propertyName in DEFAULTS) {
        out[propertyName] = DEFAULTS[propertyName];
    }
    out.ecoMode = ecoModeDefault();
    return out;
}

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

/** 设置里的「当前玩家」跟着昵称输入走；元素不在就跳过（新版直接在输入框里改） */
function syncPlayerLabel() {
    var name = ($('inputName').value || '').trim();
    var el = $('playerNow');
    if (el) {
        el.textContent = name || '未命名玩家';
    }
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
    var value = readStore(PROFILE_KEY) || {};
    if (typeof value.name === 'string' && value.name) {
        $('inputName').value = value.name;
    }
    // 房间名输入框只在上线版本的首页里存在，安卓这项是空的：有元素才回填、才挂事件，
    // 不然这里抛 TypeError，init 后面的 bindHome 直接跳过，首页按钮全部按不动
    var roomEl = $('inputRoomName');
    if (roomEl && typeof value.roomName === 'string' && value.roomName) {
        roomEl.value = value.roomName;
    }
    selectMode(value.mode === 'online' ? 'online' : 'single');
    syncPlayerLabel();
    // 认下「我是谁」：之后首页查分、开桌、充值都按这个名字，不再临时去读输入框
    rememberPlayerName(($('inputName').value || '').trim());
    $('inputName').addEventListener('change', saveProfile);
    $('inputName').addEventListener('input', syncPlayerLabel);
    if (roomEl) {
        roomEl.addEventListener('change', saveProfile);
    }

    // 第一次玩：直接弹设置，把昵称填了再开局
    if (!(typeof value.name === 'string' && value.name.trim())) {
        openNameSetting(true);
    }
    // 名字定了再查分：反过来的话，首页会先拿浏览器恢复出来的表单值查一次
    refreshWallet(true);
}

function loadSettings() {
    var saved = readStore(STORE_KEY) || {};    // 旧存档里「258 做将」可能还是 old 默认的 true，升级到 v2 时统一改回默认关；
    // 之后玩家自己勾上会带着 __v 存回去，不会再被重置。
    if (!saved.__v || saved.__v < SETTINGS_VERSION) {
        saved.require258 = DEFAULTS.require258;
        saved.__v = SETTINGS_VERSION;
        writeStore(STORE_KEY, saved);
    }
    var out = {};
    for (var propertyName in DEFAULTS) {
        // 省电模式的默认值跟机型走：老机器一装上就是省电，别指望老人自己去设置里找
        var fallback = propertyName === 'ecoMode' ? ecoModeDefault() : DEFAULTS[propertyName];
        out[propertyName] = saved[propertyName] === undefined ? fallback : saved[propertyName];
    }
    return out;
}

/**
 * 把一份设置拼成规则摘要：首页牌匾和房间等待页共用。
 *
 * <p>关掉的不写（不是写成「不可吃」），玩家一眼看到的就是这桌实际怎么打；
 * 花牌作将、字牌可扭是这套牌的基本盘，没有开关，永远写上。
 *
 * @param {Object} s 设置对象
 * @returns {string} 用「 · 」连起来的规则串
 */
function rulesSummary(s) {
    s = s || {};
    var list = [];
    if (s.require258) {
        list.push('258 做将');
    }
    list.push('花牌作将');
    if (s.hunEnabled) {
        list.push('混牌');
    }
    if (s.allowChi) {
        list.push('可吃');
    }
    if (s.selfDrawOnly) {
        list.push('只准自摸');
    }
    if (s.pingDu8) {
        list.push('平度 8 张');
    }
    if (s.kouTing) {
        list.push('可扣听');
    }
    if (s.huangZhuangDouble) {
        list.push('荒庄翻倍');
    }
    list.push('字牌可扭');
    return list.join(' · ');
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
        tingHint: $('setTingHint').checked,
        vibrate: $('setVibrate') ? $('setVibrate').checked : true,
        ecoMode: $('setEcoMode') ? $('setEcoMode').checked : false,
        fastDeal: $('setFastDeal') ? $('setFastDeal').checked : false,
        turnSeconds: Math.max(5, Math.min(60, parseInt($('setTurnSeconds').value, 10) || 15)),
        aiLevel: (function () {
            var element = document.querySelector('input[name="setAiLevel"]:checked');
            return element ? element.value : 'mid';
        })()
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
    $('setTingHint').checked = s.tingHint === undefined ? true : !!s.tingHint;
    var vb = $('setVibrate');
    if (vb) {
        vb.checked = s.vibrate === undefined ? true : !!s.vibrate;
    }
    var eco = $('setEcoMode');
    if (eco) {
        // 没存过这项时跟机型走，别把低端机的默认值显示成「关」
        eco.checked = s.ecoMode === undefined ? ecoModeDefault() : !!s.ecoMode;
    }
    var fastDeal = $('setFastDeal');
    if (fastDeal) {
        fastDeal.checked = !!s.fastDeal;
    }
    $('setTurnSeconds').value = s.turnSeconds || 15;
    var target = s.aiLevel || 'mid';
    document.querySelectorAll('input[name="setAiLevel"]').forEach(function (el) {
        el.checked = el.value === target;
    });
}

/**
 * 省电模式：把「常驻装饰动效」全停，操作动效照旧。
 *
 * <p>常驻装饰动效（首页牌扇呼吸、标题金线、暖光、联机圆环、牌桌托管提示）都由
 * js/core/fx-scheduler.js 按 6fps 驱动，这里把调度器整个停掉即可；
 * 翻牌、出牌入河、摸牌这些 CSS 一次性动画不走调度器，不受影响。
 *
 * @param on 是否开启省电模式
 */
function applyEcoMode(on) {
    var enabled = !!on;
    if (document.body) {
        document.body.classList.toggle('fx-off', enabled);
    }
    if (!window.MjFx) {
        return;
    }
    // 省电模式走自己的闸，不要和「离开这一页」共用 stop/resume：
    // 否则从设置页返回首页时，一次 resume 就把省电模式顶掉了。
    window.MjFx.setEco(enabled);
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
    for (var index = 0; index < list.length; index++) {
        list[index].classList.toggle('active', list[index].getAttribute('data-' + kind) === skin);
    }
    document.body.setAttribute(group.attr, skin);
    writeStore(group.key, skin);
    if (kind === 'theme') {
        refreshBackdropLum(skin);      // 换皮了，顶栏/首页文字的明暗跟着重算
        refreshTone(skin);             // 浅底套系要改墨色（O-38）
    } else if (kind === 'desk') {
        refreshDeskLum();              // 牌桌桌面换了，压在它上面的顶栏另算一档
    }
    // 首页副标题第一段写的就是「现在这套皮肤」，换皮要跟着变
    refreshHomeSubtitle();
    if (persist !== false) {
        saveSkinsToServer();
    }
}

/**
 * 背景亮度分档：牌桌顶栏、首页文字要按「现在这套皮肤是不是亮底」决定压多深。
 *
 * <p>做法是直接量当前 body 背景的第一张图（缩到 6×6 取均值），量不出来再查内置表。
 * 这样以后新加皮肤不用回来改代码，文件名对上就自动分档。
 */
var LUM_FALLBACK = {
    'img-仙门神话': 'light', 'img-花季四时': 'light', 'img-青岛景色': 'light',
    'img-像素风': 'mid', 'img-日式和风': 'mid', 'img-武侠江湖': 'mid',
    'img-宫廷麻将': 'mid', 'img-山海经': 'mid', 'img-搞笑麻将': 'mid',
    'img-星空': 'dark', 'img-赛博朋克': 'dark'
};

function applyLumTier(tier) {
    document.documentElement.setAttribute('data-lum', tier || 'dark');
}

/** 牌桌背景是另一张图（-desk.webp / -desk.jpg），明暗单独记在 data-lum-desk 上 */
function applyDeskLumTier(tier) {
    document.documentElement.setAttribute('data-lum-desk', tier || 'dark');
}

/** 从 css background-image 里抠出第一张图的地址 */
function firstBgUrl(cssBg) {
    var matched = /url\(["']?([^"')]+)["']?\)/.exec(cssBg || '');
    return matched ? matched[1].replace(/^\.\.\//, '') : '';
}

/** 把一张图缩到 6×6 取平均亮度，换算成 light/mid/dark 交给 done；量不出来用 fallback */
function measureLum(src, fallback, done) {
    if (!src) {
        done(fallback);
        return;
    }
    var img = new Image();
    img.onload = function () {
        try {
            var elementNode = document.createElement('canvas');
            elementNode.width = 6;
            elementNode.height = 6;
            var ctx = elementNode.getContext('2d');
            // 只量图片顶部这一条：顶栏和首页标题都压在上面，全图均值会被下半截带偏
            var value2 = img.naturalWidth || img.width || 6;
            var value3 = img.naturalHeight || img.height || 6;
            ctx.drawImage(img, 0, 0, value2, Math.max(1, Math.round(value3 * 0.28)), 0, 0, 6, 6);
            var value4 = ctx.getImageData(0, 0, 6, 6).data;
            var sum = 0;
            var count = 0;
            for (var byteIndex = 0; byteIndex < value4.length; byteIndex += 4) {
                sum += 0.299 * value4[byteIndex] + 0.587 * value4[byteIndex + 1] + 0.114 * value4[byteIndex + 2];
                count++;
            }
            var lum = sum / (count || 1);
            done(lum > 150 ? 'light' : (lum > 95 ? 'mid' : 'dark'));
        } catch (e) {
            done(fallback);
        }
    };
    img.onerror = function () {
        done(fallback);
    };
    img.src = src;
}

/** 首页/整页底色（body 上那张 -bg.webp / -bg.jpg）的明暗 */
function refreshBackdropLum(theme) {
    var fallback = LUM_FALLBACK[theme] || 'dark';
    applyLumTier(fallback);            // 先落一个稳妥值，量出来再改
    var bg = '';
    try {
        bg = getComputedStyle(document.body).backgroundImage || '';
    } catch (e) {
        return;
    }
    measureLum(firstBgUrl(bg), fallback, applyLumTier);
}

/**
 * 浅底套系判定（O-38）：这套皮肤首页文字要不要改墨色。
 *
 * <p>以前这件事写死在 v2.css 里，按 data-theme 手抄六套；加一套浅底就漏一套，
 * 字直接糊在背景上。现在改成换皮时判一次，结果挂在 html[data-tone] 上，
 * CSS 只有一条规则，新套系放进来就自动生效。
 *
 * <p>判据分两层：老套系有实测过的表（跟当年手写那六套一字不差，不冒风险），
 * 表里没有的新套系才现场量图——缩到 8×8 取全图，比较「米白字」和「墨字」
 * 哪个对比度高，谁高用谁。
 */
var TONE_KNOWN = {
    'img-仙门神话': 'light', 'img-花季四时': 'light', 'img-青岛景色': 'light',
    'img-像素风': 'light', 'img-日式和风': 'light', 'img-搞笑麻将': 'light'
};

function applyTone(tone) {
    document.documentElement.setAttribute('data-tone', tone === 'light' ? 'light' : 'dark');
}

/** WCAG 相对亮度，0~1 */
function relLum(r, g, b) {
    var channelLum = function (channelValue) {
        var scaledValue = channelValue / 255;
        return scaledValue <= 0.03928
            ? scaledValue / 12.92
            : Math.pow((scaledValue + 0.055) / 1.055, 2.4);
    };
    return 0.2126 * channelLum(r) + 0.7152 * channelLum(g) + 0.0722 * channelLum(b);
}

/**
 * 量一张图，判墨字还是白字。
 *
 * @param src      图地址
 * @param fallback 量不出来时的结论
 * @param done     回调，参数是 light / dark
 */
function measureTone(src, fallback, done) {
    if (!src) {
        done(fallback);
        return;
    }
    var img = new Image();
    img.onload = function () {
        try {
            var elementNode = document.createElement('canvas');
            elementNode.width = 8;
            elementNode.height = 8;
            var ctx = elementNode.getContext('2d');
            ctx.drawImage(img, 0, 0, 8, 8);
            var value2 = ctx.getImageData(0, 0, 8, 8).data;
            var white = 0;
            var ink = 0;
            for (var byteIndex = 0; byteIndex < value2.length; byteIndex += 4) {
                var luminance = relLum(value2[byteIndex], value2[byteIndex + 1], value2[byteIndex + 2]);
                // 白字 #fdf3e2 相对亮度约 0.90，墨字 #2a1c0c 约 0.014
                white += (0.90 + 0.05) / (luminance + 0.05);
                ink += (luminance + 0.05) / (0.014 + 0.05);
            }
            done(ink > white ? 'light' : 'dark');
        } catch (e) {
            done(fallback);
        }
    };
    img.onerror = function () {
        done(fallback);
    };
    img.src = src;
}

/** 换皮后重判墨字/白字：先按表落一个，量完再改 */
function refreshTone(theme) {
    var known = TONE_KNOWN[theme];
    if (known) {
        // 老套系实测过，直接用表，不再多拉一次图
        applyTone(known);
        return;
    }
    applyTone('dark');
    var bg = '';
    try {
        bg = getComputedStyle(document.body).backgroundImage || '';
    } catch (e) {
        return;
    }
    var src = firstBgUrl(bg);
    if (!src) {
        // 手写皮肤（felt / jade / ivory 之类）没有图，深底白字
        return;
    }
    measureTone(src, 'dark', applyTone);
}

/** 牌桌桌面（.t2-bg 上那张 -desk.webp / -desk.jpg）的明暗，顶栏压在它上面 */
function refreshDeskLum() {
    var name = '';
    try {
        if (SKINS && SKINS.desk) {
            name = readStore(SKINS.desk.key) || SKINS.desk.fallback;
        }
    } catch (e) {
        name = '';
    }
    var fallback = LUM_FALLBACK[name] || document.documentElement.getAttribute('data-lum') || 'dark';
    applyDeskLumTier(fallback);
    var el = document.querySelector('#game .t2-bg');
    var bg = el ? getComputedStyle(el).backgroundImage : '';
    measureLum(firstBgUrl(bg), fallback, applyDeskLumTier);
}

/** 十套配色在首页副标题里的叫法（跟设置页卡片上的名字一致） */
var THEME_NAMES = {
    sea: '栈桥夜色', felt: '翡翠绒布', night: '墨玉暗纹', jade: '青瓷玉色',
    plum: '紫檀鎏金', lacquer: '朱漆海棠', ink: '水墨烟青', sand: '胡桃暖棕',
    bamboo: '竹影青碧', amber: '琥珀金砂'
};

/**
 * 首页副标题第一段该写什么。
 *
 * <p>牌面 / 桌面 / 配色任意一层用了图片套系（img-山门神话 这类），就报那个套系名；
 * 三层都是纯色皮肤时，报配色那一套的名字。这样玩家换了「仙门神话」的牌面，
 * 首页不会还挂着「栈桥夜色」。
 *
 * @returns {string} 皮肤名
 */
function homeSkinTitle() {
    var prefix = (typeof SKIN_SET_PREFIX === 'string') ? SKIN_SET_PREFIX : 'img-';
    var order = [SKINS.face, SKINS.desk, SKINS.theme];
    for (var index = 0; index < order.length; index++) {
        var value = readStore(order[index].key) || order[index].fallback;
        if (typeof value === 'string' && value.indexOf(prefix) === 0) {
            return value.slice(prefix.length);
        }
    }
    var theme = readStore(SKINS.theme.key) || SKINS.theme.fallback;
    return THEME_NAMES[theme] || '栈桥夜色';
}

/** 把首页副标题刷成当前皮肤（元素还没铺上就跳过） */
function refreshHomeSubtitle() {
    var el = $('homeSub');
    if (!el) {
        return;
    }
    var text = homeSkinTitle() + ' · 一桌四人 · 混牌翻番';
    if (el.textContent !== text) {
        el.textContent = text;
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
    // 图片套系的卡片是启动后异步补进来的：清单还没到就先认下来，
    // 等清单到了再按实际有图的套系校验，免得服务端那份选择被默认值顶掉
    if (typeof SKIN_SET_PREFIX === 'string' && value.indexOf(SKIN_SET_PREFIX) === 0) {
        if (!SKIN_SETS_LOADED) {
            return true;
        }
        // 图片套系清单里查一遍：卡片上的 data-skin-set 对上才算有这套图
        for (var skinSetIndex = 0; skinSetIndex < SKIN_SETS.length; skinSetIndex++) {
            if (skinSetValue(SKIN_SETS[skinSetIndex].id) === value) {
                return true;
            }
        }
        return false;
    }
    if (!list || list.length === 0) {
        return true;
    }
    for (var cardIndex = 0; cardIndex < list.length; cardIndex++) {
        if (list[cardIndex].getAttribute('data-' + kind) === value) {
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
        out[kind] = readStore(SKINS[kind].key) || SKINS[kind].fallback;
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
    // 切 tab 时把昵称存了：用户改完名字切去看规则，回来时已经生效，不用专门点完成
    saveProfile();
    settingsTab = name;
    // 旧 .set-tab（隐藏的）
    var tabs = document.querySelectorAll('#setTabs .set-tab');
    for (var legacyTabIndex = 0; legacyTabIndex < tabs.length; legacyTabIndex++) {
        tabs[legacyTabIndex].classList.toggle('active', tabs[legacyTabIndex].getAttribute('data-tab') === name);
    }
    // 原型 .st-tabs button
    var stTabs = document.querySelectorAll('#settingsModal .st-tabs button');
    for (var tabIndex = 0; tabIndex < stTabs.length; tabIndex++) {
        stTabs[tabIndex].classList.toggle('on', stTabs[tabIndex].getAttribute('data-tab') === name);
    }
    var panels = document.querySelectorAll('#settingsModal .set-panel');
    for (var panelIndex = 0; panelIndex < panels.length; panelIndex++) {
        panels[panelIndex].classList.toggle('hidden', panels[panelIndex].getAttribute('data-tab') !== name);
    }
}

/** 给设置弹窗顶部那排 tab 挂上点击 */
function bindSettingsTabs() {
    var allTabs = [];
    // 旧 .set-tab
    var tabs = document.querySelectorAll('#setTabs .set-tab');
    for (var legacyTabIndex = 0; legacyTabIndex < tabs.length; legacyTabIndex++) allTabs.push(tabs[legacyTabIndex]);
    // 原型 .st-tabs button
    var stTabs = document.querySelectorAll('#settingsModal .st-tabs button');
    for (var tabIndex = 0; tabIndex < stTabs.length; tabIndex++) allTabs.push(stTabs[tabIndex]);
    for (var allTabIndex = 0; allTabIndex < allTabs.length; allTabIndex++) {
        allTabs[allTabIndex].addEventListener('click', function () {
            switchSettingsTab(this.getAttribute('data-tab'));
        });
    }
}

/** 把设置面板里各组皮肤卡片都挂上点击 */
function bindSkinGrids() {
    Object.keys(SKINS).forEach(function (kind) {
        var group = SKINS[kind];
        var cards = document.querySelectorAll('#' + group.grid + ' .skin-card');
        for (var index = 0; index < cards.length; index++) {
            cards[index].addEventListener('click', function () {
                applySkin(kind, this.getAttribute('data-' + kind));
            });
        }
    });

    // 每组标题旁的小按钮：只把这一组退回默认，另外两层保持玩家挑好的样子
    var resets = document.querySelectorAll('[data-reset-skin]');
    for (var index = 0; index < resets.length; index++) {
        resets[index].addEventListener('click', function () {
            var kind = this.getAttribute('data-reset-skin');
            if (!SKINS[kind]) {
                return;
            }
            applySkin(kind, SKINS[kind].fallback);
            toast('这一组已恢复默认');
        });
    }
}

/** 恢复默认：配色、桌面、牌面一起回默认那套 */
function resetSkins() {
    applySkin('theme', SKINS.theme.fallback);
    applySkin('desk', SKINS.desk.fallback);
    applySkin('face', SKINS.face.fallback);
}

/* ------------------------------------------------------------------ */
/* O-17 · 字号三档（标准 / 大 / 特大）                                  */
/* ------------------------------------------------------------------ */

var FONT_KEY = 'qingdao.mahjong.font';
var FONT_TIERS = ['std', 'big', 'huge'];

/**
 * 应用字号档位：给根节点挂 data-font，点亮设置页对应的那颗按钮，记在本机。
 *
 * <p>用 data-font 而不是给每个元素改 style：样式表里按档位各写一条 !important，
 * 换档只是给根节点换个属性，牌桌、结算、设置、首页一起跟着变，不用逐处找元素。
 * 默认「标准」＝现有定稿，玩家不选就跟以前一模一样。
 *
 * @param {string}  tier    档位：std / big / huge
 * @param {boolean} persist 是否记到本机；启动时读回来的那份不用再写一遍
 */
function applyFont(tier, persist) {
    var value = FONT_TIERS.indexOf(tier) >= 0 ? tier : 'std';
    document.documentElement.setAttribute('data-font', value);
    var btns = document.querySelectorAll('#setFontRow .font-tier');
    for (var index = 0; index < btns.length; index++) {
        btns[index].classList.toggle('active', btns[index].getAttribute('data-font') === value);
    }
    if (persist !== false) {
        writeStore(FONT_KEY, value);
    }
}

/** 设置页那三颗字号按钮：点一下立刻生效，不用等「保存」——字大不大得亲眼看着调 */
function bindFontRow() {
    var btns = document.querySelectorAll('#setFontRow .font-tier');
    for (var index = 0; index < btns.length; index++) {
        btns[index].addEventListener('click', function () {
            applyFont(this.getAttribute('data-font'));
        });
    }
}

/** 把表单当前值落盘：不关面板、不动资料、不重画首页，只为了让这次改动立刻算数 */
function persistSettingsForm() {
    var value = settingsFromForm();
    value.__v = SETTINGS_VERSION;
    writeStore(STORE_KEY, value);
}

/**
 * 省电模式、精简发牌：勾上即刻生效，不用等「保存」。
 *
 * <p>这两项跟 258、自摸胡那些纯规则开关不是一回事：省电一勾首页装饰就该停，
 * 精简一勾下一局就该不走过场，都是当场拿眼睛 / 手感验证的。等玩家去点保存，
 * 很容易出现「看着开了、其实下一局照旧」的错觉（OO-34）。
 */
function bindInstantToggles() {
    var eco = $('setEcoMode');
    if (eco) {
        eco.addEventListener('change', function () {
            applyEcoMode(this.checked);
            persistSettingsForm();
        });
    }
    var fastDeal = $('setFastDeal');
    if (fastDeal) {
        fastDeal.addEventListener('change', function () {
            persistSettingsForm();
        });
    }
}

/**
 * 打开设置面板。
 *
 * 单独抽出来是为了给「点击没反应」兜底：main.js 里还有一份 document 级委托监听，
 * 万一某个机型上 initSettings 提前抛错导致直接绑定没挂上，点设置依然能打开。
 */
function openSettingsPanel() {
    var modal = $('settingsModal');
    if (!modal || !modal.classList.contains('hidden')) {
        return;
    }
    show(modal);
    // 上次看的是哪组，这次还停在哪组
    switchSettingsTab(settingsTab);
    // 朗读音色是系统给的，可能开机后才陆续到齐：每次开面板照当前列表重填一遍
    if (typeof syncSoundControls === 'function') {
        syncSoundControls();
    }
    // 数据安全：存档被改过、设备环境有风险才提示，正常不打扰
    refreshSecurityStatus();
}

/**
 * 数据安全状态：正常就整组收起来，有异常才写一行给玩家看。
 *
 * <p>服务端判断的是「存档签名对不对」「有没有 root / 调试器 / 注入框架」；
 * 接口不通就当查不到，不能因为这项查询把设置面板卡住。
 */
async function refreshSecurityStatus() {
    var group = $('securityGroup');
    var hint = $('securityHint');
    if (!group || !hint) {
        return;
    }
    // 存档那块常驻：老存档迁移以前是「看不见的」，玩家不知道分是怎么搬过来的
    var archiveHint = $('archiveHint');
    if (archiveHint) {
        archiveHint.textContent = '本机积分、钱包、订单、皮肤都存成签名格式（改了会被认出来并回滚）。'
            + '旧版本留下的老格式存档不设期限：第一次打开就自动迁成签名格式，'
            + '迁完这一份才锁死；没迁之前一直认。';
    }
    var ackBtn = $('btnAckWriteFail');
    refreshBackupStatus();
    try {
        var data = await api('/api/security/status');
        if (data && (data.tampered || data.highRisk || data.writeFailed)) {
            hint.textContent = data.message || '数据异常';
            show(group);
        } else {
            hide(group);
        }
        // 「知道了」只跟「写失败」有关：篡改、设备风险这两样不能点一下就闭嘴
        if (ackBtn) {
            if (data && data.writeFailed) {
                show(ackBtn);
            } else {
                hide(ackBtn);
            }
        }
    } catch (e) {
        hide(group);
        if (ackBtn) {
            hide(ackBtn);
        }
    }
}

/**
 * 自动备份状态（O-22）：设置 / 皮肤 / 战绩写之前都会把上一版好的留成 .bak，
 * 主文件读不出来时后端自己退回备份。玩家这边只显示「上次备份是哪天」，
 * 外加服务端攒下的那句「已从自动备份恢复」，说一次就清掉。
 */
async function refreshBackupStatus() {
    var el = $('archiveBackup');
    if (!el) {
        return;
    }
    try {
        var response = await api('/api/local/backup');
        var parts = [];
        if (response && response.settings && response.settings.bak) {
            parts.push('设置 ' + response.settings.bak);
        }
        if (response && response.skins && response.skins.bak) {
            parts.push('皮肤 ' + response.skins.bak);
        }
        if (response && response.history && response.history.bak) {
            parts.push('战绩 ' + response.history.bak);
        }
        el.textContent = parts.length
            ? '自动备份：' + parts.join(' · ') + '。每次保存前都会留一份，主存档读不出来时自动从这份恢复，不用手动导出。'
            : '自动备份：还没有备份，改一次设置就会自动生成，不用手动导出。';
        if (response && response.restored) {
            toast(response.restored);
        }
    } catch (e) {
        el.textContent = '';
    }
}

function initSettings() {
    var initial = loadSettings();
    fillForm(initial);
    applyEcoMode(initial.ecoMode);
    // 启动这一遍只认本机存的那份，不回写服务端：否则本机刚清过缓存时，
    // 会拿默认值把服务端记着的那套盖掉，syncSkinsFromServer 就再也读不回来了
    applySkin('theme', readStore(THEME_KEY) || SKINS.theme.fallback, false);
    applySkin('desk', readStore(DESK_KEY) || SKINS.desk.fallback, false);
    applySkin('face', readStore(FACE_KEY) || SKINS.face.fallback, false);
    // O-17：字号档位也是本机设置，开机就按上次选的那档挂上去，别等玩家进设置页
    applyFont(readStore(FONT_KEY) || 'std', false);
    bindFontRow();
    bindInstantToggles();

    $('btnOpenSettings').addEventListener('click', openSettingsPanel);
    // 标记：直接绑定已成功，main.js 的委托兜底就不用再插手
    window.__settingsBound = true;
    // 「知道了」：把存档写失败的提示关掉。服务端只把状态标成已恢复，历史记录留着给客服回查
    var ackWriteFail = $('btnAckWriteFail');
    if (ackWriteFail) {
        ackWriteFail.addEventListener('click', async function () {
            try {
                await api('/api/security/write-errors/ack', {body: {}});
            } catch (e) {
                // 接口不通就保持原样：宁可多提示一次，也不能让提示假装已经消失了
                return;
            }
            refreshSecurityStatus();
        });
    }
    // O-29：一键把运行日志导成文件。落在「下载 / 麻将App」，个别 ROM 写不进去
    // 会退回应用私有目录，两种都把真实路径说出来，别让玩家拿着「已导出」找不到东西
    var exportLog = $('btnExportRunLog');
    if (exportLog) {
        exportLog.addEventListener('click', async function () {
            if (exportLog.disabled) {
                return;
            }
            exportLog.disabled = true;
            try {
                var response = await api('/api/log/export');
                toast('日志已存到 ' + (response && response.where ? response.where : '下载/麻将App'));
            } catch (e) {
                toast('导出失败，稍后再试');
            } finally {
                exportLog.disabled = false;
            }
        });
    }
    $('btnCloseSettingsMask').addEventListener('click', function () {
        hide($('settingsModal'));
    });
    // 右上角的 × 跟「保存」走同一条路：改完直接点叉也是存下来再关，
    // 免得有人点叉以为存了、结果设置没落地
    var closeX = $('btnCloseSettings');
    if (closeX) {
        closeX.addEventListener('click', function () {
            $('btnSaveSettings').click();
        });
    }
    $('btnSaveSettings').addEventListener('click', function () {
        persistSettingsForm();
        if (!($('inputName').value || '').trim()) {
            $('inputName').value = '玩家';
        }
        $('inputName').value = $('inputName').value.trim();
        saveProfile();
        // 首页那行规则跟着这次的开关重画：关掉 258 做将，首页就不能再写着 258
        if (typeof refreshHomeRules === 'function') {
            refreshHomeRules();
        }
        applyEcoMode($('setEcoMode') ? $('setEcoMode').checked : false);
        hide($('settingsModal'));
    });
    $('btnResetSettings').addEventListener('click', function () {
        // 恢复默认：省电模式回到「这台机器该有的默认」，不是无条件关掉
        var fallback = defaultSettings();
        fillForm(fallback);
        writeStore(STORE_KEY, Object.assign({}, fallback, {__v: SETTINGS_VERSION}));
        applyEcoMode(fallback.ecoMode);
        resetSkins();
        // 字号也是设置的一部分：恢复默认要回到「标准」，不能停在特大
        applyFont('std');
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
