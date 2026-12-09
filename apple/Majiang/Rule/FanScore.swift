import Foundation

// MARK: - 番型分值常量表
//
// 为什么要有这张表：分值以前是「types.add("清一色(10)") + points += 10」两处各写一遍数字，
// 改一处漏一处就会出现「显示 10 分、实算 5 分」这种对不上账的错。
// 现在名字和分值绑在一个 Fan 上，由 HandAnalyzer 统一写入，两者不可能再分叉。
//
// 这张表只做搬运，不发明数值：每个数都等于安卓 HandAnalyzer 里算的值。
// 要改分值是产品口径，先改 RULES.md 第 4 节、再改这里、再改测试，三步一起走。

enum FanScore {

    /// 屁胡底分：所有胡牌先记 2 分，命中的番型再各自往上加
    static let base = 2

    /// 一个番型：名字 + 分值绑在一起。
    /// `description` 就是前端和结算页认识的「清一色(10)」格式，0 分的只给名字。
    struct Fan: CustomStringConvertible {
        let name: String
        let score: Int

        var description: String {
            score == 0 ? name : "\(name)(\(score))"
        }
    }

    // —— 万能牌 / 七对 / 十三幺 / 十三不靠 ——
    static let siHunManGuan = Fan(name: "四混满贯", score: 20)
    static let hunJiang = Fan(name: "混将", score: 5)
    static let hunFu = Fan(name: "混符", score: 10)
    static let qiDui = Fan(name: "七对", score: 5)
    static let haoHuaQiDui = Fan(name: "豪华七对", score: 10)
    static let chaoJiHaoHuaQiDui = Fan(name: "超级豪华七对", score: 15)
    static let shiSanYao = Fan(name: "十三幺", score: 10)
    static let shiSanBuKao = Fan(name: "十三不靠", score: 20)

    // —— 刻子 / 花色 / 三元四喜 ——
    static let duiDuiHu = Fan(name: "对对胡", score: 5)
    static let yaoJiuDuiDao = Fan(name: "幺九对倒", score: 10)
    static let sanAnKe = Fan(name: "三暗刻", score: 5)
    static let siAnKe = Fan(name: "四暗刻", score: 10)
    static let daSanYuan = Fan(name: "大三元", score: 20)
    static let xiaoSanYuan = Fan(name: "小三元", score: 10)
    static let daSiXi = Fan(name: "大四喜", score: 20)
    static let xiaoSiXi = Fan(name: "小四喜", score: 10)
    static let ziYiSe = Fan(name: "字一色", score: 10)
    static let qingYiSe = Fan(name: "清一色", score: 10)
    static let hunYiSe = Fan(name: "混一色", score: 5)

    // —— 龙 / 凤 ——
    static let qingLong = Fan(name: "青龙", score: 10)
    static let hunLong = Fan(name: "混龙", score: 5)
    static let qingFeng = Fan(name: "清凤", score: 10)
    static let hunFeng = Fan(name: "混凤", score: 5)

    // —— 与牌型无关的胡法 ——
    static let tianHu = Fan(name: "天胡", score: 20)
    static let diHu = Fan(name: "地胡", score: 10)
    static let shouBaYi = Fan(name: "手把一", score: 5)
    static let gangShangKaiHua = Fan(name: "杠上开花", score: 5)
    static let haiDiLao = Fan(name: "海底捞", score: 5)
    static let qiangGangHu = Fan(name: "抢杠胡", score: 5)

    /// 屁胡只是给前端显示的名字，分值为 0（2 分底分已经在 base 里）
    static let piHu = Fan(name: "屁胡", score: 0)

    /// 全部番型，供自检与测试遍历
    static let all: [Fan] = [
        siHunManGuan, hunJiang, hunFu, qiDui, haoHuaQiDui, chaoJiHaoHuaQiDui,
        shiSanYao, shiSanBuKao, duiDuiHu, yaoJiuDuiDao, sanAnKe, siAnKe,
        daSanYuan, xiaoSanYuan, daSiXi, xiaoSiXi, ziYiSe, qingYiSe, hunYiSe,
        qingLong, hunLong, qingFeng, hunFeng, tianHu, diHu, shouBaYi,
        gangShangKaiHua, haiDiLao, qiangGangHu, piHu,
    ]
}
