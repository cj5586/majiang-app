package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.Meld;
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
            if (p.getFlowers().size() > 1) {
                // 手上攒到两张花就是一对将，留着有用，让玩家自己决定扭不扭
                g.log(p.getName() + " 摸到花牌「" + t.name() + "」，可以扭花");
            } else {
                // 单张花牌进不了牌型：既凑不成将，又占着一张手牌的位置，
                // 攥在手里就是死牌（整局听不了、也胡不了）。这里直接亮出去补一张
                g.log(p.getName() + " 摸到花牌「" + t.name() + "」，亮花补一张");
                g.niuFlow.doNiuHua(p);
                if (g.result != null) {
                    return;
                }
                // 补进来的那张才是这一手真正摸到的牌
                if (!p.getHand().isEmpty()) {
                    g.lastDrawTile = p.getHand().get(p.getHand().size() - 1);
                }
            }
        }
        p.sortHand();
        g.phase = Phase.TURN;
        g.log(p.getName() + " 摸牌，剩余 " + g.wall.remaining() + " 张");
        // 庄家第一张牌摸完即 14 张，判断天胡
        if (g.firstTurnOfGame && seat == g.dealerSeat) {
            g.firstTurnOfGame = false;
            WinInfo tianHu = g.checkWinWith(g.dealerSeat, null, true, false);
            if (tianHu.isWin()) {
                g.settleFlow.settleHu(g.single(g.dealerSeat), -1, null, false);
                return;
            }
        }
        p.setDrawnOnce(true);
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
            synchronized (g) {
                if (g.turnToken != token || g.phase != Phase.TURN || g.currentSeat != seat
                        || g.players.get(seat).getHand().indexOf(tile) < 0) {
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
        p.getDiscards().add(tile);
        // 同时记进公共牌河：前端只画这一条，不区分是谁打的
        g.discardLine.add(tile);
        // 记录「本局已经有人出过牌」；扭牌开新组看的是各自 firstDraw，不受这个影响
        g.anyDiscard = true;
        g.lastDiscardSeat = seat;
        g.lastDiscardTile = tile;
        g.lastDrawTile = null;
        g.log(p.getName() + (auto ? " 自动打出「" : " 打出「") + tile.name() + "」");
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
                if (g.isHunCode(code) || p.countCode(code) < 4) {
                    return false;
                }
                g.turnToken++;
                g.claimFlow.doAnGang(p, code);
                return true;
            }
            case BU_GANG: {
                int code = action.getTileCode();
                if (g.isHunCode(code) || !g.hasPeng(p, code) || p.countCode(code) < 1) {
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
                return g.niuFlow.doNiu(p, NiuRules.WIND4, Meld.Type.NIU_WIND);
            case NIU_JI_DONG_NAN:
                return g.niuFlow.doNiu(p, NiuRules.JI_DONG_NAN, Meld.Type.NIU_JI_DONG_NAN);
            case NIU_ZFB:
                return g.niuFlow.doNiu(p, NiuRules.ZFB, Meld.Type.NIU_ZFB);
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
