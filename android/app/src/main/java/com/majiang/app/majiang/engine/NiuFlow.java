package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.entity.MeldType;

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
 * <player>
 * 补牌一律从牌尾摸，从正面补等于占了别人的牌，手牌张数一乱就成了相公。
 *
 * @author PC
 */
class NiuFlow {

    private final Game game;

    NiuFlow(Game game) {
        this.game = game;
    }

    /**
     * 扭花：手里的花牌亮出门前，每张花每家付 1 分（牵扯庄家的那一笔翻倍），当场结清，再从牌尾补牌。
     *
     * <player>只有玩家点「扭花」才走到这里，摸牌、发牌都不替人扭：手里攥着一张花可以先不扭，
     * 等第二张凑成暗花一起亮，这个账让玩家自己算。
     *
     * <player>{@code gain} 是**每家**要付的基础分，不是总数：扭一张收三家共 4 分（庄付 2、两闲各 1），
     * 庄家扭一张收三家共 6 分；扭两张闲家收 8 分（庄付 4、两闲各 2），庄家扭两张收 12 分。
     * 庄家翻倍在 {@link com.majiang.app.majiang.engine.ScoreBook#dealerDouble} 里，只判一次，不叠乘。
     */
    void doNiuHua(GamePlayer currentPlayer) {
        int flowerCount = currentPlayer.getFlowers().size();
        if (flowerCount == 0) {
            return;
        }
        int gain = NiuRules.flowerPer(flowerCount);
        StringBuilder names = new StringBuilder();
        // 扭出去的花牌：从手牌里拿出来亮在门前，一直留到本局结束（看得见谁扭了什么），
        // 亮出去几张就从牌墙补回几张，手牌张数始终不变
        for (TileItem tile : currentPlayer.getFlowers()) {
            names.append(tile.name());
            currentPlayer.getHand().remove(tile);
            currentPlayer.getFlowersOut().add(tile);
        }
        currentPlayer.getFlowers().clear();
        for (GamePlayer player : game.players) {
            if (player.getSeat() != currentPlayer.getSeat()) {
                // 庄家翻倍：庄家付、或庄家收，这一笔 ×2
                int pay = ScoreBook.dealerDouble(gain, player.getSeat(), currentPlayer.getSeat(), game.dealerSeat);
                player.addScore(-pay);
                player.setFlowerScore(player.getFlowerScore() - pay);
                currentPlayer.addScore(pay);
                currentPlayer.setFlowerScore(currentPlayer.getFlowerScore() + pay);
            }
        }
        String perText = currentPlayer.getSeat() == game.dealerSeat
                ? "庄家收，三家各付 " + gain * 2 + " 分"
                : "每家 " + gain + " 分，庄家付 " + gain * 2 + " 分";
        game.log(currentPlayer.getName() + " 扭花「" + names + "」，"
                + (flowerCount >= 2 ? "暗花，" : "明花，") + perText);
        // 扭花补牌一律从**牌尾**摸（跟杠、扭牌一个规矩），从正面补就等于占了别人的牌，
        // 手牌张数、牌墙顺序都会乱，最后就成了打不成牌的相公
        for (int index = 0; index < flowerCount; index++) {
            TileItem tile = game.wall.drawFromTail();
            if (tile == null) {
                game.settleFlow.settleDraw();
                return;
            }
            while (Tile.isFlower(tile.getCode())) {
                // 补到花牌就亮出门前按明花算分，接着再摸尾牌补一张
                int extra = 1;
                for (GamePlayer player : game.players) {
                    if (player.getSeat() != currentPlayer.getSeat()) {
                        int pay = ScoreBook.dealerDouble(extra, player.getSeat(), currentPlayer.getSeat(), game.dealerSeat);
                        player.addScore(-pay);
                        player.setFlowerScore(player.getFlowerScore() - pay);
                        currentPlayer.addScore(pay);
                        currentPlayer.setFlowerScore(currentPlayer.getFlowerScore() + pay);
                    }
                }
                currentPlayer.getFlowersOut().add(tile);
                game.log(currentPlayer.getName() + " 补花又摸到「" + tile.name() + "」，明花，牵扯庄家翻倍");
                tile = game.wall.drawFromTail();
                if (tile == null) {
                    game.settleFlow.settleDraw();
                    return;
                }
            }
            currentPlayer.addTile(tile);
        }
        currentPlayer.sortHand();
        // 扭花补牌补到第四张混牌：四混满贯当场胡牌
        if (game.settleFourHun(currentPlayer.getSeat())) {
            return;
        }
        game.currentSeat = currentPlayer.getSeat();
        game.phase = Phase.TURN;
        game.turnToken++;
        game.aiFlow.scheduleTimeoutKeepingDeadline();
        game.aiFlow.maybeTriggerAi();
    }

