#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""下发字段自检（O-34）。

背景：服务端用 `Map<String,Object>` 手写 JSON，前端用 `view.xxx` 直接读。
两边都没有类型约束，字段名写错、服务端删了字段前端还在读、服务端加了字段前端
没人用——这三种都只能靠人眼，线上才会暴雷（历史上「数据链断」那批 bug 就是这个成因）。

这个脚本做静态比对：
1. 从 GameView.java / ApiRouter.java 抽出每个容器变量（view / pv / data / ...）实际下发的字段；
2. 从前端 js 抽出 `view.<字段>` 的读取点；
3. 双向比对，报「前端读了服务端没给」和「服务端给了前端从没读」。

用法：
    python scripts/check_api_fields.py            # 只检查，有问题退出码 1
    python scripts/check_api_fields.py --write    # 检查并刷新 docs/api-fields.md 清单

只做静态文本比对，不跑构建；改完服务端字段务必跑一次。
"""
import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JAVA_DIR = ROOT / "android" / "app" / "src" / "main" / "java" / "com" / "majiang" / "app"
GAME_VIEW = JAVA_DIR / "majiang" / "room" / "GameView.java"
API_ROUTER = JAVA_DIR / "server" / "ApiRouter.java"
JS_DIR = ROOT / "android" / "app" / "src" / "main" / "assets" / "js"
DOC = ROOT / "docs" / "api-fields.md"

# recv.put("key", ...)：只认字符串字面量键，忽略动态拼出来的
PUT_RE = re.compile(r'(?<![\w.])(\w+)\.put\(\s*"([^"]+)"')
# 前端 view.xxx 读取；排除 view.xxx( 这种方法调用
VIEW_READ_RE = re.compile(r'(?<![\w$.])view\.([A-Za-z_]\w*)(?!\s*\()')

# state 响应外层包装由 ApiRouter 的 data 下发，前端也从 view 上读，两边都算数
DATA_RECV = {"data", "res", "out"}

# BUG-110：服务端下发、前端暂时不读，但确认要留着的字段 —— 登记用途，不再算「死字段」。
# 只登记「确实有用、以后要接」的；纯重复的直接从 GameView 删掉，不要往这里塞。
RESERVED = {
    "dealerDice": "庄家两粒骰子的点数 a/b/total：开局动画与战绩回放要用（桌上现在读 rolls）",
    "roundIndex": "第几局（0 起）：战绩排版与局名计算预留（现在读 handName/roundWind）",
    "waitingSeats": "本局还在等几个座出牌：观战与「等谁」提示预留（现在读 remainingSeconds）",
}


def java_groups(path: Path) -> dict:
    """返回 {接收者变量: {字段: [行号...]}}"""
    groups: dict = {}
    if not path.exists():
        return groups
    for no, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        for m in PUT_RE.finditer(line):
            recv, key = m.group(1), m.group(2)
            groups.setdefault(recv, {}).setdefault(key, []).append(no)
    return groups


def js_view_reads() -> dict:
    """返回 {字段: [文件:行...]}"""
    reads: dict = {}
    if not JS_DIR.exists():
        return reads
    for p in sorted(JS_DIR.rglob("*.js")):
        text = p.read_text(encoding="utf-8", errors="ignore")
        rel = p.relative_to(ROOT).as_posix()
        for no, line in enumerate(text.splitlines(), 1):
            # 跳过行注释：注释里提到字段名不算读取（曾经把说明文字当成读取误报过）
            code = re.sub(r"//.*$", "", line)
            for m in VIEW_READ_RE.finditer(code):
                reads.setdefault(m.group(1), []).append(f"{rel}:{no}")
    return reads


def build_report():
    game = java_groups(GAME_VIEW)
    router = java_groups(API_ROUTER)

    # ApiRouter 自己也往一个叫 view 的 Map 里塞字段（state 响应外层包装），必须一起算
    state_top = set(game.get("view", {})) | set(router.get("view", {}))
    extra_top = set()
    for recv in DATA_RECV:
        extra_top |= set(router.get(recv, {}))
    extra_top -= set(router.get("view", {}))
    served_from_view = state_top | extra_top

    reads = js_view_reads()

    # `view.__xxx` 是前端自己的内部标记（双下划线约定），不是服务端字段
    missing = sorted(k for k in reads if k not in served_from_view and not k.startswith("__"))
    unused = sorted(k for k in state_top if k not in reads and k not in RESERVED)  # 服务端给了、前端没读、也没登记
    return game, router, state_top, extra_top, reads, missing, unused


def write_doc(game, router, state_top, extra_top, reads):
    DOC.parent.mkdir(parents=True, exist_ok=True)
    lines = ["# 下发字段清单（自动生成，勿手改）", "",
             "由 `scripts/check_api_fields.py --write` 从 `GameView.java` / `ApiRouter.java` 的实际",
             "`put(...)` 调用抽取。改了下发字段就重跑一次，别手工补。", "",
             f"- `view` 顶层字段（GameView）：{len(state_top)} 个",
             f"- state 外层包装字段（ApiRouter data）：{len(extra_top)} 个",
             f"- 前端 `view.xxx` 读取：{len(reads)} 个字段", ""]

    def table(title, keys):
        lines.extend([f"## {title}", "", "| 字段 | 前端读取处 |", "| --- | --- |"])
        for k in sorted(keys):
            where = reads.get(k)
            cell = f"{len(where)} 处（{where[0]}）" if where else "**无人读取**"
            lines.append(f"| `{k}` | {cell} |")
        lines.append("")

    table("状态顶层字段（GameView view.put）", state_top)
    table("state 外层包装字段（ApiRouter data.put）", extra_top)

    lines.append("## 其余容器字段")
    lines.append("")
    lines.append("嵌套结构（players / result / settings / melds 等元素）按接收者变量分组，供人工核对。")
    lines.append("")
    for src_name, groups in (("GameView", game), ("ApiRouter", router)):
        lines.extend([f"### {src_name}", "", "| 容器变量 | 字段 |", "| --- | --- |"])
        for recv in sorted(groups):
            fields = "、".join(f"`{k}`" for k in sorted(groups[recv]))
            lines.append(f"| `{recv}` | {fields} |")
        lines.append("")

    DOC.write_text("\n".join(lines), encoding="utf-8")
    return DOC


def main() -> int:
    ap = argparse.ArgumentParser(description="服务端下发字段与前端读取的静态自检")
    ap.add_argument("--write", action="store_true", help="刷新 docs/api-fields.md")
    args = ap.parse_args()

    game, router, state_top, extra_top, reads, missing, unused = build_report()

    if not state_top:
        print("[FAIL] 没从 GameView.java 解析到任何字段，路径或格式变了，先修脚本")
        return 2

    print(f"GameView view 顶层字段 {len(state_top)} 个 / ApiRouter 包装字段 {len(extra_top)} 个 / 前端读取 {len(reads)} 个")

    if missing:
        print(f"\n[FAIL] 前端读了但服务端没下发（{len(missing)} 个），这些读到的永远是 undefined：")
        for k in missing:
            where = reads[k]
            print(f"  - view.{k}  ← {where[0]}" + (f" 等 {len(where)} 处" if len(where) > 1 else ""))

    if unused:
        print(f"\n[HINT] 服务端下发但前端一次没读（{len(unused)} 个），确认是不是死字段：")
        print("  " + ", ".join(unused))

    stale = sorted(k for k in RESERVED if k not in state_top)
    if stale:
        print(f"\n[FAIL] 以下字段登记为备用，但服务端已经不下发了（{len(stale)} 个）：")
        print("  " + ", ".join(stale))

    if RESERVED:
        print(f"\n[OK] 已登记为备用（{len(RESERVED)} 个）：")
        for k in sorted(RESERVED):
            print(f"  - {k}：{RESERVED[k]}")

    if args.write:
        p = write_doc(game, router, state_top, extra_top, reads)
        print(f"\n清单已写入 {p.relative_to(ROOT).as_posix()}")

    if missing or stale:
        return 1
    print("\n下发字段自检通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
