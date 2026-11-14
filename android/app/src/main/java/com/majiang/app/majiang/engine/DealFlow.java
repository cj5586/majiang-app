package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.Wall;

import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;

/**
 * 发牌阶段：开局摇两把骰子定开门、数留墩，然后一批一批地把牌发到各家手里。
 * <p>
 * 只负责「抓牌」这一段过场：谁、什么时候、抓几张；摸打和结算都交回 {@link Game}。
 * @author PC
 */
class DealFlow {

    /**
     * 发牌过场：先等摇骰开门的动画播完（两把骰子 + 庄家在牌桌上念一句顺口溜），再一批一批地抓。
     * 前端约 4.6 秒（1560ms 摇骰 + 3000ms 说话框），这里留到 6.4 秒，抓牌落在说话框收完之后。
     */
    private static final long DEAL_FIRST_DELAY_MS = 6400;
    /**
     * 两批之间隔多久：必须明显长于前端轮询（抓牌阶段 180ms），
     * 否则一次轮询跨过两批，牌墙一下少四叠、手牌一下长 8 张，看着就像「一次抓四叠」。
     */
    private static final long DEAL_STEP_MS = 620;
    /** 最后一批抓完再停一下，别让牌\"啪\"一下全到位 */
    private static final long DEAL_FINISH_MS = 520;

    private final Game g;

    DealFlow(Game game) {
        this.g = game;
    }

    /**
     * 抓牌这一段的总开关：能播动画就一批一批来（每批之间停一下），
     * 测试或不看动画的场合一口气发完，免得外面读到只发了一半的牌。
     *
     * @param firstDelayMs 第一批牌之前等多久（毫秒），0 = 用默认值
     */
    void runDeal(long firstDelayMs) {
        buildDealPlan();
        g.dealStep = 0;
        g.dealSeat = g.dealerSeat;
        g.dealBatch = 0;
        if (!pacedDeal()) {
            revealAllDealDice();
            g.log("开始抓牌：庄家先抓两叠，按逆时针一家两叠连抓三轮，第 4 轮庄家跳牌——隔一叠拿上面那张");
            while (g.dealStep < g.dealPlan.size()) {
                dealOneBatch();
            }
            finishDeal();
            return;
        }
        scheduleDealStep(firstDelayMs > 0 ? firstDelayMs : DEAL_FIRST_DELAY_MS);
    }

    /**
     * 先按住不搬牌：真人还没点「投骰子」，点了（{@link #startDealNow}）再开始抓。
     * <p>
     * 把 turnToken 推一下作废已经排着的那次调度，否则到点它自己就抓起来了——
     * 玩家看着就是「我还没投骰，牌已经发完了」。
     */
    void holdDeal() {
        if (g.phase != Phase.DEAL) {
            return;
        }
        g.turnToken++;
    }

    /**
     * 真人点了「投骰子」：不再死等开盘延时，按骰子动画的时长开始搬牌。
     * <p>
     * 先把 turnToken 推一下作废已经排着的那次调度，否则两个定时任务都会来发牌，牌就发重了。
     *
     * @param firstDelayMs 骰子动画要播多久（毫秒），0 = 用默认值
     */
    void startDealNow(long firstDelayMs) {
        if (g.phase != Phase.DEAL) {
            return;
        }
        g.turnToken++;
        scheduleDealStep(firstDelayMs > 0 ? firstDelayMs : DEAL_FIRST_DELAY_MS);
    }

    /**
     * 开局摇骰开门（每局都摇，不是只在开桌时摇一次）：
     * 庄家先摇两颗骰子，点数之和从自己算第 1 家、按行牌顺序（庄家→下家→对家→上家）数过去，
     * 数到的那一家再摇两颗；两把点数合计就是从开门家门前数过去的叠数。
     */
    void rollDealDice() {
        g.openDiceA = g.random.nextInt(6) + 1;
        g.openDiceB = g.random.nextInt(6) + 1;
        int sum1 = g.openDiceA + g.openDiceB;
        g.openSeat = ((g.dealerSeat + sum1 - 1) % 4 + 4) % 4;
        g.dealDice2A = g.random.nextInt(6) + 1;
        g.dealDice2B = g.random.nextInt(6) + 1;
        g.dealTotalStacks = sum1 + g.dealDice2A + g.dealDice2B;
        g.openDice1Shown = false;
        g.openDice2Shown = false;
        g.dealDice1Logged = false;
        g.dealDice2Logged = false;
    }

