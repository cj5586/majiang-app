package com.majiang.app.majiang.room;


import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.Tile;
import com.majiang.app.majiang.rule.TileItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 把房间 / 对局状态转换成前端可用的 JSON 结构（隐藏其他玩家的手牌）。
 * @author PC
 */
public final class GameView {

    private static final String[] WINDS = {"东", "南", "西", "北"};

    /**
     * 牌墙还剩几墩（一叠两张）。
     * <p>
     * 牌墙 138 张 = 69 叠（庄家门前 18 叠，其余三家各 17 叠），
     * 抓牌从开门那家的墙开始按顺序一叠一叠没，前端不需要再自己平均分。
     */
    private static int wallStacks(Game game) {
        int remain = game.getWall() == null ? 0 : game.getWall().remaining();
        return Math.max(0, Math.min(Game.WALL_TOTAL_STACKS, (remain + 1) / 2));
    }

    /** 工具类，禁止实例化。 */
    private GameView() {
    }

    public static Map<String, Object> build(Room room, GamePlayer me) {
        Map<String, Object> view = new LinkedHashMap<>();
        Game game = room.getGame();
        view.put("roomId", room.getId());
        view.put("roomName", room.getName());
        view.put("singlePlayer", room.isSinglePlayer());
        // BUG-110：status 与 phase 重复，前端只读 phase，删掉不再下发
        view.put("handNo", room.getHandNo());
        // 本房间累计第几局：换桌不清零，战绩里的「第几手」直接用这个
        view.put("roomHandNo", room.getHandSeq());
        view.put("dealerSeat", room.getDealerSeat());
        Map<String, Object> dealerDice = new LinkedHashMap<>();
        dealerDice.put("a", room.getDealerDiceA());
        dealerDice.put("b", room.getDealerDiceB());
        dealerDice.put("total", room.getDealerDiceA() + room.getDealerDiceB());
        view.put("dealerDice", dealerDice);
        List<Map<String, Object>> rolls = new ArrayList<>();
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = room.getSeats()[seatIndex];
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("seat", seatIndex);
            map.put("name", player == null ? "空位" : player.getName());
            map.put("a", room.getDiceA()[seatIndex]);
            map.put("b", room.getDiceB()[seatIndex]);
            map.put("total", room.diceTotal(seatIndex));
            rolls.add(map);
        }
        view.put("diceRolls", rolls);
        view.put("dealerReason", room.getDealerReason());
        // 只有摇骰定庄的局才需要弹骰子；庄家连庄 / 下家坐庄直接开局
        view.put("diceDecide", room.isDiceDecide());
        // 开局等真人投骰：前端先只出「请投骰子」+ 按钮，玩家点了才滚骰子；
        // 电脑摇骰的局这里是 false，前端直接把动画放完
        view.put("awaitRoll", room.isAwaitRoll());
        // 定庄骰过场还没播完：庄家早算好了，但界面上必须显示「待定」，
        // 别让玩家还没投完自己那颗骰子就看见谁坐庄
        view.put("dealerPending", !room.isDealerRevealed());
        // 摇骰这一步要点几次、每次谁摇：
        // DEALER = 定庄（四家各摇一颗，只开桌那局）；OPEN = 开门第一把（庄家摇）；OPEN2 = 开门第二把（数到的那家摇）
        int stage = room.getRollStage();
        int rollSeat = stage == 3 && game != null && game.getOpenSeat() >= 0
                ? game.getOpenSeat() : room.getDealerSeat();
        view.put("rollSeat", rollSeat);
        view.put("rollKind", stage == 1 ? "DEALER" : stage == 3 ? "OPEN2" : "OPEN");
        // 定庄是四家各摇各的：前端要知道「我摇过没有」「还有哪几家没摇」，
        // 这样每个真人点一次自己的骰子，不是一个人点完全场就定了
        view.put("myRolled", stage == 1 && room.hasDealerRolled(me.getSeat()));
        List<Integer> rolledSeats = new ArrayList<>();
        if (stage == 1) {
            for (int seatIndex2 = 0; seatIndex2 < 4; seatIndex2++) {
                if (room.hasDealerRolled(seatIndex2)) {
                    rolledSeats.add(seatIndex2);
                }
            }
        }
        view.put("rolledSeats", rolledSeats);
        // 投骰子等多久会自动替你摇：0 表示不催你（桌上只剩一个真人，只在 3 分钟后兜底）
        // 单机但人在看牌也显示读秒（2026-12-07 B）：切后台才给 0，前端就别催
        view.put("rollWaitSeconds", (room.singleHumanNow() && !room.clientWatching()) ? 0 : Room.ROLL_WAIT_MS / 1000);
        view.put("tableNo", room.getTableNo());
        // 局名：东一局 / 南一局 / 西一局 / 北一局 / 东二局 …（连庄不变）
        view.put("handName", room.handName());
        view.put("roundIndex", room.getRoundIndex());
        view.put("roundWind", room.roundWind());
        view.put("roundsPerTable", Room.ROUNDS_PER_TABLE);
        view.put("tableOver", room.isTableOver() && room.getStatus() != Room.Status.PLAYING);
        view.put("initialScore", room.getSettings().getInitialScore());
        view.put("loanScore", room.getSettings().getLoanScore());
        view.put("isOwner", room.isOwner(me.getToken()));
        view.put("mySeat", me.getSeat());
        // BUG-110：myToken 与 S.token 重复，把座位凭据再下发一遍没有意义，删掉
        view.put("lastEvent", room.getLastEvent());
        view.put("playerCount", room.playerCount());
        // 等待房间的「准备」：四家都点了自动开局（电脑算自动准备）
        view.put("allReady", room.allReady());
        // 牌局没打完退出扣多少分：前端照这个数写提示，别两边各写一份
        view.put("quitPenalty", Room.QUIT_PENALTY);
        view.put("settings", settingsView(room));

