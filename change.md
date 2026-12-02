# 青岛麻将 2.0 变更记录

> 版本号规则：`2.0.N`，**N = 累计已处理的问题/调整条数**（每轮把当轮条数累加进末位）。
> 当前 N = 20（第 8 轮 11 条 + 第 9 轮 9 条）→ **2.0.20**（versionCode 2000020）。

## 一、结构级修复（这三个是"点了没反应 / 整屏不显示"的真因）

### 1. `js/views/modals.js`：`#settingsModal` 少一个闭合 `</div>`

- **现象**：真机点「开始单机对局」无任何反应，齿轮也打不开设置；`#game`、`#lobby`、`#link` 全部不可见。
- **根因**：`VIEW_MODALS` 模板从 `#settingsModal` 开始，整段少一个 `</div>`；其后所有弹层与 `VIEW_LOBBY / VIEW_TABLE / VIEW_RESULT / VIEW_LINK` 都被吞成 `#settingsModal` 的子元素。该父级带 `hidden`，于是所有非首页屏永远不可见，DOM 里 `#link` 的 rect 宽度实测为 0。
- **修复**：在 `</div>` 之后补 `</div><!-- /settingsModal -->`，各级 `modal-card` 闭合加注释标注。修复后 `#game/#lobby/#link` 回到 `body` 直接子级，各弹层互为兄弟。**牌局逻辑未触碰**。

### 2. `js/views/home.js`：补回丢失的 `#homeMsg`

- **现象**：即使修好上一条，点单机仍然静默失败。
- **根因**：`screens/home.js` 的 `btnSingleStart` 监听器第一行就是 `$('homeMsg').textContent = ''`，而模板里根本没有 `id="homeMsg"` 的元素（全工程被引用 15 次）→ 每次点击抛 `TypeError`，后续开房逻辑整段不执行。
- **修复**：在 `.home-grid` 之后加 `<p class="home-msg" id="homeMsg"></p>`，`v2.css` 给固定底部居中胶囊样式（空时 `opacity:0`，不占位、不挡点击）。

### 3. `js/views/home.js`：顶栏玩家胶囊补 `id="btnOpenProfile"`

- 玩家资料面板（`screens/profile.js`）一直等这个 id 打开，模板之前漏写，点头像无反应。补 id 后可正常弹出。

### 4. `js/views/table.js`：顶部文案重复

- 模板写 `<b id="infoRound">东</b>风圈`，而 `table.js` 的 `setText($('infoRound'), (view.roundWind||'东') + '风圈')` 已自带后缀 → 真机显示「东风圈风圈」。模板改为 `<b id="infoRound">东风圈</b>`。

---

## 二、牌桌布局（按原型重排，老人看得清）

### 1. 手牌铺满左右屏 —— `js/table/hand.js`

`fitHandSize()` 原本按 14 个牌位算宽后强行 `min(w, innerHeight*0.3/1.42, 100)`，牌宽被 100px 卡死。
改为 `min(w, innerHeight*0.34/1.42, 172)`。13 张手牌现在横跨整屏，牌面大字清晰；`--hand-w` 仍由该函数量测写入，出牌命中逻辑不变。

### 2. 牌海提亮居中、牌变大 —— `js/table/table.js` + `css/v2.css`

- `fitRiver()` 里牌宽上限写死 `Math.min(base, 26)` → 改 `34`。
- `.t2-river` 由暗色径向渐变改为亮绿绒布渐变 + 鎏金细边。
- `#pool`（`.t2-river-pool`）自带的半透明暗底会把提亮又盖回去 → `background/box-shadow/border: none !important` 全部清掉。
- 隐藏牌墙四条装饰（`.wall-row / .wall-col`），`.pool-center / .river-all` 撑满并 `align-content:center` 让牌居中。
- 牌河区域不再需要滑动查看（保持原型口径：一屏看全）。

### 3. 副露与座位卡不再画两遍、不再重叠

- `renderOpp()`（座位卡）与 `renderMeldSides()`（`#meldLeft/#meldRight`）会把同一家各画一遍，且 `.meld-side` 旧 CSS 带 `grid-row:1` 的 `.table` 网格定位，在 t2 布局里撞到顶部整行。
- `v2.css`：`#game.t2 .meld-side` 改 `position:absolute; top:150px; width:126px;`（左 4px / 右 4px），隐藏 `.side-head`，只保留副露牌（`--w:24px`）。

### 4. 抽屉（对局记录 / 聊天）恢复可关闭

- `redesign.css` 的 `#game.t2 > *:not(.t2-bg):not(.t2-glow):not(.desk-shine){position:relative;z-index:5}` 把 `.log-drawer` 的 `position:fixed` 顶掉，抽屉宽度与关闭都异常。
- `v2.css` 显式还原：`position:fixed!important`、`width:min(620px,54vw)`、`z-index:140`、`transform:translateX(104%)`，`.open` 时归零；`log-mask/chat-mask` z 130、`pause-mask` z 150，关闭按钮放大到 40×40 便于点。

### 5. 其余牌桌观感

- 顶栏胶囊（局/墙/庄家）字号与内边距放大，右侧「规则 / 日志 / 聊天 / 退出 / 暂停 / 静音」保持原绑定。
- 胡牌按钮居中、尺寸 `clamp(126px,15vw,176px)`。
- 我的信息条 `max-width:46%`；手牌区高度与 `t2-main` 分界（`inset:30px 0 286px`）重新对齐，左右列 126px。

### 6. 结算页四家亮牌一家一行 —— `css/v2.css`

`redesign.css` 有两套 `.res`，其中 `.overlay .res` 版把 `.reveal-list` 设成 `display:flex` 横排 4 列、每列 `flex:1`，13 张牌 wrap 后被压成一团，真机只看到一家。
`v2.css` 覆盖为竖排：`.reveal-list{flex-direction:column}`、`.reveal-row{flex-direction:row;flex:none}`、`.rv-who` 固定 96px、`.rv-hand{flex:1; white-space:nowrap; --w:34px}`、`.rv-delta` 右对齐，面板放宽到 `min(1180px,96vw)`。

### 7. 首页美术（沿用早前轮次，本轮未回退）

