# 变更日志

## 2026-11-26 · 兼容性加固（无需特定机型复现）v1.4.14

- **「设置」点了没反应**：三重兜底 —— ① `init()` 每步 `safeInit` 容错，某个模块在个别 ROM 抛错不再连带后续绑定；②
  弹窗打开时内联写死 `position:fixed` 四边 + 最高 z-index + `display:flex`；③ 保留 document
  级委托点击兜底，直接绑定失败也能打开
- **首页 mp4 不播放**：`<video>` 改用 `<source>` 节点并在 `readyState=0` 时主动 `load()`；新增 12
  秒看门狗（每 400ms 检查 `paused/ended` 自动续播），`touchstart` / `click` / 回到前台各补播一次
- **三按钮行距**：用相邻兄弟 `margin-left` 替代 flex `gap`，兼容 Chrome 84 以下内核
- 版本 **App 1.4.14**（versionCode 1400014，versionName "1.4.14"）

## 2026-11-26 · 国产 ROM 兼容修复 v1.4.13

- **设置弹窗点了没反应**：弹窗改用 DOM 末尾插入（`beforeend`），打开时把弹窗挪到 `body` 最后并强制重排；
  `.modal` 层级 90 → 900。旧 WebView（ColorOS 等）上弹窗排在首页之前会被整块盖住，表现为点了设置没反应、切屏后才冒出来
- **首页 mp4 图标不播放**：新增 `bootModeVideos()`，显式 `muted + loop + play()`，并在 `loadeddata` /
  `canplay` / 被暂停 / 切回前台 / 首次触摸时各补播一次，兜住国产 ROM 的自动播放限制
- **首页联机三按钮占不满**：卡片内容区是 `align-items:center`，操作行被收成内容宽；改为
  `width:100% + align-self:stretch`，三个按钮 `flex:1 1 0` 平分整行，蓝牙按钮补浅底保持同款形状
- 版本 **App 1.4.13**（versionCode 1400013，versionName "1.4.13"）

## 2026-11-25 · 手动连接（模拟器联机）v1.4.12

- **新增「手动连接房主」入口**：首页联机卡下方小字链接，输入 `IP:端口` 直连房主，绕过 UDP 自动发现。两个
  Android 模拟器之间网络是各自 NAT 隔离的，广播永远发现不了对方，只能靠电脑做端口转发验证联机全流程
- 输入框使用新增的 `openPrompt` 弹窗（与确认框同款卡片样式），自动记住上次地址
- 房主创建房间后，首页提示会显示实际监听地址与端口，方便照抄端口转发的目标
- 版本 **App 1.4.12**（versionCode 1400012，versionName "1.4.12"）

## 2026-11-25 · 联机修复 + 项目清理 v1.4.11

- **联机连不上的根因修复**：
    - `network_security_config.xml` 原来只放行 127.0.0.1，访问房主 `http://192.168.x.x:8888`
      被系统按明文流量拦截（表现为 Failed to fetch），改为局域网整体放行
    - UDP 广播漏带 HTTP 端口：8888 被占时房主实际在 8889，加入者却写死 8888。广播格式升级为
      `MAJIA:ip:httpPort:wsPort:roomId:ts`
    - `getLanIp()` 原来只认 192.168.*，10.x / 172.16~31.x 网段（含模拟器 10.0.2.15）直接返回 null
      导致房主不发广播；改为识别全部私网地址并优先 wlan/eth
    - 广播同时发 255.255.255.255 和网段广播 x.x.x.255，规避部分路由器拦截全局广播
- **清理无用文件**：删除 `assets/README.md`（旧技术说明，已由 RULES.md 取代）、`majiang.png`、7 个 scene-*
  .svg、`stack-back.jpg`、`skins.json`，以及 app 分支不该有的 PC 端残留 `target/`(261MB)、`logs/`、
  `data/`、`.screenshots/`
- 版本 **App 1.4.11**（versionCode 1400011，versionName "1.4.11"）

## 2026-11-25 · 联机低延迟 + 首页图标 mp4 + 蓝牙入口对齐 v1.4.10

