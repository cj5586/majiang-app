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

<!-- ============================ 看广告借分 ============================ -->
<!-- 盖在结算面板上面：30 秒里只有倒计时，走完才长出关闭按钮，点了才加分 -->
<div class="overlay ad-mask hidden" id="adMask">
    <div class="ad-box">
        <div class="ad-top">
            <span class="ad-tag">广告</span>
            <span class="ad-count" id="adCount">30s</span>
        </div>
        <div class="ad-screen" aria-hidden="true">
            <div class="ad-logo">雀</div>
            <div class="ad-line">看完整段广告</div>
            <div class="ad-sub">即可借分，继续这一桌</div>
            <div class="ad-bar"><i id="adBar"></i></div>
        </div>
        <p class="ad-tip" id="adTip">广告播放中，看完才能领取借分</p>
        <button class="btn gold hidden" id="btnAdClose">关闭广告，领取借分</button>
    </div>
</div>
`;
