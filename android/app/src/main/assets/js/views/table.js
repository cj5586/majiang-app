/* 青岛麻将 · 视图：牌桌（顶栏、四家、牌河、我的手牌、日志抽屉） */
'use strict';

var VIEW_TABLE = `
<!-- ============================ 牌桌 ============================ -->
<main id="game" class="hidden">
    <div class="topbar">
        <!-- 房间 / 桌号 / 局名 / 圈风合成一个 pill：矮屏上给小字让出宽度，字号才敢回到 12px -->
        <span class="pill">房间 <b id="infoRoom">-</b> · 第 <b id="infoTable">1</b> 桌
            <b id="infoHand">东一局</b> · <b id="infoRound">东</b>风圈</span>
        <span class="pill">牌墙 <b id="infoWall">0</b></span>
        <span class="pill">庄家 <b id="infoDealer">-</b></span>
        <span class="pill" id="infoHunPill">混牌 <b id="infoHun">无</b></span>
        <span class="pill event" id="infoEvent"></span>
        <span style="flex:1"></span>
        <button class="btn ghost small" id="btnOpenRulesGame">规则</button>
        <button class="btn ghost small" id="btnToggleLogs">日志</button>
        <button class="btn ghost small" id="btnExitGame">退出</button>
    </div>

    <div class="table-shell">
        <!-- 牌桌正中的操作台：胡牌大按钮在上，吃碰杠扭这些普通按钮排在下面 -->
        <div class="center-dock" id="centerDock">
            <button class="hu-big hidden" id="huBig" type="button" aria-label="胡牌">
                <i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i><i class="hu-ring"></i>
                <span class="hu-char">胡</span>
                <span class="hu-sub">点这里胡牌</span>
            </button>
            <div class="actions" id="actions"></div>
        </div>
        <div class="table">
            <div class="seat-top" id="oppTop"></div>
            <div class="seat-left" id="oppLeft"></div>
            <div class="seat-right" id="oppRight"></div>

            <!-- 两侧副露栏：吃碰杠扭都摊在这里，中间只留牌海。
                 左边放上家，右边放下家和对家；自己的副露单独摆在手牌上方一行。 -->
            <div class="meld-side meld-side-left hidden" id="meldLeft"></div>
            <div class="meld-side meld-side-right hidden" id="meldRight"></div>

            <div class="pool" id="pool">
                <div class="pool-head">
                    <span class="wall-chip">牌墙 <b id="centerWall">0</b></span>
                    <span class="hun-chip" id="hunChip"></span>
                    <span class="turn-text" id="centerTurn">准备中</span>
                    <span class="timer" id="timerBar"><i></i></span>
                </div>
                <div class="wall-row" id="wallTop"></div>
                <div class="pool-mid">
                    <div class="wall-col" id="wallLeft"></div>
                    <div class="pool-center">
                        <!-- 公共牌河：四家的弃牌按打出的先后排成一条线，不区分是谁打的。
                             以前分上下左右四条，手机横屏上左右两条基本落在可视区之外，
                             等于看不见。 -->
                        <div class="river river-all" id="riverAll"></div>
                        <div class="pool-foot">
                            <div class="last-line" id="centerLast"></div>
                        </div>
                    </div>
                    <div class="wall-col" id="wallRight"></div>
                </div>
                <div class="wall-row" id="wallBottom"></div>
                <div class="evt-box" id="evtBox"></div>
            </div>

            <div class="me-area" id="meBox">
                <div class="me-head">
                    <span class="wind" id="meWind">东</span>
                    <span class="tag dealer hidden" id="meDealer">庄</span>
                    <span class="opp-name" id="meName">我</span>
                    <span class="score" id="meScore">0</span>
                    <span class="score-delta" id="meDelta"></span>
                    <span id="meTing"></span>
                </div>
                <!-- 手牌上方一行：混牌浮标 + 自己的副露/花牌。
                     混牌原来压在牌河下面被手牌挡住；副露原来挤在 148px 的侧栏里，
                     四风扭这种宽组会被裁掉，现在整行摊开 -->
                <div class="hand-top">
                    <div class="hun-float hidden" id="hunFloat"></div>
                    <div class="my-melds" id="myMelds"></div>
                </div>
                <div class="my-hand" id="myHand"></div>
            </div>
        </div>
        <!-- 庄家念口诀的说话框：投完骰在牌桌上冒出来，箭头冲着庄家，3 秒自己收 -->
        <div class="dealer-say hidden" id="dealerSay" role="status" aria-live="polite"></div>
    </div>

    <aside class="log-drawer" id="logDrawer">
        <header class="log-head">
            <h3>对局记录</h3>
            <button class="icon-btn close" id="btnCloseLogs" title="关闭">✕</button>
        </header>
        <div class="logs" id="logs"></div>
    </aside>
    <div class="log-mask hidden" id="logMask"></div>
</main>
`;
