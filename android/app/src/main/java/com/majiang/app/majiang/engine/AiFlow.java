package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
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
class AiFlow {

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
     * 这一拍是不是在等桌上唯一的那个真人。
     * <p>
     * 单机局（另外三家都是电脑）里，等多久都不会拖住别人，就不该替他动手：
     * 以前 15 秒一到「自动打出」一张，玩家看着就是「牌自己飞出去了」。
     * 联机局里只要还有第二个真人，超时照旧，否则一个人愣住整桌都得陪等。
     */
    private boolean waitingOnlyHuman() {
        if (!g.singleHuman) {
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
     * 新开一个操作窗口：起一只满格的 15 秒表，超时任务也按这 15 秒排。
     * <p>换人、换阶段（轮到下一家出牌、进入吃碰杠响应）都走这里。
     */
    void scheduleTimeout() {
        if (g.scheduler == null || g.phase == Phase.FINISHED) {
            return;
        }
        if (waitingOnlyHuman()) {
            // 单机等真人：不排超时，deadline 清 0，前端那圈读秒也跟着不显示
            g.deadline = 0;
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
        if (waitingOnlyHuman()) {
            g.deadline = 0;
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
        // 单机等真人：不排任何「替他动手」的任务
        if (waitingOnlyHuman()) {
            g.deadline = 0;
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

    /** 超时：当前玩家随机打出一张牌 / 未响应的玩家自动过 */
    synchronized void onTimeout(int token) {
        if (token != g.turnToken || g.phase == Phase.FINISHED) {
            return;
        }
        // 兜一层：单机等真人时，万一有旧任务漏进来也不许替玩家出牌
        if (waitingOnlyHuman()) {
            return;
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
                if (!com.majiang.app.majiang.rule.Tile.isFlower(c.getCode())) {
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
            g.log(p.getName() + " 操作超时");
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
        if (g.phase == Phase.TURN && seat == g.currentSeat) {
            for (TileItem t : g.players.get(seat).getHand()) {
                if (!com.majiang.app.majiang.rule.Tile.isFlower(t.getCode())) {
                    g.turnFlow.doDiscard(seat, t, true);
                    return;
                }
            }
        }
    }
}