- **联机延迟优化**：
    - WebSocket 推送到达后立刻刷新（新增 `refreshIfCurrentRoom`），不再干等 380ms 轮询周期；加
      `pollBusy` 防并发叠请求
    - WebSocket 连接开启 `setTcpNoDelay(true)`，关掉 Nagle 攒包，出牌小包不再多等几十毫秒
- **首页两张模式卡图标换成 mp4**：`mode-solo.mp4` / `mode-online.mp4`，
  `autoplay loop muted playsinline` 静音循环，高度与原来一致
- **蓝牙对战按钮对齐**：移入「创建房间 / 搜索加入」同一行，三颗按钮等宽等高（`flex:1` + `min-width:0` +
  文字不换行），不再额外撑高卡片；未实现前保持 `disabled` 置灰
- **安装包瘦身**：`md/json/svg` 从 noCompress 移除改为压缩存储；`packagingOptions` 排除
  LICENSE/NOTICE/kotlin 等无用条目。（体积大头仍是 7 个胡牌特效 mp4 约 24MB 和 debug 版 dex，后续可考虑转码或出
  minify 版）
- 版本 **App 1.4.10**（versionCode 1400010，versionName "1.4.10"）

## 2026-11-25 · 固定电脑 token + 踢人修复 + 蓝牙入口占位 v1.4.9

- **三个电脑固定 token**：`Room` 新增 `AI_TOKENS = {ai-1, ai-2, ai-3}`，加电脑时按顺序取第一个空闲的固定
  token（真人掉线转托管也换成这套 token），三台手机各自加电脑时同一位置的电脑能对上号，联机数据统一
- **踢电脑报「接口不存在」修复**：前端请求地址写成了 `/api/rooms/{id}/op`，而后端路由只认
  `/api/rooms/{id}/kick`，已改为正确路径；实测日志 `kick: room=292068 房主踢 张大爷(ai-1) removed=true`
- **踢人按钮文案**：「× 踢」→「叉出去」
- **蓝牙对战入口占位**：联机卡片新增「蓝牙对战（即将开放）」按钮，`disabled` + 置灰，功能未实现前不可点
- 版本 **App 1.4.9**（versionCode 1400009，versionName "1.4.9"）

## 2026-11-25 · 设备唯一 Token v1.4.8

- **一台机器一个不可变 token**：新增 `DeviceIdentity`，首次启动时用「本机 WiFi IP 四段转八位十六进制 +
  毫秒时间戳 36 进制 + 6 位随机」拼出唯一 token，落盘 `filesDir/device-id.json`；之后无论重启、升级、IP
  变化都原样读取， **绝不重算、不可修改**
- **token 和用户数据放一起**：`device-id.json` 与积分账本 `scores.json`、玩家档案 `local-profile.json`
  同在 filesDir，升级覆盖天然保留，云备份/换机迁移一并带走
- **玩家身份改用设备 token**：`Room.addHuman(name, deviceToken)` 不再每次随机
  UUID；同一台设备退出再进 / 断线重连时，直接认回原来的座位（不重复占座），房主和服务端都认得出是同一个人
- **接口与桥接**：`GET /api/local/device` 返回设备身份（只读）；玩家档案 `/api/local/profile` 响应里附带
  `deviceToken`；NativeBridge 新增 `getDeviceToken()`
- 版本 **App 1.4.8**（versionCode 1400008，versionName "1.4.8"）

## 2026-11-25 · 踢人真的踢出去了 + 自定义弹窗 v1.4.7

- **踢人功能修复（之前踢不出）**：根因是 `GameView.build` 返回的 players 列表里 **没有 token 字段** —
  前端拿 `p.token` 是 undefined → kick 接口 `targetToken=null` → 后端找不到人。给每个 player map 加了
  `pv.put("token", p.getToken())`，现在后端能找到被踢者真实身份
- **踢人确认换自定义弹窗**：之前用的是原生 `confirm()` — 样式丑、在部分安卓浏览器里还显示 HTML
  源码。换成项目里已有的 `openConfirm({title, text, okText, onOk})`（底层是 `confirmModal` +
  modal-card + 金色确定按钮），和充值弹窗、退出大厅二次确认同款美观度
