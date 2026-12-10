package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.entity.MeldType;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.ArrayList;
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

    private final Game game;

    ClaimFlow(Game game) {
        this.game = game;
    }

    /** 被别人要走的那张牌从牌海里撤掉 */
    void removeDiscard(int fromSeat, TileItem tile) {
        List<TileItem> ds = game.players.get(fromSeat).getDiscards();
        for (int index = ds.size() - 1; index >= 0; index--) {
            if (ds.get(index).getId() == tile.getId()) {
                ds.remove(index);
                // 公共牌河里也要一起撤掉，否则被吃碰杠走的那张还会留在桌上
                for (int discardIndex = game.discardLine.size() - 1; discardIndex >= 0; discardIndex--) {
                    if (game.discardLine.get(discardIndex).getId() == tile.getId()) {
                        game.discardLine.remove(discardIndex);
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
        for (int index = 0; index < tiles.size(); index++) {
            if (tiles.get(index).getId() == claimed.getId()) {
                cur = index;
                break;
            }
        }
        if (cur < 0 || cur == target) {
            return;
        }
        tiles.remove(cur);
        tiles.add(target, claimed);
    }

    void doPeng(GamePlayer player, TileItem tile, int fromSeat) {
        int code = tile.getCode();
        if (game.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = player.takeByCode(code, 2, game.hunExcludeCode());
        if (taken.size() < 2) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        arrangeClaimed(tiles, tile, player.getSeat(), fromSeat);
        player.getMelds().add(new Meld(MeldType.PENG, tiles, fromSeat, code));
        player.sortHand();
        removeDiscard(fromSeat, tile);
        if (fromSeat >= 0) {
            game.lastDiscardTile = null;
        }
        game.log(player.getName() + " 碰「" + Tile.name(code) + "」");
        game.settleFlow.enterClaimTurn(player.getSeat());
    }

    void doChi(GamePlayer player, TileItem tile, int fromSeat, int chiIndex) {
        int code = tile.getCode();
        List<int[]> combos = HandShape.chiCombinations(game.claimCounts(player), code);
        if (combos.isEmpty()) {
            return;
        }
        // BUG-018：组合号越界以前被 clamp 成最后一个，玩家点的是 A 却吃成 B。
        // 组合号是前端按自己拿到的那份清单点出来的，对不上说明状态已过期，宁可不吃。
        if (chiIndex < 0 || chiIndex >= combos.size()) {
            game.log(player.getName() + " 吃牌组合号无效：" + chiIndex + "/" + combos.size());
            return;
        }
        int[] combo = combos.get(chiIndex);
        int hun = game.hunExcludeCode();
        List<TileItem> taken = new ArrayList<>();
        for (int tileCode : combo) {
            taken.addAll(player.takeByCode(tileCode, 1, hun));
        }
        if (taken.size() < 2) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        tiles.sort((firstTile, secondTile) -> firstTile.getCode() - secondTile.getCode());
        player.getMelds().add(new Meld(MeldType.CHI, tiles, fromSeat, code));
        player.sortHand();
        removeDiscard(fromSeat, tile);
        StringBuilder sb = new StringBuilder();
        for (TileItem tileitem : tiles) {
            sb.append(tileitem.name()).append(" ");
        }
        game.log(player.getName() + " 吃「" + sb.toString().trim() + "」");
        game.settleFlow.enterClaimTurn(player.getSeat());
    }

    /* 2.0.113：删掉 hintClaimWin「这一手已经成胡，点胡结算」。
       产品口径：碰就是碰、碰完只能出牌，不存在「先碰再点胡」。
       这张牌真能胡的话，ResponseFlow 一开始就只给「胡」、不给「碰」，
       所以碰得下来本身就说明胡不了；再提示一次反而诱导玩家点出一个非法动作。 */

    void doMingGang(GamePlayer player, TileItem tile, int fromSeat) {
        int code = tile.getCode();
        if (game.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = player.takeByCode(code, 3, game.hunExcludeCode());
        if (taken.size() < 3) {
            return;
        }
        List<TileItem> tiles = new ArrayList<>(taken);
        tiles.add(tile);
        arrangeClaimed(tiles, tile, player.getSeat(), fromSeat);
        player.getMelds().add(new Meld(MeldType.MING_GANG, tiles, fromSeat, code));
        removeDiscard(fromSeat, tile);
        GamePlayer from = game.players.get(fromSeat);
        int pay = ScoreBook.dealerDouble(1, fromSeat, player.getSeat(), game.dealerSeat);
        from.addScore(-pay);
        from.setGangScore(from.getGangScore() - pay);
        player.addScore(pay);
        player.setGangScore(player.getGangScore() + pay);
        game.log(player.getName() + " 直杠「" + Tile.name(code) + "」，+" + pay + " 分（" + from.getName() + " 付）");
        game.turnFlow.beginTurn(player.getSeat(), true);
    }

    void doAnGang(GamePlayer currentPlayer, int code) {
        if (game.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = currentPlayer.takeByCode(code, 4, game.hunExcludeCode());
        if (taken.size() < 4) {
            return;
        }
        currentPlayer.getMelds().add(new Meld(MeldType.AN_GANG, taken, -1, code));
        int total = 0;
        for (GamePlayer player : game.players) {
            if (player.getSeat() != currentPlayer.getSeat()) {
                int pay = ScoreBook.dealerDouble(2, player.getSeat(), currentPlayer.getSeat(), game.dealerSeat);
                player.addScore(-pay);
                player.setGangScore(player.getGangScore() - pay);
                currentPlayer.addScore(pay);
                currentPlayer.setGangScore(currentPlayer.getGangScore() + pay);
                total += pay;
            }
        }
        game.log(currentPlayer.getName() + " 暗杠「" + Tile.name(code) + "」，+" + total + " 分（三家各付 2 分，牵扯庄家翻倍）");
        game.turnFlow.beginTurn(currentPlayer.getSeat(), true);
    }

    void doBuGang(GamePlayer player, int code) {
        if (game.isHunCode(code)) {
            return;
        }
        List<TileItem> taken = player.takeByCode(code, 1, game.hunExcludeCode());
        if (taken.isEmpty()) {
            return;
        }
        Meld target = null;
        for (Meld meld : player.getMelds()) {
            if (meld.getType() == MeldType.PENG && meld.code() == code) {
                target = meld;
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
        if (payer >= 0 && payer != player.getSeat()) {
            GamePlayer from = game.players.get(payer);
            int pay = ScoreBook.dealerDouble(1, payer, player.getSeat(), game.dealerSeat);
            from.addScore(-pay);
            from.setGangScore(from.getGangScore() - pay);
            player.addScore(pay);
            player.setGangScore(player.getGangScore() + pay);
            game.log(player.getName() + " 续杠「" + Tile.name(code) + "」，+" + pay + " 分（" + from.getName()
                    + " 付，当初碰的就是他打的）");
        } else {
            game.log(player.getName() + " 续杠「" + Tile.name(code) + "」（这副碰没有来路，不计杠分）");
        }
        game.turnFlow.beginTurn(player.getSeat(), true);
    }

    /** 续杠前先给其他玩家抢杠胡的机会 */
    void offerQiangGang(GamePlayer currentPlayer, int code) {
        Game.Pending pd = new Game.Pending();
        pd.qiangGang = true;
        pd.gangSeat = currentPlayer.getSeat();
        pd.discardSeat = currentPlayer.getSeat();
        pd.code = code;
        pd.tile = new TileItem(-1, code);
        for (GamePlayer player : game.players) {
            if (player.getSeat() == currentPlayer.getSeat() || game.settings.isSelfDrawOnly()) {
                continue;
            }
            if (player.getHand().size() % 3 != 1) {
                continue;
            }
            WinInfo info = game.checkWinWith(player.getSeat(), pd.tile, false, true);
            if (info.isWin()) {
                Set<Action.Type> opts = new LinkedHashSet<>();
                opts.add(Action.Type.HU);
                opts.add(Action.Type.PASS);
                pd.options.put(player.getSeat(), opts);
            }
        }
        if (pd.options.isEmpty()) {
            doBuGang(currentPlayer, code);
            return;
        }
        game.pending = pd;
        game.phase = Phase.QIANG_GANG;
        game.turnToken++;
        game.aiFlow.scheduleTimeout();
        game.aiFlow.maybeTriggerAi();
    }
}
