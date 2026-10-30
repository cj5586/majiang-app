package com.majiang.majiang.rule;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

/**
 * 胡牌判定与计分规则测试。
 */
public class HandAnalyzerTest {

    private static int code(String s) {
        if (s.length() == 2 && (s.charAt(1) == '万' || s.charAt(1) == '条' || s.charAt(1) == '筒')) {
            int rank = s.charAt(0) - '0';
            int suit = s.charAt(1) == '万' ? 0 : s.charAt(1) == '条' ? 9 : 18;
            return suit + rank - 1;
        }
        switch (s) {
            case "东":
                return 27;
            case "南":
                return 28;
            case "西":
                return 29;
            case "北":
                return 30;
            case "中":
                return 31;
            case "发":
                return 32;
            case "白":
                return 33;
            case "春":
                return 34;
            case "夏":
                return 35;
            default:
                throw new IllegalArgumentException(s);
        }
    }

    private static List<TileItem> tiles(String... cards) {
        List<TileItem> list = new ArrayList<>();
        int id = 0;
        for (String c : cards) {
            list.add(new TileItem(id++, code(c)));
        }
        return list;
    }

    private static WinInfo eval(GameSettings settings, List<TileItem> hand, Meld... melds) {
        List<Meld> meldList = new ArrayList<>();
        for (Meld m : melds) {
            meldList.add(m);
        }
        WinContext ctx = WinContext.of(hand, meldList, settings);
        ctx.setSelfDraw(true);
        return HandAnalyzer.evaluate(ctx);
    }

    @Test
    public void test258Jiang() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "2万", "3万", "4万", "5万", "6万", "7万", "8万", "9万",
                "1条", "2条", "3条", "5条", "5条"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("屁胡"));
        Assert.assertEquals(1, info.getScore());
    }

    @Test
    public void testNon258JiangRejected() {
        GameSettings s = new GameSettings();
        List<TileItem> hand = tiles("1万", "2万", "3万", "4万", "5万", "6万", "7万", "8万", "9万",
                "1条", "1条", "3条", "4条", "5条");
        Assert.assertFalse(eval(s, hand).isWin());

        GameSettings no258 = new GameSettings();
        no258.setRequire258(false);
        Assert.assertTrue(eval(no258, hand).isWin());
    }

    @Test
    public void testPureSuitIgnores258() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "1万", "2万", "3万", "4万", "5万", "6万", "7万",
                "3万", "4万", "5万", "7万", "8万", "9万"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("清一色"));
        Assert.assertEquals(6, info.getBase());
    }

    @Test
    public void testSevenPairs() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "1万", "2万", "2万", "3条", "3条", "4条", "4条",
                "5筒", "5筒", "6筒", "6筒", "东", "东"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("七对"));
        Assert.assertEquals(2, info.getScore());
    }

    @Test
    public void testLuxurySevenPairs() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "1万", "1万", "1万", "2万", "2万", "3条", "3条",
                "4条", "4条", "5筒", "5筒", "东", "东"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("豪华七对"));
        Assert.assertEquals(4, info.getScore());
    }

    @Test
    public void testThirteenOrphans() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "9万", "1条", "9条", "1筒", "9筒", "东", "南",
                "西", "北", "中", "发", "白", "白"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("十三幺"));
        Assert.assertEquals(8, info.getScore());
    }

    @Test
    public void testFlowerAsPair() {
        GameSettings s = new GameSettings();
        WinInfo info = eval(s, tiles("1万", "2万", "3万", "4万", "5万", "6万", "7万",
                "8万", "9万", "1条", "2条", "3条", "春", "夏"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.isFlowerPair());
    }

    @Test
    public void testSingleFlowerCannotWin() {
        GameSettings s = new GameSettings();
        Assert.assertFalse(eval(s, tiles("1万", "2万", "3万", "4万", "5万", "6万", "7万",
                "8万", "9万", "1条", "2条", "3条", "5条", "春")).isWin());
    }

    @Test
    public void testHunWildcardOnlySelfDraw() {
        GameSettings s = new GameSettings();
        s.setHunEnabled(true);
        s.setHunCode(code("5万"));
        // 两张 5万 作为混，分别替代 3条 与 5万（组成 4万5万6万）
        List<TileItem> hand = tiles("1万", "2万", "3万", "4万", "6万", "7万", "8万", "9万",
                "1条", "2条", "5条", "5条", "5万", "5万");
        WinContext ctx = WinContext.of(hand, new ArrayList<>(), s);
        ctx.setSelfDraw(false);
        Assert.assertFalse(HandAnalyzer.evaluate(ctx).isWin());
        ctx.setSelfDraw(true);
        Assert.assertTrue(HandAnalyzer.evaluate(ctx).isWin());
    }

    @Test
    public void testStackedScoring() {
        GameSettings s = new GameSettings();
        // 碰碰胡 + 清一色
        WinInfo info = eval(s, tiles("1万", "1万", "1万", "3万", "3万", "3万", "5万", "5万",
                "5万", "7万", "7万", "8万", "8万", "8万"));
        Assert.assertTrue(info.isWin());
        Assert.assertTrue(info.getTypes().contains("碰碰胡"));
        Assert.assertTrue(info.getTypes().contains("清一色"));
        Assert.assertEquals(8, info.getBase());
    }

    @Test
    public void testPingDu8() {
        GameSettings s = new GameSettings();
        s.setPingDu8(true);
        // 万 6 张、条 3 张、筒 5 张 → 没有一门达到 8 张
        List<TileItem> hand = tiles("1万", "2万", "3万", "4万", "5万", "6万", "1条", "2条",
                "3条", "1筒", "2筒", "3筒", "5筒", "5筒");
        Assert.assertFalse(eval(s, hand).isWin());
        s.setPingDu8(false);
        Assert.assertTrue(eval(s, hand).isWin());
    }

    @Test
    public void testTingTiles() {
        GameSettings s = new GameSettings();
        int[] counts = new int[Tile.KIND_COUNT];
        for (String c : new String[]{"1万", "2万", "3万", "4万", "5万", "6万", "7万", "8万",
                "9万", "1条", "2条", "3条", "5条"}) {
            counts[code(c)]++;
        }
        List<Integer> ting = HandAnalyzer.tingTiles(counts, 0, new ArrayList<>(), 0, s);
        Assert.assertTrue(ting.contains(code("5条")));
    }

    @Test
    public void testMeldBasedWin() {
        GameSettings s = new GameSettings();
        Meld peng = new Meld(Meld.Type.PENG, tiles("3万", "3万", "3万"), 1, code("3万"));
        WinInfo info = eval(s, tiles("1万", "2万", "3万", "4万", "5万", "6万", "7万",
                "8万", "9万", "5条", "5条"), peng);
        Assert.assertTrue(info.isWin());
    }
}
