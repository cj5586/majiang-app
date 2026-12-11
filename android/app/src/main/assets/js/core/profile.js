/* 青岛麻将 · 玩家档案：头像、VIP、身份、荣誉称号 */
'use strict';

/* 头像、VIP、身份、称号都存服务端一份：换端口、清缓存也不会丢 */
var PROFILE_API = '/api/local/profile';

/* 内置头像：全部用 emoji，不额外下图片，飞机上、断网时也能显示。
   第一个是默认的麻将牌（红中），没选过头像的玩家就用它 */
var AVATARS = [
    {id: 'a1', face: '\uD83C\uDC04'},
    {id: 'a2', face: '\uD83D\uDC2F'},
    {id: 'a3', face: '\uD83D\uDC3C'},
    {id: 'a4', face: '\uD83E\uDD8A'},
    {id: 'a5', face: '\uD83D\uDC09'},
    {id: 'a6', face: '\uD83D\uDC27'},
    {id: 'a7', face: '\uD83D\uDC31'},
    {id: 'a8', face: '\uD83E\uDD81'},
    {id: 'a9', face: '\uD83D\uDC30'},
    {id: 'a10', face: '\uD83D\uDC28'},
    {id: 'a11', face: '\uD83D\uDC35'},
    {id: 'a12', face: '\uD83D\uDC37'}
];

/** 自定义头像统一裁成这个边长（像素），存服务端也就是一个几十 KB 的 data URL */
var AVATAR_SIZE = 48;

/* 积分门槛与身份名，跟服务端 ProfileController 保持一致 */
var IDENTITY_STEPS = [
    {need: 0, name: '白丁'},
    {need: 100, name: '童生'},
    {need: 300, name: '秀才'},
    {need: 800, name: '举人'},
    {need: 2000, name: '贡士'},
    {need: 5000, name: '进士'},
    {need: 10000, name: '探花'},
    {need: 20000, name: '榜眼'},
    {need: 50000, name: '状元'}
];

/* VIP 门槛（累计实付元），跟服务端保持一致，用来提示「再充多少升级」 */
var VIP_STEPS = [100, 300, 600, 1000, 2000, 5000, 10000, 20000, 50000, 100000];

/**
 * 荣誉称号：按场次和胜率解锁，达成之后可以领取并佩戴。
 *
 * <p>need 收的是战绩统计，返回 true 表示已达成。
 */
var TITLES = [
    {id: '初来乍到', name: '初来乍到', desc: '默认称号', need: function () {
        return true;
    }},
    {id: '麻坛新秀', name: '麻坛新秀', desc: '完成 10 场对局', need: function (s) {
        return s.played >= 10;
    }},
    {id: '快枪手', name: '快枪手', desc: '完成 20 场对局', need: function (s) {
        return s.played >= 20;
    }},
    {id: '牌桌老手', name: '牌桌老手', desc: '完成 50 场对局', need: function (s) {
        return s.played >= 50;
    }},
    {id: '常胜将军', name: '常胜将军', desc: '胜率 50% 且完成 20 场', need: function (s) {
        return s.played >= 20 && s.winRate >= 0.5;
    }},
    {id: '雀圣', name: '雀圣', desc: '胜率 60% 且完成 30 场', need: function (s) {
        return s.played >= 30 && s.winRate >= 0.6;
    }},
    {id: '雀神', name: '雀神', desc: '胜率 70% 且完成 50 场', need: function (s) {
        return s.played >= 50 && s.winRate >= 0.7;
    }}
];

/* 当前档案：data 是服务端返回的那份 */
var PROFILE = {data: null, name: ''};

/** 当前昵称：优先用全局 S.playerName / 本地档案，其次读输入框 */
function profileName() {
    var name = '';
    if (typeof walletPlayerName === 'function') {
        name = walletPlayerName();
    }
    name = name || (S && S.playerName) || ($('inputName') && $('inputName').value) || '';
    return (name || '玩家').trim() || '玩家';
}

/** 按头像 id 找 emoji，找不到退回第一个 */
function avatarFace(id) {
    for (var index = 0; index < AVATARS.length; index++) {
        if (AVATARS[index].id === id) {
            return AVATARS[index].face;
        }
    }
    return AVATARS[0].face;
}

/** 自定义头像（data URL）就返回图片地址，内置 emoji 返回空串 */
function avatarImageSrc(id) {
    var value = String(id || '');
    if (value.indexOf('data:image/') === 0) {
        return value;
    }
    if (value.indexOf('img:') === 0) {
        return value.slice(4);
    }
    return '';
}

