# 免费 Apple ID 装到真机（7 天重签）

爸爸 2026-12-09 选的路：**不办 99 美元账号，用免费 Apple ID 侧载**。
代价写在最前面：**装上去能玩 7 天，第 8 天打不开，必须重签一次**。数据不丢。

---

## 一、整条链路长什么样

```
GitHub Actions（macos-14 免费机时）
        ↓  编出未签名的 .app，打成 Majiang-unsigned.ipa
下载 artifact
        ↓
Windows 上的 Sideloadly
        ↓  用你的免费 Apple ID 现签，签名有效期 7 天
iPhone（USB 连电脑）
        ↓
设置 → 通用 → VPN 与设备管理 → 信任
        ↓
能玩了。第 8 天重复「下载 ipa + Sideloadly 重签」这两步
```

三个卡点只有第一个需要动手准备：**免费账号不能自动签，必须一台连着 iPhone 的电脑 + 你的 Apple ID 密码**。
（想彻底甩掉手工，见第六节的 AltStore。）

---

## 二、第一次装：Windows 侧准备

1. **装 Apple 驱动**（不装 Sideloadly 找不到设备）
   - 微软商店搜 **Apple Devices** 装上；或者装 iTunes（Apple 官网 Windows 版）。
   - 装完插上 iPhone，iPhone 上点「信任这台电脑」。
2. **下载 Sideloadly**：<https://sideloadly.io/>，Windows 版，装上。
3. **iPhone 上开开发者模式**（iOS 16 及以上必须有）
   - 先插线连上电脑、打开 Sideloadly（这个开关要"设备被识别过"才会出现）。
   - 设置 → 隐私与安全性 → **开发者模式** → 打开 → 按提示**重启手机** → 开机后再确认一次。
4. **准备 Apple ID**：就是你平时登 App Store 的那个免费账号，不需要付费。开了两步验证也没关系，
   Sideloadly 会弹一个输入 6 位验证码的框。

## 三、第一次装：签名与安装

1. 打开 Sideloadly，USB 连上 iPhone（手机解锁、点信任）。
2. 把 `Majiang-unsigned.ipa` 拖进 Sideloadly 的 IPA 框（或点 IPA 图标选文件）。
3. `Apple ID` 填账号，密码填密码。**不要**勾 "Use app-specific password"（免费账号用普通密码 + 验证码更省事）。
4. 点 **Start**。第一次会看到它在建证书、注册 App ID，大概 1～3 分钟。
5. 装完手机会自己重启 SpringBoard，桌面上出现「青岛麻将」。
6. **还打不开**，先去信任证书：设置 → 通用 → **VPN 与设备管理** → 开发者 App →
   点 `Apple Development: 你的邮箱` → **信任**。
7. 打开 App。第一次会要「本地网络」权限（联机找房间用），允许。

## 四、第 8 天：重签（唯一的重复劳动）

免费签名 7 天到期后，点图标会提示「无法验证 App」或直接闪退。

**重签步骤和第一次一模一样**，只有一点必须守住：

> **ipa 的 Bundle ID 不能变**（`com.cj5586.majiang`），否则会装成另一个 App，
> 之前的积分、胜率、牌局记录全在新 App 里看不到。

覆盖安装后 `Documents`（积分账本、胜率、历史）和 Keychain 都在，接着打就行。
建议在手机日历里给自己设个 6 天后的提醒，别等打不开了才想起。

## 五、免费账号的硬限制（撞上会报错，先知道）

| 限制 | 数值 | 撞上了会怎样 |
| --- | --- | --- |
| 签名有效期 | **7 天** | 打不开，重签即可 |
| 同时装的 App | **3 个** | 要装第 4 个得先删一个 |
| 每 7 天能注册的 App ID | **10 个** | 报 "maximum App ID limit"，等 7 天；别反复改 Bundle ID |
| 证书 | 每个 Apple ID 同时 2 张开发证书 | 报 "maximum certificates"，去 developer.apple.com 删旧证书 |
| 设备数 | 免费账号限 3 台 | 换手机要删旧的 |

因为 10 个 App ID / 7 天这条，**不要**为了"试试"反复改 `PRODUCT_BUNDLE_IDENTIFIER`。
真要改，改一次就固定下来。

## 六、想连"重签"都不用手动：AltStore（可选）

[AltStore](https://altstore.io/) 用同一个免费 Apple ID，但它会在电脑上跑一个常驻小服务（AltServer），
手机和电脑同一 Wi-Fi 时**自动每 7 天后台重签**。代价是电脑得常开、每次续签要同一网络。

适合：真机长期自测一个月以上。
不适合：电脑经常关、或者只是"先玩两天看看"。

## 七、常见报错对着看

| 报错 | 原因 | 怎么办 |
| --- | --- | --- |
| `Unable to install "Majiang"` + `The application does not have a valid signature` | ipa 是签名过的旧包 / 或者拖的是 .app | 用 Action 产的 `Majiang-unsigned.ipa` 原包，别自己解压再压 |
| `Provisioning profile doesn't support the ... capability` | 工程里加了要付费账号的能力（App Groups / Push / iCloud） | 本工程**故意一个 entitlements 都没写**，正常不会碰到 |
| `The maximum number of apps for free development profiles has been reached` | 3 个上限 | 删掉旧 App，或在 设置→通用→VPN与设备管理 里删掉旧描述文件 |
| `Your device is not supported` / 装完图标灰 | iOS 版本低于 15.0 | 工程部署目标是 15.0，老机子装不上 |
| 打开了但白屏 | 前端资源没打进去 | 看 CI 里「前端副本一致性」那一步是不是红的 |
| 打开就闪退 | 证书没信任 / 签名过期 | 先信任描述文件；再看是不是第 8 天了 |
| 联机找不到房间 | 本地网络权限被拒 | 设置里把「本地网络」打开；再确认两台在同一 Wi-Fi、没有被路由器 AP 隔离 |

## 八、什么时候必须上 99 美元账号

- 想让测试同事**不用每周插线重签**；
- 想走 **TestFlight** 发内测；
- 想真正**上架卖**（这就是买断版的商业模型：App Store 一次性付费下载）。

在此之前，免费账号 + 上面这套流程足够把功能在真机上验一圈。
