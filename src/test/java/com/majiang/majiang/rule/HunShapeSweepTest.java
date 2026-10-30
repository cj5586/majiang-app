package com.majiang.majiang.rule;

import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Random;

/**
 * 随机扫描：任何「听牌的手牌 + 摸到一张混牌」都必须是胡牌。
 * 做法是随机造一副完整的 14 张胡牌，随便拆掉一张变成听牌，再把混牌摸进来。
 * 混牌固定为一万（code 0）。
 */
public class HunShapeSweepTest {

    private static final int HUN = 0;

    private GameSettings settings(boolean require258) {
        GameSettings st = new GameSettings();
        st.setHunEnabled(true);
        st.setHunCode(HUN);
        st.setRequire258(require258);
        st.setPingDu8(false);
        st.setKouTing(false);
        return st;
    }

    private int[] randomWinShape(Random rnd) {
        while (true) {
            int[] c = new int[Tile.KIND_COUNT];
            boolean ok = true;
            // 将
            int pair = pickPair(rnd, true);
            c[pair] += 2;
            for (int m = 0; m < 4; m++) {
                if (rnd.nextBoolean()) {
                    int code = pick(rnd, 1, 33);
                    c[code] += 3;
                } else {
                    int suit = rnd.nextInt(3) * 9;
                    int base = suit + rnd.nextInt(7);
                    c[base]++;
                    c[base + 1]++;
                    c[base + 2]++;
                }
            }
            for (int i = 0; i < Tile.KIND_COUNT; i++) {
                if (c[i] > 4) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                return c;
            }
        }
    }

    private int pickPair(Random rnd, boolean only258) {
        while (true) {
            int code = pick(rnd, 1, 33);
            if (!only258 || Tile.is258(code)) {
                return code;
            }
        }
    }

    private int pick(Random rnd, int min, int max) {
        int code;
        do {
            code = min + rnd.nextInt(max - min + 1);
        } while (code == HUN);
        return code;
    }

    private void sweep(boolean require258, long seed, int rounds) {
        Random rnd = new Random(seed);
        for (int round = 0; round < rounds; round++) {
            int[] win = randomWinShape(rnd);
            // 随便拆一张出去，剩下的 13 张就是听牌
            int remove = -1;
            while (remove < 0) {
                int code = rnd.nextInt(Tile.KIND_COUNT);
                if (win[code] > 0) {
                    remove = code;
                }
            }
            int[] hand = win.clone();
            hand[remove]--;
            hand[HUN]++;   // 摸到混牌

            WinInfo info = HandAnalyzer.evaluate(HandAnalyzer.buildContext(
                    hand, 0, 1, new ArrayList<>(), settings(require258), true));
            Assert.assertTrue("拆掉 " + Tile.name(remove) + " 后摸混应该能胡，手牌="
                            + describe(hand) + "，原因=" + info.getReason(),
                    info.isWin());
        }
    }

    private String describe(int[] c) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            for (int n = 0; n < c[i]; n++) {
                sb.append(Tile.name(i)).append(' ');
            }
        }
        return sb.toString().trim();
    }

    @Test
    public void tenpaiPlusHunAlwaysWinsWhen258Pair() {
        sweep(true, 20261029L, 20000);
    }

    @Test
    public void tenpaiPlusHunAlwaysWinsWithout258() {
        sweep(false, 7L, 20000);
    }

    /** 完整胡牌里把一张换成混牌，照样是胡（混牌顶替被换掉的那张） */
    @Test
    public void replaceAnyTileWithHunStillWins() {
        Random rnd = new Random(99L);
        for (int round = 0; round < 20000; round++) {
            int[] win = randomWinShape(rnd);
            int replace = -1;
            while (replace < 0) {
                int code = rnd.nextInt(Tile.KIND_COUNT);
                if (win[code] > 0) {
                    replace = code;
                }
            }
            int[] hand = win.clone();
            hand[replace]--;
            hand[HUN]++;
            WinInfo info = HandAnalyzer.evaluate(HandAnalyzer.buildContext(
                    hand, 0, 1, new ArrayList<>(), settings(true), true));
            Assert.assertTrue("把 " + Tile.name(replace) + " 换成混应该能胡，手牌="
                            + describe(hand) + "，原因=" + info.getReason(),
                    info.isWin());
        }
    }

    /** 有副露时：拆掉一张摸混也应该能胡 */
    @Test
    public void tenpaiPlusHunWithMelds() {
        Random rnd = new Random(4242L);
        int[] meldCodes = {27, 31};
        for (int round = 0; round < 8000; round++) {
            java.util.List<Meld> melds = new ArrayList<>();
            for (int code : meldCodes) {
                java.util.List<TileItem> tiles = new ArrayList<>();
                for (int i = 0; i < 3; i++) {
                    tiles.add(new TileItem(i, code));
                }
                melds.add(new Meld(Meld.Type.PENG, tiles, -1, code));
            }
            // 副露两组（6 张）从完整牌里扣掉：这里直接换算成手牌 8 张的牌型
            int[] hand = new int[Tile.KIND_COUNT];
            int[] win2 = randomHandForMelds(rnd, 8);
            System.arraycopy(win2, 0, hand, 0, Tile.KIND_COUNT);
            int remove = -1;
            while (remove < 0) {
                int code = rnd.nextInt(Tile.KIND_COUNT);
                if (hand[code] > 0) {
                    remove = code;
                }
            }
            hand[remove]--;
            hand[HUN]++;
            WinInfo info = HandAnalyzer.evaluate(HandAnalyzer.buildContext(
                    hand, 0, 1, melds, settings(true), true));
            Assert.assertTrue("副露两组时拆掉 " + Tile.name(remove) + " 摸混应该能胡，手牌="
                            + describe(hand) + "，原因=" + info.getReason(),
                    info.isWin());
        }
    }

    /** 造一副「2 组面子 + 将」的手牌，共 tiles 张 */
    private int[] randomHandForMelds(Random rnd, int tiles) {
        int meldCount = (tiles - 2) / 3;
        while (true) {
            int[] c = new int[Tile.KIND_COUNT];
            c[pickPair(rnd, true)] += 2;
            for (int m = 0; m < meldCount; m++) {
                if (rnd.nextBoolean()) {
                    c[pick(rnd, 1, 33)] += 3;
                } else {
                    int base = rnd.nextInt(3) * 9 + rnd.nextInt(7);
                    c[base]++;
                    c[base + 1]++;
                    c[base + 2]++;
                }
            }
            boolean ok = true;
            for (int i = 0; i < Tile.KIND_COUNT; i++) {
                if (c[i] > 4) {
                    ok = false;
                    break;
                }
            }
            if (!ok) {
                continue;
            }
            int sum = 0;
            for (int i = 0; i < Tile.KIND_COUNT; i++) {
                sum += c[i];
            }
            if (sum == tiles) {
                return c;
            }
        }
    }
}
