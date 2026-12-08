/* 青岛麻将 · 牌面：牌图切位、居中、单张牌与副露的 HTML 片段 */
'use strict';

/* ------------------------------------------------------------------ */
/* 牌面：使用 images/tiles/{code}.png（由整版牌面图切好的单张透明图）    */
/* ------------------------------------------------------------------ */

var FONT = "KaiTi,STKaiti,'楷体','Songti SC',SimSun,serif";
var CN = ['一', '二', '三', '四', '五', '六', '七', '八', '九'];
var HONOR = ['东', '南', '西', '北', '中', '发', '白'];

/** 花牌没有切图，用文字牌面兜底 */
function flowerFace(code) {
    var isSpring = code === 34;
    var color = isSpring ? '#b23a2c' : '#1a7245';
    var ch = isSpring ? '春' : '夏';
    return '<svg class="face" viewBox="0 0 64 88">'
        + '<text x="32" y="56" font-size="40" text-anchor="middle" fill="' + color + '"'
        + ' font-family="' + FONT + '">' + ch + '</text>'
        + '<circle cx="32" cy="70" r="3" fill="' + color + '" opacity=".5"/>'
        + '<circle cx="21" cy="64" r="2" fill="' + color + '" opacity=".4"/>'
        + '<circle cx="43" cy="64" r="2" fill="' + color + '" opacity=".4"/></svg>';
}

/**
 * 花牌切图单独带一个版本参数。
 * 旧版包里没有这两个文件，那一版请求 images/tiles/34.png 收到的是 404，
 * WebView 把这条失败结果缓存住了：后来图补进包里，同一个 URL 还是先命中旧 404，
 * 牌面就一直是空的。换个 URL 才能绕开那条记录。
 */
var FLOWER_SRC = {
    34: 'images/tiles/34.png?v=7',
    35: 'images/tiles/35.png?v=7'
};

/**
 * 花牌图加载失败：先带清缓存参数重试两次，还是不行才退回文字牌面。
 * 注意别用 `this.outerHTML=...` 直接换掉 img —— 手牌那块 DOM 有「内容没变就不重画」
 * 的缓存，一旦 img 被换成 SVG，HTML 字符串没变就永远不再重画，牌面就卡在兜底图上不走了。
 */
/** 已经彻底加载不出来的花牌：记住它，之后直接画文字兜底，不再反复请求 */
var FLOWER_FAILED = {};

function flowerImgError(img, code) {
    var parsedNumber = parseInt(img.getAttribute('data-retry') || '0', 10);
    if (parsedNumber < 2) {
        img.setAttribute('data-retry', String(parsedNumber + 1));
        img.src = (FLOWER_SRC[code] || faceSrc(code)) + '&r=' + (parsedNumber + 1);
        return;
    }
    FLOWER_FAILED[code] = true;
    if (img.parentNode) {
        img.parentNode.innerHTML = flowerFace(code);
    }
    if (typeof invalidateHandCache === 'function') {
        invalidateHandCache();
    }
}

/**
 * 牌面切图的内容左右留白并不一致（条子、筒子明显偏左），直接用会看着歪。
 * 这里一次性把每张图的图案平移到画布正中，结果缓存在 FACE_SRC 里。
 */
var FACE_SRC = {};

function faceSrc(code) {
    // 牌面图重新居中过，带个版本参数绕开 WebView 里缓存的旧图
    return FACE_SRC[code] || ('images/tiles/' + code + '.png?v=2');
}

function faceHTML(code) {
    if (code >= 34) {
        // 花牌也有切图了（34 春、35 夏，跟其它牌一样是 images/tiles 下的单张图）；
        // 图万一没加载出来才退回文字牌面，免得牌面空成一块底色
        if (FLOWER_FAILED[code]) {
            return flowerFace(code);
        }
        return '<img class="face" src="' + (FLOWER_SRC[code] || faceSrc(code)) + '" alt="' + tileName(code)
            + '" draggable="false" onerror="flowerImgError(this,' + code + ')">';
    }
    return '<img class="face" src="' + faceSrc(code) + '" alt="' + tileName(code)
        + '" draggable="false">';
}

/**
 * 个别牌按内容框居中后看着还是偏：一条（幺鸡）的鸟身重心在左上，边框又压不住，
 * 自动居中算出来的位置偏左上，这里按牌码再补一点（单位是原图像素）。
 */
var FACE_NUDGE = {
    9: { x: 6, y: 6 }
};

