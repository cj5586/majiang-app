/* 青岛麻将 · 视图：结算面板（改版对齐 UI 原型：.res / .panel / .reveal-list） */
'use strict';

var VIEW_RESULT = `
<!-- ============================ 结算 ============================ -->
<div class="overlay hidden" id="overlay">
    <div class="res">
        <div class="felt"></div>
        <div class="panel">
            <header class="ph">
                <button class="btn res-back" id="btnResultExit" type="button" title="返回首页">
                    <span class="arr">‹</span>返回
                </button>
                <div class="ph-main ph-line">
                    <span class="lab" id="resultLab">本局结束</span>
                    <b id="resultTitle">本局结束</b>
                    <span class="summary" id="resultSummary"></span>
                </div>
                <button class="btn gold res-next" id="btnNextHand" type="button">继续</button>
            </header>

            <div class="reveal-list" id="resultHands"></div>

            <p class="result-hint hidden" id="resultHint"></p>

            <footer class="pf"></footer>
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
`;
