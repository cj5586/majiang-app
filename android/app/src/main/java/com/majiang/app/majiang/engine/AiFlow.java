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


    private final Game game;

    AiFlow(Game game) {
        this.game = game;
    }

    /** 结算后亮牌：这一家本局的手牌（没结算就返回 null，前端按未亮牌处理） */
    List<TileItem> revealHandOf(int seat) {
        if (game.phase != Phase.FINISHED) {
            return null;
        }
        return game.revealHands.get(seat);
    }

    /* ------------------------------------------------------------------ */
    /* 计时与托管                                                         */
    /* ------------------------------------------------------------------ */

    /**
     * 一张牌都没动过时的第二道兜底：3 分钟。
     * <p>
     * 第一道兜底是出牌时限（房间规则里的 15/30 秒），到点就把整座交给电脑；
     * 这一道是给它兜底的 —— 万一那只超时任务没排上（客户端被冻结、调度线程异常），
     * 房间巡检还能按「这么久没动手」把座位托管掉，牌局不至于永久停在「等你出牌」。
     * <p>
     * BUG-068：这个数原来在 AiFlow 和 Room 各写一份（180_000 / 180000），
     * 调一方另一方不动，投骰兜底和出牌兜底就对不上了。现在只此一处，Room 直接引用。
     */
    public static final long IDLE_FALLBACK_MS = 180_000L;

    /** 前端多久没来拉状态就算「人不在」：轮询最快 700ms、单机推送兜底 4 秒，8 秒够宽松 */
    public static final long CLIENT_ALIVE_MS = 8_000L;

    /**
     * 响应窗口里第一个还没表态的真人座位（托管用；没有就 -1）。
     */
    private int firstWaitingHumanSeat() {
        if (game.pending == null) {
            return -1;
        }
        for (Integer count : game.pending.options.keySet()) {
            if (!game.pending.responses.containsKey(count)) {
                GamePlayer player = game.players.get(count);
                if (player != null && !player.isAi()) {
                    return count;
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
        if (game.scheduler == null || game.phase == Phase.FINISHED) {
            return;
        }
        // 2026-12-10 爸爸口径：不分单机还是联机，一手牌到出牌时限没出就整座托管。
        // 读秒一直显示（deadline 不再清 0），到点由 onTimeout 把这一座交给电脑。
        game.deadline = System.currentTimeMillis() + game.actionTimeoutSeconds * 1000L;
        scheduleAt(game.deadline);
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
        if (game.scheduler == null || game.phase == Phase.FINISHED) {
            return;
        }
        // 2026-12-10：单机不再有「不排读秒」这条快捷路，统一按房间规则的表走
        long now = System.currentTimeMillis();
        if (game.deadline <= now) {
            // 已经过点（或本来就没有，比如轮到电脑）才重新起表，否则这一家永远等不到超时
            game.deadline = now + game.actionTimeoutSeconds * 1000L;
        }
        scheduleAt(game.deadline);
    }

    /**
     * 把超时任务排到指定时刻：delay 由 deadline 算，不写死秒数。
     * <p>同一个窗口里重复排几次也无所谓：先到的那个动手后 turnToken 就变了，
     * 后到的在 {@link #onTimeout(int)} 里一眼认出自己是旧的，直接返回。
     */
    private void scheduleAt(long dueAt) {
        final int token = game.turnToken;
        long delayMs = Math.max(0L, dueAt - System.currentTimeMillis());
        try {
            // BUG-038：判负走独立计时池，AI 节奏再挤也不会把超时推迟
            game.timers().schedule(() -> {
                synchronized (game.lock) {
                    onTimeout(token);
                }
            }, delayMs, TimeUnit.MILLISECONDS);
        } catch (Exception exception) {
            // 调度器已关闭，忽略
        }
    }

    /**
     * 到点真的动手：出牌窗口和吃碰杠响应窗口一律「整座交给电脑」，
     * 只有摇骰阶段保持自动摇（骰子交给电脑会停在骰子界面，见 2.0.160 那条经验）。
     *
     * <p>为什么不再「替他打一张」：爸爸 2026-12-10 口径 —— 任何场景下一手牌到时限还没出，
     * 就把这一座交给电脑托管，后面几手也由电脑接着打；人一操作（出牌 / 摇骰 / 聊天），
     * {@code Room} 立刻把座位还给他。扣不扣分由 Room 按「这一座有没有掉线」判。
     *
     * @param token 排队时的回合号；和当前回合号不一致说明这任务是上一轮的，直接作废
     */
    synchronized void onTimeout(int token) {
        if (token != game.turnToken || game.phase == Phase.FINISHED) {
            return;
        }
        if (game.phase == Phase.ROLL_HUN) {
            // 庄家（真人）迟迟不摇，超时自动摇，牌局不卡住
            game.log(game.players.get(game.currentSeat).getName() + " 迟迟未摇骰，自动摇骰定混");
            game.doRollHun(game.currentSeat);
        } else if (game.phase == Phase.TURN) {
            GamePlayer currentPlayer = game.players.get(game.currentSeat);
            if (currentPlayer.getHand().isEmpty()) {
                // BUG-017：手里一张牌都没有（数据异常或极端副露）时无人可出，
                // 以前这里直接 return，deadline 已过、phase 还停在 TURN，整桌永远等下去。
                // 没有可出的牌就直接荒庄收摊，别把牌桌吊死。
                game.log(currentPlayer.getName() + " 手里已无牌，本局荒庄");
                game.settleFlow.settleDraw();
                return;
            }
            // 2.0.0 修 BUG-016：随机池先剔花牌。doDiscard 遇到花牌直接 return，
            // 而超时不会再排一次，deadline 已过、phase 仍是 TURN，牌局就卡在这一家。
            List<TileItem> discardPool = new ArrayList<TileItem>();
            for (TileItem handTile : currentPlayer.getHand()) {
                if (!Tile.isFlower(handTile.getCode())) {
                    discardPool.add(handTile);
                }
            }
            if (discardPool.isEmpty()) {
                // BUG-050：整手只剩花牌（数据异常）时以前退回打一张花，doDiscard 直接 return、
                // 又不会重排超时，牌局照样卡死。没有能打的牌就荒庄收摊。
                game.log(currentPlayer.getName() + " 手里只剩花牌，本局荒庄");
                game.settleFlow.settleDraw();
                return;
            }
            // 2026-12-10 爸爸口径：到时限还没出牌 → 整座交给电脑托管，
            // 后面几手它也接着打；人回来点一下「托管中」就把座位收回去。
            if (game.idleTakeover != null) {
                game.log(currentPlayer.getName() + " 到时限没出牌，整座交给电脑");
                game.idleTakeover.accept(game.currentSeat);
                return;
            }
            // 没接回调（单测里直接开 Game）：退回「随机替他打一张」，至少牌局能往下走
            TileItem chosenTile = discardPool.get(game.random.nextInt(discardPool.size()));
            game.log(currentPlayer.getName() + " 操作超时");
            game.turnFlow.doDiscard(game.currentSeat, chosenTile, true);
        } else if (game.pending != null) {
            // 2026-12-10：吃 / 碰 / 杠 的按钮摆着没人点，也按「到点即托管」，
            // 由电脑替他决定吃碰还是过。没接回调时退回原来的「自动过」。
            int waitingSeat = firstWaitingHumanSeat();
            if (game.idleTakeover != null && waitingSeat >= 0) {
                game.log(game.players.get(waitingSeat).getName() + " 到时限没表态，整座交给电脑");
                game.idleTakeover.accept(waitingSeat);
                return;
            }
            for (Integer waitingSeatKey : game.pending.options.keySet()) {
                if (!game.pending.responses.containsKey(waitingSeatKey)) {
                    game.pending.responses.put(waitingSeatKey, Action.Type.PASS);
                    game.log(game.players.get(waitingSeatKey).getName() + " 响应超时，自动过");
                }
            }
            game.responseFlow.resolveResponses();
        }
    }

    int remainingSeconds() {
        if (game.phase == Phase.FINISHED || game.deadline <= 0) {
            return 0;
        }
        long left = game.deadline - System.currentTimeMillis();
        return (int) Math.max(0, (left + 999) / 1000);
    }

    void maybeTriggerAi() {
        if (game.phase == Phase.FINISHED) {
            return;
        }
        if (game.aiDelayMs <= 0) {
            // 同步模式（测试/无延迟）：用循环驱动，避免递归过深。
            // 没有动画可等，摇完混那笔等待直接作废
            game.aiDelayBoostMs = 0;
            if (game.aiPumping) {
                return;
            }
            game.aiPumping = true;
            try {
                int guard = 0;
                while (game.phase != Phase.FINISHED && guard++ < 20000) {
                    Integer seat = nextAiSeat();
                    if (seat == null) {
                        break;
                    }
                    Action action = Ai.decide(game, seat);
                    if (action == null || !game.act(seat, action)) {
                        // 这一手电脑给不出能执行的动作：先随手打一张再试，
                        // 兜不住才退出循环，否则 phase 停在 TURN，外面只会看到「一局打不完」
                        if (fallbackDiscard(seat)) {
                            continue;
                        }
                        break;
                    }
                }
            } finally {
                game.aiPumping = false;
            }
            return;
        }
        if (game.scheduler == null) {
            return;
        }
        // 电脑刚摸完牌：先让界面上「牌墙少一张、手上多一张」停一下，看清是谁摸的牌，再出牌
        long delay = game.aiDelayMs;
        if (game.phase == Phase.TURN && game.lastDrawTile != null && game.players.get(game.currentSeat).isAi()) {
            delay += Game.DRAW_PAUSE_MS;
        }
        // 刚摇完混那一下：等前端的骰子、翻混过场播完再让电脑出手。
        // 只有确实有电脑要动时才等、才清：庄家是真人时这笔等待用不上，
        // 留着会把下一手电脑的出牌也一起拖慢
        List<Integer> aiSeats = waitingAiSeats();
        if (!aiSeats.isEmpty() && game.aiDelayBoostMs > 0) {
            delay += game.aiDelayBoostMs;
            game.aiDelayBoostMs = 0;
        }
        for (Integer count : aiSeats) {
            final int seat = count;
            final int token = game.turnToken;
            game.scheduler.schedule(() -> {
                synchronized (game.lock) {
                    runAi(seat, token);
                }
            }, delay, TimeUnit.MILLISECONDS);
        }
    }

    /** 当前需要电脑做决定的座位（没有则返回 null） */
    private Integer nextAiSeat() {
        if (game.phase == Phase.FINISHED) {
            return null;
        }
        if (game.phase == Phase.ROLL_HUN) {
            return game.players.get(game.currentSeat).isAi() ? game.currentSeat : null;
        }
        if (game.phase == Phase.TURN) {
            return game.players.get(game.currentSeat).isAi() ? game.currentSeat : null;
        }
        if (game.pending != null) {
            for (Integer count : game.pending.options.keySet()) {
                if (game.players.get(count).isAi() && !game.pending.responses.containsKey(count)) {
                    return count;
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
        if (game.phase == Phase.ROLL_HUN) {
            // AI 庄家自己摇骰，不用玩家点
            if (game.players.get(game.currentSeat).isAi()) {
                seats.add(game.currentSeat);
            }
        } else if (game.phase == Phase.TURN) {
            if (game.players.get(game.currentSeat).isAi()) {
                seats.add(game.currentSeat);
            }
        } else if (game.pending != null) {
            for (Integer count : game.pending.options.keySet()) {
                if (game.players.get(count).isAi() && !game.pending.responses.containsKey(count)) {
                    seats.add(count);
                }
            }
        }
        return seats;
    }

    void runAi(int seat, int token) {
        if (token != game.turnToken || game.phase == Phase.FINISHED) {
            return;
        }
        if (game.phase == Phase.ROLL_HUN && seat != game.currentSeat) {
            return;
        }
        if (game.phase == Phase.TURN && seat != game.currentSeat) {
            return;
        }
        if ((game.phase == Phase.RESPONSE || game.phase == Phase.QIANG_GANG)
                && (game.pending == null || game.pending.responses.containsKey(seat))) {
            return;
        }
        Action action = Ai.decide(game, seat);
        if (action != null && game.act(seat, action)) {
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
        if (game.phase != Phase.TURN || seat != game.currentSeat) {
            return false;
        }
        GamePlayer player = game.players.get(seat);
        if (player.getHand().isEmpty()) {
            // 一张牌都没有：没人能出，按荒庄收摊（和超时兜底同一口径）
            game.log(player.getName() + " 手里已无牌，本局荒庄");
            game.settleFlow.settleDraw();
            return true;
        }
        for (TileItem tile : player.getHand()) {
            if (!Tile.isFlower(tile.getCode())) {
                game.turnFlow.doDiscard(seat, tile, true);
                return true;
            }
        }
        // 整手只剩花牌：花牌打不出去，再等下去就是死锁，本局按荒庄收
        game.log(player.getName() + " 手里只剩花牌，本局荒庄");
        game.settleFlow.settleDraw();
        return true;
    }
}
