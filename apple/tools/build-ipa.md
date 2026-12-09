# 怎么弄出一个 iPhone 能装的包

先说结论：**在 Windows 上编不出来**。iOS 的编译器、SDK、签名工具（codesign / ldid 那一套正经流程）
只在 macOS 的 Xcode 里；Apple 也没给 Windows 留口子。Linux 上那些交叉编译玩具（xtool 之类）
要自己挂 Apple 的 SDK、签不了名，装不到真机上，不建议在这条路上耗。

所以只有两条真路：**云端 macOS 帮你编** 或者 **借/租一台 Mac**。编出来之后，
Windows 上用 Sideloadly 拿免费 Apple ID 重签，就能装进 iPhone。

---

## 路线 A：GitHub Actions 出未签名 ipa（0 成本，推荐先试）

仓库自带的 workflow 是 `.github/workflows/ios-build.yml`，push 上去点一下就跑。

1. 在 GitHub 建一个空仓库（私有就行，免费额度每月 2000 分钟，macOS 按 10 倍折算 = 200 分钟，
   一次构建约 3~5 分钟，够跑几十次）。
2. 本地加远端并推上去（当前代码在 Gitee 的 `app` 分支，推到 GitHub 的 `main`）：

   ```powershell
   cd D:\project\majiang-app
   git remote add github https://github.com/<你的账号>/majiang.git
   git push github app:main
   ```

3. 打开 GitHub 仓库 → **Actions** → 左边选 `iOS Build` → 右边 **Run workflow**。
4. 等 3~5 分钟，进这次运行的页面，最下面 **Artifacts** 下载：
   - `Majiang-unsigned-ipa` → 解压得到 `Majiang-unsigned.ipa`
   - `build-log` → 编译日志（**失败了先看这个**）

> 第一次跑大概率会挂：这套 Xcode 工程是手写的 pbxproj，Swift 代码一次都没编译过。
> 报错信息贴给我，我照着改，一般两三轮就能过。

---

## 路线 B：借/租一台 Mac（最快见真机，也最稳）

有 Mac 就跳过 CI 这一层，直接出**已签名**的包，甚至插上数据线就能 Run。

```bash
cd apple
xcodebuild -project Majiang.xcodeproj -scheme Majiang \
  -configuration Debug -destination 'generic/platform=iOS' \
  -allowProvisioningUpdates build
```

或者干脆双击 `Majiang.xcodeproj`，Signing 里选自己的 Apple ID（免费账号即可），
选中 iPhone 点 Run —— 这是调试体验最好的一条。

租的话按小时计费的那几家（MacinCloud、Scaleway Apple silicon）都行，
注意云 Mac 通常**插不了你的手机**，所以还是走「云上编 ipa → 下载 → Windows 侧载」这套。

---

## 装进 iPhone：Windows + Sideloadly（免费 Apple ID）

1. 装 [iTunes for Windows](https://www.apple.com/itunes/download/standalone)（不能是 Microsoft Store 版，
   Sideloadly 要它带的 Apple 移动设备驱动）；或者装 Microsoft Store 的「Apple 设备」。
2. 数据线连 iPhone，手机上点「信任此电脑」。
3. 装 [Sideloadly](https://sideloadly.io/)，把 `Majiang-unsigned.ipa` 拖进去。
4. Apple ID 那栏填自己的免费账号 → **Start**。它会自己申请证书、写描述文件、重签、装机。
5. 手机上如果打不开，去 **设置 → 通用 → VPN 与设备管理**，找到你的 Apple ID 点「信任」。

### 免费账号的四条硬限制（躲不掉）

- **7 天过期**：到期 App 打不开，重跑一遍 Sideloadly 就行。
- **最多 3 个 App**、**最多 3 台设备**，超了要等或删旧的。
- **不能开推送 / iCloud / App Groups** 这类 capability —— 我们没用到，不影响。
- Bundle ID 必须唯一，Sideloadly 会自动加后缀，不用管。

---

## 真机上先验什么

首页、大厅、设置、规则/日志、牌桌 UI、横竖屏、刘海安全区、页面缩放、点按手感 —— 这些现在就能看。

**开局会失败**：单机/开房要牌局引擎，iOS 侧还没移植，点了会弹「iOS 版牌局服务尚未接入」。
语音已经转成 m4a（见 README 第七节），牌桌上的音效、背景音乐、赢牌那句都能响。

---

## 出包前的两条自检

媒体格式一旦混进 `.ogg` / `.mp3`，iPhone 上是静音的，而这类问题在真机上最难被发现。
所以出包前固定跑一次：

```powershell
cd D:\project\majiang-app
pwsh -File apple\tools\sync-www.ps1 -RequireCleanMedia
```

- `-RequireCleanMedia`：`apple/www` 里只要还有 `.ogg` / `.mp3` 就**直接报错退出**，不会静默放过；
- 同步完顺手看它最后报的两段：`安卓有、iOS 还缺` 与 `iOS 有、安卓当前源里没有`，
  前者是没搬过来的，后者是安卓删过但 iOS 还留着的残留；
- 真有音频没转，跑 `pwsh -File apple\tools\convert-media.ps1` 补，脚本会自己把源文件删掉。

CI 里同一步已经接上（`.github/workflows/ios-build.yml` 的「媒体自检」步骤），
没过就直接红，不会出一个静音的包。

---

## 报错对照

| 现象 | 原因 | 处理 |
| --- | --- | --- |
| CI 报 `Build input file cannot be found` | 资源引用路径和磁盘不一致 | 已经修过一次（`www` 引用的分组），再出就是别的新文件 |
| CI 报 Swift 语法/类型错误 | 手写代码没编译过 | 把 `build-log` 里 `error:` 那几行贴出来 |
| Sideloadly 报 `Invalid IPA` | zip 结构不对 | 必须 `Payload/Majiang.app` 这一层，workflow 已按这个打 |
| Sideloadly 报 `maximum App IDs` | 免费账号 3 个 App 名额满了 | 删掉不用的旧 App / 等 7 天 |
| 装上了但闪退 | 签名或架构不对 | 看 Xcode → Window → Devices 的崩溃日志，或手机「设置 → 隐私 → 分析与改进」 |
| 手机打不开 App | 没信任开发者 | 设置 → 通用 → VPN 与设备管理 → 信任 |
