//
//  GameResult.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.GameResult（72 行）。
//  一局结算结果：荒庄标记、胡牌明细、四家分数变化（拆成花分 / 杠分 / 胡牌三块，结算面板要分开解释），
//  以及「第 X 手」的计数与见底座位。
//
//  deltas 的定义与 Java 一致：花牌分、杠分在发生时就已经当场结清并记进各家本局分数，
//  这里只把胡牌这一下的收支叠上去；flushDeltas 是「花 + 杠」的净变化，用来解释「胡了怎么还是减分」。
//

import Foundation

final class GameResult {

    /// 一家胡牌的明细（Java 里是静态内部类 Winner）
    final class Winner {
        var seat = 0
        var name = ""
        var types: [String] = []
        var base = 0
        var multiplier = 0
        var score = 0
        var selfDraw = false
        /// 点炮者座位，-1 表示自摸
        var fromSeat = -1
        var fromName = ""
        /// 胡的那张牌（0~33），-1 表示未知；结算提示要念「胡的什么牌」
        var winTile = -1
        /// 支付说明：自摸各家分别付多少、庄家翻倍，服务端拼好给前端显示
        var payText = ""
        /// 第 X 手：该玩家本局摸牌 + 吃碰杠 + 打 + 最后胡，扭牌不计
        var handTurn = 1
    }

    /// 是否荒庄
    var drawGame = false

    var winners: [Winner] = []

    /// 4 家分数变化（本局净变化）
    var deltas = [0, 0, 0, 0]

    /// 花牌分 + 杠分（当场结清那部分）的净变化
    var flushDeltas = [0, 0, 0, 0]

    /// 胡牌这一下的进出（自摸三家各付 / 接炮只点炮者付），荒庄时全 0
    var huDeltas = [0, 0, 0, 0]

    /// 花分的净变化（扭花 / 补花 / 清花）
    var flowerDeltas = [0, 0, 0, 0]

    /// 杠分的净变化（直杠 / 暗杠 / 续杠）
    var gangDeltas = [0, 0, 0, 0]

    /// 第 X 手：每一家本局的摸牌 + 吃碰杠 + 打 + 最后胡，扭牌不计
    var handTurns = [0, 0, 0, 0]

    var summary = ""

    /// 本局结束后分数见底的玩家座位（需要借分才能继续）
    var bankruptSeats: [Int] = []
}
