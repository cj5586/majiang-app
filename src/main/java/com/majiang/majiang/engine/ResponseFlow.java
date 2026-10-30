package com.majiang.majiang.engine;

import com.majiang.majiang.engine.Game.Phase;
import com.majiang.majiang.rule.HandShape;
import com.majiang.majiang.rule.Tile;
import com.majiang.majiang.rule.TileItem;
import com.majiang.majiang.rule.WinInfo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 响应窗口：一张牌打出去以后，谁可以吃碰杠胡、按什么优先级抢、都放弃了怎么办。
 * <p>
 * 优先级：杠 / 碰 &gt; 吃，同级按出牌人逆时针最近者优先；胡直接结算，不等别人。
 *
 * @author PC
 */
class ResponseFlow {

    private final Game g;

    ResponseFlow(Game game) {
        this.g = game;
    }

    /** 计算响应的可选操作，若有响应则进入 RESPONSE 阶段 */
    boolean prepareResponses(int discardSeat, TileItem tile) {
        Game.Pending pd = new Game.Pending();
        pd.discardSeat = discardSeat;
        pd.tile = tile;
        pd.code = tile.getCode();
        for (GamePlayer p : g.players) {
            if (p.getSeat() == discardSeat) {
                continue;
            }
            Set<Action.Type> opts = optionsForDiscard(p, tile, discardSeat);
            if (!opts.isEmpty()) {
                opts.add(Action.Type.PASS);
                pd.options.put(p.getSeat(), opts);
            }
        }
        if (pd.options.isEmpty()) {
            return false;
        }
        g.pending = pd;
        g.phase = Phase.RESPONSE;
        g.turnToken++;
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 某玩家对打出的牌可以做什么 */
    Set<Action.Type> optionsForDiscard(GamePlayer p, TileItem tile, int discardSeat) {
        Set<Action.Type> opts = new LinkedHashSet<>();
        int code = tile.getCode();
        boolean isHun = g.settings.isHunEnabled() && code == g.hunCode;
        // 胡
        boolean canHu = canHuOnDiscard(p, tile);
        if (canHu) {
            opts.add(Action.Type.HU);
        }
        // 混牌、花牌不能吃碰杠；已扣听的玩家只能胡
        if (isHun || Tile.isFlower(code) || p.isTingLocked()) {
            return opts;
        }
        if (p.countCode(code) >= 3 && p.getHand().size() % 3 == 1) {
            opts.add(Action.Type.GANG);
        }
        // 能胡也照给碰 / 吃：想先碰一手、或者只想要碰不要胡的，按钮得点得到。
        // 选了碰/吃就等于放弃这次点炮胡，resolveResponses 会给「有胡却没响应」的人记过胡。
        if (p.countCode(code) >= 2) {
            opts.add(Action.Type.PENG);
        }
        if (g.settings.isAllowChi() && !g.noChiOnDiscard && p.getSeat() == (discardSeat + 1) % 4
                && !HandShape.chiCombinations(g.claimCounts(p), code).isEmpty()
                && p.getMelds().size() < 4) {
            opts.add(Action.Type.CHI);
        }
        return opts;
    }

    private boolean canHuOnDiscard(GamePlayer p, TileItem tile) {
        if (g.settings.isSelfDrawOnly() || p.isPassHu()) {
            return false;
        }
        if (p.getHand().size() % 3 != 1) {
            return false;
        }
        WinInfo info = g.checkWinWith(p.getSeat(), tile, false, false);
        return info.isWin();
    }

    boolean handleResponseAction(int seat, Action action) {
        Game.Pending pd = g.pending;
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
        if (action.getType() == Action.Type.HU && !"ALL".equalsIgnoreCase(g.settings.getMultiWinMode())) {
            resolveResponses();
            return true;
        }
        if (allResponded()) {
            resolveResponses();
        }
        return true;
    }

    private boolean allResponded() {
        if (g.pending == null) {
            return false;
        }
        return g.pending.responses.size() >= g.pending.options.size();
    }

    void resolveResponses() {
        Game.Pending pd = g.pending;
        if (pd == null) {
            return;
        }
        g.pending = null;
        g.turnToken++;
        List<Integer> huSeats = new ArrayList<>();
        for (Map.Entry<Integer, Action.Type> e : pd.responses.entrySet()) {
            if (e.getValue() == Action.Type.HU) {
                huSeats.add(e.getKey());
            }
        }
        if (!huSeats.isEmpty()) {
            List<Integer> winners;
            if ("ALL".equalsIgnoreCase(g.settings.getMultiWinMode())) {
                winners = huSeats;
            } else {
                winners = g.single(nearest(pd.discardSeat, huSeats));
            }
            g.settleFlow.settleHu(winners, pd.qiangGang ? pd.gangSeat : pd.discardSeat, pd.tile, pd.qiangGang);
            return;
        }
        // 能胡不胡：过胡
        for (Map.Entry<Integer, Set<Action.Type>> e : pd.options.entrySet()) {
            if (e.getValue().contains(Action.Type.HU)) {
                g.players.get(e.getKey()).setPassHu(true);
            }
        }
        // 杠 > 碰 > 吃，同级逆时针最近者优先
        int bestSeat = -1;
        Action.Type best = null;
        for (int d = 1; d <= 3; d++) {
            int s = (pd.discardSeat + d) % 4;
            Action.Type t = pd.responses.get(s);
            if (t == null) {
                continue;
            }
            int pr = priority(t);
            if (pr == 0) {
                continue;
            }
            if (best == null || pr > priority(best)) {
                best = t;
                bestSeat = s;
            }
        }
        if (bestSeat >= 0) {
            if (pd.qiangGang) {
                // 抢杠窗口全部放弃 → 继续补杠
                g.claimFlow.doBuGang(g.players.get(pd.gangSeat), pd.code);
                return;
            }
            if (best == Action.Type.GANG) {
                g.claimFlow.doMingGang(g.players.get(bestSeat), pd.tile, pd.discardSeat);
            } else if (best == Action.Type.PENG) {
                g.claimFlow.doPeng(g.players.get(bestSeat), pd.tile, pd.discardSeat);
            } else {
                Integer chiIndex = pd.chiChoices.get(bestSeat);
                g.claimFlow.doChi(g.players.get(bestSeat), pd.tile, pd.discardSeat,
                        chiIndex == null ? 0 : chiIndex);
            }
            return;
        }
        if (pd.qiangGang) {
            g.claimFlow.doBuGang(g.players.get(pd.gangSeat), pd.code);
            return;
        }
        g.phase = Phase.TURN;
        g.turnFlow.beginTurn((pd.discardSeat + 1) % 4, false);
    }

    private int priority(Action.Type t) {
        switch (t) {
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

    private int nearest(int fromSeat, List<Integer> seats) {
        int best = seats.get(0);
        int bestDist = 9;
        for (int s : seats) {
            int d = (s - fromSeat + 4) % 4;
            if (d < bestDist) {
                bestDist = d;
                best = s;
            }
        }
        return best;
    }
}
