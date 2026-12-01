/* 青岛麻将 · 视图：设置弹窗与规则说明弹窗 */
'use strict';

var VIEW_MODALS = `
<!-- ============================ 设置弹窗 ============================ -->
<div class="modal hidden" id="settingsModal">
    <div class="modal-mask" id="btnCloseSettingsMask"></div>
    <div class="modal-card settings-card">
        <header class="modal-head settings-head">
            <button class="btn ghost settings-reset" id="btnResetSettings">恢复默认</button>
            <h2>设置</h2>
            <button class="btn gold settings-done" id="btnSaveSettings">完成</button>
        </header>

        <!-- 设置项多，改成纵向 tab：左边竖排，点哪个右边只显示哪一组 -->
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
                <!-- 一行三列：头像带提示 1 / 昵称输入组 1 / 称号选择 1 -->
                <div class="set-row set-row-inline name-row">
                    <button class="avatar-pick" id="btnPickAvatar" type="button" title="点击更换头像">
                        <span class="avatar-face" id="profileAvatar">&#127492;</span>
                        <span class="avatar-caption">点头像换</span>
                    </button>
                    <label class="name-field">
                        <span class="name-field-label">昵称</span>
                        <input id="inputName" class="name-input" type="text" maxlength="5" disabled placeholder="未命名"/>
                        <button class="name-edit-btn" id="btnEditName" type="button" title="修改昵称">✎</button>
                    </label>
                    <button class="title-pick" id="btnPickTitle" type="button" title="换称号">
                        <span class="title-pick-label">称号</span>
                        <span class="title-pick-val" id="profileTitle">初来乍到</span>
                        <span class="title-pick-caret">▾</span>
                    </button>
                </div>
                <div class="avatar-grid hidden" id="avatarGrid"></div>
                <div class="title-list hidden" id="titleList"></div>
                <p class="hint" id="nameHint">点头像换图片，点称号换荣誉称号。昵称点小铅笔才能改。</p>
            </section>

            <!-- 我的档案：只留 VIP、身份、积分，昵称和称号已经挪到上面一行了 -->
            <section class="set-group">
                <h3>我的档案</h3>
                <div class="profile-head">
                    <div class="profile-meta">
                        <div class="profile-line">
                            <span class="tag-vip" id="profileVip">VIP0</span>
                            <span class="tag-identity" id="profileIdentity">白丁</span>
                        </div>
                        <div class="profile-points" id="profilePoints">积分 0</div>
                    </div>
                </div>
                <p class="hint" id="profileHint">VIP 按累计充值升级；身份随积分成长。</p>
            </section>

            <!-- 数据安全：存档被改过 / 设备环境有风险（root、调试器、注入框架）时才露出来 -->
            <section class="set-group hidden" id="securityGroup">
                <h3>数据安全</h3>
                <p class="hint" id="securityHint"></p>
            </section>

            <!-- 首页顶栏只留「充值 + 分数」和设置：规则、日志收进设置里，想看的自然会进来找 -->
            <section class="set-group">
                <h3>帮助</h3>
                <p class="hint">规则看游戏内的规则说明，更新日志记着每一次改动。</p>
                <div class="set-help">
                    <button class="btn ghost" id="btnOpenRules" type="button">游戏规则</button>
                    <button class="btn ghost" id="btnOpenChangelog" type="button">更新日志</button>
                    <button class="btn ghost" id="btnOpenHistoryFromSettings" type="button">最近战绩</button>
                    <button class="btn ghost" id="btnReplayTutorial" type="button">新手引导</button>
                </div>
            </section>
            </div><!-- /panel player -->

            <div class="set-panel hidden" data-tab="rules">
            <section class="set-group">
                <h3>规则</h3>
                <div class="set-grid set-grid-rules">
                    <label class="pill-switch"><input type="checkbox" id="set258"/><i></i><span>必须 2/5/8 作将</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setSelfDraw"/><i></i><span>只允许自摸</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setPingDu"/><i></i><span>平度 8 张</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setKouTing" checked/><i></i><span>允许扣听</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHuangDouble" checked/><i></i><span>荒庄后胡牌翻倍</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setHun" checked/><i></i><span>启用混牌</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setChi" checked/><i></i><span>允许吃牌</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setTingHint" checked/><i></i><span>听牌提示</span></label>
                </div>
                <p class="hint">
                    「只允许自摸」勾选后，放炮胡和抢杠胡会一并禁用 — 没人能点炮胡你，你也不能抢别人补杠的胡。<br/>
                    「必须 2/5/8 作将」只卡普通屁胡：清一色、对对胡这类牌型胡不看将牌，手里有混牌时也不卡将。<br/>
                    「平度 8 张」勾上以后，胡牌时手里（含副露）必须有一门花色凑够 8 张，不够就胡不了；混牌按张数补到最多的那门里。只卡胡牌，不影响吃碰杠和扣听。<br/>
                    牌型已经配齐、却被「平度 8 张」或「2/5/8 作将」卡住时，手牌上方会写清差在哪（比如「平度 8 张：万子才 6 张，还差 2 张」），不用自己数。<br/>
                    「允许扣听」就是听牌后可以继续选打哪张（青岛麻将特色），扣听后摸什么打什么，胡了分数 ×2；关掉的话没有扣听按钮。<br/>
                    「荒庄后胡牌翻倍」：这一局流局没结束，下一局谁胡都 ×2，只加一次，连着荒庄也不叠加。<br/>
                    「启用混牌」关闭后，红中 / 发财 / 白板 就是普通字牌，不能当任何牌的万能替补。<br/>
                    「听牌提示」打开后，能扣听的牌角上会写「听N」，N 是听几张；只看提示，不影响出牌。
                </p>
            </section>

            <section class="set-group">
                <h3>对局</h3>
                <div class="set-row set-row-inline">
                    <label class="set-inline-label" for="setTurnSeconds">出牌时限</label>
                    <input id="setTurnSeconds" type="number" min="5" max="60" value="15"/>
                    <span class="set-inline-unit">秒</span>
                    <p class="hint set-inline-hint">超时未出牌自动打一张；超时未响应吃碰杠胡则自动过。</p>
                </div>
                <div class="set-row set-row-inline">
                    <label class="set-inline-label">电脑难度</label>
                    <div class="field set-radio-row" id="setAiLevelRow">
                        <label><input type="radio" name="setAiLevel" value="low"/>低级</label>
                        <label><input type="radio" name="setAiLevel" value="mid" checked/>中级</label>
                        <label><input type="radio" name="setAiLevel" value="high"/>高级</label>
                    </div>
                    <p class="hint set-inline-hint">低级不记牌不防守；中级看进张看听口；高级读牌河危险度、攻守权衡。</p>
                </div>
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
    </div>
</div>

<!-- ============================ 充值弹窗 ============================ -->
<div class="modal hidden" id="walletModal">
    <div class="modal-mask" id="btnCloseWalletMask"></div>
    <div class="modal-card wallet-card">
        <header class="modal-head wallet-head">
            <button class="btn ghost wallet-cancel" id="btnWalletCancel">取消</button>
            <h2>充值</h2>
            <button class="btn gold wallet-pay" id="btnWalletPay">去支付</button>
        </header>

        <div class="modal-body">
            <div class="wallet-balance">
                <span class="wallet-balance-label">当前分数</span>
                <b class="wallet-balance-value" id="walletBalance">--</b>
                <span class="wallet-balance-unit">分</span>
                <span class="wallet-rate-inline">1 元 = <b>20</b> 分，充得多送得多，198 元封顶翻倍</span>
            </div>

            <div class="wallet-picks" id="walletPicks">
                <!-- 分数和「多送 X」都由 wallet.js 按同一张档位表填，改档位只改那一处 -->
                <button class="wallet-pick" type="button" data-yuan="1"><b>1 元</b><span>20 分</span><em></em></button>
                <button class="wallet-pick" type="button" data-yuan="6"><b>6 元</b><span>-- 分</span><em></em></button>
                <button class="wallet-pick" type="button" data-yuan="30"><b>30 元</b><span>-- 分</span><em></em></button>
                <button class="wallet-pick" type="button" data-yuan="68"><b>68 元</b><span>-- 分</span><em></em></button>
                <button class="wallet-pick" type="button" data-yuan="198"><b>198 元</b><span>-- 分</span><em></em></button>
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
    </div>
</div>

<!-- ============================ 规则说明 ============================ -->
<div class="modal hidden" id="rulesModal">
    <div class="modal-mask" id="btnCloseRulesMask"></div>
    <div class="modal-card rules-card">
        <header class="modal-head">
            <h2>规则说明</h2>
            <div class="rules-head-actions">
                <span class="rules-src">青岛麻将规则</span>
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

<!-- ============================ 最近战绩 ============================ -->
<!-- 纯本机数据：只记打完的牌局，不调服务端，卸载即清空 -->
<div class="modal hidden" id="historyModal">
    <div class="modal-mask" id="btnCloseHistoryMask"></div>
    <div class="modal-card rules-card history-card">
        <header class="modal-head">
            <h2>最近战绩</h2>
            <div class="rules-head-actions">
                <button class="btn ghost history-share" id="btnShareHistory" type="button">生成战绩图</button>
                <button class="icon-btn close" id="btnCloseHistory" title="关闭">✕</button>
            </div>
        </header>
        <div class="modal-body rules-body history-body" id="historyBody"></div>
    </div>
</div>

<!-- ============================ 牌谱回放 ============================ -->
<!-- 点「最近战绩」里的一条，把这一手记下来的对局日志一步一步放出来 -->
<div class="modal hidden" id="replayModal">
    <div class="modal-mask" id="btnCloseReplayMask"></div>
    <div class="modal-card replay-card">
        <header class="modal-head">
            <h2>牌谱回放</h2>
            <div class="rules-head-actions">
                <button class="icon-btn close" id="btnCloseReplay" title="关闭">✕</button>
            </div>
        </header>
        <p class="replay-meta" id="replayMeta"></p>
        <!-- 四家当时的手牌：跟着步骤走，摸到什么、打出什么都在这里高亮 -->
        <div class="replay-seats hidden" id="replaySeats"></div>
        <div class="modal-body replay-body" id="replayBody"></div>
        <footer class="modal-foot replay-foot">
            <button class="btn ghost small" id="btnReplayPrev" type="button">上一步</button>
            <button class="btn gold small" id="btnReplayPlay" type="button">播放</button>
            <button class="btn ghost small" id="btnReplayNext" type="button">下一步</button>
            <span class="replay-count" id="replayCount">0 / 0</span>
        </footer>
    </div>
</div>

<!-- ============================ 战绩分享图 ============================ -->
<!-- 画在 canvas 上的一张图，可以存相册也可以走系统分享 -->
<div class="modal hidden" id="shareModal">
    <div class="modal-mask" id="btnCloseShareMask"></div>
    <div class="modal-card share-card">
        <header class="modal-head">
            <h2>战绩图</h2>
            <div class="rules-head-actions">
                <button class="icon-btn close" id="btnCloseShare" title="关闭">✕</button>
            </div>
        </header>
        <div class="modal-body share-body">
            <img class="share-preview" id="sharePreview" alt="战绩图"/>
        </div>
        <footer class="modal-foot">
            <button class="btn ghost" id="btnSaveShare" type="button">存到相册</button>
            <button class="btn gold" id="btnSendShare" type="button">分享给好友</button>
        </footer>
    </div>
</div>

<!-- ============================ 二次确认 ============================ -->
<!-- 盖在结算面板（z-index 95）和骰子（96）上面：牌局中按返回时先问一句 -->
<div class="modal hidden" id="confirmModal">
    <div class="modal-mask" id="btnCloseConfirmMask"></div>
    <div class="modal-card confirm-card">
        <header class="modal-head">
            <h2 id="confirmTitle">请确认</h2>
        </header>
        <div class="modal-body">
            <p class="confirm-text" id="confirmText"></p>
        </div>
        <footer class="modal-foot">
            <button class="btn ghost" id="btnConfirmCancel" type="button">取消</button>
            <button class="btn gold" id="btnConfirmOk" type="button">确定</button>
        </footer>
    </div>
</div>

<!-- ============================ 文字输入 ============================ -->
<!-- 手动连接房主（模拟器 / 跨网段调试用）：输入 IP:端口 -->
<div class="modal hidden" id="promptModal">
    <div class="modal-mask" id="btnClosePromptMask"></div>
    <div class="modal-card confirm-card">
        <header class="modal-head">
            <h2 id="promptTitle">请输入</h2>
        </header>
        <div class="modal-body">
            <p class="confirm-text" id="promptText"></p>
            <input class="prompt-input" id="promptInput" type="text" autocomplete="off" spellcheck="false" />
        </div>
        <footer class="modal-foot">
            <button class="btn ghost" id="btnPromptCancel" type="button">取消</button>
            <button class="btn gold" id="btnPromptOk" type="button">确定</button>
        </footer>
    </div>
</div>
`;

