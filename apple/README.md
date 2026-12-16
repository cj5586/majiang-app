# 青岛麻将 · iOS（apple/）

iPhone 版工程。原生壳用 Swift + WKWebView，界面与安卓共用同一套 H5（复制在 `www/`），
桥接层按安卓 `MainActivity.NativeBridge` 的 18 个方法 1:1 对齐。

现在的状态：**工程能编译、页面能起来、界面与交互完整**；**牌局引擎还没移植**（见第四节），
所以单机开局、开房这些动作会在页面上提示「iOS 版牌局服务尚未接入」。

这份是**付费买断版**：没有充值、没有广告、没有借分，分数只存本机、见底自动补 500（见第六节）。

`www/` 跟随安卓 **2.0.179**（`MARKETING_VERSION` 已同步为 2.0.179，缓存串 `20261209z179`）。
安卓再往前走时，按第八节跑一次同步脚本；`index.html` 与付费版改过的那批 js 需要手工合并（2.0.179 的二维码改动就是这样合进来的，见第十一节）。

**首版只发 iPhone**：`TARGETED_DEVICE_FAMILY = "1"`（不再声明 iPad）。iPad 要不要一起发还没定（见第九节 S-i04），
定了就改回 `"1,2"` 一处即可，缩放档位表里已经留了 iPad 的兜底分支。

---

## 一、目录

```
apple/
├── Majiang.xcodeproj/          Xcode 工程（含共享 scheme，直接可 Run）
├── Majiang/
│   ├── AppDelegate.swift       启动入口
│   ├── SceneDelegate.swift     前后台 -> appPause / appResume
│   ├── WebViewController.swift WKWebView、启动页、缩放、错误页、弹窗
│   ├── LocalHTTPServer.swift   本机 HTTP 服务（静态资源 + Range + 原生桥路由）
│   ├── NativeBridge.swift      18 个桥方法
│   ├── LanScanner.swift        UDP 8890 扫房间（与安卓同协议）/ 常驻监听 LanMonitor / 取本机 IP
│   ├── QRScanner.swift         App 内相机扫码（iOS 独有，见第十一节）
│   ├── DeviceIdentity.swift    设备 token（与安卓同算法）
│   ├── Log.swift               NSLog 封装
│   ├── Rule/                   牌局规则层（自 Tile 起逐类移植安卓 rule 包，见第十节）
│   ├── Info.plist              横屏、ATS、本地网络、相册权限说明
│   └── Assets.xcassets/        AppIcon（1024）+ 启动底色
├── www/                        前端资源（蓝色文件夹引用，整份原样进 Bundle）
├── Tests/
│   ├── fixtures.json           安卓 Java 版算出的标准答案（26 条：牌墙 / 胡牌 / 向形）
│   ├── RuleCheck/main.swift    Swift 版对账程序（CI 里 swiftc 编译后直接跑）
│   └── java-baseline/          生成 fixtures 用的 Java 生成器（探针 Main + 占位 RoomSnapshot）
└── tools/
    ├── build-ipa.md            没有 Mac 怎么出可安装的包（CI / 云 Mac / Sideloadly）
    ├── convert-media.ps1       ogg/mp3 -> m4a、mp4 编码校验（iOS 不认 Ogg，必须跑一次）
    ├── gen-rule-fixtures.ps1   本机 JDK 跑安卓 rule 包，重生成 Tests/fixtures.json
    ├── check-www-sync.ps1      检查 www 与安卓 assets 是否一致（CI 会跑，落后就红）
    └── sync-www.ps1            从 android/assets 同步前端改动
```

`www/` 是「蓝色文件夹引用」（folder reference），不是普通 group：Build 之后整份原样落在
`Majiang.app/www/`，`LocalHTTPServer` 从 `Bundle.main.url(forResource: "www")` 取根，往里加文件不用动工程。

`www/` 与安卓那份的差异分三类（完整清单也写在 `tools/sync-www.ps1` 开头）：

| 文件 | 改动 |
| --- | --- |
| `index.html` | iOS 的 viewport / apple-meta / `ios.css` / `ios-bridge.js` 引用；脚本清单里换掉 `wallet.js`、去掉 `free-mode.js` |
| `css/ios.css` | 新增：点按高亮、长按菜单、双击缩放、字号自膨胀、边缘回弹全关掉；输入框统一 16px（见第五节） |
| `js/core/ios-bridge.js` | 新增：把 `window.MajiangNative` 接到本机 HTTP 的 `/__native` 上 |
| `js/core/paid-wallet.js` | 新增：付费版本地分数，顶替 `wallet.js` 的同一批全局函数（见第六节） |
| `js/core/wallet.js` | **删除**：充值（下单 / 微信支付宝 / 订单轮询）整份不进包 |
| `js/core/free-mode.js` | **删除**：小程序免费版开关，付费版用不上 |
| `js/core/util.js`、`js/core/profile.js`、`js/screens/{app-back,nav,home,lobby,result}.js`、`js/views/{home,lobby,modals,result}.js` | 移除充值弹窗、广告占位流程、借分入口与相关文案；`screens/home.js` 另外带调试面板的 iOS UA 分支 |
| `audio/bgm.m4a`、`audio/hu.m4a`、`voices/**/*.m4a` | 原 `.mp3` / `.ogg` 转成 AAC（见第七节）；`voice-pack.js`、`deal-voice.js`、`audio.js`、`win-fx.js` 里的文件名跟着改成 `.m4a` |

除上述与 `css/ios.css`、`ios-bridge.js` 外，其余文件（css / images / 大部分 js）与安卓逐字节相同；
媒体另算 —— 安卓那边是 `.ogg` + `.mp3`，这边是 425 个 `.m4a`，同一批素材、不同封装。

---

## 二、编译

1. 用 Xcode 打开 `apple/Majiang.xcodeproj`；
2. 选中 `Majiang` target → Signing & Capabilities，选自己的 Team（Bundle ID 默认 `com.majiang.app`，重名就改一个）；
3. 选一台 iPhone（真机或模拟器，**iOS 15+**），Run。

> 为什么卡 iOS 15：页面里用了 `aspect-ratio`（18 处）和 `inset:`（34 处），
> 这两个都是 Safari 15.0 才稳定支持；部署到 14 的话，14.x 设备上牌桌尺寸会散。
> 需要覆盖更低系统的话，得先把这两批 CSS 改写掉。

模拟器能跑静态页面，但**扫房间、存相册、分享**要在真机上才准。

没有 Mac 也没关系：`.github/workflows/ios-build.yml` 会在 GitHub 的 macOS 机器上编出未签名的 ipa，
再到 Windows 用 Sideloadly 拿免费 Apple ID 重签就能装机 —— 全流程见 `tools/build-ipa.md`。
（Windows 本地编不出来，Apple 的工具链只在 macOS 上。）

⚠️ **这台机器编不了，且已定：先盲写，不追求当场编译。** 仓库只有一个远端 `origin`（`https://gitee.com/cj5586/majiang.git`），
Gitee 没有 macOS runner，本机也没有 `swiftc` / `xcodebuild`。所以 `Rule` 六份、`QRScanner`、`LanMonitor`、`Engine` 这一批
全是在 Windows 上做静态复核（括号平衡、`node --check`、`check_pbx.py`、逐行对照 Java）写出来的。

爸爸 2026-12-09 拍板：**不等编译，继续往下搬**，等将来有 Mac 或 GitHub 远端时再一次性把错误清干净。
因此写代码时遵守两条，尽量少留坑：①对照 Java 逐行搬，不顺手重构；②能加 `//` 注释标明对应 Java 行号的就标上。

---

## 三、桥接怎么做的（这段决定了前端一行都没改）

安卓是 `addJavascriptInterface`，方法直接 `return` 一个 JSON 字符串，前端拿到的就是同步结果：

```js
var res = bridge.startLan(roomId);   // 立刻拿到 '{"ok":true,...}'
```

WKWebView 的 `messageHandlers.postMessage` 只有异步、没有返回值。前端有 40 多处这种同步调用，
全改 async 等于把 `net.js`、`bt.js`、`history.js`、`nav.js` 的时序全部重排一遍。

所以换一条路：页面本来就是从本机 HTTP 服务加载的，那就让桥也走这个服务。

```
window.MajiangNative.startLan(id)
  -> www/js/core/ios-bridge.js   同步 XHR POST /__native/startLan  {"args":[id]}
  -> LocalHTTPServer.route()     认出 /__native/ 前缀，把方法名和参数交给 NativeBridge
  -> NativeBridge.handle()       返回 JSON 字符串
  -> XHR 同步拿到 responseText   前端拿到的还是那个字符串
```

代价与边界：

- `scanLan` 仍然会阻塞 JS 主线程（等 UDP 收包），但已经把上限压到 **2.5 秒**：
  房主每秒广播一次，2 秒足够收到一包，再等只是在冻界面；
- `saveImage` 不再阻塞：写相册要先弹「允许访问照片」，玩家犹豫多久主线程就冻多久，
  所以原生先回 `{"ok":true,"pending":true}`，真正的结果用 `evaluateJavaScript` 推回
  `window.__iosBridgeResult(ok, msg)`（见 `ios-bridge.js`）。`history.js` 看到 `silent` 就不再重复报成功；
- 原生主动推的事件（`__btEvent` / `__btDisconnected`）不用走这条路，Swift 侧直接
  `evaluateJavaScript` 调用，和安卓的 `webView.evaluateJavascript` 一模一样；
- 桥对象只在 `window.__IOS_APP__` 为真时才挂上去（原生在 `documentStart` 注入），
  这样直接拿 Safari 打开 `www/index.html` 调试时，`history.js` 里「浏览器退回 `<a download>`」那条兜底还在。
- **桥带口令**（iOS-B14）：服务启动时生成 32 位随机串，`documentStart` 注入 `window.__MJ_TOKEN__`，
  每个 `/__native/` 请求都要带 `X-MJ-Token`；服务端另外校验「只接受 POST」与「Origin 为空或等于 baseURL」。
  同一台 iPhone 上的其它 App、Safari 里的网页拿不到口令，就没法再驱动写相册、弹分享面板这些动作。
  `/api/log/export` 也会碰原生，同样要口令 —— `ios-bridge.js` 包了一层同源 `fetch` 自动补头，
  所以设置页那条 `api('/api/log/export')` 一行没改。

---

## 四、已经做了什么 / 还差什么

**已实现（不依赖牌局引擎）**

| 桥方法 | iOS 实现 |
| --- | --- |
| `getLocalIp` | `getifaddrs` 取 en0 私网 IPv4 |
| `getDeviceToken` | UserDefaults 持久化，算法与安卓一致（IP 十六进制 + 36 进制时间戳 + 随机） |
| `scanLan` | UDP 8890 收 `MAJIA:ip:httpPort:wsPort:roomId:ts`，字段与安卓一一对应；同步等待上限压到 2.5 秒 |
| `saveImage` | `PHPhotoLibrary` 只申请 addOnly 权限，写进「相册/青岛麻将」；**异步**：先回 pending，结果走 `__iosBridgeResult` |
| `shareImage` | 临时文件 + `UIActivityViewController` |
| `exportDiagnostics` | 设置页「导出运行日志」：设备信息 + 最近 500 条日志写成 txt，落 `Documents/诊断包` 再弹分享面板（`/api/log/export` 直接挂到这里） |
| `openWebViewUpdate` | iOS 没有独立 WebView 可更新，跳 App 设置页 |
| `stopLan` / `stopLanQuiet` / `btStopAll` 等收尾方法 | 回 `{"ok":true}`，iOS 不允许自杀进程 |

**还差（需要 Java 那套引擎移植到 Swift）**

`startSoloPush`、`startLan`、`btHostStart`、`btConnect`、`btInfo`、`btBind` 现在统一返回
`{"ok":false,"msg":"iOS 版牌局引擎尚未接入"}`，前端会照常弹提示，不会白屏也不会报错。

缺的是 `android/app/src/main/java/com/majiang/app/` 下这几块：

