# App 端稳定性与战绩页改造方案

## 1. 摘要

本轮只动 Android 壳（`android/app/src/main/java/com/majiang/app/`）和 App 内的 H5（`android/app/src/main/assets/`），不碰牌局引擎、算分、钱包和语音包。

目标：

1. 消除「误按返回键丢掉整局」「WebView 崩了只能重开 App」「后台回来像卡住」这三类掉用户的问题。
2. 新增一个「最近战绩」页面，让玩家能回看刚打完的牌局。

范围依据：用户选择「稳定性与防误操作」优先、「中等改造，含新页面」。

## 2. 现状分析（证据）

| # | 现状                                                                                                  | 证据                                                                                    |
| - | --------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| 1 | 返回键逻辑只认首页/大厅/牌桌三个页面：牌局中按返回会直接 `leaveToHome`，没有二次确认，本局直接作废；设置、规则、更新日志、借贷弹窗打开时按返回会走「再按一次退出」，弹窗不会先关    | `MainActivity.java:L422-L452`、`js/screens/nav.js:L95-L110`（`leaveToHome` 会调 `/leave`） |
| 2 | 设置/规则/日志/借贷都是 H5 弹窗，返回键对它们没有感知                                                                      | `js/views/modals.js:L6`、`:L348`、`:L366`；`js/main.js:L32-L37` 只在空格出牌时判断过弹窗             |
| 3 | WebView 渲染进程崩溃无处理：只设了 `shouldOverrideUrlLoading`/`onPageFinished`，没有 `onRenderProcessGone`，崩了就是整块空白 | `MainActivity.java:L239-L259`                                                         |
| 4 | 页面加载失败没有兜底：`onReceivedError` 未处理，启动图 5 秒后消失，留下空绿屏                                                   | `MainActivity.java:L239-L259`、`assets/index.html` 启动图逻辑                               |
| 5 | 本地服务启动失败只 Toast 然后 `return`，没有可视化重试入口                                                               | `MainActivity.java:L77-L80`、`:L148-L177`                                              |
| 6 | 前后台只调了 `webView.onPause/onResume`，H5 轮询和语音没有暂停；回来要等下一轮轮询才刷新                                         | `MainActivity.java:L470-L483`、`js/screens/nav.js:L167-L207`                           |
| 7 | 规则页、更新日志页已经存在（从 `/api/rules`、`/api/changelog` 拉 markdown 渲染），不需要重做                                  | `js/core/markdown.js:L144-L165`、`:L174-L199`，入口在设置/大厅/牌桌                              |
| 8 | 结算数据完整：`view.result` 里有 `drawGame/winners/huDeltas/dealerSeat`，且 `view.handNo` 可作为去重键；但没有任何历史记录     | `js/screens/result.js:L4-L58`、`js/table/dice.js:L151`（用到 `view.handNo`）               |

## 3. 改动方案

### P0-1 返回键统一入口（原生只负责问 H5）

新增 `assets/js/screens/app-back.js`，在 `index.html` 里紧跟 `nav.js` 之后引入，暴露：

```js
window.appBack   // 返回 'handled' | 'exit'
window.appPause  // 后台
window.appResume // 回前台
```

`appBack()` 的判断顺序（先关弹窗，再处理页面）：

1. `rulesModal` 可见 → `hide()`，`handled`
2. `settingsModal` 可见 → `hide()` + `stopSpeech()`，`handled`
3. `changelogModal` 可见 → `hide()`，`handled`
4. `historyModal` 可见 → `hide()`，`handled`
5. `confirmModal` 可见 → 关闭（按取消处理），`handled`
6. `overlay`（结算/借贷）可见 → `handled`，不退出，玩家点面板按钮
7. `game` 可见且 `S.view` 存在且 `S.view.phase !== 'FINISHED'` → `openConfirm()`（见 P0-2），`handled`
8. `game` 或 `lobby` 可见（已结束/等待） → `leaveToHome('')`，`handled`
9. 其余 → `exit`

`MainActivity.handleBack()` 改为：

* 保留 `webView.canGoBack()` 分支；
* 否则 `evaluateJavascript("(window.appBack?appBack():'exit')", cb)`，回调值包含 `exit` 时再走原有 `confirmExit()`，其余不动。

### P0-2 牌局退出二次确认

* `js/views/modals.js` 新增 `#confirmModal`（标题/正文/取消/确定），以及全局 `openConfirm({title,text,okText,onOk})`、`closeConfirm()`；样式复用 `modal.css`，`z-index` 高于结算 `#overlay`。
* 牌局中返回时文案：「这一局还没打完，退出会放弃本局（已胡的分数照常入账）。」按钮「继续打」/「退出本局」；确定后 `leaveToHome('')`。
* 退出时仍走现有 `/leave`，后端落账逻辑不变。

### P0-3 崩溃与加载失败兜底

* 把 `createWebView()` 拆成 `buildWebView()` + `attachWebView()`，`rootLayout` 提为字段，便于重建。
* `WebViewClient` 增加 `onRenderProcessGone(WebView, RenderProcessGoneDetail)`（minSdk 已满足）：
  * 5 秒内只恢复一次，防循环；
  * `removeView` + `destroy` 旧 WebView，重新 `attachWebView()` 并加载首页，Toast「页面已重启」；
  * `return true`。
* 增加 `onReceivedError`：仅主框架、且错误码不是 `ERROR_UNKNOWN(-1)` 时显示原生错误页；错误页含「加载失败」+ 错误码 + 「重试」/「退出」。
* `startLocalServer()` 失败不再直接 `return`：构建 `rootLayout` 并显示错误页「本地服务启动失败」+ 原因 + 「重试」（重新启动服务并加载）/「退出」。
* 错误页统一用 `showFatal(title, detail, Runnable retry)`，纯代码构建 `LinearLayout`，不新增 layout 资源。

