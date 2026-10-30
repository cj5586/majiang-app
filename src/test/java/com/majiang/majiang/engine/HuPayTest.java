package com.majiang.majiang.engine;

import org.junit.Assert;
import org.junit.Test;

/**
 * 胡牌怎么付钱：自摸每家两份，牵扯到庄家的那一笔再翻倍。
 * 用屁胡 1 分算，四家的钱要对得上（付的合计 = 收的）。
 */
public class HuPayTest {

    private static final int DEALER = 1;

    @Test
    public void farmerSelfDrawDealerPaysDouble() {
        int[] pays = ScoreBook.huPays(1, 0, -1, DEALER);
        Assert.assertEquals("闲家自摸，庄家付 4 分（两份再翻倍）", 4, pays[DEALER]);
        Assert.assertEquals("另两家各付 2 分（自摸两份）", 2, pays[2]);
        Assert.assertEquals(2, pays[3]);
        Assert.assertEquals("胡牌的人不付", 0, pays[0]);
        Assert.assertEquals("收的 8 = 庄家 4 + 两家各 2", 8, pays[0] + pays[1] + pays[2] + pays[3]);
    }

    @Test
    public void dealerSelfDrawPaysTriple() {
        int[] pays = ScoreBook.huPays(1, DEALER, -1, DEALER);
        Assert.assertEquals("庄家自摸，每家两份再翻倍 = 4 分", 4, pays[0]);
        Assert.assertEquals(4, pays[2]);
        Assert.assertEquals(4, pays[3]);
        Assert.assertEquals("庄家一共进 12 分", 12, pays[0] + pays[2] + pays[3]);
    }

    @Test
    public void farmerDiscardCostsOne() {
        int[] pays = ScoreBook.huPays(1, 2, 0, DEALER);
        Assert.assertEquals("闲家点炮、闲家胡，付 1 分", 1, pays[0]);
        Assert.assertEquals("别人都不用付", 0, pays[1] + pays[2] + pays[3]);
    }

    @Test
    public void dealerDiscardCostsDouble() {
        int[] pays = ScoreBook.huPays(1, 2, DEALER, DEALER);
        Assert.assertEquals("庄家点炮付 2 分", 2, pays[DEALER]);
        Assert.assertEquals("点炮以外的人不付", 0, pays[0] + pays[2] + pays[3]);
    }

    @Test
    public void bigHandScalesEverything() {
        // 碰碰胡 2 分：闲家自摸 → 庄家 8、另两家各 4
        int[] selfDraw = ScoreBook.huPays(2, 0, -1, DEALER);
        Assert.assertEquals(8, selfDraw[DEALER]);
        Assert.assertEquals(4, selfDraw[2]);
        // 庄家点炮 → 4 分
        int[] discard = ScoreBook.huPays(2, 2, DEALER, DEALER);
        Assert.assertEquals(4, discard[DEALER]);
    }
}
