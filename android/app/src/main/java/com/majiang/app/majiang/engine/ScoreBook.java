package com.majiang.app.majiang.engine;

/**
 * 算分：一笔胡牌该由谁付多少、牌型分怎么乘。
 * <p>
 * 纯函数，不碰牌桌状态，判分测试直接调这里。
 * @author PC
 */
public final class ScoreBook {

    private ScoreBook() {
    }


    /**
     * 庄家翻倍：一笔支付里只要牵扯到庄家（庄家付、或庄家收），这一笔 ×2。
     * 胡牌分、杠分、花分都按这个口径。
     *
     * @param base     这笔原本的分
     * @param payer    付钱的人
     * @param receiver 收钱的人
     * @param dealer   庄家座位
     */
    static int dealerDouble(int base, int payer, int receiver, int dealer) {
        return payer == dealer || receiver == dealer ? base * 2 : base;
    }

    /**
     * 算一笔胡牌该由谁付多少（下标是座位，金额为正，赢家那格是 0）。
     * 规则：①自摸每家付「牌型分 ×2」（屁胡 1 分 → 每家 2 分）；②这笔支付里只要牵扯到庄家
     * （庄家付、或庄家收），这一笔再 ×2。接炮只由点炮者付牌型分本身（屁胡 1 分），不乘 2。
     * 例（屁胡 1 分）：闲家自摸 → 庄家 4、另两家各 2；庄家自摸 → 三家各 4；
     * 庄家点炮 → 2；闲家点炮 → 1。
     *
     * @param s        牌型分（底分 × 牌型倍数）
     * @param winner   胡牌者座位
     * @param fromSeat 点炮者座位，-1 表示自摸
     * @param dealer   庄家座位
     */
    static int[] huPays(int s, int winner, int fromSeat, int dealer) {
        int[] pays = new int[4];
        if (fromSeat < 0) {
            for (int seat = 0; seat < pays.length; seat++) {
                if (seat == winner) {
                    continue;
                }
                int pay = s * 2;
                if (seat == dealer || winner == dealer) {
                    pay *= 2;
                }
                pays[seat] = pay;
            }
        } else {
            int pay = s;
            if (fromSeat == dealer || winner == dealer) {
                pay *= 2;
            }
            pays[fromSeat] = pay;
        }
        return pays;
    }
}
