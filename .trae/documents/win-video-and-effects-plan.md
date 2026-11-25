# App 端「胡牌 AI 大片 + 页面特效升级」方案

> 分支：app（`C:\Users\PC\AppData\Local\Temp\majiang-app-view`）  
> 范围：中等改造 —— 胡牌 AI 视频 + 三屏转场 + 结算强化（含首页/等待页/按钮细节）  
> 视觉：国潮金红，与现有墨绿牌桌 + 鎏金风格一致  
> 本轮不同步 master / miniapp（视频素材会让包体变大，后续要同步再单独做）

---

## 一、Summary

1. **胡牌 AI 大片**：用 AI 生成 4 段 480p / 16:9 / 4 秒的国潮金红短片，按本局胡牌牌型的分数分 4 档；**任何人胡牌都播**，每手只播一次，只展示本局分数最高的那个牌型对应的视频。视频放完（或点「跳过」）再弹结算。
2. **页面特效中等升级**：
   - 首页 ↔ 等待页 ↔ 牌桌：统一切屏转场（淡入 + 轻微缩放/位移）。
   - 结算面板：整板弹入、摘要/四家得失/亮牌错峰入场、亮牌翻牌、赢家行金光、自己胡牌时标题盖章。
   - 首页：牌匾高光扫过、模式卡呼吸光、金色按钮扫光；等待页：可点「准备」时脉冲。
3. **工程改动**：本地服务支持 `video/mp4` 与 Content-Length（否则 WebView `<video>` 放不出来），APK 对 mp4 不压缩；资源版本戳统一升到 `20261120a`。

---

## 二、Current State Analysis（已核对代码）

