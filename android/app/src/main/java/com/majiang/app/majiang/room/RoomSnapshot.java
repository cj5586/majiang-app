package com.majiang.app.majiang.room;

import android.util.Log;

import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.TileItem;

import com.majiang.app.majiang.rule.Wall;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ScheduledExecutorService;

/**
 * 完整房间快照：房主每次状态变更后把当前 Room+Game+Wall 完整状态塞进这个 POJO，
 * 通过 WebSocket 广播给所有在局加入者。房主被杀时，新的 ownerToken 对应的加入者
 * App 收到 WS 断开事件，用自己缓存的 RoomSnapshot 反序列化出 Room+Game，
 * 启动自己的 LocalServer 接盘继续跑。
 *
 * <p>设计原则：
 * <ul>
 *   <li>所有字段都是 Gson 能直接序列化的类型（String/int/boolean/List/Map/枚举/TileItem/Meld/GameSettings/GameResult）
 *   <li>不包含任何运行时资源（Scheduler、Random、Flow、ThreadPool — 反序列化时新建）
 *   <li>TileItem 的 id 必须完整保留（0~137），不然前端 state 里牌对不上
 * </ul>
 *
 * @author PC
 */
public final class RoomSnapshot {
    private static final String TAG = "RoomSnapshot";

    // === Room 顶层字段 ===
    public String id;
    public String name;
    public String ownerToken;
    public String lastEvent;
    public String dealerReason;
    public Room.Status status;
    public GameSettings settings;
    public int handNo;
    public int handSeq;
    public int dealerSeat;
    public int tableNo;
    public int roundIndex;
    public int roundProgress;
    public int dealerDiceA;
    public int dealerDiceB;
    public boolean diceDecide;
    public boolean tableOver;
    public boolean huangZhuangPending;
    public boolean awaitRoll;
    public int rollStage;
    public int[] diceA = new int[4];
    public int[] diceB = new int[4];
    public boolean[] dealerRolled = new boolean[4];
    public boolean singlePlayer;

    /** 最近聊天（≤60 条）与已用到的 seq：接管后聊天抽屉不能变空、seq 不能回零（BUG-077） */
    public List<Map<String, Object>> chats = new ArrayList<>();
    public int chatSeq;

    /** 座位档案摘要：{头像引用, 称号, VIP}，接管后别人的头像/称号还在（BUG-073） */
    public Map<Integer, String[]> profiles = new LinkedHashMap<>();

    // === 4 个座位的玩家（完整数据，含手牌/弃牌/副露/花牌 — 加入者端接盘后自己当房主就需要这些）===
    public List<PlayerSnap> players = new ArrayList<>();

    // === Game 字段 ===
    public boolean gameActive;                 // 房间在 WAITING 时 Game=nil
    public Game.Phase phase;
    public int currentSeat;
    public int hunCode;
    public TileItem hunIndicator;
    public int hunSlot;
    public int hunDiceA;
    public int hunDiceB;
    public int hunRerolls;
    public boolean hunRolled;
    public boolean huangZhuangDoubleActive;
    public long aiDelayBoostMs;
    public int openSeat;
    public int openDiceA;
    public int openDiceB;
    public int dealDice2A;
    public int dealDice2B;
    public boolean openDice1Shown;
    public boolean openDice2Shown;
    public boolean dealDice1Logged;
    public boolean dealDice2Logged;
    public int dealTotalStacks;
    public int dealStep;
    public int dealSeat = -1;
    public int dealBatch;
    public TileItem dealerExtraTile;
    public TileItem lastDiscardTile;
    public int lastDiscardSeat = -1;
    public TileItem lastDrawTile;
    public boolean lastDrawFromGang;
    public int lastGangSeat = -1;
    public boolean noChiOnDiscard;
    public boolean anyDiscard;
    public int actionTimeoutSeconds;
    public long deadline;
    public int turnToken;
    public boolean firstTurnOfGame;
    public GameResult result;

    // === RESPONSE 阶段等待窗口（房主在谁出牌时被杀，新 owner 接盘后要知道在等谁）===
    public PendingSnap pending;

    // === Wall 完整快照（TileItem id 保留）===
    public WallSnap wall;

    // === 公共弃牌河 ===
    public List<TileItem> discardLine = new ArrayList<>();

    // === 日志 + revealHands + winTiles ===
    public List<String> logs = new ArrayList<>();
    public Map<Integer, List<TileItem>> revealHands = new LinkedHashMap<>();
    public Map<Integer, TileItem> winTiles = new LinkedHashMap<>();

