/* 青岛麻将 · 视图：结算面板 */
'use strict';

var VIEW_RESULT = `
<!-- ============================ 结算 ============================ -->
<div class="overlay hidden" id="overlay">
    <div class="result">
        <!-- 顶部一行：返回在左、继续在右，标题和「谁胡了什么」挤在中间一行，
             把纵向空间全留给四家的牌 -->
        <div class="result-top">
            <button class="btn ghost small" id="btnResultExit">‹ 返回</button>
            <div class="result-head">
                <h2 id="resultTitle">本局结束</h2>
                <span class="summary" id="resultSummary"></span>
            </div>
            <button class="btn gold small hidden" id="btnLoan">看广告借 20 分</button>
            <button class="btn gold small" id="btnNextHand">继续</button>
        </div>
        <div class="result-body">
            <p class="result-hint hidden" id="resultHint"></p>
            <div class="reveal-hands" id="resultHands"></div>
        </div>
    </div>
</div>

<!-- ============================ 胡牌 AI 大片 ============================ -->
<!-- 盖在牌桌上方、结算下方（z-index 94）：视频放完或点了跳过，才弹结算面板 -->
<div class="win-fx hidden" id="winFx" aria-hidden="true">
    <video id="winFxVideo" class="win-fx-video" muted playsinline webkit-playsinline preload="none"
           poster="images/blank-16x9.png"></video>
    <p class="win-fx-caption" id="winFxCaption"></p>
    <button class="win-fx-skip" id="btnWinFxSkip" type="button">跳过 ›</button>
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
