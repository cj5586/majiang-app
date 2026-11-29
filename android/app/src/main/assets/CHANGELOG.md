# 变更日志

## 2026-11-29 · 老机型打牌卡顿 / 打不出去牌 · v1.4.25c

### 🔴 Bug 修复

- **打不出去牌（最主要）**：`api()` 没有超时。老手机 + 局域网抖动时 fetch 会一直挂着，
  不 resolve 也不 reject，于是 `act()` 里的 `S.busy` 永远不复位，之后每一次点牌都被当成
  「上一个动作还没回来」静默丢掉 → 玩家只看到点了没反应。
  **修复**：`api()` 全局限时（默认 10 秒，AbortController + Promise.race 双保险），
  超时抛「网络超时，请重试」；`act()` 加 12 秒保险丝强制复位 `S.busy`；
  忙碌时的重提从 1 次 150ms 改成 2 次（180ms / 450ms）。
- **骰子动画卡住会锁死手牌**：老内核上骰子视频的 `loadeddata` / `ended` 偶尔不回调，
  动画收尾不来 → `diceBusy` 一直是 true，手牌点哪张都出不去。
  **修复**：新增 `armDiceGuard()` 保险丝，`diceBusy` 挂起 6 秒强制放开；`tapTile` 的
  动画锁定时长从 8 秒收紧到 5 秒。
- **点牌无反馈**：出牌要等一次请求 + 整刷回来，老机器上几百毫秒里牌面纹丝不动。
  **修复**：点下去先把那张牌压暗（1.2 秒后自动复原），让玩家知道点上了。

### ⚡ 性能优化（老机型掉帧）

- **`show()` 每轮强制重排**：牌桌 380ms 轮询一次都会调用 `show(#game)`，原实现无条件
  `void el.offsetWidth`，等于每 380ms 逼浏览器同步排版整张桌子。
  改成只在「由隐藏变显示」时才强制重排。
- **`fitRiver()` 每轮两次强制布局**：牌海自适应每次都 `removeProperty` + `getComputedStyle`
  + `getBoundingClientRect`。改成按「牌数 + 牌海宽度 + 窗口尺寸」缓存，没变就直接返回。
- **`renderGame()` 每轮重写十来个文本节点**：改成 `setText()`，值没变就不赋值。

---

## 2026-11-26 · 结算页牌面修复 · v1.4.25b

### 🔴 Bug 修复

- **结算页牌面变成两条白线**：CSS 加载顺序 `tile.css → ... → panels.css → ... → responsive.css`，
  responsive.css 在所有 CSS 最后加载，其中 `@media (orientation:landscape) and (max-height:400px)`
  的 media query 用了 `clamp()` 和 `aspect-ratio`（Chrome 79/88+ 才支持），覆盖了 panels.css 里的
  fallback。
  Chrome 76 不认 clamp → `width: var(--w)` 丢弃；不认 aspect-ratio + `height:auto` → height 塌成 0；
  宽高全丢 → 只剩 border 边框 → 看起来像两条白线。 **修复**：在 responsive.css 末尾（整个 CSS 链最末端）补上
  `@supports not` fallback：
  `--w: 30px/27px/25px`（替代 clamp）+ `height: calc(var(--w) * 1.42)`（替代 aspect-ratio），
  选择器必须跟 responsive.css 自己 media query 里的一模一样才压得住。

---

## 2026-11-26 · 老内核动画流畅度提升 · v1.4.25a

### 🟡 老内核动画流畅度（OPPO A35 Chrome 76）

- **骰子动画卡顿**：原来 `@keyframes dieRoll` 同时做 `rotate()` + `translateY()`，`translateY`
  每帧触发 paint，Chrome 76 合成层优化差 → 改成 **只保留 rotate**（只触发 composite）
  + 每步加 `translateZ(0)` 强制提升 GPU 合成层 + `.die.rolling` 加 `will-change: transform`
    让浏览器提前分配合成层。
- **WebSettings 渲染优先级**：加 `setRenderPriority(HIGH)` + `setEnableSmoothTransition(true)`，
  老内核上 WebView 渲染动画时能抢更多主线程 CPU 时间。

