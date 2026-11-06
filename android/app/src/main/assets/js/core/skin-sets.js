/* 青岛麻将 · 图片套系（安卓版）：assets/images/skins 里有几套图，设置里就出几张卡 */

'use strict';

/* ------------------------------------------------------------------ */
/* 图片套系                                                            */
/* ------------------------------------------------------------------ */

/**
 * 套系清单接口。
 *
 * <p>本机服务扫 assets/images/skins 目录，按「套系名-部位.扩展名」分组返回，
 * 前端拿到什么就画什么 —— 以后加一套图只放文件，不用改 CSS、不用改面板、不用改联动表。
 *
 * <p>网页版是后端扫磁盘，这边是 ApiRouter 扫 assets，返回体一样，前端写法也就一样。
 */
var SKIN_SETS_API = '/api/skin-sets';

/**
 * 整套图存哪：跟另外四层一样只存一个套系名，'none' 表示不用整套
 */
var SKIN_SET_KEY = 'qingdao.mahjong.set';

/**
 * 当前清单，启动时拉一次
 */
var SKIN_SETS = [];

/**
 * 一套图里各部位退回什么底色。
 *
 * <p>图是铺在渐变上面的：万一某张图没加载出来（路径写错、文件太大被跳过），
 * 自动露出这层，页面还是完整的一套配色，不会出现白块。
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
 * 把图片地址转成能塞进 CSS 的样子。
 *
 * <p>图名允许用中文（images/skins/宫廷麻将-bg.png），原样写进 url() 各家浏览器
 * 处理不一致，统一先 encode 一次最稳。
 *
 * @param url 接口给的路径
 * @returns {string} 编码后的路径，空值给空串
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

/**
 * 拼一套图的样式。
 *
 * <p>选择器前面加了 {@code html}，是为了压过 skins.css 里按 data-theme / data-desk /
 * data-face / data-back 写的规则：两者特异性一样高的时候，谁在后面写谁生效，
 * 那样太依赖加载顺序。加一层后人手点哪套图都稳赢；退出套系（data-set=none）时
 * 旧的几层规则又原样露出来。
 *
 * <p>用的变量名跟 skins.css 里那套一模一样（--desk-art / --face-bg / --back-bg），
 * 所以套系图和手点出来的皮肤走的是同一条渲染路径。
 *
 * @param set 清单里的一项：{id, name, bg, desk, face, back}
 * @returns {string} 这一段 CSS
 */
function skinSetCss(set) {
    var sel = 'html body[data-set="' + set.id + '"]';
    var css = [];

    if (set.bg) {
        css.push(sel + '{' +
            '--text:#fdf3e2;--text-dim:#d9c8a8;--gold:#f1d193;--gold-2:#b1803d;' +
            'background:url("' + skinSetUrl(set.bg) + '") center / cover no-repeat fixed,' +
            SKIN_SET_FALLBACK.bg + ';}');
    }
    if (set.desk) {
        css.push(sel + ' .table{' +
            '--desk-core:#146b4a;--desk-mid:#0b3f2a;--desk-edge:#062318;' +
            '--desk-glow:rgba(38,160,110,.34);--desk-rim:#5b3a1d;' +
            '--desk-art:url("' + skinSetUrl(set.desk) + '"),' + SKIN_SET_FALLBACK.desk + ';' +
            '--desk-art-size:cover,cover,auto;}');
    }
    if (set.face) {
        css.push(sel + ' .tile{' +
            '--face-bg:url("' + skinSetUrl(set.face) + '") center / cover no-repeat,' +
            SKIN_SET_FALLBACK.face + ';' +
            '--face-ground:' + SKIN_SET_FALLBACK.face + ';' +
            '--face-border:#d8b56a;--face-3d:#bb9852;--face-hi:#fffdf6;}');
    }
    if (set.back) {
        // 牌背只挂成一个变量 --back-bg：牌墙、对手那排背牌、扣听扣倒的牌、飞行的摸牌
        // 都认这一个变量，挂上去四处一起换
        css.push(sel + '{--back-bg:url("' + skinSetUrl(set.back) + '") center / cover no-repeat,' +
            SKIN_SET_FALLBACK.back + ';--back-art:none;--back-edge:rgba(255,255,255,.3);}');
    }
    return css.join('\n');
}

/**
 * 把清单里每一套的样式塞进页面。
 *
 * <p>只注入一次：重名就整块换掉，避免反复打开设置把 style 越堆越多。
 * 放在 body 末尾，保证就算特异性打平也是最后一份生效。
 *
 * @param sets 清单
 */
function injectSkinSetStyle(sets) {
    var old = $('skinSetStyle');
    if (old && old.parentNode) {
        old.parentNode.removeChild(old);
    }
    if (!sets.length) {
        return;
    }
    var parts = [];
    for (var i = 0; i < sets.length; i++) {
        parts.push(skinSetCss(sets[i]));
    }
    var style = document.createElement('style');
    style.id = 'skinSetStyle';
    style.textContent = parts.join('\n');
    document.body.appendChild(style);
}

