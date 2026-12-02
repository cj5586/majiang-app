package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.entity.MeldType;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 吃 / 碰 / 杠：别人打出的牌被要走、四张凑齐开杠、暗杠续杠的分数与抢杠窗口。
 * <p>
 * 杠完都要从牌尾补一张，所以动作收尾统一回到 {@link TurnFlow#beginTurn(int, boolean)}。
 *
 * @author PC
 */
class ClaimFlow {

    private final Game g;

    ClaimFlow(Game game) {
        this.g = game;
    }

    /** 被别人要走的那张牌从牌海里撤掉 */
    void removeDiscard(int fromSeat, TileItem tile) {
        List<TileItem> ds = g.players.get(fromSeat).getDiscards();
        for (int i = ds.size() - 1; i >= 0; i--) {
            if (ds.get(i).getId() == tile.getId()) {
                ds.remove(i);
                // 公共牌河里也要一起撤掉，否则被吃碰杠走的那张还会留在桌上
                for (int j = g.discardLine.size() - 1; j >= 0; j--) {
                    if (g.discardLine.get(j).getId() == tile.getId()) {
                        g.discardLine.remove(j);
                        break;
                    }
                }
                return;
            }
        }
    }

    /**
     * 把「别人给的那张」摆到副露的来路那一头：上家给的放最左、对家给的放中间、下家给的放最右。
     * 前端照着这个位置把那一张横过来，开杠时按它指向的人收分。
     * 碰和直杠的牌点数都一样，挪顺序不影响任何判定。
     */
    private void arrangeClaimed(List<TileItem> tiles, TileItem claimed, int ownerSeat, int fromSeat) {
        if (tiles.size() < 3 || fromSeat < 0 || fromSeat == ownerSeat) {
            return;
        }
        int rel = (fromSeat - ownerSeat + 4) % 4;   // 1 下家、2 对家、3 上家
        int target = rel == 3 ? 0 : (rel == 2 ? 1 : tiles.size() - 1);
        int cur = -1;
        for (int i = 0; i < tiles.size(); i++) {
            if (tiles.get(i).getId() == claimed.getId()) {
                cur = i;
                break;
            }
        }
        if (cur < 0 || cur == target) {
            return;
        }
        tiles.remove(cur);
        tiles.add(target, claimed);
    }

    void doPeng(GamePlayer p, TileItem tile, int fromSeat) {
        int code = tile.getCode();
        if (g.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = p.takeByCode(code, 2, g.hunExcludeCode());
        if (taken.size() < 2) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        arrangeClaimed(tiles, tile, p.getSeat(), fromSeat);
        p.getMelds().add(new Meld(MeldType.PENG, tiles, fromSeat, code));
        p.sortHand();
        removeDiscard(fromSeat, tile);
        if (fromSeat >= 0) {
            g.lastDiscardTile = null;
        }
        g.log(p.getName() + " 碰「" + Tile.name(code) + "」");
        hintClaimWin(p);
        g.settleFlow.enterClaimTurn(p.getSeat());
    }

    void doChi(GamePlayer p, TileItem tile, int fromSeat, int chiIndex) {
        int code = tile.getCode();
        List<int[]> combos = HandShape.chiCombinations(g.claimCounts(p), code);
        if (combos.isEmpty()) {
            return;
        }
        // BUG-018：组合号越界以前被 clamp 成最后一个，玩家点的是 A 却吃成 B。
        // 组合号是前端按自己拿到的那份清单点出来的，对不上说明状态已过期，宁可不吃。
        if (chiIndex < 0 || chiIndex >= combos.size()) {
            g.log(p.getName() + " 吃牌组合号无效：" + chiIndex + "/" + combos.size());
            return;
        }
        int[] combo = combos.get(chiIndex);
        int hun = g.hunExcludeCode();
        List<TileItem> taken = new ArrayList<>();
        for (int c : combo) {
            taken.addAll(p.takeByCode(c, 1, hun));
        }
        if (taken.size() < 2) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        tiles.sort((a, b) -> a.getCode() - b.getCode());
        p.getMelds().add(new Meld(MeldType.CHI, tiles, fromSeat, code));
        p.sortHand();
        removeDiscard(fromSeat, tile);
        StringBuilder sb = new StringBuilder();
        for (TileItem t : tiles) {
            sb.append(t.name()).append(" ");
        }
        g.log(p.getName() + " 吃「" + sb.toString().trim() + "」");
        hintClaimWin(p);
        g.settleFlow.enterClaimTurn(p.getSeat());
    }

    /**
     * 碰 / 吃 完这一手正好凑成胡牌牌型：不替玩家直接结算，只在日志里点一句。
     * <p>
     * 有人碰牌是想接着做牌，不是想胡，自动跳结算太突兀；牌留在手上，由他自己点牌桌中间那个大「胡」结算。
     */
    private void hintClaimWin(GamePlayer p) {
        if (g.checkWinWith(p.getSeat(), null, true, false).isWin()) {
            g.log(p.getName() + " 这一手已经成胡，点「胡」结算");
        }
    }

    void doMingGang(GamePlayer p, TileItem tile, int fromSeat) {
        int code = tile.getCode();
        if (g.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = p.takeByCode(code, 3, g.hunExcludeCode());
        if (taken.size() < 3) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        arrangeClaimed(tiles, tile, p.getSeat(), fromSeat);
        p.getMelds().add(new Meld(MeldType.MING_GANG, tiles, fromSeat, code));
        removeDiscard(fromSeat, tile);
        GamePlayer from = g.players.get(fromSeat);
        int pay = ScoreBook.dealerDouble(1, fromSeat, p.getSeat(), g.dealerSeat);
        from.addScore(-pay);
        from.setGangScore(from.getGangScore() - pay);
        p.addScore(pay);
        p.setGangScore(p.getGangScore() + pay);
        g.log(p.getName() + " 直杠「" + Tile.name(code) + "」，+" + pay + " 分（" + from.getName() + " 付）");
        g.turnFlow.beginTurn(p.getSeat(), true);
    }

    void doAnGang(GamePlayer p, int code) {
        if (g.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = p.takeByCode(code, 4, g.hunExcludeCode());
        if (taken.size() < 4) {
            return;
        }
        p.getMelds().add(new Meld(MeldType.AN_GANG, taken, -1, code));
        int total = 0;
        for (GamePlayer o : g.players) {
            if (o.getSeat() != p.getSeat()) {
                int pay = ScoreBook.dealerDouble(2, o.getSeat(), p.getSeat(), g.dealerSeat);
                o.addScore(-pay);
                o.setGangScore(o.getGangScore() - pay);
                p.addScore(pay);
                p.setGangScore(p.getGangScore() + pay);
                total += pay;
            }
        }
        g.log(p.getName() + " 暗杠「" + Tile.name(code) + "」，+" + total + " 分（三家各付 2 分，牵扯庄家翻倍）");
        g.turnFlow.beginTurn(p.getSeat(), true);
    }

    void doBuGang(GamePlayer p, int code) {
        if (g.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = p.takeByCode(code, 1, g.hunExcludeCode());
        if (taken.isEmpty()) {
            return;
        }
        Meld target = null;
        for (Meld m : p.getMelds()) {
            if (m.getType() == MeldType.PENG && m.code() == code) {
                target = m;
                break;
            }
        }
        if (target == null) {
            return;
        }
        target.setType(MeldType.BU_GANG);
        target.getTiles().add(taken.get(0));
        // 续杠这 1 分谁掏：看当初碰的是谁打的那张牌（副露里横着摆的那张指向谁，就是谁点的），
        // 只有那一家付——不是三家都付；三家都付的只有暗杠（每家 2 分）
        int payer = target.getFromSeat();
        if (payer >= 0 && payer != p.getSeat()) {
            GamePlayer from = g.players.get(payer);
            int pay = ScoreBook.dealerDouble(1, payer, p.getSeat(), g.dealerSeat);
            from.addScore(-pay);
            from.setGangScore(from.getGangScore() - pay);
            p.addScore(pay);
            p.setGangScore(p.getGangScore() + pay);
            g.log(p.getName() + " 续杠「" + Tile.name(code) + "」，+" + pay + " 分（" + from.getName()
                    + " 付，当初碰的就是他打的）");
        } else {
            g.log(p.getName() + " 续杠「" + Tile.name(code) + "」（这副碰没有来路，不计杠分）");
        }
        g.turnFlow.beginTurn(p.getSeat(), true);
    }

    /** 续杠前先给其他玩家抢杠胡的机会 */
    void offerQiangGang(GamePlayer p, int code) {
        Game.Pending pd = new Game.Pending();
        pd.qiangGang = true;
        pd.gangSeat = p.getSeat();
        pd.discardSeat = p.getSeat();
        pd.code = code;
        pd.tile = new TileItem(-1, code);
        for (GamePlayer o : g.players) {
            if (o.getSeat() == p.getSeat() || g.settings.isSelfDrawOnly()) {
                continue;
            }
            if (o.getHand().size() % 3 != 1) {
                continue;
            }
            WinInfo info = g.checkWinWith(o.getSeat(), pd.tile, false, true);
            if (info.isWin()) {
                Set<Action.Type> opts = new LinkedHashSet<>();
                opts.add(Action.Type.HU);
                opts.add(Action.Type.PASS);
                pd.options.put(o.getSeat(), opts);
            }
        }
        if (pd.options.isEmpty()) {
            doBuGang(p, code);
            return;
        }
        g.pending = pd;
        g.phase = Phase.QIANG_GANG;
        g.turnToken++;
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
    }
}