### 🔴 Android 10 兼容性（OPPO A35 PEFM00）

- **所有弹窗/骰子/视频层全失效**：CSS 里用了 17 处 `inset: 0`（Chrome 87 才支持，Android 10 自带
  WebView 是 Chrome 76-83），
  导致 dice-layer、modal、结算弹窗、首页背景、牌面朝里等所有元素定位全部失效。
  全部改成 `top:0;right:0;bottom:0;left:0;` 兼容写法。涉及 7 个 CSS
  文件（dice/home/modal/panels/table/tile/wall）。

### ✅ 延续 v1.4.25 的修复（见下方完整条目）

## 2026-11-26 · 蓝牙联机完善 + 稳定性加固 + 番分明细 v1.4.25

### 🔴 Bug 修复

- **蓝牙加入者「找不到接口」**：bt.js 调 `/api/rooms/{roomId}/join` 但 ApiRouter 只匹配
  `/api/rooms/join`（4 段路径），
  蓝牙场景走 5 段路径直接落「接口不存在」。前端改回 4 段，后端兜底 5 段路径也能匹配上。
- **加入者看不到骰子动画**：蓝牙加入者晚到房间时 phase 已经过了 ROLL_DEALER/DEALING，
  `syncDice()` 先处理 awaitRoll/ROLL_HUN 的按钮提示直接 return， **跳过了 dealerDice/dealDice
  的补播逻辑**。
  现在补播优先——只要后端 state 里骰子信息还在且没播过，就补播一遍动画。
- **房主被杀后加入者卡死「本局结束」**：`SettleFlow.finish()` 里 phase 先设 FINISHED、result 最后才设，
  中间 30 行代码（亮牌/调分/计 bankrupt）是个窗口。房主在这窗口被杀 → snapshot 抓到 phase=FINISHED +
  result=null
  → 前端 renderResult gate 命中 → 结算页 hide → 卡死。 **两层修复**：① phase 和 result 赋值换顺序（先
  result 再 phase）；
  ② RoomSnapshot.restore 加安全网——发现 phase=FINISHED 但 result=null 就自动回退到 RESPONSE 阶段。
- **蓝牙断开后 AI 接手等 60 秒**：原来 LAN 超时巡检和蓝牙断开都走 `markDisconnected(token)` → 60 秒后
  AI 接手。
  蓝牙断开是明确信号（不是超时），加 `markDisconnected(token, immediate)` 重载，蓝牙传 `true` → 5 秒 AI
  接手。
- **蓝牙杀进程回来没自动重连**：`__btDisconnected` 原来只 toast 一下。现在 localStorage 存
  `__bt_session`，
  断开后 2 秒自动重连（最多 3 次），App 重启时 main.js 调 `btAutoRestore()` 自动恢复进房间。
- **8s 接盘定时器不可取消**：退出房间后 `takeoverTimer` 还会触发 → 别人的 App 被偷偷设成房主。
  加 `clearTimeout` 处理。

### 🟡 性能优化

- **HTTP ↔ scheduler 竞态**：Room 用 `synchronized(Room.this)`，Game scheduler 用 `synchronized(g)` ——
  两把独立的锁，
  两个请求同时到达可能改坏 Game 状态。Game 构造加 sharedLock = Room.this，两边共用一把锁，写操作严格串行。
- **广播线程池**：每笔写操作（出牌/碰/杠/胡）都 `new Thread().start()`，打一局上百个短命线程。
  改成 `fixedThreadPool(4)` + daemon 线程，startLan/shutdownLan 自动管理。
- **ScoreArchive 原子写**：原来直接 `FileOutputStream.write()`，中途断电半截 JSON 丢账本。
  改成先写 `.tmp` 再 `renameTo()` 覆盖，rename 在 Android 上是原子的。
- **doRollHun 安全上限**：翻花牌重摇 while (true) 加 MAX_REROLLS=500 防止极端情况卡死摸牌流程。

### 🟢 用户体验