| 安卓 | 体量 | 说明 |
| --- | --- | --- |
| `majiang/engine/**` | ~20 个类 | 发牌、出牌、吃碰杠、胡牌判定、结算、AI 三档 |
| `majiang/rule/**` | ~10 个类 | 番型表、手牌分析、牌墙 |
| `majiang/room/Room.java` | 9 万字符 | 房间状态机、座位、托管、聊天、账本 |
| `server/ApiRouter.java` | 12 万字符 | 全部 HTTP 接口 |
| `server/LocalServer.java` + `WsServer.java` | — | 静态资源之外还要托管 `/api/**` 和 WebSocket 推送 |

例外：`/api/rules` 与 `/api/changelog` 这两条**已经通了** —— 设置里的「规则」「日志」只是读两份 markdown，
`LocalHTTPServer` 直接把 `www/RULES.md`、`www/CHANGELOG.md` 当纯文本吐出去，不依赖引擎。
其余 `/api/**` 统一回 `{"success":false,"message":"iOS 版牌局服务尚未接入…"}`，接口搬过来在这两行下面接着挂。

这部分不是「适配」，是一次完整的后端重写，量级和安卓主体相当。要做的话建议分四步：
先 `rule`（纯算法，可对着现有 147 条单测逐条迁移）→ `engine`（含 AI）→ `room` → `server`。
`LocalHTTPServer` 里已经留好了 `/api/**` 的拦截点，接口搬过来直接挂上去就行。

---

## 五、iPhone 上的适配细节

- **横屏固定**：安卓是 `screenOrientation="sensorLandscape"`，iOS 在 Info.plist 里只放 Landscape Left/Right，
  `WebViewController.supportedInterfaceOrientations` 再锁一道。
- **整页缩放**：照搬安卓 `applyPageScale()` 的思路 —— 牌桌需要 580px 高，按 `屏幕高 * 100 / 580` 算百分比，
  用 `WKWebView.pageZoom` 设。iOS 这边（`OO-i08`）不再用一条公式到底，而是**按横屏安全区高度分档**
  （SE 320pt → 56%、SE3/mini 375 → 64%、标准 6.1 寸 390~402 → 67~69%、Plus 414~428 → 71%、Max 430~440 → 74%，
  表外退回公式夹 76~100）：同一台机器上安全区差几个点也不会今天 64% 明天 65%。
  不用 CSS `zoom`：它会让命中测试和实际绘制错位，表现就是「按钮是暗的，点了没反应」。
  > 万一某台机器上出现「牌桌只占左边一块、右边留白」，说明这一版 pageZoom 没把布局视口一起放大；
  > 改成在 `index.html` 的 viewport 里直接写 `initial-scale` 即可（安卓不能这么写，iOS 没这个坑）。
- **安全区**：WebView 的 frame 收在 `safeAreaLayoutGuide` 里，刘海和 Home 条都不会压牌桌，
  露出来的空白是启动底色 `#12161C`；`ios.css` 另外把 `env(safe-area-inset-*)` 暴露成变量备用。
- **状态栏**：隐藏（横屏牌面本来就紧），`preferredStatusBarStyle` 仍是 light。
- **媒体自动播放**：`mediaTypesRequiringUserActionForPlayback = []`，对应安卓
  `setMediaPlaybackRequiresUserGesture(false)`，开局语音不用先点屏幕。
- **音频会话**（`AppDelegate.swift` 里的 `AudioSessionManager`）：`AVAudioSession` 用
  `.playback` + `.mixWithOthers` —— 和安卓一致，**静音键拨到静音也出声**；同时不打断用户后台的音乐/播客。
  想改成「尊重静音键」（拨到静音就全场无声），把 `setCategory` 那行的 `.playback` 换成 `.ambient`，只改一处。
  另外接管了 `interruptionNotification`：来电/闹钟打断后系统只把会话置为 inactive，
  不重新 `setActive` 的话整局都不会再有声；打断结束时会重新激活并让页面走一次 `appPause/appResume`。
  切后台 `setActive(false, .notifyOthersOnDeactivation)`，把音频让回给用户自己的播放器。
- **ATS**：页面走 `http://127.0.0.1`，联机走 `http://192.168.x.x`，Info.plist 里开了
  `NSAllowsArbitraryLoads` + `NSAllowsLocalNetworking`，App 不访问任何公网 http。
- **本地网络权限**：第一次扫房间会弹「允许查找本地网络设备」，拒绝后扫不到房间（返回空数组）。
- **头像选择**：`<input type="file">` 由 WKWebView 原生接管，相册/拍照的权限文案已写进 Info.plist。
- **前后台**：`sceneWillResignActive` -> `appPause()`，`sceneDidBecomeActive` -> `appResume()`，
  与安卓 `onPause/onResume` 对齐（停轮询、停语音、BGM 只暂停）。
- **输入框字号**：iOS 对 `font-size < 16px` 的输入框，聚焦时会自动把整页放大（约 1.3 倍），
  牌桌是固定布局，放大之后回不去、松键盘也不复位。`ios.css` 第 6 节把 `text/number/search/password/textarea/select`
  统一按 16px 兜住（有 `!important`，并且优先级压过 `v2.css` 里 `html html .mode-form input` 那批）。
  代价是昵称、房号这类框比原设计大 1~2px。
- **禁双指缩放**：`scrollView.minimumZoomScale = maximumZoomScale = 1.0` + 关掉 pinch 手势，
  对应安卓 `setSupportZoom(false)`；否则玩家两指一捏，牌桌就再也回不到原位。
- **静态服务只绑回环**：`LocalHTTPServer` 用 `params.requiredLocalEndpoint = 127.0.0.1`，
  和安卓一致 —— 同一 Wi-Fi 下的其它设备访问不到这台机器的静态资源。
- **只发 iPhone**：`TARGETED_DEVICE_FAMILY = "1"`（`iOS-B13`）。此前声明了 iPad 支持但页面走的是 iPhone 的
  缩放档位与桌面 UA，在 iPad 上会被放大到 100% 铺满整屏。要发 iPad 时把这一处改回 `"1,2"`，
  同时补 iPad 的缩放档位与 UA 分支。
- **全屏**：`UIRequiresFullScreen = true`，避免分屏把牌桌压到半屏宽。
- **图标**：`Assets.xcassets/AppIcon` 是 1024 单尺寸（Xcode 14+ 的 universal 格式），
  图由安卓 `mipmap-xxxhdpi/ic_launcher.png` 放大而来，四角能看到一点原图圆角之外的底色 ——
  有正式设计稿时直接替换 `AppIcon-1024.png` 即可，不用改工程。

---

## 六、付费版：没有充值、没有广告

iOS 是 App Store **一次性买断**，不是免费下载 + 内购，所以这一份前端把付费/广告链路整段拿掉了：

| 原来是什么 | 现在 |
| --- | --- |
| `js/core/wallet.js`（455 行：1 元 = 20 分、微信/支付宝下单、订单轮询到账、送额档位、移机码） | **整份删除**，换成 `js/core/paid-wallet.js`：只保留「我是谁」「当前分数」「把分数画到首页」，约 130 行，零请求 |
| 充值弹窗 `#walletModal`（金额档、渠道选择、流水、换手机） | 从 `js/views/modals.js` 整块删除 |
| 首页右上「支付」按钮 `#btnOpenWallet` | 从 `js/views/home.js` 删除；分数角标保留 |
| 看广告借分：`#adMask` 30 秒占位页 + `/adStart` 发票 + `btnAdClose` 换分 | `js/screens/home.js` 里整段（约 140 行）删除，`js/views/result.js` 的广告层一并删掉 |
| 借分入口：结算页 `#btnLoan`、等待房间 `#lobbyLoanRow`、开局失败自动弹广告 | 全部删除；开局/继续不再因分数被拦 |
| `js/core/free-mode.js`（小程序 `?free=1` 的免费版开关） | 删除，iOS 不再有「免费版」这个概念 |

**分数规则（买断制的分数只是娱乐记录）**：存本机 `localStorage`（键沿用 `qingdao.mahjong.balance`），
低于 20 分就静默补回 500，不弹提示、不打断开局。牌局引擎移植进来后，
把 `paid-wallet.js` 里的 `refreshWallet()` 改走 `/api/wallet`、补分挪到服务端即可，其余调用点不用动。

还留着但已无意义的：身份分档位仍在（服务端字段，iOS 侧恒为 0），`profileVip` 在 VIP 为 0 时已隐藏，
不再显示空标签；`css` 里 `.wl-*`、`.ad-*`、`.pf-loan`、`.loan-row` 这些样式已经没人用，
属于死样式，不影响运行和审核。

---

## 七、媒体格式：只有 Ogg 是真不兼容

先给结论，免得白折腾：

| 格式 | iOS 能不能播 | 这一版怎么处理 |
| --- | --- | --- |
| `.ogg`（Ogg Vorbis） | **不能**，WKWebView 没有解码器 | 423 条语音全部转成 `.m4a`（AAC 单声道），源文件删掉 |
| `.mp3` | 能 | 仍然统一转成 `.m4a`：一套 AAC 走到底，免得以后混进别的容器又出怪声 |
| `.mp4` | 能 | 19 个特效视频**原样保留**，见下面的实测数据 |

实测（ffprobe）：19 个 mp4 全是 `h264 / High profile / level ≤ 3.1 / yuv420p / 无音轨 / moov 已前置`，
iOS 15 能跑的设备（A9 起）全部原生支持，**不需要重编码** —— 重编码只会白掉画质，
而这类番型特效对画质很敏感。真遇到 HEVC / VP9 / AV1 的视频，脚本会自动转成 H.264 Baseline。

转换脚本（本机没 ffmpeg 会直接提示，不动任何文件）：

```powershell
pwsh -File apple/tools/convert-media.ps1            # 转 + 改引用 + 删源
pwsh -File apple/tools/convert-media.ps1 -WhatIfOnly   # 只列清单
```

它做四件事：

1. `www/voices/**/*.ogg` → 同名 `.m4a`（AAC 单声道 64k，保留原采样率 22.05k/32k；总 4.6MB → 4.0MB）；
2. `www/audio/*.mp3` → 同名 `.m4a`（AAC 128k 立体声 44.1k，`bgm` 33 秒、`hu` 8 秒，时长一帧不差）；
3. `www/**/*.mp4` 用 ffprobe 逐个验，不符合 iOS 白名单的才重编码；
4. 把四个 js 里的文件名改过来：`voice-pack.js`、`deal-voice.js` 的 `.ogg` → `.m4a`，
   `audio.js` 的 `audio/bgm.mp3`、`win-fx.js` 的 `audio/hu.mp3` → `.m4a`。

改完的现状：`www` 里 **0 个 `.ogg`、0 个 `.mp3`，425 个 `.m4a`（423 语音 + bgm + hu）+ 19 个 `.mp4`**。
索引里点名的 117 个文件名在 p1/p2/p3 三套嗓子里全部对得上，语法 41 个 js 全过 `node --check`。

> `sync-www.ps1` 已经配套：搬安卓资源时不搬 `.ogg/.mp3`，搬完自动把索引里的扩展名改回 `.m4a`；
> 安卓新增了语音而这边还没转，脚本最后会点名列出缺哪几条；
> 加 `-RequireCleanMedia` 时，`www` 里只要还留着 `.ogg/.mp3` 就直接报错退出（CI 与出包流程用这个）。
> 别手工从 `android/assets` 复制这几个 js 过来 —— 复制会把 `.m4a` 改回 `.ogg`，走脚本就不会。

---

## 八、日常维护

- 改了安卓的 `css/js/images`：跑 `pwsh -File apple/tools/sync-www.ps1`（会跳过 iOS 已分叉的那批文件，
  清单在脚本开头，`js/core/history.js` 也在里面 —— 它被改成认 `silent` 了）。
  `RULES.md` / `CHANGELOG.md` 也在同步范围内 —— 它们由 `/api/rules`、`/api/changelog` 直接读出来显示。
  `.ogg / .mp3` 不搬，搬完自动把索引扩展名改回 `.m4a`。
- 同步脚本每次跑完会报两段差异（`OO-i11`）：`安卓有、iOS 还缺`（没搬过来的）与
  `iOS 有、安卓当前源里没有`（安卓删过 / iOS 领先，需人工确认）。这两段清零才算两边齐。
