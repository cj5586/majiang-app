/* 青岛麻将 · 视图：结算面板（改版对齐 UI 原型：.res / .panel / .reveal-list） */
'use strict';

var VIEW_RESULT = `
<!-- ============================ 结算 ============================ -->
<div class="overlay hidden" id="overlay">
    <div class="res">
        <div class="felt"></div>
        <div class="panel">
            <header class="ph">
                <div class="ph-main">
                    <div class="lab" id="resultLab">本局结束</div>
                    <h2 id="resultTitle">本局结束</h2>
                    <p class="summary" id="resultSummary"></p>
                </div>
                <button class="ibtn res-close" id="btnResultExit" type="button" title="关闭">
                    <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7"><path d="M6 6l12 12M18 6L6 18"/></svg>
                </button>
            </header>

            <div class="rv-head"><span>四 家 亮 牌</span><i>手牌立着 · 副露倒放 · 赢家整行点亮</i></div>

            <div class="reveal-list" id="resultHands"></div>

            <p class="result-hint hidden" id="resultHint"></p>

            <footer class="pf">
                <div class="pf-loan">
                    <button class="btn gold hidden" id="btnLoan">看广告借分</button>
                </div>
                <div class="pf-btns">
                    <button class="btn gold" id="btnNextHand">继续下一局</button>
                </div>
            </footer>
        </div>
    </div>
</div>

<!-- ============================ 胡牌 AI 大片 ============================ -->
<div class="win-fx hidden" id="winFx" aria-hidden="true">
    <video id="winFxVideo" class="win-fx-video" muted playsinline webkit-playsinline preload="none"
           poster="images/blank-16x9.png"></video>
    <p class="win-fx-caption" id="winFxCaption"></p>
    <button class="win-fx-skip" id="btnWinFxSkip" type="button">跳过 ›</button>
</div>

<!-- ============================ 看广告借分 ============================ -->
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