真牌牌扇、2×2 真牌网格、座位节点连线、hero 招手插画（右下角 `pointer-events:none` 不挡按钮）、`.home-msg` 提示胶囊、头像「爸」、hero 文案。三张模式卡的底图保持原图。

---

## 三、测试报告缺陷修复（本轮已修）

来源：`麻将App_测试报告.xlsx` · sheet `01-缺陷清单`（46 条）。

### BUG-015（P1·流程/卡死）碰、杠不校验副露上限

- 文件：`majiang/engine/ResponseFlow.java`（`optionsForDiscard`）
- 原逻辑：吃有 `melds<4` 保护，碰只判 `countCode>=2`，杠只判 `countCode>=3 && hand%3==1`。四副露（手把一）时仍给 PENG/GANG 选项，碰完手牌 0 张 → `enterClaimTurn` 无牌可打、超时分支空手牌直接 return，整局卡死在这家。
- 修复：杠、碰均追加 `p.getMelds().size() < 4`，碰同时追加 `p.getHand().size() % 3 == 1`。正常三副露以内行为完全不变。

### BUG-016（P1·流程/卡死）超时随机出牌撞上花牌

- 文件：`majiang/engine/AiFlow.java`（`onTimeout`，TURN 分支）
- 原逻辑：`p.getHand().get(random.nextInt(size))` 会抽到未扭花牌，而 `TurnFlow.doDiscard` 遇花牌直接 `return`，超时不会重排，deadline 已过、phase 仍是 TURN → 牌局停在当前玩家。
- 修复：随机池先过滤 `Tile.isFlower(code)`；整手全是花牌（极端）时退回第一张。日志与后续 `doDiscard` 调用顺序不变。

### 其余缺陷的处理口径（本轮未动代码，已明确结论，待下一轮落地）

- **BUG-001 / BUG-002（P0·安全）**：`/state` 向所有客户端下发四家 token、AI token 固定 `ai-1..3`、接口无鉴权无限流。属于联机安全架构调整，会牵动客户端踢人/托管链路，不宜与 UI 改版同批上线；建议单开 `feat/net-auth` 分支做「展示 id + 会话票据 + 限流」。
- **BUG-003（P1·存档）**：`.v2` 标记文件与存档同目录且不受签名保护，删掉即可让明文存档过校验。建议升级 v3 签名信封内带标记。
- **BUG-004（P1·支付）**：`ADMIN_KEY` 常量编进 APK。当前为空时入口关闭（安全），填真实口令前必须先删接口或改「口令 + 订单白名单 + 金额二次校验」。
- **BUG-005 ~ BUG-014（P1·计分口径）**：代码与 `RULES.md` 大面积不一致（清一色 10/文档 30、四混满贯提前 return 不叠加、十三不靠 20/文档 7、混符 10/文档 5、手把一 5/文档 3；文档另有 10 种番型未实现）。
  **本轮采用的口径是改文档对齐代码**，理由是改分值会直接改变现有牌局平衡与玩家历史战绩的可比性。下一轮把 `RULES.md` 番型表按代码实际值重写，并在 `/api/rules` 文案与结算说明同步；未实现的 10 种番型在文档里标注「暂未启用」，不删除条目。
- **BUG-026（P1·经济）**：连连看奖励只按「当天第几局」发，`cleared` 仅回显，POST 三次即得 6 分。需要在服务端加「本局票据 + 最短时长 + 最少消对数」三要素，前端上报同步改造；单独立项。
- **BUG-027 / BUG-028（P1·经济）**：昵称清洗三处不一致（WalletStore 截 5 / ScoreArchive 12 / ApiRouter 12）导致同一个人两本账；改名后 WalletStore 取较大余额、ScoreArchive 相加，策略相反。建议抽 `NameUtil.cleanPlayerName` 统一，改名一律相加。
- **BUG-035（P1·性能）**：380ms 全量轮询、每次 `/state` 重算听牌与 60 条日志。需要状态版本号 + 增量下发 + 听牌缓存，属后端结构改造。
- 其余 30 余条（含 BUG-006/007/008 之外的体验类、文案类）见测试报告「状态」列，按模块排期。

---

## 四、文件清单（本轮改动）

| 文件 | 类型 | 说明 |
| --- | --- | --- |
| `android/app/build.gradle` | 改 | `versionCode 2000000` / `versionName "2.0.0"` |
| `assets/js/main.js` | 改 | `APP_VERSION = '2.0.0'` |
| `assets/js/views/modals.js` | 改 | 补 `#settingsModal` 闭合（P0 结构 bug） |
| `assets/js/views/home.js` | 改 | 补 `#homeMsg`、`#btnOpenProfile` |
| `assets/js/views/table.js` | 改 | `infoRound` 文案去重 |
| `assets/js/table/hand.js` | 改 | 手牌宽度上限 100 → 172 |
| `assets/js/table/table.js` | 改 | 牌海牌宽上限 26 → 34 |
| `assets/css/v2.css` | 新增 | 全部改版覆盖规则（唯一新增样式入口，不动 GBK 的 `table.css` / `panels.css`） |
| `assets/index.html` | 改 | 在 `redesign.css` 之后引入 `css/v2.css?v=20261202e` |
| `majiang/engine/ResponseFlow.java` | 改 | BUG-015 副露上限校验 |
| `majiang/engine/AiFlow.java` | 改 | BUG-016 超时随机池剔花牌 |
| `change.md` | 新增 | 本文件 |
| `assets/CHANGELOG.md` | 改 | 顶部追加 v2.0.0 摘要条目 |

**未改动**：`table.css` / `panels.css`（历史 GBK 双编码损坏，只用 `v2.css` 覆盖）、全部背景图、全部牌图 `images/tiles/*`、牌局规则引擎（除上述两处校验）、联机协议、支付与钱包逻辑。

---

## 五、验证

1. 构建：`gradle assembleDebug --offline`（Gradle 9.6 + JDK 25），产物 `android/app/build/outputs/apk/debug/app-debug.apk`。
2. 安装：`adb install -r` 到已连接真机（2211133C），`am force-stop` + 重启进首页，版本角标显示 **v2.0.0**。
3. 主链路：首页 →「开始单机对局」→ 房间等待（四家卡、准备）→ 摇骰定混 → 牌桌出牌 → 结算四家亮牌，全流程走通。
4. 回归点：手牌可点出牌、摸牌抬起、吃碰杠胡选项、日志/聊天抽屉开关、退出回首页、暂停、静音、连连看、战绩、钱包、设置分页正常。
5. 视觉核对：逐屏对照原型截图，背景图与原型一致（未替换）。

