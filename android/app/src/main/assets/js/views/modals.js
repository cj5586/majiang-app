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

        <!-- 设置项多，一屏塞不下，改成横向 tab：点哪个只显示哪一组，不用上下找 -->
        <nav class="set-tabs" id="setTabs">
            <button class="set-tab active" type="button" data-tab="player">玩家</button>
            <button class="set-tab" type="button" data-tab="rules">规则</button>
            <button class="set-tab" type="button" data-tab="sound">声音</button>
            <button class="set-tab" type="button" data-tab="theme">配色</button>
            <button class="set-tab" type="button" data-tab="desk">桌面</button>
            <button class="set-tab" type="button" data-tab="face">牌面</button>
        </nav>

        <div class="modal-body">
            <div class="set-panel" data-tab="player">
            <section class="set-group">
                <h3>玩家</h3>
                <p class="player-now">当前玩家：<b id="playerNow">未命名玩家</b></p>
                <div class="field">
                    <label>昵称（牌桌上显示的名字）</label>
                    <input id="inputName" type="text" maxlength="12" placeholder="给自己起个名字"/>
                </div>
                <p class="hint" id="nameHint">昵称只存在本机浏览器，随时可以在这里改。</p>
            </section>

            <!-- 首页顶栏只留「充值 + 分数」和设置：规则、日志收进设置里，想看的自然会进来找 -->
            <section class="set-group">
                <h3>帮助</h3>
                <p class="hint">规则以项目根目录的 README.md 为准，更新日志记着每一次改动。</p>
                <div class="set-help">
                    <button class="btn ghost" id="btnOpenRules" type="button">游戏规则</button>
                    <button class="btn ghost" id="btnOpenChangelog" type="button">更新日志</button>
                </div>
            </section>
            </div><!-- /panel player -->

            <div class="set-panel hidden" data-tab="rules">
            <section class="set-group">
                <h3>规则</h3>
                <div class="set-grid">
                    <label class="pill-switch"><input type="checkbox" id="set258" checked/><i></i><span>必须 2/5/8 作将</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setSelfDraw"/><i></i><span>只允许自摸</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setPingDu"/><i></i><span>平度 8 张</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setKouTing"/><i></i><span>允许扣听</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHuangDouble" checked/><i></i><span>荒庄后胡牌翻倍</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHun" checked/><i></i><span>启用混牌</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setChi" checked/><i></i><span>允许吃牌</span></label>
                </div>
            </section>

            <section class="set-group">
                <h3>对局</h3>
                <div class="set-row">
                    <div class="field">
                        <label>出牌时限（秒）</label>
                        <input id="setTurnSeconds" type="number" min="5" max="60" value="15"/>
                    </div>
                </div>
                <p class="hint">超时未出牌会自动打出一张；超时未响应吃碰杠胡则自动过。</p>
            </section>

            </div><!-- /panel rules -->

            <div class="set-panel hidden" data-tab="sound">
            <section class="set-group">
                <h3>声音</h3>
                <p class="hint">三路各有自己的音量，拖到 0 就是关掉；调好会记在本机，下次打开还是这个样子。</p>
                <div class="field">
                    <label>背景音乐 <b class="vol-now" id="musicNow">60%</b></label>
                    <input class="vol-slider" id="setMusic" data-sound="1" type="range" min="0" max="100" step="1" value="60"/>
                </div>
                <div class="field">
                    <label>动作播报 <b class="vol-now" id="sfxNow">60%</b></label>
                    <input class="vol-slider" id="setSfx" data-sound="1" type="range" min="0" max="100" step="1" value="60"/>
                </div>
                <div class="field">
                    <label>催促说话 <b class="vol-now" id="voiceNow">60%</b></label>
                    <input class="vol-slider" id="setVoice" data-sound="1" type="range" min="0" max="100" step="1" value="60"/>
                </div>
                <p class="hint">背景音乐一进页面就响，一直放到你把它拉到 0 为止；动作播报会把碰、吃、杠、扭、胡和打出去的牌念出来（比如「二万」「东风」），跟音乐各响各的；催促说话是催你快出牌的那几句。</p>
                <p class="hint">拖动滑杆时当场就能听出大小，松手才记住。</p>
            </section>
            <section class="set-group">
                <h3>嗓子和嘴</h3>
                <p class="hint">念牌用的是系统自带的语音包，<b class="vol-now" id="voiceCount">检测中</b>。选完立刻念同一句试听，换来换去比一比就知道了。</p>
                <div class="field">
                    <label>音色角色 <b class="vol-now" id="toneNow">原声（不加工）</b></label>
                    <select id="setVoiceTone"></select>
                </div>
                <div class="field">
                    <label>朗读音色 <b class="vol-now" id="voiceNameNow">跟随系统</b></label>
                    <select id="setVoiceName"></select>
                </div>
                <div class="field">
                    <label>出牌报牌 <b class="vol-now" id="reportNow">关键牌</b></label>
                    <select id="setReportMode">
                        <option value="key">关键牌 + 俏皮话</option>
                        <option value="all">每张都念</option>
                        <option value="off">不念，只留响声</option>
                    </select>
                </div>
                <p class="hint">角色是在系统音色上面叠的语速和音高：同一个嗓子，压低了是中年男声，抬上去是清亮女声，语速一放慢就成了慢性子。两个一起挑，挑到听着像牌桌上有人开口为止。</p>
                <p class="hint">系统里音色少的话：Windows 走「设置 → 时间和语言 → 语音 → 管理语音」加中文语音包，安卓看系统的「文字转语音」引擎，装完刷新页面就出现在下拉里。明星真人的声音是版权录音，浏览器合不出来，只能用角色把调子调近一点。</p>
                <p class="hint">默认每张打出的牌都念一句：四家轮着报，一句说完再说下一句，谁也不会把别人的话掐掉；碰杠胡这类大动作会插到前面先喊。嫌啰嗦就选「关键牌」，只念八万、幺鸡和字牌。</p>
            </section>
            <section class="set-group">
                <h3>三个牌搭子</h3>
                <p class="hint">人机对战里那三家电脑各有一副自己的嗓子：一个老头、一个小孩、一个老太太，出牌、碰杠胡都用自己的嗓门喊。你自己出牌借的是第四副（小女孩），四个人一开口就分得清谁是谁。点名字听一句。</p>
                <div class="ai-voices" id="aiVoiceList"></div>
            </section>
            </div><!-- /panel sound -->

            <div class="set-panel hidden" data-tab="theme">
            <section class="set-group">
                <h3>主题配色</h3>
                <p class="hint">管的是页面底色和金色调子，点完立刻生效；图片套系的背景也收在这一组里。
                    <button class="skin-reset" type="button" data-reset-skin="theme">本组恢复默认</button></p>
                <div class="skin-grid" id="themeGrid">
                    <button class="skin-card" type="button" data-theme="sea">
                        <span class="theme-thumb thumb-sea"></span><span>栈桥夜色</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="felt">
                        <span class="theme-thumb thumb-felt"></span><span>翡翠绒布</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="night">
                        <span class="theme-thumb thumb-night"></span><span>墨玉暗纹</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="jade">
                        <span class="theme-thumb thumb-jade"></span><span>青瓷玉色</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="plum">
                        <span class="theme-thumb thumb-plum"></span><span>紫檀鎏金</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="lacquer">
                        <span class="theme-thumb thumb-lacquer"></span><span>朱漆海棠</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="ink">
                        <span class="theme-thumb thumb-ink"></span><span>水墨烟青</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="sand">
                        <span class="theme-thumb thumb-sand"></span><span>胡桃暖棕</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="bamboo">
                        <span class="theme-thumb thumb-bamboo"></span><span>竹影青碧</span>
                    </button>
                    <button class="skin-card" type="button" data-theme="amber">
                        <span class="theme-thumb thumb-amber"></span><span>琥珀金砂</span>
                    </button>
                </div>
            </section>
            </div><!-- /panel theme -->

            <div class="set-panel hidden" data-tab="desk">
            <section class="set-group">
                <h3>桌面</h3>
                <p class="hint">只管牌桌那圈台面，页面底色不受影响；跟牌面花纹分开选，图片套系的桌面也会出现在这里。
                    <button class="skin-reset" type="button" data-reset-skin="desk">本组恢复默认</button></p>
                <div class="skin-grid" id="deskGrid">
                    <button class="skin-card" type="button" data-desk="felt">
                        <span class="theme-thumb thumb-desk thumb-desk-felt"></span><span>翡翠绒布</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="forest">
                        <span class="theme-thumb thumb-desk thumb-desk-forest"></span><span>墨林深绿</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="wine">
                        <span class="theme-thumb thumb-desk thumb-desk-wine"></span><span>酒红缎面</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="indigo">
                        <span class="theme-thumb thumb-desk thumb-desk-indigo"></span><span>靛蓝夜桌</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="wood">
                        <span class="theme-thumb thumb-desk thumb-desk-wood"></span><span>胡桃木纹</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="onyx">
                        <span class="theme-thumb thumb-desk thumb-desk-onyx"></span><span>黑檀光面</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="palace">
                        <span class="theme-thumb thumb-desk thumb-desk-palace"></span><span>金銮殿</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="folk">
                        <span class="theme-thumb thumb-desk thumb-desk-folk"></span><span>市井草庐</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="jiangnan">
                        <span class="theme-thumb thumb-desk thumb-desk-jiangnan"></span><span>江南园林</span>
                    </button>
                    <button class="skin-card" type="button" data-desk="dunhuang">
                        <span class="theme-thumb thumb-desk thumb-desk-dunhuang"></span><span>敦煌沙丘</span>
                    </button>
                </div>
            </section>
            </div><!-- /panel desk -->

            <div class="set-panel hidden" data-tab="face">
            <section class="set-group">
                <h3>牌面</h3>
                <p class="hint">正反成套换，不能分开挑：左边是正面，右边是反面。牌上的字和花色不动，图片套系的牌面也会出现在这里。
                    <button class="skin-reset" type="button" data-reset-skin="face">本组恢复默认</button></p>
                <div class="skin-grid" id="faceGrid">
                    <button class="skin-card face-card" type="button" data-face="ivory">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-ivory"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-ivory"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>象牙素面</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="jade">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-jade"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-jade"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>青玉纹</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="bamboo">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-bamboo"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-bamboo"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>竹节纹</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="silk">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-silk"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-silk"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>绢帛暗纹</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="stone">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-stone"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-stone"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>青石纹</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="sandal">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-sandal"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-sandal"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>檀木纹</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="lotus">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-lotus"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-lotus"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>缠枝莲</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="anime">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-anime"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-anime"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>动漫</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="diva">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-diva"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-diva"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>女伶</span>
                    </button>
                    <button class="skin-card face-card" type="button" data-face="palace">
                        <span class="thumb-pair">
                            <span class="thumb-slot"><span class="theme-thumb thumb-face thumb-face-palace"></span><i class="thumb-tag">正</i></span>
                            <span class="thumb-slot"><span class="theme-thumb thumb-back thumb-back-palace"></span><i class="thumb-tag">反</i></span>
                        </span>
                        <span>宫廷</span>
                    </button>
                </div>
            </section>

            </div><!-- /panel face -->
        </div>

        <footer class="modal-foot">
            <button class="btn ghost" id="btnResetSettings">恢复默认</button>
            <button class="btn gold" id="btnSaveSettings">完成</button>
        </footer>
    </div>