/** 头像 HTML：自定义图片就是一张 48×48 的圆图，内置头像还是 emoji 字 */
function avatarHTML(id, cls) {
    var src = avatarImageSrc(id);
    if (src) {
        return '<img class="avatar-img' + (cls ? ' ' + cls : '') + '" src="' + src + '" alt="">';
    }
    return '<span class="avatar-emoji' + (cls ? ' ' + cls : '') + '">' + avatarFace(id) + '</span>';
}

/** 裁剪预览框的边长（画布内部分辨率），导出时再统一缩到 48×48 */
var AVATAR_CROP_STAGE = 264;
/** 当前正在调整的裁剪状态：图片、回调、缩放和偏移 */
var avatarCropState = null;

/**
 * 从相册读一张图，弹出裁剪框让玩家自己缩放、拖动，确认后才缩到 48×48。
 *
 * @param {File} file 选中的图片
 * @param {function(string)} cb 回调收到裁剪后的 data URL（取消时不回调）
 */
function cropAvatarFile(file, cb) {
    var reader = new FileReader();
    reader.onload = function () {
        var img = new Image();
        img.onload = function () {
            openAvatarCrop(img, cb);
        };
        img.onerror = function () {
            toast('读不出这张图片，换一张试试');
        };
        img.src = reader.result;
    };
    reader.onerror = function () {
        toast('读不出这张图片，换一张试试');
    };
    reader.readAsDataURL(file);
}

/** 打开裁剪浮层：把选中的原图放进去，等玩家拖位置、拉缩放 */
function openAvatarCrop(img, cb) {
    var overlay = $('avatarCrop');
    if (!overlay) {
        overlay = document.createElement('div');
        overlay.id = 'avatarCrop';
        overlay.className = 'avatar-crop hidden';
        overlay.innerHTML = '<div class="avatar-crop-card">'
            + '<div class="avatar-crop-head">调整头像</div>'
            + '<div class="avatar-crop-stage">'
            + '<canvas id="avatarCropCanvas" width="' + AVATAR_CROP_STAGE + '" height="' + AVATAR_CROP_STAGE + '"></canvas>'
            + '<span class="avatar-crop-ring"></span>'
            + '</div>'
            + '<input type="range" id="avatarCropZoom" class="avatar-crop-zoom" min="100" max="300" value="100">'
            + '<p class="avatar-crop-hint">拖动图片调整位置，滑动滑块缩放</p>'
            + '<div class="avatar-crop-actions">'
            + '<button type="button" class="btn ghost" data-crop-action="cancel">取消</button>'
            + '<button type="button" class="btn gold" data-crop-action="ok">用这张</button>'
            + '</div>'
            + '</div>';
        document.body.appendChild(overlay);
        bindAvatarCropEvents(overlay);
    }
    avatarCropState = {
        img: img,
        cb: cb,
        zoom: 1,
        dx: 0,
        dy: 0,
        dragging: false,
        lastX: 0,
        lastY: 0
    };
    var slider = $('avatarCropZoom');
    if (slider) {
        slider.value = '100';
    }
    overlay.classList.remove('hidden');
    drawAvatarCrop();
}

/** 裁剪浮层上的一次性事件绑定（只绑一次，后面复用同一个节点） */
function bindAvatarCropEvents(overlay) {
    var slider = $('avatarCropZoom');
    if (slider) {
        slider.addEventListener('input', function () {
            if (!avatarCropState) {
                return;
            }
            avatarCropState.zoom = Math.max(1, Math.min(3, (parseInt(slider.value, 10) || 100) / 100));
            drawAvatarCrop();
        });
    }
    var canvas = $('avatarCropCanvas');
    if (canvas) {
        canvas.addEventListener('pointerdown', function (e) {
            if (!avatarCropState) {
                return;
            }
            avatarCropState.dragging = true;
            avatarCropState.lastX = e.clientX;
            avatarCropState.lastY = e.clientY;
            try {
                canvas.setPointerCapture(e.pointerId);
            } catch (err) {
                // 老内核没有 pointer capture，靠 pointermove 也能拖
            }
        });
        canvas.addEventListener('pointermove', function (e) {
            var st = avatarCropState;
            if (!st || !st.dragging) {
                return;
            }
            // 画布 CSS 尺寸可能和内部像素不同，按比例换成画布坐标
            var scale = AVATAR_CROP_STAGE / (canvas.clientWidth || AVATAR_CROP_STAGE);
            st.dx += (e.clientX - st.lastX) * scale;
            st.dy += (e.clientY - st.lastY) * scale;
            st.lastX = e.clientX;
            st.lastY = e.clientY;
            drawAvatarCrop();
            e.preventDefault();
        });
        function endDrag() {
            if (avatarCropState) {
                avatarCropState.dragging = false;
            }
        }
        canvas.addEventListener('pointerup', endDrag);
        canvas.addEventListener('pointercancel', endDrag);
    }
    overlay.addEventListener('click', function (e) {
        var btn = e.target.closest ? e.target.closest('[data-crop-action]') : null;
        if (!btn) {
            return;
        }
        if (btn.getAttribute('data-crop-action') === 'ok') {
            confirmAvatarCrop();
        } else {
            closeAvatarCrop();
        }
    });
}

