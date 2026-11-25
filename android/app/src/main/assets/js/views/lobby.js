/* 青岛麻将 · 视图：房间等待 */
'use strict';

var VIEW_LOBBY = `
<!-- ============================ 房间等待 ============================ -->
<main id="lobby" class="hidden">
    <header class="brand-bar">
        <div class="brand">
            <div class="seal">雀</div>
            <div class="brand-text">
                <h1>房间等待</h1>
                <p id="lobbyName"></p>
            </div>
        </div>
        <button class="icon-btn" id="btnOpenRulesLobby" title="游戏规则">
            <svg viewBox="0 0 24 24" width="18" height="18" aria-hidden="true">
                <path fill="currentColor"
                      d="M5 3h9a3 3 0 0 1 3 3v15a2 2 0 0 0-2-2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2zm1 4v2h8V7H6zm0 4v2h8v-2H6z"/>
                <path fill="currentColor"
                      d="M19 6.5a3 3 0 0 1 1.9 2.8v12.2a2.5 2.5 0 0 1-2.5 2.5H7a1 1 0 0 1 0-2h11.4c.3 0 .6-.3.6-.6V9.3c0-.4-.2-.7-.5-.9z"/>
            </svg>
            <span>规则</span>
        </button>
    </header>

    <section class="card">
        <div class="code-row">
            <div>
                <span class="code-label">房间号</span>
                <div class="room-code" id="lobbyCode">------</div>
            </div>
            <button class="btn ghost" id="btnCopyCode">复制房号</button>
        </div>
        <!-- 开房时把这一桌的规则列出来：联机进来的牌友也能先看清怎么打 -->
        <div class="lobby-rules" id="lobbyRules"></div>
        <div class="seat-list" id="lobbySeats"></div>
        <div class="row" style="margin-top:18px">
            <button class="btn gold" id="btnReady">准备</button>
            <button class="btn" id="btnAddAi">添加电脑</button>
            <button class="btn danger ghost-red" id="btnLeaveLobby">离开房间</button>
        </div>
        <!-- 分数见底时挡在开局前面：0 分开不了局，进来直接把广告拉起来，
             这里只留一个再次观看的入口，不再摆一行「分数已见底」的提示 -->
        <div class="loan-row hidden" id="lobbyLoanRow">
            <button class="btn gold" id="btnLobbyLoan">看广告借分</button>
        </div>
        <div class="hint" id="lobbyHint">四人到齐后由房主开始，空位可用电脑补齐。</div>
        <div class="msg" id="lobbyMsg"></div>
    </section>
</main>
`;