    // =========================================================================
    // 嵌套 POJO
    // =========================================================================

    public static RoomSnapshot capture(Room room) {
        RoomSnapshot snapshot = new RoomSnapshot();
        snapshot.id = room.getId();
        snapshot.name = room.getName();
        snapshot.ownerToken = room.getOwnerToken();
        snapshot.lastEvent = room.getLastEvent();
        snapshot.dealerReason = room.getDealerReason();
        snapshot.status = room.getStatus();
        snapshot.settings = room.getSettings();   // GameSettings 是纯数据
        snapshot.handNo = room.getHandNo();
        snapshot.handSeq = room.getHandSeq();
        snapshot.dealerSeat = room.getDealerSeat();
        snapshot.tableNo = room.getTableNo();
        snapshot.roundIndex = room.getRoundIndex();
        snapshot.roundProgress = room.getRoundProgress();
        snapshot.dealerDiceA = room.getDealerDiceA();
        snapshot.dealerDiceB = room.getDealerDiceB();
        snapshot.diceDecide = room.isDiceDecide();
        snapshot.tableOver = room.isTableOver();
        snapshot.huangZhuangPending = room.isHuangZhuangPending();
        snapshot.awaitRoll = room.isAwaitRoll();
        snapshot.rollStage = room.getRollStage();
        snapshot.singlePlayer = room.isSinglePlayer();
        System.arraycopy(room.getDiceA(), 0, snapshot.diceA, 0, 4);
        System.arraycopy(room.getDiceB(), 0, snapshot.diceB, 0, 4);
        System.arraycopy(room.getDealerRolled(), 0, snapshot.dealerRolled, 0, 4);
        // BUG-077 / BUG-073：这两份都只在内存里，房主一被杀就没了
        snapshot.chats = new ArrayList<>(room.chatSnapshot());
        snapshot.chatSeq = room.getChatSeq();
        snapshot.profiles = new LinkedHashMap<>(room.getSeatProfiles());

        // 4 个座位
        for (GamePlayer player : room.getSeats()) {
            if (player == null) continue;
            PlayerSnap ps = new PlayerSnap();
            ps.seat = player.getSeat();
            ps.name = player.getName();
            ps.token = player.getToken();
            ps.ai = player.isAi();
            ps.ready = player.isReady();
            ps.disconnected = player.isDisconnected();
            ps.offlineSince = player.getOfflineSince();
            ps.lastSeen = player.getLastSeen();
            ps.hand = new ArrayList<>(player.getHand());
            ps.flowers = new ArrayList<>(player.getFlowers());
            ps.flowersOut = new ArrayList<>(player.getFlowersOut());
            ps.melds = new ArrayList<>();
            for (Meld meld : player.getMelds()) ps.melds.add(meld.copy());
            ps.discards = new ArrayList<>(player.getDiscards());
            ps.ting = player.isTing();
            ps.tingLocked = player.isTingLocked();
            ps.drawnOnce = player.isDrawnOnce();
            ps.firstDraw = player.isFirstDraw();
            ps.score = player.getScore();
            ps.totalScore = player.getTotalScore();
            ps.flowerScore = player.getFlowerScore();
            ps.gangScore = player.getGangScore();
            snapshot.players.add(ps);
        }

        // Game 状态
        Game game = room.getGame();
        if (game == null) {
            snapshot.gameActive = false;
            return snapshot;
        }
        snapshot.gameActive = true;
        snapshot.phase = game.getPhase();
        snapshot.currentSeat = game.getCurrentSeat();
        snapshot.hunCode = game.getHunCode();
        snapshot.hunIndicator = game.getHunIndicator();
        snapshot.hunSlot = game.getHunSlot();
        snapshot.hunDiceA = game.getHunDiceA();
        snapshot.hunDiceB = game.getHunDiceB();
        snapshot.hunRerolls = game.getHunRerolls();
        snapshot.hunRolled = game.isHunRolled();
        snapshot.huangZhuangDoubleActive = game.isHuangZhuangDoubleActive();
        snapshot.aiDelayBoostMs = game.getAiDelayBoostMs();
        snapshot.openSeat = game.getOpenSeat();
        snapshot.openDiceA = game.getOpenDiceA();
        snapshot.openDiceB = game.getOpenDiceB();
        snapshot.dealDice2A = game.getDealDice2A();
        snapshot.dealDice2B = game.getDealDice2B();
        snapshot.openDice1Shown = game.isOpenDice1Shown();
        snapshot.openDice2Shown = game.isOpenDice2Shown();
        snapshot.dealDice1Logged = game.isDealDice1Logged();
        snapshot.dealDice2Logged = game.isDealDice2Logged();
        snapshot.dealTotalStacks = game.getDealTotalStacks();
        snapshot.dealStep = game.getDealStep();
        snapshot.dealSeat = game.getDealSeat();
        snapshot.dealBatch = game.getDealBatch();
        snapshot.dealerExtraTile = game.getDealerExtraTile();
        snapshot.lastDiscardTile = game.getLastDiscardTile();
        snapshot.lastDiscardSeat = game.getLastDiscardSeat();
        snapshot.lastDrawTile = game.getLastDrawTile();
        snapshot.lastDrawFromGang = game.isLastDrawFromGang();
        snapshot.lastGangSeat = game.getLastGangSeat();
        snapshot.noChiOnDiscard = game.isNoChiOnDiscard();
        snapshot.anyDiscard = game.isAnyDiscard();
        snapshot.actionTimeoutSeconds = game.getActionTimeoutSeconds();
        snapshot.deadline = game.getDeadline();
        snapshot.turnToken = game.getTurnToken();
        snapshot.firstTurnOfGame = game.isFirstTurnOfGame();
        snapshot.result = game.getResult();

        // Pending — RESPONSE 阶段的等待窗口，房主被杀时必须一起带走
        if (game.pending != null) {
            PendingSnap ps = new PendingSnap();
            ps.discardSeat = game.pending.discardSeat;
            ps.tile = game.pending.tile;
            ps.options = new LinkedHashMap<>(game.pending.options);
            ps.responses = new LinkedHashMap<>(game.pending.responses);
            ps.chiChoices = new LinkedHashMap<>(game.pending.chiChoices);
            ps.qiangGang = game.pending.qiangGang;
            ps.gangSeat = game.pending.gangSeat;
            ps.code = game.pending.code;
            snapshot.pending = ps;
        }

        snapshot.discardLine = new ArrayList<>(game.discardLine);
        snapshot.logs = new ArrayList<>(game.getLogs());
        snapshot.revealHands = new LinkedHashMap<>(game.revealHands);
        snapshot.winTiles = new LinkedHashMap<>(game.winTiles);

        // Wall
        Wall wall = game.getWall();
        if (wall != null) {
            WallSnap ws = new WallSnap();
            ws.tiles = new ArrayList<>(wall.getTiles());
            ws.index = wall.getIndex();
            ws.frontTaken = wall.getFrontTaken();
            ws.tailTaken = wall.getTailTaken();
            ws.takenPos = new HashSet<>(wall.getTakenPos());
            ws.holeStacks = new ArrayList<>(wall.getHoleStacks());
            ws.flippedPos = wall.getFlippedPos();
            ws.flippedSlot = wall.getFlippedSlot();
            ws.diceA = wall.getDiceA();
            ws.diceB = wall.getDiceB();
            snapshot.wall = ws;
        }

        return snapshot;
    }

