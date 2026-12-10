package com.majiang.app.majiang.engine;

import com.majiang.app.majiang.engine.Game.Phase;
import com.majiang.app.majiang.rule.NiuRules;
import com.majiang.app.majiang.rule.TileItem;
import com.majiang.app.majiang.rule.WinInfo;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 结算：胡牌、荒庄、局末清花。算钱的部分见 {@link ScoreBook}。
 * <p>
 * 这里只做「这一局怎么收场」：亮牌、记账、把结果塞回 {@link Game}。
 * @author PC
 */
class SettleFlow {

    private final Game game;

    SettleFlow(Game game) {
        this.game = game;
    }

    /** 吃 / 碰 后由该玩家出牌 */
    void enterClaimTurn(int seat) {
        game.currentSeat = seat;
        game.phase = Phase.TURN;
        game.lastDrawTile = null;
        game.lastGangSeat = -1;
        game.turnToken++;
        game.aiFlow.scheduleTimeout();
        game.aiFlow.maybeTriggerAi();
    }

    /* ------------------------------------------------------------------ */
    /* 结算                                                                 */
    /* ------------------------------------------------------------------ */

    /** 局末还没扭的花牌：自动按明花结算，分不能漏（口径跟手动扭花一致：gain 是每家付多少） */
    void settleLeftFlowers() {
        for (GamePlayer player : game.players) {
            int flowerCount = player.getFlowers().size();
            if (flowerCount <= 0) {
                continue;
            }
            // 一张算明花、两张及以上一起算暗花；per 是「每家」付的分，不是单价
            int per = flowerCount >= 2 ? NiuRules.DARK_FLOWER_PER : NiuRules.FLOWER_PER;
            int gain = per;
            for (GamePlayer other : game.players) {
                if (other.getSeat() != player.getSeat()) {
                    int pay = ScoreBook.dealerDouble(gain, other.getSeat(), player.getSeat(), game.dealerSeat);
                    other.addScore(-pay);
                    other.setFlowerScore(other.getFlowerScore() - pay);
                    player.addScore(pay);
                    player.setFlowerScore(player.getFlowerScore() + pay);
                }
            }
            game.log(player.getName() + " 局末清花 " + flowerCount + " 张，"
                    + (per >= NiuRules.DARK_FLOWER_PER ? "暗花，" : "明花，")
                    + (player.getSeat() == game.dealerSeat
                        ? "庄家收，三家各付 " + gain * 2 + " 分"
                        : "每家 " + gain + " 分，庄家付 " + gain * 2 + " 分"));
            for (TileItem tileitem : new ArrayList<>(player.getFlowers())) {
                // 清花是「亮出来」，手牌里那张也一并拿掉；局已结束不再补牌
                player.getHand().remove(tileitem);
                player.getFlowersOut().add(tileitem);
            }
            player.getFlowers().clear();
        }
    }