</div>

<!-- ============================ 充值弹窗 ============================ -->
<div class="modal hidden" id="walletModal">
    <div class="modal-mask" id="btnCloseWalletMask"></div>
    <div class="modal-card wallet-card">
        <header class="modal-head">
            <h2>充值</h2>
            <button class="icon-btn close" id="btnCloseWallet" title="关闭">✕</button>
        </header>

        <div class="modal-body">
            <div class="wallet-balance">
                <span class="wallet-balance-label">当前分数</span>
                <b class="wallet-balance-value" id="walletBalance">--</b>
                <span class="wallet-balance-unit">分</span>
            </div>
            <p class="wallet-rate">1 元 = <b>20</b> 分，充多少按这个折算，到账直接变成分数。</p>

            <div class="wallet-picks" id="walletPicks">
                <button class="wallet-pick" type="button" data-yuan="1"><b>1 元</b><span>20 分</span></button>
                <button class="wallet-pick" type="button" data-yuan="6"><b>6 元</b><span>120 分</span></button>
                <button class="wallet-pick" type="button" data-yuan="30"><b>30 元</b><span>600 分</span></button>
                <button class="wallet-pick" type="button" data-yuan="68"><b>68 元</b><span>1360 分</span></button>
                <button class="wallet-pick" type="button" data-yuan="198"><b>198 元</b><span>3960 分</span></button>
            </div>

            <div class="wallet-custom">
                <div class="field">
                    <label>自定义金额（元）</label>
                    <input id="walletYuan" type="number" min="1" max="10000" step="1" value="1"/>
                </div>
                <div class="wallet-preview">到账 <b id="walletPoints">20</b> 分</div>
            </div>

            <div class="wallet-channels" id="walletChannels">
                <button class="wallet-channel active" type="button" data-channel="wechat">
                    <span class="wallet-channel-ico wechat">微</span>
                    <b>微信支付</b>
                </button>
                <button class="wallet-channel" type="button" data-channel="alipay">
                    <span class="wallet-channel-ico alipay">支</span>
                    <b>支付宝</b>
                </button>
            </div>

            <p class="hint">付款到账之后才加分，没到账不会加分；付完等页面提示「已到账」再离开。</p>
            <div class="msg" id="walletMsg"></div>
        </div>

        <footer class="modal-foot">
            <button class="btn ghost" id="btnWalletCancel">取消</button>
            <button class="btn gold" id="btnWalletPay">去支付</button>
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