    /**
     * 反序列化：用这个快照造一个活的 Room（含 Game、Wall），启动后可以对外提供完整房间状态。
     *
     * @param scheduler 加入者端 LocalServer 自带的 Scheduler，拿来用
     * @param aiDelayMs 加入者端 AI 延迟（用默认值即可，单机也是这个）
     */
    public Room restore(ScheduledExecutorService scheduler, long aiDelayMs) {
        Room room = new Room(id, name, settings, singlePlayer, scheduler, aiDelayMs);
        room.setOwnerToken(ownerToken);
        room.setLastEvent(lastEvent);
        room.setDealerReason(dealerReason);
        room.setStatus(status);
        room.setHandNo(handNo);
        room.setHandSeq(handSeq);
        room.setDealerSeat(dealerSeat);
        room.setTableNo(tableNo);
        room.setRoundIndex(roundIndex);
        room.setRoundProgress(roundProgress);
        room.setDealerDiceA(dealerDiceA);
        room.setDealerDiceB(dealerDiceB);
        room.setDiceDecide(diceDecide);
        room.setTableOver(tableOver);
        room.setHuangZhuangPending(huangZhuangPending);
        room.setAwaitRoll(awaitRoll);
        room.setRollStage(rollStage);
        // diceA/diceB/dealerRolled 是 final 数组，Lombok 不生成 setter，直接改数组元素
        System.arraycopy(diceA, 0, room.getDiceA(), 0, 4);
        System.arraycopy(diceB, 0, room.getDiceB(), 0, 4);
        System.arraycopy(dealerRolled, 0, room.getDealerRolled(), 0, 4);

        // 4 个座位（seats 是 final 数组但元素可以直接赋值）
        for (PlayerSnap ps : players) {
            GamePlayer arguments = new GamePlayer(ps.seat, ps.name, ps.token, ps.ai);
            arguments.setReady(ps.ready);
            arguments.setDisconnected(ps.disconnected);
            arguments.setOfflineSince(ps.offlineSince);
            arguments.setLastSeen(ps.lastSeen);
            arguments.getHand().addAll(ps.hand);
            arguments.getFlowers().addAll(ps.flowers);
            arguments.getFlowersOut().addAll(ps.flowersOut);
            arguments.getMelds().addAll(ps.melds);
            arguments.getDiscards().addAll(ps.discards);
            arguments.setTing(ps.ting);
            arguments.setTingLocked(ps.tingLocked);
            arguments.setDrawnOnce(ps.drawnOnce);
            arguments.setFirstDraw(ps.firstDraw);
            arguments.setScore(ps.score);
            arguments.setTotalScore(ps.totalScore);
            arguments.setFlowerScore(ps.flowerScore);
            arguments.setGangScore(ps.gangScore);
            room.getSeats()[ps.seat] = arguments;
        }

        // Game 状态
        if (gameActive && wall != null) {
            restoreGame(room);
        }
        // 聊天与座位档案：放在最后，房间对象已经完整
        room.restoreChats(chats, chatSeq);
        if (profiles != null) {
            for (Map.Entry<Integer, String[]> entry : profiles.entrySet()) {
                String[] arguments = entry.getValue();
                if (arguments == null || arguments.length < 3) {
                    continue;
                }
                int vip = 0;
                try {
                    vip = Integer.parseInt(arguments[2]);
                } catch (NumberFormatException ignore) {
                    // VIP 只影响显示，解析不了按 0
                }
                room.setSeatProfile(entry.getKey(), arguments[0], arguments[1], vip);
            }
        }
        return room;
    }

