# 变更日志

## 2026-11-26 · 蓝牙一对一联机 v1.4.18

- **蓝牙一对一（无需 WiFi）**：首页「蓝牙对战」正式可用，两台手机先在系统里配对，房主点「我当房主」、
  另一方点「连朋友手机」选设备即可开局
- **房主侧**：`BtRelay` 在房主手机上开 RFCOMM (SDP) 服务，加入者连上直接跑房主的 `ApiRouter`；
  写操作后把 `stateChanged` 推给蓝牙客户端（和 LAN 的 WS 广播同一套 Room 状态）
- **加入者侧**：`LocalServer` 新增蓝牙代理模式——前端仍然 fetch `127.0.0.1`，
  `/api/*`（除 `/api/local/*`）自动经蓝牙转发给房主，前端一行不用改；`BtClient` 改成单读线程 +
  Future 分发，修掉「请求线程和事件线程抢同一个流」导致的偶发超时
- **自动拿房号**：加入者连上后调 `T_BT_INFO` 问出房主当前房间号，不用手输；`T_WS_BIND` 绑定座位，
  蓝牙断开会走 `markDisconnected`，超时后 AI 接管
- **权限**：Android 12+ 首次点蓝牙时申请 `BLUETOOTH_CONNECT / BLUETOOTH_SCAN`，未授权会提示重试；
  退出房间统一 `btStopAll()` 收尾
- 版本 **App 1.4.18**（versionCode 1400018，versionName "1.4.18"）

## 2026-11-26 · 定庄骰改为每位真人各点一次 v1.4.17

- **问题**：联机开局摇骰定庄时，四家骰子只有一个人点一下就全部摇完，其他真人没有参与
- **修复**：`Room` 新增 `dealerRolled[4]` 记录每家是否已摇；定庄那段改成「各摇各的」——电脑座位开局
  即算摇过，每个真人点一次自己的两颗骰子，四家都摇完才播定庄结果、进入开门。中途有人一直不点，
  超时后自动补齐其余骰子并继续走开门，不会卡住牌局
- **前端**：`GameView` 输出 `myRolled` / `rolledSeats`；定庄弹窗里摇过的人按钮收起、显示「等其他人摇完」，
  并列出还没摇的玩家昵称
- 版本 **App 1.4.17**（versionCode 1400017，versionName "1.4.17"）

## 2026-11-26 · 首页 mp4 图标彻底不再露播放按钮 v1.4.16

- **根因修复：本地服务把 mp4 当成了 `application/octet-stream`**，而且是 200 + chunked、不回
  `Content-Length`、不支持 `Range`。Android 播放器（WebView 里的 MediaPlayer / ExoPlayer）打开视频前会发
  `Range: bytes=0-`，服务器不回 206 就认为该地址不可播放，页面上留下的正是那个"开始按钮"。
  `LocalServer` 现在补上 `mp4/m4v/webm/ogv` 的 MIME，并按 assets 真实长度回 `Content-Length` +
  `Accept-Ranges`，`Range` 请求回 `206 Partial Content` + `Content-Range`
- **图标改成"静态底牌 + 成功才露视频"**：两张模式卡的 `.mode-art` 里先铺一张静态麻将牌；`<video>`
  绝对定位盖在上面且 `opacity:0`。只有 `timeupdate` 证明 `currentTime` 真的在走，才给容器挂
  `is-playing`
  把视频显出来。被系统暂停立刻收起，4 秒还没出画面直接删掉 video 节点，只留静态牌
- 无论哪种 ROM，都不可能出现"一个视频开始按钮一直放那"
- 版本 **App 1.4.16**（versionCode 1400016，versionName "1.4.16"）

## 2026-11-26 · 首页图标播放兜底 v1.4.15

- **OPPO A35 上图标位置一直显示一个"播放"按钮**：`<video>` 增加 X5 内核参数（`x5-playsinline` /
  `x5-video-player-type="h5-page"`），并用 CSS 隐藏 `::-webkit-media-controls*` 原生控件
- **真正播不起来就降级，不再留个卡住的按钮**：监听 `error`；启动 4 秒后若 `readyState=0` 或
  `currentTime` 一直为 0，能解出画面就把首帧固化成 canvas，连首帧都没有就换成静态麻将牌占位
- 版本 **App 1.4.15**（versionCode 1400015，versionName "1.4.15"）

## 2026-11-26 · 国产 ROM 兼容加固 v1.4.13–1.4.14

- **「设置」点了没反应**：三重兜底 —— ① `init()` 每步 `safeInit` 容错，某个模块在个别 ROM 抛错不再连带
  后续绑定；② 弹窗改用 DOM 末尾插入（`beforeend`），打开时挪到 `body` 最后、内联写死
  `position:fixed` 四边 + 最高 z-index + `display:flex`，`.modal` 层级 90 → 900；③ document 级委托点击兜底
- **首页 mp4 不播放**：`bootModeVideos()` 显式 `muted + loop + play()`，`loadeddata` / `canplay` /
  被暂停 / 切回前台 / 首次触摸各补播一次；`<video>` 改用 `<source>` 节点，`readyState=0` 时主动
  `load()`；
  12 秒看门狗（每 400ms）兜住被系统静默暂停
- **首页联机三按钮占不满**：卡片内容区是 `align-items:center`，操作行被收成内容宽；改为
  `width:100% + align-self:stretch`，三个按钮 `flex:1 1 0` 平分整行；行距用相邻兄弟 `margin-left`
  替代 flex `gap`，兼容 Chrome 84 以下内核
- 版本 **App 1.4.13 / 1.4.14**（versionCode 1400013 / 1400014）