/* ------------------------------------------------------------------ */
/* 二次确认弹窗                                                        */
/* ------------------------------------------------------------------ */

/** 点「确定」时执行的回调；关闭/取消时清掉，避免误触上一件事 */
var confirmAction = null;

/**
 * 打开确认框。
 *
 * @param {Object} opts {title, text, okText, cancelText, onOk}
 */
function openConfirm(opts) {
    opts = opts || {};
    $('confirmTitle').textContent = opts.title || '请确认';
    $('confirmText').textContent = opts.text || '';
    $('btnConfirmOk').textContent = opts.okText || '确定';
    $('btnConfirmCancel').textContent = opts.cancelText || '取消';
    confirmAction = typeof opts.onOk === 'function' ? opts.onOk : null;
    show($('confirmModal'));
}

function closeConfirm() {
    confirmAction = null;
    hide($('confirmModal'));
}

function initConfirm() {
    $('btnConfirmOk').addEventListener('click', function () {
        var fn = confirmAction;
        closeConfirm();
        if (fn) {
            fn();
        }
    });
    $('btnConfirmCancel').addEventListener('click', closeConfirm);
    $('btnCloseConfirmMask').addEventListener('click', closeConfirm);
}

/* ------------------------------------------------------------------ */
/* 文字输入弹窗                                                        */
/* ------------------------------------------------------------------ */

