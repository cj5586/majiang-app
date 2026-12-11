/* 青岛麻将 · 图片套系：按部位拆进「配色 / 桌面 / 牌面」三组，不再单独占一层 */

'use strict';

/**
 * 套系清单接口：本机服务扫 assets/images/skins，按「套系名-部位.扩展名」分组。
 * 以后加图只放文件，配电色、桌面、牌面三组里会自动多出对应卡片。
 */
var SKIN_SETS_API = '/api/skin-sets';

/**
 * 图片套系存的值统一加前缀：跟 skins.css 里手写的 felt / jade / ivory 分开，
 * 存档里一眼能看出这是哪来的图。
 */
var SKIN_SET_PREFIX = 'img-';

/** 当前清单，启动时拉一次 */
var SKIN_SETS = [];

/** 清单是否已经拉过：用来区分「还没拉」和「拉回来是空的」——存档校验要靠它 */
var SKIN_SETS_LOADED = false;

/**
 * 一套图里各部位退回什么底色：图没加载出来时露出这层，页面不会出现白块。
 */
var SKIN_SET_FALLBACK = {
    bg: 'radial-gradient(circle at 50% 24%, rgba(241, 209, 147, .18), transparent 54%),' +
    'linear-gradient(170deg, #17435a 0%, #0a2431 62%, #04121a 100%)',
    desk: 'radial-gradient(ellipse at 50% 42%, rgba(0, 0, 0, .28), transparent 62%),' +
    'radial-gradient(circle at 50% 46%, #146b4a 0%, #0b3f2a 62%, #062318 100%)',
    face: 'linear-gradient(180deg, #fffdf4 0%, #f8f0da 60%, #e8d9b8 100%)',
    back: 'linear-gradient(160deg, #2c7a58 0%, #17553b 46%, #0f3d2a 100%)'
};

/**
 * 把图片地址转成能塞进 CSS / img.src 的样子。
 *
 * <p>图名允许中文（images/skins/宫廷麻将-bg.webp），原样写进 url() 各家浏览器
 * 处理不一致，统一先 encode 一次最稳。
 */
function skinSetUrl(url) {
    if (!url) {
        return '';
    }
    try {
        return encodeURI(url);
    } catch (e) {
        return url;
    }
}

/** 图片套系在 data-* 里的值：img-套系名 */
function skinSetValue(id) {
    return SKIN_SET_PREFIX + id;
}

/**
 * 拼一套图在三层里的样式。
 *
 * <p>选择器前面加 {@code html}，是为了压过 skins.css 里按 data-theme / data-desk /
 * data-face 写的规则：特异性打平时太依赖加载顺序，加一层以后手写皮肤和图片套系
 * 混着选也稳。
 *
 * <p>牌背不再单独挂一层：它只在选中这张牌面时生效，正反成套，
 * 玩家在牌面里挑一张就把正面和反面一起换了。
 */
function skinSetCss(set) {
    var value = skinSetValue(set.id);
    var themeSel = 'html body[data-theme="' + value + '"]';
    /* 台面变量挂在 body 上，不再只挂 .table：t2 牌桌里 .table 是 display:none，
       变量挂在那儿传不到 .t2-bg，选了桌面等于没选（2.0.126 修） */
    var deskSel = 'html body[data-desk="' + value + '"]';
    var faceSel = 'html body[data-face="' + value + '"]';
    var css = [];

    if (set.bg) {
        css.push(themeSel + '{' +
            '--text:#fdf3e2;--text-dim:#d9c8a8;--gold:#f1d193;--gold-2:#b1803d;' +
            'background:url("' + skinSetUrl(set.bg) + '") center / cover no-repeat fixed,' +
            SKIN_SET_FALLBACK.bg + ';}');
    }
    if (set.desk) {
        css.push(deskSel + '{' +
            '--desk-core:#146b4a;--desk-mid:#0b3f2a;--desk-edge:#062318;' +
            '--desk-glow:rgba(38,160,110,.34);--desk-rim:#5b3a1d;' +
            '--desk-art:url("' + skinSetUrl(set.desk) + '"),' + SKIN_SET_FALLBACK.desk + ';' +
            '--desk-art-size:cover,cover,auto;}');
    }
    if (set.face) {
        css.push(faceSel + ' .tile{' +
            '--face-bg:url("' + skinSetUrl(set.face) + '") center / cover no-repeat,' +
            SKIN_SET_FALLBACK.face + ';' +
            '--face-ground:' + SKIN_SET_FALLBACK.face + ';' +
            '--face-border:#d8b56a;--face-3d:#bb9852;--face-hi:#fffdf6;}');
    }
    if (set.face && set.back) {
        // 牌墙、对手那排背牌、扣听扣倒的牌、飞行的摸牌都认 --back-bg，
        // 挂在这张牌面的选择器上，四处一起换
        css.push(faceSel + '{' +
            '--back-bg:url("' + skinSetUrl(set.back) + '") center / cover no-repeat,' +
            SKIN_SET_FALLBACK.back + ';' +
            '--back-art:none;--back-edge:rgba(255,255,255,.3);}');
    }
    return css.join('\n');
}

/** 把清单里每一套的样式塞进页面；只注入一次，重名整块换掉 */
function injectSkinSetStyle(sets) {
    var old = $('skinSetStyle');
    if (old && old.parentNode) {
        old.parentNode.removeChild(old);
    }
    if (!sets.length) {
        return;
    }
    var parts = [];
    for (var index = 0; index < sets.length; index++) {
        parts.push(skinSetCss(sets[index]));
    }
    var style = document.createElement('style');
    style.id = 'skinSetStyle';
    style.textContent = parts.join('\n');
    document.body.appendChild(style);
}

