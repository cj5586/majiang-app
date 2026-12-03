package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.entity.MeldType;
import com.majiang.app.majiang.rule.NiuRules;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.concurrent.TimeUnit;

/**
 * 摸牌 / 出牌 / 本人能做的动作（打牌、胡、杠、扣听、扭花扭牌）。
 * <p>
 * 出牌之后进入 {@link ResponseFlow}；杠补牌从牌尾摸，普通摸牌从牌墙正面摸。
 *
 * @author PC
 */
class TurnFlow {

    private final Game g;

    TurnFlow(Game game) {
        this.g = game;
    }

    void beginTurn(int seat, boolean fromGang) {
        // 杠补牌从牌尾摸（与四风扭一致），普通摸牌从牌墙正面摸
        beginTurn(seat, fromGang, fromGang);
    }

    void beginTurn(int seat, boolean fromGang, boolean fromTail) {
        GamePlayer p = g.players.get(seat);
        g.currentSeat = seat;
        g.pending = null;
        g.lastGangSeat = fromGang ? seat : -1;
        g.lastDrawFromGang = fromGang;
        TileItem t = fromTail ? g.wall.drawFromTail() : g.wall.draw();
        if (t == null) {
            g.settleFlow.settleDraw();
            return;
        }
        g.lastDrawTile = t;
        p.addTile(t);
        if (Tile.isFlower(t.getCode())) {
            // 扭花得玩家自己点：手里攥着单张花时可以不扭，等再摸一张凑成暗花
            // （每家 2 分）一起亮出去。替玩家自动扭，等于替他放弃了这个选择
            if (p.getFlowers().size() > 1) {
                g.log(p.getName() + " 摸到花牌「" + t.name() + "」，现在 " + p.getFlowers().size()
                        + " 张花可以一起扭（暗花，每家 2 分）");
            } else {
                g.log(p.getName() + " 摸到花牌「" + t.name() + "」，可以扭花（明花，每家 1 分）");
            }
        }
        p.sortHand();
        // 摸到第四张混牌：四混满贯当场胡牌，本局直接结束
        if (g.settleFourHun(seat)) {
            return;
        }
        g.phase = Phase.TURN;
        g.log(p.getName() + " 摸牌，剩余 " + g.wall.remaining() + " 张");
        p.setDrawnOnce(true);
        // 扣了听是自动打法，玩家没机会点「扭花」：摸到花就替他扭掉。
        // 花牌打不出去，压着又占一张手牌的位置，扣听的人会卡死在这张花上
        if (p.isTingLocked() && !p.getFlowers().isEmpty()) {
            g.niuFlow.doNiuHua(p);
            if (g.result != null) {
                return;
            }
        }
        // 扣听玩家：摸到什么打什么。手牌张数按副露组数折算，有吃碰杠时手上不是 14 张，
        // 但摸完一定是 3n+2，所以这里用 % 3 判断而不是写死 14。
        if (p.isTingLocked() && p.getHand().size() % 3 == 2) {
            WinInfo selfWin = g.checkWinWith(seat, null, true, false);
            if (selfWin.isWin()) {
                g.settleFlow.settleHu(g.single(seat), -1, null, false);
                return;
            }
            TileItem discard = g.lastDrawTile == null ? null : p.findById(g.lastDrawTile.getId());
            if (discard == null) {
                discard = firstPlayable(p);
            }
            if (discard == null) {
                return;
            }
            scheduleTingDiscard(seat, discard);
            return;
        }
        g.aiFlow.scheduleTimeout();
        g.aiFlow.maybeTriggerAi();
    }

    /**
     * 扣听玩家「摸什么打什么」，隔一小会儿再打。
     * <p>
     * 以前是在这里直接同步出牌：打完下一家又摸牌，摸完再回到这里，
     * 一个请求里就能把好几张牌连着打完。前端每次轮询一回来，牌河上一下冒出好几张，
     * 报牌声也叠成一团——玩家看到的就是「一次出了好几张牌」。
     * 现在每张之间留一个间隔，前端每一帧只看到一张。
     */
    private void scheduleTingDiscard(int seat, TileItem tile) {
        final int token = g.turnToken;
        final long gap = g.players.get(seat).isAi() ? Game.DRAW_PAUSE_MS : Game.TING_DISCARD_GAP_MS;
        Runnable task = () -> {
            synchronized (g.lock) {
                if (g.turnToken != token || g.phase != Phase.TURN || g.currentSeat != seat
                        || !g.players.get(seat).getHand().contains(tile)) {
                    return;
                }
                g.turnFlow.doDiscard(seat, tile, true);
            }
        };
        if (g.scheduler == null) {
            task.run();
            return;
        }
        g.scheduler.schedule(task, gap, TimeUnit.MILLISECONDS);
    }

    /** 手牌里第一张能打出去的牌（花牌打不出去，只能扭） */
    private TileItem firstPlayable(GamePlayer p) {
        for (TileItem t : p.getHand()) {
            if (!Tile.isFlower(t.getCode())) {
                return t;
            }
        }
        return null;
    }

