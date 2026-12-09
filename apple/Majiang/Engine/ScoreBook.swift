//
//  ScoreBook.swift
//  青岛麻将 · iOS 引擎层
//
//  对应安卓 com.majiang.app.majiang.engine.ScoreBook（67 行）。
//  算分：一笔胡牌该由谁付多少、庄家怎么翻倍。纯函数，不碰牌桌状态，判分测试直接调这里。
//  规则写得死，务必与 Java 一字不差 —— 差一分，结算面板与战绩全歪。
//

import Foundation

enum ScoreBook {

    /// 庄家翻倍：一笔分只要付钱或收钱的其中一方是庄家，就翻一倍。
    /// 胡牌、杠分、花分都走这一条 —— 庄家赢得多，输得也多。
    static func dealerDouble(_ base: Int, payer: Int, receiver: Int, dealer: Int) -> Int {
        return (payer == dealer || receiver == dealer) ? base * 2 : base
    }

    /// 算一笔胡牌该由谁付多少（下标是座位，金额为正，赢家那格是 0）。
    ///
    /// 规则：①自摸三家各付一份牌型分，接炮只由点炮者付一份；
    /// ②这笔支付里只要牵扯到庄家（庄家付、或庄家收），这一笔再 ×2。
    ///
    /// 例（屁胡 2 分）：闲家自摸 → 庄家 4、另两家各 2，共 8；庄家自摸 → 三家各 4，共 12；
    /// 庄家点炮 → 4；闲家点炮 → 2。
    ///
    /// - Parameters:
    ///   - patternScore: 牌型分（底分 + 牌型加分，已乘扣听 / 荒庄倍数）
    ///   - winner: 胡牌者座位
    ///   - fromSeat: 点炮者座位，-1 表示自摸
    ///   - dealer: 庄家座位
    static func huPays(_ patternScore: Int, winner: Int, fromSeat: Int, dealer: Int) -> [Int] {
        var pays = [0, 0, 0, 0]
        if fromSeat < 0 {
            for seat in 0..<pays.count {
                if seat == winner {
                    continue
                }
                var pay = patternScore
                if seat == dealer || winner == dealer {
                    pay *= 2
                }
                pays[seat] = pay
            }
        } else {
            var pay = patternScore
            if fromSeat == dealer || winner == dealer {
                pay *= 2
            }
            pays[fromSeat] = pay
        }
        return pays
    }
}
