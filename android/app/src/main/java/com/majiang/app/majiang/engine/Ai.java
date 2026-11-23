package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.rule.HandAnalyzer;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 电脑玩家：按难度分三档的牌效率出牌 + 碰杠吃胡决策。
 * <p>
 * 核心保证：只要能胡就一定会胡（自摸 / 接炮），三档都一样，因此电脑不会漏胡。
 * <ul>
 *   <li>低级：只看向听数，不算进张、不记牌、不防守，见碰就碰、见杠就杠，偶尔随手打一张；</li>
 *   <li>中级：完整向听 + 进张数，基础防守（少打孤张字牌），副露看是否改善牌型；</li>
 *   <li>高级：进张按「牌海里还剩几张」折算，按对手牌河评估危险度做防守，副露兼顾做牌价值。</li>
 * </ul>
 *
 * @author PC
 */
public final class Ai {

    /** 难度：低级 */
    private static final int LOW = 0;
    /** 难度：中级（默认） */
    private static final int MID = 1;
    /** 难度：高级 */
    private static final int HIGH = 2;

    private Ai() {
    }

    /**
     * 取本局电脑难度。
     *
     * @param game 牌局
     * @return {@link #LOW} / {@link #MID} / {@link #HIGH}
     */
    private static int level(Game game) {
        String value = game.getSettings() == null ? null : game.getSettings().getAiLevel();
        if ("low".equalsIgnoreCase(value)) {
            return LOW;
        }
        if ("high".equalsIgnoreCase(value)) {
            return HIGH;
        }
        return MID;
    }

    public static Action decide(Game game, int seat) {
        GamePlayer p = game.playerOf(seat);
        Set<Action.Type> opts = game.currentOptions(seat);
        if (opts.isEmpty()) {
            return Action.of(Action.Type.PASS);
        }
        int lv = level(game);
        // 庄家摇骰定混：AI 直接摇，不用玩家点
        if (opts.contains(Action.Type.ROLL_HUN)) {
            return Action.of(Action.Type.ROLL_HUN);
        }
        // 三档难度都「能胡必胡」，保证电脑不会漏胡
        if (opts.contains(Action.Type.HU)) {
            return Action.of(Action.Type.HU);
        }
        if (game.getPhase() == Game.Phase.TURN && seat == game.getCurrentSeat()) {
            return decideTurn(game, p, opts, lv);
        }
        return decideResponse(game, p, opts, lv);
    }

    private static Action decideTurn(Game game, GamePlayer p, Set<Action.Type> opts, int lv) {
        // 扣听了就是「摸什么打什么」，不挑牌：只有极端情况（比如刚扣听那一下）
        // 才会走到这里，照着规矩打刚摸的那张
        if (p.isTingLocked()) {
            TileItem last = game.lastDrawTile;
            if (last != null && p.getHand().indexOf(last) >= 0) {
                return Action.discard(last.getId());
            }
        }
        int[] counts = p.counts();
        int meldCount = p.getMelds().size();
        int hun = p.hunCount(game.getHunCode());
        // 扭花：花牌不能参与牌型，直接扭掉换分
        if (opts.contains(Action.Type.NIU_HUA)) {
            return Action.of(Action.Type.NIU_HUA);
        }
        // 扭牌：东南西北 / 幺鸡东南 / 中发白 都是字牌组合，扭掉更利于做清一色
        if (opts.contains(Action.Type.NIU_WIND)) {
            return Action.of(Action.Type.NIU_WIND);
        }
        if (opts.contains(Action.Type.NIU_JI_DONG_NAN)) {
            return Action.of(Action.Type.NIU_JI_DONG_NAN);
        }
        if (opts.contains(Action.Type.NIU_ZFB)) {
            return Action.of(Action.Type.NIU_ZFB);
        }
        // 续扭：又摸到之前扭出去的那张，接着扭（补一张牌，手牌张数不变）
        if (opts.contains(Action.Type.NIU_MORE)) {
            List<Integer> more = game.niuMoreCodes(p.getSeat());
            if (!more.isEmpty()) {
                return Action.code(Action.Type.NIU_MORE, more.get(0));
            }
        }
        // 暗杠：低级见杠就杠，中/高级算完向听不亏才杠
        List<Integer> anGangs = game.anGangCodes(p.getSeat());
        if (!anGangs.isEmpty() && (lv == LOW
                || shouldGang(game, p, anGangs.get(0), counts, meldCount, hun))) {
            return Action.code(Action.Type.AN_GANG, anGangs.get(0));
        }
        // 续杠
        List<Integer> buGangs = game.buGangCodes(p.getSeat());
        if (!buGangs.isEmpty()) {
            return Action.code(Action.Type.BU_GANG, buGangs.get(0));
        }
        // 扣听：低级不会主动扣听，中/高级打完后听牌 ≥ 2 张才扣
        if (lv != LOW && opts.contains(Action.Type.TING)) {
            Action ting = tryKouTing(game, p, counts, meldCount, hun);
            if (ting != null) {
                return ting;
            }
        }
        return chooseDiscard(game, p, counts, meldCount, hun, game.getHunCode(), lv);
    }

