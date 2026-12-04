package com.majiang.app.majiang.engine;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.entity.MeldType;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.TileItem;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * O-10：响应窗口与座位入口的边界。
 *
 * <p>三件事：四副露之后不许再碰（碰了手牌归零、enterClaimTurn 无牌可打就卡死这局）、
 * 空手牌进来不能崩、座位只能靠合法 token 找到（接口鉴权的最后一道）。
 */
public class ResponseGuardTest {

    private static final int W1 = 0, W9 = 8, O5 = 22;

    private static GameSettings settings() {
        GameSettings st = new GameSettings();
        st.setHunEnabled(false);
        return st;
    }

    private static Game gameWith(List<GamePlayer> players) {
        Game game = new Game(settings(), players, new Random(1), null, 0, null);
        game.dealerSeat = 1;
        game.currentSeat = 0;
        game.phase = Game.Phase.TURN;
        return game;
    }

    private static List<GamePlayer> players() {
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            players.add(new GamePlayer(seat, "P" + seat, "t" + seat, false));
        }
        return players;
    }

    /** 给这一座挂一副碰：三张同码牌 */
    private static void addPeng(GamePlayer p, int code) {
        List<TileItem> tiles = new ArrayList<>();
        tiles.add(new TileItem(code, code));
        tiles.add(new TileItem(code, code));
        tiles.add(new TileItem(code, code));
        p.getMelds().add(new Meld(MeldType.PENG, tiles, 1, code));
    }

    @Test
    public void 四副露之后不许再碰() {
        List<GamePlayer> players = players();
        GamePlayer me = players.get(0);
        for (int i = 0; i < 4; i++) {
            addPeng(me, i);   // 四副露（手把一）
        }
        // 手牌按「3n+1」摆，且真有两张 5 筒——正常牌局凑不到，这里专门把闸门顶到边界
        me.addTile(new TileItem(100, O5));
        me.addTile(new TileItem(101, O5));
        me.addTile(new TileItem(102, W1));
        me.addTile(new TileItem(103, W1));
        Game game = gameWith(players);

        Set<Action.Type> opts = game.responseFlow.optionsForDiscard(me, new TileItem(-1, O5), 1);
        assertFalse("四副露再碰会把手牌打到 0 张：" + opts, opts.contains(Action.Type.PENG));
        assertFalse("四副露也不该给杠：" + opts, opts.contains(Action.Type.GANG));
        assertFalse("四副露也不该给吃：" + opts, opts.contains(Action.Type.CHI));
    }

    @Test
    public void 三副露时照常能碰() {
        List<GamePlayer> players = players();
        GamePlayer me = players.get(0);
        for (int i = 0; i < 3; i++) {
            addPeng(me, i);
        }
        // 手牌别凑成胡型：3 副露 + 两张 5 筒 + 两张散张，打出去的 5 筒只够碰、不够胡
        me.addTile(new TileItem(100, O5));
        me.addTile(new TileItem(101, O5));
        me.addTile(new TileItem(102, W1));
        me.addTile(new TileItem(103, W9));
        Game game = gameWith(players);

        Set<Action.Type> opts = game.responseFlow.optionsForDiscard(me, new TileItem(-1, O5), 1);
        assertTrue("三副露还能碰：" + opts, opts.contains(Action.Type.PENG));
    }

    @Test
    public void 空手牌进来不崩也不给吃碰() {
        List<GamePlayer> players = players();
        GamePlayer me = players.get(0);
        Game game = gameWith(players);

        Set<Action.Type> opts = game.responseFlow.optionsForDiscard(me, new TileItem(-1, O5), 1);
        assertNotNull(opts);
        assertTrue("空手牌没有任何响应：" + opts, opts.isEmpty());
    }

    @Test
    public void 座位只能靠有效token找到() {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r-token", "测试房", settings(), false, scheduler, 0);
            room.addHuman("爸爸", "t1");

            assertNotNull("自己的 token 必须能找到座位", room.findByToken("t1"));
            assertNull("别人的 token 不能落到别人座位上", room.findByToken("t2"));
            assertNull("空 token 直接返回 null", room.findByToken(null));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 出牌人手牌为空时判胡入口不抛() {
        // 空手牌 + 庄家位：canHuOnDiscard 里 size%3 先判，不该摸到 counts 越界
        List<GamePlayer> players = players();
        Game game = gameWith(players);
        assertEquals(0, players.get(0).getHand().size());
        assertFalse("空手牌不给胡",
                game.responseFlow.optionsForDiscard(players.get(0), new TileItem(-1, O5), 1)
                        .contains(Action.Type.HU));
    }
}