### P0-4 前后台暂停/恢复

* `MainActivity.onPause()`：先 `evaluateJavascript("window.appPause&&appPause()", null)`，再 `webView.onPause()`。
* `onResume()`：`webView.onResume()` 后调 `window.appResume()`。
* `appPause()`：`S.paused = true`；`stopPolling()`；`stopSpeech()`；`stopVoiceClip()`；`stopBgm(true)`。
* `appResume()`：`S.paused = false`；`startBgm()`；若 `S.roomId && S.token` 立即 `pollOnce()`（等同于刷新一次，不用等轮询）。
* `pollOnce()` 末尾改为：`if (S.paused) return;` 再 `setTimeout`，避免暂停期间还在排下一轮。

### P1 新增「最近战绩」页（本轮的新页面）

纯前端实现，不改服务端接口，只存本机 `localStorage`：

* 新文件 `assets/js/core/history.js`：
  * `HISTORY_KEY = 'mj_history_v1'`，最多 50 条；
  * `recordResult(view)`：`phase==='FINISHED'` 且有 `view.result` 时记录
    `{t, handNo, draw, winners:[{seat,name,types,selfDraw}], mySeat, myDelta: r.huDeltas[mySeat]||0, myScore}`；
    用 `S.historySig = roomId + '#' + handNo` 去重（`renderResult` 每次轮询都会被调用）；
  * `openHistory()`：生成列表，时间倒序；每条显示「11-20 21:30 · 第 N 手」「荒庄 / 某某胡 牌型」「我这局 +8，总分 32」；空态文案「还没有打完的牌局」；
  * `initHistory()`：绑定 `btnOpenHistory`、`btnOpenHistoryFromSettings`、关闭按钮和遮罩。
* 挂载点：
  * `js/screens/result.js` 的 `renderResult()` 里，`view.phase==='FINISHED'` 分支调用 `recordResult(view)`；
  * `js/views/home.js` 顶部 `brand-actions` 增加「战绩」按钮 `id="btnOpenHistory"`（放在设置按钮前）；
  * `js/views/modals.js` 设置页按钮组（`:L41-L42` 旁）增加 `btnOpenHistoryFromSettings`；
  * `js/views/modals.js` 末尾新增 `#historyModal`（结构同 `#rulesModal`，`historyBody` + `btnCloseHistory/btnCloseHistoryMask`）；
  * `js/main.js` 的空格出牌守卫、`js/core/markdown.js` 的 Esc 关闭逻辑、`appBack()` 都补上 `historyModal`；
  * `index.html` 引入 `js/core/history.js`（放在 `markdown.js` 附近），资源戳 `20261119i → 20261119j`。
* 样式：`css/modal.css` 增加 `.history-*` 几行，复用 `.rules-card` 的宽高与滚动。

## 4. 假设与决策

* 返回键「牌局中退出需确认」默认开启，不加设置开关；结算页按返回不退出，必须点面板按钮。
* 战绩只记在本机，不做云同步、不走服务端（避免多人轮询重复计数），卸载即清空。
* 渲染进程崩溃后恢复一次、回首页，不尝试恢复牌局（房间在内存里，恢复也接不上）。
* 不改 master/miniapp 的对应逻辑；这两端没有 Android 返回键/WebView 生命周期问题。
* 不改语音包、算分、钱包、AI。

## 5. 验证步骤

1. 返回键矩阵逐项手测：首页、首页开设置、首页看规则、牌局中、结算面板、借贷弹窗、大厅等待。
2. 牌局中按返回 → 出现确认；「继续打」留在牌局，「退出本局」回首页且分数已入账。
3. 渲染进程崩溃：`adb shell ps -A | findstr sandboxed` 找到 WebView 渲染进程后 `kill -9`，确认 App 自动重建页面并提示，不闪退。
4. 加载失败：临时把 `DEFAULT_PORT` 改成被占用端口（验后还原），确认出现「本地服务启动失败」页，点重试可恢复。
5. 前后台：牌局中按 Home 键 10 秒再回来，语音立即停、回来立即刷新，不用等轮询；BGM 恢复。
6. 打完一局 → 首页「战绩」能看到该局；重复轮询不产生重复记录；荒庄/自摸/点炮三种文案正确。
7. `:app:assembleDebug` 通过，装到手机手测；不自动提交，等确认。

## 6. 暂缓项（研究结论，供下一轮挑）

| 项           | 价值 | 说明                                            |
| ----------- | -- | --------------------------------------------- |
| 牌局断点续玩      | 高  | 房间在内存里，进程被杀即丢失；需要牌局快照落盘 + 启动恢复，改动大            |
| AI 难度分档     | 中  | 目前 AI 行为固定，可加「简单/普通/困难」影响出牌与碰杠意愿              |
| 语音包压缩       | 中  | APK 19.3MB，语音占大头；可试 Opus/更低采样率，需验证 WebView 兼容 |
| 战绩分享图       | 中  | 长按结算页保存图片，需要原生桥接写相册权限                         |
| 每日挑战/残局     | 高  | 固定牌局生成 + 本地排行榜，留存向                            |
| 局域网联机       | 高  | `LocalServer` 目前只监听回环地址，要开内网 + 房间发现/二维码，工作量大  |
| 系统 TTS 缺失提示 | 低  | 设置页「没找到语音包」是系统 TTS 为空，可换成更明确的引导文案             |