/** 把预览画布上的画面画出来：图片始终铺满正方形，偏移量限制在不露底 */
function drawAvatarCrop() {
    var st = avatarCropState;
    var canvas = $('avatarCropCanvas');
    if (!st || !canvas) {
        return;
    }
    var stage = AVATAR_CROP_STAGE;
    var iw = st.img.width || 1;
    var ih = st.img.height || 1;
    // 先按「短边铺满」算出基准比例，再乘玩家拉的缩放
    var cover = Math.max(stage / iw, stage / ih) * st.zoom;
    var dw = iw * cover;
    var dh = ih * cover;
    var maxX = Math.max(0, (dw - stage) / 2);
    var maxY = Math.max(0, (dh - stage) / 2);
    st.dx = Math.max(-maxX, Math.min(maxX, st.dx));
    st.dy = Math.max(-maxY, Math.min(maxY, st.dy));
    var ctx = canvas.getContext('2d');
    ctx.clearRect(0, 0, stage, stage);
    ctx.drawImage(st.img, (stage - dw) / 2 + st.dx, (stage - dh) / 2 + st.dy, dw, dh);
}

/** 确认裁剪：把预览画布缩到 48×48 存成 JPEG，再交给回调 */
function confirmAvatarCrop() {
    var st = avatarCropState;
    var preview = $('avatarCropCanvas');
    if (!st || !preview) {
        return;
    }
    try {
        var out = document.createElement('canvas');
        out.width = AVATAR_SIZE;
        out.height = AVATAR_SIZE;
        var ctx = out.getContext('2d');
        if (ctx.imageSmoothingQuality) {
            ctx.imageSmoothingQuality = 'high';
        }
        // 预览已经是正方形画面，直接等比缩到目标规格
        ctx.drawImage(preview, 0, 0, AVATAR_SIZE, AVATAR_SIZE);
        var dataUrl = out.toDataURL('image/jpeg', 0.86);
        var cb = st.cb;
        closeAvatarCrop();
        if (cb) {
            cb(dataUrl);
        }
    } catch (e) {
        toast('这张图片处理失败，换一张试试');
    }
}

/** 关掉裁剪浮层（取消时不回调，页面保持原头像） */
function closeAvatarCrop() {
    var overlay = $('avatarCrop');
    if (overlay) {
        overlay.classList.add('hidden');
    }
    avatarCropState = null;
}

/** 打开系统的图片库，选完裁成 48×48 当头像 */
function pickAvatarImage() {
    var input = $('avatarFile');
    if (!input) {
        input = document.createElement('input');
        input.type = 'file';
        input.accept = 'image/*';
        input.id = 'avatarFile';
        input.style.display = 'none';
        document.body.appendChild(input);
        input.addEventListener('change', function () {
            var file = input.files && input.files[0];
            // 清掉选中值：同一张图再选一次也要能触发 change
            input.value = '';
            if (!file) {
                return;
            }
            cropAvatarFile(file, function (dataUrl) {
                if (dataUrl) {
                    var grid = $('avatarGrid');
                    if (grid) {
                        grid.classList.add('hidden');
                    }
                    savePlayerProfile({avatar: dataUrl}, '头像已更换');
                }
            });
        });
    }
    input.click();
}

/** 当前称号名：没设过就是「初来乍到」 */
function currentTitle() {
    var data = PROFILE.data || {};
    return data.title || '初来乍到';
}

