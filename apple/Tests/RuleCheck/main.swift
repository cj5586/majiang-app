import Foundation

// 规则层对账程序：拿 apple/Tests/fixtures.json 里由安卓 Java 版算出的标准答案，
// 用 Swift 版重算同样的输入，逐项比对。
//
// 为什么需要它：iOS 的 rule 是照着 Java 写的，代码没法在本机编（Windows 无 Swift），
// 唯一可靠的验收方式就是「同一批输入，两边结果一字不差」。CI 上编完直接跑这个可执行文件，
// 红绿一目了然，不用等真机。
//
// 用法：swiftc apple/Majiang/Rule/*.swift apple/Tests/RuleCheck/main.swift -o rulecheck
//       ./rulecheck apple/Tests/fixtures.json

var failures: [String] = []
var totalChecks = 0

func expect(_ name: String, _ ok: Bool, _ detail: String) {
    totalChecks += 1
    if !ok {
        failures.append("\(name) —— \(detail)")
    }
}

func intValue(_ any: Any?) -> Int {
    if let n = any as? NSNumber { return n.intValue }
    if let i = any as? Int { return i }
    return -1
}

func boolValue(_ any: Any?, _ fallback: Bool) -> Bool {
    if let n = any as? NSNumber { return n.boolValue }
    if let b = any as? Bool { return b }
    return fallback
}

func ints(_ any: Any?) -> [Int] {
    (any as? [NSNumber])?.map { $0.intValue } ?? []
}

let path = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : "apple/Tests/fixtures.json"
guard let data = FileManager.default.contents(atPath: path) else {
    print("读不到基准文件：\(path)")
    exit(2)
}
guard let parsed = try? JSONSerialization.jsonObject(with: data, options: []),
      let root = parsed as? [String: Any] else {
    print("基准文件不是合法 JSON：\(path)")
    exit(2)
}

// MARK: - 牌墙

for w in (root["wall"] as? [[String: Any]] ?? []) {
    let kind = w["kind"] as? String ?? "?"
    let expectDict = w["expect"] as? [String: Any] ?? [:]
    let wall = Wall(seed: Int64(intValue(w["seed"])))
    let prefix = "牌墙[\(kind)]"

    switch kind {
    case "deal":
        expect("\(prefix)骰子A", wall.diceA == intValue(expectDict["diceA"]),
               "Swift \(wall.diceA) vs Java \(intValue(expectDict["diceA"]))")
        expect("\(prefix)骰子B", wall.diceB == intValue(expectDict["diceB"]),
               "Swift \(wall.diceB) vs Java \(intValue(expectDict["diceB"]))")
        let draws = intValue(w["draws"])
        var codes: [Int] = []
        for _ in 0..<max(0, draws) {
            codes.append(wall.draw()?.code ?? -1)
        }
        let want = ints(expectDict["codes"])
        expect("\(prefix)前\(draws)张", codes == want, "Swift \(codes) vs Java \(want)")
        expect("\(prefix)剩余", wall.remaining() == intValue(expectDict["remaining"]),
               "Swift \(wall.remaining()) vs Java \(intValue(expectDict["remaining"]))")
        expect("\(prefix)已摸", wall.frontTaken == intValue(expectDict["frontTaken"]),
               "Swift \(wall.frontTaken) vs Java \(intValue(expectDict["frontTaken"]))")

    case "flip":
        wall.skipFrontStacks(intValue(w["skipStacks"]))
        let flipTile = wall.flipFromTail(intValue(w["flipStacks"]))
        expect("\(prefix)翻牌", (flipTile?.code ?? -1) == intValue(expectDict["flipCode"]),
               "Swift \(flipTile?.code ?? -1) vs Java \(intValue(expectDict["flipCode"]))")
        expect("\(prefix)墩位", wall.flippedSlot == intValue(expectDict["flipSlot"]),
               "Swift \(wall.flippedSlot) vs Java \(intValue(expectDict["flipSlot"]))")
        let hun = flipTile.map { Wall.hunOf($0.code) } ?? -1
        expect("\(prefix)混牌", hun == intValue(expectDict["hun"]),
               "Swift \(hun) vs Java \(intValue(expectDict["hun"]))")
        let drawCount = intValue(w["draws"])
        var codes: [Int] = []
        for _ in 0..<max(0, drawCount) {
            codes.append(wall.draw()?.code ?? -1)
        }
        let want = ints(expectDict["codes"])
        expect("\(prefix)正面摸牌", codes == want, "Swift \(codes) vs Java \(want)")
        let tailCount = intValue(w["tails"])
        var tails: [Int] = []
        for _ in 0..<max(0, tailCount) {
            tails.append(wall.drawFromTail()?.code ?? -1)
        }
        let wantTails = ints(expectDict["tails"])
        expect("\(prefix)尾部取牌", tails == wantTails, "Swift \(tails) vs Java \(wantTails)")
        expect("\(prefix)剩余", wall.remaining() == intValue(expectDict["remaining"]),
               "Swift \(wall.remaining()) vs Java \(intValue(expectDict["remaining"]))")
        expect("\(prefix)尾部已取", wall.tailTaken == intValue(expectDict["tailTaken"]),
               "Swift \(wall.tailTaken) vs Java \(intValue(expectDict["tailTaken"]))")

    case "jump":
        wall.skipFrontStacks(intValue(w["skipStacks"]))
        let first = wall.draw()
        let jump = wall.drawJump()
        expect("\(prefix)头张", (first?.code ?? -1) == intValue(expectDict["first"]),
               "Swift \(first?.code ?? -1) vs Java \(intValue(expectDict["first"]))")
        expect("\(prefix)跳牌", (jump?.code ?? -1) == intValue(expectDict["jump"]),
               "Swift \(jump?.code ?? -1) vs Java \(intValue(expectDict["jump"]))")
        let wantHoles = ints(expectDict["holeStacks"])
        expect("\(prefix)半叠", wall.holeStacksView == wantHoles,
               "Swift \(wall.holeStacksView) vs Java \(wantHoles)")
        expect("\(prefix)剩余", wall.remaining() == intValue(expectDict["remaining"]),
               "Swift \(wall.remaining()) vs Java \(intValue(expectDict["remaining"]))")

    default:
        expect("\(prefix)未知类型", false, "fixtures 里出现了不认识的 kind=\(kind)")
    }
}

