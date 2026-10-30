/* 青岛麻将 · 视图：设置弹窗与规则说明弹窗 */
'use strict';

var VIEW_MODALS = `
<!-- ============================ 设置弹窗 ============================ -->
<div class="modal hidden" id="settingsModal">
    <div class="modal-mask" id="btnCloseSettingsMask"></div>
    <div class="modal-card">
        <header class="modal-head">
            <h2>设置</h2>
            <button class="icon-btn close" id="btnCloseSettings" title="关闭">✕</button>
        </header>

        <div class="modal-body">
            <section class="set-group">
                <h3>玩家</h3>
                <p class="player-now">当前玩家：<b id="playerNow">未命名玩家</b></p>
                <div class="field">
                    <label>昵称（牌桌上显示的名字）</label>
                    <input id="inputName" type="text" maxlength="12" placeholder="给自己起个名字"/>
                </div>
                <p class="hint" id="nameHint">昵称只存在本机浏览器，随时可以在这里改。</p>
            </section>

            <section class="set-group">
                <h3>规则</h3>
                <div class="set-grid">
                    <label class="pill-switch"><input type="checkbox" id="set258" checked/><i></i><span>必须 2/5/8 作将</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setSelfDraw"/><i></i><span>只允许自摸</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setPingDu"/><i></i><span>平胡 8 分</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setKouTing"/><i></i><span>允许扣听</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHuangDouble" checked/><i></i><span>荒庄后胡牌翻倍</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHun"/><i></i><span>启用混牌</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setChi" checked/><i></i><span>允许吃牌</span></label>
                </div>
            </section>

            <section class="set-group">
                <h3>对局</h3>
                <div class="set-row">
                    <div class="field">
                        <label>一炮多响</label>
                        <select id="setMultiWin">
                            <option value="NEAREST">只算最近一家</option>
                            <option value="ALL">全部算胡</option>
                            <option value="FIRST">只算第一家</option>
                        </select>
                    </div>
                    <div class="field">
                        <label>出牌时限（秒）</label>
                        <input id="setTurnSeconds" type="number" min="5" max="60" value="15"/>
                    </div>
                </div>
                <p class="hint">超时未出牌会自动打出一张；超时未响应吃碰杠胡则自动过。</p>
            </section>

            <section class="set-group">
                <h3>桌面主题</h3>
                <div class="theme-grid" id="themeGrid">
                    <button class="theme-card" type="button" data-theme="sea">
                        <span class="theme-thumb thumb-sea"></span><span>栈桥夜色</span>
                    </button>
                    <button class="theme-card" type="button" data-theme="felt">
                        <span class="theme-thumb thumb-felt"></span><span>翡翠绒布</span>
                    </button>
                    <button class="theme-card" type="button" data-theme="night">
                        <span class="theme-thumb thumb-night"></span><span>墨玉暗纹</span>
                    </button>
                </div>
            </section>
        </div>

        <footer class="modal-foot">
            <button class="btn ghost" id="btnResetSettings">恢复默认</button>
            <button class="btn gold" id="btnSaveSettings">完成</button>
        </footer>
    </div>
</div>

<!-- ============================ 规则说明 ============================ -->
<div class="modal hidden" id="rulesModal">
    <div class="modal-mask" id="btnCloseRulesMask"></div>
    <div class="modal-card rules-card">
        <header class="modal-head">
            <h2>规则说明</h2>
            <div class="rules-head-actions">
                <span class="rules-src">来自 README.md</span>
                <button class="icon-btn close" id="btnCloseRules" title="关闭">✕</button>
            </div>
        </header>
        <div class="modal-body rules-body" id="rulesBody">
            <p class="rules-loading">正在加载规则…</p>
        </div>
    </div>
</div>

<!-- ============================ 更新日志 ============================ -->
<!-- 和规则弹窗共用一套壳子，只是内容源换成 CHANGELOG.md -->
<div class="modal hidden" id="changelogModal">
    <div class="modal-mask" id="btnCloseChangelogMask"></div>
    <div class="modal-card rules-card">
        <header class="modal-head">
            <h2>更新日志</h2>
            <div class="rules-head-actions">
                <span class="rules-src">来自 CHANGELOG.md</span>
                <button class="icon-btn close" id="btnCloseChangelog" title="关闭">✕</button>
            </div>
        </header>
        <div class="modal-body rules-body changelog-body" id="changelogBody">
            <p class="rules-loading">正在加载更新日志…</p>
        </div>
    </div>
</div>
`;