    private static boolean shouldGang(Game game, GamePlayer p, int code, int[] counts,
                                      int meldCount, int hun) {
        int[] after = counts.clone();
        after[code] -= 4;
        int before = bestShanten(counts, meldCount, hun);
        int now = bestShanten(after, meldCount + 1, hun);
        return now <= before;
    }

    private static Action tryKouTing(Game game, GamePlayer p, int[] counts, int meldCount, int hun) {
        int flowers = p.getFlowers().size();
        for (TileItem t : p.getHand()) {
            // 花牌打不出去，也扣不了听
            if (Tile.isFlower(t.getCode())) {
                continue;
            }
            int[] after = counts.clone();
            after[t.getCode()]--;
            // 打出去的要是混牌，混的张数得跟着减一，不然按多一张混去算，听牌会算错
            int afterHun = hun - (t.getCode() == game.getHunCode() ? 1 : 0);
            List<Integer> ting = HandAnalyzer.tingTiles(after, flowers, p.getMelds(), afterHun, game.getSettings());
            if (ting.size() >= 2) {
                Action a = Action.of(Action.Type.TING);
                a.setTileId(t.getId());
                return a;
            }
        }
        return null;
    }

    private static Action decideResponse(Game game, GamePlayer p, Set<Action.Type> opts, int lv) {
        int[] counts = p.counts();
        int meldCount = p.getMelds().size();
        int hun = p.hunCount(game.getHunCode());
        int code = game.pendingCode();
        // 低级：有副露机会就要，不判断牌型好坏（新手陪练的「盲目副露」）
        if (lv == LOW) {
            if (opts.contains(Action.Type.GANG)) {
                return Action.code(Action.Type.GANG, code);
            }
            if (opts.contains(Action.Type.PENG)) {
                return Action.of(Action.Type.PENG);
            }
            if (opts.contains(Action.Type.CHI)) {
                List<int[]> combos = game.chiOptions(p.getSeat());
                if (!combos.isEmpty()) {
                    return Action.chi(0);
                }
            }
            return Action.of(Action.Type.PASS);
        }
        int current = bestShanten(counts, meldCount, hun);
        if (opts.contains(Action.Type.GANG)) {
            int[] after = counts.clone();
            after[code] -= 3;
            if (bestShanten(after, meldCount + 1, hun) < current || p.getMelds().size() <= 2) {
                return Action.code(Action.Type.GANG, code);
            }
        }
        if (opts.contains(Action.Type.PENG)) {
            int[] after = counts.clone();
            after[code] -= 2;
            if (bestShanten(after, meldCount + 1, hun) < current) {
                return Action.of(Action.Type.PENG);
            }
            // 已有多组刻子倾向碰碰胡时也碰
            if (current <= 1 && countTriplets(counts) >= 2) {
                return Action.of(Action.Type.PENG);
            }
        }
        if (opts.contains(Action.Type.CHI)) {
            List<int[]> combos = game.chiOptions(p.getSeat());
            int best = 99;
            int bestIdx = -1;
            for (int i = 0; i < combos.size(); i++) {
                int[] after = counts.clone();
                after[combos.get(i)[0]]--;
                after[combos.get(i)[1]]--;
                int s = bestShanten(after, meldCount + 1, hun);
                if (s < best) {
                    best = s;
                    bestIdx = i;
                }
            }
            if (bestIdx >= 0 && best < current) {
                // 高级会权衡速度与做牌价值：手牌还远（向听 ≥ 3）时少吃，留住门清做清一色/碰碰胡
                if (lv != HIGH || best <= 1 || meldCount <= 1) {
                    return Action.chi(bestIdx);
                }
            }
        }
        return Action.of(Action.Type.PASS);
    }