- **按钮矩形 outline 框**：`.btn` 没关 focus outline，Android WebView 点击后保留 :focus → 矩形实线。
  加 `outline: none !important` + `-webkit-tap-highlight-color: transparent`。
- **蓝牙自动连接**：已配对只有一台设备 → 跳过列表直接连；多台才让用户选。
- **默认名字加设备后缀**：两台手机默认都叫「玩家」容易混，现在如果用户没改名字自动加设备名首字（玩家A/玩家B）。
- **番分明细**：`HandAnalyzer` 所有番型输出改成「番型名 (分数)」格式（十三幺 (10)、四暗刻 (10)、海底捞
  (5)），
  结算页 summary 一行里用户能看到每个番型各加了多少分。

### 技术债务清理

- WebResourceError 兜底日志：某些机型资源加载失败 WebView 吞掉错误，加日志方便定位白屏。
- RoomSnapshot 补完整 capture/restore：Pending 字段（RESPONSE 阶段谁出牌、等谁响应）跨包改成 public +
  序列化。
- handleBack/onPause/onResume 对齐前端 app-back.js：Java 层不再内联 JS，统一走
  `evaluateJavascript("window.appBack()")`。

- 版本 **App 1.4.25**（versionCode 1400025，versionName "1.4.25"）

## 2026-11-26 · 房主被杀后自动接牌局 v1.4.24

- **联机断线不丢牌**：房主 App 闪退 / 被杀 / 没电时，加入者的 WebSocket 会在 8 秒内自动检测出「房主真死了」。
  这时新的 `ownerToken`（由 Room 里自动推出来的下一个真人）对应的加入者，会用房主之前每一步动作后都在推的完整
  Room+Game 快照
  （含 4 家完整手牌、Wall 剩余 TileItem、混牌 slot、弃牌河、响应窗口状态），在自己手机上启动 LocalServer
  当新房主，把刚才那局接着打完。
- **RoomSnapshot POJO**：新建 `com.majiang.app.majiang.room.RoomSnapshot`，
  `capture(Room)` 抓完整状态 → `restore(scheduler, aiDelayMs)` 反序列化造活 Room+Game。
  所有字段都是 Gson 能直接序列化的纯数据，`TileItem.id` 完整保留，前端拿到 id 对得上。
- **房主端额外广播**：`LocalServer.broadcastRoomState` 每次推 `room-state`（GameView，隐藏其他玩家手牌）后，
  紧跟着推一份 `room-snapshot`（完整公开数据，只给在局加入者）。
- **加入者端存快照**：前端 `lan-ws.js` 收到 `room-snapshot` 后存内存 + `localStorage` 备份（App
  被杀也能恢复）；
  `checkHostDeadAndTakeover` 在 WS onclose 8 秒后检测：WS 没重连 + HTTP state 拉不到 → 房主死了；
  再比对自己是不是 snapshot 里的新 owner → 调 `/api/local/becomeOwner` 把快照传给 LocalServer。
- **becomeOwner**：LocalServer 拦截 `/api/local/becomeOwner`，反序列化 → restore Room → 塞进
  GameService → 停蓝牙 →
  启动 LAN bind（WS+UDP）。`snapshot.ownerToken` 和调用人 token 必须一致，防止抢房。
- Wall 新增 `getTiles/getIndex/getTakenPos/getFlippedPos/restoreFrom`；Game 加 `@Setter`（Lombok）给非
  final 字段，
  `revealHands/winTiles` 改 public 让 RoomSnapshot 能访问。
- 版本 **App 1.4.24**（versionCode 1400024，versionName "1.4.24"）

## 2026-11-26 · 规则设置补提示 v1.4.23

- **规则设置区补灰色小字说明**：设置 → 规则 里，7 个开关下方加了一整段说明。
  最关键一条 — 「只允许自摸」旁边写明「勾选后放炮胡和抢杠胡会一并禁用」，
  其他规则（平度 8 张、允许扣听、荒庄翻倍、启用混牌）也各有一句大白话。
- 版本 **App 1.4.23**（versionCode 1400023，versionName "1.4.23"）