    /**
     * 开门第一把的日志：庄家摇两颗、数到第几家，由那家再摇。
     * <p>
     * 等这一把真摇出来（玩家点了，或电脑摇完）再写，不然玩家还没点，
     * 日志区就已经写着"庄家摇骰 3+4=7"，前后矛盾。
     */
    void logDealDice1() {
        if (g.dealDice1Logged) {
            return;
        }
        g.dealDice1Logged = true;
        int sum1 = g.openDiceA + g.openDiceB;
        g.log("庄家 " + g.players.get(g.dealerSeat).getName() + " 摇骰 " + g.openDiceA + " + " + g.openDiceB + " = " + sum1
                + "，从自己数到第 " + ((sum1 - 1) % 4 + 1) + " 家（" + g.players.get(g.openSeat).getName()
                + "），由它再摇一次");
    }

    /** 开门第二把的日志：那家再摇一次，两把合计就是从它门前数过去的叠数 */
    void logDealDice2() {
        if (g.dealDice2Logged) {
            return;
        }
        g.dealDice2Logged = true;
        g.log(g.players.get(g.openSeat).getName() + " 摇骰 " + g.dealDice2A + " + " + g.dealDice2B + " = "
                + (g.dealDice2A + g.dealDice2B) + "，两把合计 " + g.dealTotalStacks
                + " 叠：从 " + g.players.get(g.openSeat).getName() + " 门前的牌数过 " + g.dealTotalStacks
                + " 叠（这几叠留作牌尾），庄家从第 " + (g.dealTotalStacks + 1) + " 叠开始抓");
        // 座次是逆时针（庄家→下家→对家→上家），牌墙却是顺时针被吃掉的，两者反着来
        StringBuilder cw = new StringBuilder();
        StringBuilder ccw = new StringBuilder();
        for (int k = 0; k < 4; k++) {
            if (k > 0) {
                cw.append(" → ");
                ccw.append(" → ");
            }
            cw.append(g.players.get(((g.openSeat - k) % 4 + 4) % 4).getName());
            ccw.append(g.players.get(((g.dealerSeat + k) % 4 + 4) % 4).getName());
        }
        g.log("牌墙走向：从 " + g.players.get(g.openSeat).getName() + " 的墙开门，顺时针依次 " + cw
                + "；抓牌顺序是逆时针 " + ccw);
    }

    /** 两把骰子一起亮（不看动画的场合：骰子直接算摇完，日志一次补全） */
    void revealAllDealDice() {
        g.openDice1Shown = true;
        g.openDice2Shown = true;
        logDealDice1();
        logDealDice2();
    }

    /** 发牌计划：前 3 轮每家 4 张，第 4 轮庄家跳牌 2 张、其余三家各 1 张，合计 53 张 */
    void buildDealPlan() {
        g.dealPlan.clear();
        for (int round = 0; round < 3; round++) {
            for (int i = 0; i < 4; i++) {
                g.dealPlan.add(new int[]{(g.dealerSeat + i) % 4, 4, 0});
            }
        }
        g.dealPlan.add(new int[]{g.dealerSeat, 2, 1});
        IntStream.range(1, 4).mapToObj(i -> new int[]{(g.dealerSeat + i) % 4, 1, 0}).forEachOrdered(g.dealPlan::add);
    }

    /** 发牌要不要一批一批地走：只有真人对局（有动画节奏）才走，测试里一口气发完 */
    boolean pacedDeal() {
        return g.scheduler != null && g.aiDelayMs > 0 && g.aiDelayMs <= 3000;
    }