/**
 * 上报给房间的档案摘要（BUG-073）：头像引用 / 称号 / VIP。
 *
 * <p>房间状态是 380ms 一帧的，头像只发内置 id，自定义头像由服务端换成
 * {@code blob:avN} 短引用，别人第一次见到时再单独取一次图。
 *
 * @returns {{avatar:string,title:string,vip:number}}
 */
function myProfileBrief() {
    var value = PROFILE.data || {};
    return {
        avatar: value.avatar || 'a1',
        title: value.title || '',
        vip: value.vip || 0
    };
}

/**
 * 战绩统计：累计总局、累计胜场、胜率。
 *
 * <p>BUG-080：以前拿 loadHistory 的条数当总局，而它固定只留 50 条，
 * 打满 50 局以后「总局」就再也不长了，胜率实际只是「最近 ≤50 局」。
 * 现在走 /api/local/history/summary 的累计值（服务端单独记，不受展示上限影响），
 * 服务端不通才退回按本地这 50 条算，并把窗口标出来。
 *
 * @returns {Promise<{played:number,wins:number,winRate:number,recentPlayed:number,recentWins:number,cumulative:boolean}>}
 */
async function profileStats() {
    if (typeof loadHistorySummary === 'function') {
        return await loadHistorySummary();
    }
    var list = [];
    try {
        list = await loadHistory();
    } catch (e) {
        list = [];
    }
    list = list || [];
    var played = list.length;
    var wins = 0;
    for (var index = 0; index < played; index++) {
        if (typeof histWin === 'function' ? histWin(list[index]) : false) { wins++; }
    }
    return {
        played: played, wins: wins, winRate: played ? wins / played : 0,
        recentPlayed: played, recentWins: wins, cumulative: false
    };
}

/**
 * 从服务端拉档案（同时把身份、VIP、积分带回来）。
 *
 * @param {boolean} quiet 静默刷新，不弹提示
 */
async function loadPlayerProfile(quiet) {
    var name = profileName();
    try {
        var data = await api(PROFILE_API + '?playerName=' + encodeURIComponent(name));
        PROFILE.data = data || null;
        PROFILE.name = name;
    } catch (e) {
        if (!PROFILE.data) {
            PROFILE.data = {
                playerName: name, avatar: 'a1', title: '', vip: 0,
                points: 0, identity: '白丁', rechargeYuan: 0
            };
            PROFILE.name = name;
        }
        if (!quiet) {
            toast('档案同步失败，先用本机显示');
        }
    }
    renderProfileCard();
    renderHomeChip();
    return PROFILE.data;
}

/** 保存档案：只提交要改的字段，存完以服务端返回为准重画 */
async function savePlayerProfile(patch, tip) {
    var body = {playerName: profileName()};
    if (patch.avatar) {
        body.avatar = patch.avatar;
    }
    if (patch.title !== undefined) {
        body.title = patch.title;
    }
    try {
        var data = await api(PROFILE_API, {body: body});
        if (data) {
            PROFILE.data = data;
        }
    } catch (e) {
        toast('保存失败，请稍后再试');
        return;
    }
    renderProfileCard();
    renderHomeChip();
    if (tip) {
        toast(tip);
    }
}

/** 画玩家 tab 里那张档案卡 */
function renderProfileCard() {
    var el = $('profileAvatar');
    if (!el) {
        return;
    }
    var data = PROFILE.data || {};
    var points = data.points || 0;
    var vip = data.vip || 0;
    el.innerHTML = avatarHTML(data.avatar);
    // 昵称：DOM 里那个 id 是 stProfName（profileName 是牌桌右上角那颗小胶囊），
    // 以前只找 profileName，档案卡上就一直钉着模板里的「玩家」，后面还挂着个占位的「-」
    var nameEl = $('profileName') || $('stProfName');
    if (nameEl) {
        nameEl.textContent = profileName();
    }
    $('profileVip').textContent = vip > 0 ? ('VIP' + vip) : 'VIP0';
    $('profileVip').className = 'tag-vip' + (vip > 0 ? ' on' : '');
    $('profileIdentity').textContent = data.identity || '白丁';
    $('profilePoints').textContent = pointsLine(points, data.rechargeYuan || 0);
    var titleEl = $('profileTitle');
    if (titleEl) {
        titleEl.textContent = currentTitle();
    }
    fillProfileStats();
}

