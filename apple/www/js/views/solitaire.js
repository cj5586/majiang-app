/* 青岛麻将 · 视图：小游戏选择弹窗 + 麻将接龙（144 张多层牌阵） */
'use strict';

var VIEW_SOLITAIRE = `
<!-- ============================ 小游戏选择 ============================ -->
<div class="modal hidden" id="linkPickModal">
    <div class="modal-mask" id="linkPickMask"></div>
    <div class="modal-card lp-card">
        <div class="modal-head">
            <h2>玩哪个？</h2>
            <button class="btn ghost small" id="btnLinkPickClose" type="button">关闭</button>
        </div>
        <div class="modal-body lp-body">
            <button class="lp-opt" id="btnPickLink" type="button">
                <span class="lp-ico">连</span>
                <span class="lp-txt">
                    <b>连连看</b>
                    <i>138 张牌铺开，相同两张连线不超过两个弯就能消，每天前 3 局有奖励</i>
                </span>
            </button>
            <button class="lp-opt" id="btnPickSolitaire" type="button">
                <span class="lp-ico">接</span>
                <span class="lp-txt">
                    <b>麻将接龙</b>
                    <i>144 张牌多层叠放，点两张没被压住也没被夹住的同牌配对消光</i>
                </span>
            </button>
            <button class="lp-opt" id="btnPickPengpeng" type="button">
                <span class="lp-ico">碰</span>
                <span class="lp-txt">
                    <b>麻将碰碰消</b>
                    <i>42 种牌面各 2 张铺满棋盘，拖动牌沿直线滑到同款处碰撞消除</i>
                </span>
            </button>
            <button class="lp-opt" id="btnPickMemory" type="button">
                <span class="lp-ico">忆</span>
                <span class="lp-txt">
                    <b>记忆牌挑战</b>
                    <i>每次翻两张牌，牌面相同就消除，不同就翻回去，18 对牌全部消光获胜</i>
                </span>
            </button>
        </div>
    </div>
</div>

<!-- ============================ 麻将接龙 ============================ -->
<main id="solitaire" class="hidden">
    <div class="sol">
        <div class="sol-bg"></div>
        <div class="sol-frame">
            <header class="sol-head">
                <div class="sol-title">
                    <h2>麻将接龙</h2>
                    <p>找两张自由的同牌配对 · 清空全部牌就赢</p>
                </div>
                <div class="sol-stats">
                    <div class="sol-stat"><span>剩余</span><b id="solLeft">0</b></div>
                    <div class="sol-stat"><span>已消</span><b id="solPairs">0</b></div>
                </div>
                <div class="sol-actions">
                    <div class="sol-shape-pick" id="solShapePick">
                        <button class="sol-shape-btn" id="btnSolShape" type="button" aria-haspopup="listbox" aria-expanded="false" aria-label="牌阵形状">
                            <span class="sol-shape-ico" id="solShapeIco" data-shape="turtle" aria-hidden="true"><i></i><i></i><i></i></span>
                            <span class="sol-shape-label" id="solShapeLabel">乌龟阵</span>
                            <span class="sol-shape-caret" aria-hidden="true"></span>
                        </button>
                        <div class="sol-shape-menu hidden" id="solShapeMenu" role="listbox" aria-label="选择牌阵形状">
                            <button class="sol-shape-opt active" type="button" role="option" aria-selected="true" data-shape="turtle">
                                <span class="sol-shape-ico" data-shape="turtle" aria-hidden="true"><i></i><i></i><i></i></span>
                                <span class="sol-shape-opt-txt"><b>乌龟阵</b><i>经典五层 · 144 张</i></span>
                            </button>
                            <button class="sol-shape-opt" type="button" role="option" aria-selected="false" data-shape="pyramid">
                                <span class="sol-shape-ico" data-shape="pyramid" aria-hidden="true"><i></i><i></i><i></i></span>
                                <span class="sol-shape-opt-txt"><b>金字塔</b><i>层层收窄 · 144 张</i></span>
                            </button>
                            <button class="sol-shape-opt" type="button" role="option" aria-selected="false" data-shape="castle">
                                <span class="sol-shape-ico" data-shape="castle" aria-hidden="true"><i></i><i></i><i></i></span>
                                <span class="sol-shape-opt-txt"><b>城楼</b><i>宽阔底层 · 144 张</i></span>
                            </button>
                        </div>
                    </div>
                    <button class="btn ghost small" id="btnSolHint" type="button">提示</button>
                    <button class="btn ghost small" id="btnSolShuffle" type="button">洗牌</button>
                    <button class="btn ghost small" id="btnSolUndo" type="button">撤销</button>
                    <button class="btn ghost small" id="btnSolBack" type="button">返回</button>
                </div>
            </header>

            <div class="sol-board" id="solBoardWrap">
                <div class="sol-layer-tag" id="solLayerTag" data-layers="5">
                    <span class="sol-layer-stack" aria-hidden="true"><i></i><i></i><i></i><i></i><i></i></span>
                    <span id="solLayerText">5 层叠放</span>
                </div>
                <div class="sol-board-inner" id="solBoard"></div>
            </div>

            <div class="sol-tip" id="solTip"></div>

            <div class="sol-end hidden" id="solEnd">
                <div class="sol-end-card">
                    <h3 id="solEndTitle"></h3>
                    <p id="solEndStats"></p>
                    <p class="sol-end-reward" id="solEndReward"></p>
                    <div class="sol-end-btns">
                        <button class="btn gold" id="btnSolAgain" type="button">再来一局</button>
                        <button class="btn ghost" id="btnSolHome" type="button">回首页</button>
                    </div>
                </div>
            </div>
        </div>
    </div>
</main>
`;