/**
 * 一张缩略图：走 img 的懒加载，藏在别的 tab 里的套系不会一开机就全部解码。
 *
 * <p>本机缩图接口万一生图失败（缓存目录写不进去），退回原图，
 * 卡片上至少还有画面，不会留个破图标。
 */
function thumbImage(src, fallbackSrc) {
    var img = document.createElement('img');
    img.className = 'thumb-img';
    img.loading = 'lazy';
    img.decoding = 'async';
    img.alt = '';
    img.src = skinSetUrl(src);
    if (fallbackSrc && fallbackSrc !== src) {
        img.onerror = function () {
            this.onerror = null;
            this.src = skinSetUrl(fallbackSrc);
        };
    }
    return img;
}

/** 正 / 反一格的壳：图 + 左上角的小标签 */
function thumbSlot(src, tag, fallback, fallbackSrc) {
    var slot = document.createElement('span');
    slot.className = 'thumb-slot';
    if (src) {
        slot.appendChild(thumbImage(src, fallbackSrc));
    } else {
        var box = document.createElement('span');
        box.className = 'theme-thumb';
        box.style.background = fallback;
        slot.appendChild(box);
    }
    if (tag) {
        var mark = document.createElement('i');
        mark.className = 'thumb-tag';
        mark.textContent = tag;
        slot.appendChild(mark);
    }
    return slot;
}

/** 卡片文字 */
function skinCardLabel(text) {
    var label = document.createElement('span');
    label.textContent = text;
    return label;
}

/**
 * 造一张单层卡（配色 / 桌面）。
 *
 * @param kind  theme / desk
 * @param set   清单里的一项
 * @param src   这一层的图
 */
function skinSetLayerCard(kind, set, src, original) {
    var card = document.createElement('button');
    card.className = 'skin-card';
    card.type = 'button';
    card.setAttribute('data-' + kind, skinSetValue(set.id));
    card.appendChild(thumbImage(src, original));
    card.appendChild(skinCardLabel(set.name || set.id));
    card.addEventListener('click', function () {
        applySkin(kind, skinSetValue(set.id));
    });
    return card;
}

/** 造一张牌面卡：正面 + 反面两张缩略图，点一下成套换 */
function skinSetFaceCard(set) {
    var card = document.createElement('button');
    card.className = 'skin-card face-card';
    card.type = 'button';
    card.setAttribute('data-face', skinSetValue(set.id));

    var pair = document.createElement('span');
    pair.className = 'thumb-pair';
    // 卡片用本机缩图接口给的小图，点选后整副牌才用原图（见 skinSetCss）
    pair.appendChild(thumbSlot(set.faceThumb || set.face, '正', SKIN_SET_FALLBACK.face, set.face));
    pair.appendChild(thumbSlot(set.backThumb || set.back, '反', SKIN_SET_FALLBACK.back, set.back));

    card.appendChild(pair);
    card.appendChild(skinCardLabel(set.name || set.id));
    card.addEventListener('click', function () {
        applySkin('face', skinSetValue(set.id));
    });
    return card;
}

/**
 * 把图片卡片分到三个格子里。
 *
 * <p>一套图可能只有其中一两张（比如只画了牌面）：有哪张就进哪一组，
 * 缺的部位不占位，玩家手选的另外两层保持不动。
 */
function renderSkinSetCards(sets) {
    var themeGrid = $('themeGrid');
    var deskGrid = $('deskGrid');
    var faceGrid = $('faceGrid');
    if (!themeGrid || !deskGrid || !faceGrid) {
        return;
    }
    for (var index = 0; index < sets.length; index++) {
        var set = sets[index];
        if (set.bg) {
            themeGrid.appendChild(skinSetLayerCard('theme', set, set.bgThumb || set.bg, set.bg));
        }
        if (set.desk) {
            deskGrid.appendChild(skinSetLayerCard('desk', set, set.deskThumb || set.desk, set.desk));
        }
        if (set.face) {
            faceGrid.appendChild(skinSetFaceCard(set));
        }
    }
}

/**
 * 旧版本的「整套图」存档清理：data-set / data-back 不再有人用，
 * 留着只会让样式表里翻出过期的规则。只清一次，顺手把旧键删掉。
 */
function cleanLegacySkinStore() {
    document.body.removeAttribute('data-set');
    document.body.removeAttribute('data-back');
    try {
        localStorage.removeItem('qingdao.mahjong.set');
        localStorage.removeItem('qingdao.mahjong.skinSet');
    } catch (e) {
        /* 隐私模式里删不掉就算了，属性已经摘掉，不影响显示 */
    }
}

/**
 * 拉清单、注入样式、把卡片分到三组，最后按存档把选中的卡片点亮。
 *
 * <p>接口不通（老版本、目录空）就当没有图片套系，手写皮肤照常用，不影响开局。
 */
async function initSkinSets() {
    cleanLegacySkinStore();
    try {
        var list = await api(SKIN_SETS_API);
        SKIN_SETS = list instanceof Array ? list : [];
    } catch (e) {
        SKIN_SETS = [];
    }
    SKIN_SETS_LOADED = true;
    injectSkinSetStyle(SKIN_SETS);
    renderSkinSetCards(SKIN_SETS);
    // 卡片画出来了再按存档点一次亮：启动时格子里还没这些卡，存的那张只挂到了 body 上
    applySkin('theme', readStore(THEME_KEY) || SKINS.theme.fallback, false);
    applySkin('desk', readStore(DESK_KEY) || SKINS.desk.fallback, false);
    applySkin('face', readStore(FACE_KEY) || SKINS.face.fallback, false);
}
