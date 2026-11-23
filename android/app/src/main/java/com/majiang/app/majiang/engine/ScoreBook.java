package com.majiang.app.majiang.engine;

/**
 * 算分：一笔胡牌该由谁付多少、牌型分怎么乘。
 * <p>
 * 纯函数，不碰牌桌状态，判分测试直接调这里。
 * @author PC
 */
public final class ScoreBook {

    /**
    * 纯函数工具类，不允许实例化。
    */
    private ScoreBook() {
    }

    /**
     * 庄家翻倍：一笔分只要付钱或收钱的其中一方是庄家，就翻一倍。
     * <p>
     * 胡牌、杠分、花分都走这一条——庄家赢得多，输得也多。
     *
     * @param base     基础分
     * @param payer    付钱那家的座位
     * @param receiver 收钱那家的座位
     * @param dealer   庄家座位
     * @return 实际进出的分数
     */
    static int dealerDouble(int base, int payer, int receiver, int dealer) {
        return payer == dealer || receiver == dealer ? base * 2 : base;
    }


    /**
     * 算一笔胡牌该由谁付多少（下标是座位，金额为正，赢家那格是 0）。
     * 规则：①自摸三家各付一份牌型分，接炮只由点炮者付一份；
     * ②这笔支付里只要牵扯到庄家（庄家付、或庄家收），这一笔再 ×2。
     * 例（屁胡 2 分）：闲家自摸 → 庄家 4、另两家各 2，共 8；庄家自摸 → 三家各 4，共 12；
     * 庄家点炮 → 4；闲家点炮 → 2。
     *
     * @param patternScore 牌型分（底分 + 牌型加分，已乘扣听 / 荒庄倍数）
     * @param winner   胡牌者座位
     * @param fromSeat 点炮者座位，-1 表示自摸
     * @param dealer   庄家座位
     */
    static int[] huPays(int patternScore, int winner, int fromSeat, int dealer) {
        int[] pays = new int[4];
        if (fromSeat < 0) {
            for (int seat = 0; seat < pays.length; seat++) {
                if (seat == winner) {
                    continue;
                }
                int pay = patternScore;
                if (seat == dealer || winner == dealer) {
                    pay *= 2;
                }
                pays[seat] = pay;
            }
        } else {
            int pay = patternScore;
            if (fromSeat == dealer || winner == dealer) {
                pay *= 2;
            }
            pays[fromSeat] = pay;
        }
        return pays;
    }
}