    void settleHu(List<Integer> winners, int fromSeat, TileItem winTile, boolean qiangGang) {
        GameResult res = new GameResult();
        // 先按手里的牌判定胡牌（春夏两张花可以做将，清花会把手里的花拿走，所以必须判在前面）
        Map<Integer, WinInfo> winInfos = new LinkedHashMap<>();
        for (int winnerSeat : winners) {
            WinInfo info = game.checkWinWith(winnerSeat, winTile, fromSeat < 0, qiangGang);
            if (info.isWin()) {
                winInfos.put(winnerSeat, info);
            }
        }
        settleLeftFlowers();
        // deltas 记本局净变化：花牌分、杠分当场已结清算在里面，这里再叠上胡牌这一下的收支
        int[] deltas = new int[4];
        for (GamePlayer player : game.players) {
            deltas[player.getSeat()] += player.getScore();
        }
        StringBuilder sb = new StringBuilder();
        for (int winnerSeat : winners) {
            WinInfo info = winInfos.get(winnerSeat);
            if (info == null) {
                continue;
            }
            GamePlayer wp = game.players.get(winnerSeat);
            int score = info.getScore();
            int[] pays = ScoreBook.huPays(score, winnerSeat, fromSeat, game.dealerSeat);
            StringBuilder whoPays = new StringBuilder();
            int income = 0;
            for (GamePlayer player : game.players) {
                int pay = pays[player.getSeat()];
                if (pay <= 0) {
                    continue;
                }
                deltas[player.getSeat()] -= pay;
                income += pay;
                if (whoPays.length() > 0) {
                    whoPays.append("、");
                }
                whoPays.append(player.getSeat() == game.dealerSeat ? "庄家" : player.getName()).append(" ").append(pay);
            }
            deltas[winnerSeat] += income;
            String payText = fromSeat < 0
                    ? "自摸，各家付 " + whoPays + "，共进 " + income + " 分"
                    : (fromSeat == game.dealerSeat ? "庄家点炮" : game.players.get(fromSeat).getName() + " 点炮")
                    + "，付 " + income + " 分";
            GameResult.Winner win = new GameResult.Winner();
            win.setSeat(winnerSeat);
            win.setName(wp.getName());
            win.setTypes(new ArrayList<>(info.getTypes()));
            win.setBase(info.getBase());
            win.setMultiplier(info.getMultiplier());
            win.setScore(score);
            win.setSelfDraw(fromSeat < 0);
            win.setFromSeat(fromSeat);
            win.setFromName(fromSeat < 0 ? "自摸" : game.players.get(fromSeat).getName());
            win.setWinTile(winTile == null ? -1 : winTile.getCode());
            win.setPayText(payText);
            // 第 X 手：melds + discards + 1（最后胡这一下）。
            // 扭牌不算——扭花/扭四风都走 flowersOut，不进 melds / discards，自动被排除。
            // 吃/碰/杠 每条进 melds，每打出一张进 discards。
            int handTurn = wp.getMelds().size() + wp.getDiscards().size() + 1;
            win.setHandTurn(Math.max(1, handTurn));
            res.getWinners().add(win);
            // 接炮胡的那张牌不在手里，亮牌时补上
            if (fromSeat >= 0 && winTile != null) {
                game.winTiles.put(winnerSeat, winTile);
            }
            sb.append(wp.getName()).append("：").append(payText)
                    .append("，牌型：").append(joinTypes(info.getTypes()))
                    .append("，底分 ").append(info.getBase())
                    .append("，倍数 ×").append(info.getMultiplier()).append("；");
            game.log(wp.getName() + " 胡牌！" + joinTypes(info.getTypes()) + "，" + payText);
        }
        if (res.getWinners().isEmpty()) {
            settleDraw();
            return;
        }
        res.setDrawGame(false);
        res.setDeltas(deltas);
        // 本局的花杠净分（当场结清那部分）与胡牌这一下的进出分开记，
        // 结算面板给玩家看清楚：胡了多少、被花杠拖走多少
        int[] flushDeltas = new int[4];
        int[] huDeltas = new int[4];
        for (GamePlayer player : game.players) {
            int seat = player.getSeat();
            flushDeltas[seat] = player.getScore();
            huDeltas[seat] = deltas[seat] - flushDeltas[seat];
        }
        res.setFlushDeltas(flushDeltas);
        res.setHuDeltas(huDeltas);
        // 再把「花」和「杠」分开记一份：结算面板要能说清楚那笔花分是哪几张花牌来的
        int[] flowerDeltas = new int[4];
        int[] gangDeltas = new int[4];
        for (GamePlayer player : game.players) {
            flowerDeltas[player.getSeat()] = player.getFlowerScore();
            gangDeltas[player.getSeat()] = player.getGangScore();
        }
        res.setFlowerDeltas(flowerDeltas);
        res.setGangDeltas(gangDeltas);
        // 第 X 手：每家单独算， melds + discards + 1。扭牌走 flowersOut 不进这里，自动被排除。
        int[] handTurns = new int[4];
        for (GamePlayer player : game.players) {
            handTurns[player.getSeat()] = Math.max(1, player.getMelds().size() + player.getDiscards().size() + 1);
        }
        res.setHandTurns(handTurns);
        res.setSummary(sb.toString());
        finish(res);
    }

    void settleDraw() {
        settleDraw("荒庄：牌墙已摸完，本局无人胡牌"
                + (game.settings.isHuangZhuangDouble() ? "，下局胡牌翻倍" : "，庄家连庄"));
    }

    /**
     * 房间散场（最后一个真人走了）：这一局没打完就被收掉，也得把局内的花分 / 杠分 /
     * 当前进出结进账本。
     *
     * <p>BUG-046：以前散场直接 {@code abort()}，分停在上一手，等于这一局白打、
     * 「只落一次账」。这里沿用荒庄那一套算法，只把总结文案换掉，别让人以为牌墙摸完了。
     *
     * @param summary 记进结算结果的说明，例如「房间散场，本局按荒庄结算」
     */
    void settleForClose(String summary) {
        settleDraw(summary);
    }

