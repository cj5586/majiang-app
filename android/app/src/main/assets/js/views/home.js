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
                <p>258 将 · 花牌作将 · 混牌 · 扭牌 · 吃碰杠</p>
            </div>
        </div>
        <div class="brand-actions">
            <button class="icon-btn wallet-entry" id="btnOpenWallet" title="充值（1 元 = 20 分）">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor"
                          d="M4 6.5A2.5 2.5 0 0 1 6.5 4H18a2 2 0 0 1 2 2v1H6.5a.5.5 0 0 0 0 1H20a2 2 0 0 1 2 2v7.5A2.5 2.5 0 0 1 19.5 20h-13A2.5 2.5 0 0 1 4 17.5v-11zm3.2 8.2h3.4v1.6H7.2v-1.6zm5.1-2.6h4.5v1.6h-4.5v-1.6zm0 5.2h4.5v1.6h-4.5v-1.6z"/>
                </svg>
                <span class="wallet-entry-text">充值</span>
                <b class="wallet-entry-score" id="homeBalance">--</b>
                <span class="wallet-entry-unit">分</span>
            </button>
            <!-- 更新日志从首页正文挪进弹窗：正文那块放在模式卡片下面，
                 手机横屏上基本滚不到，等于看不到 -->
            <button class="icon-btn" id="btnOpenChangelog" title="更新日志">
                <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                    <path fill="currentColor" d="M12 3a9 9 0 1 0 9 9h-2a7 7 0 1 1-7-7V3z"/>
                    <path fill="currentColor" d="M11 7h2v6.2l5 2.9-1 1.7-6-3.5V7z"/>
                </svg>
                <span>日志</span>
            </button>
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
        </div>

        <div class="msg" id="homeMsg"></div>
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
