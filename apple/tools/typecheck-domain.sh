#!/usr/bin/env bash
# 青岛麻将 · iOS · Linux 侧类型检查
#
# 用途：在没有 macOS 开发机的机器上（WSL / Linux 容器 / Linux CI），
# 用一个真 Swift 编译器把「只依赖 Foundation」的那些层编一遍，先把类型错误抓出来。
# 苹果独有框架（CryptoKit / Security / Network / Darwin / UIKit）在这边不存在，
# 所以对用到它们的那 4 个文件用 apple/tools/swift-check/shims.swift 里的替身顶上。
#
# 用法：
#   ./apple/tools/typecheck-domain.sh                 # 全部检查（规则 + 引擎 + 房间 + 接口）
#   ./apple/tools/typecheck-domain.sh rule            # 只跑规则层 + 基准对账
#   SWIFTC=/opt/swift/usr/bin/swiftc ./apple/tools/typecheck-domain.sh
#
# 注意：这不是「能出包」的证明——UIKit / WebKit / WKWebView 那一层只有 macOS 能编。

set -uo pipefail

ROOT=$(cd "$(dirname "$0")/../.." && pwd)
APPLE="$ROOT/apple"
SHIMS="$APPLE/tools/swift-check/shims.swift"
SWIFTC=${SWIFTC:-$(command -v swiftc || echo /opt/swift/usr/bin/swiftc)}
OUT=${OUT:-/tmp/mj-swiftcheck}
MODE=${1:-all}

if [ ! -x "$SWIFTC" ]; then
  echo "找不到 swiftc。Linux 上装法见 apple/tools/swift-check/README.md" >&2
  exit 2
fi

mkdir -p "$OUT"

rule_files=("$APPLE"/Majiang/Rule/*.swift)
engine_files=("$APPLE"/Majiang/Engine/*.swift "$APPLE"/Majiang/Engine/AI/*.swift)
room_files=("$APPLE"/Majiang/Room/LedgerKey.swift \
            "$APPLE"/Majiang/Room/ScoreArchive.swift \
            "$APPLE"/Majiang/Room/Room.swift \
            "$APPLE"/Majiang/Room/GameView.swift \
            "$APPLE"/Majiang/Room/PlayStats.swift)
api_files=("$APPLE"/Majiang/Server/GameService.swift \
           "$APPLE"/Majiang/Server/ViewDigest.swift \
           "$APPLE"/Majiang/Server/ApiRouter.swift \
           "$APPLE"/Majiang/Server/LanHost.swift \
           "$APPLE"/Majiang/DeviceIdentity.swift \
           "$APPLE"/Majiang/Log.swift \
           "$APPLE"/Majiang/GameRuntime.swift)

fail=0

# 1) 规则层：编译 + 跑 Java 基准对账（这一步和 CI 上那条完全一样）
echo "== 规则层：编译 + 基准对账 =="
if "$SWIFTC" -O -module-name RuleCheck "${rule_files[@]}" "$APPLE/Tests/RuleCheck/main.swift" -o "$OUT/rulecheck" 2>"$OUT/rule-err.txt"; then
  if "$OUT/rulecheck" "$APPLE/Tests/fixtures.json"; then
    :
  else
    echo "基准对账失败" >&2
    fail=1
  fi
else
  echo "规则层编译失败：" >&2
  grep -E 'error:' "$OUT/rule-err.txt" | head -40 >&2
  fail=1
fi

[ "$MODE" = "rule" ] && exit $fail

# 2) 引擎层
echo "== 引擎层：类型检查 =="
if ! "$SWIFTC" -typecheck -module-name Majiang "${rule_files[@]}" "${engine_files[@]}" 2>"$OUT/engine-err.txt"; then
  echo "引擎层类型错误：" >&2
  grep -E 'error:' "$OUT/engine-err.txt" | head -40 >&2
  fail=1
fi

# 3) 房间层 + 接口层（用到苹果框架的 4 个文件由替身顶上）
echo "== 房间层 / 接口层：类型检查（含替身） =="
if ! "$SWIFTC" -typecheck -module-name Majiang \
      "${rule_files[@]}" "${engine_files[@]}" "${room_files[@]}" "${api_files[@]}" "$SHIMS" \
      2>"$OUT/domain-err.txt"; then
  echo "房间层 / 接口层类型错误：" >&2
  grep -E 'error:' "$OUT/domain-err.txt" | head -60 >&2
  fail=1
fi

if [ "$fail" -eq 0 ]; then
  echo "全部通过：规则层对账 OK，引擎层 / 房间层 / 接口层类型检查无错。"
fi

# 4) 壳层只能过语法：UIKit / WebKit / Network / Darwin 在 Linux 上没有定义，
#    但 swiftc -parse 只走词法+语法分析，不看模块能不能找到，所以能抓漏括号、
#    少逗号、字符串没闭合、修饰符写错这类纯语法错。
echo "== 壳层：语法解析（只能查语法，查不到类型/模块） =="
shell_files=("$APPLE"/Majiang/LocalHTTPServer.swift \
             "$APPLE"/Majiang/Server/WsServer.swift \
             "$APPLE"/Majiang/Server/LanBroadcaster.swift \
             "$APPLE"/Majiang/LanScanner.swift \
             "$APPLE"/Majiang/Room/SecureJsonFile.swift \
             "$APPLE"/Majiang/WebViewController.swift \
             "$APPLE"/Majiang/NativeBridge.swift \
             "$APPLE"/Majiang/AppDelegate.swift \
             "$APPLE"/Majiang/SceneDelegate.swift \
             "$APPLE"/Majiang/QRScanner.swift)
if ! "$SWIFTC" -parse "${shell_files[@]}" 2>"$OUT/shell-err.txt"; then
  echo "壳层语法错误：" >&2
  grep -E ': error:' "$OUT/shell-err.txt" | head -40 >&2
  fail=1
fi

if [ "$fail" -eq 0 ]; then
  echo "结论：语法和类型都没抓到问题。这仍然不是「iPhone 能装」的证明——"
  echo "壳层的类型、布局、相机、Keychain、WKWebView 时序只能在 macOS / 真机上验。"
fi
exit $fail