- 这活儿不用再靠人记（`OO-i12`）：`pwsh -File apple/tools/check-www-sync.ps1` 专门查这三类问题
  （缺文件 / 内容落后 / iOS 多出垃圾），CI 在 `xcodebuild` 之前就会跑它，有问题直接红并点名。
  跳过清单是从 `sync-www.ps1` 的 `$skip` 解析的，只维护一处；换行风格差异不算改动；
  本地 git 还没跟踪的文件不参与比对，免得安卓半成品把 iOS 照红。
- `?v=2026xxxxzNNN` 缓存串**不用再手改**（`OO-i06`）：脚本按 `main.js` 的 `APP_VERSION` + 当天日期
  自动重打 `index.html` 里所有 `?v=`，发版换版本号就自动换串。
- 安卓新增了语音/音效：跑 `pwsh -File apple/tools/convert-media.ps1`（不跑的话新语音在 iPhone 上无声，
  `sync-www.ps1` 结尾会提醒；打包前再用 `-RequireCleanMedia` 卡一道）。
- 改了 `js/screens/home.js`：调试面板那 8 行 iOS 分支要**手工**补回去（脚本不会覆盖它）。
  忘了补也只是连点版本号弹出的面板显示难看，不影响功能。
- 安卓发版后：`MARKETING_VERSION`（pbxproj 两处）与 `www` 一起跟上去。
- 两份 `www` 是独立副本（爸爸选的方案），不存在构建期合并，别指望自动同步。

---

## 九、问题清单整改（2026-12-09）

对应测试工程师那份 `麻将App_iPhone版_问题清单_20261209.xlsx`，按 **Bug → 优化 → 建议** 的顺序处理。
下表是代码侧的实际状态，Excel 的 J/K 两列按这份填。

### Bug（18 条：原报 13 + 回归新报 4 + 本轮自查发现 1）

| 编号 | 级别 | 问题 | 状态 | 落点 |
| --- | --- | --- | --- | --- |
| iOS-B01 | P0 | 牌局引擎没接入，单机/开房都开不了 | **未做** | 属完整后端重写（rule → engine → room → server），见第四节 |
| iOS-B02 | P0 | Ogg 全哑，牌桌没声音 | **已解决** | 423 条 `.ogg` → `.m4a`，`www` 里 0 ogg / 0 mp3，见第七节 |
| iOS-B03 | P1 | 15 秒没动就整座托管并扣 2 分 | **已解决** | `www/js/table/table.js` 跟着安卓 2.0.171 的 `onClaimIdle`，只 PASS 这一手 |
| iOS-B04 | P2 | `www` 落后安卓三个版本 | **已解决** | 从 git HEAD（2.0.173 的 assets）同步 179 个文件，滞后 js 已归零 |
| iOS-B05 | P1 | `DEVELOPMENT_TEAM` 为空，Mac 上签名过不去 | **暂不填（无开发者账号）** | 爸爸确认暂无 Apple 开发者账号：先按 CI 出未签名 ipa 装真机；有账号后填 pbxproj 两处（第 306、330 行）即可 |
| iOS-B06 | P1 | WebContent 进程被回收后整屏空白 | **已解决** | `WebViewController.webViewWebContentProcessDidTerminate` 重载首页 |
| iOS-B07 | P2 | Release 包仍开 `isInspectable` | **已解决** | 用 `#if DEBUG` 包住，只在调试包里开 |
| iOS-B08 | P2 | 存战绩图卡页面最长 25 秒 | **已解决** | 原生回 `pending`，写相册完再 `__iosBridgeResult` 推回；页面不冻 |
| iOS-B09 | P3 | `bt.js` 调未定义的 `hideRoom()` | **已解决** | 改成 `leaveToHome('蓝牙重连失败，请回首页重新连接', true)` |
| iOS-B10 | P3 | 工程 / `main.js` / 安卓三处版本号不一致 | **已解决** | `MARKETING_VERSION`（pbxproj 两处）、`main.js`、缓存串三处自洽，现统一到 2.0.179 |
| iOS-B11 | P3 | `index.html` 9 行注释 + 两份 css 注释乱码 | **已解决** | 9 行按原意重写、`dice.css:269`/`wall.css:374` 修好；同步脚本会自动回填这两行 |
| iOS-B12 | P2 | `scanLan` 卡界面 4~10 秒 | **已解决** | 改常驻监听：`LanMonitor`（`LanScanner.swift:123`）App 启动即收 UDP 8890，桥（`NativeBridge.swift:68`）读内存快照 —— 有数据 0 等待，冷启动最多补等 0.9 秒；前端一行没改 |
| iOS-B13 | P3 | 声明支持 iPad，却用 iPhone 的 UA 与缩放阈值 | **已解决** | `TARGETED_DEVICE_FAMILY = "1"`，首版只发 iPhone |
| iOS-B14 | P2 | 本机 HTTP 服务无来源校验，任何本机程序都能驱动原生桥 | **已解决** | 启动生成 32 位口令，`documentStart` 注入 `window.__MJ_TOKEN__`；`/__native/*` 校验 POST + Origin + `X-MJ-Token`，不符回 403；`ios-bridge.js` 另包一层同源 `fetch` 给 `/api/**` 补头 |
| iOS-B15 | P2 | 请求体超 2MB 被直接掐断，长图保存/分享失败且提示错位 | **已解决** | `maxBodyBytes` 提到 16MB；`content-length` 超限立刻回 413 + `{"error":"tooLarge","msg":"图片太大（N MB），请减少局数后再保存"}`；`startSaveImage`/`shareImage` 另设 12MB 前置判断 |
| iOS-B16 | P2 | 响应头宣告 keep-alive 15 秒，服务端没有空闲回收 | **已解决** | `ConnState` 加 `lastActive`/`busy`/`idleWork`，每次动作重挂 15 秒定时器，到点闲置即 `cancel`（发送中不插手） |
| iOS-B17 | P3 | `presentFile` 接受任意绝对路径 | **已解决** | 加 `isInsideDocuments()` 前缀校验（standardized 挡 `../`），越界回「只能分享诊断包目录里的文件」 |
| iOS-B18 | P2 | 前端副本第三次落后（4 个文件对得上旧提交） | **已解决** | 先补到 2.0.178（`css/v2.css`、`js/main.js`、`js/table/table.js`、`js/table/hand.js`，逐字节一致），安卓随即转 2.0.179，又跟到 2.0.179（含二维码）；一致性检查已挂进 CI（见 OO-i12） |
| 附：乱码文件名 | P2 | `www/images/skins` 下 44 个「UTF-8 当 GBK」的重复副本（3.8MB） | **已解决** | 与正确中文名文件逐字节相同、无任何代码引用，已删除；目录现与安卓 44 个完全一致 |

### 优化建议（12 条）

| 编号 | 建议 | 状态 | 落点 |
| --- | --- | --- | --- |
| OO-i01 | keep-alive + Last-Modified/ETag | **已做** | `LocalHTTPServer`：单连接最多复用 64 个请求、`Keep-Alive: timeout=15`、304 |
| OO-i02 | 后缀区间 Range 与 416 | **已做** | `parseRange` 支持 `0-499` / `500-` / `-500` 三种；非法区间回 416 + `Content-Range: bytes */总长` |
| OO-i03 | 静态文件别整份进内存 | **已做** | 只读文件属性，内容由 `sendStream` 按 256KB 从 `FileHandle` 分块发出 |
| OO-i04 | 端口 8888 固定，改 `.any` | **半做** | 8888 被占已自动退到系统端口；仍只绑回环（不能让同一 Wi-Fi 的设备读静态资源） |
| OO-i05 | 同步 XHR 桥改异步 | **部分做** | `saveImage` 异步回执；`scanLan` 本轮改常驻监听（0 / ≤0.9 秒），彻底「边扫边出」仍需改前端 |
| OO-i06 | `?v=` 缓存串手写 57 处 | **已做** | `sync-www.ps1` 按 `APP_VERSION` + 日期自动重打（现全包只有 `z178` 一个值，58 处） |
| OO-i07 | 语音转码做成打包前置自检 | **已做** | `sync-www.ps1 -RequireCleanMedia` + CI「媒体自检」步骤，有 ogg/mp3 直接红 |
| OO-i08 | pageZoom 按机型分档 | **已做** | `WebViewController.zoomPercent(for:)` 查档表，表外退回公式 |
| OO-i09 | 加载失败自动重试 | **已做** | 失败先 1.5 秒后自拉一次，仍失败才出错误页 |
| OO-i10 | 一键导出诊断包 | **已做** | `NativeBridge.exportDiagnostics`：版本/机型/屏幕/端口 + 最近 500 条日志，落 `Documents/诊断包` 并弹分享面板 |
| OO-i11 | 同步脚本加「iOS 落后」差异报告 | **已做** | 每次同步都报「安卓有、iOS 还缺」与「iOS 有、安卓当前源里没有」两段 |
| OO-i12 | 把差异报告挂进 CI / 提交前检查 | **已做** | `apple/tools/check-www-sync.ps1`：缺文件 / 落后 / 多余三类都红，跳过清单从 `sync-www.ps1` 解析；CI 排在 `xcodebuild` 之前 |

### 待拍板（7 条，见清单 `03-意见与待定`）

| 编号 | 事项 | 现状 |
| --- | --- | --- |
| S-i01 | iPhone 版做不做完整对局 | 未定。不做完整对局的话，首版就是「看界面 + 单机练习」，B01 可以不做 |
| S-i02 | 低于 20 分静默补 500 | 保留（`paid-wallet.js`），规则已写进第六节 |
| S-i03 | 蓝牙入口是否隐藏 | 已定：入口留着，点了明确提示「iOS 版暂不支持蓝牙联机，请走同一 Wi-Fi」 |
| S-i04 | iPad 发不发 | 已按建议先只发 iPhone（`family = "1"`） |
| S-i05 | 语音转码还是现场合成 | 已按建议先转码（425 个 m4a） |
| S-i06 | iOS 是否单独起 1.0.0 版本线 | 已定：继续跟安卓（现 2.0.179） |
| S-i07 | 分发方式（TestFlight / Ad Hoc / 企业签） | 已定：暂无开发者账号，先走 CI 出未签名 ipa + Sideloadly 自签装真机；有账号后再补 Team ID 与上架 |

---

## 十、牌局引擎：rule 层已移植，用 Java 基准对账

首版按「单机 + 局域网」做（S-i01 已定），引擎四块 `rule → engine → room → server` 全部走 Swift 原生移植，
不引 JS 引擎，也不动安卓那份 Java。落地顺序就按这个箭头来，`rule` 已经做完。

### 已经搬过来的（`Majiang/Rule/`，六份）

| 文件 | 内容 | 对应安卓 |
| --- | --- | --- |
| `Tile.swift` | 牌编码 0~35、`TileItem`、`MeldType`、`Meld`、`GameSettings`、`WinInfo`、`WinContext` | `Tile` / `TileItem` / `entity.MeldType` / `Meld` / `GameSettings` / `WinInfo` / `WinContext` |
| `FanScore.swift` | 30 个番型的名字与分值（`"清一色(10)"` 这种字符串就是前端认的格式） | `FanScore` |
| `Wall.swift` | 138 张牌墙、洗牌、骰子、开门、跳牌、翻混、尾部取牌，外加 `JavaRandom` | `Wall` |
| `HandShape.swift` | 面子拆解、向听、听牌、进张、吃牌组合 | `HandShape` |
| `HandAnalyzer.swift` | 胡牌判定与计分（含四混满贯叠加、258 将关卡、龙/凤/三元四喜） | `HandAnalyzer` |
| `NiuRules.swift` | 扭牌三种组合的挑牌（混牌可替代一张，不能整组凑） | `NiuRules` |

两处刻意做了「不像 Java 但必须这么做」的地方：

1. **随机数**用 `JavaRandom`（48 位 LCG + 拒绝采样 + `Collections.shuffle` 同序），不是 `SystemRandomNumberGenerator`。
   同一个种子，两边发出来的 138 张必须逐张一致，否则「按某个种子复现的 bug」在 iOS 上永远复现不了。
2. **计数数组**在 Java 里是「传引用、改完再还原」，Swift 改成 `inout [Int]`，递归顺序、剪枝条件一字未动；
   顺序一变，同分手牌选出来的拆法就会变，AI 的牌效率跟着漂。

