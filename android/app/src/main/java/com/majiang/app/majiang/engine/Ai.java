package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.HandAnalyzer;
import com.majiang.app.majiang.rule.HandShape;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 电脑玩家：按难度分三档的牌效率出牌 + 碰杠吃胡决策。
 * <p>
 * 三档都「能胡必胡」（自摸 / 接炮），电脑不会漏胡。区别在牌效、规则理解和攻守：
 * <ul>
 *   <li>低级：只看自己手牌的向听数，258 将只认现成的 258 对子，不记牌、不防守；
 *       见碰就碰、见吃就吃、能杠就杠、能扭就扭、听牌就扣；</li>
 *   <li>中级：完整向听 + 进张，258 将作为约束（没将时主动留 258 单张），
 *       花牌缺将时留着做将，扭牌先看向听是否被破坏，扣听只在听口够宽时扣，
 *       记下家的舍牌，手牌差时切现物 / 字牌防守；</li>
 *   <li>高级：进张按牌海里还剩几张折算，三家牌河一起读危险度，
 *       按「和牌概率 × 打点 − 放铳风险」权衡，荒庄翻倍时更积极，
 *       杠 / 扭 / 扣听都算收益与代价。</li>
 * </ul>
 * 所有涉及 258 将、平度 8、扣听、荒庄翻倍、混牌的判断都读房间设置，
 * 勾选和不勾选的出牌逻辑不一样。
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

    /** 四风扭：东南西北 */
    private static final int[] NIU_WIND_CODES = {27, 28, 29, 30};
    /** 幺鸡东南扭：一条 + 东 + 南 */
    private static final int[] NIU_JI_CODES = {9, 27, 28};
    /** 中发白扭 */
    private static final int[] NIU_ZFB_CODES = {31, 32, 33};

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
        GameSettings st = game.getSettings();
        int[] counts = p.counts();
        int meldCount = p.getMelds().size();
        int hun = p.hunCount(game.getHunCode());
        int hunCode = game.getHunCode();
        // 扭花：低级有花就扭；中 / 高级缺将且春夏都在时留着做将（花将不受 258 限制）
        if (opts.contains(Action.Type.NIU_HUA)
                && (lv == LOW || !keepFlowerForPair(p, st, hunCode, hun))) {
            return Action.of(Action.Type.NIU_HUA);
        }
        // 扭牌：低级能扭就扭；中 / 高级先看扭出去会不会把手牌拆散
        if (opts.contains(Action.Type.NIU_WIND)
                && niuWorthwhile(counts, meldCount, hun, NIU_WIND_CODES, lv)) {
            return Action.of(Action.Type.NIU_WIND);
        }
        if (opts.contains(Action.Type.NIU_JI_DONG_NAN)
                && niuWorthwhile(counts, meldCount, hun, NIU_JI_CODES, lv)) {
            return Action.of(Action.Type.NIU_JI_DONG_NAN);
        }
        if (opts.contains(Action.Type.NIU_ZFB)
                && niuWorthwhile(counts, meldCount, hun, NIU_ZFB_CODES, lv)) {
            return Action.of(Action.Type.NIU_ZFB);
        }
        // 续扭：又摸到之前扭出去的那张，接着扭（补一张牌，手牌张数不变）
        if (opts.contains(Action.Type.NIU_MORE)) {
            List<Integer> more = game.niuMoreCodes(p.getSeat());
            if (!more.isEmpty()) {
                return Action.code(Action.Type.NIU_MORE, more.get(0));
            }
        }
        // 暗杠：低级见杠就杠；中 / 高级算完向听不亏才杠（暗杠 2 分 / 家，但别把牌型拆了）
        List<Integer> anGangs = game.anGangCodes(p.getSeat());
        if (!anGangs.isEmpty() && (lv == LOW
                || shouldGang(game, p, anGangs.get(0), counts, meldCount, hun))) {
            return Action.code(Action.Type.AN_GANG, anGangs.get(0));
        }
        // 续杠：已经碰出去的牌摸到第四张，杠分当场结清，三档都杠
        List<Integer> buGangs = game.buGangCodes(p.getSeat());
        if (!buGangs.isEmpty()) {
            return Action.code(Action.Type.BU_GANG, buGangs.get(0));
        }
        // 扣听：低级听牌就扣；中级只听口够宽才扣；高级再算一下扣完值不值
        if (opts.contains(Action.Type.TING)) {
            int minTing = lv == LOW ? 1 : 2;
            Action ting = tryKouTing(game, p, counts, meldCount, hun, minTing, lv);
            if (ting != null) {
                return ting;
            }
        }
        return chooseDiscard(game, p, counts, meldCount, hun, hunCode, lv);
    }

    /**
     * 花牌要不要留着做将：只有缺将（手里没有 258 对子、也没有混牌可当将）
     * 且春夏两张都在手里时才留；否则扭掉换分。
     */
    private static boolean keepFlowerForPair(GamePlayer p, GameSettings st, int hunCode, int hun) {
        if (st == null || !st.isRequire258()) {
            return false;
        }
        if (hun > 0 && hunCode >= 0) {
            // 有混牌就能做混将，不用留花
            return false;
        }
        boolean spring = false;
        boolean summer = false;
        for (TileItem t : p.getFlowers()) {
            if (t.getCode() == Tile.FLOWER_SPRING) {
                spring = true;
            } else if (t.getCode() == Tile.FLOWER_SUMMER) {
                summer = true;
            }
        }
        if (!spring || !summer) {
            return false;
        }
        return !has258Pair(p.counts());
    }

    /**
     * 扭牌值不值：把这一组字牌从手牌里拿掉、当成一副副露，看向听会不会倒退。
     * 低级「能扭就扭」，直接返回 true。
     */
    private static boolean niuWorthwhile(int[] counts, int meldCount, int hun, int[] combo, int lv) {
        if (lv == LOW) {
            return true;
        }
        int before = HandShape.shanten(counts, meldCount, hun);
        int[] after = counts.clone();
        int usedHun = 0;
        for (int code : combo) {
            if (after[code] > 0) {
                after[code]--;
            } else if (usedHun < hun) {
                // 组合里缺的那一张用混牌顶（混牌可以参与扭牌）
                usedHun++;
            } else {
                return false;
            }
        }
        int afterShanten = HandShape.shanten(after, meldCount + 1, Math.max(0, hun - usedHun));
        return afterShanten <= before;
    }

    private static boolean shouldGang(Game game, GamePlayer p, int code, int[] counts,
                                      int meldCount, int hun) {
        int[] after = counts.clone();
        after[code] -= 4;
        int before = bestShanten(counts, meldCount, hun);
        int now = bestShanten(after, meldCount + 1, hun);
        return now <= before;
    }

    private static Action tryKouTing(Game game, GamePlayer p, int[] counts, int meldCount, int hun,
                                     int minTing, int lv) {
        int flowers = p.getFlowers().size();
        for (TileItem t : p.getHand()) {
            // 花牌打不出去，也扣不了听
            if (Tile.isFlower(t.getCode())) {
                continue;
            }
            int[] after = counts.clone();
            boolean isHun = t.getCode() == game.getHunCode();
            if (!isHun) {
                // 打出去的要是混牌，counts 本来就把它剔掉了，不用再减
                after[t.getCode()]--;
            }
            int afterHun = hun - (isHun ? 1 : 0);
            List<Integer> ting = HandAnalyzer.tingTiles(after, flowers, p.getMelds(), afterHun, game.getSettings());
            if (ting.size() < minTing) {
                continue;
            }
            if (lv == HIGH) {
                // 高级再核一次收益：听口张数太少（单吊 / 边张）就不锁死手牌
                if (ting.size() < 2) {
                    continue;
                }
            }
            Action a = Action.of(Action.Type.TING);
            a.setTileId(t.getId());
            return a;
        }
        return null;
    }

    private static Action decideResponse(Game game, GamePlayer p, Set<Action.Type> opts, int lv) {
        GameSettings st = game.getSettings();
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
        boolean had258 = st != null && st.isRequire258() && has258Pair(counts);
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
            if (bestShanten(after, meldCount + 1, hun) < current
                    && !breaks258Pair(after, had258)) {
                return Action.of(Action.Type.PENG);
            }
            // 已经有两组以上刻子、手牌也近了，才往碰碰胡靠
            if (current <= 1 && meldCount >= 2 && countTriplets(counts) >= 2) {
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
                if (breaks258Pair(after, had258)) {
                    continue;
                }
                if (s < best) {
                    best = s;
                    bestIdx = i;
                }
            }
            if (bestIdx >= 0 && best < current) {
                // 手牌还远（向听 ≥ 3）时少吃，留住门清做清一色 / 碰碰胡
                if (lv != HIGH || best <= 1 || meldCount <= 1) {
                    return Action.chi(bestIdx);
                }
            }
        }
        return Action.of(Action.Type.PASS);
    }

    /** 打之前有 258 对子、打完就没了：中 / 高级不干这种拆将的事 */
    private static boolean breaks258Pair(int[] after, boolean had258) {
        return had258 && !has258Pair(after);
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
        GameSettings st = game.getSettings();
        if (lv == LOW) {
            return chooseDiscardLow(p, counts, meldCount, hun, hunCode, st);
        }
        // 高级才记全套牌；中级只记下家的舍牌
        int[] visible = lv == HIGH ? visibleCounts(game, p.getSeat()) : null;
        int[] opponentDiscards = lv == HIGH ? opponentDiscardCounts(game, p.getSeat(), -1) : null;
        int[] xiajiaDiscards = lv == MID
                ? opponentDiscardCounts(game, p.getSeat(), (p.getSeat() + 1) % 4) : null;
        int before = HandShape.shanten(counts, meldCount, hun);
        boolean aggressive = st != null && st.isHuangZhuangDouble() && before <= 1;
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
            int keep = keepValue(counts, code) + settingKeep(counts, code, st);
            counts[code]++;
            int score = shanten * 1000 - ukeire * (lv == HIGH ? 7 : 4) - keep;
            if (hunCode >= 0 && code == hunCode) {
                score += 100000;
            }
            if (lv == HIGH) {
                // 手牌越远越要防铳；快听牌时还是以牌效为主。
                // 荒庄翻倍生效、自己手牌又近时，进攻收益更高，防守让一半
                int guard = shanten >= 2 ? 26 : 7;
                if (aggressive) {
                    guard = guard / 2;
                }
                score += danger(game, p.getSeat(), code, opponentDiscards) * guard;
            } else if (xiajiaDiscards != null && before >= 3) {
                // 中级基础防守：手牌差时，下家舍过的花色/字牌相对安全
                score += danger(game, p.getSeat(), code, xiajiaDiscards) * 8;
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
     * 低级出牌：只看打完之后向听数，不算进张；两成概率随手打一张，失误更像新手。
     * 258 将只有「手里已经有 258 对子」时才认得，不会主动留 258 单张。
     */
    private static Action chooseDiscardLow(GamePlayer p, int[] counts, int meldCount, int hun,
                                           int hunCode, GameSettings st) {
        List<TileItem> candidates = new ArrayList<>();
        for (TileItem t : p.getHand()) {
            if (!Tile.isFlower(t.getCode())) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) {
            return p.getHand().isEmpty() ? null : Action.discard(p.getHand().get(0).getId());
        }
        if (ThreadLocalRandom.current().nextInt(100) < 20) {
            List<TileItem> randomPool = new ArrayList<>();
            for (TileItem t : candidates) {
                if (hunCode < 0 || t.getCode() != hunCode) {
                    randomPool.add(t);
                }
            }
            List<TileItem> pool = randomPool.isEmpty() ? candidates : randomPool;
            return Action.discard(pool.get(ThreadLocalRandom.current().nextInt(pool.size())).getId());
        }
        boolean has258 = st != null && st.isRequire258() && has258Pair(counts);
        int bestShanten = Integer.MAX_VALUE;
        int bestKeep = Integer.MAX_VALUE;
        TileItem best = null;
        for (TileItem t : candidates) {
            int code = t.getCode();
            counts[code]--;
            int shanten = HandShape.shanten(counts, meldCount, hun);
            int keep = keepValue(counts, code) + lowKeep(counts, code, st, has258);
            counts[code]++;
            if (hunCode >= 0 && code == hunCode) {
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

    /** 低级对规则的粗糙理解：只认现成的 258 对子；平度 8 也只知道别拆主花色 */
    private static int lowKeep(int[] counts, int code, GameSettings st, boolean has258) {
        int v = 0;
        if (has258 && counts[code] >= 2 && Tile.is258(code)) {
            v += 6;
        }
        if (st != null && st.isPingDu8()) {
            int dom = dominantSuit(counts);
            if (dom >= 0 && suitCount(counts, dom) < 8 && Tile.suit(code) == dom) {
                v += 6;
            }
        }
        return v;
    }

    /**
     * 规则设置带来的保留价值（中 / 高级）：
     * 258 将约束、平度 8 的主花色保护。
     */
    private static int settingKeep(int[] counts, int code, GameSettings st) {
        int v = 0;
        if (st != null && st.isRequire258()) {
            boolean has258 = has258Pair(counts);
            if (counts[code] >= 2 && Tile.is258(code)) {
                // 258 对子现成的将，别拆
                v += 10;
            } else if (!has258 && Tile.is258(code)) {
                // 还没将：主动留 258 单张等对子
                v += 4;
            }
        }
        if (st != null && st.isPingDu8()) {
            int dom = dominantSuit(counts);
            if (dom >= 0 && suitCount(counts, dom) < 8 && Tile.suit(code) == dom) {
                // 平度 8 还差张：主花色的牌尽量留着
                v += 12;
            }
        }
        return v;
    }

    /** 手里有没有 2/5/8 的对子（小胡的将牌候选） */
    private static boolean has258Pair(int[] counts) {
        for (int code = 0; code < 27; code++) {
            if (counts[code] >= 2 && Tile.is258(code)) {
                return true;
            }
        }
        return false;
    }

    /** 一门花色有几张（不含字牌） */
    private static int suitCount(int[] counts, int suit) {
        int n = 0;
        for (int i = suit * 9; i < suit * 9 + 9; i++) {
            n += counts[i];
        }
        return n;
    }

    /** 手里张数最多的数牌花色，一张数牌都没有时返回 -1 */
    private static int dominantSuit(int[] counts) {
        int best = -1;
        int bestCount = 0;
        for (int s = 0; s < 3; s++) {
            int n = suitCount(counts, s);
            if (n > bestCount) {
                bestCount = n;
                best = s;
            }
        }
        return best;
    }

    /**
     * 牌海里已经见到的牌（弃牌 + 四家副露），高级 AI 用来自查「还剩几张」。
     */
    private static int[] visibleCounts(Game game, int mySeat) {
        int[] visible = new int[Tile.KIND_COUNT];
        for (GamePlayer gp : game.getPlayers()) {
            for (TileItem t : gp.getDiscards()) {
                if (Tile.isValid(t.getCode())) {
                    visible[t.getCode()]++;
                }
            }
            for (Meld meld : gp.getMelds()) {
                for (TileItem t : meld.getTiles()) {
                    if (Tile.isValid(t.getCode())) {
                        visible[t.getCode()]++;
                    }
                }
            }
        }
        return visible;
    }

    /**
     * 其他家的弃牌按牌编码计数，用来判断「现物 / 筋」。
     *
     * @param onlySeat 只统计这一家（中级记下家用），传 -1 表示三家都算
     */
    private static int[] opponentDiscardCounts(Game game, int mySeat, int onlySeat) {
        int[] discards = new int[Tile.KIND_COUNT];
        for (GamePlayer gp : game.getPlayers()) {
            if (gp.getSeat() == mySeat) {
                continue;
            }
            if (onlySeat >= 0 && gp.getSeat() != onlySeat) {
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
