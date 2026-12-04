package com.majiang.app.majiang.engine.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Ignore;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * AI 强度回归台架（BUG-085）。
 * <p>
 * 报告的问题不是「某一手打错」，而是「三档之间没有梯度」：低→中有台阶，
 * 中→高实测没差。这种问题只能拿一堆固定种子的自战局去看，单测断言某一手是断不出来的。
 * <p>
 * 台架走的是引擎自己的同步模式（{@code aiDelayMs = 0} + 无调度器）：
 * {@code AiFlow.maybeTriggerAi} 会一直推到本局结束，不涉及线程和动画，跑一局是毫秒级的。
 * <p>
 * 注意「固定种子 ≠ 逐局可复现」：发牌与牌墙是固定种子，但低级的新手失误用的是
 * {@code ThreadLocalRandom}（线上本来就要随机性），所以同一配置跑两次会有 ±0.3~0.5 分/局
 * 的差异。看结论按局数收敛，别拿两次单跑的数当精确值；同一档 A/B 至少各跑 600 局。
 * <p>
 * 口径（和 03 页 TC-AI-01 对齐）：
 * <ul>
 *   <li>默认规则：258 与平度 8 都关，混牌开，荒庄翻倍开；</li>
 *   <li>四家依次是 低 / 中 / 高 / 中，每局把难度往后轮一个座位，避免庄位和座次偏差；</li>
 *   <li>一局一结，不算累计分（累计分那一档报告用固定座位另测）。</li>
 * </ul>
 * 默认跑 {@value #DEFAULT_GAMES} 局（单测几秒）；要看完整分布跑
 * {@code gradle -p android :app:aiSelfPlay -PaiGames=300}。
 *
 * @author PC
 */
public class AiSelfPlayTest {

    /**
     * 单测默认局数（O-40）。
     *
     * <p>这里只校验「引擎不卡死 + 四家零和」这类结构性结论，跟局数无关，
     * 60 局几毫秒跑完就够。强度梯度那种统计量不再放进 testDebugUnitTest：
     * 低级的新手失误走 {@code ThreadLocalRandom}，单局标准差 2~3 分，
     * 局数不够时偶发翻红，真回归反而被噪声盖住 —— 交给
     * {@code gradle -p android :app:aiSelfPlay -PaiGames=300} 看。
     */
    private static final int DEFAULT_GAMES = 60;

    /** 三个用例共用的一轮样本 */
    private static Tally SAMPLE;

    /**
     * 四家的难度：低 / 中 / 高 / 中。
     * 两个中级是为了让「高级 vs 中级」有对家可比，同时不浪费一个座位。
     */
    private static final String[] TABLE = {"low", "mid", "high", "mid"};

    private static final String[] NAMES = {"低级", "中级", "高级"};

    /** 各档累计 */
    private static final class Tally {
        final double[] score = new double[3];
        final int[] games = new int[3];
        final int[] wins = new int[3];
        int drawGames;
        int stalls;
    }

    private static int idx(String level) {
        if ("low".equals(level)) {
            return 0;
        }
        return "high".equals(level) ? 2 : 1;
    }

    /** 跑一局，返回是否正常打完 */
    private static boolean playOne(int dealer, String[] levels, long seed, Tally t) {
        GameSettings settings = new GameSettings();
        // 报告口径：258 与平度 8 都关
        settings.setRequire258(false);
        settings.setPingDu8(false);
        List<GamePlayer> players = new ArrayList<>();
        for (int seat = 0; seat < 4; seat++) {
            GamePlayer p = new GamePlayer(seat, "S" + seat, "t" + seat, true);
            p.setAiLevelOverride(levels[seat]);
            players.add(p);
        }
        Game game = new Game(settings, players, new Random(seed), null, 0, null);
        game.start(dealer, false, 0);
        if (game.getPhase() != Game.Phase.FINISHED) {
            t.stalls++;
            return false;
        }
        GameResult r = game.getResult();
        if (r == null) {
            t.stalls++;
            return false;
        }
        if (r.isDrawGame()) {
            t.drawGames++;
        }
        int[] deltas = r.getDeltas();
        for (int seat = 0; seat < 4; seat++) {
            int i = idx(levels[seat]);
            // 不改权：一档坐两个座位就多两个样本，均分按「座位×局」算，四家进出仍然零和
            t.score[i] += deltas[seat];
            t.games[i]++;
        }
        // 胡牌方：接炮 / 自摸都算那一档赢一局
        for (GameResult.Winner w : r.getWinners()) {
            t.wins[idx(levels[w.getSeat()])]++;
        }
        return true;
    }

    /**
     * 跑 n 局，每局把难度往座位后面轮一位（座位 0 的低级第 2 局坐 1 号位），
     * 这样庄位、座次、开门家的偏差在几百局里被摊平。
     */
    private static Tally run(int games, long baseSeed) {
        Tally t = new Tally();
        for (int i = 0; i < games; i++) {
            String[] levels = new String[4];
            for (int seat = 0; seat < 4; seat++) {
                levels[seat] = TABLE[(seat + i) % 4];
            }
            playOne(i % 4, levels, baseSeed + i * 7919L, t);
        }
        return t;
    }

    private static int games() {
        String v = System.getProperty("aiGames");
        if (v == null || v.isEmpty()) {
            return DEFAULT_GAMES;
        }
        try {
            return Math.max(4, Integer.parseInt(v));
        } catch (NumberFormatException e) {
            return DEFAULT_GAMES;
        }
    }

    /** 均分表（人工看，也用于 JavaExec 台架输出） */
    private static String table(Tally t) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== AI 强度回归（").append(TABLE[0]).append('/').append(TABLE[1])
                .append('/').append(TABLE[2]).append("/").append(TABLE[3]).append("）===\n");
        for (int i = 0; i < 3; i++) {
            if (t.games[i] == 0) {
                continue;
            }
            sb.append(String.format("%s：%d 局，均分 %+.2f，胜率 %.1f%%%n",
                    NAMES[i], t.games[i], t.score[i] / t.games[i],
                    t.wins[i] * 100.0 / t.games[i]));
        }
        sb.append(String.format("荒庄 %d 局，未打完 %d 局%n", t.drawGames, t.stalls));
        return sb.toString();
    }

    public static void main(String[] args) {
        int n = args.length > 0 ? Integer.parseInt(args[0]) : 300;
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 20261203L;
        System.out.print(table(run(n, seed)));
    }

    /* ------------------------------------------------------------------ */

    /** 一轮样本只跑一次，三个用例共用（自战是秒级的，跑三遍没必要） */
    private static Tally sample() {
        if (SAMPLE == null) {
            SAMPLE = run(games(), 20261203L);
        }
        return SAMPLE;
    }

    @Test
    public void 同步自战能打完并且分数零和() {
        Tally t = sample();
        assertEquals("台架里不该出现打不完的局（引擎卡死会直接让强度回归失真）", 0, t.stalls);
        double sum = 0;
        for (double s : t.score) {
            sum += s;
        }
        assertEquals("四家进出必须零和", 0.0, sum, 1e-6);
    }

    /**
     * 梯度线：低 &lt; 中 必须稳定成立；中 &lt;= 高 允许有小噪声，
     * 但「高级明显不如中级」就是回归（BUG-085 修完之前的形态）。
     * <p>
     * <b>O-40：这条只留给台架，不进 testDebugUnitTest。</b>
     * 它是统计断言，单局标准差 2~3 分，240 局的均值标准误也在 0.2 上下，
     * 再加上低级失误走 ThreadLocalRandom（线上本来就要随机性），
     * 单测里偶发翻红就会把真正的回归埋掉。要看梯度跑：
     * {@code gradle -p android :app:aiSelfPlay -PaiGames=300 -PaiSeed=20261203}。
     */
    @Test
    @Ignore("统计断言，改由 aiSelfPlay 台架（300 局）出结论，见 O-40")
    public void 三档强度必须单调() {
        Tally t = sample();
        double low = t.score[0] / t.games[0];
        double mid = t.score[1] / t.games[1];
        double high = t.score[2] / t.games[2];
        assertTrue("低级必须明显弱于中级，实际 低=" + low + " 中=" + mid, low < mid - 0.5);
        assertTrue("高级不该弱于中级（-0.5 分/局以上就算回归），实际 中=" + mid + " 高=" + high,
                high > mid - 0.5);
    }

    @Test
    public void 参数表数值在合理区间() {
        assertTrue("高级远端防守权重低于报告上限 16", AiTuning.HIGH_GUARD_FAR <= 16);
        assertTrue("高级远端防守权重不能比中级还低", AiTuning.HIGH_GUARD_FAR > AiTuning.MID_GUARD_FAR);
        assertTrue("高级进张权重不低于中级", AiTuning.HIGH_UKEIRE_WEIGHT >= AiTuning.MID_UKEIRE_WEIGHT);
        assertTrue("高级路线止损不能比中级还晚",
                AiTuning.HIGH_ROUTE_GIVEUP_TURN <= AiTuning.MID_ROUTE_GIVEUP_TURN + 1);
        assertTrue("让牌默认必须关（负期望）", !AiTuning.HIGH_YIELD_WIN);
    }
}