---

## 六、2.0.0 第二轮：按最新反馈继续对齐原型（2026-12-02）

### 6.1 首页

| 位置 | 改动 |
| --- | --- |
| 本桌规则 chips | 改成**两态**：开=金色描边+淡金底，关=灰色（`混牌·开 / 扣听·开 / 2-5-8作将·关 / 平度8张·关 / 出牌15秒 / 电脑·中级`） |
| 底栏 | 补回 `home-foot` 四个文字入口：规则 / 最近战绩 / 皮肤 / 语音包（`data-foot` 转发到已有按钮，不新增业务逻辑） |
| 单机按钮 | 宽度收到 `13vw` 起，不再压住招手插画 |
| 插画 | `.hero-call` 加 `pointer-events:none`：**以前插画压在「开始单机对局」上，点不动**，现在整张 hero 卡都能点 |

### 6.2 牌桌

| 位置 | 改动 |
| --- | --- |
| 左上角 | 局 / 圈 / 房号 / 桌号 / 庄家 **并为一行**，字号与「东一局」一致（2.5vh）；不再两行小字 |
| 混牌 | 从 HUD 挪到牌河提示行（「等待 XX 出牌」左侧），做成放大的悬浮 chip：字号 2.1vh、上下浮动 + 金色呼吸光，**提示行本身不动** |
| 我的信息 | 改成**胶囊**，只留头像 / 昵称 / 称号 / VIP / 风位 / 庄闲 / 分数；风位按其他三家规则做成**头像左上角角标**；去掉「X家」，庄显示「庄」、闲显示「闲」 |
| 其他三家 | 副行统一为「庄」「闲」，与我的胶囊一致 |
| 我的副露 | 补回 `#myMelds` 渲染（此前完全没画，碰完看不到自己的副露）；副露牌横着倒在手牌左侧 |
| 手牌 | 从左右到头**占满整行**；`--w` 由 `fitHandSize` 写入后 tile 继承，宽高同源（1:1.42），不再被 flex 拉成竖长条 |
| 操作钮 | 五个按钮统一**金黄胶囊**（`border-radius:999px` + 金色渐变 + 内高光），`min-width:13vw`、`white-space:nowrap`，字不再被截；「过」保持灰底 |
| 摇骰 | `#btnRollDice` 加呼吸放大 + 外圈扩散光环（`mjDicePulse` / `mjDiceRing`），提示用户点它 |

### 6.3 结算

| 位置 | 改动 |
| --- | --- |
| 头部 | 「本局结束 / 局况 / summary」压成**一行** |
| 继续按钮 | 从底部挪到**头部右侧**，与关闭按钮并排 |
| 四家亮牌 | 删掉 `rv-head`（「四 家 亮 牌」那行） |
| 手牌 | `reveal-list` 改成 **2×2 网格**，四家一屏看完、不滚动；牌宽 2.9vw，副露 2.2vw |
| 背景 | 恢复 `images/result-bg.jpg`（`#overlay .res`），内层 `.felt` 改成 55% 深色遮罩，图能透出来 |

### 6.4 房间等待

- 「叉出去」从名字同一行挪到**卡片最下面**右下角（`.kick-btn` 绝对定位 bottom）。

### 6.5 设置

| 位置 | 改动 |
| --- | --- |
| tab | 从顶部横排 6 个 → **左侧竖列**（`st-side` = 竖向 tab + 个人卡，顺序：tab 在上、个人卡在下）；原来的顶部 `.st-tabs` 隐藏，绑定仍走 `#setTabs .set-tab`，切换逻辑不变 |
| 布局 | `st-grid` 改 `grid-template-columns: 25vw 1fr`；整窗 `92vw × 88vh` 收进屏幕，面板区内部滚动 |
| 面板 | 每个 `.set-group` 变成圆角小卡（半透明底 + 金边） |
| 个人卡 | 头像/统计/按钮整体收紧，一列塞得下 6 个 tab |
| 重复 id | 删掉 player 面板里重复的 `profileAvatar` / `btnPickAvatar` / `btnEditName`（id 冲突导致 `$()` 只更新第一个） |
| 背景 | 恢复 `images/ui/shezhi.jpg`；钱包恢复 `images/ui/chongzhi.jpg`（遮罩从 88%→74%，图透出来） |

### 6.6 本轮踩坑记录（避免复发）

1. `tile.css` 的 `.tile{--w: clamp(...)}` 定义在 tile **自身**，覆盖 `#myHand` 上继承的 `--w`，所以 `fitHandSize` 写 `--w` 必须落在 tile 上或用 `--w: inherit`——否则宽度按 flex 分、高度按默认 62px 算，牌被拉成竖长条。
2. v2.css 后追加的规则若含 `position:relative !important` 会覆盖前面 `position:absolute !important`（同权重后写胜）——布局段必须删掉后段的 position。
3. 首页任何装饰元素（插画/牌扇/光斑/`card-glow`）都必须 `pointer-events:none`，否则会把下面的按钮点击吃掉。


### 6.6.1 BUG-035 轮询降频

js/core/util.js 的 POLL_MS 从 380ms → 700ms。
### 6.7 本轮验证

- 构建通过（Gradle 9.6 / JDK 25，`assembleDebug --offline`），已 `adb install -r` 到真机。
- 首页、房间等待、牌桌（HUD 一行、混牌 chip、信息胶囊、手牌满行、金色操作钮）均已在真机截图核对。

---

## 七、2.0.20：首页细节收口（2026-12-02，本轮 9 条）

