/* 青岛麻将 · 视图：首页（牌匾、模式卡片、更新日志） */
'use strict';

var VIEW_HOME = `
<main id="home">
    <div class="home-bg"></div>

    <header class="brand-bar">
        <div class="brand">
            <div class="seal">雀</div>
            <div class="brand-text">
                <h1>青岛麻将</h1>
                <p>258 将 · 花牌作将 · 混牌 · 扭牌 · 吃碰杠</p>
            </div>
        </div>
        <div class="brand-actions">
            <button class="icon-btn" id="btnOpenRules" title="游戏规则">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor"
                          d="M5 3h9a3 3 0 0 1 3 3v15a2 2 0 0 0-2-2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm1 4v2h8V7H6zm0 4v2h8v-2H6z"/>
                    <path fill="currentColor"
                          d="M19 6.5a3 3 0 0 1 1.9 2.8v12.2a2.5 2.5 0 0 1-2.5 2.5H7a1 1 0 0 1 0-2h11.4c.3 0 .6-.3.6-.6V9.3c0-.4-.2-.7-.5-.9z"/>
                </svg>
                <span>规则</span>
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

    <section class="home-main">
        <div class="mode-cards">
            <div class="mode-card active" id="modeSingle" role="button" tabindex="0">
                <span class="mode-art art-single" aria-hidden="true">
                    <!-- 单机：电脑显示器 + 键盘 -->
                    <svg viewBox="0 0 48 42" width="48" height="42" fill="none"
                         stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                        <rect x="3" y="4" width="34" height="24" rx="4"/>
                        <path d="M11 34h18"/>
                        <path d="M20 28v6"/>
                        <rect x="9" y="13" width="5" height="8" rx="1.6" fill="currentColor" stroke="none"/>
                        <rect x="17" y="11" width="5" height="10" rx="1.6" fill="currentColor" stroke="none"/>
                        <rect x="25" y="13" width="5" height="8" rx="1.6" fill="currentColor" stroke="none"/>
                    </svg>
                </span>
                <span class="mode-title">单机对战</span>
                <span class="mode-desc">与三位电脑同桌，随时开局，无需等人</span>
                <button class="btn gold mode-btn" id="btnSingleStart" type="button">开始单机对局</button>
            </div>
            <div class="mode-card" id="modeOnline" role="button" tabindex="0">
                <span class="mode-art art-online" aria-hidden="true">
                    <!-- 联机：地球 + 连线 -->
                    <svg viewBox="0 0 48 42" width="48" height="42" fill="none"
                         stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round">
                        <circle cx="22" cy="21" r="14"/>
                        <path d="M8 21h28"/>
                        <path d="M22 7c4.2 4 6.6 8.9 6.6 14S26.2 31 22 35c-4.2-4-6.6-8.9-6.6-14S17.8 11 22 7z"/>
                        <path d="M37 30.5h7"/><path d="M40.5 27v7"/>
                    </svg>
                </span>
                <span class="mode-title">网络对战</span>
                <span class="mode-desc">创建房间，把房号发给牌友，四人成局</span>
                <div class="mode-form">
                    <input id="inputRoomName" type="text" maxlength="16" placeholder="房间名称（可选）"/>
                    <button class="btn gold" id="btnCreateRoom" type="button">创建房间</button>
                </div>
                <div class="mode-form">
                    <input id="inputRoomId" type="text" maxlength="8" placeholder="输入 6 位房间号"/>
                    <button class="btn ghost" id="btnJoinRoom" type="button">加入房间</button>
                </div>
            </div>
        </div>

        <div class="msg" id="homeMsg"></div>

        <section class="changelog" id="homeChangelog">
            <header class="changelog-head">
                <h3>更新日志</h3>
                <span class="changelog-src">来自 CHANGELOG.md</span>
            </header>
            <div class="rules-body changelog-body" id="changelogBody">
                <p class="rules-loading">正在加载更新日志…</p>
            </div>
        </section>
    </section>

    <footer class="home-foot">
        <span>青岛麻将 · 本地规则</span>
        <span class="dot">·</span>
        <span>东南西北 / 幺鸡东南 / 中发白 可扭牌</span>
        <span class="dot">·</span>
        <span id="appBuild">前端版本加载中…</span>
    </footer>
</main>
`;