### 怎么验：Java 当标准答案

Windows 上编不了 Swift，但本机有 JDK 8 + Lombok，于是做法是**让安卓那份 Java 先跑出答案**：

```
pwsh -File apple/tools/gen-rule-fixtures.ps1      # 需要 javac + 一个 lombok jar（Gradle 缓存里就有）
```

脚本把 `android/.../rule` 原样拷进临时目录（补一个只含 `WallSnap` 字段的占位 `RoomSnapshot`），
编译后跑 `Tests/java-baseline/src/probe/Main.java`，输出 `Tests/fixtures.json`：26 条，分三段

- `wall`：三个固定种子（12345 / 777 / 888）下的骰子、前 20 张、开门后翻混、跳牌留洞、尾部取牌；
- `cases`：18 手牌，覆盖屁胡 / 清一色 / 七对 / 豪华七对 / 十三幺 / 十三不靠 / 四混满贯 / 混将 / 混符 /
  大三元 / 青龙 / 凤 / 混一色 / 四暗刻 / 扣听+荒庄翻倍 / 258 将拦下 / 平度 8 拦下 / 接炮；
- `shapes`：5 组向听、听牌、进张。

CI 里多了一步 `swiftc` 编译 `Rule/*.swift` + `Tests/RuleCheck/main.swift`，直接对着这份 fixtures 逐项比对，
**在编译 App 之前就能红**。判据是 `win / types / base / multiplier / score / reason`，以及牌墙的每一张。

规则真要改（RULES.md 第 4 节），顺序是：改安卓 → 重跑 `gen-rule-fixtures.ps1` → 让 Swift 追平到全绿。
反过来先改 Swift 会失去基准，等于两边一起漂。

### engine / room / server：移植进度

`room`（`Room` 2286 行、`RoomSnapshot` 505、`GameView` 435、`ScoreArchive` 379）、
`server`（`ApiRouter`、`WsServer`）都还没搬。挂载点在 `NativeBridge` 六处 `engineMissing` 分支和
`LocalHTTPServer.route()` 的 `/api/**` 兜底处，接上去不用改前端。

引擎层（`Majiang/Engine/`）已开工，按「谁被谁依赖」自底向上搬：

| 安卓源（`com.majiang.app.majiang.engine`） | 行数 | Swift | 状态 |
| --- | --- | --- | --- |
| `Action` | 84 | `Engine/Action.swift` | ✅ 已搬 |
| `GameResult` | 72 | `Engine/GameResult.swift` | ✅ 已搬 |
| `ScoreBook` | 67 | `Engine/ScoreBook.swift` | ✅ 已搬 |
| `GamePlayer` | 245 | `Engine/GamePlayer.swift` | ✅ 已搬 |
| `ai/AiStrategy` | 40 | `Engine/AI/AiStrategy.swift` | ✅ 已搬 |
| `ai/AiTuning` | 214 | `Engine/AI/AiTuning.swift` | ✅ 已搬 |
| `ai/AiContext` | 205 | `Engine/AI/AiContext.swift` | ✅ 已搬 |
| `NiuFlow` | 523 | `Engine/NiuFlow.swift` | ✅ 已搬 |
| `DealFlow` | 281 | `Engine/DealFlow.swift` | ✅ 已搬 |
| `TurnFlow` | 262 | `Engine/TurnFlow.swift` | ✅ 已搬 |
| `ClaimFlow` | 256 | `Engine/ClaimFlow.swift` | ✅ 已搬 |
| `ResponseFlow` | 221 | `Engine/ResponseFlow.swift` | ✅ 已搬 |
| `SettleFlow` | 312 | `Engine/SettleFlow.swift` | ✅ 已搬 |
| `ScoreAudit` | 85 | `Engine/ScoreAudit.swift` | ✅ 已搬 |
| `AiFlow` | 465 | `Engine/AiFlow.swift` | ✅ 已搬 |
| `Game` | 1194 | `Engine/Game.swift` | ✅ 已搬 |
| `ai/AiHelper` | 623 | `Engine/AI/AiHelper.swift` | ✅ 已搬 |
| `ai/BaseAiStrategy` | 448 | `Engine/AI/BaseAiStrategy.swift` | ✅ 已搬 |
| `ai/LowAiStrategy` / `Mid` / `High` | 152 / 68 / 169 | `Engine/AI/LowAiStrategy.swift` / `MidAiStrategy.swift` / `HighAiStrategy.swift` | ✅ 已搬 |
| `Ai`（门面） | 81 | `Engine/AI/Ai.swift` | ✅ 已搬 |

两条移植口径（踩过就要记）：

- **状态对象一律 `final class`，不用 struct**。Java 里 `GamePlayer` / `Action` 是对象、会被就地改（摸牌、`setAuto`），
  Swift 用 struct 会改成副本、调用方拿不到变化。纯值对象（`GameResult`、`Meld`）才留 struct。
- **`Action.tileCode` 默认 0**。Java 里 `int` 默认 0，业务用 `getTileCode() > 0` 判「有没有带牌面编码」
  （`TurnFlow.java:170`），Swift 照抄默认值与判据，别顺手改成 `!= 0` 或 `Optional<Int>`。

⚠️ 这一批（含二维码）**还没有任何一次真实编译**：Windows 上没有 `swiftc` / `xcodebuild`，
`.github/workflows/ios-build.yml` 也没有可用的 GitHub 远端（仓库只有 Gitee 的 `origin`）。
爸爸已拍板：**先盲写、不等编译**（见「二、编译」末尾）。

---

## 十一、二维码（扫码进房，安卓 2.0.179 / iOS 同版）

安卓那版的做法是「房主出示二维码，朋友用**系统相机**扫开浏览器」，因为朋友的浏览器加载的
就是房主那台机器上的页面。iOS 不能照抄：iOS 的页面装在本机、地址是 `127.0.0.1`，
系统相机扫开只会在 Safari 里打开一个连不通的地址。所以两端各走一半：

| 角色 | 安卓 | iOS |
| --- | --- | --- |
| 房主出示码 | 大厅「扫码进房」按钮 → `qrMakeMatrix/qrDrawToCanvas` 画在本机 canvas 上 | 同一套（`js/core/qrcode.js` 是纯前端编码器，两端共用），码里是 `http://本机IP:端口/?room=房号` |
| 加入方读码 | 系统相机扫 → 浏览器打开房主页面 → `main.js` 按 `?room=` 自动入座 | 首页「扫二维码加入」→ 原生相机（`QRScanner.swift`）→ 解析出 ip/端口/房号 → 走 `joinByAddress` |

iOS 侧的三处接口约定：

- 桥方法 `scanQr`：立刻回 `{"ok":true,"pending":true,"id":N}`，真结果带同一个 id 从
  `window.__iosQrResult(N, "{...}")` 回来 —— 相机预览必须主线程跑，同步 XHR 死等会互相卡死
  （和存相册同一条道理，`ios-bridge.js` 里的 `qrWaiters/qrEarly` 就是防「结果比 Promise 先到」）。
- 权限：`Info.plist` 的 `NSCameraUsageDescription` 已写明「扫房主的扫码进房二维码 + 拍头像」共用。
- 取消：原生回 `{"ok":false,"msg":"已取消扫码"}`，前端只在真出错时弹红字。

**这一条已经能跑了（2026-12-09 更新）**：房主能开房（`startLan` 已接上 WS + UDP 广播），
`S.lanIp` 有值，码里带的就是 `http://房主 IP:8888/?room=房号`；加入方读码后跨源请求
已经放行（`/api/**` 回 `Access-Control-Allow-Origin` 并支持 `OPTIONS` 预检，见十二节）。

---

## 十二、引擎全链落地：房间层 / 服务层 / 广播（2026-12-09）

第十节的表只写到 `Engine/`。这一节补上「引擎搬进来之后怎么被 HTTP 和页面用起来」那一段，
以及买断版自己的分数口径。

### 1. 这轮新落地的文件

| 层 | 文件 | 对应安卓 | 干什么 |
| --- | --- | --- | --- |
| Room | `Room/LedgerKey.swift` | `wallet/LedgerKey.java` | 账本主键：`d:设备token` / `n:昵称` / `s:科目`，老的无前缀键读出即丢 |
| Room | `Room/SecureJsonFile.swift` | `security/SecureJsonFile.java` | 带 HMAC-SHA256 签名的存档，密钥在 Keychain；签名不对回滚 `.bak` 并置 `isTampered` |
| Room | `Room/ScoreArchive.swift` | `wallet/ScoreArchive.java` | 本机积分账本：`restore/put/flushSoon/flushNow/auditTwoBook`，500 条上限 |
| Room | `Room/Room.swift` | `majiang/room/Room.java`（2286 行） | 房间生命周期：入座/退座/掉线转电脑/托管/开局/进局/结算/换庄/聊天屏蔽 |
| Room | `Room/GameView.swift` | `majiang/room/GameView.java` | 房间+对局 → 前端 JSON（隐藏别家手牌，`options` 按 Java 插入顺序下发） |
| Room | `Room/PlayStats.swift` | —（买断版新增） | 局数 / 胡牌局数 / 胜率，存 `stats.json` |
| Server | `Server/GameService.swift` | `server/GameService.java` | 房间注册表：6 位房号、1 小时空闲回收、30 分钟打牌超时、账本自检 |
| Server | `Server/ViewDigest.swift` | `room/ViewDigest.java` | 状态帧摘要：`seq` 不变就只回 `{unchanged:true}`，省掉每 0.7 秒一整包 |
| Server | `Server/ApiRouter.swift` | `server/ApiRouter.java`（2900 行） | `/api/**` 全量路由：房间/打牌/聊天/钱包/本机存档/皮肤/皮肤套系/安全状态 |
| Server | `Server/WsServer.swift` | `server/WsServer.java` | WebSocket 广播（网络层用 `NWProtocolWebSocket`，不手搓帧） |
| Server | `Server/LanBroadcaster.swift` | `server/LanDiscovery.Broadcaster` | UDP 8890 每秒一条 `MAJIA:ip:httpPort:wsPort:roomId:ts` |
| Server | `Server/LanHost.swift` | `server/LocalServer.startLan/stopLan` | 房主开桌/收桌：起 WS + 广播，HTTP 不动 |
| 根 | `GameRuntime.swift` | `MajiangApp.onCreate` 里的 GameService | 单例：Documents 目录 → 账本 → 胜率 → 房间服务 → 路由 → WS 上行分发 |

`LocalHTTPServer` 的「牌局 API」兜底分支已改成转给 `ApiRouter`；`NativeBridge` 的
`startSoloPush` / `startLan` 不再是 `engineMissing`，分别回 `{ok,wsPort}` 与 `{ok,ip,port,wsPort}`。

### 2. 页面 → 原生这一条链现在是这样

```
WKWebView 页面
   │  fetch /api/**            （同源，打本机 127.0.0.1:8888）
   ▼
LocalHTTPServer.route → ApiRouter.handle → GameService/Room → Game 引擎
   │  写操作（start/ready/roll/action/…）成功后
   ▼
WsServer.broadcastRoomState(roomId)  →  连着的前端收到 room-state  →  立刻再拉一次 /state
```

- **单机**：`startSoloPush` 起 WS（端口 = HTTP 端口 + 1），页面连 `ws://127.0.0.1:{wsPort}`，
  收到广播就拉状态；WS 起不来就退回原来 700ms 轮询，不影响打牌。
- **联机**：房主 `startLan(roomId)` → WS 听 8889、UDP 每秒广播；加入者扫到广播后
  `apiBase` 指到房主 IP，HTTP 打房主的 `/api/**`，同样 WS 收 room-state。
- **跨源**：加入者的页面在 `127.0.0.1`，请求打房主 IP，属跨源。`/api/**` 现在回
  `Access-Control-Allow-Origin`（回显 Origin）+ `Allow-Methods/Allow-Headers`，并支持 `OPTIONS` 预检。
- **绑定地址**：`LocalHTTPServer` 不再只绑 `127.0.0.1`，改成听全部网卡（省掉安卓那种
  「切 lanBind 要重启服务」）。谁能动数据靠 `/api` 的 `token+ticket` 与 `/__native` 的
  `X-MJ-Token`，不靠"别人连不上"。