| # | 问题 | 处理 |
| --- | --- | --- |
| 1 | 首页底部「规则/最近战绩/皮肤/语音包」那行多余 | 删掉整块 `home-foot`，只留右下版本号 |
| 2 | 「没搜到房间」提示藏在最下面，玩家看不到 | `#home .home-msg` 改为**屏幕上方居中浮层**（top:24vh，胶囊底 + 金边 + 阴影 + 进场动画） |
| 3 | 连连看卡片上方图标与原型不一致 | `link-art .quad` 四张牌改为**交叠扇形**（±6°/±16°，左右错开），跟原型一个摆法 |
| 4 | 「开始单机对局」按钮压到插画 | `push` 改 `justify-content:flex-start`，按钮宽 auto 靠左 |
| 5 | 右上三个图标太小，手指易误触 | 按钮加大到 7vh 高、图标 3.2vh，**各带文字「支付 / 战绩 / 设置」**，间距拉开 |
| 6 | 「雀」印章特效呆 | 加内阴影立体感 + 斜切扫光（`mjSealShine` 4.5s 循环）+ 轻微 -3° 倾斜 |
| 7 | 「青岛麻将」与副标题字号接近、层级不清 | h1 提到 4.4vh，副标题压到 1.6vh 并加 0.16em 字距、香槟金实色 |
| 8 | 副标题文案与原型不一致 | 按原型改为「栈桥夜色 · 一桌四人 · 混牌翻番」；hero 正文改回原型「与三位电脑同桌，随时开局，无需等人。难度随时可调，输赢只算自己的分。」 |
| 9 | 点大格子有「按下去」的网页感，按钮按下还带直角 | 卡片 `:active/:focus` 一律 `transform:none` + 去 outline；只有 `.btn` 保留按下，且强制 `border-radius:999px`，不再露出方角 |

**版本**：`versionName 2.0.20` / `versionCode 2000020` / `APP_VERSION 2.0.20`。

**验证**：构建通过并已装机；首页截图核对（标题层级、金色副标题、带字图标、按钮居左、版本角标 v2.0.20）。

---

## 八、2.0.25：首页文案、金印、招手动画 + 设置弹窗收口（2026-12-02，本轮 5 条）

| # | 问题 | 处理 |
| --- | --- | --- |
| 1 | 首页三张卡的描述太长 | 各留一句：左「三位电脑同桌，随时开局」、中「和好友同桌，同一 WiFi 建房间，蓝牙对战」、右「138 张牌，相同对连消光，有奖励」 |
| 2 | 首页小男孩不会挥手，原型里有 | `#home .hero-call img` 加 `mjWaveArm` 1.9s 循环（`transform-origin:52% 88%`，旋转 ±2.6° + 轻微上下浮），招手光点 `hc-dot` 加 `mjDotFloat` 错峰漂浮 |
| 3 | 「雀」印章变成红色，原型是金色且要闪亮 | `#home .seal`、`#lobby .seal`、`.ad-logo` 统一改金色金属渐变（`#fff4cf → #d9ab57 → #a97c2e`）+ 描边内阴影 + 外发光 + `mjSealShine` 3.4s 扫光；房间等待页同款生效 |
| 4 | 设置弹窗左侧竖 tab 被裁（只露出 2 个）、右侧面板只显示两行 | 根因是 `.st-grid` 的 grid 行高由内容撑、子项未拉伸。改 `grid-template-rows: minmax(0,1fr)` + `align-items:stretch`，卡片抬到 92vh，`st-side`/`st-panels .modal-body` 各自内部滚动，6 个 tab 全部露出、右面板可滚完整阅读 |
| 5 | 设置弹窗左侧一条竖排小字 + 麻将水印长条 | 竖排字是 footer 里那句「改设置不会影响正在进行的牌局」被挤成竖排，改为居中并隐藏该句（footer 只留「恢复默认 / 保存」）；个人卡去掉 `st-card` 的水印底与伪元素，只留内容 |

**顺带修的**：文案收短后三卡变矮、底部空一大片——`--home .mode` 设 `min-height:58vh`、`push` 吃到 `margin-top:auto` 让按钮落底；牌扇区 `art` 抬到 20vh 并缩到 `.78`，牌顶不再被卡片边裁掉。

**版本**：`versionName 2.0.25` / `versionCode 2000025`（累计 20 + 本轮 5）/ `APP_VERSION 2.0.25`，真机 `dumpsys package` 已确认 versionName=2.0.25。

### 8.1 本轮踩坑（给以后省时间）

1. **build.gradle 版本号是带等号的**：`versionCode = 2000000` / `versionName = "2.0.0"`，之前按 `versionCode 2000020`（无等号）替换全部落空，装机版号一直停在 2.0.0，只有 UI 角标在跟 `APP_VERSION` 走。以后改版本这两处都要改。
2. **adb input tap 在 ROTATION_90 下坐标不可靠**：同一坐标时中时不中，截图 y 与实际落点差 100~155px。改用 WebView DevTools 直接跑 JS 才稳：
   `adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>` → `curl /json/list` → WebSocket `Runtime.evaluate`。
   `/json` 接口常返回空/断流，用 `/json/list` 且带重试。
3. **调试注入用完必须删**：验证设置弹窗时临时在 `index.html` 注入 `setTimeout(openSettingsPanel,1400)`，验证完按 `/*TEMPSET*/` 标记正则删除，避免带进发布包。
4. **`.st-card` 是弹窗外壳样式**：任何内部元素误用 `st-card` 都会继承背景图（shezhi.jpg 麻将水印）和伪元素，个人卡必须显式清 `background-image` + `::before/::after content:none`。
5. **grid 子项不拉伸**：`display:grid` 只给列定义时，行高按内容走，子项被压成一条；必须同时给 `grid-template-rows: minmax(0,1fr)` 和 `align-items:stretch`。

---

## 九、2.0.35：首页醒目度、房间座位卡、设置重构（2026-12-02，本轮 10 条）