/**
 * 玩家卡上那三个数：牌局分、总局、胜率。
 *
 * <p>BUG-079：这一格以前标签写「积分」，跟下面身份行那个「积分 X · 再 N 分升白丁」
 * 撞名——一个是本机账本里的牌局分（跟首页右上角同源），一个是服务端档案的
 * 身份 / 充值积分，两个数不一样，玩家不知道该信哪个。现在这一格改叫「牌局分」，
 * 身份那行改叫「身份分」，升级提示只跟身份分走。
 *
 * <p>BUG-080：总局取累计值、胜率标明统计窗口。
 */
function fillProfileStats() {
    var scoreEl = $('stStatScore');
    var handsEl = $('stStatHands');
    var winEl = $('stStatWin');
    if (!scoreEl) {
        return;
    }
    // 先摆本机缓存的分，接口回来再覆盖
    scoreEl.textContent = String(cachedBalance());
    profileStats().then(function (s) {
        if (handsEl) {
            handsEl.textContent = String(s.played);
            handsEl.parentNode.title = s.cumulative
                ? '累计总局 ' + s.played + ' 局'
                : '只统计本机保留的最近 ' + s.played + ' 局（服务端汇总不可用）';
        }
        if (winEl) {
            winEl.textContent = Math.round(s.winRate * 100) + '%';
            // BUG-080：胜率窗口写清楚——总局是累计值，胜率按最近能看到的这一窗算
            var label = $('stStatWinLabel');
            if (label) {
                label.textContent = s.cumulative ? ('胜率 · 近' + s.recentPlayed + '局') : '近50局胜率';
            }
            winEl.title = s.cumulative
                ? '累计 ' + s.played + ' 局 / ' + s.wins + ' 胜'
                : '服务端汇总不可用，只按本机保留的战绩算';
        }
    }).catch(function () {});
    refreshWallet(true).then(function (v) {
        if (typeof v === 'number') {
            scoreEl.textContent = String(v);
        }
    }).catch(function () {});
}

/**
 * 身份分 / VIP 的下一档提示，让玩家知道再攒多少能升。
 *
 * <p>BUG-079：这里以前也叫「积分」，跟卡上那格牌局分撞名。改叫「身份分」，
 * 并写明它跟牌局输赢无关（只有充值和身份成长会动），别再让人以为打牌能升级。
 */
function pointsLine(points, rechargeYuan) {
    var text = '身份分 ' + points;
    for (var identityIndex = 0; identityIndex < IDENTITY_STEPS.length; identityIndex++) {
        if (points < IDENTITY_STEPS[identityIndex].need) {
            text += ' · 再 ' + (IDENTITY_STEPS[identityIndex].need - points) + ' 分升' + IDENTITY_STEPS[identityIndex].name;
            break;
        }
    }
    for (var vipIndex = 0; vipIndex < VIP_STEPS.length; vipIndex++) {
        if (rechargeYuan < VIP_STEPS[vipIndex]) {
            text += ' · 再充 ' + (VIP_STEPS[vipIndex] - rechargeYuan) + ' 元升 VIP' + (vipIndex + 1);
            break;
        }
    }
    return text;
}

/** 首页顶栏的小头像 + 昵称 */
function renderHomeChip() {
    var face = $('homeAvatar');
    if (face) {
        face.innerHTML = avatarHTML((PROFILE.data || {}).avatar);
    }
    var name = $('homePlayerName');
    if (name) {
        name.textContent = profileName();
    }
}

/** 打开 / 收起头像选择 */
function toggleAvatarGrid() {
    var grid = $('avatarGrid');
    var list = $('titleList');
    if (!grid) {
        return;
    }
    if (list) {
        list.classList.add('hidden');
    }
    var showGrid = grid.classList.contains('hidden');
    if (!showGrid) {
        grid.classList.add('hidden');
        return;
    }
    var current = (PROFILE.data || {}).avatar || 'a1';
    var html = '';
    for (var index = 0; index < AVATARS.length; index++) {
        var value = AVATARS[index];
        html += '<button type="button" class="avatar-cell'
            + (value.id === current ? ' active' : '')
            + '" data-avatar="' + value.id + '">' + value.face + '</button>';
    }
    // 最后一个格子去相册选图：选完裁成 48×48，跟内置头像一样大
    html += '<button type="button" class="avatar-cell upload'
        + (avatarImageSrc(current) ? ' active' : '')
        + '" data-avatar-upload="1" title="从图片库选择">'
        + '<span class="avatar-upload-ico">＋</span><span class="avatar-upload-txt">相册</span></button>';
    grid.innerHTML = html;
    grid.classList.remove('hidden');
}

