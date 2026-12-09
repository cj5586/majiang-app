//
//  ScoreAudit.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.ScoreAudit（85 行）。
//  一局打完的分数对账（BUG-057）：麻将是一笔零和账，四家净变化加起来必须是 0。
//  不为 0 就不是「分算错了」，而是有一笔记重了或漏了 —— 掉线重进、动作重放、退款回滚。
//  分是整数，容差就是 0，不设「差几分算正常」：留容差等于给重复落账开口子。
//

import Foundation

enum ScoreAudit {

    /// 单人一局的波动提示线（2026-12-03 爸爸拍板 600：合法大牌打满的余量）
    static let maxHandDelta = 600

    /// 对一局的四家净变化做体检（用默认提示线）
    static func check(_ deltas: [Int]) -> String? {
        return check(deltas, maxHandDelta)
    }

    /// 对一局的四家净变化做体检（提示线由本局牌型算出来）。
    /// 扣听 ×2 与荒庄 ×2 会叠乘，庄家自摸再 ×6，单副 47 分就能走到 1128，
    /// 所以提示线由结算处按「本局最大赢家得分 ×6 + 杠花余量」现算。
    static func check(_ deltas: [Int], _ limit: Int) -> String? {
        if deltas.count != 4 {
            return "对账异常：本局分数快照不完整"
        }
        let sum = deltas.reduce(0, +)
        if sum != 0 {
            return "对账异常：四家净变化合计 " + String(sum) + " 分（应为 0），疑似重复落账或漏记"
        }
        let line = limit > 0 ? limit : maxHandDelta
        for seat in 0..<deltas.count where abs(deltas[seat]) > line {
            return "对账提示：" + String(seat) + " 号位本局 " + String(deltas[seat])
                + " 分，超过本局提示线 " + String(line) + "，请回查番型倍数"
                + "（庄家自摸是单副分 ×6、扣听与荒庄各 ×2 会叠乘，大牌触顶属正常，不一定是错）"
        }
        return nil
    }
}
