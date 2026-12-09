package com.majiang.app.majiang.load;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 荒庄率台架：同一套牌、同一批 AI，只改规则开关，看荒庄比例怎么变。
 *
 * <p>为什么要单独跑：引擎压测那一档（{@link EngineLoadTest}）是「混牌开 + 258 关」的口径，
 * 1000 局跑出来荒庄 0 局。这个数不能当荒庄率用 —— 混牌（混儿）把成牌门槛降得很低，
 * 再加上 AI 打得稳，很容易一局打到有人胡，荒庄自然罕见。
 * 想看真实荒庄率，要把混牌关掉再跑一遍。
 *
 * <p>三档配置（其余开关保持默认：扣听开、荒庄翻倍开、吃牌开）：
 * <ol>
 *   <li>混牌开（线上默认口径）</li>
 *   <li>混牌关（老青岛规则，成牌难）</li>
 *   <li>混牌开 + 258 + 平度 8（最严的番型门槛）</li>
 * </ol>
 *
 * <p>用法：
 * <pre>
 * gradle -p android :app:drawRate -PdrawGames=500
 * </pre>
 *
 * @author PC
 */
public class DrawRateTest {

    /** 每一档跑多少局（缺省 500：荒庄率的分辨率约 ±2%，看趋势够用） */
    private static final int DEFAULT_GAMES = 500;

    /** 四家难度轮转，和另外两个台架同一套口径 */
    private static final String[] LEVELS = {"low", "mid", "high", "mid"};

    /** 一档配置 */
    private static final class Setup {
        final String name;
        final boolean hun;
        final boolean require258;
        final boolean pingDu8;

        Setup(String name, boolean hun, boolean require258, boolean pingDu8) {
            this.name = name;
            this.hun = hun;
            this.require258 = require258;
            this.pingDu8 = pingDu8;
        }
    }

    private static final Setup[] SETUPS = {
            new Setup("混牌开（线上默认）", true, false, false),
            new Setup("混牌关（老规则）", false, false, false),
            new Setup("混牌开 + 258 + 平度8", true, true, true),
    };

    /** 一档的统计结果 */
    private static final class Result {
        int games;
        int draws;
        int stalls;
        int errors;
        Throwable firstError;
        String firstStall;
        long totalMillis;
        long drawMillis;
        long huMillis;
        /** 胡牌局的平均「牌墙还剩几张」，越少说明打得越接近摸空 */
        long huWallLeft;
        int huCount;

        double drawRate() {
            return games == 0 ? 0 : draws * 100.0 / games;
        }

        double avgMillis() {
            return games == 0 ? 0 : totalMillis * 1.0 / games;
        }
    }

    /** 按一档配置跑 games 局。 */
    private static Result run(Setup setup, int games, long baseSeed) {
        Result result = new Result();
        for (int i = 0; i < games; i++) {
            GameSettings settings = new GameSettings();
            settings.setHunEnabled(setup.hun);
            settings.setRequire258(setup.require258);
            settings.setPingDu8(setup.pingDu8);

            List<GamePlayer> players = new ArrayList<>();
            for (int seat = 0; seat < 4; seat++) {
                GamePlayer player = new GamePlayer(seat, "S" + seat, "t" + seat, true);
                player.setAiLevelOverride(LEVELS[(seat + i) % 4]);
                players.add(player);
            }
            long started = System.nanoTime();
            try {
                Game game = new Game(settings, players, new Random(baseSeed + i * 7919L), null, 0, null);
                game.start(i % 4, false, 0);
                long millis = (System.nanoTime() - started) / 1_000_000L;

                if (game.getPhase() != Game.Phase.FINISHED || game.getResult() == null) {
                    result.stalls++;
                    if (result.firstStall == null) {
                        result.firstStall = "第 " + i + " 局（种子 " + (baseSeed + i * 7919L)
                                + "，phase=" + game.getPhase() + "，当前座位=" + game.getCurrentSeat() + "，是AI=" + game.getPlayers().get(game.getCurrentSeat()).isAi() + "，手牌=" + game.getPlayers().get(game.getCurrentSeat()).getHand().size() + "）";
                    }
                    continue;
                }
                GameResult gameResult = game.getResult();
                result.games++;
                result.totalMillis += millis;
                if (gameResult.isDrawGame()) {
                    result.draws++;
                    result.drawMillis += millis;
                } else {
                    result.huMillis += millis;
                    result.huCount++;
                    try {
                        result.huWallLeft += game.getWall() == null ? 0 : game.getWall().remaining();
                    } catch (Throwable ignored) {
                        // 牌墙已被清空（荒庄或结算清理），这项统计就跳过
                    }
                }
            } catch (Throwable error) {
                result.errors++;
                if (result.firstError == null) {
                    result.firstError = error;
                }
            }
        }
        return result;
    }

    private static int games(String raw) {
        if (raw == null || raw.isEmpty()) {
            return DEFAULT_GAMES;
        }
        return Math.max(50, Integer.parseInt(raw));
    }

    public static void main(String[] args) {
        int gamesPerSetup = games(args.length > 0 ? args[0] : null);
        long seed = args.length > 1 ? Long.parseLong(args[1]) : 20261209L;
        int onlyIndex = args.length > 2 ? Integer.parseInt(args[2]) : -1;

        StringBuilder text = new StringBuilder();
        text.append("=== 荒庄率（每档 ").append(gamesPerSetup).append(" 局）===\n");
        text.append(String.format("%-24s %6s %6s %8s %10s %10s%n",
                "配置", "局数", "荒庄", "荒庄率", "局均耗时", "胡牌均值牌墙"));

        for (Setup setup : SETUPS) {
            if (onlyIndex >= 0 && SETUPS[onlyIndex] != setup) {
                continue;
            }
            Result result = run(setup, gamesPerSetup, seed);
            text.append(String.format("%-24s %6d %6d %7.1f%% %8.1fms %10s%n",
                    setup.name, result.games, result.draws, result.drawRate(), result.avgMillis(),
                    result.huCount == 0 ? "-" : String.format("%.0f 张", result.huWallLeft * 1.0 / result.huCount)));
            if (result.stalls > 0) {
            if (result.firstStall != null) {
                text.append("  卡住的那局：").append(result.firstStall).append("\n");
            }
                text.append("  注意：这一档有 ").append(result.stalls).append(" 局打不完、")
                .append(result.errors).append(" 局抛异常\n");
        if (result.firstError != null) {
            StringWriter writer = new StringWriter();
            result.firstError.printStackTrace(new PrintWriter(writer));
            text.append("  第一条异常：").append(String.valueOf(result.firstError)).append("\n");
            text.append(writer.toString()).append("\n");
        }
            }
        }
        System.out.print(text);
    }
}
