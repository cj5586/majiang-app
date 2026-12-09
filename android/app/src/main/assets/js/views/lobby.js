/* 青岛麻将 · 视图：房间等待（改版对齐 UI 原型：左房号大卡 + 右座位网格） */
'use strict';

var VIEW_LOBBY = `
<!-- ============================ 房间等待 ============================ -->
<main id="lobby" class="hidden">
    <div class="lb">
        <div class="lb-bg"></div>
        <div class="lb-frame">
            <header class="lb-top">
                <div class="seal">雀</div>
                <div class="lb-title">
                    <h1>房间等待</h1>
                    <p id="lobbyName"></p>
                </div>
                <div class="lb-top-right">
                    <span class="chip">4 人桌</span>
                    <button class="btn ghost small lb-rule-btn" id="btnOpenRulesLobby" type="button" title="游戏规则">规则</button>
                </div>
            </header>

            <div class="lb-grid">
                <div class="room-card">
                    <span class="lab">房 间 号</span>
                    <div class="room-code-big" id="lobbyCode">------</div>
                    <div class="room-rules" id="lobbyRules"></div>
                    <!-- O-35：房主把这行念给朋友，对方用「房间号加入」直接进；跨网段填地址也照这行 -->
                    <div class="room-conn" id="lobbyConn"></div>
                    <div class="room-btns">
                        <button class="btn ghost small" id="btnCopyCode" type="button">复制房号</button>
                        <button class="btn ghost small hidden" id="btnCopyConn" type="button">复制地址</button>
                        <!-- OO-06：房主出示一张码，朋友用相机扫一下就用浏览器打开这一桌 -->
                        <button class="btn ghost small hidden" id="btnShowJoinQr" type="button">扫码进房</button>
                    </div>
                </div>
                <div class="seats" id="lobbySeats"></div>
            </div>

            <div class="lb-foot">
                <span class="hint" id="lobbyHint"></span>
                <div class="lb-foot-btns">
                    <button class="btn ghost" id="btnAddAi" type="button">添加电脑</button>
                    <button class="btn ghost danger" id="btnLeaveLobby" type="button">离开房间</button>
                    <button class="btn gold big" id="btnReady" type="button">准备</button>
                </div>
            </div>

            <!-- 分数见底时挡在开局前面：0 分开不了局 -->
            <div class="loan-row hidden" id="lobbyLoanRow">
                <button class="btn gold" id="btnLobbyLoan" type="button">看广告借分</button>
            </div>
            <div class="msg" id="lobbyMsg"></div>
        </div>
    </div>
</main>
`;
