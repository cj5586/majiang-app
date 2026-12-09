/* 青岛麻将 · 视图：连连看（改版对齐 UI 原型：.lk 外壳 + 棋盘框 + 结算卡） */
'use strict';

var VIEW_LINK = `
<!-- ============================ 连连看 ============================ -->
<main id="link" class="hidden">
    <div class="lk">
        <div class="lk-bg"></div>
        <div class="lk-frame">
            <header class="lk-head">
                <div class="lk-title">
                    <h2>连连看</h2>
                    <p>23 × 6 · 消完即胜 · 每天前 3 局计分</p>
                </div>
                <div class="lk-stats">
                    <div class="lk-stat"><span>剩余</span><b id="linkLeft">0</b></div>
                    <div class="lk-stat"><span>已消</span><b id="linkPairs">0</b></div>
                    <div class="lk-stat"><span>今日</span><b id="linkDaily">0/3</b></div>
                </div>
                <div class="lk-actions">
                    <button class="btn ghost small" id="btnLinkHint" type="button">提示</button>
                    <button class="btn ghost small" id="btnLinkShuffle" type="button">洗牌</button>
                    <button class="btn ghost small" id="btnLinkBack" type="button">返回</button>
                </div>
            </header>

            <div class="lk-board" id="linkBoardWrap">
                <div class="lk-board-grid" id="linkBoard"></div>
                <svg class="lk-path" id="linkPath" xmlns="http://www.w3.org/2000/svg"></svg>
            </div>

            <div class="lk-tip" id="linkTip"></div>

            <div class="lk-end hidden" id="linkEnd">
                <div class="lk-end-card">
                    <h3 id="linkEndTitle"></h3>
                    <p id="linkEndStats"></p>
                    <p class="lk-end-reward" id="linkEndReward"></p>
                    <div class="lk-end-btns">
                        <button class="btn gold" id="btnLinkAgain" type="button">再来一局</button>
                        <button class="btn ghost" id="btnLinkHome" type="button">回首页</button>
                    </div>
                </div>
            </div>
        </div>
    </div>
</main>
`;
