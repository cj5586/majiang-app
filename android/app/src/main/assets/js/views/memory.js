/* 青岛麻将 · 视图：记忆牌挑战 */
'use strict';

var VIEW_MEMORY = `
<!-- ============================ 记忆牌挑战 ============================ -->
<main id="memory" class="hidden">
    <div class="mem">
        <div class="mem-bg"></div>
        <div class="mem-frame">
            <header class="mem-head">
                <div class="mem-title">
                    <h2>记忆牌挑战</h2>
                    <p>每次翻两张，牌面相同就消除，不同就翻回去</p>
                </div>
                <div class="mem-stats">
                    <div class="mem-stat"><span>剩余</span><b id="memLeft">0</b></div>
                    <div class="mem-stat"><span>翻牌</span><b id="memFlips">0</b></div>
                </div>
                <div class="mem-actions">
                    <button class="btn ghost small" id="btnMemRestart" type="button">重开</button>
                    <button class="btn ghost small" id="btnMemBack" type="button">返回</button>
                </div>
            </header>

            <div class="mem-board" id="memBoardWrap">
                <div class="mem-board-inner" id="memBoard"></div>
            </div>

            <div class="mem-tip" id="memTip"></div>

            <div class="mem-end hidden" id="memEnd">
                <div class="mem-end-card">
                    <h3 id="memEndTitle">全部配对成功！</h3>
                    <p id="memEndStats"></p>
                    <p class="mem-end-reward" id="memEndReward"></p>
                    <div class="mem-end-btns">
                        <button class="btn gold" id="btnMemAgain" type="button">再来一局</button>
                        <button class="btn ghost" id="btnMemHome" type="button">回首页</button>
                    </div>
                </div>
            </div>
        </div>
    </div>
</main>
`;