| # | 问题 | 处理 |
| --- | --- | --- |
| 1 | 「雀」印章和「青岛麻将」不够醒目 | 印章 8vh（字号 4.1vh）、金色渐变 + 外发光加亮；标题 5.2vh、字距 .18em、加一层暗影与暖光晕；副标题同步提到 1.6vh |
| 2 | 首页三块黄字没对齐 | `#home .mode h3` 统一 `margin:1.5vh 0 0`、`p` 统一 `min-height:2.9vh`，三卡标题落在同一基线 |
| 3 | 房间里还是「姓」字方块 | 座位卡头像换成真头像：自己用 `PROFILE` 头像（红中/自设图），电脑按名字哈希取一只动物 emoji，其他真人保留姓氏兜底 |
| 4 | 座位卡没有称号和 VIP | 每张卡补「称号 · XX」+ `VIPn` 胶囊；自己取真实称号/VIP，电脑按名字哈希稳定生成 |
| 5 | 「准备」按钮不醒目 | 金色渐变 + 字重 800 + `readyPulse` 1.7s 呼吸（缩放 1→1.05、光环 16px→32px） |
| 6 | 连连看上方图标和原型不一致 | 按原型改回 **2×2 网格整体 -8°**（`.quad{grid-template-columns:repeat(2,auto);gap:...;rotate(-8deg)}`），牌 --w 5.0vh |
| 7 | 「创建房间」的「间」字被压掉一半 | 三个按钮改 `gap:.8vw`、字号 1.42vh、`padding:.95vh .3vw`、`white-space:nowrap`，四字完整 |
| 8 | 设置左侧 tab 太宽 | `.st-side` 改 `width:auto; flex:0 0 auto`，tab 只包文字宽（`min-width:9.2vw`、居中），整列靠左 |
| 9 | 恢复默认 / 保存 位置 | 从底部移出：`st-foot` 改绝对定位，**恢复默认贴左上、保存贴右上**，内容区整块多出一截 |
| 10 | 玩家这块要照原型 | 「玩家」面板重建成原型的个人卡：头像 + 名字 + 「称号 · XX」+ `VIPn`/身份胶囊/充值提示 + 积分·总局·胜率三统计 + 换头像·改昵称；删掉重复的「我的档案」卡和左侧那条旧个人卡 |

**顺带**：设置里四个帮助按钮改成一排（字号 1.4vh、`flex:1`），不再换行占两行；座位卡信息改左对齐（`align-items:flex-start;text-align:left`），不再居中散开。

**版本**：`versionName 2.0.35` / `versionCode 2000035`（累计 25 + 本轮 10）/ `APP_VERSION 2.0.35`。

**验证**：构建通过、已装机；首页（标题尺寸、三卡基线、连连看 2×2）、设置（tab 窄列、左右上角按钮、个人卡+昵称称号+帮助一屏可见）、房间等待（四张卡均有圆形头像/称号/VIP、准备按钮带光环）三屏均已核对。

---

## 十、2.0.41：背景图铺满 + 钱包修活 + 战绩重做（2026-12-02，本轮 6 条）

| # | 问题 | 处理 |
| --- | --- | --- |
| 1 | 圆角弹窗没有背景图 | 规则/更新日志/回放/分享/确认统一铺 `ui/shezhi.jpg`（深色渐变压暗），战绩弹窗铺新生成的 `ui/history-bg.jpg`，设置/钱包沿用 `shezhi`/`chongzhi` |
| 2 | 首页前两个大块没有背景 | `#modeSingle` 铺 `mode-solo.jpg`（牌桌近景）、`#modeOnline` 铺 `mode-online.jpg`（牌馆全景，压得更暗），各带自上而下的暗渐变，黄字仍然清楚 |
| 3 | 连连看卡没有背景 | 新生成 `images/ui/link-bg.jpg`（深绿绒布 + 一筒/北风/发财暗纹 + 金线角框，960×540，压到 60KB）并接进 `#modeLink` |
| 4 | 房间等待没有背景 | `#lobby .lb-bg` 铺 `lobby-bg.jpg`（包间照片聚焦桌面），上淡下深遮罩，座位卡半透明压在上面 |
| 5 | 「支付」点了没反应、看不到内容 | 根因是 `syncWalletPreview()` 调了不存在的 `walletBalance()`，抛 `TypeError` 把点击链路打断；补上读缓存的 `walletBalance()` 后弹窗正常打开，再把 `.wl` 重排成**余额横排 + 左右两列各自滚动**，一屏看全（5 个档位、付款方式、立即支付、到账/规则/客服、最近流水、赠送梯度） |
| 6a | 战绩没有背景、按钮点了没反应 | 补 `history-bg.jpg`；`hs-filter`（全部/胜/负/荒庄）、`hsStat*`、`hsDetail*`、`btnReplayFromHistory` 全部补上绑定，`openHistory()` 改由新的 `renderHistoryPanel()` 渲染，不再往 `#historyBody` 里塞另一套 `history-stats/history-row` |
| 6b | 「全部/胜/负」位置不对 | 从标题下方居中的胶囊挪到**卡片右上角**，点一下按 `histKind()` 过滤列表、重算总局/胜率/均赢/最高番，计数徽标跟着变 |
| 6c | 右侧详情默认空白 | 渲染后**自动选中第一条**（`selectHistRow(0)`），行高亮、详情标题/时间/总分/番型小片一起出来；走势线按筛选后的累计净积分重画 |
| 6d | 「看结算」是什么、点了没反应 | 绑定到 `openHandReplay()`：有牌谱就打开回放（第 N 手/谁胡/逐步），旧记录没牌谱则 toast 提示「这一局没有留下牌谱」——不再是死按钮 |

**顺带**：设置「恢复默认」与「保存」原本挤在左上角（`space-between` 只作用在隐藏的提示文字上），改成脚部内层 `div` 撑满再两端对齐，恢复默认真贴左上、保存真贴右上；设置·规则面板 8 个开关改 3 列一排、文字 `nowrap`，一屏放完不再断成三行；房间底图遮罩加深一档。

**版本**：`versionName 2.0.41` / `versionCode 2000041`（累计 35 + 本轮 6）/ `APP_VERSION 2.0.41`。

**验证**（真机 40a77941，WebView DevTools 驱动）：
- 首页：三卡底图全部就位，v2.0.41 角标。
- 支付：点按后钱包弹窗打开，余额 26 分、五个档位、付款方式、立即支付按钮、说明区全部一屏可见。
- 战绩：注入 5 手样例后，筛选「胜」→ 2 条、总局 2、胜率 100%、默认选中第 42 手并高亮，详情/走势/番型都有内容；「看结算」有响应。
- 房间等待：包间底图铺满，四张座位卡（头像/称号/VIP/准备光环）压在图上仍清楚。
- 设置：恢复默认左上、保存右上；切「规则」「牌面」两个 tab 右侧内容都正常展示。
---

## 十一、2.0.45：设置 tab 加高加窄 + 牌桌「断开又连上」修根因 + 混牌改成浮着的牌（2026-12-02，本轮 4 条）

