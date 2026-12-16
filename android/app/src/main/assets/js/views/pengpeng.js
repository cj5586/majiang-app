/* 青岛麻将 · 视图：麻将碰碰消（滑动连线） */
'use strict';

var VIEW_PENGPENG = `
<!-- ============================ 麻将碰碰消 ============================ -->
<main id="pengpeng" class="hidden">
    <div class="pp">
        <div class="pp-bg"></div>
        <div class="pp-frame">
            <header class="pp-head">
                <div class="pp-title">
                    <h2>麻将碰碰消</h2>
                    <p>拖动牌沿行或列滑到尽头，撞上同款就一起消掉</p>
                </div>
                <div class="pp-stats">
                    <div class="pp-stat"><span>关卡</span><b id="ppLevel">1</b></div>
                    <div class="pp-stat"><span>剩余</span><b id="ppLeft">0</b></div>
                    <div class="pp-stat"><span>步数</span><b id="ppSteps">0</b></div>
                </div>
                <div class="pp-actions">
                    <button class="btn ghost small" id="btnPpHint" type="button">提示</button>
                    <button class="btn ghost small" id="btnPpShuffle" type="button">洗牌</button>
                    <button class="btn ghost small" id="btnPpUndo" type="button">撤销</button>
                    <button class="btn ghost small" id="btnPpBack" type="button">返回</button>
                </div>
            </header>

            <div class="pp-board" id="ppBoardWrap">
                <div class="pp-board-inner" id="ppBoard"></div>
            </div>

            <div class="pp-tip" id="ppTip"></div>

            <div class="pp-end hidden" id="ppEnd">
                <div class="pp-end-card">
                    <h3 id="ppEndTitle"></h3>
                    <p id="ppEndStats"></p>
                    <p class="pp-end-reward" id="ppEndReward"></p>
                    <div class="pp-end-btns">
                        <button class="btn gold" id="btnPpNext" type="button">下一关</button>
                        <button class="btn ghost" id="btnPpAgain" type="button">重玩本关</button>
                        <button class="btn ghost" id="btnPpHome" type="button">回首页</button>
                    </div>
                </div>
            </div>
        </div>
    </div>
</main>
`;