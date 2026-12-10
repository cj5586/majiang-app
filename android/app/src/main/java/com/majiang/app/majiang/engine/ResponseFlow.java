package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 响应窗口：一张牌打出去以后，谁可以吃碰杠胡、按什么优先级抢、都放弃了怎么办。
 * <p>
 * 优先级：杠 / 碰 &gt; 吃，同级按出牌人逆时针最近者优先；胡只算一家，谁先点胡谁截胡，不等别人。
 *
 * @author PC
 */
class ResponseFlow {

    private final Game game;

    ResponseFlow(Game game) {
        this.game = game;
    }

    /** 计算响应的可选操作，若有响应则进入 RESPONSE 阶段 */
    boolean prepareResponses(int discardSeat, TileItem tile) {
        Game.Pending pd = new Game.Pending();
        pd.discardSeat = discardSeat;
        pd.tile = tile;
        pd.code = tile.getCode();
        for (GamePlayer player : game.players) {
            if (player.getSeat() == discardSeat) {
                continue;
            }
            Set<Action.Type> opts = optionsForDiscard(player, tile, discardSeat);
            if (!opts.isEmpty()) {
                opts.add(Action.Type.PASS);
                pd.options.put(player.getSeat(), opts);
            }
        }
        if (pd.options.isEmpty()) {
            return false;
        }
        game.pending = pd;
        game.phase = Phase.RESPONSE;
        game.turnToken++;
        game.aiFlow.scheduleTimeout();
        game.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 某玩家对打出的牌可以做什么 */
    Set<Action.Type> optionsForDiscard(GamePlayer player, TileItem tile, int discardSeat) {
        Set<Action.Type> opts = new LinkedHashSet<>();
        int code = tile.getCode();
        boolean isHun = game.settings.isHunEnabled() && code == game.hunCode;
        // 胡
        boolean canHu = canHuOnDiscard(player, tile);
        if (canHu) {
            opts.add(Action.Type.HU);
        }
        // 混牌、花牌不能吃碰杠；已扣听的玩家只能胡
        if (isHun || Tile.isFlower(code) || player.isTingLocked()) {
            return opts;
        }
        // 2.0.0 修 BUG-015：杠/碰都要先看副露数。四副露（手把一）时再碰/杠会把手牌打到 0 张，
        // enterClaimTurn 无牌可打、超时分支空手牌直接 return，整局就卡死在这家。
        // 2.0.113：能胡就只给「胡」——同一张牌既能胡又能杠/碰时，胡优先，别让人先杠完再发现要胡。
        if (!canHu && player.countCode(code) >= 3 && player.getHand().size() % 3 == 1 && player.getMelds().size() < 4) {
            opts.add(Action.Type.GANG);
        }
        // 能胡就别再给碰 / 吃：省得先点了碰、吃完才发现还得再点一次胡
        if (!canHu && player.countCode(code) >= 2 && player.getHand().size() % 3 == 1 && player.getMelds().size() < 4) {
            opts.add(Action.Type.PENG);
        }
        if (!canHu && game.settings.isAllowChi() && !game.noChiOnDiscard && player.getSeat() == (discardSeat + 1) % 4
                && !HandShape.chiCombinations(game.claimCounts(player), code).isEmpty()
                && player.getMelds().size() < 4) {
            opts.add(Action.Type.CHI);
        }
        return opts;
    }

    /**
     * 判断某家能不能胡别人打出的这张牌。
     *
     * @param p    要判断的玩家
     * @param tile 别人刚打出的牌
     * @return 能胡返回 true
     */
    private boolean canHuOnDiscard(GamePlayer player, TileItem tile) {
        if (game.settings.isSelfDrawOnly()) {
            return false;
        }
        if (player.getHand().size() % 3 != 1) {
            return false;
        }
        WinInfo info = game.checkWinWith(player.getSeat(), tile, false, false);
        return info.isWin();
    }

    boolean handleResponseAction(int seat, Action action) {
        Game.Pending pd = game.pending;
        if (pd == null || !pd.options.containsKey(seat) || pd.responses.containsKey(seat)) {
            return false;
        }
        if (!pd.options.get(seat).contains(action.getType())) {
            return false;
        }
        pd.responses.put(seat, action.getType());
        if (action.getType() == Action.Type.CHI) {
            pd.chiChoices.put(seat, action.getChiIndex());
        }
        if (action.getType() == Action.Type.HU) {
            resolveResponses();
            return true;
        }
        if (allResponded()) {
            resolveResponses();
        }
        return true;
    }

    /**
     * 判断所有该响应的人是不是都已经表态（胡 / 碰 / 杠 / 过）。
     *
     * @return 全部表态完返回 true
     */
    private boolean allResponded() {
        if (game.pending == null) {
            return false;
        }
        return game.pending.responses.size() >= game.pending.options.size();
    }

    void resolveResponses() {
        Game.Pending pd = game.pending;
        if (pd == null) {
            return;
        }
        game.pending = null;
        game.turnToken++;
        List<Integer> huSeats = new ArrayList<>();
        for (Map.Entry<Integer, Action.Type> entry : pd.responses.entrySet()) {
            if (entry.getValue() == Action.Type.HU) {
                huSeats.add(entry.getKey());
            }
        }
        if (!huSeats.isEmpty()) {
            // 没有一炮多响：先点胡的那一家截胡，其余人不再结算
            game.settleFlow.settleHu(game.single(huSeats.get(0)), pd.qiangGang ? pd.gangSeat : pd.discardSeat, pd.tile, pd.qiangGang);
            return;
        }
        // 杠 > 碰 > 吃，同级逆时针最近者优先
        int bestSeat = -1;
        Action.Type best = null;
        for (int index = 1; index <= 3; index++) {
            int relativeSeat = (pd.discardSeat + index) % 4;
            Action.Type type = pd.responses.get(relativeSeat);
            if (type == null) {
                continue;
            }
            int pr = priority(type);
            if (pr == 0) {
                continue;
            }
            if (best == null || pr > priority(best)) {
                best = type;
                bestSeat = relativeSeat;
            }
        }
        if (bestSeat >= 0) {
            if (pd.qiangGang) {
                // 抢杠窗口全部放弃 → 继续补杠
                game.claimFlow.doBuGang(game.players.get(pd.gangSeat), pd.code);
                return;
            }
            if (best == Action.Type.GANG) {
                game.claimFlow.doMingGang(game.players.get(bestSeat), pd.tile, pd.discardSeat);
            } else if (best == Action.Type.PENG) {
                game.claimFlow.doPeng(game.players.get(bestSeat), pd.tile, pd.discardSeat);
            } else {
                Integer chiIndex = pd.chiChoices.get(bestSeat);
                game.claimFlow.doChi(game.players.get(bestSeat), pd.tile, pd.discardSeat,
                        chiIndex == null ? 0 : chiIndex);
            }
            return;
        }
        if (pd.qiangGang) {
            game.claimFlow.doBuGang(game.players.get(pd.gangSeat), pd.code);
            return;
        }
        game.phase = Phase.TURN;
        game.turnFlow.beginTurn((pd.discardSeat + 1) % 4, false);
    }

    /**
     * 响应优先级：胡 &gt; 杠 / 碰 &gt; 吃。多人同时要同一张牌时按这个排先后。
     *
     * @param t 响应类型
     * @return 数值越大越优先
     */
    private int priority(Action.Type type) {
        switch (type) {
            case HU:
                return 3;
            case GANG:
            case PENG:
                return 2;
            case CHI:
                return 1;
            default:
                return 0;
        }
    }
}
