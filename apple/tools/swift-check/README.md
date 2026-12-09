# Linux 侧类型检查（没有 Mac 也能先编一遍）

iOS 壳层（`UIKit` / `WebKit` / `Network`）只能在 macOS 上编，但**真正复杂的那四层只依赖 Foundation**：

| 层 | 文件 | Linux 能不能真编 |
| --- | --- | --- |
| 规则 | `Majiang/Rule/*.swift`（6） | ✅ 能编，还能跑 `Tests/fixtures.json` 对账 |
| 引擎 | `Majiang/Engine/*.swift` + `Engine/AI/*.swift`（24） | ✅ 能编 |
| 房间 | `Majiang/Room/*.swift`（含 SecureJsonFile 替身） | ✅ 能编 |
| 接口 | `Server/ApiRouter`、`GameService`、`ViewDigest`、`LanHost`、`GameRuntime` 等 | ✅ 能编 |
| 壳 | `AppDelegate`、`WebViewController`、`NativeBridge`、`QRScanner`、`LocalHTTPServer`、`WsServer`、`LanBroadcaster`、`SecureJsonFile`、`LanScanner` | ⚠️ 只能 `swiftc -parse` 查语法（漏括号、少逗号、字符串没闭合）；类型和模块只能在 macOS 上编 |

## 怎么跑

```bash
# 只跑规则层（编译 + 123 项 Java 基准对账）
bash apple/tools/typecheck-domain.sh rule

# 全部：规则 + 引擎 + 房间 + 接口
bash apple/tools/typecheck-domain.sh all

# 指定编译器（默认找 PATH 里的 swiftc）
SWIFTC=/opt/swift/usr/bin/swiftc bash apple/tools/typecheck-domain.sh all
```

## 工具链怎么来的（Windows 这台开发机的做法）

Windows 本身没有 Xcode，但 WSL 里有官方 Linux 版 Swift：

```powershell
wsl -d Ubuntu-22.04 -u root -e bash -lc "apt-get install -y binutils libc6-dev libcurl4-openssl-dev libedit2 libxml2 libsqlite3-0 zlib1g-dev libpython3.10 gcc"
wsl -d Ubuntu-22.04 -u root -e bash -lc "cd /opt && curl -sL -o swift.tar.gz https://download.swift.org/swift-6.2.3-release/ubuntu2204/swift-6.2.3-RELEASE/swift-6.2.3-RELEASE-ubuntu22.04.tar.gz && mkdir -p swift && tar xzf swift.tar.gz -C swift --strip-components=1"
```

装完 `/opt/swift/usr/bin/swiftc --version` 应该是 `Swift version 6.2.3`。
（Linux 容器里更简单：`docker run --rm -v $PWD:/w -w /w swift:6.2 bash apple/tools/typecheck-domain.sh all`）

## `shims.swift` 是什么

`shims.swift` 里放了 5 个「同名同签名、行为退化」的替身，专门顶掉用到苹果独有框架的文件：

| 替身 | 顶掉谁 | 为什么 |
| --- | --- | --- |
| `SecureJsonFile` | `Room/SecureJsonFile.swift` | 用 CryptoKit + Security（Keychain 存 HMAC 密钥），Linux 没有 |
| `WsServer` / `WsClient` | `Server/WsServer.swift` | 用 Network.framework |
| `LanBroadcaster` | `Server/LanBroadcaster.swift` | 用 Darwin 的 socket / `SO_BROADCAST` |
| `LanScanner` | `Majiang/LanScanner.swift` | `sa_len` / `sin_len` 是达尔文专有字段 |
| `LocalHTTPServer` | `Majiang/LocalHTTPServer.swift` | 用 Network.framework |

**只给检查脚本用**：这些文件不进 Xcode 工程、不随包发布；真机上跑的还是正本。

## 边界（别误解这套检查）

- 它不是「iPhone 能装」的证明：Marshalling、UIKit 布局、WKWebView 行为、Keychain、相机，全都得真机或 macOS 上验。
- 它抓的是类型层面的错：签名对不上、可选值没解、`let` 被改、`struct` / `class` 用反、枚举不穷尽。这批在盲写里占绝大多数。
- CI 里另有一条 `ios-domain-check.yml` 跑同一份脚本（`swift:6.2` 镜像，不占 macOS 机时）。