- **蓝牙联机现状说明**：AndroidManifest 权限都在（BLUETOOTH_CONNECT/SCAN/ADVERTISE），`BtClient.java` +
  `BtRelay.java` 骨架也编译通过了，但 **没接 NativeBridge、没有 UI 入口、也没有 SPP socket 通信实现**
  。目前蓝牙功能 = "有权限 + 有骨架 + 没接线"。先用 WiFi 联机，如果 WiFi 联机跑通确认架构没问题，蓝牙可以复用同一套
  Room/GameService，只把 LocalServer 的 HTTP+WS+UDP 换成 RFCOMM socket 双向转发
- 版本 **App 1.4.7**（versionCode 1400007，versionName "1.4.7"）

## 2026-11-25 · 房主踢人 + 按钮防重复点击 v1.4.6

- **房主踢人功能**：
    - 后端 ApiRouter 新增 `POST /api/rooms/{id}/op?op=kick`，房主 token 校验 →
      `room.removeByToken(target)`（等待中）或 `room.quitByToken(target)`（牌局中转 AI
      托管），最后一个真人被踢走则整间散掉
    - 大厅 UI：每个非房主的座位卡片右侧显示红色「× 踢」按钮（房主才能看到），点了弹确认框 → 调后端 kick →
      所有客户端收到广播刷新座位列表
    - 电脑（AI）也能踢掉 — 房主可以踢 AI 让座位空出来给真人进
- **按钮防重复点击**：
    - 首页「创建房间」→ 点后变 disabled + 文字切「创建中...」，成功/失败 finally 自动恢复
    - 首页「搜索加入」→ 点后变 disabled + 文字切「扫描中...」，找不到房间给中文提示「没找到房间 —
      请确认两台手机在同一 WiFi 下」，finally 恢复
    - disabled 样式已有 `opacity .45 + cursor not-allowed + filter none`
- 版本 **App 1.4.6**（versionCode 1400006，versionName "1.4.6"）

## 2026-11-25 · 断线检测 + WebSocket 重连 + AI 接管 v1.4.5

- **WsServer 心跳 ↔ Room.markDisconnected 接通**：WsServer 内置 60 秒 ping/pong 心跳，任何客户端超过
  60 秒没 pong → onDisconnect → LocalServer 查 client.roomId + token → 调
  `room.markDisconnected(token)` 把这个玩家标记为掉线；Room 里已有 scheduleDisconnectAi ()， **60 秒后自动
  quitByToken (intentional=false) 转 AI 接管**，牌局不中断
- **WsServer bind ↔ Room.markReconnected 接通**：客户端 WebSocket 连上后发
  `{"action":"bind","roomId":"xxx","token":"yyy"}` → LocalServer 调 `room.markReconnected(token)`
  ；如果之前是掉线状态 → 标记回来，玩家可以继续玩
- **新增前端 lan-ws.js**：加入者 enterRoom 后自动 `LanWs.connect('ws://房主IP:wsPort')` +
  `LanWs.bind(roomId, token)`；断线自动指数退避重连（1s→2s→4s…上限30s），重连成功后自动重发 bind
- **房主 = 权威（不变）**：房主自己不连 WebSocket（跑完整引擎，前端直接 fetch 本机 HTTP）；只有 **加入者**
  才连房主的 WS 收实时广播
- **积分落盘在每个玩家自己手机**：ScoreArchive 写 `filesDir/scores.json`，升级覆盖安装天然保留 +
  Google Play 自动备份（allowBackup=true）确保卸载重装也能恢复
- **房主故障转移（TODO）**：房主挂了后把权威转移给第一个加入者需要 Room.fromJson 重建 + LocalServer
  snapshot 序列化，改动量大 → 本轮先把断线检测 + AI 接管 + 重连这三块打通，房主故障转移后续迭代
- 版本 **App 1.4.5**（versionCode 1400005，versionName "1.4.5"）

## 2026-11-25 · Pad 适配 + 积分备份 + 代码优化 v1.4.4

- **安卓 Pad 竖屏适配**：新增 `@media (orientation: portrait) and (min-width: 800px)` 断点，牌面放大到
  42px、侧栏加宽到 200px、顶栏字号加大、首页/大厅座位列表间距拉开；覆盖 Moto Tab / Galaxy Tab / Lenovo
  P11 / iPad Pro 10.5" 等常见 Pad