/**
 * 把套系卡片画到设置面板里。
 *
 * <p>缩略图直接拿背景那张大图缩，玩家点之前就能看到这套长什么样；
 * 一套图连背景都没有（只传了牌面）时，缩略图退回渐变，卡片照样能点。
 *
 * <p>用 DOM 接口一个个建节点，不拼 HTML 字符串：套系名允许是中文，
 * 拼字符串就得自己转义，少一处都可能在名字里出现尖括号时把面板弄坏。
 *
 * @param sets 清单
 */
function renderSkinSetGrid(sets) {
    var grid = $('skinSetGrid');
    if (!grid) {
        return;
    }
    while (grid.firstChild) {
        grid.removeChild(grid.firstChild);
    }
    if (!sets.length) {
        var empty = document.createElement('p');
        empty.className = 'hint';
        empty.textContent = '还没有图片套系。把四张图按「套系名-bg / 套系名-desk / ' +
            '套系名-face / 套系名-back」放进 assets/images/skins 目录，重新打包就会出现在这里。';
        grid.appendChild(empty);
        return;
    }
    for (var i = 0; i < sets.length; i++) {
        grid.appendChild(skinSetCard(sets[i]));
    }
}

/**
 * 造一张套系卡。
 *
 * @param set 清单里的一项
 * @returns {Element} 按钮节点，点击即换整套
 */
function skinSetCard(set) {
    var card = document.createElement('button');
    card.className = 'skin-card';
    card.type = 'button';
    card.setAttribute('data-set', set.id);

    var thumb = document.createElement('span');
    thumb.className = 'theme-thumb';
    var cover = set.bg || set.desk || set.face || set.back;
    if (cover) {
        thumb.style.background = 'url("' + skinSetUrl(cover) + '") center 40% / cover no-repeat,' +
            'linear-gradient(180deg, #1b4a5e, #0a1f2b)';
    }

    var label = document.createElement('span');
    label.textContent = set.name || set.id;

    card.appendChild(thumb);
    card.appendChild(label);
    card.addEventListener('click', function () {
        applySkinSet(set.id);
    });
    return card;
}

/**
 * 换一整张套系。
 *
 * <p>只记一个套系名，挂到 body 的 data-set 上；具体每一层长什么样由注入的 CSS 决定，
 * 所以清单里有新套系时这里一行都不用改。
 *
 * <p>清单里没有这个名字（图被删了、存档是别的版本留下的）就当作不用整套：
 * 挂一个断掉的 data-set 只会让页面看着像坏了。清单还没拉回来时不校验，
 * 免得开机那一下把玩家存好的选择抹成 none。
 *
 * @param id    套系名，'none' 表示不用整套
 * @param persist 传 false 表示只是恢复存档，不回写服务端
 */
function applySkinSet(id, persist) {
    var value = id && id !== 'none' ? id : 'none';
    if (value !== 'none' && SKIN_SETS.length) {
        var found = false;
        for (var i = 0; i < SKIN_SETS.length; i++) {
            if (SKIN_SETS[i].id === value) {
                found = true;
                break;
            }
        }
        if (!found) {
            value = 'none';
        }
    }
    document.body.setAttribute('data-set', value);
    writeStore(SKIN_SET_KEY, value);
    syncSkinSetCards();
    if (persist !== false && typeof saveSkinsToServer === 'function') {
        saveSkinsToServer();
    }
}

/**
 * 点亮「整套图」里当前生效的那张卡。
 *
 * <p>判据只看 body 上的 data-set：玩家去「桌面」「牌面」单点了某一层，
 * bindSkinGrids 会顺手把套系退掉，卡片自然就灭了 —— 不会亮着却只换了一半。
 */
function syncSkinSetCards() {
    var cards = document.querySelectorAll('#skinSetGrid .skin-card');
    if (!cards.length) {
        return;
    }
    var current = document.body.getAttribute('data-set') || 'none';
    for (var i = 0; i < cards.length; i++) {
        cards[i].classList.toggle('active', cards[i].getAttribute('data-set') === current);
    }
}

/**
 * 拉清单、注入样式、画卡片，最后把玩家上次选的那套点亮。
 *
 * <p>接口不通（老版本、目录空）就当没有图片套系：设置里显示一行提示，
 * 其余几层皮肤照常用，不影响开局。
 */
async function initSkinSets() {
    try {
        var list = await api(SKIN_SETS_API);
        SKIN_SETS = list instanceof Array ? list : [];
    } catch (e) {
        SKIN_SETS = [];
    }
    injectSkinSetStyle(SKIN_SETS);
    renderSkinSetGrid(SKIN_SETS);
    // 卡片画出来了再点一次亮：启动时卡片还是空的，存的那套只挂到了 body 上
    applySkinSet(readStore(SKIN_SET_KEY) || 'none', false);
}