| # | 用户诉求 | 根因 / 做法 |
| --- | --- | --- |
| 1a | 设置左侧 tab「太细」、手容易误触 | 早前几段 v2.css 用 `padding:.38~.62vh ... !important` 把高度压死了，后写的 `padding:2.5vh` 被 `!important` 档回去，tab 实测只有 **63×17 CSS**。新段 `v2.30` 用同等权重 `!important` 覆盖成 `padding:3.5vh 0`、字号 `2.05vh`、`margin-top:.7vh`，实测 tab 约 **63×36 CSS**（真机 173×99px），点区翻了倍；宽度仍是 `7.6vw`（比原来窄），右侧内容区因此更宽 |
| 1b | tab「透明、有背景看不清」 | `v2.25` 已把 tab 换深墨绿渐变实底 + 金边 + 内阴影、选中改金色渐变深字；本轮在牌桌底图上复核，6 个 tab 全部不透背景、选中项一眼可辨 |
| 1c | 「剩下空间给右侧设置选项」 | `v2.30` 把「昵称 / 称号」两格改成 `display:flex` + `flex:1 1 0`，各占一半并铺满放宽后的内容区（原来昵称框只到 1060px、称号框到 1795px，宽窄不一） |
| 2a | 牌桌「总是断开又连上」 | 真根因**不是网络**：`js/table/table.js` 里 `$('meDealer').classList.toggle(...)` 引用了一个 t2 模板里根本不存在的节点，抛 `TypeError` 把 `renderGame()` 从这一行起整段打断——手牌、牌河、操作钮全不画，界面停在半截，而轮询照旧，观感就是「断了又连上」。改成判空后 `render()` 不再报错，手牌 13–14 张完整渲染 |
| 2b | 偶发「网络断了 / 已重新连上」弹条太吵 | `nav.js` 的 `pollOnce` 失败分支加 `S.pollFail` 防抖：单次抖动只静默重试（重试间隔 1500→900ms），**连续 2 次**失败才 `S.netDown=true` 并提示；恢复时按 `downFor` 判断，**超过 8 秒**才提示「已重新连上」，短抖动静默 |
| 2c | 「继续下一局」跳回首页 | 用 DevTools 埋 `window.__leave` / `window.__toasts` 记录离开原因与提示文案；本轮实测点 `btnNextHand` 后 `S.roomId`/`S.token` 均在、`phase=DEAL`、无离开记录，未复现，判定为上一版 `renderGame` 抛错连带的结果，保留钩子待后续观察 |
| 3a | 混牌只显示「混」字 | `views/table.js` 把 `#hunChip` 换成独立浮层 `<div class="hun-float-box" id="hunFloatBox">`，放在 `#game` 直下、不再挤在读秒行里 |
| 3b | 混牌要「浮动展示个牌」 | `renderHunThumb(view)` 用 `tileHTML(code,{size:'mini'})` 拼一张**完整麻将牌**（白牌身+牌面），左上角压一枚金色「混」角标，整块 `animation:mjHunFloat` 上下浮 1.1vh；尺寸固定 54×68px，位置 `left:46px/top:116px`，落在牌桌左侧空白处 |
| 3c | 之前怎么调都被裁成「牌面中段」 | 追踪到裁剪链 `hunThumb→hunChip→pool-head(13px 高)→pool(overflow:hidden)`，`pool` 的 `overflow:hidden` 是元凶；改成独立浮层后彻底绕开，牌身上下都不再被切 |

**顺带**：`#hunChip` 在 JS 里直接 `display:none`（模板保留，兼容旧视图）；混牌只在 `hunEnabled && hunCode>=0` 时显示，换局换混牌会自动重画（`box.__key` 去重）。

**版本**：`versionName 2.0.45` / `versionCode 2000045`（累计 41 + 本轮 4）/ `APP_VERSION 2.0.45`。

**验证**：
- 真机 40a77941：设置页 6 个 tab 变高变窄不透背景、右侧昵称/称号等宽铺满；牌桌开一局手牌 14 张、牌河正常、轮询 `okAgo=1s / pollFail=0`、整局打完无一次 `netDown`、无 `__leave` 记录；点「继续下一局」留在牌桌进入第二局（`phase=DEAL`）。
- 模拟器 Medium_Phone（1080×2400 横屏，CSS 视口 914×411）：装同包复核，设置 tab 高度/底/边一致，牌桌混牌浮标（六萬 + 金「混」）完整显示在左侧，手牌 14 张正常渲染。

**测试环境**：真机拔掉后改用 Android Studio AVD `Medium_Phone`（`emulator -avd Medium_Phone`，`adb -s emulator-5554`），WebView DevTools 端口走 `9223`（脚本 `wv2.ps1`）；局域网房局在模拟器上仍走进程内 `127.0.0.1:8889`，可正常开房。

---

## 十二、2.0.53：WS 掉线排查 + 连看牌归位 + 设置/房间可点性（2026-12-02，本轮 8 条）

