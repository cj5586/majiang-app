package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.NiuRules;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 扭花与扭牌：花牌当场算分、四风 / 幺鸡东南 / 中发白 亮出去从牌尾补牌。
 * <p>
 * 补牌一律从牌尾摸，从正面补等于占了别人的牌，手牌张数一乱就成了相公。
 *
 * @author PC
 */
class NiuFlow {

    private final Game g;

    NiuFlow(Game game) {
        this.g = game;
    }

    /**
     * 扭花：手里的花牌亮出门前，明花每家 1 分、暗花（同时扭两张）每家 2 分，当场结清，再从牌尾补牌。
     *
     * <p>{@code gain} 是**每家**要付的分，不是总数：扭一张收三家共 3 分，
     * 同时扭两张收三家共 6 分（原来乘了张数，两张花每家要付 4 分，跟规矩对不上）。
     */
    void doNiuHua(GamePlayer p) {
        int n = p.getFlowers().size();
        if (n == 0) {
            return;
        }
        int per = n >= 2 ? 2 : 1;
        int gain = per;
        StringBuilder names = new StringBuilder();
        // 扭出去的花牌：从手牌里拿出来亮在门前，一直留到本局结束（看得见谁扭了什么），
        // 亮出去几张就从牌墙补回几张，手牌张数始终不变
        for (TileItem t : p.getFlowers()) {
            names.append(t.name());
            p.getHand().remove(t);
            p.getFlowersOut().add(t);
        }
        p.getFlowers().clear();
        for (GamePlayer o : g.players) {
            if (o.getSeat() != p.getSeat()) {
                o.addScore(-gain);
                o.setFlowerScore(o.getFlowerScore() - gain);
                p.addScore(gain);
                p.setFlowerScore(p.getFlowerScore() + gain);
            }
        }
        g.log(p.getName() + " 扭花「" + names + "」，"
                + (per >= 2 ? "暗花，每家 " : "明花，每家 ") + gain + " 分");
        // 扭花补牌一律从**牌尾**摸（跟杠、扭牌一个规矩），从正面补就等于占了别人的牌，
        // 手牌张数、牌墙顺序都会乱，最后就成了打不成牌的相公
        for (int i = 0; i < n; i++) {
            TileItem t = g.wall.drawFromTail();
            if (t == null) {
                g.settleFlow.settleDraw();
                return;
            }
            while (Tile.isFlower(t.getCode())) {
                // 补到花牌就亮出门前按明花算分，接着再摸尾牌补一张
                int extra = 1;
                for (GamePlayer o : g.players) {
                    if (o.getSeat() != p.getSeat()) {
                        o.addScore(-extra);
                        o.setFlowerScore(o.getFlowerScore() - extra);
                        p.addScore(extra);
                        p.setFlowerScore(p.getFlowerScore() + extra);
                    }
                }
                p.getFlowersOut().add(t);
                g.log(p.getName() + " 补花又摸到「" + t.name() + "」，明花 " + extra + " 分");
                t = g.wall.drawFromTail();
                if (t == null) {
                    g.settleFlow.settleDraw();
                    return;
                }
            }
            p.addTile(t);
        }
        p.sortHand();
        g.currentSeat = p.getSeat();
        g.phase = Phase.TURN;
        g.turnToken++;
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
    }