/** 当前输入弹窗的 Promise 回调；关闭时清空 */
var promptResolve = null;
/** 弹窗按钮事件只绑一次 */
var promptInited = false;

/**
 * 打开输入框，返回 Promise：确定 → 输入内容（已去空格），取消/关闭 → null。
 *
 * @param {Object} opts {title, text, value, placeholder}
 * @returns {Promise<string|null>}
 */
function openPrompt(opts) {
    opts = opts || {};
    if (!promptInited) {
        promptInited = true;
        $('btnPromptOk').addEventListener('click', function () {
            finishPrompt(($('promptInput').value || '').trim());
        });
        $('btnPromptCancel').addEventListener('click', function () {
            finishPrompt(null);
        });
        $('btnClosePromptMask').addEventListener('click', function () {
            finishPrompt(null);
        });
        $('promptInput').addEventListener('keydown', function (e) {
            if (e.key === 'Enter') {
                finishPrompt(($('promptInput').value || '').trim());
            }
        });
    }
    return new Promise(function (resolve) {
        promptResolve = resolve;
        $('promptTitle').textContent = opts.title || '请输入';
        $('promptText').textContent = opts.text || '';
        var input = $('promptInput');
        input.value = opts.value || '';
        input.placeholder = opts.placeholder || '';
        show($('promptModal'));
        // 等弹窗动画起来再聚焦，否则移动端键盘会把布局顶乱
        setTimeout(function () {
            try {
                input.focus();
                input.select();
            } catch (e) { /* 忽略 */ }
        }, 80);
    });
}

/** 关闭输入弹窗并把结果交给 Promise */
function closePrompt() {
    finishPrompt(null);
}

function finishPrompt(value) {
    hide($('promptModal'));
    var r = promptResolve;
    promptResolve = null;
    if (r) {
        r(value);
    }
}
