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

    private final Game game;

    TurnFlow(Game game) {
        this.game = game;
    }

    void beginTurn(int seat, boolean fromGang) {
        // 杠补牌从牌尾摸（与四风扭一致），普通摸牌从牌墙正面摸
        beginTurn(seat, fromGang, fromGang);
    }

    void beginTurn(int seat, boolean fromGang, boolean fromTail) {
        GamePlayer player = game.players.get(seat);
        game.currentSeat = seat;
        game.pending = null;
        game.lastGangSeat = fromGang ? seat : -1;
        game.lastDrawFromGang = fromGang;
        TileItem tileitem = fromTail ? game.wall.drawFromTail() : game.wall.draw();
        if (tileitem == null) {
            game.settleFlow.settleDraw();
            return;
        }
        game.lastDrawTile = tileitem;
        player.addTile(tileitem);
        if (Tile.isFlower(tileitem.getCode())) {
            // 扭花得玩家自己点：手里攥着单张花时可以不扭，等再摸一张凑成暗花
            // （每家 2 分）一起亮出去。替玩家自动扭，等于替他放弃了这个选择
            if (player.getFlowers().size() > 1) {
                game.log(player.getName() + " 摸到花牌「" + tileitem.name() + "」，现在 " + player.getFlowers().size()
                        + " 张花可以一起扭（暗花，每家 2 分）");
            } else {
                game.log(player.getName() + " 摸到花牌「" + tileitem.name() + "」，可以扭花（明花，每家 1 分）");
            }
        }
        player.sortHand();
        // 摸到第四张混牌：四混满贯当场胡牌，本局直接结束
        if (game.settleFourHun(seat)) {
            return;
        }
        game.phase = Phase.TURN;
        game.log(player.getName() + " 摸牌，剩余 " + game.wall.remaining() + " 张");
        player.setDrawnOnce(true);
        // 扣了听是自动打法，玩家没机会点「扭花」：摸到花就替他扭掉。
        // 花牌打不出去，压着又占一张手牌的位置，扣听的人会卡死在这张花上
        if (player.isTingLocked() && !player.getFlowers().isEmpty()) {
            game.niuFlow.doNiuHua(player);
            if (game.result != null) {
                return;
            }
        }
        // 扣听玩家：摸到什么打什么。手牌张数按副露组数折算，有吃碰杠时手上不是 14 张，
        // 但摸完一定是 3n+2，所以这里用 % 3 判断而不是写死 14。
        if (player.isTingLocked() && player.getHand().size() % 3 == 2) {
            WinInfo selfWin = game.checkWinWith(seat, null, true, false);
            if (selfWin.isWin()) {
                game.settleFlow.settleHu(game.single(seat), -1, null, false);
                return;
            }
            TileItem discard = game.lastDrawTile == null ? null : player.findById(game.lastDrawTile.getId());
            if (discard == null) {
                discard = firstPlayable(player);
            }
            if (discard == null) {
                return;
            }
            scheduleTingDiscard(seat, discard);
            return;
        }
        game.aiFlow.scheduleTimeout();
        game.aiFlow.maybeTriggerAi();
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
        final int token = game.turnToken;
        final long gap = game.players.get(seat).isAi() ? Game.DRAW_PAUSE_MS : Game.TING_DISCARD_GAP_MS;
        Runnable task = () -> {
            synchronized (game.lock) {
                if (game.turnToken != token || game.phase != Phase.TURN || game.currentSeat != seat
                        || !game.players.get(seat).getHand().contains(tile)) {
                    return;
                }
                game.turnFlow.doDiscard(seat, tile, true);
            }
        };
        if (game.scheduler == null) {
            task.run();
            return;
        }
        game.scheduler.schedule(task, gap, TimeUnit.MILLISECONDS);
    }

    /** 手牌里第一张能打出去的牌（花牌打不出去，只能扭） */
    private TileItem firstPlayable(GamePlayer player) {
        for (TileItem tileitem : player.getHand()) {
            if (!Tile.isFlower(tileitem.getCode())) {
                return tileitem;
            }
        }
        return null;
    }

    void doDiscard(int seat, TileItem tile, boolean auto) {
        GamePlayer player = game.players.get(seat);
        // 花牌不能当普通牌打出去：要么留在手上等春夏成对做将，要么点「扭花」亮出去算分
        if (tile == null || Tile.isFlower(tile.getCode())) {
            return;
        }
        if (!player.removeTileById(tile.getId())) {
            return;
        }
        // 第一张牌一落地，东南西北 / 幺鸡东南 / 中发白 就再也开不了新组了（之后只剩续扭）。
        // 放在这里而不是动作入口：扣听、超时自动出牌也走这条路
        player.setFirstDraw(false);
        player.getDiscards().add(tile);
        // 同时记进公共牌河：前端只画这一条，不区分是谁打的
        game.discardLine.add(tile);
        // 记录「本局已经有人出过牌」；扭牌开新组看的是各自 firstDraw，不受这个影响
        game.anyDiscard = true;
        game.lastDiscardSeat = seat;
        game.lastDiscardTile = tile;
        game.lastDrawTile = null;
        // 类型打上 DISCARD：回放的「从第一手出牌切入」按这个字段定位，不再正则匹配「打出」二字
        game.log(player.getName() + (auto ? " 自动打出「" : " 打出「") + tile.name() + "」", "DISCARD");
        try {
            if (game.responseFlow.prepareResponses(seat, tile)) {
                return;
            }
        } finally {
            game.noChiOnDiscard = false;
        }
        game.turnToken++;
        game.pending = null;
        game.phase = Phase.TURN;
        beginTurn((seat + 1) % 4, false);
    }

    /** 轮到本人时能做的动作 */
    boolean handleTurnAction(GamePlayer player, Action action) {
        switch (action.getType()) {
            case DISCARD: {
                TileItem tile = player.findById(action.getTileId());
                if (tile == null && action.getTileCode() > 0) {
                    // id 对不上（前端拿到的是旧 id）时，按牌面兜底找一张，别让玩家卡着出不了牌
                    for (TileItem tileitem : player.getHand()) {
                        if (tileitem.getCode() == action.getTileCode()) {
                            tile = tileitem;
                            break;
                        }
                    }
                }
                if (tile == null || Tile.isFlower(tile.getCode())) {
                    // 花牌打不出去：要么扭出去算分，要么留在手上等春夏成对做将
                    return false;
                }
                player.setFirstDraw(false);
                game.turnToken++;
                doDiscard(player.getSeat(), tile, action.isAuto());
                return true;
            }
            case HU: {
                // 碰 / 吃 完这一手没有摸牌，只能出牌；这种情况下点胡一律拒绝
                // （以前会按自摸给三家付，把「碰完再点胡」记成了自摸，分全算错）
                if (game.lastDrawTile == null) {
                    game.log(player.getName() + " 点胡被拒：这一巡没摸牌，碰 / 吃 后只能出牌");
                    return false;
                }
                WinInfo info = game.checkWinWith(player.getSeat(), null, true, false);
                if (!info.isWin()) {
                    return false;
                }
                game.turnToken++;
                game.settleFlow.settleHu(game.single(player.getSeat()), -1, null, false);
                return true;
            }
            case AN_GANG: {
                int code = action.getTileCode();
                // 扣听之后手牌锁死：不能换、不能吃、不能碰、不能杠
                if (player.isTingLocked() || game.isHunCode(code) || player.countCode(code) < 4) {
                    return false;
                }
                game.turnToken++;
                game.claimFlow.doAnGang(player, code);
                return true;
            }
            case BU_GANG: {
                int code = action.getTileCode();
                // 扣听之后手牌锁死，续杠也要拦掉
                if (player.isTingLocked() || game.isHunCode(code) || !game.hasPeng(player, code) || player.countCode(code) < 1) {
                    return false;
                }
                game.turnToken++;
                game.claimFlow.offerQiangGang(player, code);
                return true;
            }
            case NIU_HUA: {
                if (player.getFlowers().isEmpty()) {
                    return false;
                }
                game.turnToken++;
                game.niuFlow.doNiuHua(player);
                return true;
            }
            case NIU_WIND:
                return game.niuFlow.doNiu(player, NiuRules.WIND4, MeldType.NIU_WIND);
            case NIU_JI_DONG_NAN:
                return game.niuFlow.doNiu(player, NiuRules.JI_DONG_NAN, MeldType.NIU_JI_DONG_NAN);
            case NIU_ZFB:
                return game.niuFlow.doNiu(player, NiuRules.ZFB, MeldType.NIU_ZFB);
            case NIU_MORE:
                return game.niuFlow.doNiuMore(player, action.getTileCode());
            case TING: {
                if (!game.settings.isKouTing() || player.isTing()) {
                    return false;
                }
                TileItem tile = player.findById(action.getTileId());
                // 花牌打不出去，也不能拿来扣听；能不能听统一走 Game.canTingOnDiscard
                if (tile == null || !game.canTingOnDiscard(player.getSeat(), tile)) {
                    return false;
                }
                player.setTing(true);
                player.setTingLocked(true);
                // 这句话里别出现「胡」字：前端会把含「胡」的日志当成胡牌事件，
                // 牌桌中间飘一个「胡」、还喊一声「胡了给钱」，可牌根本还没胡
                game.log(player.getName() + " 扣听！整手牌扣倒，此后摸什么打什么");
                player.setFirstDraw(false);
                game.turnToken++;
                doDiscard(player.getSeat(), tile, action.isAuto());
                return true;
            }
            default:
                return false;
        }
    }
}