    /**
     * 扭牌：亮出特定字牌组合。
     * 东南西北四张：从牌墙尾部补一张牌，再出牌；
     * 幺鸡东南 / 中发白 三张：扭出后直接出牌。
     */
    boolean doNiu(GamePlayer p, int[] need, Meld.Type type) {
        // 扭牌只在「自己还没打出过第一张牌」之前能开新组：
        // 吃、碰、杠都不算出牌，所以摸完第一手、或者刚吃碰完那一手，都还扭得了；
        // 一旦打出过牌就只能续扭（NIU_MORE），不能再另起一组
        if (!p.isFirstDraw()) {
            return false;
        }
        // 扭牌可以重复：只要手牌里又凑齐了组合，就能再扭一次
        int hun = g.settings.isHunEnabled() ? g.hunCode : -1;
        List<TileItem> picked = NiuRules.pick(p.getHand(), need, hun);
        if (picked == null) {
            return false;
        }
        for (TileItem t : picked) {
            p.getHand().remove(t);
        }
        p.getMelds().add(new Meld(type, picked, -1, -1));
        StringBuilder sb = new StringBuilder();
        for (TileItem t : picked) {
            sb.append(t.name());
        }
        g.log(p.getName() + " 扭牌「" + sb + "」");
        g.turnToken++;
        if (NiuRules.needTailDraw(need)) {
            if (!niuTailDraw(p)) {
                return true;
            }
        }
        g.currentSeat = p.getSeat();
        g.phase = Phase.TURN;
        g.lastGangSeat = -1;
        // 扭完这一手打出的牌，别人只能碰/杠/胡，不能吃
        g.noChiOnDiscard = true;
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 当前可以扭牌的组合（手牌凑齐就能扭，可以反复扭；牌海里有牌后就不能再扭） */
    List<Action.Type> niuOptions(int seat) {
        List<Action.Type> list = new ArrayList<>();
        if (g.phase != Phase.TURN || seat != g.currentSeat) {
            return list;
        }
        GamePlayer p = g.players.get(seat);
        // 花牌就摆在手牌里，整局随时能扭，不受「牌海里有牌」的限制
        if (!p.getFlowers().isEmpty()) {
            list.add(Action.Type.NIU_HUA);
        }
        // 扭牌开新组：自己还没出过第一张牌才行（吃碰杠不算出牌）
        if (!p.isFirstDraw()) {
            return list;
        }
        int hun = g.settings.isHunEnabled() ? g.hunCode : -1;
        List<TileItem> hand = p.getHand();
        if (NiuRules.pick(hand, NiuRules.WIND4, hun) != null) {
            list.add(Action.Type.NIU_WIND);
        }
        if (NiuRules.pick(hand, NiuRules.JI_DONG_NAN, hun) != null) {
            list.add(Action.Type.NIU_JI_DONG_NAN);
        }
        if (NiuRules.pick(hand, NiuRules.ZFB, hun) != null) {
            list.add(Action.Type.NIU_ZFB);
        }
        return list;
    }

    /**
     * 续扭：本局已经出过牌（牌海里有牌），但手里又摸到了**之前扭出去的那组牌里的任意一张**，
     * 可以把这一张也扭出去，再从牌尾补一张，然后出牌。
     *
     * @return 手里能续扭的牌面（去重，按手牌顺序）
     */
    List<Integer> niuMoreCodes(int seat) {
        List<Integer> list = new ArrayList<>();
        if (g.phase != Phase.TURN || seat != g.currentSeat) {
            return list;
        }
        GamePlayer p = g.players.get(seat);
        int hun = g.settings.isHunEnabled() ? g.hunCode : -1;
        Set<Integer> niuCodes = new LinkedHashSet<>();
        for (Meld m : p.getMelds()) {
            if (!m.isNiu()) {
                continue;
            }
            for (TileItem t : m.getTiles()) {
                if (t.getCode() != hun) {
                    niuCodes.add(t.getCode());
                }
            }
        }
        if (niuCodes.isEmpty()) {
            return list;
        }
        for (TileItem t : p.getHand()) {
            int c = t.getCode();
            // 混牌是万能牌，留着顶别的牌，不拿来续扭
            if (c != hun && niuCodes.contains(c) && !list.contains(c)) {
                list.add(c);
            }
        }
        return list;
    }

    /** 续扭：把手里这张（此前扭出去过的牌）接着扭出去，再从牌尾补一张 */
    boolean doNiuMore(GamePlayer p, int code) {
        if (code <= 0 || !niuMoreCodes(p.getSeat()).contains(code)) {
            return false;
        }
        TileItem tile = null;
        for (TileItem t : p.getHand()) {
            if (t.getCode() == code) {
                tile = t;
                break;
            }
        }
        if (tile == null) {
            return false;
        }
        Meld target = null;
        for (Meld m : p.getMelds()) {
            if (!m.isNiu()) {
                continue;
            }
            for (TileItem t : m.getTiles()) {
                if (t.getCode() == code) {
                    target = m;
                    break;
                }
            }
            if (target != null) {
                break;
            }
        }
        if (target == null) {
            return false;
        }
        p.getHand().remove(tile);
        target.getTiles().add(tile);
        // 续扭不消耗「第一手」：整局只有打出第一张牌之前才能开新组，但续扭是接回已经扭出去的组，
        // master 在这里不动 firstDraw，接线保持一致
        g.log(p.getName() + " 又摸到扭出去的「" + tile.name() + "」，继续扭牌");
        g.turnToken++;
        if (!niuTailDraw(p)) {
            return true;
        }
        g.currentSeat = p.getSeat();
        g.phase = Phase.TURN;
        g.lastGangSeat = -1;
        g.noChiOnDiscard = true;
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 扭牌后从牌尾补一张（摸到花牌按明花处理再补），牌墙摸空则荒庄 */
    private boolean niuTailDraw(GamePlayer p) {
        TileItem t = g.wall.drawFromTail();
        while (t != null && Tile.isFlower(t.getCode())) {
            for (GamePlayer o : g.players) {
                if (o.getSeat() != p.getSeat()) {
                    o.addScore(-1);
                    o.setFlowerScore(o.getFlowerScore() - 1);
                    p.addScore(1);
                    p.setFlowerScore(p.getFlowerScore() + 1);
                }
            }
            g.log(p.getName() + " 扭牌后从牌尾摸到花牌「" + t.name() + "」，明花 1 分");
            // 补到的花牌亮在门前结算掉；手里原有的花牌（等着扭的）不能动，动了分就白丢了
            p.getFlowersOut().add(t);
            t = g.wall.drawFromTail();
        }
        if (t == null) {
            g.settleFlow.settleDraw();
            return false;
        }
        g.lastDrawTile = t;
        p.addTile(t);
        p.sortHand();
        g.log(p.getName() + " 扭牌后从牌尾摸到「" + t.name() + "」，剩余 " + g.wall.remaining() + " 张");
        return true;
    }
}