- **积分永不丢**：AndroidManifest `allowBackup="false"` → `"true"` + `fullBackupContent="true"` + 新建
  `res/xml/data_extraction_rules.xml` 确保 Google Play 自动备份 / 手动迁移都包含 `scores.json`、
  `wallet.json`、`local-profile.json` 三份关键文件； **升级覆盖安装**天然保留 `filesDir/`；
  **卸载重装**恢复时自动从云端拉回
- **搜索加入中文错误**：之前 fetch 跨域失败、网络断开时把英文技术错误直接显示给玩家；现在把
  `Failed to fetch`、`NetworkError`、`服务器返回异常` 翻译成「连接不上房主的服务器…」「房主那边出了点问题…」等中文提示
- **WsServer 端口冲突自动 fallback**：从严格绑定 8889 改成依次尝试 8889、8890、8891… 8899（最多 10
  个），实际端口通过 `actualPort()` 暴露给 LocalServer 和 NativeBridge 返回给前端；解决上一轮
  `EADDRINUSE` 导致 startLan 半启动、再次点击 NPE 的根因
- **startLan 半启动自愈**：第一次点击创建房间若因为任何原因中途失败（WS 起不来、UDP 起不来），留下 HTTP
  已切 0.0.0.0 但组件残缺的中间状态；第二次点击现在会检测 → `stopLanInternal()` 彻底清干净 → 完整重走一遍
- **详细日志**：LocalServer.startLan 每一步都有 Log.i 带 ★/✓/✗ 标记（反射切换 → HTTP 启动 → WS 启动 →
  UDP 启动 → 全部就绪）；排查问题只需 `adb logcat -s LocalServer WsServer MainActivity`
- **RULES.md 已是纯规则内容**，不含其他说明
- 版本 **App 1.4.4**（versionCode 1400004，versionName "1.4.4"）

## 2026-11-25 · WiFi 联机 + LAN 核心修复 v1.4.3

- **WiFi 局域网联机完整打通**：
    - 首页「创建房间」按钮：在本机创建房间 → 调 NativeBridge.startLan () 把 HTTP 从 127.0.0.1 切到
      0.0.0.0、同时起 WebSocket (默认 8889，冲突自动 +1 重试) + UDP 广播 (8890)
      ，前端自动进大厅（房主等别人加入，所有人点准备 → 房主点开局）
    - 首页「搜索加入」按钮：调 NativeBridge.scanLan () 搜 UDP 广播（4 秒）→ 切 apiBase 到房主 IP → join →
      进入房主的大厅
    - 加入者 fetch 跨域：LocalServer 在 LAN 模式下自动加 CORS 头（Access-Control-Allow-Origin: *）+
      OPTIONS preflight 直接返回
    - 房主 = 权威：房主跑完整 Game.java 引擎；ApiRouter 9 个写操作（建房/加入/开局/准备/加电脑/摇骰/下一手/打牌/离开）成功后标记
      broadcastRoomId，LocalServer 通过 WsServer.broadcast () 推给所有加入者
    - 掉线重连：加入者 WebSocket 断了没关系，重新 poll `/api/rooms/{id}/state` 就能拿到最新房间状态
    - 房主踢人：房主是权威，房主的 ApiRouter 有 leave / kick 逻辑
- **WsServer 端口 fallback**：WebSocket 启动时端口冲突自动 +1 重试（最多 10 个），实际端口通过
  actualPort () 暴露给 LocalServer 和 NativeBridge
- **半启动状态自愈**：startLan 检测到 "lanBind=true 但 wsServer 或 UDP 没起来" 的半启动状态 → 自动
  stopLanInternal () 清干净 → 再完整重走一遍
- **详细日志输出**：startLan 每一步（反射 HTTP 切换、WebSocket 启动、UDP 广播）都打 Log.i，成功/失败都有带
  ★ / ✓ / ✗ 标记，排查问题直接看 `adb logcat -s LocalServer WsServer MainActivity`