## 2026-11-26 · 高级电脑补齐防守、特殊牌型与让牌 v1.4.22

- **防守精细化**：危险度新增「字牌场上见三张降一档」「对手这门打得多更安全 / 几乎没打更危险」，
  已扣听的对手再加权；高级不再只看牌是不是现物。
- **特殊牌型真实向听**：`HandShape` 新增十三幺、十三不靠向听计算；牌型路线不再用「大概还差几张」估，
  AI 确实会为这两条大牌路线留牌。
- **手把一主动追求**：已有三副露时，再碰 / 吃只要向听不倒退就做，胡了有手把一 +5。
- **杠上开花 / 海底捞**：暗杠 / 补杠继续按「向听不倒退」开，杠后从牌尾补牌，补到成牌即计杠上开花 +5；
  牌墙最后 8 张时提高进攻性，最后 6 张防守权重减半，主动冲海底捞。
- **让牌**：高级在「大幅领先 10 分以上 + 胡的是小牌 + 早巡 + 不是庄家点炮 + 不是自己坐庄」时，
  会放掉小胡等自摸多收两家；抢杠胡 / 大牌 / 晚巡一律照胡。
- 版本 **App 1.4.22**（versionCode 1400022，versionName "1.4.22"）

## 2026-11-26 · 高级电脑接入分数局势与听牌威胁 v1.4.21

- **分数局势**：高级电脑看四家累计分排名。领先时出牌更保守、高分路线更早止损；落后时防守权重收小、
  高分路线多给几巡。四家分数没拉开（刚开局）时不启用，避免一上来就误判自己领先而龟缩。
- **听牌威胁**：危险度计算里，已经扣听的对手按明牌听口再加一档权重；配合原有的庄家 ×2，
  防点炮优先防庄家和已听牌的人。
- 版本 **App 1.4.21**（versionCode 1400021，versionName "1.4.21"）

## 2026-11-26 · 电脑 AI 按难度拆分策略类 v1.4.20

- **结构重构**：原来低 / 中 / 高三档逻辑全挤在 `Ai.java`，用 `if (lv == HIGH)` 分支，规则越加越难读。
  现在按策略模式拆成 `engine/ai` 包：`AiStrategy` 接口 + `BaseAiStrategy`（三档共用的扭花 / 扭牌 /
  杠 / 扣听 / 出牌流程）+ `LowAiStrategy` / `MidAiStrategy` / `HighAiStrategy` 三档实现，`Ai` 只做门面。
- **花牌暗花**：中 / 高级早巡只有一张花时先留着等第二张凑暗花（每家 2 分），牌墙不足 1/3 才单扭止损。
- **扭牌分档**：四风扭（补一张牌）门槛低；幺鸡东南 / 中发白（净减三张）必须让向听真的进步才扭。
- **混牌参与扭牌**：中 / 高级最多用一张混牌顶位扭牌，不再整组拒绝；两张及以上混牌不拿去扭。
- **混牌换回**：摸到扭牌组里被混牌顶掉的真牌时，主动走「续扭 / 换混」把混牌换回手里。
- **庄家感知**：庄家开杠 / 扭牌更积极；出牌危险度里庄家的铳牌权重 ×2（点庄翻倍）。
- **中级**：混牌会用来顶位但不强求；出牌读下家舍牌；按清一色 / 混一色 / 七对 / 碰碰胡规划路线，
  早巡靠不上或过了止损巡目就回标准型；吃碰杠前先看会不会破坏高分路线；荒庄翻倍时提高进攻性。
- **高级**：进张按牌河剩余张数折算；提前拆「两头都堵死」的死搭子（如混牌是 7 万时的 8 万 9 万）；
  三家一起读危险度，手牌远时重防守，胡不了也不放炮。
- **低级**：随机失误池里加入「把混牌当普通牌打掉」（约 12%），并降低 258 / 平度 8 的规则权重，
  更容易出现听牌了却不符合胡牌条件的新手感。
- 版本 **App 1.4.20**（versionCode 1400020，versionName "1.4.20"）