- **WS 协议**（与 `lan-ws.js` 一致）：上行 `{"action":"bind",roomId,token}` → 回 `{"ok":true}`
  并顺手 `room.markReconnected`；上行 `{"action":"ping"}` → 回 `{"type":"pong"}`；
  下行 `{"type":"room-state","roomId":..,"data":{}}`，`data` 留空，前端只当"该刷新了"。

### 3. 买断版分数口径（爸爸 2026-12-09 定）

- 没有充值、没有广告、没有借分：`/api/pay/**`、`/api/link/**`、`/api/wallet/recharge|rename|migrate`
  一律回「已购买完整版，无需再付费」。
- 分由本机账本管（键是设备 token），**一局结算见底（总分 ≤ 0）自动补回 20**（`refillTo` 一起下发）。
- **同时记胜率**：每局 `hands +1`、胡了 `wins +1`，`winRate = wins/hands`（0~100 整数），
  存在 `stats.json`，`/api/wallet` 与 `/api/local/profile` 都会带 `hands/wins/winRate`。
- 前端 `js/core/paid-wallet.js` 已改成走 `/api/wallet`：页面只缓存一份先画，接口回来覆盖，
  **不再自己补分**（原来"低于 20 补到 500"那套已删掉）。

### 4. 还没做的（写清楚，别当成已经做完）

- **`RoomSnapshot` 接盘**（安卓 505 行）：房主被杀后由新 owner 承接房间。iOS 单机没有这个场景，
  联机也还没接 `/api/local/becomeOwner` —— 现阶段房主退出就是散桌。
- **WS 只推"写操作"**：引擎自己走的定时步骤（AI 出牌、掷骰、荒庄结算）不会主动推，
  加入者靠 700ms 轮询跟上。要更实时，可以在 `GameService` 里按 `stateSeq` 做一次巡检推送。
- **壳层一次都没编译过**：Windows 上没有 `swiftc` / `xcodebuild`。规则 / 引擎 / 房间 / 接口四层
  已经用 WSL 里的官方 Linux 版 Swift 真编过（见第十三节），但 `UIKit` / `WebKit` / `Network` 那几个文件
  （`AppDelegate`、`WebViewController`、`NativeBridge`、`QRScanner`、`LocalHTTPServer`、`WsServer`、
  `LanBroadcaster`、`SecureJsonFile`、`LanScanner`）只能在 macOS 上编。
  `WsServer` 依赖 `NWProtocolWebSocket` 的服务端握手，这一条只能在真机/CI 上验。

## 十三、第一次真编译：用 Linux 版 Swift 编了四层，修掉 8 处错

2026-12-09。之前整个目录"一次都没编译过"，全是盲写。这天在 WSL 里装了官方 Linux 版 Swift
（6.2.3），把不依赖 UIKit 的部分真编了一遍，也第一次拿到了机器给的答案。

### 1. 工具链与跑法

```powershell
wsl -d Ubuntu-22.04 -u root -e bash -lc "cd /mnt/d/project/majiang-app && SWIFTC=/opt/swift/usr/bin/swiftc bash apple/tools/typecheck-domain.sh all"
```

三段：规则层**编译并跑 `Tests/fixtures.json` 对账** / 引擎层（24 个文件）类型检查 /
房间层 + 接口层类型检查（苹果独有框架用 `tools/swift-check/shims.swift` 顶掉）。
细节和 shim 清单见 `tools/swift-check/README.md`。

### 2. 修掉的 8 处（都是真错，不是风格问题）

| 位置 | 错误 | 改法 |
| --- | --- | --- |
| `Rule/Wall.swift` | 指定构造器里 `self.init()` 不允许 | 改 `convenience init()` |
| `Engine/Game.swift`、`AiFlow`、`DealFlow`、`TurnFlow`（共 34 处） | `objc_sync_enter/exit` 是非 Darwin 符号 | 统一换 `NSRecursiveLock`（`SharedLock`）。改成递归锁是因为 Java 那边 `synchronized` 可重入，普通锁一嵌套就死锁 |
| `Engine/Game.swift` | `settings` 是 `let`，但 `SettleFlow` 要写 `settings.hunCode = -1` | 改 `var` |
| `Engine/SettleFlow` | `let relaxed = settings.copy()` 后还要改字段 | 改 `var` |
| `Engine/GameResult.swift` | `GameResult` / `Winner` 写成 `struct`，Java 里是对象、要就地改 | 改 `final class` |
| `Engine/TurnFlow.swift:112` | `.milliseconds(gap)` 传了非 `Int` | `.milliseconds(Int(gap))` |
| `Engine/AI/AiContext.swift:64` | 对非可选 `settings` 用了可选链 | 去掉 `?` |
| `Room/Room.swift`、`Room/GameView.swift` | `p.ledgerKey` 是 `String?` 却直接当键用；`maskChat` 返回可选 | `guard let key` / 局部 `key`；`maskChat(msg) ?? msg` |
| `Server/ApiRouter.swift` | 两处把已拼好的 JSON 文本传给只收 `Data` 的 `saveLocalJson` | 补一个 `String` 重载 |

### 3. 结果

```
== 规则层：编译 + 基准对账 ==
规则对账通过：123 项全部一致
== 引擎层：类型检查 ==
== 房间层 / 接口层：类型检查（含替身） ==
全部通过
```

123 项是照 Java 版逐条对账的算例（`Tests/fixtures.json`），这一轮**第一次在 Swift 侧跑通**，
说明搬过来的规则和原版算出来的账一致。

### 4. 顺带加的 CI

`.github/workflows/ios-domain-check.yml`：在 `swift:6.2` 镜像里跑同一份脚本。
它不产 ipa（要出包还是得 `macos-14`），但能在推完几分钟内告诉"这一段类型对不对"，
不用等 macOS 机时，也不用真买 Mac。

### 5. 仍然没验证的

- 壳层 10 个文件（`AppDelegate`、`SceneDelegate`、`WebViewController`、`NativeBridge`、`QRScanner`、
  `LocalHTTPServer`、`WsServer`、`LanBroadcaster`、`SecureJsonFile`、`LanScanner`）的**类型**没验过：
  依赖 `UIKit` / `WebKit` / `Network` / `CryptoKit` / `Security`，只有 macOS 能编。
  只做了一步 `swiftc -parse`（纯语法，不过模块），这 10 个文件没报语法错。
- 类型对 ≠ 跑得对：`WKWebView` 的脚本消息时序、Keychain 首启、相机权限、`NWProtocolWebSocket`
  的服务端握手，仍然只能真机验。
- `LanScanner` 里 `sa_len` / `sin_len` 是达尔文专有字段，Linux 编不过去，所以它也在 shim 名单里；
  真机上这段才是生效的那份。

## 十四、真机安装路线：免费 Apple ID + Sideloadly（7 天重签）

2026-12-09 定：**不办 99 美元账号**，先免费账号把功能在真机上验一轮。
完整步骤、报错对照表、免费账号的次数限制都写在 `tools/sideload/README.md`，这里只记工程这边必须配合的几件事。

### 1. 为什么这次改了 Bundle ID

`com.majiang.app` → **`com.cj5586.majiang`**（`project.pbxproj` 的 Debug / Release 两处都改了）。

免费 Apple ID 每 7 天只能注册 **10 个 App ID**，而且 `com.majiang.app` 这种大众名很可能已经被别的开发者占了。
撞上就是一句 "An App ID with Identifier ... is not available"，签名直接过不去。
改成一个带了自己标识的、唯一的名字，一次定死不来回改——**重签时 Bundle ID 一变，
玩家手机里等于多装了一个新 App，之前的积分账本和胜率都看不见了**。

### 2. 工程里不能有任何 entitlements

免费签名只能带最基础的能力。App Groups、Push、iCloud、Associated Domains 一律不行。
本工程**一个 `.entitlements` 都没写**（`SecureJsonFile` 用默认 Keychain access group，不需要声明），
这是刻意的，别为了"顺手加个 App Group 共享数据"把它加回来。

### 3. CI 出的包是「未签名」的，这是对的

`ios-build.yml` 用 `CODE_SIGNING_ALLOWED=NO` 编，再把 `.app` 塞进 `Payload/` 打 zip 成 ipa。
打包时额外做了两件事：

- 剥掉 `_CodeSignature` 和 `embedded.mobileprovision`：留着旧签名残留，Sideloadly 重签会偶发
  `invalid signature`；
- 附一份 `版本清单.txt`（Bundle ID / 版本 / 最低系统 / 大小 / SHA256 / 提交号），
  和一份 `README.md`（就是上面那份安装说明），一起打进 artifact。

### 4. 版本清单里为什么专门列 Bundle ID

Sideloadly 报错时第一件事就是核对它。重签、换机、换 Apple ID 之后 Bundle ID 必须还是
`com.cj5586.majiang`，否则装上去是个空 App。

### 5. 7 天的代价与归宿

- 自测够用：首次插线签一次、第 8 天再签一次，`Documents` 和 Keychain 都保留。
- 要给测试同事、要发 TestFlight、要上架卖（买断版真正的商业模型），**必须 99 美元账号**。
  到那一步再回头改 `ios-build.yml`：加证书 + 描述文件 secrets，`xcodebuild archive` + `-exportArchive`，
  或者走 `xcodebuild -exportMethod app-store`。

## 十五、CI 真的跑通了：第一次在 macOS 上编出可安装的 ipa

2026-12-09。前面十三节是"用 Linux 版 Swift 编了四层"，这一节是**壳层也被真编译器验过**——
GitHub 的 `macos-15` 机子上第一次 `xcodebuild` 成功，产出了 18.5 MB 的未签名 ipa。

### 1. 通道是怎么打通的

- 私有仓库 `https://github.com/cj5586/majiang-app`（分支 `app`），`gh auth login` 网页授权（device code）。
- 第一次取消了：`runs-on: macos-14` 报 **"The configuration 'macos-14-arm64-us-xl' is not supported"**，
  免费账号拿不到那个 arm64 XL 机型。换成 **`macos-15`** 就正常排队了。
- 本机 `github.com` 主站经常整段不通，`git push` 时断时续，所以推送改走 `api.github.com`
  的 Git Data API（见 `tools/github/README.md`），工作流触发、读日志、下产物也全走 API。

### 2. 第一次编译抓到的三批真错

| 批次 | 错误 | 改法 |
| --- | --- | --- |
| pbxproj | 13 个文件（`Room/*`、`Server/*`、`GameRuntime.swift`）被挂在了 **Engine 分组**下，路径解析成 `Majiang/Engine/Room/…`，Xcode 直接报 *Build input files cannot be found* | 把 Room / Server / GameRuntime 三个 child 从 Engine 分组挪到 Majiang 分组 |
| `WebViewController.swift:239` | `compactNeedHeight` 是 `private let` 实例属性，却在 `static func zoomPercent` 里用 | 改 `private static let`，调用点写 `Self.compactNeedHeight` |
| `Server/LanBroadcaster.swift:130` | `sendto` 最后一个参数在 Darwin 上是 `socklen_t`（UInt32），传的是 `Int32` | `let size = socklen_t(MemoryLayout<sockaddr_in>.size)` |

Linux 那套类型检查（十三节）抓不到这三条：第一条是**工程文件**问题，后两条落在用
`Darwin` / `UIKit` 的文件里，Linux 上没有这些模块。这就是"必须有台 macos 机"的地方。

### 3. 流水线现在的样子

所有步骤绿：`Set up job → 取代码 → 构建机环境 → 前端副本一致性 → 媒体自检 → 前端语法检查 →
规则层对账 → 编译（不签名） → 打成 ipa → 留编译日志 → 上传 ipa`。

产物 artifact 里三样东西：`Majiang-unsigned.ipa`、`版本清单.txt`、`README.md`（Sideloadly 安装说明）。
本轮产物核对过：

```
CFBundleIdentifier      = com.cj5586.majiang
CFBundleShortVersionString = 2.0.182   CFBundleVersion = 1
CFBundleDisplayName     = 青岛麻将        MinimumOSVersion = 15.0
Mach-O magic            = cffaedfe（arm64）
www 资源 639 个    无 _CodeSignature    无 embedded.mobileprovision
```