        List<Map<String, Object>> players = new ArrayList<>();
        for (int seatIndex3 = 0; seatIndex3 < 4; seatIndex3++) {
            Map<String, Object> pv = new LinkedHashMap<>();
            GamePlayer player = room.getSeats()[seatIndex3];
            pv.put("seat", seatIndex3);
            pv.put("wind", WINDS[(seatIndex3 - room.getDealerSeat() + 4) % 4]);
            if (player == null) {
                pv.put("empty", true);
                pv.put("name", "空位");
                players.add(pv);
                continue;
            }
            pv.put("empty", false);
            pv.put("name", player.getName());
            // BUG-073：头像 / 称号 / VIP 以前后端一个都不下发，前端只能编（称号「牌友」、
            // VIP 随机、头像只有自己是真的）。这里按座位把入座时上报的档案摘要带下去：
            // 头像是引用（a1~a12 或 blob:xxx），不把 data URL 塞进每帧状态里。
            String[] profile = room.seatProfile(seatIndex3);
            if (profile[0] != null) {
                pv.put("avatar", profile[0]);
            }
            if (profile[1] != null && !profile[1].isEmpty()) {
                pv.put("title", profile[1]);
            }
            try {
                pv.put("vip", Integer.parseInt(profile[2]));
            } catch (NumberFormatException ignore) {
                pv.put("vip", 0);
            }
            // BUG-001：token 是写操作的凭据，只发给本人。
            // 四家全量下发等于把别人座位的「方向盘」也递了出去。
            if (player.getSeat() == me.getSeat()) {
                pv.put("token", player.getToken());
            }
            pv.put("ai", player.isAi());
            // BUG-070：这一座是电脑托管（人还在，只是没在打），前端据此显「托管中，点一下继续」
            pv.put("managed", player.isManaged());
            pv.put("disconnected", player.isDisconnected());
            pv.put("isMe", player.getSeat() == me.getSeat());
            // 电脑入座即算准备好，真人要点「准备」
            pv.put("ready", player.isAi() || player.isReady());
            pv.put("score", player.getScore());
            pv.put("totalScore", player.getTotalScore());
            if (game != null) {
                pv.put("handCount", player.getHand().size());
                pv.put("flowers", tileList(player.getFlowers()));
                pv.put("flowersOut", tileList(player.getFlowersOut()));
                pv.put("melds", meldList(player.getMelds()));
                pv.put("discards", tileList(player.getDiscards()));
                pv.put("ting", player.isTing());
                // 一局结束（胡牌 / 荒庄）后四家亮牌，前端把牌背换成真实牌面
                List<TileItem> reveal = game.revealHandOf(seatIndex3);
                if (reveal != null) {
                    pv.put("hand", tileList(reveal));
                }
            }
            players.add(pv);
        }
        view.put("players", players);

        if (game == null) {
            view.put("phase", "WAITING");
            view.put("logs", new ArrayList<>());
            return view;
        }

