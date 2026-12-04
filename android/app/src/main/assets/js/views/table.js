/* 青岛麻将 · 视图：牌桌（原型 t2 容器 + 承重 id 全保留） */
'use strict';

var VIEW_TABLE = `
<main id="game" class="t2 hidden">
    <!-- 原型装饰层 -->
    <div class="t2-bg" aria-hidden="true"></div>
    <div class="t2-glow" aria-hidden="true"></div>
    <div class="desk-shine" aria-hidden="true"></div>

    <div class="table-shell t2-main">
        <!-- 原型 .t2-hud：左侧局/圈两行 + 混牌 + 牌墙进度条 + 右侧方钮 -->
        <header class="t2-hud topbar">
            <div class="t2-round">
                <b id="infoHand">东一局</b>
                <span class="t2-round-info">· <em id="infoRound">东风圈</em> · 房 <i id="infoRoom">-</i> · 第 <i id="infoTable">1</i> 桌 · 庄 <i id="infoDealer">-</i></span>
            </div>
            <div class="t2-wall">
                <span>牌墙</span>
                <i class="t2-bar"><i id="wallBar"></i></i>
                <b id="infoWall">0</b><em>张</em>
            </div>
            <span class="pill event t2-event" id="infoEvent"></span>
            <div class="t2-tools">
                <button class="t2-ib t2-more" id="btnGameMenu" title="对局菜单：暂停 / 规则 / 记录 / 聊天 / 退出" type="button">
                    <i class="t2-more-ico" aria-hidden="true">☰</i><span class="t2-more-txt">菜单</span>
                    <i class="chat-dot hidden" id="menuDot"></i>
                </button>
            </div>
        </header>

        <!-- 对局菜单：原来六个小图标挤在右上角，手指一按就串；现在只留一个入口，点开再选。
             各按钮的 id 一个没改，bind 里的监听原样生效。 -->
        <div class="t2-menu hidden" id="gameMenu" aria-hidden="true">
            <div class="t2-menu-mask" id="gameMenuMask"></div>
            <div class="t2-menu-card" id="gameMenuCard">
                <div class="t2-menu-head">对局菜单<em>点一下选</em></div>
                <button class="t2-mb" id="btnMute" type="button"><i class="mb-ico" id="muteIco">🔊</i><span>声音</span></button>
                <button class="t2-mb" id="btnPause" type="button"><i class="mb-ico">⏸</i><span>暂停本局</span></button>
                <button class="t2-mb" id="btnOpenRulesGame" type="button"><i class="mb-ico">册</i><span>规则说明</span></button>
                <button class="t2-mb" id="btnToggleLogs" type="button"><i class="mb-ico">志</i><span>对局记录</span></button>
                <button class="t2-mb" id="btnToggleChat" type="button"><i class="mb-ico">聊</i><span>聊天</span><i class="chat-dot hidden" id="chatDot"></i></button>
                <button class="t2-mb danger" id="btnExitGame" type="button"><i class="mb-ico">⤶</i><span>退出牌局</span></button>
            </div>
        </div>

        <!-- 顶：对家（副露在左，座位在中，牌背在右） -->
        <div class="t2-band t2-top">
            <div class="t2-melds h" id="oppTopMelds"></div>
            <div class="t2-seatbox" id="oppTop"></div>
            <div class="t2-backs h" id="oppTopBacks"></div>
        </div>

        <!-- 左：上家（座位 → 副露 → 牌背，竖着排） -->
        <div class="t2-band t2-left">
            <div class="t2-seatbox" id="oppLeft"></div>
            <div class="t2-melds v" id="meldLeft"></div>
            <div class="t2-backs v" id="oppLeftBacks"></div>
        </div>

        <!-- 右：下家 -->
        <div class="t2-band t2-right">
            <div class="t2-seatbox" id="oppRight"></div>
            <div class="t2-melds v" id="meldRight"></div>
            <div class="t2-backs v" id="oppRightBacks"></div>
        </div>

        <!-- 牌河：居中摊开，不滚动 -->
        <div class="t2-river-wrap">
            <div class="t2-river-edge"></div>
            <div class="pool t2-river-pool" id="pool">
                <div class="pool-head">
                    <span class="t2-hun-chip" id="hunChip"><span class="hun-thumb" id="hunThumb"></span><b id="infoHun">无</b></span>
                    <span class="t2-turn" id="centerTurn">准备中</span>
                    <span class="t2-turn-clock hidden" id="turnClock"><b id="clockNum">0</b>s</span>
                </div>
                <div class="pool-mid">
                    <div class="pool-center">
                        <div class="river river-all" id="riverAll"></div>
                        <div class="last-line" id="centerLast"></div>
                    </div>
                </div>
                <!-- 牌墙四面装饰：原型没有，保留 DOM 但 CSS 隐藏（wall.js 仍在画） -->
                <div class="wall-row" id="wallTop"></div>
                <div class="wall-col" id="wallLeft"></div>
                <div class="wall-col" id="wallRight"></div>
                <div class="wall-row" id="wallBottom"></div>
            </div>
        </div>

        <!-- 混牌浮标：独立浮层，浮在牌桌左侧空白处（不挤牌河提示行，也不会被 pool 裁掉） -->
        <div class="hun-float-box" id="hunFloatBox"></div>

        <!-- 操作条 + 胡牌大按钮（原型：胡在正中） -->
        <div class="t2-actions center-dock" id="centerDock">
            <span class="t2-claim-clock hidden" id="claimClock">15 秒后交给电脑</span>
            <div class="actions t2-act" id="actions"></div>
            <button class="hu-big t2-hu hidden" id="huBig" type="button" aria-label="胡牌">
                <i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i>
                <span class="hu-char">胡</span>
                <span class="hu-sub">点这里胡牌</span>
            </button>
        </div>

        <!-- 原型 .t2-bottom：我的信息条 + 副露 + 手牌（木托杆） -->
        <!-- 我的信息：一个胶囊浮在手牌上方，不占横向位置，手牌才能铺满整行 -->
        <div class="t2-me-capsule" id="meCapsule">
            <span class="t2-me-avawrap">
                <span class="t2-ava" id="meAva">爸</span>
                <i class="t2-windbadge" id="meWind">东</i>
            </span>
            <b class="t2-cap-name" id="meName">我</b>
            <!-- BUG-070：自己被托管时这里亮一条，点一下胶囊就把座位收回来 -->
            <span class="t2-cap-managed hidden" id="meManaged"><i class="ic-pc"></i>托管中 · 点这里继续</span>
            <span class="t2-cap-title" id="meTitle">栈桥听风</span>
            <span class="t2-cap-vip" id="meVip">VIP3</span>
            <i class="t2-cap-sep"></i>
            <span class="t2-cap-role" id="meRole">闲</span>
            <b class="t2-cap-score t2-myscore" id="meScore">0</b><span class="t2-cap-unit">分</span>
            <span class="score-delta t2-mydelta" id="meDelta"></span>
            <span class="win-hint t2-cap-ting" id="meHint"></span>
            <span class="t2-cap-ting2" id="meTing"></span>
        </div>

        <!-- 手牌：从左到右铺满屏幕下沿 -->
        <div class="t2-bottom me-area" id="meBox">
            <div class="t2-handrow my-hand">
                <div class="t2-mymelds" id="myMelds"></div>
                <div class="t2-handwrap">
                    <div class="t2-hand" id="myHand"></div>
                    <div class="t2-rack" aria-hidden="true"></div>
                    <div class="hun-float hidden" id="hunFloat"></div>
                </div>
            </div>
        </div>

        <div class="dealer-say hidden" id="dealerSay" role="status" aria-live="polite"></div>
    </div>

    <!-- 菜单引导：挂在 #game 直下，脱离 .t2-hud 的 overflow:hidden，才不会被顶栏裁掉 -->
    <div class="t2-tip" id="gameMenuTip" aria-hidden="true">
        <b>暂停 · 规则 · 记录 · 聊天 · 退出</b>
        <span>都在这里</span>
    </div>

    <!-- 日志抽屉 -->
    <aside class="log-drawer" id="logDrawer">
        <header class="log-head">
            <h3>对局记录</h3>
            <button class="icon-btn close" id="btnCloseLogs" title="关闭">✕</button>
        </header>
        <div class="logs" id="logs"></div>
    </aside>
    <div class="log-mask hidden" id="logMask"></div>

    <!-- 聊天抽屉 -->
    <aside class="log-drawer chat-drawer" id="chatDrawer">
        <header class="log-head">
            <h3>牌桌聊天</h3>
            <button class="icon-btn close" id="btnCloseChat" title="关闭">✕</button>
        </header>
        <div class="chat-list" id="chatList">
            <div class="chat-empty">这里可以和其他玩家聊天<br>点下面的快捷语，或者直接打字</div>
        </div>
        <div class="chat-quick" id="chatQuick"></div>
        <div class="chat-input-row">
            <input id="chatInput" type="text" maxlength="60" placeholder="说点什么…"/>
            <button class="btn primary small" id="btnSendChat" type="button">发送</button>
        </div>
    </aside>
    <div class="log-mask hidden" id="chatMask"></div>

    <!-- 暂停遮罩 -->
    <div class="pause-mask hidden" id="pauseMask">
        <div class="pause-box">
            <div class="pause-icon">⏸</div>
            <h2>已暂停</h2>
            <p class="pause-tip" id="pauseTip">牌局停在这儿了，想好了再回来</p>
            <button class="btn primary" id="btnResume">继续打牌</button>
        </div>
    </div>
</main>
`;