    /** 发一批：这几张从牌头抓，抓完牌墙正面就少几张，前端看得见牌墙在少、那家的牌在长 */
    void dealOneBatch() {
        if (g.dealStep < 0 || g.dealStep >= g.dealPlan.size()) {
            return;
        }
        int[] batch = g.dealPlan.get(g.dealStep);
        GamePlayer p = g.players.get(batch[0]);
        // 庄家第 4 轮跳牌：第一张照常拿牌头那一叠的上面一张，第二张隔开一整叠再拿上面一张，
        // 中间那叠一张不动——牌墙上会留下一个洞，闲家照样一张一张接着摸
        boolean jump = batch[2] == 1 && batch[1] > 1;
        int got = 0;
        for (int k = 0; k < batch[1]; k++) {
            TileItem t = jump && k == batch[1] - 1 ? g.wall.drawJump() : g.wall.draw();
            if (t == null) {
                break;
            }
            p.addTile(t);
            got++;
            if (batch[2] == 1) {
                g.dealerExtraTile = t;
            }
        }
        g.dealSeat = batch[0];
        g.dealBatch = got;
        g.dealStep++;
    }

    void scheduleDealStep(long delay) {
        if (g.scheduler == null || g.phase != Phase.DEAL) {
            return;
        }
        final int token = g.turnToken;
        try {
            g.scheduler.schedule(() -> {
                synchronized (g) {
                    dealNext(token);
                }
            }, Math.max(1, delay), TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 调度器关了：别卡在发牌阶段，直接发完
            while (g.dealStep < g.dealPlan.size()) {
                dealOneBatch();
            }
            finishDeal();
        }
    }

    /** 一批一批地发牌：每批之间停一下，牌墙一张张少、各家手牌一点点长起来 */
    void dealNext(int token) {
        if (token != g.turnToken || g.phase != Phase.DEAL) {
            return;
        }
        if (g.dealStep >= g.dealPlan.size()) {
            finishDeal();
            return;
        }
        if (g.dealStep == 0) {
            // 骰子摇完、正式开始搬牌了才写这两行日志：
            // 玩家还没投骰的时候日志里就写"庄家摇骰 3+4=7"，看着像已经摇过了
            revealAllDealDice();
            g.log("开始抓牌：庄家先抓两叠，按逆时针一家两叠连抓三轮，第 4 轮庄家跳牌——隔一叠拿上面那张");
        }
        dealOneBatch();
        if (g.dealStep >= g.dealPlan.size()) {
            scheduleDealStep(DEAL_FINISH_MS);
        } else {
            scheduleDealStep(DEAL_STEP_MS);
        }
    }

    /** 抓完了：理牌、记花，接着等庄家摇骰定混（或直接开牌） */
    void finishDeal() {
        if (g.phase != Phase.DEAL) {
            return;
        }
        for (GamePlayer p : g.players) {
            p.sortHand();
        }
        // 起手花牌：两张是一对将，留着有用；只有一张的话它进不了牌型，
        // 攥在手里就是死牌（整局听不了也胡不了），这里替玩家亮出去补一张
        for (GamePlayer p : g.players) {
            int flowers = p.getFlowers().size();
            if (flowers > 1) {
                g.log(p.getName() + " 起手拿到 " + flowers + " 张花牌，可以扭花");
                continue;
            }
            if (flowers == 1) {
                g.log(p.getName() + " 起手只有一张花牌「" + p.getFlowers().get(0).name()
                        + "」，亮花补一张");
                g.niuFlow.doNiuHua(p);
                if (g.result != null) {
                    return;
                }
                p.sortHand();
            }
        }
        g.log("抓牌结束：庄家 14 张、闲家各 13 张，牌墙剩余 " + g.wall.remaining() + " 张");
        // 庄家第 14 张是跳牌抓在手里的，不再走摸牌（再摸一张就是 15 张的相公）
        g.lastDrawTile = g.dealerExtraTile;
        g.dealerExtraTile = null;
        g.firstTurnOfGame = true;
        if (g.settings.isHunEnabled()) {
            // 抓完牌先等庄家摇骰定混，摇完由庄家直接出牌（AI 庄家由下面的 AI 流程自动摇）
            g.phase = Phase.ROLL_HUN;
            g.currentSeat = g.dealerSeat;
            g.pending = null;
            g.log("等待庄家 " + g.players.get(g.dealerSeat).getName() + " 摇骰定混");
            g.turnToken++;
            g.aiFlow.scheduleTimeout();
            g.aiFlow.maybeTriggerAi();
            return;
        }
        g.enterDealerTurn();
    }
}
