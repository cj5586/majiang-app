package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.TileItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * 「碰就是碰，碰完只能出牌」的按钮与入口闸门。
 * <p>
 * 产品口径（2.0.113 定）：胡只认自摸或点炮，一手之内只可能发生一件事——
 * 能胡就只给「胡」，碰得下来就说明当时胡不了，碰完必须出牌，不存在「先碰再点胡」。
 * <p>
 * 这几条以前是漏洞：碰完 {@code enterClaimTurn} 里 {@code lastDrawTile=null}，
 * 但 TURN 阶段只要牌型凑齐就照样给「胡」按钮，点下去按自摸结算（三家付），分全错。
 */
public class HuPriorityTest {

    /* 编码见 Tile.java：万 0-8、条 9-17、筒 18-26、东南西北 27-30、中发白 31-33 */
    private static final int WAN1 = 0, WAN2 = 1, WAN3 = 2;
    private static final int WAN4 = 3, WAN5 = 4, WAN6 = 5;
    private static final int WAN7 = 6, WAN8 = 7, WAN9 = 8;
    private static final int TONG5 = 22;
    private static final int TONG7 = 24, TONG8 = 25, TONG9 = 26;

    private static GameSettings settings() {
        GameSettings st = new GameSettings();
        // 只看「能不能胡 / 给不给按钮」，把规则开关都关掉，免得被 258 将、平度卡住
        st.setHunEnabled(false);
        st.setRequire258(false);
        st.setPingDu8(false);
        return st;
    }

    private static Game gameWith(int... handCodes) {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, false));
        }
        Game game = new Game(settings(), players, new Random(1), null, 0, null);
        GamePlayer me = players.get(0);
        int id = 0;
        for (int code : handCodes) {
            me.addTile(new TileItem(id++, code));
        }
        me.setFirstDraw(false);
        me.setDrawnOnce(true);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.phase = Game.Phase.TURN;
        return game;
    }

    /** 123万 456万 789万 789筒 99筒 = 四副 + 将，标准胡型（14 张） */
    private static Game winningHand() {
        return gameWith(WAN1, WAN2, WAN3, WAN4, WAN5, WAN6, WAN7, WAN8, WAN9,
                TONG7, TONG8, TONG9, TONG9, TONG9);
    }

    @Test
    public void 刚摸完牌且牌型已成时给胡按钮() {
        Game game = winningHand();
        game.lastDrawTile = game.players.get(0).getHand().get(13);
        Set<Action.Type> opts = game.currentOptions(0);
        assertTrue("摸完牌成胡就该给胡：" + opts, opts.contains(Action.Type.HU));
    }

    @Test
    public void 碰完这一手没摸牌就不给胡按钮() {
        Game game = winningHand();
        game.lastDrawTile = null;          // 碰 / 吃 后 enterClaimTurn 就是这么清的
        Set<Action.Type> opts = game.currentOptions(0);
        assertFalse("碰完只能出牌，不该有胡按钮：" + opts, opts.contains(Action.Type.HU));
        assertTrue("碰完必须能出牌：" + opts, opts.contains(Action.Type.DISCARD));
    }

    @Test
    public void 没摸牌时直接点胡会被入口拒掉() {
        Game game = winningHand();
        game.lastDrawTile = null;
        boolean accepted = game.turnFlow.handleTurnAction(game.players.get(0), Action.of(Action.Type.HU));
        assertFalse("碰完点胡必须被拒，不能按自摸三家付", accepted);
        assertEquals("被拒后牌局不能结算", Game.Phase.TURN, game.phase);
    }

    @Test
    public void 别人打的牌能胡时只给胡不给碰() {
        // 手上 123万 456万 789万 55筒 99筒（13 张），再来一张 5筒就成胡
        // ——同一张牌按牌面也够碰（手上有两张 5筒），但按钮只能给「胡」
        Game game = gameWith(WAN1, WAN2, WAN3, WAN4, WAN5, WAN6, WAN7, WAN8, WAN9,
                TONG5, TONG5, TONG9, TONG9);
        Set<Action.Type> opts = game.responseFlow.optionsForDiscard(
                game.players.get(0), new TileItem(-1, TONG5), 1);
        assertTrue("能胡就要给胡：" + opts, opts.contains(Action.Type.HU));
        assertFalse("能胡就别再给碰：" + opts, opts.contains(Action.Type.PENG));
        assertFalse("能胡就别再给杠：" + opts, opts.contains(Action.Type.GANG));
        assertFalse("能胡就别再给吃：" + opts, opts.contains(Action.Type.CHI));
    }
}
