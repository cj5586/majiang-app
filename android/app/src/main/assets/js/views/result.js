/* 青岛麻将 · 视图：结算面板 */
'use strict';

var VIEW_RESULT = `
<!-- ============================ 结算 ============================ -->
<div class="overlay hidden" id="overlay">
    <div class="result">
        <h2 id="resultTitle">本局结束</h2>
        <!-- 横屏改成左右两栏：左边算账，右边摊牌。
             上下排的时候，四家的牌一摊开就把得分挤得看不全。 -->
        <div class="result-body">
            <section class="result-col">
                <div class="summary" id="resultSummary"></div>
                <div class="deltas" id="resultDeltas"></div>
                <p class="result-hint hidden" id="resultHint"></p>
            </section>
            <section class="result-col result-col-hands">
                <div class="reveal-hands" id="resultHands"></div>
            </section>
        </div>
        <div class="result-actions">
            <button class="btn ghost" id="btnResultExit">结束牌局</button>
            <button class="btn gold hidden" id="btnLoan">看广告借 20 分</button>
            <button class="btn gold" id="btnNextHand">继续下一局</button>
        </div>
    </div>
</div>
`;