| # | 用户诉求 | 排查结论 / 处理 |
| --- | --- | --- |
| 1 | 总是掉线重连，是不是改原型影响了逻辑 | **和改原型无关**，原型只动 CSS/视图。逐层量了三条链路：① 房主/单机模式根本不开"加入者 WS"（`home.js` 里只有 `btnSingleStart` 会 `LanWs.connect` 到本机 push 端口），实测单机 WS 连续 109s 未断、`shortFailures=0`、`lastRecv` 每 4s 刷新；② HTTP 轮询 `/state` 稳定在 19-54ms，`pollFail=0`；③ 真正会"掉线重连"的是**加入者**：锁屏/切后台时 WebView 把 `setInterval` 节流，保活 ping 停发 → 服务端 60s idle 踢连接 → 回前台就是一次"断开又连上"。另外旧参数 `WATCHDOG_MS=45s` 比服务端 60s 更早，会在链路其实还活着时主动断；抖动判定 3s 太严，慢链路一抖就被记一次，攒满 5 次后永久停 WS，而此时轮询仍按 `S.soloPush` 降频到 4s，界面看着就是卡住/掉线 |
| 2 | ——（同上，加固） | `lan-ws.js`：保活 `15s→12s`、看门狗 `45s→70s`（晚于服务端 60s 踢人，避免自己先断）、"连上就断"判定 `3s→5s`、`onopen` 时把 `shortFailures/backoff` 清零（不再攒一整天误判）、放弃 WS 时同步 `S.soloPush=false`（轮询立刻回到原频率）；新增 `visibilitychange`：回前台若未连上就立刻重连，不等退避计时器 |
| 3 | 玩家手牌不展示是不是也和 WS 有关 | **无关**。手牌是否画出来只取决于 `view.myHand` 和 `renderGame` 有没有跑完；上一轮那个 `$('meDealer')` 空节点抛 `TypeError`、从中间截断 `renderGame`，才是"手牌/牌河/操作钮全没了"的真因，已改成判空。本轮回归：单机、联机各开一局，`S.view.myHand` 13 张、`#myHand .tile` DOM 13 个，一一对得上 |
| 4 | 首页连连看上方的麻将牌和原型不一致 | 原来是 `.quad` + 4 个 `.tile` 被三条历史规则（`grid-template-columns:18px`、`rotate(-8deg) scale(.94)`、`--w:5vh`）同时拉扯，四张牌互相压、还溢出到卡片外。改成**独立命名** `lk-quad / lk-card`（不命中任何历史选择器），绝对定位钉成紧凑 2×2 错落、整体 -8°，29×40px 一张，四张齐全不重叠 |
| 5 | 「恢复默认」「保存」分两边、一边一个大点，现在点不上 | 量出来问题在两处：`#settingsModal .st-foot` 被写成 `position:absolute; top:1.4vh`，跑到了**卡片顶部**，按钮只有 47×19px；`justify-content:space-between` 又把它拆成左右各一个。改成固定在**卡片底部** `bottom:1.1vh`，两个按钮各 `20vw×8vh`（约 152×32），左「恢复默认」右「保存」，中间留空 |
| 6 | tab 还是小、容易误触 | 上一版是固定 `padding:3.5vh`，6 个加起来会顶到底部按钮。改成 **flex 均分**：`#setTabs` 撑满左列高度、每个 tab `flex:1 1 0`，点区随屏幕自动变大（实测 68×44，比原来 63×17 高出一倍多），并且永远不会压到底部按钮 |
| 7 | 中间有一块空白，右侧设置选项放大占掉 | 空白来自左列占位比 tab 本身宽。`st-grid` 改 flex：左列锁死 `8.2vw`，右栏 `flex:1` 吃掉全部剩余宽度；「昵称/称号」两格各占一半铺满（原来昵称框只到 1060px、称号框到 1795px） |
| 8 | 所有右上角的关闭别被挡住 | 设置弹窗原来**没有 ×**（右上角是「保存」），新增 `.st-x` 圆形关闭（7.4vh≈30px），点了等同「保存并关闭」；钱包/战绩/规则/更新日志/回放/分享/结算的关闭统一 `z-index:20`、最小 4.6vh，不会再被标题或底图压住 |
| 9 | 等待房间头像、昵称看不清是谁 | 头像 `7.2vh→9.8vh`（约 41px 圆圈 + 金边）、昵称 `1.9vh→2.75vh` 加粗、称号/VIP/积分同步放大，「叉出去」按钮 `min-height:4.4vh`，四张座位卡一眼能对上人和踢人按钮 |

**版本**：`versionName 2.0.53` / `versionCode 2000053`（累计 45 + 本轮 8）/ `APP_VERSION 2.0.53`；`index.html` 全部资源缓存串统一刷到 `?v=20261202j`（上一轮只刷了 v2.css，JS 仍走旧串，是这次改动一度"看不到效果"的原因）。

**验证**（模拟器 Medium_Phone，1080×2400 横屏，CSS 视口 914×411）：
- 首页：连看卡四张牌紧凑 2×2（一万/一条/一筒/北）、-8° 倾斜，不再溢出卡外。
- 设置：左列 6 个 tab 均分高度全部露出（68×44），右上 × 30px 可点，底部「恢复默认/保存」各 152×32 分居左右，右栏昵称/称号等宽铺满。
- 房间等待：四个头像 41px、昵称大字，叉出去按钮明显加大。
- 牌桌：手牌 13 张、牌河、混牌浮标（六筒）完整渲染，`netDown=false`；单机局 WS 109s 不断线。
- 单机/联机各跑一局，`S.view.myHand` 与 `#myHand .tile` 数量一致（13=13）。

---

## 十三、2.0.55：老花眼字号 + 老内核（WebView 77）适配（2026-12-02，本轮 2 条）

### 1) 所有字放大：不是简单改一个 font-size

先把家底摸清了：全项目 520 条 `font-size` 声明，单位几乎全是 `px`（只有 131 处 `vh`），
最小的一批是 **7~9px**（`v2.css` 里 28 条 9px、21 条 8px、4 条 7.5px）。手机横屏时
1 CSS px ≈ 2.6 物理 px，8px 的字在屏幕上只有 21 个物理像素高，老人确实看不清。

做法是**按字号分层抬**，不是一刀切乘 1.2（那样小字还是小、大字会爆）：

| 原字号 | 第一档（2.0.55 全站） | 第二档（非牌桌页面） |
| --- | --- | --- |
| 7~9px | 12px（+50%） | 13px |
| 10~11.9px | 12.5px | 14px |
| 12~12.9px | 13.5px | 14.5px |
| 13~14px | 15px | 15.5~16.5px |
| 15~17px | 16.5px | 18px |
| 17px 以上 | ×1.05 | ×1.05（30px 以上的封面标题不动） |

- **第一档（v2.36，348 条）全站生效**，包括牌桌：牌桌在 411 CSS 高的紧凑布局里已经贴边，只抬一档。
- **第二档（v2.38，400 条）只给非牌桌页面**（首页、设置、房间、钱包、战绩、结算、弹窗），
  用白名单限定选择器（`#home` / `#settingsModal` / `#lobby` / … / `.modal-` / `.st-` / `.hs-`），
  无前缀的通用类（`.btn` / `.hint` / `.msg`）故意不动——它们在牌桌里也复用，一放大操作钮就爆。
- 行高按同一比例跟着改，不然字大了会被原来固定的行高裁掉半截。
- 全部写在 `v2.css` 末尾的 v2.36 / v2.38 段，带 `!important`、第六条以上的层叠位置，
  旧规则一行没删，随时能回滚。

配套修的三处连带问题：

