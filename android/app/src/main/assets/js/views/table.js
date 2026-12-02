/* 青岛麻将 · 视图：牌桌（原型 t2 容器 + 承重 id 全保留） */
'use strict';

var VIEW_TABLE = `
<main id="game" class="t2 hidden">
    <!-- 原型装饰层 -->
    <div class="t2-bg" aria-hidden="true"></div>
    <div class="t2-glow" aria-hidden="true"></div>

    <!-- 原型 .t2-hud 顶栏 -->
    <div class="t2-hud topbar">
        <span class="pill t2-round">局 <b id="infoHand">东一局</b> · <b id="infoRound">东</b>风圈</span>
        <span class="pill t2-hun" id="infoHunPill">混 <b id="infoHun">无</b></span>
        <span class="pill t2-wall">墙 <b id="infoWall">0</b></span>
        <span class="pill t2-deal">庄家 <b id="infoDealer">-</b></span>
        <span class="pill event t2-event" id="infoEvent"></span>
        <span class="t2-tools">
            <button class="btn ghost small icon-only" id="btnMute" title="静音">🔊</button>
            <button class="btn ghost small icon-only" id="btnPause" title="暂停">⏸</button>
            <button class="btn ghost small" id="btnOpenRulesGame">规则</button>
            <button class="btn ghost small" id="btnToggleLogs">日志</button>
            <button class="btn ghost small" id="btnToggleChat">聊天<i class="chat-dot hidden" id="chatDot"></i></button>
            <button class="btn ghost small" id="btnExitGame">退出</button>
        </span>
    </div>

    <div class="table-shell t2-main">
        <!-- 原型三侧座位带 -->
        <div class="t2-band t2-top"><div class="seat-top" id="oppTop"></div></div>
        <div class="t2-band t2-left"><div class="seat-left" id="oppLeft"></div></div>
        <div class="t2-band t2-right"><div class="seat-right" id="oppRight"></div></div>

        <!-- 原型牌河 -->
        <div class="t2-river">
            <div class="t2-river-edge"></div>
            <div class="pool t2-river-pool" id="pool">
                <div class="pool-head">
                    <span class="t2-turn" id="centerTurn">准备中</span>
                    <span class="t2-turn-clock hidden" id="turnClock"><b id="clockNum">0</b>s</span>
                </div>
                <div class="wall-row" id="wallTop"></div>
                <div class="pool-mid">
                    <div class="wall-col" id="wallLeft"></div>
                    <div class="pool-center">
                        <div class="river river-all" id="riverAll"></div>
                        <div class="pool-foot">
                            <div class="last-line" id="centerLast"></div>
                        </div>
                    </div>
                    <div class="wall-col" id="wallRight"></div>
                </div>
                <div class="wall-row" id="wallBottom"></div>
            </div>
        </div>

        <!-- 原型操作区 + 胡牌大按钮 -->
        <div class="t2-actions center-dock" id="centerDock">
            <button class="hu-big t2-hu hidden" id="huBig" type="button" aria-label="胡牌">
                <i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i>
                <span class="hu-char">胡</span>
                <span class="hu-sub">点这里胡牌</span>
            </button>
            <div class="actions t2-act" id="actions"></div>
        </div>

        <!-- 两侧副露 -->
        <div class="meld-side meld-side-left hidden" id="meldLeft"></div>
        <div class="meld-side meld-side-right hidden" id="meldRight"></div>

        <!-- 原型 .t2-bottom 我的区域 -->
        <div class="t2-bottom me-area" id="meBox">
            <div class="t2-mybar me-head">
                <span class="wind t2-wind" id="meWind">东</span>
                <span class="tag dealer hidden" id="meDealer">庄</span>
                <span class="opp-name t2-myname" id="meName">我</span>
                <span class="score t2-myscore" id="meScore">0</span>
                <span class="score-delta t2-mydelta" id="meDelta"></span>
                <span class="t2-ting" id="meTing"></span>
                <span class="win-hint t2-hint" id="meHint"></span>
            </div>
            <div class="hand-top t2-handtop">
                <div class="hun-float hidden" id="hunFloat"></div>
            </div>
            <div class="t2-handrow my-hand" id="myHand"></div>
        </div>

        <div class="dealer-say hidden" id="dealerSay" role="status" aria-live="polite"></div>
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
            <p>轮询和语音都已停下，牌局不会往前走</p>
            <button class="btn primary" id="btnResume">继续打牌</button>
        </div>
    </div>
</main>
`;
