package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import com.majiang.majiang.rule.Meld;
import com.majiang.majiang.rule.TileItem;
import com.majiang.majiang.rule.Wall;
import org.junit.After;
import org.junit.Assert;
import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 吃 / 碰 / 明杠 / 点炮胡这四条响应路径的回归用例。
 * <p>
 * 直接摆牌，不走发牌，场景完全可控：出牌人是谁、谁手里有几张什么都写死，
 * 所以失败时能确定是响应窗口本身的问题，而不是运气。
 */
public class ClaimMechanismTest {

    private ScheduledExecutorService scheduler;
    private List<GamePlayer> players;
    private Game game;

    @Before
    public void setUp() {
        scheduler = Executors.newSingleThreadScheduledExecutor();
        GameSettings st = new GameSettings();
        st.setAllowChi(true);
        st.setTurnSeconds(30);
        players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            players.add(new GamePlayer(i, "P" + i, "t" + i, false));
        }
        game = new Game(st, players, new Random(7), scheduler, 0);
        // 跳过发牌/摇混，直接摆到「轮到 0 号出牌」
        game.wall = new Wall(new Random(7));
        game.phase = Game.Phase.TURN;
        game.currentSeat = 0;
        game.dealerSeat = 0;
        for (GamePlayer p : players) {
            p.getHand().clear();
            p.setFirstDraw(false);
        }
    }

    @After
    public void tearDown() {
        scheduler.shutdownNow();
    }

    /** 给某家摆一手牌（编码见 {@link com.majiang.majiang.rule.Tile}） */
    private void hand(int seat, int... codes) {
        GamePlayer p = players.get(seat);
        p.getHand().clear();
        int id = 100 + seat * 40;
        for (int c : codes) {
            p.getHand().add(new TileItem(id++, c));
        }
    }

    /** 让 0 号打出指定牌面的牌 */
    private void discardBySeat0(int code) {
        TileItem tile = null;
        for (TileItem t : players.get(0).getHand()) {
            if (t.getCode() == code) {
                tile = t;
                break;
            }
        }
        Assert.assertNotNull("0 号手里没有这张牌：" + code, tile);
        Assert.assertTrue("出牌被拒绝", game.act(0, Action.discard(tile.getId())));
    }

    /** 三家手里都摆些不相干的牌，保证不会误响应 */
    private void quietNeighbours() {
        hand(2, 20, 20, 20, 20, 21, 21, 21, 21, 22, 22, 22, 22, 23);
        hand(3, 24, 24, 24, 24, 25, 25, 25, 25, 26, 26, 26, 26, 33);
    }

    @Test
    public void peng() {
        hand(0, 30, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3);
        // 手里两张西风；其余摆成三副刻子加两张不搭的单张，保证碰完不成胡
        hand(1, 30, 30, 0, 0, 0, 4, 4, 4, 8, 8, 8, 9, 12);
        quietNeighbours();

        discardBySeat0(30);

        Assert.assertTrue("西风打出来，手里两张西风应该能碰",
                game.currentOptions(1).contains(Action.Type.PENG));
        Assert.assertTrue("碰的请求应该被接受", game.act(1, Action.of(Action.Type.PENG)));
        Assert.assertEquals(1, players.get(1).getMelds().size());
        Assert.assertEquals(Meld.Type.PENG, players.get(1).getMelds().get(0).getType());
        Assert.assertEquals(0, players.get(1).countCode(30));
        Assert.assertEquals("碰后 hand=" + players.get(1).getHand()
                + " melds=" + players.get(1).getMelds()
                + " win=" + game.checkWinWith(1, null, true, false),
                Game.Phase.TURN, game.getPhase());
        Assert.assertEquals("碰完轮到碰牌那家出牌", 1, game.getCurrentSeat());
    }

    /**
     * 能胡的时候，碰和吃不能从按钮列表里消失：玩家可能就想先碰一手。
     * 以前这里用 !canHu 把两者挡掉，结果手里两张一样的牌也点不到「碰」。
     */
    @Test
    public void huAndPengAreBothOffered() {
        hand(0, 30, 0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4);
        // 30x3 + 123 456 789 万 + 22 条做将（258 将）：别人打西风，既胡也碰得
        hand(1, 30, 30, 0, 1, 2, 3, 4, 5, 6, 7, 8, 10, 10);
        quietNeighbours();

        discardBySeat0(30);

        Assert.assertTrue("这手牌打西风应该能胡",
                game.currentOptions(1).contains(Action.Type.HU));
        Assert.assertTrue("能胡也不能把「碰」藏起来",
                game.currentOptions(1).contains(Action.Type.PENG));
    }

    @Test
    public void chi() {
        hand(0, 1, 0, 0, 0, 2, 2, 2, 3, 3, 3, 4, 4, 4, 5);
        hand(1, 2, 3, 6, 6, 6, 7, 7, 7, 8, 8, 8, 18, 19);
        quietNeighbours();

        discardBySeat0(1);

        Assert.assertTrue("下家应该能吃 2 万",
                game.currentOptions(1).contains(Action.Type.CHI));
        Assert.assertFalse("只有下家能吃", game.currentOptions(2).contains(Action.Type.CHI));
        Assert.assertTrue("吃的请求应该被接受", game.act(1, Action.chi(0)));
        Assert.assertEquals(1, players.get(1).getMelds().size());
        Assert.assertEquals(Meld.Type.CHI, players.get(1).getMelds().get(0).getType());
        Assert.assertEquals(0, players.get(1).countCode(2));
        Assert.assertEquals(0, players.get(1).countCode(3));
    }

    @Test
    public void mingGang() {
        hand(0, 30, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3);
        hand(1, 30, 30, 30, 4, 4, 4, 4, 5, 5, 5, 6, 6, 7);
        quietNeighbours();

        discardBySeat0(30);

        Assert.assertTrue("手里三张西风应该能明杠",
                game.currentOptions(1).contains(Action.Type.GANG));
        Assert.assertTrue("明杠的请求应该被接受", game.act(1, Action.of(Action.Type.GANG)));
        Assert.assertEquals(1, players.get(1).getMelds().size());
        Assert.assertEquals(Meld.Type.MING_GANG, players.get(1).getMelds().get(0).getType());
        Assert.assertEquals(0, players.get(1).countCode(30));
        Assert.assertEquals("杠完应该轮到杠牌那家", 1, game.getCurrentSeat());
    }

    @Test
    public void huOnDiscard() {
        hand(0, 10, 11, 11, 11, 12, 12, 12, 13, 13, 13, 14, 14, 14, 15);
        // 123 万 + 456 万 + 789 万 + 111 条 + 单吊 2 条，等 2 条
        hand(1, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 9, 10);
        quietNeighbours();

        discardBySeat0(10);

        Assert.assertTrue("单吊 2 条，别人打出来应该能胡",
                game.currentOptions(1).contains(Action.Type.HU));
        Assert.assertTrue("胡的请求应该被接受", game.act(1, Action.of(Action.Type.HU)));
        Assert.assertEquals(Game.Phase.FINISHED, game.getPhase());
    }
}
