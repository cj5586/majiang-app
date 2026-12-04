package com.majiang.app.majiang.rule;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 番型分值总表快照（O-09）：把 {@link FanScore} 里 30 个番型的分值整张钉住。
 *
 * <p>{@code FanScoreSnapshotTest} 锁的是「几手典型牌算出来对不对」，
 * 这个锁的是「表本身有没有被人悄悄改过」。两个一起才闭环：
 * 改表不改测试就会红，改代码不改表也会红。
 *
 * <p>下面的数字来自 2026-12-04 抽取前的 {@code HandAnalyzer} 源码，一个都没动。
 * 要调分值是产品口径，先改 RULES.md 第 4 节，再同步改这里。
 */
public class FanScoreTableTest {

    /** {番型名, 分值}，顺序与 {@link FanScore#ALL} 一致 */
    private static final String[][] EXPECTED = {
            {"四混满贯", "20"},
            {"混将", "5"},
            {"混符", "10"},
            {"七对", "5"},
            {"豪华七对", "10"},
            {"超级豪华七对", "15"},
            {"十三幺", "10"},
            {"十三不靠", "20"},
            {"对对胡", "5"},
            {"幺九对倒", "10"},
            {"三暗刻", "5"},
            {"四暗刻", "10"},
            {"大三元", "20"},
            {"小三元", "10"},
            {"大四喜", "20"},
            {"小四喜", "10"},
            {"字一色", "10"},
            {"清一色", "10"},
            {"混一色", "5"},
            {"青龙", "10"},
            {"混龙", "5"},
            {"清凤", "10"},
            {"混凤", "5"},
            {"天胡", "20"},
            {"地胡", "10"},
            {"手把一", "5"},
            {"杠上开花", "5"},
            {"海底捞", "5"},
            {"抢杠胡", "5"},
            {"屁胡", "0"},
    };

    @Test
    public void 整张分值表与抽取前代码完全一致() {
        assertEquals("番型数量变了：加番型要先改 RULES.md 和这里", EXPECTED.length, FanScore.ALL.size());
        for (int i = 0; i < EXPECTED.length; i++) {
            FanScore.Fan fan = FanScore.ALL.get(i);
            assertEquals("第 " + (i + 1) + " 项名字", EXPECTED[i][0], fan.name());
            assertEquals(fan.name() + " 的分值", EXPECTED[i][1], String.valueOf(fan.score()));
        }
    }

    @Test
    public void 底分是二分且屁胡只显示名字() {
        assertEquals("所有胡牌先记 2 分底分", 2, FanScore.BASE);
        assertEquals("屁胡只是给前端显示的名字，不带分值", "屁胡", FanScore.PI_HU.toString());
        assertEquals(0, FanScore.PI_HU.score());
    }

    @Test
    public void 前端识别的格式是名加括号分值() {
        assertEquals("清一色(10)", FanScore.QING_YI_SE.toString());
        assertEquals("四暗刻(10)", FanScore.SI_AN_KE.toString());
        assertEquals("四混满贯(20)", FanScore.SI_HUN_MAN_GUAN.toString());
    }

    @Test
    public void 番型名不重复() {
        for (int i = 0; i < FanScore.ALL.size(); i++) {
            for (int j = i + 1; j < FanScore.ALL.size(); j++) {
                assertEquals("番型名重复会让结算页两行同名",
                        false, FanScore.ALL.get(i).name().equals(FanScore.ALL.get(j).name()));
            }
        }
    }
}
