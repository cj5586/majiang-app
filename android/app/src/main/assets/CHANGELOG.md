# 变更日志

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

## 2026-11-25 · 联机连不上根因修复 + 手动连接 v1.4.11–1.4.12

- **联机连不上的根因修复**：
    - `network_security_config.xml` 原来只放行 127.0.0.1，访问房主 `http://192.168.x.x:8888`
      被系统按明文流量拦截（Failed to fetch），改为局域网整体放行
    - UDP 广播漏带 HTTP 端口：8888 被占时房主实际在 8889，加入者却写死 8888。广播格式升级为
      `MAJIA:ip:httpPort:wsPort:roomId:ts`
    - `getLanIp()` 原来只认 192.168.*，10.x / 172.16~31.x 网段（含模拟器 10.0.2.15）直接返回 null
      导致房主不发广播；改为识别全部私网地址并优先 wlan/eth
    - 广播同时发 255.255.255.255 和网段广播 x.x.x.255，规避部分路由器拦截全局广播
- **新增「手动连接房主」入口**：首页联机卡下方小字链接，输入 `IP:端口` 直连房主，绕过 UDP 自动发现
  （两个模拟器之间 NAT 隔离，广播互相收不到，只能靠电脑端口转发联调）；输入框用新增的 `openPrompt`
  弹窗，自动记住上次地址
- **清理无用文件**：删除 `assets/README.md`、`majiang.png`、7 个 scene-*.svg、`stack-back.jpg`、
  `skins.json`，以及 app 分支不该有的 PC 端残留 `target/`(261MB)、`logs/`、`data/`、`.screenshots/`
- 版本 **App 1.4.11 / 1.4.12**（versionCode 1400011 / 1400012）