    /**
     * 用快照里的数据把牌局恢复出来（进程被杀后重进房间用）。
     *
     * @param room 要恢复的房间
     */
    private void restoreGame(Room room) {
        // GamePlayer 列表用 Room 里已经入座的那几个（seatPlayer 已经填进 room.seats 了）
        List<GamePlayer> playerList = new ArrayList<>();
        for (int seatIndex = 0; seatIndex < 4; seatIndex++) {
            GamePlayer player = room.getSeats()[seatIndex];
            if (player != null) playerList.add(player);
        }
        // 造一个带 Wall 的 Game — 先用正常构造，再手动塞 Wall 和各字段
        Game game = new Game(settings, playerList, new Random(), room.getScheduler(), aiDelayBoostMs, room);
        game.getWall().restoreFrom(wall);
        // 恢复 Wall 后要同步一下 settings.hunCode（Game.start 里会设，这里跳过了 start 得手动设）
        settings.setHunCode(hunCode);
        game.setPhase(phase);
        game.setCurrentSeat(currentSeat);
        game.setHunCode(hunCode);
        game.setHunIndicator(hunIndicator);
        game.setHunSlot(hunSlot);
        game.setHunDiceA(hunDiceA);
        game.setHunDiceB(hunDiceB);
        game.setHunRerolls(hunRerolls);
        game.setHunRolled(hunRolled);
        game.setHuangZhuangDoubleActive(huangZhuangDoubleActive);
        game.setAiDelayBoostMs(aiDelayBoostMs);
        game.setOpenSeat(openSeat);
        game.setOpenDiceA(openDiceA);
        game.setOpenDiceB(openDiceB);
        game.setDealDice2A(dealDice2A);
        game.setDealDice2B(dealDice2B);
        game.setOpenDice1Shown(openDice1Shown);
        game.setOpenDice2Shown(openDice2Shown);
        game.setDealDice1Logged(dealDice1Logged);
        game.setDealDice2Logged(dealDice2Logged);
        game.setDealTotalStacks(dealTotalStacks);
        game.setDealStep(dealStep);
        game.setDealSeat(dealSeat);
        game.setDealBatch(dealBatch);
        game.setDealerExtraTile(dealerExtraTile);
        game.setLastDiscardTile(lastDiscardTile);
        game.setLastDiscardSeat(lastDiscardSeat);
        game.setLastDrawTile(lastDrawTile);
        game.setLastDrawFromGang(lastDrawFromGang);
        game.setLastGangSeat(lastGangSeat);
        game.setNoChiOnDiscard(noChiOnDiscard);
        game.setAnyDiscard(anyDiscard);
        game.setActionTimeoutSeconds(actionTimeoutSeconds);
        // P2 边界补丁：房主被杀那一刻的 deadline 已经过期，新 owner 接手后
        // 等待阶段要从头计时，否则进入 RESPONSE/PLAY 时会立刻触发超时
        game.setDeadline(0);
        game.setTurnToken(turnToken);
        game.setFirstTurnOfGame(firstTurnOfGame);
        game.setResult(result);
        game.discardLine.clear();
        game.discardLine.addAll(discardLine);
        game.getLogs().clear();
        game.getLogs().addAll(logs);
        game.revealHands.clear();
        game.revealHands.putAll(revealHands);
        game.winTiles.clear();
        game.winTiles.putAll(winTiles);

        // Pending 恢复 — 房主在 RESPONSE 阶段被杀的话，pending 里记着谁出牌、等谁响应
        if (pending != null) {
            Game.Pending np = new Game.Pending();
            np.discardSeat = pending.discardSeat;
            np.tile = pending.tile;
            np.options = new LinkedHashMap<>(pending.options);
            np.responses = new LinkedHashMap<>(pending.responses);
            np.chiChoices = new LinkedHashMap<>(pending.chiChoices);
            np.qiangGang = pending.qiangGang;
            np.gangSeat = pending.gangSeat;
            np.code = pending.code;
            game.pending = np;
        }

        // 安全网：历史快照可能留下 phase=FINISHED 但 result=null 的半成品
        // （老版 SettleFlow.finish 里 phase 先设 FINISHED，result 最后才设，
        //  中间 30 行代码窗口房主被杀 → 加入者 restore 后卡死在"本局结束"）
        // 这种情况把 phase 回退到 RESPONSE，让加入者能继续正常交互。
        if (game.getPhase() == Game.Phase.FINISHED
                && game.getResult() == null) {
            Log.w(TAG, "restore 发现 phase=FINISHED 但 result=null（历史脏快照），"
                    + "回退到 RESPONSE 避免卡死");
            game.setPhase(Game.Phase.RESPONSE);
        }

        room.setGame(game);
    }