### 4. 顺手补提交的安卓侧改动

工作流第 4 步是"前端副本一致性"。上一轮我把安卓侧的 4 个共享文件同步进了 `apple/www`，
但**只提交了 iOS 那边**，CI 上两边内容自然对不上（红）。已补提交
`android/…/js/main.js`、`js/core/net.js`、`js/core/qrcode.js`、`css/v2.css`，
四个文件与 `apple/www` 逐字节一致。

### 5. 还没验的

- **真机**：ipa 没签名，要 Sideloadly 现签（免费 Apple ID，7 天）。上机后 `WKWebView` 的脚本消息
  时序、Keychain 首启、相机授权、本地网络权限、`NWProtocolWebSocket` 握手才第一次真正跑起来。
- **App Store 那条**：买断上架要 99 美元账号 + 证书/描述文件进 secrets，`archive` + `-exportArchive`。
  届时把 `ios-build.yml` 换成带签名的版本即可，未签名那套留着做冒烟测试。
- `push-via-api.js` 建出来的 commit 与本地 HEAD 的 SHA 不同（committer / 时间由 GitHub 生成），
  tree 内容一致。别用 SHA 去对账，用内容。

## 十六、没有真机也能回归：模拟器冒烟流水线（2026-12-09）

`.github/workflows/ios-sim-smoke.yml` 在 GitHub 的 macOS runner 上编模拟器版 →
`simctl` 装进 iPhone 模拟器 → 启动 → 3/7/13/20 秒截四张图 → 连日志一起传 artifact。
`gh workflow run ios-sim-smoke.yml --repo cj5586/majiang-app --ref app` 即可复跑，
产物 `gh api repos/cj5586/majiang-app/actions/artifacts/<id>/zip` 下载。

截图是竖屏帧缓冲（App 横屏），本地用 `RotateFlip(Rotate270FlipNone)` 转正。

这一轮它抓出的 4 个问题：买断版残留「再充 100 元升 VIP1」；设置页上下被切（`vh` 与
`fixed;inset:0` 容器在 `pageZoom` 下不一致，改为按容器百分比，落在 `css/ios.css` 第 9 节）；
`pageZoom` 方向写反（写 0.69 实际放大 1.45 倍，改成 `100/percent`）；`index.html` 注释开合被删、
顶部漏出正文。壳层另留了 `#if DEBUG` 的尺寸探针（`Log.info("DIAG", ...)`），Release 里没有。

碰不到的仍是真机那些：相机/相册与本地网络授权、`NWProtocolWebSocket` 真握手、Keychain 首启、
Sideloadly 签名与 7 天重签。想直接在模拟器里看大厅/牌桌，得往容器里预置
`local-profile.json`（带昵称）绕开首启设置页。

## 十七、模拟器回归第 5~7 轮：把「看着不对」的都摁回去（2026-12-11）

公开库之后 macOS runner 能用了（私有库那条 1 秒就失败，报的是付款/额度）。流水线加了
两件保命的东西，都写在第 16 节那个 yml 里：

1. **空帧自动重拍**。模拟器偶尔会截到一整张全透明的帧（PNG 只有 55KB），
   之前被当成「首页白屏」查了半天。现在小于 300KB 就等两秒重拍，最多三次。
2. **单枪 20 秒超时**。`simctl io screenshot` 偶发卡死不返回，用
   `perl -e 'alarm shift; exec @ARGV' 20 xcrun …` 包一层，掐掉重来，别把整步拖死。

`css/ios.css` 从 13 节扩到 22 节，新增的都是 381pt 高的横屏上「看得见」的毛病：

| 节 | 修的什么 | 证据 |
| --- | --- | --- |
| 14 | 配色/桌面/牌面的卡片缩略图被压成 2px 竖线，六个主题看着一模一样 | 截图里只剩空框，兜底规则钉死 `flex-direction: column` + `width: 100%` |
| 15 | 座位卡上「叉出去」和「20 分」叠字，那个「分」永远看不见 | 矮屏挪到卡片右上角小号按钮 |
| 16 | 战绩空态时右边还杵着一块 25vw 的「这一手没有记录」 | `hs-empty` 时整块收掉，列表铺满 |
| 17 | 音量滑杆整条金色，60% 和 100% 长得一样 | 轨道按 `--vol` 切两段，`audio.js` 的 `showVolumePercent` 负责写变量 |
| 18 | 设置卡只用了 381 里的 253pt，底下空 128pt，规则页「电脑难度」被切成半行 | 矮屏直接用 `calc(100vh - 20px)` 定高 |
| 19/22 | 首页右上那圈呼吸光晕压在「20 分」和规则胶囊上 | 先缩到 330px/84%，最后矮屏直接不画 |
| 20 | 战绩四张统计卡只有 37pt 高，数字贴着下边框 | 补内边距和行高 |
| 21 | 牌桌中央那排「扭花」按钮压住「出 9 条」提示 | 抬到 38%，按钮收小一档 |

顺手修的两个不是 CSS 的：

- **档案卡昵称一直钉着「玩家 -」**。`profile.js` 找的是 `$('profileName')`，
  而设置卡里的 id 其实是 `stProfName`，`-` 是模板里 `<i id="stProfLoc">` 的占位。
  改成两个都找，写 `textContent` 时那个 `-` 自然没了。安卓侧同步了一份。
- **战绩空态**：`history.js` 渲染时给 `.hs` 挂 `hs-empty`，配合第 16 节。

安卓侧回灌了 `audio.js` / `history.js` / `profile.js` 三份（这三处不是 iOS 专属）。
`sync-www.ps1` 这次没直接拿来用：它会把安卓当前的 `.webp` 图和四十个共享文件一起盖过来，
把 iOS 这份的付费定制冲掉（实测 2095 行 diff），已经 `git checkout` 还原，
iOS 侧改成手工对点同步。

版本号仍是 2.0.182。截图归档在仓库根的 `screenshot/`，11 张，拍摄条件与复跑命令写在
`screenshot/README.md`。

## 十八、整份对齐安卓 2.0.196：一次「同步」到底要动多少东西（2026-12-11）

爸爸这次只说了一句「参照安卓的调整变更 iOS 侧，还是不能有充值和广告」。
安卓那边 2.0.183~196 一共十四个提交，落到 `apple/www` 上是一百多个文件。
这一节记的是真正做过的事，以及踩到的东西。

### 1. `sync-www.ps1` 这次能用了

第 17 节写过它上一次把 iOS 的付费定制整份冲掉（2095 行 diff）。
那之后 skip 清单补齐了 18 条，这次先 `-WhatIfOnly` 看清单、再正式跑，
**96 个文件**搬过来，付费版那 18 个文件一个都没被碰。跑完再补三件收尾：
媒体扩展名回填成 `.m4a`、`index.html` 的 `?v=` 缓存串重打、两份 css 的乱码注释写回。

### 2. 图片全量换 webp，顺手清了三批垃圾

安卓 2.0.184 把 61 张图换成 webp（省 2.36MB）。iOS 这边照搬之后：

| 清掉的东西 | 数量 | 为什么 |
| --- | --- | --- |
| 被 webp 取代的 jpg | 60 | 留着就是两份图，包体白胖 |
| 孤儿语音 `voices/*.m4a` | 72 | 安卓 2.0.184 删了对应 ogg，iOS 这边转码产物没人回收 |
| `zz_probe.*` 探针图 | 3 | 早前查白屏时造的临时图，一直在库里 |

`hero-call-hand.png` 也删了：安卓 2.0.196 把「身体 + 独立手掌」两层合成一整张人像，
那层手已经没有 DOM 引用。

### 3. 三个「点下去就崩」的漏声明

`node --check` 只查语法，这三个都是运行时 ReferenceError：

- **战绩点不开**：`selectHistRow()` 里 `bar.setAttribute('d', d)`，`d` 从来没声明过。
  一局都没打过时不走这段，所以新装机看不出来 —— 安卓那边是 2.0.188 修的，
  iOS 这份旧代码里有同一个坑，一并照安卓的新写法重写（顺带把 `list2/acc/pts/maxV`
  这批名字按审计口径改成 `runningTotal/cumulativePoints/highestPoint`）。
- **胜率算出 NaN 的分支**：`loadHistorySummary()` 的兜底里写的是 `count / n`，
  `n` 不存在；服务端 `/summary` 有响应时走不到这条，一旦接口不通就炸。改成 `count / itemCount`。
- **退出房间时的幽灵变量**：`nav.js` 里 `if (typeof diceShownKey === 'string') { diceShownKey = null; }`，
  那个名字全库只有这两行，安卓侧早没了。直接删。

### 4. `--k` 字号体系：iOS 这边刻意不抄

安卓 2.0.187 把所有字号写成 `calc(px * var(--k, 1))`，`--k = 视口高 / 580`。
安卓的 WebView 会把整页缩到「一屏放下牌桌」，CSS 视口高基本锁在 580，所以系数落在 1 附近。

iPhone 是横屏固定 750×381，381/580 = 0.66 —— 照抄等于把所有字号砍掉三分之一。
所以 `index.html` 里**不写** `setProperty('--k', …)`，样式里所有 `var(--k, 1)`
都落到兜底值 1，用的就是设计稿原始像素。这段决定写在 `index.html` 头部的注释里，
免得以后有人「对齐安卓」时又把它抄进来。

### 5. 花分口径跟上 2.0.194

旧口径是「明花每家 1 分、暗花（两张一起扭）每家 2 分」，两张一起扭也只有 2 分。
新口径是**每张花每家 1 分**，两张就是每家 2 分，牵扯庄家的那一笔再 ×2：

| 谁扭 | 几张 | 庄家付 | 两闲各付 | 共收 |
| --- | --- | --- | --- | --- |
| 闲家 | 1 | 2 | 1 | 4 |
| 庄家 | 1 | 2 | 2 | 6 |
| 闲家 | 2 | 4 | 2 | 8 |
| 庄家 | 2 | 4 | 4 | 12 |

`NiuRules.darkFlowerPer` 删掉，换成 `flowerPer(count) = count × 1`；
`NiuFlow` / `SettleFlow` 的 `gain` 按张数算，庄家翻倍仍旧只走 `ScoreBook.dealerDouble` 判一次，
不叠乘。文案里「明花 / 暗花」的判断也从「分值 >= 2」改成「张数 >= 2」，免得口径一变文案就跟着错。

`Tests/RuleCheck/main.swift` 补了 4 条断言（0/1/2/3 张），`ios-build.yml` 跑规则对账时会一起验。

### 6. 静态检查扩到两份前端

之前 `eslint.config.mjs` 只扫安卓那 42 个 js，注释里写着「等 iOS 线也改造时再接入」。
现在接了，而且**两份的全局符号池分开算**：

安卓有 `wallet.js`（充值版），iOS 是 `paid-wallet.js`（买断版，充值整段删了）。
如果混在一个池子里，iOS 侧少一个 `Wallet.recharge()` 也会被安卓那份的定义「补齐」，
等于把买断版最该守的那条线放空。所以按目录各生成一套 per-file globals。

`check_js_syntax.mjs` 也一并覆盖两份（84 个文件）。
`check_js_conventions.mjs` 仍只扫安卓：iOS 那份还有 42 处历史单字母变量（`var i` / `var v`）
待统一，规则先不同步，免得门禁一亮就是一片噪音 —— 真正的功能风险已经由 ESLint 的
`no-undef` / `no-redeclare` / `no-shadow` 三条兜住。

### 7. 副本一致性第一次全绿

`check-www-sync.ps1` 之前一直是红的（缺文件、内容落后、iOS 多余）。
这次把 `v2.css` 整份换成安卓版、补齐 `views/home.js` 的三处展示改动、
删掉孤儿资源之后：

```
前端副本一致：没有缺文件、没有落后、没有多余（18 个付费定制文件按跳过清单排除）
```

`v2.css` 之前之所以一直「落后」，是因为它身上挂着几处 iOS 定制（人像 84×96、
按钮 72%）。安卓 2.0.196 把同类问题换成「人像 132×150 + 按钮让出 148px」的写法之后，
iOS 那几条定制就没必要留了，直接整份跟进、不再分叉。