/** 找出图片里非透明、非纯白的范围，把图案整体挪到正中；本来居中就返回 null */
function centeredFace(code, img) {
    var imageWidth = img.naturalWidth;
    var imageHeight = img.naturalHeight;
    if (!imageWidth || !imageHeight) {
        return null;
    }
    // 先用一半尺寸探一遍像素：全尺寸扫太慢，挪动量按比例还原就够了
    var sampleWidth = Math.max(8, Math.round(imageWidth / 2));
    var sampleHeight = Math.max(8, Math.round(imageHeight / 2));
    var probe = document.createElement('canvas');
    probe.width = sampleWidth;
    probe.height = sampleHeight;
    var probeCtx = probe.getContext('2d');
    probeCtx.drawImage(img, 0, 0, sampleWidth, sampleHeight);
    var data;
    try {
        data = probeCtx.getImageData(0, 0, sampleWidth, sampleHeight).data;
    } catch (err) {
        return null;
    }
    // 在探针图里圈出有内容的最小矩形
    var minX = sampleWidth, maxX = -1, minY = sampleHeight, maxY = -1;
    for (var rowIndex = 0; rowIndex < sampleHeight; rowIndex++) {
        for (var columnIndex = 0; columnIndex < sampleWidth; columnIndex++) {
            var pixelIndex = (rowIndex * sampleWidth + columnIndex) * 4;
            if (data[pixelIndex + 3] < 16) {
                continue;   // 全透明
            }
            if (data[pixelIndex] > 246 && data[pixelIndex + 1] > 246 && data[pixelIndex + 2] > 246) {
                continue;   // 纯白
            }
            if (columnIndex < minX) { minX = columnIndex; }
            if (columnIndex > maxX) { maxX = columnIndex; }
            if (rowIndex < minY) { minY = rowIndex; }
            if (rowIndex > maxY) { maxY = rowIndex; }
        }
    }
    if (maxX < minX || maxY < minY) {
        return null;
    }
    // 内容中心与图心的偏差，按「原图/探针」的比例还原到原图尺度
    var offsetX = (minX + maxX + 1) * (imageWidth / sampleWidth) / 2 - imageWidth / 2;
    var offsetY = (minY + maxY + 1) * (imageHeight / sampleHeight) / 2 - imageHeight / 2;
    // 手动补偿：正的 x/y 表示把图案往右下挪
    var nudge = FACE_NUDGE[code];
    if (nudge) {
        offsetX -= nudge.x;
        offsetY -= nudge.y;
    }
    if (Math.abs(offsetX) < 1 && Math.abs(offsetY) < 1) {
        return null;   // 本来就居中，不用重画
    }
    var out = document.createElement('canvas');
    out.width = imageWidth;
    out.height = imageHeight;
    out.getContext('2d').drawImage(img, -Math.round(offsetX), -Math.round(offsetY));
    return out.toDataURL('image/png');
}

/** 预计算 34 张牌面，算完把桌面上已经画出来的牌换成居中版 */
function prepareFaces() {
    var codes = [];
    for (var index = 0; index < 34; index++) {
        codes.push(index);
    }
    var done = 0;
    function step() {
        done += 1;
        if (done === codes.length) {
            repaintFaces();
        }
    }
    codes.forEach(function (code) {
        var img = new Image();
        img.onload = function () {
            var url = centeredFace(code, img);
            if (url) {
                FACE_SRC[code] = url;
            }
            step();
        };
        img.onerror = step;
        img.src = 'images/tiles/' + code + '.png?v=2';
    });
}

/** 牌面换成居中版后，重画所有用到牌图的地方（不动骰子、不动提示） */
function repaintFaces() {
    var view = S.view;
    if (!view || view.phase === 'WAITING') {
        return;
    }
    renderWalls(view);
    renderHand(view);
    renderRivers(view);
    // 侧栏那套 renderMeldSides 是老布局（2.0.167 已整段删掉），它会把 renderOpp 画好的 meldLeft/meldRight
    // 改写成「上家+我」，牌面预计算完那一拍桌上会闪一下错位，别调它
    renderHunPile(view);
    var meSeat = view.mySeat || 0;
    renderOpp($('oppTop'), playerBySeat(view, (meSeat + 2) % 4), view, view.currentSeat === (meSeat + 2) % 4);
    renderOpp($('oppLeft'), playerBySeat(view, (meSeat + 3) % 4), view, view.currentSeat === (meSeat + 3) % 4);
    renderOpp($('oppRight'), playerBySeat(view, (meSeat + 1) % 4), view, view.currentSeat === (meSeat + 1) % 4);
}

function tileHTML(code, opts) {
    opts = opts || {};
    var cls = ['tile'];
    if (opts.size) {
        cls.push(opts.size);
    }
    if (opts.cls) {
        cls.push(opts.cls);
    }
    if (S.view && S.view.hunCode === code) {
        cls.push('hun');
    }
    var attrs = ' data-code="' + code + '"';
    if (opts.id !== undefined && opts.id !== null) {
        attrs += ' data-id="' + opts.id + '"';
    }
    if (opts.title) {
        attrs += ' title="' + opts.title + '"';
    }
    if (opts.attrs) {
        attrs += opts.attrs;
    }
    return '<div class="' + cls.join(' ') + '"' + attrs + '>' + faceHTML(code) + '</div>';
}