    /**
     * 荒庄结算：没人胡牌时按听牌 / 花牌等规则算分并收尾。
     *
     * @param summary 这一局的结束说明，写进牌谱和结算页
     */
    private void settleDraw(String summary) {
        GameResult res = new GameResult();
        res.setDrawGame(true);
        settleLeftFlowers();
        int[] deltas = new int[4];
        for (GamePlayer player : game.players) {
            deltas[player.getSeat()] = player.getScore();
        }
        res.setDeltas(deltas);
        // 荒庄没有胡牌分，整局进出都是花杠那部分
        res.setFlushDeltas(deltas.clone());
        res.setHuDeltas(new int[4]);
        int[] flowerDeltas = new int[4];
        int[] gangDeltas = new int[4];
        for (GamePlayer player : game.players) {
            flowerDeltas[player.getSeat()] = player.getFlowerScore();
            gangDeltas[player.getSeat()] = player.getGangScore();
        }
        res.setFlowerDeltas(flowerDeltas);
        res.setGangDeltas(gangDeltas);
        int[] drawHandTurns = new int[4];
        for (GamePlayer player : game.players) {
            drawHandTurns[player.getSeat()] = Math.max(1, player.getMelds().size() + player.getDiscards().size() + 1);
        }
        res.setHandTurns(drawHandTurns);
        res.setSummary(summary);
        game.log(summary);
        finish(res);
    }

    void finish(GameResult res) {
        // 注意：phase=FINISHED 必须放在 result 赋值之后，不能反过来！
        // 否则中间 30 行代码（亮牌、调分、计 bankrupt）是一个窗口，
        // 房主如果在这中间被杀，加入者 restore 后会看到 phase=FINISHED 但 result=null，
        // 前端 renderResult 的 gate 命中 → 结算页 hide → 玩家卡死在"本局结束"。
        // 先清 pending 和 deadline（不管有没有 result 都应该清），但 phase 留到最后。
        game.pending = null;
        game.deadline = 0;
        game.turnToken++;
        // 一局结束后四家的牌都亮出来（接炮胡的那张也补到手里）
        game.revealHands.clear();
        for (GamePlayer player : game.players) {
            List<TileItem> hand = new ArrayList<>(player.getHand());
            TileItem extra = game.winTiles.get(player.getSeat());
            if (extra != null) {
                hand.add(extra);
            }
            // BUG-021：没扭出去的花牌不在 hand 里（在 getFlowers），花牌作将的那两张
            // 在结算页就整张消失。亮牌阶段把花牌一并列出来，谁家的花都看得见。
            hand.addAll(player.getFlowers());
            game.revealHands.put(player.getSeat(), hand);
        }
        int[] alreadyIn = res.getFlushDeltas();
        for (GamePlayer player : game.players) {
            int seat = player.getSeat();
            int delta = res.getDeltas()[seat];
            // 杠分 / 花分是「当场进账」的，addScore 已经把本局分和累计分一起动过了；
            // 这里如果直接 totalScore += delta，那部分就被算了两遍。
            // 先把局内已进账的那一截退掉，再按本局最终净变化加一次。
            int already = alreadyIn == null ? 0 : alreadyIn[seat];
            player.setScore(delta);
            player.setTotalScore(player.getTotalScore() - already + delta);
        }
        // 分数见底的玩家：需要借分（看广告）才能继续下一局
        for (GamePlayer player : game.players) {
            if (player.getTotalScore() <= 0) {
                res.getBankruptSeats().add(player.getSeat());
            }
        }
        // BUG-057：零和体检。四家净变化加起来必须是 0，不为 0 说明有一笔记重了或漏了
        // （掉线重进、动作重放、退款回滚写两遍）。分是整数，容差 0，不做「差几分算了」。
        // BUG-062：单人提示线按本局最大赢家现算——庄家自摸是单副分 ×6，
        // 扣听 ×2 与荒庄 ×2 还会叠乘，写死一个数永远追不上大牌。牌越大线越高，
        // 真正的重复落账照样越线。
        int handLimit = ScoreAudit.MAX_HAND_DELTA;
        for (GameResult.Winner winner : res.getWinners()) {
            handLimit = Math.max(handLimit, winner.getScore() * 6 + 200);
        }
        String audit = ScoreAudit.check(res.getDeltas(), handLimit);
        if (audit != null) {
            game.log(audit);
        }
        // 先 setResult，再 setPhase — 原子一致，snapshot 抓不到半成品
        game.result = res;
        game.phase = Phase.FINISHED;
    }

    /**
     * 把牌型名拼成「A + B」的串。
     *
     * <p>不用 String.join：那是 Android API 26 才有的方法，为了兼容 Android 7 自己拼。
     *
     * @param types 牌型名
     * @return 拼好的串
     */
    private static String joinTypes(Iterable<String> types) {
        StringBuilder sb = new StringBuilder();
        for (String type : types) {
            if (sb.length() > 0) {
                sb.append(" + ");
            }
            sb.append(type);
        }
        return sb.toString();
    }
}