### 8. CI 触发路径补上 `apple/www`

`ios-sim-smoke.yml` 原来只在 `apple/Majiang/**`（Swift）变动时触发。
这轮改的全是前端，push 上去一声不响 —— 现在把 `apple/www/**` 和
`apple/Majiang.xcodeproj/**` 也加进去了：前端改了，同样要重新拍照看版面。

---

## 十九、iPhone 8 这类小屏（667×375）

### 1. 系统版本本来就够

`IPHONEOS_DEPLOYMENT_TARGET = 15.0`，而 iPhone 8 / 8 Plus / X 最高能升到 iOS 16.7.x，
所以**装得上，不需要改部署目标**。设备族 `TARGETED_DEVICE_FAMILY = 1`（只 iPhone）、
`UIRequiredDeviceCapabilities = arm64`（iPhone 8 是 A11/arm64）也都对得上。
Swift 里唯一一条版本判断是 `WebViewController.swift:160` 的 `#available(iOS 16.4, *)`，
老系统走 else 分支，编译期也一直在被 15.0 这个目标卡着，没有高版本 API 漏网。

真正的问题不是系统，是**版面**：全套按 874×402（iPhone 16 Pro 横屏）调的，
iPhone 8 横屏只有 **667×375**，窄 207pt、矮 27pt。

### 2. 三个必须改的地方

**① 首页联机卡的三个按钮叠成一坨**

「创建房间 / 搜索加入 / 蓝牙对战」在 874 宽时一行放得下；667 宽卡片只剩 ~186pt，
三个按钮要 260pt，实测直接叠在一起，「创建房间」被压成「创建房」、第三个溢出卡外。

改法（上了两道坎）：

```css
/* 第一道：v2.css 用两个 id 写死了 flex —— #home #modeOnline .push .btn { flex: 1 1 0 !important }
 * 普通 #home .mode .push .btn 是 (1 id + 3 class)，压不住 (2 id + 2 class)，必须带上 #modeOnline */
#home #modeOnline .push .btn { flex: 0 0 auto !important; min-width: max-content !important; }
/* 第二道：flex 必须是 0 0 auto。写成 0 1 auto 的话浏览器宁可把按钮压扁也不换行 */
#home #modeOnline .push { flex-wrap: wrap !important; gap: 6px !important; }
```

绕过的坑记一下：一开始只写 `#home .mode .push .btn`，样式**不报错但不生效**，
computed 里 flex 还是 `1 1 0px` —— 特异性不够，被 v2.css 那条两个 id 的顶掉了。

**② 设置页玩家卡「近50局胜率」顶出卡片**

667 宽时玩家卡只剩 150pt，三格按 1:1:1.5 分，第三格 6 个字放不下，最后一个「率」
直接越过卡片右边界压在右边那段说明文字上。小屏把标签收成 9.5pt、第三格 `flex: 1.75`。

**③ 首页按钮「开始单机对局」被裁成「开始单机对」**

`views/home.js` 里这颗按钮带内联 `style="width:100%"`，而 `.push` 是 flex 行：
宽度 100% 又参与收缩，实测只剩 40pt（`scrollWidth` 115）。改成按内容定宽、剩余空间再拉伸。
这条在 874 上也存在，只是大屏卡宽够、看不出来。

### 3. 顺手做的性能降级（A11 + 2GB）

首页那束光是一个 **118vmax 的 conic-gradient 在 64 秒里一直转**，等于每帧都要合成
一张比屏幕大好几倍的图层。874 宽的机器扛得住，iPhone 8 上推牌时容易拖。
667 屏上这束光本来也几乎看不出来，小屏直接不画：

- `.fx-ray` 整层 `display: none`
- 金尘 `.fx-dust` 只留前 6 粒
- 卡片呼吸光晕、卡片 `::before` 光晕停掉动画

另外补了 `@media (prefers-reduced-motion: reduce)`：系统里开了「减弱动态效果」时，
首页所有装饰动画全停。这是无障碍该做的，不只为省电。

### 4. CI 能单独拍小屏那一轮了

`ios-sim-smoke.yml` 的 `workflow_dispatch` 加了 `simulator` 输入，填机型名就优先挑那台：

```bash
gh workflow run ios-sim-smoke.yml --repo cj5586/majiang-app --ref app \
  -f "simulator=iPhone SE (3rd generation)"
```

留空还是默认第一台（大屏）。SE2 / SE3 / iPhone 8 都是 667×375，拍一台就够代表。

### 5. 本地怎么先看（不用等 CI）

用 Chrome 无头 + CDP 按真机视口截图，比每次等 macOS runner 快得多：

```bash
# 起静态服务
py -3 -m http.server 8899 --directory apple/www --bind 127.0.0.1
# 无头 Chrome 带调试端口
chrome --headless=new --remote-debugging-port=9222 --window-size=874,402 about:blank
# 设视口 + 截图（Emulation.setDeviceMetricsOverride 是会话级的，断开就失效，必须同一次连接里做完）
```

踩过的坑：**改完 css 必须重打 `index.html` 里的 `?v=` 缓存串**，否则本地和真机都在吃旧样式，
改了跟没改一样。这轮从 `20261211z196` 重打到 `z197`，版本号 2.0.196 → **2.0.197**。

---

## 二十、跟安卓 2.0.199~2.1.9 对齐（iOS 2.1.10）

这一轮安卓连推了 11 个版本，主题是**发热治理**（2.1.0 起）、**全屏化**（2.1.1）、
**首页与设置页改版**（2.0.199~2.1.8）。iOS 侧跟着走了一遍，买断版的三条线一条没松：
**没有充值、没有广告、没有借分**；分数见底由服务端账本补 20，胜率照记。

### 1. 同步是怎么走的

```bash
pwsh -File apple/tools/sync-www.ps1        # 非定制文件整份搬
pwsh -File apple/tools/check-www-sync.ps1  # 确认两边清单一致
```

搬到 58 个文件：`v2.css`（+1648 行，这轮的主体）、`redesign.css`、`table.css`、
`link.css`、`settings.js`、`screens/link.js`、`fx-scheduler.js`（新文件）、以及
13 套皮肤的 back/bg/desk/face 全量重出（`清朝麻将` 是这一轮新加的皮肤）。

### 2. 定制文件的合并方式：git merge-file 三方合并

跳过清单里那 18 个文件不能整份覆盖（充值/广告的删除会被冲回来）。这次不再手抄，
用**三方合并**：`base` = 上次同步时的安卓版本（`git show fefe02c:...`），
`ours` = iOS 现在的，`theirs` = 安卓现在的。

```bash
git merge-file -p ours base theirs > merged
```

六个文件两侧都动过（`util.js` / `nav.js` / `screens/home.js` / `screens/lobby.js` /
`views/home.js` / `views/modals.js`），只有两处冲突，都是**一眼能判**的：

| 文件 | 冲突位置 | 取哪边 | 理由 |
| --- | --- | --- | --- |
| `screens/lobby.js` | 文件末尾 | 安卓 | 「准备」按钮的金色呼吸光环改由 MjFx 低频驱动，跟买断版无关 |
| `views/modals.js` | 充值弹窗那段 | iOS | 安卓在这个位置改了充值面板；买断版整段是删掉的，保持删除 |

其余 12 个定制文件安卓这轮没动，不用管。

### 3. 首页扫码：两条路各走各的

安卓 2.1.x 把「搜索加入没搜到 → 拉起系统相机扫一扫 → 扫不到再手动填地址」串成一条链
（`startQrScanFromPage` / `onQrScanned`）。iOS **没有跟**：系统相机扫开只会跳 Safari，
而那台机器上根本没有能连通的页面。iOS 一直是「首页一颗『扫二维码加入』按钮 →
`MajiangNative.scanQrCode()` → App 内相机 → Promise 回来」。合并时这段被完整保留，
安卓那两个函数没有搬进来。

### 4. Swift 侧要跟的三处

前端把 `fastDeal`（精简发牌）随建房请求发给服务端，服务端得认。

- `Rule/Tile.swift`：`GameSettings` 加 `fastDeal`，`copy()` 里带上
- `Server/ApiRouter.swift`：`settings(from:)` 里 `if let v = dict["fastDeal"] as? Bool`
- `Room/GameView.swift`：`settingsView` 回吐 `fastDeal`，设置页要能读回服务端实际生效的值
- `Engine/DealFlow.swift`：`pacedDeal()` 改成 `!fast && ...`，并留一行
  `Log.info("Deal", ...)` —— 抓牌少几手时第一个看的就是这行

### 5. 设备档位：省电模式的默认值跟着机型走

安卓用 `ActivityManager` 读可用内存 / 核心数 / SDK 版本判 `high/mid/low`。
iOS 新增了同名的桥方法，判据只看内存与核心数：

```swift
static func deviceTier() -> String {
    let gigabytes = Double(ProcessInfo.processInfo.physicalMemory) / (1024 * 1024 * 1024)
    let cores = ProcessInfo.processInfo.processorCount
    if gigabytes >= 6 && cores >= 6 { return "high" }
    if gigabytes < 3 || cores <= 2 { return "low" }
    return "mid"
}
```

于是 **iPhone 8 / SE2 之前的 2GB 机型（A11 + 2GB）装上就是省电模式**，
6GB 起步的给 high，中间给 mid。玩家自己在设置里拨过一次之后，一律按他存的来。
前端 `deviceTier()` 拿不到桥就按 mid，少一个方法不会把设置页打崩。

### 6. `main.js` 进了跳过清单

iOS 版号自成一条线：这轮是 `2.1.10`（安卓 2.1.9 的功能 + iOS 版面修正）。
`sync-www.ps1` 整份搬会把安卓的 `2.1.9` 写回首页右下角，所以把 `js/main.js`
加进 skip，并在脚本开头的文档里写清原因。

### 7. 小屏（667×375）续修

v2.css 一换，横屏卡片的字数容量全变了，上一轮按 px 卡的断点全部失效，重做：

- 三张卡的描述改成按 **em** 卡宽度（字号变了断点跟着走）：
  单机卡 `8em` →「三位电脑同桌，」/「随时开局」；
  联机卡 `11.2em` →「和好友同桌，同一 WiFi」/「建房间，蓝牙对战」；
  连消卡 `12.8em` →「138 张牌，相同对连消光，」/「每天前 3 局有奖励」
- 2.1.x 的卡比原来高（标题 15.5pt、描述两行、连看卡换 12 格牌阵），
  右下角那行版本号落到「来一局」按钮上了 —— 667 屏直接隐藏，
  版本在「设置 → 更新日志」和「导出运行日志」里查得到

### 8. 验证

- `npm run check`：语法 86 / 约定 43 / id 唯一性 / ESLint 86 / 单测 24，全绿
- `check-www-sync.ps1`：安卓 547 / iOS 548 / 跳过 19 项，清单一致
- Chrome 无头 + CDP 按 874×402 与 667×375 两个视口各拍一套（首页 + 设置六页 + 战绩），
  首页三张卡的断点、设置页新增的「省电模式 / 精简发牌」、底栏「帮助」五键都到位
- 牌桌与房间等待本地起不了局，只能等 macOS runner 那轮模拟器截图

### 9. iOS 2.1.11：模拟器截图里揪出来的六处（只改 `ios.css`）

2.1.10 那版推上去后，模拟器按 667×375 和 874×402 各拍了一套，对着图修了六处。
全部写在 `apple/www/css/ios.css` 第 35~40 节，一行 `v2.css` 都没动 —— 下一轮同步不会被冲掉。