function tilesHTML(list, opts) {
    var html = '';
    for (var index = 0; index < (list || []).length; index++) {
        html += tileHTML(list[index].code, {size: opts && opts.size});
    }
    return html;
}

/**
 * 门前亮着的花牌：扭出去的都在这儿（已经算过分）。
 * 还没扭的花牌就留在手牌里，不再单独摆一趟——它本来就是手上的一张牌。
 */
function flowerTilesHTML(p, size) {
    var out = (p && p.flowersOut) || [];
    var html = '';
    for (var index = 0; index < out.length; index++) {
        html += tileHTML(out[index].code, {size: size});
    }
    return html;
}

function flowersHTML(p, size) {
    var html = flowerTilesHTML(p, size);
    return html ? '<div class="flower-row">' + html + '</div>' : '';
}

/** 扭牌（东西南北、鸡东南、中发白）：侧栏里跟扭花并成一行 */
function isNiuMeld(m) {
    return !!m && (m.type === 'NIU_WIND' || m.type === 'NIU_JI_DONG_NAN' || m.type === 'NIU_ZFB');
}

/**
 * 副露里那张「别人给的牌」翻成牌背扣在最左、中间还是最右，代表是谁给的：
 * 上家给的放左边、对家给的放中间、下家给的放右边——这张牌扣向谁，以后开杠就由谁掏那 1 分。
 * 暗杠是自己摸的四张、扭牌是手里凑的，都没有来路，返回 -1 不扣。
 */
function meldLayIndex(m, seat) {
    if (!m || !m.tiles || m.tiles.length < 3) {
        return -1;
    }
    // 吃是顺子，牌得按点数排，不挪、也不横（横一张会看着像次序乱了）
    if (m.type !== 'PENG' && m.type !== 'MING_GANG' && m.type !== 'BU_GANG') {
        return -1;
    }
    if (typeof seat !== 'number' || typeof m.fromSeat !== 'number' || m.fromSeat < 0) {
        return -1;
    }
    var rel = (m.fromSeat - seat + 4) % 4;   // 1 下家、2 对家、3 上家
    if (rel === 3) {
        return 0;
    }
    if (rel === 2) {
        return 1;
    }
    if (m.type === 'BU_GANG') {
        // 续杠 = 碰的三张 + 自己补的第四张，横着的那张还在碰时那个位置（第三位），补的那张排最后
        return 2;
    }
    if (rel === 1) {
        return m.tiles.length - 1;
    }
    return -1;
}

/** 副露：吃、碰、杠、扭。seat 是这副露属于谁，用来把「谁给的那张」摆到对应的一头。
 *  fresh 是「从第几组开始是这一帧新添的」，新添的组播一下落桌动画。 */
function meldsHTML(melds, size, seat, fresh) {
    var html = '';
    var from = typeof fresh === 'number' ? fresh : (melds || []).length;
    for (var meldIndex = 0; meldIndex < (melds || []).length; meldIndex++) {
        var meld = melds[meldIndex];
        var isNiu = isNiuMeld(meld);
        var tag = isNiu
            ? '<span class="tag">扭</span>'
            : (meld.type === 'AN_GANG' ? '<span class="tag">暗</span>' : '');
        var lay = meldLayIndex(meld, seat);
        // 扭的副露张数没谱，允许换行；自己的副露在手牌上方整行摊开，不会再被侧栏裁掉
        html += '<div class="meld' + (isNiu ? ' niu' : '') + (meldIndex >= from ? ' fresh' : '') + '">' + tag;
        for (var tileIndex = 0; tileIndex < meld.tiles.length; tileIndex++) {
            // 别人给的那张不躺倒，直接扣成牌背：位置本身就能说明是谁给的，也不挡旁边的牌
            html += tileHTML(meld.tiles[tileIndex].code, {
                size: size, cls: tileIndex === lay ? 'face-down' : ''
            });
        }
        html += '</div>';
    }
    return html;
}

var NAME_CACHE = {};

function tileName(code) {
    if (NAME_CACHE[code]) {
        return NAME_CACHE[code];
    }
    var suits = ['万', '条', '筒'];
    var name;
    if (code < 27) {
        name = (code % 9 + 1) + suits[Math.floor(code / 9)];
    } else if (code < 34) {
        name = HONOR[code - 27];
    } else {
        name = code === 34 ? '春' : '夏';
    }
    NAME_CACHE[code] = name;
    return name;
}