### 胡牌 → 结算的现有链路
- [bind.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/table/bind.js)：点「胡」大按钮后放烟花（约 1.4s），并设置 `S.fireworkUntil`。
- [result.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/screens/result.js#L4-L19)：轮询到 `phase === 'FINISHED'` 后，等烟花放完再渲染并 `show($('overlay'))`。
- 结算数据里 `r.winners[]` 含 `name / types / score / selfDraw / fromName / winTile / multiplier`；`w.score` 是牌型分 × 倍数，可直接用来分档。
- 牌型标签来自 Java `HandAnalyzer`：屁胡 2 分，七对/对对胡/混一色等 5 分，清一色/十三幺/小三元等 10 分，大三元/大四喜/天胡/十三不靠/四混满贯等 20 分；`扣听`、`荒庄翻倍` 只是倍数标签，不带分。
- 结算面板结构见 [views/result.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/views/result.js)：`.result > h2 + .result-body(.summary/.deltas/.reveal-hands) + .result-actions`；`#overlay` z-index 95、骰子 96、二次确认 97。

### 现有动画/特效
- `table.css` 已有烟花 `fw-burst/fw-flash`、胡按钮 `.hu-ring`；`tile.css`、`river.css`、`dice.css`、`modal.css` 有零散 keyframes。
- `showScreen()`（[nav.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/screens/nav.js#L8-L24)）只是 `show/hide` 切 `.hidden`，没有任何转场。
- 首页 [views/home.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/views/home.js) 有 `.home-bg`、`.brand`、`.mode-card`；等待页 [views/lobby.js](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/assets/js/views/lobby.js) 有 `#btnReady`。

### 视频播放的工程条件
- WebView 已设置 `setMediaPlaybackRequiresUserGesture(false)`，H5 `video.play()` 可自动播放；页面自身也会被静音，所以视频设为 `muted`，不与报牌/语音抢声道。
- [LocalServer.java](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/src/main/java/com/majiang/app/server/LocalServer.java#L184-L274)：静态资源目前用 `newChunkedResponse`，且 `mimeOf()` 没有 mp4 → 直接放 `<video>` 会因类型/长度问题失败。
- [build.gradle](file:///C:/Users/PC/AppData/Local/Temp/majiang-app-view/android/app/build.gradle#L38-L41)：`noCompress` 只放开了 js/css/html/md/json/svg，mp4 默认会被压缩，`assets.openFd()` 读不了。
- APK 当前约 18.5 MB，voices 4.6 MB；480p/4s 的 AI 短片预计每段 0.5–2 MB，4 段增加约 3–7 MB。

---

## 三、Proposed Changes

### 1. 生成 AI 胡牌视频（一次性素材）

用 `GenerateVideo` **串行**生成（不要并行），参数统一：`resolution=480p`、`ratio=16:9`、`duration=4`，直接落到 app 资源目录：

| 文件 | 档位 | 触发条件（`w.score`） | Prompt 要点 |
|---|---|---|---|
| `assets/fx/win-s.mp4` | S 满贯 | ≥ 20 | 金龙从牌桌中央盘旋升起，麻将牌与金币炸散，红绸金火花，镜头轻推 |
| `assets/fx/win-a.mp4` | A 大牌 | 10–19 | 鎏金凤凰掠过牌墙，羽毛化金粉与麻将牌飘落，暗红灯影 |
| `assets/fx/win-b.mp4` | B 中牌 | 5–9 | 朱红「中」牌轻震后炸成满屏金币与红金纸屑，慢动作 |
| `assets/fx/win-c.mp4` | C 小胡 | 其余 | 麻将牌叠起、金色彩带与细金粒子缓升，克制喜庆 |

Prompt 统一约束：深墨绿 + 朱红 + 鎏金、体积光、电影质感；**不要任何文字/字幕/水印/logo**；主体始终在画面中央安全区（左右各留 10% 余量，避免 20:9 屏幕 `object-fit: cover` 裁掉重点）。

生成规则：
- 一次只调一个 `GenerateVideo`；若遇到「本轮生成次数上限」，立即停止，不重试；未生成的档位临时复用最近一档已生成视频（映射表留好 `fallback` 字段），等功能恢复再补。
- 生成后不再转码（本机没有 ffmpeg），接受 480p 体积。

### 2. 让本地服务能播 mp4

**`android/app/build.gradle`**
- `androidResources { noCompress 'js', 'css', 'html', 'md', 'json', 'svg', 'mp4' }`（只影响 mp4，不动 ogg）。

**`server/LocalServer.java`**
- `mimeOf()` 增加：`case "mp4": return "video/mp4";`
- `serveStatic()` 增加 mp4 专用分支（放在现有 `open()` 之前）：
  ```java
  if (path.toLowerCase(Locale.ROOT).endsWith(".mp4")) {
      AssetFileDescriptor afd = context.getAssets().openFd(path);
      long len = afd.getLength();
      Response res = newFixedLengthResponse(Response.Status.OK, mimeOf(path),
              afd.createInputStream(), len);
      res.addHeader("Cache-Control", "no-cache");
      return res;
  }
  ```
- 原因：`<video>` 需要 `Content-Length`；mp4 不压缩后 `openFd` 才能拿到准确长度。

### 3. H5 胡牌大片

**新增 `assets/js/table/win-fx.js`**（约 120 行，纯原生 JS）

- 档位表：
  ```js
  var WIN_FX = [
      {min: 20, src: '/fx/win-s.mp4'},
      {min: 10, src: '/fx/win-a.mp4'},
      {min: 5,  src: '/fx/win-b.mp4'},
      {min: 0,  src: '/fx/win-c.mp4'}
  ];
  ```
- `pickTopWin(winners)`：取 `score` 最大的一家（并列取第一个），返回 `{winner, src}`。
- `winFxGate(view)`：
  - 荒庄 / 无 winners → `false`；
  - 签名 `roomId + '#' + handNo` 与 `S.winFxSig` 相同 → `false`（每手只播一次，轮询不重播）；
  - 正在播 → `true`（先挡住结算）；
  - 否则记录签名、`playWinFx(top)`，返回 `true`。
- `playWinFx(top)`：
  - 显示 `#winFx`，写入字幕：`名字 · 牌型1 + 牌型2`（`types` 为空时用「平胡」）；
  - `video.src = src; video.currentTime = 0; video.play()`；
  - `ended` / 点「跳过」/ 6 秒兜底 → `finishWinFx()`；
  - `error` 或 `play()` reject → 清除 `S.winFxSig`，立即 `finishWinFx(true)`（回退到原有烟花 + 结算）。
- `finishWinFx()`：暂停、清 `src` 并 `load()` 释放解码器、隐藏 `#winFx`、清定时器；若 `S.view.phase === 'FINISHED'` 再调一次 `renderResult(S.view)` 弹出结算。
- 暴露 `window.skipWinFx()` 给返回键使用。

**`js/views/result.js`** 追加结构（挂在 body 下、全屏）：
```html
<div class="win-fx hidden" id="winFx" aria-hidden="true">
    <video id="winFxVideo" class="win-fx-video" muted playsinline webkit-playsinline preload="none"></video>
    <p class="win-fx-caption" id="winFxCaption"></p>
    <button class="win-fx-skip" id="btnWinFxSkip" type="button">跳过 ›</button>
</div>
```
- `z-index: 94`：低于结算 95、确认框 97，视频期间按返回 → 先跳过视频，再按才弹「退出牌局」确认。

**`js/screens/result.js`** 接入（关键顺序）：
1. 把 `var winners = r.winners || [];` 提到烟花判断之前。
2. 在烟花等待之前插入：
   ```js
   if (!r.drawGame && winners.length
       && typeof winFxGate === 'function' && winFxGate(view)) {
       S.fireworkUntil = 0;
       hide($('overlay'));
       return;
   }
   ```
3. 视频失败/播完会重新进入 `renderResult`，此时签名已记录，`winFxGate` 返回 `false`，正常显示结算。

**`js/core/util.js`**：`S` 增加 `winFxSig: null`。

**`js/screens/app-back.js`**：在确认框判断之后加：
```js
if (appLayerOpen('winFx')) {
    if (typeof skipWinFx === 'function') skipWinFx();
    return 'handled';
}
```

**`js/main.js`**：空格/回车出牌守卫增加 `!$('winFx').classList.contains('hidden')`。

**`js/screens/nav.js`**：`showScreen(name)` 里 `name !== 'game'` 时调用 `stopWinFx()`（离开牌桌要把视频收掉，避免盖在首页上）。

**`index.html`**：在 `js/table/effects.js` 之后引入 `win-fx.js`；所有 `?v=20261119j` 全量替换为 `?v=20261120a`。

**`css/panels.css`**：新增 `.win-fx` 系列样式
- `position: fixed; inset: 0; display: flex; align-items: center; justify-content: center;`
- 背景 `rgba(2,10,8,.62)` + 径向暗角；
- 视频 `width: min(92%, 780px); max-height: 84%; object-fit: contain; border-radius: 18px;`，外圈 1px 金色描边 + 金/红光晕，入场 `scale(.94) → 1` 淡入；
- 字幕：底部居中、金色、12.5px；
- 「跳过」：右下角胶囊按钮，`pointer-events: auto`。

### 4. 三屏转场

**`js/screens/nav.js`** `showScreen()` 末尾：
```js
var el = $(name);
el.classList.remove('screen-enter');
void el.offsetWidth;          // 强制回流，保证 class 重新挂上时动画能重放
el.classList.add('screen-enter');
setTimeout(function () { el.classList.remove('screen-enter'); }, 420);
```

**`css/base.css`**：
```css
#home.screen-enter, #lobby.screen-enter, #game.screen-enter {
    animation: screen-in .26s cubic-bezier(.2, .75, .3, 1) both;
}
@keyframes screen-in {
    from { opacity: 0; transform: translateY(8px) scale(.985); }
    to   { opacity: 1; transform: none; }
}
@media (prefers-reduced-motion: reduce) {
    #home.screen-enter, #lobby.screen-enter, #game.screen-enter { animation: none; }
}
```
- `transform` 只存在于动画期间（动画结束移除 class），不影响 `fitHandSize` 的布局测量。

### 5. 结算面板强化

**`js/screens/result.js`**
- 记录 `var wasHidden = $('overlay').classList.contains('hidden');`。
- `show($('overlay'))` 后：若 `wasHidden`，先 `remove('show')`、强制回流、再加 `'show'`，并在 700ms 后移除 `show`（防止每轮轮询重建节点时动画重放）。
- 自己胡牌且非整桌结束：给标题加 `win-stamp` class（`resultTitle.classList.toggle('win-stamp', mine.length > 0 && !over && !r.drawGame)`）。

**`css/panels.css`** 新增（都挂在 `.overlay.show` 下，只在首次弹出时生效）：
- `.result`：`rs-pop`（`scale(.92)` + 上移 12px → 1）。
- `.summary`：`rs-rise` 延迟 60ms。
- `.deltas .delta:nth-child(1..4)`：`rs-rise` 依次延迟 100/140/180/220ms。
- `.reveal-row:nth-child(1..4)`：依次延迟 160/210/260/310ms。
- `.reveal-row .tile`：`rs-flip`（`rotateY(-80deg)` → 0，`backface-visibility: hidden`）。
- `.delta.winner` / `.reveal-row.winner`：金色光晕脉冲一次。
- `#resultTitle.win-stamp`：`rs-stamp`（`scale(1.8)` + 大透明度 → 定住），配金色描边。

### 6. 首页 / 等待页 / 按钮细节

**`css/home.css`**
- `.seal`：金色高光 `shimmer` 每 6s 扫过一次（`background: linear-gradient` + `background-position` 动画）。
- `.mode-card`：hover / focus 时边框与内发光增强；`:active` 轻微下压。
- `.btn.gold`：hover 时金色扫光（`background-size: 200%` + `background-position` 动画）。
- `.home-bg`：已有背景图/渐变上加一层缓慢漂移的径向光斑（`radial-gradient` + `translate` 12s 循环），仅动 `transform/opacity`。

**`js/screens/lobby.js`** + **`css/lobby.css`**
- `renderLobby` 里：`$('btnReady').classList.toggle('pulse', !$('btnReady').disabled);`
- `.btn.gold.pulse`：呼吸光环（`box-shadow` 呼吸 1.8s 循环），准备后自动停。

**`css/modal.css`**
- 若现有弹窗没有入场动画：`.modal:not(.hidden) .modal-card { animation: modal-in .22s ease-out; }`，遮罩同步淡入；`prefers-reduced-motion` 下关闭。

### 7. 涉及文件清单

| 文件 | 改动 |
|---|---|
| `assets/fx/win-s/a/b/c.mp4` | 新增（AI 生成） |
| `android/app/build.gradle` | `noCompress` 加 `mp4` |
| `java/.../server/LocalServer.java` | mp4 MIME + 固定长度响应 |
| `assets/js/table/win-fx.js` | 新增：选档、播放、跳过、兜底 |
| `assets/js/views/result.js` | 新增 `#winFx` 视频层 |
| `assets/js/screens/result.js` | 接入大片门禁、结算入场触发 |
| `assets/js/screens/app-back.js` | 视频期间返回 = 跳过 |
| `assets/js/screens/nav.js` | 屏幕转场、离开牌桌停视频 |
| `assets/js/screens/lobby.js` | 准备按钮脉冲 |
| `assets/js/main.js` | 空格守卫加视频层 |
| `assets/js/core/util.js` | `S.winFxSig` |
| `assets/css/panels.css` | 视频层 + 结算动画 |
| `assets/css/base.css` | 转场 keyframes |
| `assets/css/home.css` | 牌匾/卡片/按钮动效 |
| `assets/css/lobby.css` | 准备脉冲 |
| `assets/css/modal.css` | 弹窗入场（如缺） |
| `assets/index.html` | 引入脚本 + 版本戳 `20261120a` |

---

## 四、Assumptions & Decisions

1. **任何人胡牌都播**（用户已确认），每手只播一次；荒庄不播。
2. **只展示分数最高的那一家牌型**；并列取第一个；字幕只写牌型，不写分数。
3. 视频静音（AI 短片无解说），保留现有「胡」语音报牌；BGM 不中断。
4. 视频 4 秒、可跳过、6 秒兜底；`play()` 失败/403/解码失败立即回退到原烟花 + 结算，不阻塞牌局。
5. 480p 而非 720p：包体和低端机解码优先；K 屏上略软但可接受。
6. 本轮只改 app 分支；master/miniapp 不动（代码可移植，视频素材再同步）。
7. 不碰引擎、算分、钱包、语音包、规则页。
8. 版本号 `versionName` 不变（仍 1.0.5），只升级资源版本戳。
9. 结算动画只在面板首次弹出时播一次（避免 300–400ms 轮询反复重放）。

---

## 五、Verification

1. **静态检查**：修改的 JS 逐个 `node --check`；Gradle `:app:assembleDebug --offline` 通过。
2. **视频链路**：
   - 安装后 `adb logcat -s WVConsole` 无 JS 报错；
   - 通过 DevTools 协议（与上轮相同做法）调用 `playWinFx({winner:{name:'测试',types:['清一色'],score:10},src:'/fx/win-a.mp4'})`，确认视频能自动播放、字幕正确、跳过按钮可用、结束后结算面板出现；
   - 请求 `curl http://127.0.0.1:8888/fx/win-a.mp4`（`adb forward`）确认 `Content-Type: video/mp4` 且带 `Content-Length`。
3. **真实流程**：用手牌/注入 FINISHED 视图两种方式验证：自己胡、电脑胡都播且只播一次；荒庄不播；视频期间按返回 = 跳过，再按返回才弹「退出牌局」。
4. **转场/结算**：首页→等待→牌桌各切 2 次，确认转场不闪白、不抖动、手牌尺寸不变；结算面板错峰动画只播一次，点「继续下一局」后下一局正常。
5. **回归**：返回键矩阵、崩溃恢复、前后台、战绩、语音报牌、钱包/借分各点一遍。
6. **性能/包体**：记录 APK 体积变化；真机看视频播放是否卡顿，必要时把对应档位降到 480p 或减到 3 段。
7. 全部通过后**不自动提交**，等用户确认再 commit / push。
