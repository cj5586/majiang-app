# 截图归档（iPhone 模拟器实测）

## 拍摄环境

- 机器：GitHub Actions 的 `macos-15` runner，iPhone 16 Pro 模拟器（横屏，可视区 750×381pt，dpr 3）
- 方式：`.github/workflows/ios-sim-smoke.yml` 编模拟器版 → `simctl install` → `launch -mjTour <步骤>`
  （导览走的是玩家真实按钮路径：点首页按钮、切设置 tab、点准备、点骰子），定时截图
- 最新一轮成功取证：运行号 `48298548344`（artifact `sim-smoke-37`），11 页全部 success、无崩溃报告
- `simctl` 截出来是竖屏帧缓冲、内容躺倒，图已用 `RotateFlip(Rotate270FlipNone)` 转正

## 图清单

| 文件 | 拍的是什么 | 状态 |
| --- | --- | --- |
| `2026-12-09_首页_横屏.png` | 首页（规则的胶囊、三张入口卡、开始单机对局） | 见下方未解决第 2 条 |
| `2026-12-09_房间等待-联机_横屏.png` | 建房后的房间等待页（房号卡、四个座位、底部三个按钮） | 已修好：矮屏重叠、VIP0 都不见了 |
| `2026-12-09_设置-规则_横屏.png` | 设置 → 规则 tab（九宫格开关 + 出牌时限 + 电脑难度） | 见下方未解决第 1 条 |
| `2026-12-09_牌桌-抓牌中_横屏.png` | 单机开局后的牌桌（定庄完成、摇骰开门、正在抓牌 0/16） | 见下方未解决第 3 条 |

已解决并验证过的图（充值文案残留、设置页上下被切、顶部漏出注释文字、房间页矮屏重叠、
顶栏 VIP 角标）按要求已删，只留现状。

## 未解决 / 待你给意见

1. **设置 → 规则 tab 底部「电脑难度 低级/中级/高级」整行被卡片下沿切一半**。
   实测卡片可视区只有约 330pt，而规则 9 个开关 + 对局时限 + 电脑难度一共要 ~460pt，
   面板内部是可以滚的（底部已经加了一道渐隐提示）。要么接受「滑一下看」，
   要么我把规则页字号/行距在矮屏下再收一档，压进一屏 —— 你定。
2. **首页右上那块米色光斑压在「玩家 20 分」胶囊上**。它其实是 `.home-main::before`
   那颗直径 `min(760px,92vw)` 的呼吸光晕，横屏只有 381pt 高，光圈大头都露在屏外，
   只看见半圈压在胶囊上。安卓同样尺寸下也一样。要么关掉这层光晕，要么缩到 `min(420px,56vw)`。
3. **牌桌手牌还没验证到**。这张拍到的是「摇骰开门、抓牌中 0/16」，发牌和手牌要再等十几秒；
   我把导览延长到 45 秒、并每 2 秒点一次骰子按钮，等这一轮跑通再补一张有手牌的图。
   另外牌桌底部的「深色带」查清了是骰子弹窗的遮罩 `diceLayer`（`rgba(2,10,8,.85)`），不是 bug。

## 复跑

```bash
gh workflow run ios-sim-smoke.yml --repo cj5586/majiang-app --ref app
gh api repos/cj5586/majiang-app/actions/artifacts/<artifact_id>/zip   # 拿 sim-smoke-<run> 产物
```

> 注意：私有仓库的 macOS runner 消耗计费分钟，额度用完会直接 `X The job was not started
> because recent account payments have failed or your spending limit needs to be increased`，
> 此时需要提高 spending limit 或把仓库转公开。
