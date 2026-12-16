# iPhone 版截图（2026-12-15 · iOS 2.1.11）

这里的 png 都是模拟器上真跑出来的画面，不是设计稿。流水线见
`.github/workflows/ios-sim-smoke.yml`：`macos-15` runner 自带 Xcode 编模拟器版 →
`simctl install/launch` → 按 `-mjTour <步骤>` 走真实点击路径 → `simctl io screenshot`。

本轮两档机型各跑了一遍，都是 success：

| 机型 | 视口 | 运行号 | artifact |
| --- | --- | --- | --- |
| iPhone SE (3rd) | 667×375 pt · dpr2 | `49525433900` | `sim-smoke-63` |
| iPhone 16 Pro | 874×402 pt · dpr3 | `49529256736` | `sim-smoke-64` |

> 单张 1~3.5MB，整个目录约 95MB，只留在本地工作目录，没有入 git（本目录 `.gitignore`
> 只放行本文件）。要历史画面用下面的复跑命令重新拍，artifacts 在 GitHub 上留 14 天。

## 怎么拍的

- App 锁横屏。原始帧是竖的（750×1334 / 1206×2622），已按 270° 转正（`Rotate270FlipNone`，
  用 `Rotate90` 会上下颠倒）。
- 左右两侧的黑块是灵动岛和圆角，底部那条是 home indicator 区 —— 真机同样位置，不是遮挡 bug。
- 截图改成「空帧自动重拍」：正常一帧 2~4MB，小于 300KB 就等两秒重拍（最多三次），
  单枪 20 秒没截完直接掐掉重来。

## 2.1.11 这轮修了什么（两档机型都已验收）

| 文件 | 页面 | 之前 | 现在 |
| --- | --- | --- | --- |
| `*_首页.png` | 首页（667 才有问题） | 667 上三张卡被顶出屏，按钮只剩半截 | 三卡完整，底部留约 10pt；「扫二维码加入」压成一行小字 |
| `*_房间等待-联机.png` `*_房间等待-单机.png` | 房间等待 | 667 下排座位被切半、「叉出去」压名字、底栏被盖 | 四个座位全在屏内，底栏不叠压 |
| `*_设置-玩家.png` | 设置 › 玩家 | 667 昵称行折成三行 | 昵称+改昵称一行，称号+换头像一行，说明完整 |
| `*_设置-规则.png` | 设置 › 规则 | 667「低级/中级/高级」竖排成了「低/级」 | 三档一行排开 |
| `*_最近战绩.png` | 最近战绩 | 副标题看着像被切一半 | 提亮 + 加投影后清晰可读（本来就没裁切，是对比度问题） |
| `*_牌桌.png` | 牌桌 | 「N 秒后自动替你打」骑在「轮到你出牌/Ns」上 | 独立成胶囊，排在吃碰杠按钮上方 |

## 还看得见、但不打算再动的

1. 设置里长内容的页（规则、玩家、声音）第二屏要往下滑才看得全 —— 爸爸已经确认「可以滑动」，
   没有为了塞下全部去压字号。底部那条 40px 渐隐就是滚动提示，不是被切。
2. 牌桌左上那排「可扭的牌」跟「南 小豆子」头像挨得近，实测有 10pt 间隙，不重叠。
3. 弹窗右下角会露出背景里版本号的尾字符（`…11`），是装饰层透过半透明卡片的正常现象。
4. 首页背景照片右上那块米色高光会把「出牌 15 秒」「电脑 · 中级」两颗 chip 洗白 ——
   2.1.12 起照安卓原样，不再单独压暗 chip（安卓端同视口截图同样如此），照片没换。

## 旧图说明

- `2026-12-11_*_横屏.png`（12 张）是 iPhone 16 Pro 上 2.0.x 时代的记录，只作历史底片保留。
- `2026-12-11_iPhone8横屏_*_通过.png`（2 张）是 2.0.x 已经过的两页。
- 上一版标了 `_待修` 的 4 张（房间等待、房间等待-单机、牌桌、战绩）对应的问题 2.1.11 已全修，
  按「解决的可删」口径删掉了。

## 复跑

```powershell
# 1. 确保本地隧道在跑（github.com 直连会断）
Start-Process -FilePath node -ArgumentList "apple/tools/github/gh-tunnel.js" -WindowStyle Hidden
$env:HTTPS_PROXY="http://127.0.0.1:18080"

# 2. 触发流水线。不传 simulator 就是大屏那台；传 SE3 走 667 小屏
gh workflow run ios-sim-smoke.yml --repo cj5586/majiang-app --ref app
gh workflow run ios-sim-smoke.yml --repo cj5586/majiang-app --ref app -f "simulator=iPhone SE (3rd generation)"

# 3. 产物是 sim-smoke-<run_number>.zip，里面 sim-out/ 有全部 png 和 app.log
```

免费 macOS runner 并发只有 1，连着推两次后触发的那轮会把前一轮 cancel 成 `smoke cancelled`，
要两档都看就隔开跑、或者手动再补一次 `workflow run`。排队 1~15 分钟不等。