/** 打开 / 收起称号列表：已达成可领取佩戴，没达成的显示条件 */
async function toggleTitleList() {
    var list = $('titleList');
    var grid = $('avatarGrid');
    if (!list) {
        return;
    }
    if (grid) {
        grid.classList.add('hidden');
    }
    if (!list.classList.contains('hidden')) {
        list.classList.add('hidden');
        return;
    }
    var stats = await profileStats();
    var wearing = currentTitle();
    var html = '';
    for (var index = 0; index < TITLES.length; index++) {
        var value = TITLES[index];
        var unlocked = value.need(stats);
        html += '<div class="title-row' + (unlocked ? '' : ' locked') + '">'
            + '<div class="title-info"><b>' + value.name + '</b><span>' + value.desc + '</span></div>'
            + (unlocked
                ? '<button type="button" class="btn small' + (wearing === value.name ? ' ghost' : '') + '"'
                    + ' data-title="' + value.name + '"' + (wearing === value.name ? ' disabled' : '') + '>'
                    + (wearing === value.name ? '佩戴中' : '领取佩戴') + '</button>'
                : '<span class="title-lock">未达成</span>')
            + '</div>';
    }
    list.innerHTML = html;
    list.classList.remove('hidden');
}

/** 绑定档案卡上的交互；启动时调一次 */
function initProfile() {
    var pick = $('btnPickAvatar');
    if (pick) {
        pick.addEventListener('click', toggleAvatarGrid);
    }
    var titleBtn = $('btnPickTitle');
    if (titleBtn) {
        titleBtn.addEventListener('click', toggleTitleList);
    }
    var grid = $('avatarGrid');
    if (grid) {
        grid.addEventListener('click', function (e) {
            var up = e.target.closest ? e.target.closest('[data-avatar-upload]') : null;
            if (up) {
                pickAvatarImage();
                return;
            }
            var cell = e.target.closest ? e.target.closest('[data-avatar]') : null;
            if (!cell) {
                return;
            }
            savePlayerProfile({avatar: cell.getAttribute('data-avatar')}, '头像已更换');
            grid.classList.add('hidden');
        });
    }
    var list = $('titleList');
    if (list) {
        list.addEventListener('click', function (e) {
            var btn = e.target.closest ? e.target.closest('[data-title]') : null;
            if (!btn || btn.disabled) {
                return;
            }
            savePlayerProfile({title: btn.getAttribute('data-title')}, '称号已更换');
            list.classList.add('hidden');
        });
    }
    var chip = $('btnOpenProfile');
    if (chip) {
        chip.addEventListener('click', function () {
            show($('settingsModal'));
            switchSettingsTab('player');
            loadPlayerProfile(true);
        });
    }
    // 昵称修改：默认禁用，点小铅笔才能改；失焦自动保存并锁回去
    var nameInput = $('inputName');
    var editBtn = $('btnEditName');
    var nameField = nameInput ? nameInput.parentElement : null;
    function enterNameEdit() {
        if (!nameInput) return;
        nameInput.disabled = false;
        if (nameField) nameField.classList.add('editing');
        if (editBtn) editBtn.textContent = '✓';
        setTimeout(function () {
            nameInput.focus();
            nameInput.select();
        }, 0);
    }
    function exitNameEdit() {
        if (!nameInput) return;
        nameInput.disabled = true;
        if (nameField) nameField.classList.remove('editing');
        if (editBtn) editBtn.textContent = '✎';
    }
    if (editBtn) {
        editBtn.addEventListener('click', function () {
            if (nameInput && !nameInput.disabled) {
                exitNameEdit();
                // 手动触发 change 保存
                var ev = new Event('change', {bubbles: true});
                nameInput.dispatchEvent(ev);
            } else {
                enterNameEdit();
            }
        });
    }
    if (nameInput) {
        nameInput.addEventListener('blur', function () {
            if (!nameInput.disabled) {
                exitNameEdit();
            }
        });
        nameInput.addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                e.preventDefault();
                nameInput.blur();
            }
            if (e.key === 'Escape') {
                e.preventDefault();
                exitNameEdit();
            }
        });
        nameInput.addEventListener('change', function () {
            var value = (nameInput.value || '').trim();
            nameInput.value = value.slice(0, 8);
            loadPlayerProfile(true);
        });
    }
    loadPlayerProfile(true);
}
