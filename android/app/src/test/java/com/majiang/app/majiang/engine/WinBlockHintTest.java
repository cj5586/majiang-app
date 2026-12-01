package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.TileItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * 「胡不了告诉你差在哪」的提示：只报真被规则开关卡住的那一种情况。
 * <p>
 * 判据与胡牌判定必须是同一套：牌型本来没成就不提示，
 * 牌型成了但没被卡住（该胡）也不提示，免得每一手都在手牌上方刷一句话。
 */
public class WinBlockHintTest {

    /**
     * 万 1-9、条 1-9、筒 1-9、东南西北中发白 的编码见 Tile.java
     */
    private static final int WAN1 = 0;
    private static final int WAN2 = 1;
    private static final int WAN3 = 2;
    private static final int WAN4 = 3;
    private static final int WAN5 = 4;
    private static final int WAN6 = 5;
    private static final int WAN7 = 6;
    private static final int WAN8 = 7;
    private static final int WAN9 = 8;
    private static final int TIAO1 = 9;
    private static final int TIAO2 = 10;
    private static final int TIAO3 = 11;
    private static final int TIAO7 = 15;
    private static final int TIAO8 = 16;
    private static final int TIAO9 = 17;
    private static final int TONG7 = 24;
    private static final int TONG8 = 25;
    private static final int TONG9 = 26;
    private static final int EAST = 27;
    private static final int SOUTH = 28;
    private static final int WEST = 29;
    private static final int NORTH = 30;
    private static final int RED = 31;

    private static GameSettings settings(boolean pingDu8, boolean require258) {
        GameSettings st = new GameSettings();
        st.setPingDu8(pingDu8);
        st.setRequire258(require258);
        // 提示只跟这两个开关有关，混牌关掉让手牌编码就是它本身
        st.setHunEnabled(false);
        return st;
    }

    /**
     * 摆一手牌：座位 0 拿着传进来的 14 张，其余三家空手。
     * <p>
     * 庄家故意给 1 号：0 号坐庄的话起手 14 张会被判成天胡，天胡绕开 258 将，
     * 就测不出「被 258 卡住」这件事了。
     */
    private static Game gameWith(GameSettings st, int... handCodes) {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, false));
        }
        Game game = new Game(st, players, new Random(1), null, 0, null);
        GamePlayer me = players.get(0);
        int id = 0;
        for (int code : handCodes) {
            me.addTile(new TileItem(id++, code));
        }
        // 不是第一手，避免天胡 / 地胡绕开 258 将
        me.setFirstDraw(false);
        me.setDrawnOnce(true);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.phase = Game.Phase.TURN;
        return game;
    }

    @Test
    public void 平度八张卡住时报出哪门差几张() {
        // 123万 456万（万 6 张）+ 789条 + 789筒 + 东东：牌型已配齐，就差一门到 8 张
        Game game = gameWith(settings(true, false), WAN1, WAN2, WAN3, WAN4, WAN5, WAN6,
                TIAO7, TIAO8, TIAO9, TONG7, TONG8, TONG9, EAST, EAST);
        assertEquals("平度 8 张：万子才 6 张，还差 2 张", game.winBlockHint(0));
    }

    @Test
    public void 二五八将卡住时说明只差一对将() {
        // 123 456 万 + 789 条 + 789 筒 + 99 筒：牌型配齐，将牌是 9 筒，被「必须 2/5/8 作将」卡掉
        // （不能摆成 123456789 万，那是青龙，结构牌型不受 258 将限制）
        Game game = gameWith(settings(false, true), WAN1, WAN2, WAN3, WAN4, WAN5, WAN6,
                TIAO7, TIAO8, TIAO9, TONG7, TONG8, TONG9, TONG9, TONG9);
        assertEquals("258 做将：牌型已配齐，就差一对 2/5/8", game.winBlockHint(0));
    }

    @Test
    public void 牌型本来没成时什么都不提示() {
        Game game = gameWith(settings(true, true), WAN1, WAN4, WAN7, TIAO1, TIAO2, TIAO3,
                TIAO7, TONG7, TONG8, TONG9, EAST, SOUTH, WEST, NORTH);
        assertNull(game.winBlockHint(0));
    }

    @Test
    public void 开关没开且能胡时不提示() {
        Game game = gameWith(settings(false, false), WAN1, WAN2, WAN3, WAN4, WAN5, WAN6,
                TIAO7, TIAO8, TIAO9, TONG7, TONG8, TONG9, EAST, EAST);
        assertNull(game.winBlockHint(0));
    }

    @Test
    public void 结构牌型不受二五八将限制也不提示() {
        // 东南西北四副刻子 + 中中作将：大四喜是结构牌型，258 将卡不到它
        Game game = gameWith(settings(false, true), EAST, EAST, EAST, SOUTH, SOUTH, SOUTH,
                WEST, WEST, WEST, NORTH, NORTH, NORTH, RED, RED);
        assertNull(game.winBlockHint(0));
    }
}