- **UI 调整**：
    - 分数位置从充值按钮里移到玩家名片后面（头像+昵称+竖线+分数+充值按钮）
    - AI 难度三档强制横排：`.set-radio-row { flex-direction: row; flex-wrap: nowrap }`，label 加 flex:
      0 0 auto 不让父容器换行
    - 联机卡图标补齐（mode-online.gif）、两个按钮和单机卡同款金色（btn gold mode-btn）
    - 公共牌河修复：`.river-all .tile.small { flex: 0 1 var(--river-w) }` — 牌有基础宽度，空间不够缩窄但绝不撑满
- **版本号修正**：前端 main.js 里 APP_VERSION 从 1.3.1 → 1.4.3（之前只有 build.gradle 改了，前端没改所以首页一直显示
  1.3.1）
- **蓝牙联机**：BtRelay / BtClient 骨架已在 server 包中，编译通过；后续补 Android Shell 权限 + UI 对接后启用
- 版本 **App 1.4.3**（versionCode 1400003，versionName "1.4.3"）

## 2026-11-25 · 整桌三等分、牌面统一、牌海可滚动

- **整桌三等分**：左栏 1 / 牌海 1 / 右栏 1，窗口怎么变三边都同比例。
- **侧栏一行一副露**：副露多了往下叠、栏体变高，不撑宽栏。
- **侧栏和牌海牌面完全统一**：共用 `--game-tile-w` 变量，任何断点都不会一边大一边小。
- **牌海可滚动**：弃牌多了横向 / 纵向滚动查看，不再裁掉。
- 版本 v2.2.7（App 1.2.7）。

## 2026-11-25 · 侧栏收窄为一行一副露

- **侧栏比例化**：整桌按 12 份分，左右各 2 份、中间牌海 8 份；一行一副露，副露多了往下叠、栏体变高，牌面仍是 26px。
- 版本 v2.2.6（App 1.2.6）。

## 2026-11-25 · 侧栏排版、副露牌背、头像裁剪与设置竖排

- **侧栏**：栏宽保持收窄（两副露一行），牌面恢复原来大小；左右两栏都改成「第一家贴顶、第二家落在栏中间」，左右对称，不再一边挤一边空。
- **副露来路**：别人给的那张牌不再躺倒，改成扣成牌背摆在左/中/右，位置表示上家/对家/下家，开杠照样按这张牌找人付分。
- **头像**：点昵称这行的头像可换；「相册」现在能拉起系统图片库，选完进入裁剪框，可拖动位置、滑杆缩放，确认后统一存成 48×48。
- **设置**：tab 从横排改为左侧竖排，右边只显示当前分组。
- 版本 v2.2.4（App 1.2.4）。

## 2026-11-24 · 动作/骰子换 MP4、侧栏更窄、胡牌按牌型播片、自选头像、AI 三档细化

- **吃碰杠扭与摇骰子改用 MP4**：动作素材换成 `fx/act/*.mp4`，骰子换成 `fx/dice/dice-N.mp4`，不再受 GIF 单路解码限制，连着几下动作也能正常播放；素材缺失或自动播放被拦时自动退回喊牌横幅 / 静态骰面。
- **侧栏再收窄**：左右两条副露栏从 200px 压到 150px，牌面宽 10~12px，中间牌海更宽，四家弃牌全摊开也不用横滑。
- **侧栏顺序固定**：左边上家在上、玩家在下，右边对家在上、下家在下。
- **胡牌按牌型播动画**：七对系列播 `qixiannv`，青龙/混龙播 `qinglong`，清凤/混凤播 `fenghuang`，十三幺/十三不靠播 `shisantaibao`，四混/三元/四喜播 `sidatianwang`，神将/混将播 `yiduimenshen`，其余播 `win-s`。
- **头像**：默认红中麻将牌；可点「相册」从图片库选图，居中裁成 48×48 存服务端，和内置头像同一规格。
- **AI 三档按规则设置细化**：258 将、平度 8、扣听、荒庄翻倍、混牌、花牌、扭牌都读房间设置；低级只看牌效、不防守、见碰就碰、能扭就扭、听牌就扣；中级完整牌效 + 258 约束 + 条件副露 + 记下家舍牌 + 基础防守；高级按剩余进张与三家牌河算期望，荒庄翻倍时更积极。
- 版本 v2.2.3（App 1.2.3）。
