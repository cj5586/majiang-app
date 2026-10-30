/* 青岛麻将 · 视图：摇骰层 */
'use strict';

var VIEW_DICE = `
<!-- ============================ 摇骰 ============================ -->
<div class="dice-layer hidden" id="diceLayer">
    <div class="dice-card">
        <div class="dice-block">
            <h3 id="diceTitle">摇骰定庄</h3>
            <div class="dice-rows" id="diceRows"></div>
            <p class="dice-note" id="dealerNote"></p>
        </div>
        <div class="dice-block" id="hunDiceBlock">
            <h3>摇骰翻混</h3>
            <div class="dice-pair" id="hunDiceBox"></div>
            <p class="dice-note" id="hunNote"></p>
        </div>
        <button class="btn gold hidden" id="btnRollDice">投骰子</button>
        <!-- 骰子动画自己收尾，不用玩家点「开始打牌」；按钮留着只为兼容旧的点击绑定 -->
        <button class="btn ghost small hidden" id="btnCloseDice">开始打牌</button>
    </div>
</div>
`;
