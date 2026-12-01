/* 青岛麻将 · 视图：首页（牌匾、模式卡片） */
'use strict';

var VIEW_HOME = `
<main id="home">
    <div class="home-bg"></div>

    <header class="brand-bar">
        <div class="brand">
            <div class="seal">雀</div>
            <div class="brand-text">
                <h1>青岛麻将</h1>
            </div>
        </div>
        <div class="brand-actions">
            <button class="player-chip" id="btnOpenProfile" type="button" title="我的档案">
                <span class="avatar-face chip-face" id="homeAvatar">&#127492;</span>
                <span class="chip-name" id="homePlayerName">玩家</span>
                <span class="chip-score-wrap">
                    <b class="chip-score" id="homeBalance">--</b>
                    <span class="chip-score-unit">分</span>
                </span>
            </button>
            <button class="icon-btn" id="btnOpenWallet" title="充值（充多送多，最高翻倍）">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor"
                          d="M4 6.5A2.5 2.5 0 0 1 6.5 4H18a2 2 0 0 1 2 2v1H6.5a.5.5 0 0 0 0 1H20a2 2 0 0 1 2 2v7.5A2.5 2.5 0 0 1 19.5 20h-13A2.5 2.5 0 0 1 4 17.5v-11zm3.2 8.2h3.4v1.6H7.2v-1.6zm5.1-2.6h4.5v1.6h-4.5v-1.6zm0 5.2h4.5v1.6h-4.5v-1.6z"/>
                </svg>
                <span>充值</span>
            </button>
            <button class="icon-btn" id="btnOpenHistory" title="最近战绩">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor"
                          d="M12 3a9 9 0 1 0 9 9h-2a7 7 0 1 1-7-7v2l3.5-3L12 1v2zm-1 4v6l5 3 .9-1.6-3.9-2.3V7h-2z"/>
                </svg>
                <span>战绩</span>
            </button>
            <button class="icon-btn" id="btnOpenSettings" title="设置">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor"
                          d="M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8zm0 6a2 2 0 1 1 0-4 2 2 0 0 1 0 4z"/>
                    <path fill="currentColor"
                          d="M19.4 13a7.9 7.9 0 0 0 0-2l2-1.6-2-3.4-2.4 1a8 8 0 0 0-1.7-1l-.4-2.5h-4l-.4 2.5a8 8 0 0 0-1.7 1l-2.4-1-2 3.4L4.6 11a7.9 7.9 0 0 0 0 2l-2 1.6 2 3.4 2.4-1a8 8 0 0 0 1.7 1l.4 2.5h4l.4-2.5a8 8 0 0 0 1.7-1l2.4 1 2-3.4-2-1.6z"/>
                </svg>
                <span>设置</span>
            </button>
        </div>
    </header>

    <!-- 牌匾下面这行规则由 JS 按当前设置生成：开着的才写，关掉的不提 -->
    <p class="brand-rules" id="homeRules"></p>

    <section class="home-main">
        <div class="mode-cards">
            <div class="mode-card active mode-solo" id="modeSingle" role="button" tabindex="0">
                <span class="mode-art art-single" aria-hidden="true">
                    <!-- 底牌：视频没真正播起来时露出来的静态图标，任何机型都不会开天窗 -->
                    <span class="mode-tile"></span>
                    <!-- 单机：循环播放的动图图标（mp4，静音自动循环）。
                         视频在有画面之前是隐藏的，避免国产 ROM 把原生播放按钮盖在上面；
                         x5-* 是腾讯 X5 内核参数。
                         src 不在 HTML 里写，由 bootModeVideos() 统一赋值 — 某些内核对
                         <source> 标签支持不好，video.src = '...' 更可靠 -->
                    <video class="mode-gif" autoplay loop muted playsinline webkit-playsinline
                           x5-playsinline x5-video-player-type="h5-page" x5-video-player-fullscreen="false"
                           poster="images/blank.png"
                           preload="auto" disablepictureinpicture>
                    </video>
                </span>
                <!-- 改版后单机卡右下角站一位招手的角色：图取自 UI 原型的 AI 插画，
                     纯装饰不接事件，缺图时只是少个人影，卡片照常能用 -->
                <span class="hero-figure" aria-hidden="true">
                    <img src="images/ui/hero-call.png" alt=""/>
                </span>
                <span class="mode-title">来来，三缺一了</span>
                <span class="mode-desc">与三位电脑同桌，随时开局，无需等人</span>
                <button class="btn gold mode-btn" id="btnSingleStart" type="button">开始单机对局</button>
            </div>

            <div class="mode-card mode-online" id="modeOnline">
                <span class="mode-art art-online" aria-hidden="true">
                    <!-- 底牌 + 循环播放的动图图标（mp4，静音自动循环） -->
                    <span class="mode-tile"></span>
                    <video class="mode-gif" autoplay loop muted playsinline webkit-playsinline
                           x5-playsinline x5-video-player-type="h5-page" x5-video-player-fullscreen="false"
                           poster="images/blank.png"
                           preload="auto" disablepictureinpicture>
                    </video>
                </span>
                <span class="mode-title">快快，就等你了</span>
                <span class="mode-desc">和好友同桌，房间号一键开局</span>
                <div class="mode-online-btns">
                    <button class="btn gold mode-btn" id="btnLanHost" type="button">
                        <svg viewBox="0 0 24 24" aria-hidden="true">
                            <path fill="currentColor" d="M12 3 2 10.2h2.6V21h5.1v-6.2h4.6V21h5.1V10.2H22L12 3z"/>
                        </svg>创建房间
                    </button>
                    <button class="btn gold mode-btn" id="btnLanJoin" type="button">
                        <svg viewBox="0 0 24 24" aria-hidden="true">
                            <path fill="currentColor" d="M10.5 3a7.5 7.5 0 1 0 4.6 13.4l4.2 4.2 1.5-1.5-4.2-4.2A7.5 7.5 0 0 0 10.5 3zm0 2a5.5 5.5 0 1 1 0 11 5.5 5.5 0 0 1 0-11z"/>
                        </svg>搜索加入
                    </button>
                    <button class="btn gold mode-btn" id="btnBtBattle" type="button"
                            title="蓝牙一对一（无需 WiFi）">
                        <svg viewBox="0 0 24 24" aria-hidden="true">
                            <path fill="currentColor" d="M10 2h1l5.7 5.7-4.3 4.3 4.3 4.3L11 22h-1v-7.6l-4.6 4.6L4 17.6 9.6 12 4 6.4l1.4-1.4L10 9.6V2zm2 3.8v3.8l1.9-1.9L12 5.8zm1.9 10.5L12 18.2v-3.8l1.9 1.9z"/>
                        </svg>蓝牙对战
                    </button>
                </div>
            </div>

            <!-- 局间休息：麻将牌连连看。玩家在等朋友凑桌、打完一局歇口气时进来消两句 -->
            <div class="mode-card mode-link" id="modeLink">
                <span class="mode-art art-link" aria-hidden="true">
                    <span class="link-art-tiles"><i>筒</i><i>条</i><i>万</i><i class="red">中</i></span>
                </span>
                <div class="mode-link-text">
                    <span class="mode-title">歇一会儿 · 麻将连连看</span>
                    <span class="mode-desc">23×6 麻将牌，不限时慢慢消；消光 +2 分，每天 3 局计分</span>
                </div>
                <button class="btn gold mode-btn" id="btnLinkGame" type="button">来一局</button>
            </div>
        </div>

        <div class="msg" id="homeMsg"></div>
    </section>

    <!-- 首页底部快捷入口：跟顶栏图标是同一批弹窗，只是给不想找图标的人留一条路 -->
    <footer class="home-foot">
        <div class="home-foot-links">
            <button type="button" id="btnFootRules">规则</button>
            <button type="button" id="btnFootHistory">最近战绩</button>
            <button type="button" id="btnFootSkin">皮肤</button>
            <button type="button" id="btnFootVoice">语音包</button>
        </div>
        <span></span>
    </footer>

    <!-- 首页氛围光点：纯装饰，不接事件 -->
    <div class="home-sparks" aria-hidden="true">
        <i style="--x:8%;--y:24%;--s:.46s"></i>
        <i style="--x:92%;--y:32%;--s:1.3s"></i>
        <i style="--x:16%;--y:78%;--s:2.1s"></i>
        <i style="--x:84%;--y:72%;--s:.8s"></i>
        <i style="--x:50%;--y:90%;--s:2.7s"></i>
    </div>

    <!-- 版本号挪到首页右下角：装完机一眼就能对上是哪一版 -->
    <span class="home-ver" id="homeVersion">v1.0.0</span>
</main>
`;