    private static int countTriplets(int[] counts) {
        int n = 0;
        for (int c : counts) {
            if (c >= 3) {
                n++;
            }
        }
        return n;
    }

    /**
     * 选择打出哪张牌。
     *
     * @param game      牌局
     * @param p         自己
     * @param counts    手牌计数
     * @param meldCount 副露组数
     * @param hun       混牌张数
     * @param hunCode   本局混牌编码
     * @param lv        难度
     * @return 出牌动作
     */
    public static Action chooseDiscard(Game game, GamePlayer p, int[] counts, int meldCount, int hun,
                                       int hunCode, int lv) {
        if (lv == LOW) {
            return chooseDiscardLow(p, counts, meldCount, hun, hunCode);
        }
        // 高级才记牌：把牌海里和各家的副露统统算成「已经见过」
        int[] visible = lv == HIGH ? visibleCounts(game, p.getSeat()) : null;
        int[] opponentDiscards = lv == HIGH ? opponentDiscardCounts(game, p.getSeat()) : null;
        int bestScore = Integer.MAX_VALUE;
        TileItem best = null;
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            if (counts[code] == 0) {
                continue;
            }
            TileItem tile = null;
            for (TileItem t : p.getHand()) {
                if (t.getCode() == code) {
                    tile = t;
                    break;
                }
            }
            if (tile == null) {
                continue;
            }
            counts[code]--;
            int shanten = HandShape.shanten(counts, meldCount, hun);
            int ukeire = lv == HIGH
                    ? liveUkeire(counts, meldCount, hun, visible)
                    : HandShape.ukeire(counts, meldCount, hun);
            int keep = keepValue(counts, code);
            counts[code]++;
            int score = shanten * 1000 - ukeire * (lv == HIGH ? 7 : 4) - keep;
            if (hunCode >= 0 && code == hunCode) {
                score += 100000;
            }
            if (lv == HIGH) {
                // 手牌越远越要防铳；快听牌时还是以牌效为主
                int guard = shanten >= 2 ? 26 : 7;
                score += danger(game, p.getSeat(), code, opponentDiscards) * guard;
            }
            if (score < bestScore) {
                bestScore = score;
                best = tile;
            }
        }
        if (best == null && !p.getHand().isEmpty()) {
            best = p.getHand().get(0);
        }
        return best == null ? null : Action.discard(best.getId());
    }

    /**
     * 低级出牌：只看打完之后向听数，不算进张；四分之一概率随手打一张，失误更像新手。
     */
    private static Action chooseDiscardLow(GamePlayer p, int[] counts, int meldCount, int hun,
                                           int hunCode) {
        List<TileItem> candidates = new ArrayList<>();
        for (TileItem t : p.getHand()) {
            if (!Tile.isFlower(t.getCode())) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) {
            return p.getHand().isEmpty() ? null : Action.discard(p.getHand().get(0).getId());
        }
        if (ThreadLocalRandom.current().nextInt(100) < 25) {
            List<TileItem> randomPool = new ArrayList<>();
            for (TileItem t : candidates) {
                if (hunCode < 0 || t.getCode() != hunCode) {
                    randomPool.add(t);
                }
            }
            List<TileItem> pool = randomPool.isEmpty() ? candidates : randomPool;
            return Action.discard(pool.get(ThreadLocalRandom.current().nextInt(pool.size())).getId());
        }
        int bestShanten = Integer.MAX_VALUE;
        int bestKeep = Integer.MAX_VALUE;
        TileItem best = null;
        for (TileItem t : candidates) {
            counts[t.getCode()]--;
            int shanten = HandShape.shanten(counts, meldCount, hun);
            int keep = keepValue(counts, t.getCode());
            counts[t.getCode()]++;
            if (hunCode >= 0 && t.getCode() == hunCode) {
                shanten += 1000;
            }
            if (shanten < bestShanten || (shanten == bestShanten && keep < bestKeep)) {
                bestShanten = shanten;
                bestKeep = keep;
                best = t;
            }
        }
        return Action.discard(best == null ? candidates.get(0).getId() : best.getId());
    }

    /**
     * 牌海里已经见到的牌（弃牌 + 四家副露），高级 AI 用来自查「还剩几张」。
     */
    private static int[] visibleCounts(Game game, int mySeat) {
        int[] visible = new int[Tile.KIND_COUNT];
        for (TileItem t : game.discardLine) {
            if (Tile.isValid(t.getCode())) {
                visible[t.getCode()]++;
            }
        }
        for (GamePlayer gp : game.getPlayers()) {
            for (com.majiang.app.majiang.rule.Meld meld : gp.getMelds()) {
                for (TileItem t : meld.getTiles()) {
                    if (Tile.isValid(t.getCode())) {
                        visible[t.getCode()]++;
                    }
                }
            }
        }
        // 自己的弃牌已经算在 discardLine 里，不用重复加
        return visible;
    }

    /**
     * 其他三家的弃牌按牌编码计数，用来判断「现物 / 筋」。
     */
    private static int[] opponentDiscardCounts(Game game, int mySeat) {
        int[] discards = new int[Tile.KIND_COUNT];
        for (GamePlayer gp : game.getPlayers()) {
            if (gp.getSeat() == mySeat) {
                continue;
            }
            for (TileItem t : gp.getDiscards()) {
                if (Tile.isValid(t.getCode())) {
                    discards[t.getCode()]++;
                }
            }
        }
        return discards;
    }

    /**
     * 打这张牌的铳牌风险：0 现物、1 有人打过或处于筋上、3 字牌没见过、4 完全生张。
     */
    private static int danger(Game game, int mySeat, int code, int[] opponentDiscards) {
        if (opponentDiscards == null) {
            return 0;
        }
        if (opponentDiscards[code] >= 3) {
            return 0;
        }
        if (opponentDiscards[code] > 0) {
            return 1;
        }
        if (Tile.isHonor(code)) {
            return 3;
        }
        int suit = code / 9;
        int rank = Tile.rank(code);
        for (GamePlayer gp : game.getPlayers()) {
            if (gp.getSeat() == mySeat) {
                continue;
            }
            for (TileItem t : gp.getDiscards()) {
                int c = t.getCode();
                if (c >= 27 || c / 9 != suit) {
                    continue;
                }
                int d = Tile.rank(c) - rank;
                if (d == 3 || d == -3) {
                    return 1;
                }
            }
        }
        return 4;
    }

    /**
     * 按「自己 + 牌海里已见」算真实剩余进张：比 {@link HandShape#ukeire} 更贴近实战。
     */
    private static int liveUkeire(int[] counts, int meldCount, int hun, int[] visible) {
        int base = HandShape.shanten(counts, meldCount, hun);
        int total = 0;
        for (int code = 0; code < Tile.KIND_COUNT; code++) {
            int seen = visible == null ? 0 : visible[code];
            int left = 4 - counts[code] - seen;
            if (left <= 0) {
                continue;
            }
            counts[code]++;
            int s = HandShape.shanten(counts, meldCount, hun);
            counts[code]--;
            if (s < base) {
                total += left;
            }
        }
        return total;
    }

    /** 这张牌在手中的「保留价值」，越大越舍不得打 */
    private static int keepValue(int[] counts, int code) {
        int c = counts[code];
        if (Tile.isHonor(code)) {
            return c >= 2 ? 6 : 0;
        }
        int r = Tile.rank(code);
        int base = code - (r - 1);
        int v = 0;
        if (c >= 2) {
            v += 6;
        }
        if (r >= 2 && counts[base + r - 2] > 0) {
            v += 3;
        }
        if (r <= 8 && counts[base + r] > 0) {
            v += 3;
        }
        if (r >= 3 && counts[base + r - 3] > 0) {
            v += 1;
        }
        if (r <= 7 && counts[base + r + 1] > 0) {
            v += 1;
        }
        if (r == 1 || r == 9) {
            v -= 1;
        }
        return v;
    }

    private static int bestShanten(int[] counts, int meldCount, int hun) {
        int[] c = counts.clone();
        int best = 99;
        boolean any = false;
        for (int i = 0; i < Tile.KIND_COUNT; i++) {
            if (c[i] == 0) {
                continue;
            }
            any = true;
            c[i]--;
            best = Math.min(best, HandShape.shanten(c, meldCount, hun));
            c[i]++;
        }
        if (!any) {
            return HandShape.shanten(c, meldCount, hun);
        }
        return best;
    }
}