// MARK: - 胡牌计分

for c in (root["cases"] as? [[String: Any]] ?? []) {
    let name = c["name"] as? String ?? "?"
    let expectDict = c["expect"] as? [String: Any] ?? [:]
    let counts = ints(c["counts"])
    guard counts.count == Tile.kindCount else {
        expect("用例[\(name)]", false, "counts 长度 \(counts.count)，应为 \(Tile.kindCount)")
        continue
    }

    var settings = GameSettings()
    settings.hunEnabled = boolValue(c["hunEnabled"], true)
    settings.hunCode = intValue(c["hunCode"])
    settings.require258 = boolValue(c["require258"], false)
    settings.pingDu8 = boolValue(c["pingDu8"], false)

    var melds: [Meld] = []
    var tileId = 900
    for spec in (c["melds"] as? [[String: Any]] ?? []) {
        let code = intValue(spec["code"])
        let raw = spec["type"] as? String ?? "PENG"
        let type = MeldType(rawValue: raw) ?? .peng
        var tiles: [TileItem] = []
        for _ in 0..<3 {
            tiles.append(TileItem(tileId, code))
            tileId += 1
        }
        melds.append(Meld(type: type, tiles: tiles, fromSeat: 0, claimedCode: code))
    }

    let ctx = HandAnalyzer.buildContext(counts, intValue(c["flowers"]), 0, melds, settings,
                                        boolValue(c["selfDraw"], true))
    ctx.kouTingHu = boolValue(c["kouTingHu"], false)
    ctx.huangZhuangDouble = boolValue(c["huangZhuangDouble"], false)
    let info = HandAnalyzer.evaluate(ctx)

    let tag = "用例[\(name)]"
    expect("\(tag)win", info.win == boolValue(expectDict["win"], false),
           "Swift \(info.win) vs Java \(boolValue(expectDict["win"], false))")
    let wantTypes = expectDict["types"] as? [String] ?? []
    expect("\(tag)types", info.types == wantTypes, "Swift \(info.types) vs Java \(wantTypes)")
    expect("\(tag)base", info.base == intValue(expectDict["base"]),
           "Swift \(info.base) vs Java \(intValue(expectDict["base"]))")
    expect("\(tag)multiplier", info.multiplier == intValue(expectDict["multiplier"]),
           "Swift \(info.multiplier) vs Java \(intValue(expectDict["multiplier"]))")
    expect("\(tag)score", info.score == intValue(expectDict["score"]),
           "Swift \(info.score) vs Java \(intValue(expectDict["score"]))")
    if let wantReason = expectDict["reason"] as? String {
        expect("\(tag)reason", info.reason == wantReason,
               "Swift \(info.reason ?? "nil") vs Java \(wantReason)")
    }
}

// MARK: - 向听 / 听牌 / 进张

for s in (root["shapes"] as? [[String: Any]] ?? []) {
    let name = s["name"] as? String ?? "?"
    let expectDict = s["expect"] as? [String: Any] ?? [:]
    let counts = ints(s["counts"])
    guard counts.count == Tile.kindCount else {
        expect("向形[\(name)]", false, "counts 长度 \(counts.count)，应为 \(Tile.kindCount)")
        continue
    }
    let melds = intValue(s["melds"])
    let hun = intValue(s["hun"])
    let tag = "向形[\(name)]"

    expect("\(tag)向听", HandShape.shanten(counts, melds, hun) == intValue(expectDict["shanten"]),
           "Swift \(HandShape.shanten(counts, melds, hun)) vs Java \(intValue(expectDict["shanten"]))")

    var forUke = counts
    let uke = HandShape.ukeire(&forUke, melds, hun)
    expect("\(tag)进张", uke == intValue(expectDict["ukeire"]),
           "Swift \(uke) vs Java \(intValue(expectDict["ukeire"]))")

    var forWin = counts
    let winning = HandShape.winningTiles(&forWin, melds, hun)
    let wantWinning = ints(expectDict["winningTiles"])
    expect("\(tag)听牌", winning == wantWinning, "Swift \(winning) vs Java \(wantWinning)")
}

// MARK: - 汇总

if failures.isEmpty {
    print("规则对账通过：\(totalChecks) 项全部一致")
    exit(0)
}
print("规则对账失败 \(failures.count)/\(totalChecks) 项：")
for f in failures {
    print("  ✗ \(f)")
}
exit(1)