    // =========================================================================
    // Room → RoomSnapshot
    // =========================================================================

    public static class PlayerSnap {
        public int seat;
        public String name;
        public String token;
        public boolean ai;
        public boolean ready;
        public boolean disconnected;
        public long offlineSince;
        public long lastSeen;
        // 完整手牌/花/副露/弃牌（含 TileItem id）
        public List<TileItem> hand = new ArrayList<>();
        public List<TileItem> flowers = new ArrayList<>();
        public List<TileItem> flowersOut = new ArrayList<>();
        public List<Meld> melds = new ArrayList<>();
        public List<TileItem> discards = new ArrayList<>();
        public boolean ting;
        public boolean tingLocked;
        public boolean drawnOnce;
        public boolean firstDraw = true;
        public int score;
        public int totalScore;
        public int flowerScore;
        public int gangScore;
    }

    // =========================================================================
    // RoomSnapshot → Room
    // =========================================================================

    public static class WallSnap {
        public List<TileItem> tiles = new ArrayList<>();     // 全部 138 张原始顺序
        public int index;                                     // 当前摸牌头指针
        public int frontTaken;
        public int tailTaken;
        public Set<Integer> takenPos = new HashSet<>();
        public List<Integer> holeStacks = new ArrayList<>();
        public int flippedPos = -1;
        public int flippedSlot = -1;
        public int diceA;
        public int diceB;
    }

    public static class PendingSnap {
        public int discardSeat;
        public TileItem tile;
        public Map<Integer, Set<Action.Type>> options = new LinkedHashMap<>();
        public Map<Integer, Action.Type> responses = new LinkedHashMap<>();
        public Map<Integer, Integer> chiChoices = new LinkedHashMap<>();
        public boolean qiangGang;
        public int gangSeat = -1;
        public int code;
    }
}
