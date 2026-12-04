# -*- coding: utf-8 -*-
"""O-28：RULES.md 的番型加分列由 FanScore.java 生成，别手改。

为什么要有这个脚本：规则文档过期这事已经复发过很多次（清凤、四混、平度 8 都栽过），
以往只能靠人肉对着代码改表。现在分值只有一处来源——`majiang/rule/FanScore.java`——
这个脚本把文档表格的第二列按代码重写一遍，`--check` 只比不改，方便挂到构建/CI 上。

`android/app/build.gradle` 的 `releaseCheck`（每次 preBuild 都跑）已经内建了同一份比对，
所以正常发版不会漏；这个脚本的用处是「一键把表刷成代码的样子」和排查差异。

用法：
    python scripts/gen_rules_table.py            # 只检查，有差异退出码 1
    python scripts/gen_rules_table.py --check    # 同上
    python scripts/gen_rules_table.py --write    # 按代码重写 RULES.md 的加分列
"""
import io
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
FAN_JAVA = os.path.join(ROOT, "android", "app", "src", "main", "java",
                        "com", "majiang", "app", "majiang", "rule", "FanScore.java")
RULES_MD = os.path.join(ROOT, "android", "app", "src", "main", "assets", "RULES.md")


def load_fans():
    """从 FanScore.java 读 (番型名 -> 分值) 与底分"""
    src = io.open(FAN_JAVA, encoding="utf-8").read()
    pairs = re.findall(r'new Fan\("([^"]+)",\s*(-?\d+)\)', src)
    if not pairs:
        raise SystemExit("FanScore.java 里一个番型都没解析出来，检查常量写法")
    m = re.search(r"int BASE\s*=\s*(-?\d+)", src)
    base = int(m.group(1)) if m else -1
    return [(name, int(score)) for name, score in pairs], base


def split_row(line):
    """'| 清一色 | +10 | 万/条/筒 同一花色 |' -> ['清一色', '+10', '万/条/筒 同一花色']"""
    cells = [c.strip() for c in line.strip().strip("|").split("|")]
    return cells


def find_table(lines):
    """返回 (表头行号, 结束行号)，表头形如 '| 番型 | 加分 | 说明 |'"""
    start = None
    for i, ln in enumerate(lines):
        if ln.strip().startswith("| 番型"):
            start = i
            break
    if start is None:
        raise SystemExit("RULES.md 里没找到番型表（表头应为 '| 番型 | 加分 | 说明 |'）")
    end = start + 1
    while end < len(lines) and lines[end].strip().startswith("|"):
        end += 1
    return start, end


def wanted_cell(score, base):
    """文档里这一格该写什么：屁胡 0 分写「底分 N」，其余写 +N"""
    return "底分 %d" % base if score == 0 else "+%d" % score


def main(argv):
    write = "--write" in argv
    fans, base = load_fans()
    lines = io.open(RULES_MD, encoding="utf-8").read().splitlines()
    start, end = find_table(lines)

    header = lines[start]
    # 跳过分隔行（|---|）
    rows = []
    for i in range(start + 1, end):
        if re.match(r"^\|\s*-+", lines[i]):
            continue
        rows.append(i)

    doc = {}
    for i in rows:
        cells = split_row(lines[i])
        if cells and cells[0]:
            doc[cells[0]] = i

    problems = []
    for name, score in fans:
        if name not in doc:
            problems.append("文档缺「%s」（代码 %d 分）—— 请先手工补一行，说明写清打法和判定" % (name, score))
            continue
        i = doc[name]
        cells = split_row(lines[i])
        want = wanted_cell(score, base)
        if len(cells) < 2 or cells[1] != want:
            got = cells[1] if len(cells) >= 2 else "(空)"
            problems.append("「%s」文档写 %s，代码是 %s" % (name, got, want))
            if write:
                cells[1] = want
                lines[i] = "| " + " | ".join(cells) + " |"

    known = {name for name, _ in fans}
    for name in doc:
        if name not in known:
            problems.append("文档多出「%s」，FanScore.java 里没有" % name)

    if write and not problems:
        print("RULES.md 番型表已经是代码的样子（%d 项）" % len(fans))
        return 0
    if write:
        io.open(RULES_MD, "w", encoding="utf-8", newline="\n").write("\n".join(lines) + "\n")
        print("已按 FanScore.java 重写 RULES.md 番型加分列（%d 项，改了 %d 处）"
              % (len(fans), len([p for p in problems if "文档写" in p])))
        rest = [p for p in problems if "文档写" not in p]
        for p in rest:
            print("  待人工：" + p)
        return 1 if rest else 0

    if problems:
        print("番型表与 FanScore.java 不一致：")
        for p in problems:
            print("  - " + p)
        return 1
    print("番型表与 FanScore.java 一致（%d 项，底分 %d）" % (len(fans), base))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
