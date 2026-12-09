package com.majiang.app.majiang.load;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * OO-09 引擎压测台架：连续打很多局，看耗时、内存和「有没有局打不完」。
 *
 * <p>为什么单独做一个台架，而不是塞进 testDebugUnitTest：
 * 压测要跑上千局、还要多线程并发，放进单测会让每次构建都多等十几秒；
 * 而单测里只需要一条小规模的结构性用例（本文件末尾那条）。
 *
 * <p>压的是什么：
 * <ol>
 *   <li>引擎本体 —— 发牌、摸打、吃碰杠胡、结算全部走同步模式（{@code aiDelayMs = 0}、
 *       无调度器），所以这里量的就是纯计算，不含网络和动画；</li>
 *   <li>多房并行 —— N 个线程各打 M 局，模拟「同时开着几桌」，量吞吐和内存增长；</li>
 *   <li>长时间泄漏 —— 每局都是全新的 Game 对象，跑完上千局后堆内存若持续上涨，
 *       说明有东西被静态持有了（比如缓存、牌墙、监听器）。</li>
 * </ol>
 *
 * <p>量不到的：HTTP 并发、WebSocket 长连、Android 上的文件句柄 ——
 * 那些要起真实的 LocalServer（依赖 Context），只能在设备上通过 adb 端口转发压，
 * 归到接口级压测，不在这里。
 *
 * <p>用法：
 * <pre>
 * gradle -p android :app:engineLoad -PloadGames=1000 -PloadThreads=4
 * </pre>
 * 参数缺省时跑 1000 局、4 线程。
 *
 * @author PC
 */
public class EngineLoadTest {

    /** 单测里跑的小规模局数：够暴露「打不完 / 零和破了」，又不拖慢构建 */
    private static final int UNIT_GAMES = 120;

    /** 台架默认局数 */
    private static final int DEFAULT_GAMES = 1000;

    /** 台架默认并发线程数 */
    private static final int DEFAULT_THREADS = 4;

    /** 四家难度轮转，和 AI 台架同一套口径，避免某档一直坐庄 */
    private static final String[] LEVELS = {"low", "mid", "high", "mid"};

    /** 一次压测的全部统计量。多线程写入，用原子量保证准确。 */
    static final class Report {
        /** 成功打完的局数 */
        final AtomicInteger finished = new AtomicInteger();
        /** 没打完（引擎卡住）的局数 */
        final AtomicInteger stalls = new AtomicInteger();
        /** 抛出异常的局数 */
        final AtomicInteger errors = new AtomicInteger();
        /** 荒庄局数 */
        final AtomicInteger draws = new AtomicInteger();
        /** 四家分数合计，必须恒等于 0 */
        final AtomicLong zeroSum = new AtomicLong();
        /** 每一局的耗时（毫秒），最后算分位数 */
        final AtomicLong totalMillis = new AtomicLong();
        /** 单局最慢的那一局耗时（毫秒） */
        final AtomicLong slowest = new AtomicLong();

        void addFinished(long millis) {
            finished.incrementAndGet();
            totalMillis.addAndGet(millis);
            slowest.accumulateAndGet(millis, Math::max);
        }
    }

    /** 跑一局，返回耗时（毫秒），把结果记进 report。 */
    private static long playOne(int dealer, long seed, Report report) {
        long started = System.nanoTime();
        try {
            GameSettings settings = new GameSettings();
            // 和 AI 台架同口径：258 与平度 8 都关，混牌开
            settings.setRequire258(false);
            settings.setPingDu8(false);
            List<GamePlayer> players = new ArrayList<>();
            for (int seat = 0; seat < 4; seat++) {
                GamePlayer player = new GamePlayer(seat, "S" + seat, "t" + seat, true);
                player.setAiLevelOverride(LEVELS[(seat + dealer) % 4]);
                players.add(player);
            }
            Game game = new Game(settings, players, new Random(seed), null, 0, null);
            game.start(dealer, false, 0);

            if (game.getPhase() != Game.Phase.FINISHED) {
                report.stalls.incrementAndGet();
                return millisSince(started);
            }
            GameResult result = game.getResult();
            if (result == null) {
                report.stalls.incrementAndGet();
                return millisSince(started);
            }
            if (result.isDrawGame()) {
                report.draws.incrementAndGet();
            }
            int[] deltas = result.getDeltas();
            int sum = 0;
            for (int delta : deltas) {
                sum += delta;
            }
            // 零和是引擎最基本的账：四家进出加起来必须为零，多线程下也不能串
            report.zeroSum.addAndGet(sum);
            long millis = millisSince(started);
            report.addFinished(millis);
            return millis;
        } catch (Throwable error) {
            report.errors.incrementAndGet();
            return millisSince(started);
        }
    }