    /**
     * 扭牌：亮出特定字牌组合。
     * 东南西北四张：从牌墙尾部补一张牌，再出牌；
     * 幺鸡东南 / 中发白 三张：扭出后直接出牌。
     */
    boolean doNiu(GamePlayer player, int[] need, MeldType type) {
        // 摇骰定混都没走完，牌局还没开打，扭什么扭（前端旧状态也挡得住）
        if (!game.hunRolled) {
            return false;
        }
        // 扭牌只在「自己还没打出过第一张牌」之前能开新组：
        // 吃、碰、杠都不算出牌，所以摸完第一手、或者刚吃碰完那一手，都还扭得了；
        // 一旦打出过牌就只能续扭（NIU_MORE），不能再另起一组
        if (!player.isFirstDraw()) {
            return false;
        }
        // 扭牌可以重复：只要手牌里又凑齐了组合，就能再扭一次
        int hun = game.settings.isHunEnabled() ? game.hunCode : -1;
        List<TileItem> picked = NiuRules.pick(player.getHand(), need, hun);
        if (picked == null) {
            return false;
        }
        for (TileItem tile : picked) {
            player.getHand().remove(tile);
        }
        player.getMelds().add(new Meld(type, picked, -1, -1));
        StringBuilder sb = new StringBuilder();
        for (TileItem tile : picked) {
            sb.append(tile.name());
        }
        game.log(player.getName() + " 扭牌「" + sb + "」");
        game.turnToken++;
        if (NiuRules.needTailDraw(need)) {
            if (!niuTailDraw(player)) {
                return true;
            }
        }
        game.currentSeat = player.getSeat();
        game.phase = Phase.TURN;
        game.lastGangSeat = -1;
        // 扭完这一手打出的牌，别人只能碰/杠/胡，不能吃
        game.noChiOnDiscard = true;
        game.aiFlow.scheduleTimeoutKeepingDeadline();
        game.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 当前可以扭牌的组合（手牌凑齐就能扭，可以反复扭；本人出过牌后就不能再开新组） */
    List<Action.Type> niuOptions(int seat) {
        List<Action.Type> list = new ArrayList<>();
        // 轮到本人出牌、而且摇骰定混已经走完了才谈得上扭牌：
        // 抓完牌到摇完混之间（ROLL_HUN）牌局还没开打，谁都不能先扭
        if (game.phase != Phase.TURN || seat != game.currentSeat || !game.hunRolled) {
            return list;
        }
        GamePlayer player = game.players.get(seat);
        // 花牌就摆在手牌里，整局随时能扭，不受「本人出没出过牌」的限制
        if (!player.getFlowers().isEmpty()) {
            list.add(Action.Type.NIU_HUA);
        }
        // 扭牌开新组：自己还没出过第一张牌才行（吃碰杠不算出牌）
        if (!player.isFirstDraw()) {
            return list;
        }
        int hun = game.settings.isHunEnabled() ? game.hunCode : -1;
        List<TileItem> hand = player.getHand();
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
     * 可以「再扭」的牌面（去重，按手牌的先后）。
     *
     * <player>两种都算：
     * <ul>
     *     <li><b>续扭</b>：手里摸到了之前扭出去的那组里的某一张，把它也亮出去，再从牌尾补一张；</li>
     *     <li><b>换回混牌</b>：扭出去的组里有混牌顶着的位（比如用混牌顶白板扭「中发白」），
     *         现在摸到真白板了，就把混牌换回手里、真牌亮进副露。以前只认前一种，
     *         混牌顶过的那张真牌再摸到手也没有按钮，只能干看着。</li>
     * </ul>
     *
     * @return 手里能再扭的牌面（去重，按手牌顺序）
     */
    List<Integer> niuMoreCodes(int seat) {
        List<Integer> list = new ArrayList<>();
        if (game.phase != Phase.TURN || seat != game.currentSeat || !game.hunRolled) {
            return list;
        }
        GamePlayer player = game.players.get(seat);
        // 扣听之后手牌锁死，续扭属于「换牌」，一律不给
        if (player.isTingLocked()) {
            return list;
        }
        int hun = game.settings.isHunEnabled() ? game.hunCode : -1;
        Set<Integer> niuCodes = new LinkedHashSet<>();
        Set<Integer> hunFilled = new LinkedHashSet<>();
        for (Meld meld : player.getMelds()) {
            if (!meld.isNiu()) {
                continue;
            }
            for (TileItem tile : meld.getTiles()) {
                if (tile.getCode() != hun) {
                    niuCodes.add(tile.getCode());
                }
            }
            hunFilled.addAll(hunFilledCodes(meld, hun));
        }
        for (TileItem tile : player.getHand()) {
            int tileCode = tile.getCode();
            // 混牌是万能牌，留着顶别的牌，不拿来续扭
            if (tileCode == hun || !niuCodes.contains(tileCode) || list.contains(tileCode)) {
                continue;
            }
            // 别家明摆着能碰（两个东）、能杠的牌，轮不到自己扭：
            // 续扭到底是从手里出去一张牌，跟打出这张牌一样得先让别家要
            if (claimableByOthers(player, tile)) {
                continue;
            }
            list.add(tileCode);
        }
        // 混牌顶着的位：摸到真牌就能换回来，混牌落回手里。
        // 这一步不是打出一张牌，别家碰不着，所以不看 claimableByOthers
        for (int want : hunFilled) {
            if (list.contains(want)) {
                continue;
            }
            for (TileItem tile : player.getHand()) {
                if (tile.getCode() == want) {
                    list.add(want);
                    break;
                }
            }
        }
        return list;
    }

    /**
     * 这副扭牌里被混牌顶掉的牌。
     *
     * <player>混牌本身不带「我顶的是哪一张」的信息，只能对着组合反推：
     * 组合该有的牌里，哪几张副露中没有真牌，那就是混牌顶着的。
     *
     * @param m   一副扭牌
     * @param hun 混牌编码，没启用混牌时传 -1
     * @return 被顶掉的牌编码（按组合顺序）；没有混牌或缺牌时给空集合
     */
    private Set<Integer> hunFilledCodes(Meld meld, int hun) {
        Set<Integer> out = new LinkedHashSet<>();
        if (hun < 0 || meld == null || !meld.isNiu()) {
            return out;
        }
        boolean hasHun = false;
        Set<Integer> real = new LinkedHashSet<>();
        for (TileItem tile : meld.getTiles()) {
            if (tile.getCode() == hun) {
                hasHun = true;
            } else {
                real.add(tile.getCode());
            }
        }
        if (!hasHun) {
            return out;
        }
        int[] need = needOf(meld.getType());
        if (need == null) {
            return out;
        }
        for (int tileCode : need) {
            if (!real.contains(tileCode) && tileCode != hun) {
                out.add(tileCode);
            }
        }
        return out;
    }

    /** 扭牌组合对应的牌编码表；不是扭牌给 null */
    private static int[] needOf(MeldType type) {
        if (type == null) {
            return null;
        }
        switch (type) {
            case NIU_WIND:
                return NiuRules.WIND4;
            case NIU_JI_DONG_NAN:
                return NiuRules.JI_DONG_NAN;
            case NIU_ZFB:
                return NiuRules.ZFB;
            default:
                return null;
        }
    }

    /**
     * 这张牌要是当弃牌打出去，有没有别家能碰 / 杠走。
     *
     * <player>续扭是把摸到的那张重复字牌亮到门前再补一张，可它终究是从手里出去的一张牌：
     * 别家明摆着两个东等着碰，这张东就得先让人碰走，自己扭不成——碰优先。
     * 吃的路子不算（续扭出来的都是字牌 / 幺鸡，扭牌本来也不许吃）。
     *
     * <player>判据只用「手里同牌够两张」，够两张就能碰、够三张连带能杠，
     * 不必真去跑一遍胡牌分析：每次轮询都会问这个，别为几张候选牌把
     * 三家手牌各拆一遍。
     *
     * @param player    要扭牌的人
     * @param tile 打算扭出去的那张
     * @return 有别家能要这张牌就给 true，这时候不许扭
     */
    private boolean claimableByOthers(GamePlayer currentPlayer, TileItem tile) {
        int code = tile.getCode();
        // 花牌、混牌没人碰得动（跟 ResponseFlow.optionsForDiscard 一个口径）
        if (Tile.isFlower(code) || game.isHunCode(code)) {
            return false;
        }
        for (GamePlayer player : game.players) {
            // 扣了听的人只等胡，不碰不杠
            if (player.getSeat() == currentPlayer.getSeat() || player.isTingLocked()) {
                continue;
            }
            if (player.countCode(code) >= 2) {
                return true;
            }
        }
        return false;
    }

    /** 续扭：把手里这张（此前扭出去过的牌）接着扭出去，再从牌尾补一张 */
    boolean doNiuMore(GamePlayer player, int code) {
        // 摇骰定混没走完就没有续扭可言（niuMoreCodes 里也挡了一道，这里明写出来）
        if (!game.hunRolled) {
            return false;
        }
        if (code <= 0 || !niuMoreCodes(player.getSeat()).contains(code)) {
            return false;
        }
        int hun = game.settings.isHunEnabled() ? game.hunCode : -1;
        // 混牌顶着的位摸到真牌了：换进副露、混牌回手，先从这条路上走
        if (hun >= 0 && code != hun && swapHunBack(player, code, hun)) {
            return true;
        }
        TileItem foundTile = null;
        for (TileItem handTile : player.getHand()) {
            if (handTile.getCode() == code) {
                foundTile = handTile;
                break;
            }
        }
        if (foundTile == null) {
            return false;
        }
        // 前端拿的是旧状态时再拦一道：别家能碰 / 杠这张，碰优先，扭不成
        if (claimableByOthers(player, foundTile)) {
            return false;
        }
        Meld target = null;
        for (Meld meld : player.getMelds()) {
            if (!meld.isNiu()) {
                continue;
            }
            for (TileItem meldTile : meld.getTiles()) {
                if (meldTile.getCode() == code) {
                    target = meld;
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
        player.getHand().remove(foundTile);
        target.getTiles().add(foundTile);
        // 续扭不消耗「本人未出过牌」这条：开新组才看 firstDraw，续扭是接回已经扭出去的组，
        // master 在这里不动 firstDraw，接线保持一致
        game.log(player.getName() + " 又摸到扭出去的「" + foundTile.name() + "」，继续扭牌");
        game.turnToken++;
        if (!niuTailDraw(player)) {
            return true;
        }
        game.currentSeat = player.getSeat();
        game.phase = Phase.TURN;
        game.lastGangSeat = -1;
        game.noChiOnDiscard = true;
        game.aiFlow.scheduleTimeoutKeepingDeadline();
        game.aiFlow.maybeTriggerAi();
        return true;
    }

    /**
     * 把扭牌里顶着的混牌换回手里，摸到的那张真牌亮进副露。
     *
     * <player>用混牌顶白板扭出「中发白」，之后又摸到真白板：混牌落回手里，白板顶上那一格，
     * 组里就全是真的了。真牌出去、混牌进来，**手牌张数没变**，所以不像续扭那样从牌尾补一张：
     * 补了手牌就比该有的多一张，打到最后就是相公。
     *
     * @param player    换牌的人
     * @param code 摸到的真牌
     * @param hun  混牌编码
     * @return 换成了没有（没有顶着的位、或者手里没这张真牌，给 false 让续扭接着处理）
     */
    private boolean swapHunBack(GamePlayer player, int code, int hun) {
        Meld target = null;
        for (Meld meld : player.getMelds()) {
            if (meld.isNiu() && hunFilledCodes(meld, hun).contains(code)) {
                target = meld;
                break;
            }
        }
        if (target == null) {
            return false;
        }
        TileItem real = null;
        for (TileItem tile : player.getHand()) {
            if (tile.getCode() == code) {
                real = tile;
                break;
            }
        }
        TileItem hunTile = null;
        for (TileItem tile : target.getTiles()) {
            if (tile.getCode() == hun) {
                hunTile = tile;
                break;
            }
        }
        if (real == null || hunTile == null) {
            return false;
        }
        player.getHand().remove(real);
        target.getTiles().remove(hunTile);
        target.getTiles().add(real);
        player.getHand().add(hunTile);
        player.sortHand();
        // 换进来的真牌按组合顺序摆好，别让「中发白」摆成「中白发」
        sortByNeed(target);
        game.log(player.getName() + " 摸到「" + real.name() + "」，把扭牌里顶着的混牌换回手里");
        game.turnToken++;
        game.currentSeat = player.getSeat();
        game.phase = Phase.TURN;
        game.lastGangSeat = -1;
        // 跟续扭一样：这一手打出的牌别人只能碰/杠/胡，不能吃
        game.noChiOnDiscard = true;
        game.aiFlow.scheduleTimeoutKeepingDeadline();
        game.aiFlow.maybeTriggerAi();
        return true;
    }

    /** 按组合规定的顺序摆副露里的牌：中、发、白，而不是谁先换进来谁排最后 */
    private void sortByNeed(Meld meld) {
        int[] need = needOf(meld.getType());
        if (need == null) {
            return;
        }
        List<TileItem> pool = new ArrayList<>(meld.getTiles());
        List<TileItem> ordered = new ArrayList<>(pool.size());
        for (int tileCode : need) {
            for (int index = 0; index < pool.size(); index++) {
                if (pool.get(index).getCode() == tileCode) {
                    ordered.add(pool.remove(index));
                    break;
                }
            }
        }
        // 还顶着位的混牌留在队尾（它不对应组合里的任何一张真牌）
        ordered.addAll(pool);
        meld.getTiles().clear();
        meld.getTiles().addAll(ordered);
    }

    /** 扭牌后从牌尾补一张（摸到花牌按明花处理再补），牌墙摸空则荒庄 */
    private boolean niuTailDraw(GamePlayer currentPlayer) {
        TileItem tile = game.wall.drawFromTail();
        while (tile != null && Tile.isFlower(tile.getCode())) {
            for (GamePlayer player : game.players) {
                if (player.getSeat() != currentPlayer.getSeat()) {
                    int pay = ScoreBook.dealerDouble(1, player.getSeat(), currentPlayer.getSeat(), game.dealerSeat);
                    player.addScore(-pay);
                    player.setFlowerScore(player.getFlowerScore() - pay);
                    currentPlayer.addScore(pay);
                    currentPlayer.setFlowerScore(currentPlayer.getFlowerScore() + pay);
                }
            }
            game.log(currentPlayer.getName() + " 扭牌后从牌尾摸到花牌「" + tile.name() + "」，明花 1 分（牵扯庄家翻倍）");
            // 补到的花牌亮在门前结算掉；手里原有的花牌（等着扭的）不能动，动了分就白丢了
            currentPlayer.getFlowersOut().add(tile);
            tile = game.wall.drawFromTail();
        }
        if (tile == null) {
            game.settleFlow.settleDraw();
            return false;
        }
        game.lastDrawTile = tile;
        currentPlayer.addTile(tile);
        currentPlayer.sortHand();
        // 扭牌从牌尾补到第四张混牌：四混满贯当场胡牌
        if (game.settleFourHun(currentPlayer.getSeat())) {
            return false;
        }
        game.log(currentPlayer.getName() + " 扭牌后从牌尾摸到「" + tile.name() + "」，剩余 " + game.wall.remaining() + " 张");
        return true;
    }
}
