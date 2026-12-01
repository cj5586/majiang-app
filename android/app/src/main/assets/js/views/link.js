/* 青岛麻将 · 视图：局间休息的麻将连连看 */
'use strict';

/**
 * 整块「连连看」屏幕的结构。
 *
 * 手机横屏的 CSS 视口又宽又矮（常见 828×392），棋盘要摊到 23 列 × 6 行，
 * 所以左右两栏收进顶部一行：时间、剩余张数、已消对数、两个道具都挂在顶上，
 * 下面整块宽高全给棋盘，牌才能摆得够大、老人也点得准。
 */
var VIEW_LINK = `
<main id="link" class="hidden">
    <header class="link-hud">
        <button class="btn ghost link-back" id="btnLinkBack" type="button">← 回首页</button>
        <div class="link-big-stat">时间 <b id="linkTime">3:00</b></div>
        <div class="link-big-stat">剩 <b id="linkLeft">138</b> 张</div>
        <div class="link-big-stat">已消 <b id="linkPairs">0</b> 对</div>
        <div class="link-big-stat link-hud-daily">今日计分 <b id="linkDaily">0/3</b></div>
        <button class="btn gold link-tool" id="btnLinkHint" type="button">提示 ×3</button>
        <button class="btn gold link-tool" id="btnLinkShuffle" type="button">洗牌 ×3</button>
        <p class="link-tip" id="linkTip">点两张一样的牌，路线最多拐两个弯就能消掉</p>
    </header>

    <div class="link-board-wrap" id="linkBoardWrap">
        <!-- 棋盘按格子绝对定位摆牌：23 列 × 6 行，格子大小由 JS 按可用宽高算 -->
        <div class="link-board" id="linkBoard"></div>
        <!-- 连接路线层：盖在棋盘上，只亮一下，不吃点击 -->
        <svg class="link-path" id="linkPath" aria-hidden="true"></svg>
    </div>

    <!-- 结算：消光或时间到，盖在整屏上；奖励等上报接口回来才写 -->
    <div class="link-end hidden" id="linkEnd">
        <div class="link-end-box">
            <h3 id="linkEndTitle">时间到</h3>
            <p class="link-end-stats" id="linkEndStats"></p>
            <p class="link-end-reward" id="linkEndReward">正在上报成绩…</p>
            <div class="link-end-btns">
                <button class="btn gold big" id="btnLinkAgain" type="button">再来一局</button>
                <button class="btn big" id="btnLinkHome" type="button">回首页</button>
            </div>
        </div>
    </div>
</main>
`;
