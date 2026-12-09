package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * 电脑与超时：谁该动了、电脑隔多久动手、真人迟迟不动怎么兜底。
 * <p>
 * 一切动作最终都回到 {@link Game#act(int, Action)}，这里只管「什么时候轮到谁」。
 *
 * @author PC
 */
public class AiFlow {


    private final Game g;

    AiFlow(Game game) {
        this.g = game;
    }

    /** 结算后亮牌：这一家本局的手牌（没结算就返回 null，前端按未亮牌处理） */
    List<TileItem> revealHandOf(int seat) {
        if (g.phase != Phase.FINISHED) {
            return null;
        }
        return g.revealHands.get(seat);
    }

    /* ------------------------------------------------------------------ */
    /* 计时与托管                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * 单机等真人时的「假死」兜底：3 分钟一点动静都没有，替他走一步。
     * <p>
     * 单机不排 15 秒是本意，但客户端切后台被冻结、WebView 不再轮询时，
     * 服务端要是一个任务都不排，牌局就永久停在「等你出牌」，只能杀进程。
     * 3 分钟远超正常思考时间，人真的不在才动手。
     * <p>
     * BUG-068：这个数原来在 AiFlow 和 Room 各写一份（180_000 / 180000），
     * 调一方另一方不动，投骰兜底和出牌兜底就对不上了。现在只此一处，Room 直接引用。
     */
    public static final long IDLE_FALLBACK_MS = 180_000L;

    /** 前端多久没来拉状态就算「人不在」：轮询最快 700ms、单机推送兜底 4 秒，8 秒够宽松 */
    public static final long CLIENT_ALIVE_MS = 8_000L;

    /**
     * 这一拍是不是在等桌上唯一的那个真人。
     * <p>
     * 单机局（另外三家都是电脑）里，等多久都不会拖住别人，就不该替他动手：
     * 以前 15 秒一到「自动打出」一张，玩家看着就是「牌自己飞出去了」。
     * 联机局里只要还有第二个真人，超时照旧，否则一个人愣住整桌都得陪等。
     * <p>人数每拍现算（BUG-068）：联机里别人退出被托管成 AI 后，下一拍就该按单机处理。
     */
    private boolean waitingOnlyHuman() {
        if (!g.singleHumanNow()) {
            return false;
        }
        if (g.phase == Phase.TURN || g.phase == Phase.ROLL_HUN) {
            GamePlayer p = g.players.get(g.currentSeat);
            return p != null && !p.isAi();
        }
        if (g.pending != null) {
            for (Integer s : g.pending.options.keySet()) {
                if (!g.pending.responses.containsKey(s)) {
                    GamePlayer p = g.players.get(s);
                    if (p != null && !p.isAi()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * 桌上唯一那个真人，前端最近还在拉状态吗（8 秒内有过一次）。
     * <p>
     * 2026-12-07 爸爸定 B：单机自己也读 15 秒。但「读秒」只对**正在看牌**的人有意义——
     * 切后台 / 锁屏以后没人看得见数字，替他动手就是白扔一手牌。
     * 所以单机局的催与不催，看这一座最近有没有轮询，而不是看桌上有几个真人。
     */
    private boolean singleHumanAttentive() {
        if (!g.singleHumanNow()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (g.phase == Phase.TURN || g.phase == Phase.ROLL_HUN) {
            GamePlayer p = g.players.get(g.currentSeat);
            return p != null && !p.isAi() && now - p.getLastSeen() < CLIENT_ALIVE_MS;
        }
        if (g.pending != null) {
            for (Integer s : g.pending.options.keySet()) {
                if (!g.pending.responses.containsKey(s)) {
                    GamePlayer p = g.players.get(s);
                    if (p != null && !p.isAi() && now - p.getLastSeen() < CLIENT_ALIVE_MS) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
    /**
     * 响应窗口里第一个还没表态的真人座位（托管用；没有就 -1）。
     */
    private int firstWaitingHumanSeat() {
        if (g.pending == null) {
            return -1;
        }
        for (Integer s : g.pending.options.keySet()) {
            if (!g.pending.responses.containsKey(s)) {
                GamePlayer p = g.players.get(s);
                if (p != null && !p.isAi()) {
                    return s;
                }
            }
        }
        return -1;
    }

    /**
     * 新开一个操作窗口：起一只满格的 15 秒表，超时任务也按这 15 秒排。
     * <p>换人、换阶段（轮到下一家出牌、进入吃碰杠响应）都走这里。
     */
    void scheduleTimeout() {
        if (g.scheduler == null || g.phase == Phase.FINISHED) {
            return;
        }
        if (waitingOnlyHuman() && !singleHumanAttentive()) {
            // 单机等真人：不显示读秒（deadline 清 0），但留一只 3 分钟的假死兜底
            g.deadline = 0;
            scheduleFallback();
            return;
        }
        g.deadline = System.currentTimeMillis() + g.actionTimeoutSeconds * 1000L;
        scheduleAt(g.deadline);
    }

    /**
     * BUG-023：**本回合里的小动作**（扭花 / 续扭 / 换混）不改倒计时，只按原来那只表的
     * 剩余时间补排一次超时任务。
     *
     * <p>以前这里跟新窗口一样排「从现在起 15 秒」，而 {@code NiuFlow} 只在展示用的
     * {@code deadline} 上做了回退 —— 屏幕上倒数归零了，真正会动手的那个任务还挂在
     * 「扭牌那一刻 + 15 秒」，于是牌桌不动；反复扭还能一路把自动出牌往后拖。
     * 现在任务本身也钉在同一个 deadline 上，到点必动。
     */
    void scheduleTimeoutKeepingDeadline() {
        if (g.scheduler == null || g.phase == Phase.FINISHED) {
            return;
        }
        // 单机里那个真人还没动手：既不重新起表，也不补排到旧 deadline 上
        if (waitingOnlyHuman() && !singleHumanAttentive()) {
            g.deadline = 0;
            scheduleFallback();
            return;
        }
        long now = System.currentTimeMillis();
        if (g.deadline <= now) {
            // 已经过点（或本来就没有，比如轮到电脑）才重新起表，否则这一家永远等不到超时
            g.deadline = now + g.actionTimeoutSeconds * 1000L;
        }
        scheduleAt(g.deadline);
    }

    /**
     * 把超时任务排到指定时刻：delay 由 deadline 算，不写死秒数。
     * <p>同一个窗口里重复排几次也无所谓：先到的那个动手后 turnToken 就变了，
     * 后到的在 {@link #onTimeout(int)} 里一眼认出自己是旧的，直接返回。
     */
    private void scheduleAt(long dueAt) {
        // 单机等真人：不排 15 秒那种「替他动手」的任务，只留假死兜底
        if (waitingOnlyHuman() && !singleHumanAttentive()) {
            g.deadline = 0;
            scheduleFallback();
            return;
        }
        final int token = g.turnToken;
        long delayMs = Math.max(0L, dueAt - System.currentTimeMillis());
        try {
            // BUG-038：判负走独立计时池，AI 节奏再挤也不会把超时推迟
            g.timers().schedule(() -> {
                synchronized (g.lock) {
                    onTimeout(token);
                }
            }, delayMs, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 调度器已关闭，忽略
        }
    }

    /**
     * 排一只 3 分钟的假死兜底。
     * <p>不是读秒表：{@code deadline} 始终是 0，前端不会出现倒计时；
     * 到点时 {@code turnToken} 变了（人已经操作过 / 换人了）就自己作废。
     */
    private void scheduleFallback() {
        if (g.scheduler == null) {
            return;
        }
        final int token = g.turnToken;
        try {
            g.timers().schedule(() -> {
                synchronized (g.lock) {
                    onTimeout(token, true);
                }
            }, IDLE_FALLBACK_MS, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            // 调度器关了：忽略
        }
    }

    /** 超时：当前玩家随机打出一张牌 / 未响应的玩家自动过 */
    synchronized void onTimeout(int token) {
        onTimeout(token, false);
    }

    /**
     * 超时（或假死兜底）真的动手。
     *
     * @param token 排队时的回合号
     * @param force true = 单机局 3 分钟没人动，明知是等真人也替他走一步
     */
    synchronized void onTimeout(int token, boolean force) {
        if (token != g.turnToken || g.phase == Phase.FINISHED) {
            return;
        }
        // 兜一层：单机等真人时，旧任务漏进来一律不许替他出牌；只有假死兜底能越过
        if (!force && waitingOnlyHuman() && !singleHumanAttentive()) {
            return;
        }
        if (force && waitingOnlyHuman()) {
            // BUG-070：不是替他单独走一步，而是整个人交给电脑托管
            // （人一操作 Room 就把座位还回去）。没接回调时仍走下面的老路。
            int seat = g.phase == Phase.TURN || g.phase == Phase.ROLL_HUN
                    ? g.currentSeat : firstWaitingHumanSeat();
            if (g.idleTakeover != null && seat >= 0) {
                g.idleTakeover.accept(seat);
                return;
            }
            g.log("等你 3 分钟没动静，先替你走一步（回来接着打）");
        }
        if (g.phase == Phase.ROLL_HUN) {
            // 庄家（真人）迟迟不摇，超时自动摇，牌局不卡住
            g.log(g.players.get(g.currentSeat).getName() + " 迟迟未摇骰，自动摇骰定混");
            g.doRollHun(g.currentSeat);
        } else if (g.phase == Phase.TURN) {
            GamePlayer p = g.players.get(g.currentSeat);
            if (p.getHand().isEmpty()) {
                // BUG-017：手里一张牌都没有（数据异常或极端副露）时无人可出，
                // 以前这里直接 return，deadline 已过、phase 还停在 TURN，整桌永远等下去。
                // 没有可出的牌就直接荒庄收摊，别把牌桌吊死。
                g.log(p.getName() + " 手里已无牌，本局荒庄");
                g.settleFlow.settleDraw();
                return;
            }
            // 2.0.0 修 BUG-016：随机池先剔花牌。doDiscard 遇到花牌直接 return，
            // 而超时不会再排一次，deadline 已过、phase 仍是 TURN，牌局就卡在这一家。
            List<TileItem> pool = new ArrayList<TileItem>();
            for (TileItem c : p.getHand()) {
                if (!Tile.isFlower(c.getCode())) {
                    pool.add(c);
                }
            }
            if (pool.isEmpty()) {
                // BUG-050：整手只剩花牌（数据异常）时以前退回打一张花，doDiscard 直接 return、
                // 又不会重排超时，牌局照样卡死。没有能打的牌就荒庄收摊。
                g.log(p.getName() + " 手里只剩花牌，本局荒庄");
                g.settleFlow.settleDraw();
                return;
            }
            TileItem t = pool.get(g.random.nextInt(pool.size()));
            // 单机读秒到点：说清楚是「替你打了一张」，别让人以为牌自己飞了
            g.log(g.singleHumanNow() ? "读秒到点，先替你打一张" : p.getName() + " 操作超时");
            g.turnFlow.doDiscard(g.currentSeat, t, true);
        } else if (g.pending != null) {
            for (Integer s : g.pending.options.keySet()) {
                if (!g.pending.responses.containsKey(s)) {
                    g.pending.responses.put(s, Action.Type.PASS);
                    g.log(g.players.get(s).getName() + " 响应超时，自动过");
                }
            }
            g.responseFlow.resolveResponses();
        }
    }

    int remainingSeconds() {
        if (g.phase == Phase.FINISHED || g.deadline <= 0) {
            return 0;
        }
        long left = g.deadline - System.currentTimeMillis();
        return (int) Math.max(0, (left + 999) / 1000);
    }

    void maybeTriggerAi() {
        if (g.phase == Phase.FINISHED) {
            return;
        }
        if (g.aiDelayMs <= 0) {
            // 同步模式（测试/无延迟）：用循环驱动，避免递归过深。
            // 没有动画可等，摇完混那笔等待直接作废
            g.aiDelayBoostMs = 0;
            if (g.aiPumping) {
                return;
            }
            g.aiPumping = true;
            try {
                int guard = 0;
                while (g.phase != Phase.FINISHED && guard++ < 20000) {
                    Integer seat = nextAiSeat();
                    if (seat == null) {
                        break;
                    }
                    Action a = Ai.decide(g, seat);
                    if (a == null || !g.act(seat, a)) {
                        // 这一手电脑给不出能执行的动作：先随手打一张再试，
                        // 兜不住才退出循环，否则 phase 停在 TURN，外面只会看到「一局打不完」
                        if (fallbackDiscard(seat)) {
                            continue;
                        }
                        break;
                    }
                }
            } finally {
                g.aiPumping = false;
            }
            return;
        }
        if (g.scheduler == null) {
            return;
        }
        // 电脑刚摸完牌：先让界面上「牌墙少一张、手上多一张」停一下，看清是谁摸的牌，再出牌
        long delay = g.aiDelayMs;
        if (g.phase == Phase.TURN && g.lastDrawTile != null && g.players.get(g.currentSeat).isAi()) {
            delay += Game.DRAW_PAUSE_MS;
        }
        // 刚摇完混那一下：等前端的骰子、翻混过场播完再让电脑出手。
        // 只有确实有电脑要动时才等、才清：庄家是真人时这笔等待用不上，
        // 留着会把下一手电脑的出牌也一起拖慢
        List<Integer> aiSeats = waitingAiSeats();
        if (!aiSeats.isEmpty() && g.aiDelayBoostMs > 0) {
            delay += g.aiDelayBoostMs;
            g.aiDelayBoostMs = 0;
        }
        for (Integer s : aiSeats) {
            final int seat = s;
            final int token = g.turnToken;
            g.scheduler.schedule(() -> {
                synchronized (g.lock) {
                    runAi(seat, token);
                }
            }, delay, TimeUnit.MILLISECONDS);
        }
    }

    /** 当前需要电脑做决定的座位（没有则返回 null） */
    private Integer nextAiSeat() {
        if (g.phase == Phase.FINISHED) {
            return null;
        }
        if (g.phase == Phase.ROLL_HUN) {
            return g.players.get(g.currentSeat).isAi() ? g.currentSeat : null;
        }
        if (g.phase == Phase.TURN) {
            return g.players.get(g.currentSeat).isAi() ? g.currentSeat : null;
        }
        if (g.pending != null) {
            for (Integer s : g.pending.options.keySet()) {
                if (g.players.get(s).isAi() && !g.pending.responses.containsKey(s)) {
                    return s;
                }
            }
        }
        return null;
    }

    /**
     * 列出当前正等着电脑出手的座位号。
     *
     * @return 需要电脑行动的座位号列表，没有则为空列表
     */
    private List<Integer> waitingAiSeats() {
        List<Integer> seats = new ArrayList<>();
        if (g.phase == Phase.ROLL_HUN) {
            // AI 庄家自己摇骰，不用玩家点
            if (g.players.get(g.currentSeat).isAi()) {
                seats.add(g.currentSeat);
            }
        } else if (g.phase == Phase.TURN) {
            if (g.players.get(g.currentSeat).isAi()) {
                seats.add(g.currentSeat);
            }
        } else if (g.pending != null) {
            for (Integer s : g.pending.options.keySet()) {
                if (g.players.get(s).isAi() && !g.pending.responses.containsKey(s)) {
                    seats.add(s);
                }
            }
        }
        return seats;
    }

    void runAi(int seat, int token) {
        if (token != g.turnToken || g.phase == Phase.FINISHED) {
            return;
        }
        if (g.phase == Phase.ROLL_HUN && seat != g.currentSeat) {
            return;
        }
        if (g.phase == Phase.TURN && seat != g.currentSeat) {
            return;
        }
        if ((g.phase == Phase.RESPONSE || g.phase == Phase.QIANG_GANG)
                && (g.pending == null || g.pending.responses.containsKey(seat))) {
            return;
        }
        Action a = Ai.decide(g, seat);
        if (a != null && g.act(seat, a)) {
            return;
        }
        // 兜底：电脑没给出能执行的动作时，别把牌局晾在这儿等十几秒超时
        fallbackDiscard(seat);
    }

    /**
     * 电脑给不出能执行的动作时，随手打一张能打的牌，别把牌桌晾在 TURN 上。
     * <p>
     * 带调度器时这段兜底只在 {@link #runAi} 里走过；同步模式（压测 / 单测）以前没有，
     * {@code Ai.decide} 返回 null 或 {@code act} 失败就直接跳出循环，phase 停在 TURN，
     * 台架看到的就是「一局打不完」。两条路现在走同一套。
     *
     * @param seat 要替他动手的座位
     * @return true = 已经替他打出了一张
     */
    private boolean fallbackDiscard(int seat) {
        if (g.phase != Phase.TURN || seat != g.currentSeat) {
            return false;
        }
        GamePlayer player = g.players.get(seat);
        if (player.getHand().isEmpty()) {
            // 一张牌都没有：没人能出，按荒庄收摊（和超时兜底同一口径）
            g.log(player.getName() + " 手里已无牌，本局荒庄");
            g.settleFlow.settleDraw();
            return true;
        }
        for (TileItem t : player.getHand()) {
            if (!Tile.isFlower(t.getCode())) {
                g.turnFlow.doDiscard(seat, t, true);
                return true;
            }
        }
        // 整手只剩花牌：花牌打不出去，再等下去就是死锁，本局按荒庄收
        g.log(player.getName() + " 手里只剩花牌，本局荒庄");
        g.settleFlow.settleDraw();
        return true;
    }
}