| 问题 | 现象 | 哪来的 | 怎么修 |
| --- | --- | --- | --- |
| 首页三张卡出屏 | 「开始单机对局」「来一局」只剩半截，联机卡下面的扫码行整条出屏 | `#btnQrJoin` 只在真机显示（Web 里是 hidden），占掉 8+30px | 小屏把它压成 18px 一行小字，牌图 28vh→22vh |
| 房间等待挤成一团 | 下排两个座位卡被屏幕切半，「叉出去」压名字，底部三按钮被座位卡盖住 | 667 时网格只有 204pt，两行内容撑到 277pt | 头像 34、名字 14、标签 9，网格行高钉 `1fr 1fr` |
| 设置昵称行折成三行 | 输入框独占一行、「改昵称」掉到下一行、说明文字被顶出滚动区 | `.name-field` 是 `flex:1 1 auto`，输入框默认 20 字宽吃满整行 | 改 `flex:1 1 0`，按钮 12pt / 左右 8pt |
| 「低 / 中 / 高」竖排成「低 / 级」 | 出牌时限那一行被压窄 | 标签没有 `white-space` 约束 | 加 `nowrap`，整行该折就折 |
| 战绩副标题像被切一半 | 「纯本机数据 · 打完自动记一手…」下半截看不见（两个尺寸都有） | **不是裁切**：浅灰绿字正好落在背景照片最亮的窗帘上 | 提亮 + 双层暗投影；房间页「玩家的联机局」同病同治 |
| 牌桌「N 秒后自动替你打」压字 | 胶囊两头骑着「轮」圆标和「3s」 | `#claimClock` 是 `bottom:100%` 浮在操作台上沿，正好和牌河那一行同高 | 改成 `static`，排到吃碰杠按钮上面一行 |

顺带两处：
- 设置页滚动区底部的渐隐从 18px 加到 40px。原来「字号」这个标题被帮助栏硬切掉上半截，看着像渲染坏了，现在是淡出。
- 首页「本桌规则」那排 chip 底色太浅（`rgba(255,255,255,.04)`），压在同一块照片高光上就看不清「出牌 15 秒」，压暗到 `rgba(3,12,10,.40)`。

验证手段：本地 Chrome + CDP 按两个视口跑，房间等待页直接调 `renderLobby()` 塞四个假座位（原生桥不在，点「开局域网」走不通）；
牌桌只能靠 macOS runner 那轮模拟器截图 —— 三条动作（建房 → 准备 → 投骰子）本地起不来。

### 10. iOS 2.1.12：首页 chip 覆盖撤回，照安卓原样

2.1.11 里「第 40 节」给首页「本桌规则」那排 chip 压暗了一档（iOS 专属覆盖）。
爸爸的意思是这一处不必自作主张，**首页照安卓原样** —— 安卓端没有这层覆盖，
chip 就是 v2.css 里 `rgba(255,255,255,.04)` 的原样式，两个端在同一个 667×375 视口下
截图对比确认一致（同一张 `青岛景色-bg.webp`，md5 一样）。
所以 2.1.12 把 ios.css 第 40 节整段删掉（只留一行注释记着为什么删），
版本号 `main.js 2.1.12` / `MARKETING_VERSION 2.1.12` / `CURRENT_PROJECT_VERSION 6` /
缓存串 `20261215z12`。

### 11. 约定门禁扩到 apple/www/js + iOS 版号与安卓对齐

`scripts/check_js_conventions.mjs` 原来只扫安卓 assets（43 个文件），2026-12-16 爸爸拍板
扩到 iOS 侧 `apple/www/js`，两处根各自收集、报告路径带 `android/` 或 `apple/` 前缀
（`js/views/lobby.js` 和 `js/screens/lobby.js` 同名，不带前缀会认错）。总数 86 个文件。

扩过去当场揪出 42 处单字母变量，全在 7 个 iOS 定制文件里，已逐一改成能读懂的词
（纯改名，逻辑一行没动）：

| 文件 | 改法 |
| --- | --- |
| `core/paid-wallet.js` | `v` → `stored` / `cached` / `balance` / `cachedBalance` |
| `core/profile.js` | `i`→`idx`、`d`→`data`、`a`→`avatar`、`t`→`titleDef`、`v`→`trimmed` |
| `screens/app-back.js` | `i`→`tipIndex` |
| `screens/home.js` | `s`→`settings`、`d`→`idx`、`v`→`videoEl`/`mediaEl`、`p`→`playPromise`、`k`→`footMap` |
| `screens/lobby.js` | `h`→`hash`、`i`/`k`→`idx`/`seatIndex`、`p`→`player` |
| `screens/result.js` | `r`→`result`（renderResult 全段）、`b`→`burstIdx`、`n`→`dotCount`、`d`→`dot`、`a`→`angle`、`w`/`h`→`viewWidth`/`viewHeight`、`c`/`s`→`stepIdx`/`delayIdx` |
| `views/modals.js` | `r`→`resolve` |

门禁：`npm run check` 全绿（语法 86 / 约定 86 / ids / ESLint 86 / 单测 24）。

**版本号口径（2026-12-16 爸爸定）**：iOS 版号不再自成一条线，**跟安卓已提交的版本号保持一致**
（本轮对齐到 `2.1.13`，缓存串 `20261216z13`，与安卓已提交的 index.html 一致）。
另外只参照**安卓已提交（committed）**的代码改动；工作区里没提交的改动可能会被撤销，不跟。

### 12. iOS 2.1.13：同步安卓 2.1.10 ~ 2.1.13

安卓那边连着提了四个提交，全部按「只看已提交」的口径同步过来：

| 安卓提交 | 内容 |
| --- | --- |
| `b4366be` 2.1.10 | 清理死代码、无用参数与零引用样式（css 大瘦身） |
| `79a76cb` 2.1.11 | 首页小游戏选择弹窗 + 麻将接龙（solitaire） |
| `7d2865a` 2.1.12 | 麻将碰碰消（pengpeng）、记忆牌挑战（memory） |
| `7cd1363` 2.1.13 | 接龙结算层级与自定义阵型选择 |

**共享文件**：`sync-www.ps1` 整份搬 41 个文件 —— 新增 `css/solitaire.css`、`css/pengpeng.css`、
`css/memory.css`，`js/screens/` 下 `solitaire.js`、`pengpeng.js`、`memory.js`，
`js/views/` 下 `solitaire.js`、`pengpeng.js`、`memory.js`，以及 17 个 css 的重写、
若干 webp 资源更新、`views/mount.js`、`screens/link.js` 等。

**付费定制文件三方合并**（`git merge-file ours base theirs`，base 取 `28258a2`，全部无冲突）：

| 文件 | 合并结果 |
| --- | --- |
| `js/screens/app-back.js` | +18 行：返回键先关 `linkPickModal`，再关 `solitaire` / `pengpeng` / `memory` |
| `js/screens/nav.js` | `showScreen` 的屏幕数组加了 `solitaire`、`pengpeng`、`memory` |
| `js/screens/home.js` | 安卓删的 `homeRulesText` 在 iOS 这边本来就没有，合并零差异 |
| `js/main.js` | `init()` 里加 `safeInit('initSolitaire' / 'initPengPeng' / 'initMemory')`；`APP_VERSION = '2.1.13'` |
| `index.html` | 插 3 个 css + 6 个 js 引用（位置与安卓一致）；缓存串统一 `20261216z13` |

**买断版三条硬线复核**：三个新游都是纯本地玩法，没碰 `/api/wallet`、没有充值/广告/借分调用，
结算文案只是本地字（「144 张牌清空，换副牌再来一局」之类）；钱包入口仍只有 `paid-wallet.js`
和既有调用方。新包不会多出任何付费入口。

**版本号**：`APP_VERSION` / `MARKETING_VERSION` = `2.1.13`（与安卓已提交一致），`CURRENT_PROJECT_VERSION` = 7。
**门禁**：`npm run check` 全绿（语法 86+ / 约定 86+ / ids / ESLint / 单测 43）；
`check-www-sync.ps1`：安卓 556 / iOS 557 / 跳过 19 项，清单一致。

### 13. 约定门禁扩到 apple/www/js（同批）

`scripts/check_js_conventions.mjs` 现在扫两处根（android + apple，共 86+ 文件），
报告路径带端前缀。扩过去揪出 42 处单字母变量，在 7 个 iOS 定制文件里改成了能读懂的词：
`paid-wallet.js`（`v`→`stored`/`cached`/`balance`）、`profile.js`（`i`/`d`/`a`/`t`/`v`）、
`app-back.js`（`i`→`tipIndex`）、`home.js`（`s`→`settings`、`v`→`videoEl`/`mediaEl`、`p`→`playPromise`、`k`→`footMap`）、
`lobby.js`（`h`→`hash`、`p`→`player`、`k`→`seatIndex`）、`result.js`（`r`→`result` 等）、
`modals.js`（`r`→`resolve`）。纯改名，逻辑未动。

### 14. iOS 2.1.16：同步安卓 2.1.14 ~ 2.1.16（2026-12-16）

安卓又提交了三个版本，按「只看已提交」口径一次跟上（源提交 `f01b944` 2.1.14、`4eece73` 2.1.15、`6552643` 2.1.16）：

| 安卓提交 | 内容 | 落到 iOS |
| --- | --- | --- |
| `f01b944` 2.1.14 | 麻将接龙层次表现（lift 3→6 / tileH*0.055→0.16、侧壁投影、左上「N 层叠放」标签）；碰碰消加牌；记忆牌 12 对 → 18 对（9×4，36 张） | `css/solitaire.css`、`css/v2.css`、`js/screens/{solitaire,pengpeng,memory}.js`、`js/views/solitaire.js` |
| `4eece73` 2.1.15 | 碰碰消全牌面 6×14 = 84 张、42 种牌面，新增 春/夏/秋/冬/梅/兰/竹/菊 8 种字牌（`pp-glyph`） | `css/pengpeng.css`、`js/screens/pengpeng.js` |
| `6552643` 2.1.16 | 修正接龙与碰碰消文案（OO-37） | `js/screens/pengpeng.js`、`js/views/solitaire.js` |

**共享文件**：7 个文件逐个从 `git show origin/app:...` 取出已提交版本写进 `apple/www`（不走工作区，避免把安卓未提交的 WIP 带进来）：
`css/pengpeng.css`、`css/solitaire.css`、`css/v2.css`、`js/screens/memory.js`、`js/screens/pengpeng.js`、`js/screens/solitaire.js`、`js/views/solitaire.js`。

**iOS 定制文件**：本轮 `index.html` 相对上一版无结构变化（安卓只改了 `?v=` 串），缓存串统一重打为 `20261216z16`（69 处）；
`js/main.js` 的 `APP_VERSION` 提到 `2.1.16`；`apple/Majiang.xcodeproj/project.pbxproj` 两处 `MARKETING_VERSION = 2.1.16`、`CURRENT_PROJECT_VERSION = 9`。

**买断版三条硬线复核**：三个小游仍是纯本地玩法，无充值 / 广告 / 借分调用；碰碰消与记忆牌的牌数、步数、文案改动不涉及钱包。

**门禁**：`npm run check` 全绿（单测 43 pass）；`check-www-sync.ps1`：安卓 556 / iOS 557 / 跳过 19 项，前端副本一致。
对应问题清单：`麻将App_iPhone版_问题清单_20261209.xlsx` 的 iOS-B19（未同步安卓 2.1.14/2.1.15）本轮已解决。

### 15. iOS 2.1.16 build 10：去掉蓝牙对战入口（2026-12-16，爸爸拍板）

iOS 系统不向 App 暴露已配对蓝牙设备列表，蓝牙一对一在 iOS 上必然失败，爸爸决定「不能蓝牙就去掉按钮」：

- `apple/www/js/views/home.js`：首页中间那张卡删掉 `<button id="btnBtBattle">蓝牙对战</button>`，按钮行只剩「创建房间 / 搜索加入」两个；
  卡片说明文案「和好友同桌，同一 WiFi 建房间，蓝牙对战」→「和好友同桌，同一 WiFi 建房间、扫码加入」（扫码加入按钮本身在 iOS 上按原生能力显示/隐藏，逻辑未动）。
- `apple/www/js/screens/home.js`：删掉 `btnBtBattle` 的点击绑定（原来点它调 `openBtPanel()`）。
- `apple/www/js/screens/bt.js` 等蓝牙代码先留着（`nav.js`/`app-back.js` 还引用 `bt` 屏与 `stopBt` 收尾），只是首页不再有入口。
- 版本：`MARKETING_VERSION` 仍为 `2.1.16`（与安卓已提交一致），`CURRENT_PROJECT_VERSION` 9 → 10；`index.html` 缓存串 `20261216z16b`。
- 对应问题清单：`03-意见与待定` 的 S-i03（蓝牙入口是否隐藏）——已拍板并落地。