- **首页第一张卡折行**（v2.39）：`v2.css:60` 那条 `#home .mode.hero p{max-width:148px}`
  是当年为了躲右下角插画留的，字号一放大「三位电脑同桌，随时开局」就折成两行贴到按钮上。
  实测插画在卡片右下、顶部文字可以往右铺，于是放开宽度并把三卡说明统一到 13px。
- **房间「4 人桌」**（v2.40）：字号抬上去后挤到了「规则」按钮边上，单独压回 12px 并强制单行。
- **钱包页**（v2.41）：这一屏最密（余额 + 5 档金额 + 支付方式 + 大按钮 + 两行提示塞在 379 CSS 里），
  第二档会顶出卡片，退回第一档（仍比改版前大 10~20%），并允许极端机型纵向滚动。

### 2) 老手机（WebView 77 / Chrome 77）适配

页面里原来的内核自检只管「低于 Chrome 57 不给进」，77 正好卡在中间——能进，但会踩三个坑：

| 特性 | 最低内核 | Chrome 77 的表现 |
| --- | --- | --- |
| flex 的 `gap` | 84 | 整条声明作废，元素贴在一起 |
| `clamp()` / `min()` / `max()` | 79 | 整条声明作废，字号/宽高掉回默认 |
| `inset` 简写 | 87 | 整条声明作废，绝对定位元素跑到左上角 |

这些不是"特效"，是"排版散架"，所以分两条路走：

- **排版兜底（v2.37）**：给 `html.legacy` 单独生成一套规则——77 处 `clamp()/min()/max()` 按中间值静态化、
  30 处 `inset` 展开成 `top/right/bottom/left`、150 处 flex `gap` 用相邻兄弟 `margin` 还原。
  新机器完全不加载这段（只认 `html.legacy`），一行都不受影响。
- **特效直接不开**：Chrome < 80 判定为老机，`window.__legacyFx = true`，然后
  - 吃/碰/杠/扭的动作视频 → 退回文字横幅（`effects.js`）
  - 胡牌 6 秒 1080p 大片 → 直接跳过，结算面板立刻出（`win-fx.js`）
  - 胡牌烟花 32 个粒子 → 不放（`effects.js` + `bind.js` 连 1.4 秒等待一起跳过）
  - CSS 动画/过渡/滤镜全关（`animation/transition/filter` 一律 `none`），视频浮层再挡一层 `display:none`。
  判定写在 `index.html` 的 head 内联脚本里（早于所有 CSS 和 JS），UA 解析不出 Chrome 版本时按新机处理，绝不误伤。

### 版本

`versionName 2.0.55` / `versionCode 2000055` / `APP_VERSION 2.0.55`；`index.html` 全部资源串刷到 `?v=20261202k`。

### 验证（模拟器 Medium_Phone，1080×2400 横屏，CSS 视口 914×411）

- 首页：三卡说明统一 13px 单行，标题/按钮/规则条全部变大，不再有折行。
- 设置：右栏「昵称与称号 / 点头像换图片 / 设备环境异常」明显变大，左列 6 个 tab 与底部两个大按钮不变形。
- 房间：四个座位昵称、称号、VIP、积分、叉出去按钮继续清楚，「4 人桌」不再贴到规则按钮。
- 战绩：列表行与右侧详情整体变大，标题在窄栏里折两行（字大了必然的代价，可接受）。
- 牌桌：手牌 13 张 + 摸牌一张，牌尺寸 56×79 CSS 未变，玩家胶囊与顶栏文字变大且没有挤出屏幕。
- 手动挂 `html.legacy` + `__legacyFx` 复跑一局：布局与正常模式一致（间距、定位没散），胡牌后直接进结算、没有视频层。

---

## 十四、2.0.58：牌背跟皮肤、侧家牌横放、右上工具栏收进菜单（2026-12-02，本轮 3 条）

| # | 用户诉求 | 处理 |
| --- | --- | --- |
| 1 | 牌桌的牌背没跟自己选的牌背统一 | 对家/上下家那排背牌是 `<i class="bk">`，样式里写死了 `linear-gradient(158deg,#1d6a54,#0b3229,#04120f)`，压根没读皮肤变量，所以换什么牌面都对家不变。改成读 `--back-bg`（图和底色）、`--back-art` / `--back-art-size`（花纹）、`--back-edge`（描边），跟牌墙、手牌里的扣牌、飞牌走同一套变量。实测：`body[data-face=ivory]` 下背牌是米白，切到 `jade` 立刻变绿，和牌面成套 |
| 2 | 左右两侧每张牌都是竖着的，单张要转 90° | 侧家是 `.t2-backs.v` 竖排，每张原来 24×34（竖条，像一扇小门板）。改成宽高互换：30×16（牌长 × 牌厚），相邻叠压 -8px，13 张一列约 96px 高，整体仍是竖着往下叠，单张是横的。左右两家同时生效 |
| 3 | 右上角图标太小、容易误触 | 原来 6 颗 26px 的方块（声音/暂停/册/志/聊/退出）并排，间距只有 4px，手指一按就串到隔壁（点「聊」点出「退出」扣分）。现在只留一颗 44×31 的「⋯」，点开是一张右上角弹出的大菜单：6 行、每行 60px 高、图标 + 文字分开写清楚，点空白处收起。各按钮 id 一个没改，原监听全部沿用；聊天未读红点同时挂到「⋯」上（菜单收起时也看得见） |

**顺带修的一个坑**：静音按钮原来靠 `btn.textContent = '🔊'` 换图标，进了菜单之后会把「图标 + 声音」整行文字冲掉。改成只换 `#muteIco` 那个 `<i>`，老按钮（整颗只有图标）仍按老行为写 textContent。

**版本**：`versionName 2.0.58` / `versionCode 2000058` / `APP_VERSION 2.0.58`；资源串刷到 `?v=20261202l`。

**验证**（模拟器 Medium_Phone，1080×2400 横屏）：
- 米白牌面下开局：对家 10 张背牌米白、左右两家各 13 张横条背牌、右上只有一个「⋯」。
- 切 `data-face=jade` 重开一局：三家背牌与牌面同时变绿（牌背终于成套了）。
- 点「⋯」弹出菜单：卡片 664-892 CSS（视口 914），6 行大按钮全部可点，遮罩变暗，点空白收起。