    void doDiscard(int seat, TileItem tile, boolean auto) {
        GamePlayer p = g.players.get(seat);
        // 花牌不能当普通牌打出去：要么留在手上等春夏成对做将，要么点「扭花」亮出去算分
        if (tile == null || Tile.isFlower(tile.getCode())) {
            return;
        }
        if (!p.removeTileById(tile.getId())) {
            return;
        }
        // 第一张牌一落地，东南西北 / 幺鸡东南 / 中发白 就再也开不了新组了（之后只剩续扭）。
        // 放在这里而不是动作入口：扣听、超时自动出牌也走这条路
        p.setFirstDraw(false);
        p.getDiscards().add(tile);
        // 同时记进公共牌河：前端只画这一条，不区分是谁打的
        g.discardLine.add(tile);
        // 记录「本局已经有人出过牌」；扭牌开新组看的是各自 firstDraw，不受这个影响
        g.anyDiscard = true;
        g.lastDiscardSeat = seat;
        g.lastDiscardTile = tile;
        g.lastDrawTile = null;
        // 类型打上 DISCARD：回放的「从第一手出牌切入」按这个字段定位，不再正则匹配「打出」二字
        g.log(p.getName() + (auto ? " 自动打出「" : " 打出「") + tile.name() + "」", "DISCARD");
        try {
            if (g.responseFlow.prepareResponses(seat, tile)) {
                return;
            }
        } finally {
            g.noChiOnDiscard = false;
        }
        g.turnToken++;
        g.pending = null;
        g.phase = Phase.TURN;
        beginTurn((seat + 1) % 4, false);
    }

    /** 轮到本人时能做的动作 */
    boolean handleTurnAction(GamePlayer p, Action action) {
        switch (action.getType()) {
            case DISCARD: {
                TileItem tile = p.findById(action.getTileId());
                if (tile == null && action.getTileCode() > 0) {
                    // id 对不上（前端拿到的是旧 id）时，按牌面兜底找一张，别让玩家卡着出不了牌
                    for (TileItem t : p.getHand()) {
                        if (t.getCode() == action.getTileCode()) {
                            tile = t;
                            break;
                        }
                    }
                }
                if (tile == null || Tile.isFlower(tile.getCode())) {
                    // 花牌打不出去：要么扭出去算分，要么留在手上等春夏成对做将
                    return false;
                }
                p.setFirstDraw(false);
                g.turnToken++;
                doDiscard(p.getSeat(), tile, action.isAuto());
                return true;
            }
            case HU: {
                // 碰 / 吃 完这一手没有摸牌，只能出牌；这种情况下点胡一律拒绝
                // （以前会按自摸给三家付，把「碰完再点胡」记成了自摸，分全算错）
                if (g.lastDrawTile == null) {
                    g.log(p.getName() + " 点胡被拒：这一巡没摸牌，碰 / 吃 后只能出牌");
                    return false;
                }
                WinInfo info = g.checkWinWith(p.getSeat(), null, true, false);
                if (!info.isWin()) {
                    return false;
                }
                g.turnToken++;
                g.settleFlow.settleHu(g.single(p.getSeat()), -1, null, false);
                return true;
            }
            case AN_GANG: {
                int code = action.getTileCode();
                // 扣听之后手牌锁死：不能换、不能吃、不能碰、不能杠
                if (p.isTingLocked() || g.isHunCode(code) || p.countCode(code) < 4) {
                    return false;
                }
                g.turnToken++;
                g.claimFlow.doAnGang(p, code);
                return true;
            }
            case BU_GANG: {
                int code = action.getTileCode();
                // 扣听之后手牌锁死，续杠也要拦掉
                if (p.isTingLocked() || g.isHunCode(code) || !g.hasPeng(p, code) || p.countCode(code) < 1) {
                    return false;
                }
                g.turnToken++;
                g.claimFlow.offerQiangGang(p, code);
                return true;
            }
            case NIU_HUA: {
                if (p.getFlowers().isEmpty()) {
                    return false;
                }
                g.turnToken++;
                g.niuFlow.doNiuHua(p);
                return true;
            }
            case NIU_WIND:
                return g.niuFlow.doNiu(p, NiuRules.WIND4, MeldType.NIU_WIND);
            case NIU_JI_DONG_NAN:
                return g.niuFlow.doNiu(p, NiuRules.JI_DONG_NAN, MeldType.NIU_JI_DONG_NAN);
            case NIU_ZFB:
                return g.niuFlow.doNiu(p, NiuRules.ZFB, MeldType.NIU_ZFB);
            case NIU_MORE:
                return g.niuFlow.doNiuMore(p, action.getTileCode());
            case TING: {
                if (!g.settings.isKouTing() || p.isTing()) {
                    return false;
                }
                TileItem tile = p.findById(action.getTileId());
                // 花牌打不出去，也不能拿来扣听；能不能听统一走 Game.canTingOnDiscard
                if (tile == null || !g.canTingOnDiscard(p.getSeat(), tile)) {
                    return false;
                }
                p.setTing(true);
                p.setTingLocked(true);
                // 这句话里别出现「胡」字：前端会把含「胡」的日志当成胡牌事件，
                // 牌桌中间飘一个「胡」、还喊一声「胡了给钱」，可牌根本还没胡
                g.log(p.getName() + " 扣听！整手牌扣倒，此后摸什么打什么");
                p.setFirstDraw(false);
                g.turnToken++;
                doDiscard(p.getSeat(), tile, action.isAuto());
                return true;
            }
            default:
                return false;
        }
    }
}