        view.put("phase", game.getPhase().name());
        view.put("currentSeat", game.getCurrentSeat());
        view.put("wallCount", game.getWall() == null ? 0 : game.getWall().remaining());
        // 牌墙画法：138 张 = 69 叠，庄家门前 18 叠、其余三家各 17 叠；
        // 抓牌从「开门」那一家（庄家掷骰数到的那家）的墙开始，按出牌顺序一段一段往前推。
        // hunSlot 是翻开的那张混牌所在的墩位（按抓牌顺序数），前端把牌摆到那一墩上
        view.put("wallStacks", wallStacks(game));
        view.put("wallStacksPerSide", Game.WALL_STACKS_PER_SIDE);
        view.put("wallStacksDealerSide", Game.WALL_STACKS_DEALER_SIDE);
        view.put("wallTotalStacks", Game.WALL_TOTAL_STACKS);
        view.put("wallStartSeat", game.getOpenSeat() >= 0 ? game.getOpenSeat() : game.getDealerSeat());
        // 摇骰开门：从开门家门前数过去的 N 叠是留墩，牌头从第 N+1 叠开始。
        // 前端把槽位换算成「从牌头起的第几叠」再显隐，留墩那段自然就落在牌尾
        view.put("wallSkipStacks", game.getDealTotalStacks());
        // 摇骰开门是**两把骰子、两个人摇**：庄家先摇一把，数到的那家再摇一把。
        // 一把一把地发：第一把没摇出来，前端连 a2 都拿不到，自然也播不出来
        Map<String, Object> dealDice = null;
        if (game.isOpenDice1Shown()) {
            dealDice = new LinkedHashMap<>();
            dealDice.put("a", game.getOpenDiceA());
            dealDice.put("b", game.getOpenDiceB());
            dealDice.put("total", game.getOpenDiceA() + game.getOpenDiceB());
            dealDice.put("seat2", game.getOpenSeat());
        }
        Map<String, Object> dealDice2 = null;
        if (game.isOpenDice2Shown()) {
            dealDice2 = new LinkedHashMap<>();
            dealDice2.put("a2", game.getDealDice2A());
            dealDice2.put("b2", game.getDealDice2B());
            dealDice2.put("total2", game.getDealDice2A() + game.getDealDice2B());
            dealDice2.put("sum", game.getDealTotalStacks());
        }
        view.put("dealDice", dealDice);
        view.put("dealDice2", dealDice2);
        view.put("dealStep", game.getDealStep());
        view.put("dealSeat", game.getDealSeat());
        view.put("dealBatch", game.getDealBatch());
        view.put("dealBatches", game.getDealPlan().size());
        // 牌墙正面摸走几张 / 牌尾取走几张：前端按「张」一墩一墩显隐，
        // 普通摸牌只动正面，杠补牌、四风扭补牌只动牌尾
        view.put("wallFrontTaken", game.getWall() == null ? 0 : game.getWall().getFrontTaken());
        view.put("wallTailTaken", game.getWall() == null ? 0 : game.getWall().getTailTaken());
        // 庄家跳牌隔开的那几叠（0 基叠序号）：那一叠少了上面一张，前端画成半叠
        view.put("wallHoleStacks", game.getWall() == null
                ? Collections.emptyList() : game.getWall().getHoleStacks());
        view.put("hunSlot", game.getHunSlot());
        view.put("hunCode", game.getHunCode());
        view.put("hunName", game.getHunCode() < 0 ? null : Tile.name(game.getHunCode()));
        view.put("hunEnabled", game.getSettings().isHunEnabled());
        view.put("hunIndicator", game.getHunIndicator() == null ? null : game.getHunIndicator().name());
        view.put("hunIndicatorCode", game.getHunIndicator() == null ? -1 : game.getHunIndicator().getCode());
        Map<String, Object> hunDice = new LinkedHashMap<>();
        hunDice.put("a", game.getHunDiceA());
        hunDice.put("b", game.getHunDiceB());
        hunDice.put("total", game.getHunDiceA() + game.getHunDiceB());
        // 翻到花牌不能定混，会重摇；前端据此说明「这次摇了几遍」
        hunDice.put("rerolls", game.getHunRerolls());
        view.put("hunDice", hunDice);
        int drawnId = -1;
        if (game.getLastDrawTile() != null && me.findById(game.getLastDrawTile().getId()) != null) {
            drawnId = game.getLastDrawTile().getId();
        }
        view.put("drawnTileId", drawnId);
        view.put("remainingSeconds", game.remainingSeconds());
        // BUG-110：turnSeconds 与 remainingSeconds 重复（设置页读的是 settings.turnSeconds），删掉
        view.put("waitingSeats", game.waitingSeats());
        view.put("myHand", tileList(me.getHand()));
        // BUG-110：myFlowers / myFlowersOut / myMelds 和 players[mySeat] 里的 flowers /
        // flowersOut / melds 完全重复，前端一直读 players 那一份（2.0.164 的花牌修复也走那儿），
        // 这三项删掉不再下发。

