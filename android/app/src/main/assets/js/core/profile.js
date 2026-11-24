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
    for (var i = 0; i < AVATARS.length; i++) {
        if (AVATARS[i].id === id) {
            return AVATARS[i].face;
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

/**
 * 从相册选一张图，居中裁成方形并缩到 48×48，再交给回调。
 *
 * @param {File} file 选中的图片
 * @param {function(string)} cb 回调收到 data URL
 */
function cropAvatarFile(file, cb) {
    var reader = new FileReader();
    reader.onload = function () {
        var img = new Image();
        img.onload = function () {
            try {
                var size = AVATAR_SIZE;
                var canvas = document.createElement('canvas');
                canvas.width = size;
                canvas.height = size;
                var ctx = canvas.getContext('2d');
                // 取短边居中裁成正方形，再统一缩到 48×48：不管原图多大，存下来的规格都一样
                var side = Math.min(img.width, img.height) || 1;
                var sx = (img.width - side) / 2;
                var sy = (img.height - side) / 2;
                ctx.drawImage(img, sx, sy, side, side, 0, 0, size, size);
                cb(canvas.toDataURL('image/jpeg', 0.82));
            } catch (e) {
                toast('这张图片处理失败，换一张试试');
            }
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

/** 战绩统计：场次、胜场、胜率，称号解锁就看这三项 */
async function profileStats() {
    var list = [];
    try {
        list = await loadHistory();
    } catch (e) {
        list = [];
    }
    list = list || [];
    var played = list.length;
    var wins = 0;
    for (var i = 0; i < played; i++) {
        var winners = list[i].winners || [];
        for (var j = 0; j < winners.length; j++) {
            if (winners[j].seat === list[i].mySeat) {
                wins++;
                break;
            }
        }
    }
    return {played: played, wins: wins, winRate: played ? wins / played : 0};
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
    $('profileName').textContent = profileName();
    $('profileVip').textContent = vip > 0 ? ('VIP' + vip) : 'VIP0';
    $('profileVip').className = 'tag-vip' + (vip > 0 ? ' on' : '');
    $('profileIdentity').textContent = data.identity || '白丁';
    $('profilePoints').textContent = pointsLine(points, data.rechargeYuan || 0);
    $('profileTitle').textContent = currentTitle();
}

/** 积分 / VIP 的下一档提示，让玩家知道再攒多少能升 */
function pointsLine(points, rechargeYuan) {
    var text = '积分 ' + points;
    for (var i = 0; i < IDENTITY_STEPS.length; i++) {
        if (points < IDENTITY_STEPS[i].need) {
            text += ' · 再 ' + (IDENTITY_STEPS[i].need - points) + ' 分升' + IDENTITY_STEPS[i].name;
            break;
        }
    }
    for (var v = 0; v < VIP_STEPS.length; v++) {
        if (rechargeYuan < VIP_STEPS[v]) {
            text += ' · 再充 ' + (VIP_STEPS[v] - rechargeYuan) + ' 元升 VIP' + (v + 1);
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
    for (var i = 0; i < AVATARS.length; i++) {
        var a = AVATARS[i];
        html += '<button type="button" class="avatar-cell'
            + (a.id === current ? ' active' : '')
            + '" data-avatar="' + a.id + '">' + a.face + '</button>';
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
    for (var i = 0; i < TITLES.length; i++) {
        var t = TITLES[i];
        var unlocked = t.need(stats);
        html += '<div class="title-row' + (unlocked ? '' : ' locked') + '">'
            + '<div class="title-info"><b>' + t.name + '</b><span>' + t.desc + '</span></div>'
            + (unlocked
                ? '<button type="button" class="btn small' + (wearing === t.name ? ' ghost' : '') + '"'
                    + ' data-title="' + t.name + '"' + (wearing === t.name ? ' disabled' : '') + '>'
                    + (wearing === t.name ? '佩戴中' : '领取佩戴') + '</button>'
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
    // 昵称改了之后档案跟着换一份（昵称就是档案的键）
    var nameInput = $('inputName');
    if (nameInput) {
        nameInput.addEventListener('change', function () {
            loadPlayerProfile(true);
        });
    }
    loadPlayerProfile(true);
}
