package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 算分基线：把「谁付多少」钉死在测试里。
 * <p>
 * 积分是这个项目最不能出错的部分，改引擎时先跑一遍这里，
 * 有任何一格不对就说明庄家翻倍或自摸分摊被改坏了。
 */
public class ScoreBookTest {

    /* ------------------------------------------------------------------ */
    /* dealerDouble：庄家翻倍                                              */
    /* ------------------------------------------------------------------ */

    @Test
    public void 闲家之间不翻倍() {
        assertEquals(2, ScoreBook.dealerDouble(2, 1, 2, 0));
    }

    @Test
    public void 庄家付钱时翻倍() {
        assertEquals(4, ScoreBook.dealerDouble(2, 0, 1, 0));
    }

    @Test
    public void 庄家收钱时翻倍() {
        assertEquals(4, ScoreBook.dealerDouble(2, 1, 0, 0));
    }

    @Test
    public void 基数为零时翻倍仍是零() {
        assertEquals(0, ScoreBook.dealerDouble(0, 0, 1, 0));
    }

    /* ------------------------------------------------------------------ */
    /* huPays：自摸                                                        */
    /* ------------------------------------------------------------------ */

    @Test
    public void 闲家自摸_庄家付双倍_另两家付单倍() {
        // 屁胡 2 分，庄家 0 号，赢家 1 号：庄家 4、2 号 2、3 号 2，共 8
        int[] pays = ScoreBook.huPays(2, 1, -1, 0);
        assertArrayEquals(new int[]{4, 0, 2, 2}, pays);
        assertEquals("自摸总收入应为三家支出之和", 8, sum(pays));
    }

    @Test
    public void 庄家自摸_三家各付双倍() {
        // 屁胡 2 分，庄家 0 号自摸：每家 4，共 12
        int[] pays = ScoreBook.huPays(2, 0, -1, 0);
        assertArrayEquals(new int[]{0, 4, 4, 4}, pays);
        assertEquals(12, sum(pays));
    }

    @Test
    public void 庄家在下家时自摸金额不受座位顺序影响() {
        // 庄家 2 号、赢家 3 号：庄家翻倍，其余两家单倍
        int[] pays = ScoreBook.huPays(5, 3, -1, 2);
        assertArrayEquals(new int[]{5, 5, 10, 0}, pays);
    }

    /* ------------------------------------------------------------------ */
    /* huPays：点炮                                                        */
    /* ------------------------------------------------------------------ */

    @Test
    public void 闲家点炮_只由点炮者付单倍() {
        // 屁胡 2 分，1 号赢、3 号点炮，庄家 0 号：只有 3 号付 2
        int[] pays = ScoreBook.huPays(2, 1, 3, 0);
        assertArrayEquals(new int[]{0, 0, 0, 2}, pays);
    }

    @Test
    public void 庄家点炮_点炮者付双倍() {
        int[] pays = ScoreBook.huPays(2, 1, 0, 0);
        assertArrayEquals(new int[]{4, 0, 0, 0}, pays);
        assertEquals(4, sum(pays));
    }

    @Test
    public void 闲家给庄家点炮_点炮者付双倍() {
        // 庄家 0 号胡牌、3 号点炮：3 号付 4
        int[] pays = ScoreBook.huPays(2, 0, 3, 0);
        assertArrayEquals(new int[]{0, 0, 0, 4}, pays);
    }

    @Test
    public void 庄家点炮给庄家以外的人时只有一格非零() {
        // 点炮不吃「三家分摊」，其余三家必须都是 0，防止误写成自摸逻辑
        int[] pays = ScoreBook.huPays(8, 2, 0, 0);
        assertEquals(16, pays[0]);
        assertEquals(0, pays[1]);
        assertEquals(0, pays[2]);
        assertEquals(0, pays[3]);
    }

    /* ------------------------------------------------------------------ */
    /* 守恒：赢家收到的钱必须等于别人付出去的钱                              */
    /* ------------------------------------------------------------------ */

    @Test
    public void 任意牌型分与座位组合下金额都符合规则() {
        int[] scores = {1, 2, 3, 4, 5, 8, 16, 32};
        for (int score : scores) {
            for (int winner = 0; winner < 4; winner++) {
                for (int dealer = 0; dealer < 4; dealer++) {
                    // 自摸：三家都要付，且庄家相关的那笔翻倍，赢家自己那格为 0
                    int[] self = ScoreBook.huPays(score, winner, -1, dealer);
                    assertEquals("赢家格必须是 0", 0, self[winner]);
                    int expectTotal = 0;
                    for (int seat = 0; seat < 4; seat++) {
                        if (seat == winner) {
                            continue;
                        }
                        int expect = score * (seat == dealer || winner == dealer ? 2 : 1);
                        assertEquals("自摸 seat=" + seat + " score=" + score
                                + " winner=" + winner + " dealer=" + dealer, expect, self[seat]);
                        expectTotal += expect;
                    }
                    assertEquals(expectTotal, sum(self));

                    // 点炮：只有点炮者一格付钱，其余全为 0
                    for (int from = 0; from < 4; from++) {
                        if (from == winner) {
                            continue;
                        }
                        int[] ron = ScoreBook.huPays(score, winner, from, dealer);
                        int expect = score * (from == dealer || winner == dealer ? 2 : 1);
                        assertEquals("点炮只该有一格付钱", 1, countPositive(ron));
                        assertEquals("点炮金额不符 from=" + from + " winner=" + winner
                                + " dealer=" + dealer, expect, sum(ron));
                    }
                }
            }
        }
    }

    private static int sum(int[] arr) {
        int s = 0;
        for (int v : arr) {
            s += v;
        }
        return s;
    }

    private static int countPositive(int[] arr) {
        int n = 0;
        for (int v : arr) {
            if (v > 0) {
                n++;
            }
        }
        return n;
    }
}