        Set<Action.Type> options = game.currentOptions(me.getSeat());
        List<String> optNames = new ArrayList<>();
        for (Action.Type type : options) {
            optNames.add(type.name());
        }
        view.put("options", optNames);
        view.put("anGangCodes", game.anGangCodes(me.getSeat()));
        view.put("buGangCodes", game.buGangCodes(me.getSeat()));
        view.put("niuMoreCodes", game.niuMoreCodes(me.getSeat()));
        // 哪几张牌打出去能扣听：前端按「当前选中的那张」亮按钮，选错牌就不给扣
        view.put("tingDiscardIds", game.tingDiscardIds(me.getSeat()));
        // 每张能听的牌具体听什么：前端做「打这张听 X、Y」的提示
        view.put("tingHints", game.tingHints(me.getSeat()));
        // 牌型已经配齐、却被「平度 8 张」「258 做将」卡住时的一句大白话，前端写在自己信息条上
        view.put("winHint", game.winBlockHint(me.getSeat()));
        List<Map<String, Object>> chi = new ArrayList<>();
        if (options.contains(Action.Type.CHI)) {
            for (int[] combo : game.chiOptions(me.getSeat())) {
                Map<String, Object> otherMap = new LinkedHashMap<>();
                List<Integer> codes = new ArrayList<>();
                List<String> names = new ArrayList<>();
                codes.add(combo[0]);
                codes.add(combo[1]);
                names.add(Tile.name(combo[0]));
                names.add(Tile.name(combo[1]));
                otherMap.put("codes", codes);
                otherMap.put("names", names);
                chi.add(otherMap);
            }
        }
        view.put("chiOptions", chi);
        // 公共牌河：不分座位，只按打出的先后给牌面，前端排成一条线
        view.put("discardLine", tileList(game.discardLine));
        if (game.getLastDiscardTile() != null) {
            Map<String, Object> ld = new LinkedHashMap<>();
            ld.put("seat", game.getLastDiscardSeat());
            ld.put("code", game.getLastDiscardTile().getCode());
            ld.put("name", game.getLastDiscardTile().name());
            view.put("lastDiscard", ld);
        } else {
            view.put("lastDiscard", null);
        }
        List<String> logs = new ArrayList<>(game.getLogs());
        if (logs.size() > 60) {
            logs = new ArrayList<>(logs.subList(logs.size() - 60, logs.size()));
        }
        view.put("logs", logs);
        // 牌谱回放：只在结算之后给。轮询期间每一帧都带一份整局快照太重，
        // 而回放本来就是打完才看的
        if (game.getPhase() == Game.Phase.FINISHED) {
            view.put("replay", replayView(game.getReplay()));
        }
        view.put("result", resultView(game.getResult()));
        return view;
    }

    /**
     * 牌谱快照转成前端能直接吃的结构：{t: 日志, k: 动作类型, h: 四家手牌编码, m: 四家副露编码}
     */
    private static List<Map<String, Object>> replayView(List<Game.ReplayStep> steps) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Game.ReplayStep step : steps) {
            Map<String, Object> currentMap = new LinkedHashMap<>();
            currentMap.put("t", step.text);
            // BUG-064：前端按 k 定位回放起点，文案只做显示
            currentMap.put("k", step.kind);
            currentMap.put("h", step.hands);
            currentMap.put("m", step.melds);
            list.add(currentMap);
        }
        return list;
    }

    /**
     * 把房间的规则设置整理成前端直接能用的字段。
     *
     * @param room 房间
     * @return 规则设置视图
     */
    private static Map<String, Object> settingsView(Room room) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("require258", room.getSettings().isRequire258());
        map.put("selfDrawOnly", room.getSettings().isSelfDrawOnly());
        map.put("pingDu8", room.getSettings().isPingDu8());
        map.put("kouTing", room.getSettings().isKouTing());
        map.put("huangZhuangDouble", room.getSettings().isHuangZhuangDouble());
        map.put("hunEnabled", room.getSettings().isHunEnabled());
        map.put("turnSeconds", room.getSettings().getTurnSeconds());
        map.put("allowChi", room.getSettings().isAllowChi());
        map.put("aiLevel", room.getSettings().getAiLevel());
        // 精简发牌：前端设置页要能读回服务端实际生效的值，排查「开关没起作用」时就看这一项
        map.put("fastDeal", room.getSettings().isFastDeal());
        return map;
    }

    public static Map<String, Object> resultView(GameResult result) {
        if (result == null) {
            return null;
        }
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("drawGame", result.isDrawGame());
        map.put("summary", result.getSummary());
        List<Map<String, Object>> winners = new ArrayList<>();
        for (GameResult.Winner winner : result.getWinners()) {
            Map<String, Object> wv = new LinkedHashMap<>();
            wv.put("seat", winner.getSeat());
            wv.put("name", winner.getName());
            wv.put("types", winner.getTypes());
            wv.put("base", winner.getBase());
            wv.put("multiplier", winner.getMultiplier());
            wv.put("score", winner.getScore());
            wv.put("selfDraw", winner.isSelfDraw());
            wv.put("fromSeat", winner.getFromSeat());
            wv.put("fromName", winner.getFromName());
            // 胡的那张牌：结算提示念「胡的谁的什么牌」要用，花牌胡不了，所以 0~33 就够
            wv.put("winTile", winner.getWinTile());
            // 这一笔胡牌到底谁付多少（自摸 ×2、牵扯庄家再 ×2 都算在里面）：
            // 前端照着念，别自己拿 score ×3 拼，那样跟账目对不上
            wv.put("payText", winner.getPayText());
            // 第 X 手：前端战绩和结算面板要显示「第 X 手胡的」
            wv.put("handTurn", winner.getHandTurn());
            winners.add(wv);
        }
        map.put("winners", winners);
        List<Integer> deltas = new ArrayList<>();
        for (int delta : result.getDeltas()) {
            deltas.add(delta);
        }
        map.put("deltas", deltas);
        // 本局拆账：花杠当场结清的那部分 / 胡牌这一下的进出
        List<Integer> flush = new ArrayList<>();
        List<Integer> hu = new ArrayList<>();
        for (int seatIndex4 = 0; seatIndex4 < 4; seatIndex4++) {
            flush.add(result.getFlushDeltas()[seatIndex4]);
            hu.add(result.getHuDeltas()[seatIndex4]);
        }
        map.put("flushDeltas", flush);
        map.put("huDeltas", hu);
        // 花分 / 杠分再拆一层：结算面板要把「那几张花牌值多少分」交代清楚
        List<Integer> flowerD = new ArrayList<>();
        List<Integer> gangD = new ArrayList<>();
        for (int seatIndex5 = 0; seatIndex5 < 4; seatIndex5++) {
            flowerD.add(result.getFlowerDeltas()[seatIndex5]);
            gangD.add(result.getGangDeltas()[seatIndex5]);
        }
        map.put("flowerDeltas", flowerD);
        map.put("gangDeltas", gangD);
        // 第 X 手：4 家各一个，结算面板和战绩里要显示
        List<Integer> hts = new ArrayList<>();
        for (int seatIndex6 = 0; seatIndex6 < 4; seatIndex6++) hts.add(result.getHandTurns()[seatIndex6]);
        map.put("handTurns", hts);
        List<Integer> broke = new ArrayList<>(result.getBankruptSeats());
        map.put("bankruptSeats", broke);
        return map;
    }

    public static List<Map<String, Object>> tileList(List<TileItem> tiles) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (TileItem tileitem : tiles) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("id", tileitem.getId());
            map.put("code", tileitem.getCode());
            map.put("name", tileitem.name());
            list.add(map);
        }
        return list;
    }

    public static List<Map<String, Object>> meldList(List<Meld> melds) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Meld meld : melds) {
            Map<String, Object> mv = new LinkedHashMap<>();
            mv.put("type", meld.getType().name());
            mv.put("fromSeat", meld.getFromSeat());
            mv.put("tiles", tileList(meld.getTiles()));
            list.add(mv);
        }
        return list;
    }
}
