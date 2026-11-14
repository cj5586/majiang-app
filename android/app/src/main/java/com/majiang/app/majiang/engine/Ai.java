package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.rule.HandAnalyzer;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.List;
import java.util.Set;

/**
 * 电脑玩家：牌效率出牌 + 碰杠吃胡决策。
 * <p>
 * 核心保证：只要能胡就一定会胡（自摸 / 接炮），因此电脑可以正常赢牌。
 * @author PC
 */
public final class Ai {

    private Ai() {
    }

    public static Action decide(Game game, int seat) {
        GamePlayer p = game.playerOf(seat);
        Set<Action.Type> opts = game.currentOptions(seat);
        if (opts.isEmpty()) {
            return Action.of(Action.Type.PASS);
        }
        // 庄家摇骰定混：AI 直接摇，不用玩家点
        if (opts.contains(Action.Type.ROLL_HUN)) {
            return Action.of(Action.Type.ROLL_HUN);
        }
        if (opts.contains(Action.Type.HU)) {
            return Action.of(Action.Type.HU);
        }
        if (game.getPhase() == Game.Phase.TURN && seat == game.getCurrentSeat()) {
            return decideTurn(game, p, opts);
        }
        return decideResponse(game, p, opts);
    }

    private static Action decideTurn(Game game, GamePlayer p, Set<Action.Type> opts) {
        // 扣听了就是「摸什么打什么」，不挑牌：只有极端情况（比如刚扣听那一下）
        // 才会走到这里，照着规矩打刚摸的那张
        if (p.isTingLocked()) {
            TileItem last = game.getLastDrawTile();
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
        // 暗杠
        List<Integer> anGangs = game.anGangCodes(p.getSeat());
        if (!anGangs.isEmpty() && shouldGang(game, p, anGangs.get(0), counts, meldCount, hun)) {
            return Action.code(Action.Type.AN_GANG, anGangs.get(0));
        }
        // 续杠
        List<Integer> buGangs = game.buGangCodes(p.getSeat());
        if (!buGangs.isEmpty()) {
            return Action.code(Action.Type.BU_GANG, buGangs.get(0));
        }
        // 扣听
        if (opts.contains(Action.Type.TING)) {
            Action ting = tryKouTing(game, p, counts, meldCount, hun);
            if (ting != null) {
                return ting;
            }
        }
        return chooseDiscard(p, counts, meldCount, hun, game.getHunCode());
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

    private static Action decideResponse(Game game, GamePlayer p, Set<Action.Type> opts) {
        int[] counts = p.counts();
        int meldCount = p.getMelds().size();
        int hun = p.hunCount(game.getHunCode());
        int code = game.pendingCode();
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
                return Action.chi(bestIdx);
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

    /** 选择打出哪张牌：向听数优先，其次进张数，最后优先打出孤张字牌 */
    public static Action chooseDiscard(GamePlayer p, int[] counts, int meldCount, int hun,
                                       int hunCode) {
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
            int ukeire = HandShape.ukeire(counts, meldCount, hun);
            int keep = keepValue(counts, code);
            counts[code]++;
            int score = shanten * 1000 - ukeire * 4 - keep;
            if (hunCode >= 0 && code == hunCode) {
                score += 100000;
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