    private static long millisSince(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000L;
    }

    /** 单线程连续跑 games 局。 */
    private static void runSerial(int games, long baseSeed, Report report) {
        for (int i = 0; i < games; i++) {
            playOne(i % 4, baseSeed + i * 7919L, report);
        }
    }

    /** 多线程：threads 个线程各跑 gamesPerThread 局，模拟同时开几桌。 */
    private static void runParallel(int threads, int gamesPerThread, long baseSeed, Report report) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch done = new CountDownLatch(threads);
        for (int thread = 0; thread < threads; thread++) {
            final int threadIndex = thread;
            pool.execute(() -> {
                try {
                    for (int i = 0; i < gamesPerThread; i++) {
                        playOne(i % 4, baseSeed + threadIndex * 1_000_003L + i * 7919L, report);
                    }
                } finally {
                    done.countDown();
                }
            });
        }
        done.await(10, TimeUnit.MINUTES);
        pool.shutdown();
        pool.awaitTermination(30, TimeUnit.SECONDS);
    }

    /** 当前堆使用量（MB） */
    private static double heapUsedMb() {
        Runtime runtime = Runtime.getRuntime();
        return (runtime.totalMemory() - runtime.freeMemory()) / (1024.0 * 1024.0);
    }

    /** 分位数：先把样本排序，再取第 pct 百分位 */
    private static long percentile(long[] samples, int pct) {
        if (samples.length == 0) {
            return 0;
        }
        int index = (int) Math.round((samples.length - 1) * (pct / 100.0));
        return samples[Math.min(samples.length - 1, Math.max(0, index))];
    }

    /** 打印一份能直接抄进文档的结果。 */
    private static String summary(Report report, int games, int threads, long wallMillis,
                                  double heapBefore, double heapAfter) {
        StringBuilder text = new StringBuilder();
        text.append("=== 引擎压测 ===\n");
        text.append(String.format("规模：%d 局 / %s%n", games,
                threads <= 1 ? "单线程" : threads + " 线程并发"));
        text.append(String.format("墙钟：%.2f 秒，吞吐 %.0f 局/秒%n",
                wallMillis / 1000.0, games * 1000.0 / Math.max(1, wallMillis)));
        text.append(String.format("打完 %d 局，未打完 %d，异常 %d，荒庄 %d%n",
                report.finished.get(), report.stalls.get(), report.errors.get(), report.draws.get()));
        text.append(String.format("单局：平均 %.1f ms，最慢 %d ms%n",
                report.totalMillis.get() * 1.0 / Math.max(1, report.finished.get()),
                report.slowest.get()));
        // Android 的单测桩把 Runtime 与 Thread 的统计抹平了，这里只报堆；
        // 真正的句柄/线程数要在设备上用 dumpsys 看，压测台架量不到。
        text.append(String.format("堆内存：起始 %.1f MB → 结束 %.1f MB（%+.1f MB）%n",
                heapBefore, heapAfter, heapAfter - heapBefore));
        text.append(String.format("零和校验：四家合计 %d（必须为 0）%n", report.zeroSum.get()));
        return text.toString();
    }

    public static void main(String[] args) throws Exception {
        int games = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_GAMES;
        int threads = args.length > 1 ? Integer.parseInt(args[1]) : DEFAULT_THREADS;
        long seed = args.length > 2 ? Long.parseLong(args[2]) : 20261209L;

        int perThread = Math.max(1, games / Math.max(1, threads));
        int actualGames = perThread * threads;

        System.gc();
        Thread.sleep(200);
        double heapBefore = heapUsedMb();
        Report report = new Report();
        long started = System.nanoTime();

        if (threads <= 1) {
            runSerial(actualGames, seed, report);
        } else {
            runParallel(threads, perThread, seed, report);
        }

        long wallMillis = millisSince(started);
        System.gc();
        Thread.sleep(200);
        double heapAfter = heapUsedMb();
        
        System.out.print(summary(report, actualGames, threads, wallMillis,
                heapBefore, heapAfter));
    }

    /* ------------------------------------------------------------------ */

    /**
     * 单测里的结构性用例：跑 {@value #UNIT_GAMES} 局，只断言「不卡死、不出异常、账还平」。
     * <p>耗时与内存是台架（engineLoad）看的，不放进构建门禁 —— 机器不同数字不同，断言不了。
     */
    @Test
    public void 连续多局都不卡死并且账平() {
        Report report = new Report();
        runSerial(UNIT_GAMES, 20261209L, report);
        assertEquals("不该有局打不完", 0, report.stalls.get());
        assertEquals("不该抛异常", 0, report.errors.get());
        assertEquals(UNIT_GAMES, report.finished.get());
        assertEquals("四家进出必须零和", 0L, report.zeroSum.get());
    }
}
