/* 青岛麻将 · 视图：设置弹窗与规则说明弹窗 */
'use strict';

var VIEW_MODALS = `
<!-- ============================ 设置弹窗 ============================ -->
<div class="modal hidden" id="settingsModal">
    <div class="modal-mask" id="btnCloseSettingsMask"></div>
    <div class="modal-card st-card">
        <button class="st-x" id="btnCloseSettings" type="button" aria-label="关闭设置">&#10005;</button>
        <header class="st-head">
            <h2>设 置</h2>
            <p>手感、声音、牌桌 —— 改完立刻生效，不用重开</p>
        </header>

        <div class="st-grid">
            <!-- 左侧整列：个人卡 + 竖向 tab -->
            <aside class="st-side">
            <!-- 竖向 tab：改成左侧一列，点哪项右边换哪块 -->
            <nav class="set-tabs" id="setTabs">
                <button class="set-tab active" type="button" data-tab="player">玩家</button>
                <button class="set-tab" type="button" data-tab="rules">规则</button>
                <button class="set-tab" type="button" data-tab="sound">声音</button>
                <button class="set-tab" type="button" data-tab="theme">配色</button>
                <button class="set-tab" type="button" data-tab="desk">桌面</button>
                <button class="set-tab" type="button" data-tab="face">牌面</button>
            </nav>


            </aside>

            <div class="st-panels">
                <!-- 原有的 tab 面板（player/rules/sound/theme/desk/face）全部保留，
                     只是挪到 st-grid 右侧列；set-tabs 和 set-tab 由 JS 绑定控制切换 -->

                <div class="modal-body">
            <div class="set-panel" data-tab="player">
            <!-- 玩家 tab：左边只放「我是谁」（头像 / 名字 / 称号 / VIP / 三统计），
                 右边一列才是能改的东西（昵称、头像、称号、帮助）——改的地方和看的地方分开 -->
            <div class="st-pl">
            <aside class="st-card pcard">
                <div class="pcard-ava" id="profileAvatar">&#127492;</div>
                <div class="pcard-info">
                    <div class="pcard-name" id="stProfName">玩家<i id="stProfLoc">-</i></div>
                    <div class="pcard-title" id="stProfTitle">称号 · 初来乍到</div>
                    <div class="pcard-vip">
                        <b id="profileVip">VIP0</b>
                        <span class="pcard-identity" id="profileIdentity">白丁</span>
                        <span class="pcard-hint" id="stVipHint">再充 100 元升 VIP1</span>
                    </div>
                </div>
                <div class="pcard-stats">
                    <div><b id="stStatScore">0</b><span>牌局分</span></div>
                    <div><b id="stStatHands">0</b><span>总局</span></div>
                    <div><b id="stStatWin">0%</b><span id="stStatWinLabel">胜率</span></div>
                </div>
                <div class="pcard-points" id="profilePoints">身份分 0</div>
            </aside>

            <div class="st-pl-edit">
            <section class="set-group">
                <h3>昵称与称号</h3>
                <div class="set-row set-row-inline name-row">
                    <label class="name-field">
                        <span class="name-field-label">昵称</span>
                        <input id="inputName" class="name-input" type="text" maxlength="8" disabled placeholder="未命名"/>
                    </label>
                    <button class="st-mini ghost" id="btnEditName" type="button">改昵称</button>
                </div>
                <div class="set-row set-row-inline name-row">
                    <button class="title-pick" id="btnPickTitle" type="button" title="换称号">
                        <span class="title-pick-label">称号</span>
                        <span class="title-pick-val" id="profileTitle">初来乍到</span>
                        <span class="title-pick-caret">&#9662;</span>
                    </button>
                    <button class="st-mini" id="btnPickAvatar" type="button">换头像</button>
                </div>
                <div class="avatar-grid hidden" id="avatarGrid"></div>
                <div class="title-list hidden" id="titleList"></div>
                <p class="hint" id="nameHint">点头像换图片，点称号换荣誉称号。昵称点小铅笔才能改。</p>
                <p class="hint hidden" id="profileHint">VIP 按累计充值升级；身份随积分成长。</p>
            </section>

            <section class="set-group">
                <h3>字号</h3>
                <!-- O-17：三档字号。标准就是现在这份定稿，大 / 特大只把要读的字放大，
                     牌宽、间距、一屏四家都不动；选完立刻生效并记在本机 -->
                <div class="field set-radio-row" id="setFontRow">
                    <button class="font-tier active" type="button" data-font="std">标准</button>
                    <button class="font-tier" type="button" data-font="big">大</button>
                    <button class="font-tier" type="button" data-font="huge">特大</button>
                </div>
                <p class="hint">牌面上的字、结算那一行、设置页和首页的说明会跟着变大；牌的大小不变，一屏还是四家。</p>
            </section>

            <section class="set-group">
                <h3>帮助</h3>
                <div class="set-help">
                    <button class="btn ghost" id="btnOpenRules" type="button">游戏规则</button>
                    <button class="btn ghost" id="btnOpenChangelog" type="button">更新日志</button>
                    <button class="btn ghost" id="btnOpenHistoryFromSettings" type="button">最近战绩</button>
                    <button class="btn ghost" id="btnReplayTutorial" type="button">新手引导</button>
                    <button class="btn ghost" id="btnExportRunLog" type="button">导出运行日志</button>
                </div>
                <p class="hint" id="exportLogHint">遇到问题（卡住、分数不对、闪退）先点「导出运行日志」，会把最近 500 条异常记录存成文件放到「下载 / 麻将App」，发给客服就能对上现场。</p>
            </section>

            <section class="set-group hidden" id="securityGroup">
                <h3>数据安全</h3>
                <p class="hint" id="securityHint"></p>
                <button class="btn ghost hidden" id="btnAckWriteFail" type="button">知道了，不再提示</button>
            </section>

            <section class="set-group" id="archiveGroup">
                <h3>存档</h3>
                <p class="hint" id="archiveHint"></p>
                <p class="hint" id="archiveBackup"></p>
            </section>
            </div><!-- /st-pl-edit -->
            </div><!-- /st-pl -->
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
                    <label class="pill-switch"><input type="checkbox" id="setVibrate" checked/><i></i><span>震动反馈</span></label>
                    <label class="pill-switch"><input type="checkbox" id="setEcoMode"/><i></i><span>省电模式</span></label>
                    <p class="hint set-eco-hint">省电模式：停掉首页与牌桌装饰光的呼吸、流转，翻牌/出牌这些操作动效照常。机器发烫或旧机型建议打开。</p>
                    <label class="pill-switch"><input type="checkbox" id="setFastDeal"/><i></i><span>精简发牌</span></label>
                    <p class="hint set-eco-hint">精简发牌：跳过一家一家抓牌的过场，开局直接把 13 张牌发到手里。想看抓牌过程就关掉它。</p>
                </div>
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
        </div><!-- /st-grid -->
        <footer class="st-foot">
            <span>改设置不会影响正在进行的牌局</span>
            <div>
                <button class="btn ghost" id="btnResetSettings">恢复默认</button>
                <button class="btn gold" id="btnSaveSettings">保存</button>
            </div>
        </footer>
    </div>
    </div><!-- /modal-card -->
</div><!-- /settingsModal -->

<!-- ============================ 充值弹窗 ============================ -->
<div class="modal hidden" id="walletModal">
    <div class="modal-mask" id="btnCloseWalletMask"></div>
    <div class="modal-card wl-card">
        <div class="wl">
            <div class="wl-top">
                <div class="wl-balence">
                    <span>钱包余额</span>
                    <b id="walletBalance">--</b><em>分</em>
                    <i>≈ ¥<span id="walletYuanHint">0</span> · 1 元 = 20 分</i>
                </div>
                <div class="wl-hint"><i></i>充值得积分，积分只用来打牌，不可提现</div>
            </div>

            <div class="wl-main">
                <div class="wl-left">
                    <div class="wl-label">选 金 额</div>
                    <div class="wl-picks" id="walletPicks"></div>

                    <div class="wl-label">付 款 方 式</div>
                    <div class="wl-ch">
                        <div class="wl-cht active" data-channel="wechat"><i>微</i><b>微信支付</b><u></u></div>
                        <div class="wl-cht" data-channel="alipay"><i>支</i><b>支付宝</b><u></u></div>
                    </div>

                    <button class="wl-pay" id="btnWalletPay" type="button">
                        <span>立即支付 ¥1</span>
                        <em>到账 <b id="walletPoints">20</b> 分 · 1 元 = 20 分</em>
                    </button>
                    <div class="wl-note">下单后 3 秒内自动到账；没到账点这里查单</div>

                    <div class="wl-faq">
                        <div><b>到 账</b><span>支付成功 3 秒内入账<br>超时点查单，不会重复扣款</span></div>
                        <div><b>规 则</b><span>1 元 = 20 分，单笔上限 10000 元<br>积分只抵对局底分，不可提现</span></div>
                        <div><b>客 服</b><span>对账问题 10:00–24:00 在线<br>报房号 + 订单号更快定位</span></div>
                    </div>
                </div>

                <div class="wl-right">
                    <div class="wl-label">最 近 流 水</div>
                    <div class="wl-list" id="walletFlow">
                        <div class="wl-flow-empty">暂无充值记录（本机不存充值流水，展示最近对局输赢）</div>
                    </div>
                    <div class="wl-tip">积分按本机设备记账，换名字不会带走积分</div>
                    <div class="wl-tier" id="walletTiers"></div>

                    <!-- 换手机（2026-12-10）：旧机出二维码，新机扫一下就迁过去；
                         只带积分、昵称、称号，战绩留在旧手机 -->
                    <div class="wl-label">换 手 机</div>
                    <div class="wl-mig">
                        <div class="wl-mig-code" id="migCode">旧机点「生成换机码」，把二维码给新机扫；新机扫完自动迁入</div>
                        <canvas class="wl-mig-qr hidden" id="migQrCanvas" width="180" height="180"></canvas>
                        <div class="wl-mig-row">
                            <button class="wl-mig-btn" id="btnMigExport" type="button">生成换机码</button>
                            <button class="wl-mig-btn" id="btnMigScan" type="button">扫码迁入</button>
                        </div>
                        <div class="wl-mig-row">
                            <input class="wl-mig-input" id="migInput" maxlength="120" placeholder="扫不了码就把换机码粘在这里" />
                            <button class="wl-mig-btn gold" id="btnMigImport" type="button">迁入</button>
                        </div>
                    </div>
                </div>
            </div>
        </div>
        <button class="wl-close ibtn" id="btnWalletCancel" title="关闭">✕</button>
        <div id="walletMsg" style="display:none"></div>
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
    <div class="modal-card hs-card">
        <div class="hs">
            <div class="hs-head">
                <h2>最 近 战 绩</h2>
                <p>纯本机数据 · 打完自动记一手 · 不调服务端</p>
                <div class="hs-filter">
                    <button class="u" data-filter="all">全部 <b id="hsCountAll">0</b></button>
                    <button data-filter="win">胜 <b id="hsCountWin">0</b></button>
                    <button data-filter="lose">负 <b id="hsCountLose">0</b></button>
                    <button data-filter="huang">荒庄 <b id="hsCountHuang">0</b></button>
                </div>
            </div>

            <div class="hs-stats">
                <div class="hs-stat"><span>总局</span><b id="hsStatTotal">0</b></div>
                <div class="hs-stat"><span>胜率</span><b id="hsStatWinRate">0%</b></div>
                <div class="hs-stat"><span>均赢</span><b id="hsStatAvg">0</b></div>
                <div class="hs-stat"><span>最高番</span><b id="hsStatMax">0</b></div>
            </div>

            <div class="hs-body">
                <div class="hs-list" id="historyBody"></div>
                <div class="hs-detail">
                    <div class="hs-dhead">
                        <b id="hsDetailTitle">选一手看详情</b>
                        <span id="hsDetailHint">点击左侧任意一条战绩行</span>
                    </div>
                    <div class="hs-chart" id="hsChart">
                        <svg viewBox="0 0 240 80" preserveAspectRatio="none"><path id="hsChartPath" d="" stroke="#d4af37" stroke-width="1.5" fill="none"/></svg>
                    </div>
                    <div class="hs-fans" id="hsFans"></div>
                    <div class="hs-btns">
                        <button class="btn ghost" id="btnShareHistory" type="button">生成战绩图</button>
                        <button class="btn gold" id="btnReplayFromHistory" type="button">看结算</button>
                    </div>
                </div>
            </div>
            <div class="hs-count hidden" id="historyCount"></div>
        </div>
        <button class="hs-close ibtn" id="btnCloseHistory" title="关闭">✕</button>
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

<!-- ============================ 扫码进房 ============================ -->
<!-- OO-06：码里是本机地址 + 房号，朋友用相机扫开后浏览器直接打开这一桌 -->
<div class="modal hidden" id="joinQrModal">
    <div class="modal-mask" id="btnCloseJoinQrMask"></div>
    <div class="modal-card join-qr-card">
        <header class="modal-head">
            <h2>扫码进房</h2>
            <div class="rules-head-actions">
                <button class="icon-btn close" id="btnCloseJoinQr" title="关闭">✕</button>
            </div>
        </header>
        <div class="modal-body">
            <canvas class="join-qr-canvas" id="joinQrCanvas" width="240" height="240"></canvas>
            <p class="join-qr-link" id="joinQrLink"></p>
            <p class="join-qr-tip">让朋友用手机相机扫这张码，浏览器会直接打开这一桌；得在同一个 WiFi 下才扫得开。</p>
        </div>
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
    var value2 = promptResolve;
    promptResolve = null;
    if (value2) {
        value2(value);
    }
}
