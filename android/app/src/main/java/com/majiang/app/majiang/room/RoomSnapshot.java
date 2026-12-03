package com.majiang.app.majiang.room;

import android.util.Log;

import com.majiang.app.majiang.engine.Game;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.engine.GameResult;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.rule.Meld;
import com.majiang.app.majiang.rule.TileItem;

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
    public List<java.util.Map<String, Object>> chats = new ArrayList<>();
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
        RoomSnapshot s = new RoomSnapshot();
        s.id = room.getId();
        s.name = room.getName();
        s.ownerToken = room.getOwnerToken();
        s.lastEvent = room.getLastEvent();
        s.dealerReason = room.getDealerReason();
        s.status = room.getStatus();
        s.settings = room.getSettings();   // GameSettings 是纯数据
        s.handNo = room.getHandNo();
        s.handSeq = room.getHandSeq();
        s.dealerSeat = room.getDealerSeat();
        s.tableNo = room.getTableNo();
        s.roundIndex = room.getRoundIndex();
        s.roundProgress = room.getRoundProgress();
        s.dealerDiceA = room.getDealerDiceA();
        s.dealerDiceB = room.getDealerDiceB();
        s.diceDecide = room.isDiceDecide();
        s.tableOver = room.isTableOver();
        s.huangZhuangPending = room.isHuangZhuangPending();
        s.awaitRoll = room.isAwaitRoll();
        s.rollStage = room.getRollStage();
        s.singlePlayer = room.isSinglePlayer();
        System.arraycopy(room.getDiceA(), 0, s.diceA, 0, 4);
        System.arraycopy(room.getDiceB(), 0, s.diceB, 0, 4);
        System.arraycopy(room.getDealerRolled(), 0, s.dealerRolled, 0, 4);
        // BUG-077 / BUG-073：这两份都只在内存里，房主一被杀就没了
        s.chats = new ArrayList<>(room.chatSnapshot());
        s.chatSeq = room.getChatSeq();
        s.profiles = new LinkedHashMap<>(room.getSeatProfiles());

        // 4 个座位
        for (GamePlayer p : room.getSeats()) {
            if (p == null) continue;
            PlayerSnap ps = new PlayerSnap();
            ps.seat = p.getSeat();
            ps.name = p.getName();
            ps.token = p.getToken();
            ps.ai = p.isAi();
            ps.ready = p.isReady();
            ps.disconnected = p.isDisconnected();
            ps.offlineSince = p.getOfflineSince();
            ps.lastSeen = p.getLastSeen();
            ps.hand = new ArrayList<>(p.getHand());
            ps.flowers = new ArrayList<>(p.getFlowers());
            ps.flowersOut = new ArrayList<>(p.getFlowersOut());
            ps.melds = new ArrayList<>();
            for (Meld m : p.getMelds()) ps.melds.add(m.copy());
            ps.discards = new ArrayList<>(p.getDiscards());
            ps.ting = p.isTing();
            ps.tingLocked = p.isTingLocked();
            ps.drawnOnce = p.isDrawnOnce();
            ps.firstDraw = p.isFirstDraw();
            ps.score = p.getScore();
            ps.totalScore = p.getTotalScore();
            ps.flowerScore = p.getFlowerScore();
            ps.gangScore = p.getGangScore();
            s.players.add(ps);
        }

        // Game 状态
        Game g = room.getGame();
        if (g == null) {
            s.gameActive = false;
            return s;
        }
        s.gameActive = true;
        s.phase = g.getPhase();
        s.currentSeat = g.getCurrentSeat();
        s.hunCode = g.getHunCode();
        s.hunIndicator = g.getHunIndicator();
        s.hunSlot = g.getHunSlot();
        s.hunDiceA = g.getHunDiceA();
        s.hunDiceB = g.getHunDiceB();
        s.hunRerolls = g.getHunRerolls();
        s.hunRolled = g.isHunRolled();
        s.huangZhuangDoubleActive = g.isHuangZhuangDoubleActive();
        s.aiDelayBoostMs = g.getAiDelayBoostMs();
        s.openSeat = g.getOpenSeat();
        s.openDiceA = g.getOpenDiceA();
        s.openDiceB = g.getOpenDiceB();
        s.dealDice2A = g.getDealDice2A();
        s.dealDice2B = g.getDealDice2B();
        s.openDice1Shown = g.isOpenDice1Shown();
        s.openDice2Shown = g.isOpenDice2Shown();
        s.dealDice1Logged = g.isDealDice1Logged();
        s.dealDice2Logged = g.isDealDice2Logged();
        s.dealTotalStacks = g.getDealTotalStacks();
        s.dealStep = g.getDealStep();
        s.dealSeat = g.getDealSeat();
        s.dealBatch = g.getDealBatch();
        s.dealerExtraTile = g.getDealerExtraTile();
        s.lastDiscardTile = g.getLastDiscardTile();
        s.lastDiscardSeat = g.getLastDiscardSeat();
        s.lastDrawTile = g.getLastDrawTile();
        s.lastDrawFromGang = g.isLastDrawFromGang();
        s.lastGangSeat = g.getLastGangSeat();
        s.noChiOnDiscard = g.isNoChiOnDiscard();
        s.anyDiscard = g.isAnyDiscard();
        s.actionTimeoutSeconds = g.getActionTimeoutSeconds();
        s.deadline = g.getDeadline();
        s.turnToken = g.getTurnToken();
        s.firstTurnOfGame = g.isFirstTurnOfGame();
        s.result = g.getResult();

        // Pending — RESPONSE 阶段的等待窗口，房主被杀时必须一起带走
        if (g.pending != null) {
            PendingSnap ps = new PendingSnap();
            ps.discardSeat = g.pending.discardSeat;
            ps.tile = g.pending.tile;
            ps.options = new LinkedHashMap<>(g.pending.options);
            ps.responses = new LinkedHashMap<>(g.pending.responses);
            ps.chiChoices = new LinkedHashMap<>(g.pending.chiChoices);
            ps.qiangGang = g.pending.qiangGang;
            ps.gangSeat = g.pending.gangSeat;
            ps.code = g.pending.code;
            s.pending = ps;
        }

        s.discardLine = new ArrayList<>(g.discardLine);
        s.logs = new ArrayList<>(g.getLogs());
        s.revealHands = new LinkedHashMap<>(g.revealHands);
        s.winTiles = new LinkedHashMap<>(g.winTiles);

        // Wall
        com.majiang.app.majiang.rule.Wall w = g.getWall();
        if (w != null) {
            WallSnap ws = new WallSnap();
            ws.tiles = new ArrayList<>(w.getTiles());
            ws.index = w.getIndex();
            ws.frontTaken = w.getFrontTaken();
            ws.tailTaken = w.getTailTaken();
            ws.takenPos = new HashSet<>(w.getTakenPos());
            ws.holeStacks = new ArrayList<>(w.getHoleStacks());
            ws.flippedPos = w.getFlippedPos();
            ws.flippedSlot = w.getFlippedSlot();
            ws.diceA = w.getDiceA();
            ws.diceB = w.getDiceB();
            s.wall = ws;
        }

        return s;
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
            GamePlayer p = new GamePlayer(ps.seat, ps.name, ps.token, ps.ai);
            p.setReady(ps.ready);
            p.setDisconnected(ps.disconnected);
            p.setOfflineSince(ps.offlineSince);
            p.setLastSeen(ps.lastSeen);
            p.getHand().addAll(ps.hand);
            p.getFlowers().addAll(ps.flowers);
            p.getFlowersOut().addAll(ps.flowersOut);
            p.getMelds().addAll(ps.melds);
            p.getDiscards().addAll(ps.discards);
            p.setTing(ps.ting);
            p.setTingLocked(ps.tingLocked);
            p.setDrawnOnce(ps.drawnOnce);
            p.setFirstDraw(ps.firstDraw);
            p.setScore(ps.score);
            p.setTotalScore(ps.totalScore);
            p.setFlowerScore(ps.flowerScore);
            p.setGangScore(ps.gangScore);
            room.getSeats()[ps.seat] = p;
        }

        // Game 状态
        if (gameActive && wall != null) {
            restoreGame(room);
        }
        // 聊天与座位档案：放在最后，房间对象已经完整
        room.restoreChats(chats, chatSeq);
        if (profiles != null) {
            for (Map.Entry<Integer, String[]> e : profiles.entrySet()) {
                String[] p = e.getValue();
                if (p == null || p.length < 3) {
                    continue;
                }
                int vip = 0;
                try {
                    vip = Integer.parseInt(p[2]);
                } catch (NumberFormatException ignore) {
                    // VIP 只影响显示，解析不了按 0
                }
                room.setSeatProfile(e.getKey(), p[0], p[1], vip);
            }
        }
        return room;
    }

    private void restoreGame(Room room) {
        // GamePlayer 列表用 Room 里已经入座的那几个（seatPlayer 已经填进 room.seats 了）
        List<GamePlayer> playerList = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            GamePlayer p = room.getSeats()[i];
            if (p != null) playerList.add(p);
        }
        // 造一个带 Wall 的 Game — 先用正常构造，再手动塞 Wall 和各字段
        Game g = new Game(settings, playerList, new Random(), room.getScheduler(), aiDelayBoostMs, room);
        g.getWall().restoreFrom(wall);
        // 恢复 Wall 后要同步一下 settings.hunCode（Game.start 里会设，这里跳过了 start 得手动设）
        settings.setHunCode(hunCode);
        g.setPhase(phase);
        g.setCurrentSeat(currentSeat);
        g.setHunCode(hunCode);
        g.setHunIndicator(hunIndicator);
        g.setHunSlot(hunSlot);
        g.setHunDiceA(hunDiceA);
        g.setHunDiceB(hunDiceB);
        g.setHunRerolls(hunRerolls);
        g.setHunRolled(hunRolled);
        g.setHuangZhuangDoubleActive(huangZhuangDoubleActive);
        g.setAiDelayBoostMs(aiDelayBoostMs);
        g.setOpenSeat(openSeat);
        g.setOpenDiceA(openDiceA);
        g.setOpenDiceB(openDiceB);
        g.setDealDice2A(dealDice2A);
        g.setDealDice2B(dealDice2B);
        g.setOpenDice1Shown(openDice1Shown);
        g.setOpenDice2Shown(openDice2Shown);
        g.setDealDice1Logged(dealDice1Logged);
        g.setDealDice2Logged(dealDice2Logged);
        g.setDealTotalStacks(dealTotalStacks);
        g.setDealStep(dealStep);
        g.setDealSeat(dealSeat);
        g.setDealBatch(dealBatch);
        g.setDealerExtraTile(dealerExtraTile);
        g.setLastDiscardTile(lastDiscardTile);
        g.setLastDiscardSeat(lastDiscardSeat);
        g.setLastDrawTile(lastDrawTile);
        g.setLastDrawFromGang(lastDrawFromGang);
        g.setLastGangSeat(lastGangSeat);
        g.setNoChiOnDiscard(noChiOnDiscard);
        g.setAnyDiscard(anyDiscard);
        g.setActionTimeoutSeconds(actionTimeoutSeconds);
        // P2 边界补丁：房主被杀那一刻的 deadline 已经过期，新 owner 接手后
        // 等待阶段要从头计时，否则进入 RESPONSE/PLAY 时会立刻触发超时
        g.setDeadline(0);
        g.setTurnToken(turnToken);
        g.setFirstTurnOfGame(firstTurnOfGame);
        g.setResult(result);
        g.discardLine.clear();
        g.discardLine.addAll(discardLine);
        g.getLogs().clear();
        g.getLogs().addAll(logs);
        g.revealHands.clear();
        g.revealHands.putAll(revealHands);
        g.winTiles.clear();
        g.winTiles.putAll(winTiles);

        // Pending 恢复 — 房主在 RESPONSE 阶段被杀的话，pending 里记着谁出牌、等谁响应
        if (pending != null) {
            com.majiang.app.majiang.engine.Game.Pending np = new com.majiang.app.majiang.engine.Game.Pending();
            np.discardSeat = pending.discardSeat;
            np.tile = pending.tile;
            np.options = new LinkedHashMap<>(pending.options);
            np.responses = new LinkedHashMap<>(pending.responses);
            np.chiChoices = new LinkedHashMap<>(pending.chiChoices);
            np.qiangGang = pending.qiangGang;
            np.gangSeat = pending.gangSeat;
            np.code = pending.code;
            g.pending = np;
        }

        // 安全网：历史快照可能留下 phase=FINISHED 但 result=null 的半成品
        // （老版 SettleFlow.finish 里 phase 先设 FINISHED，result 最后才设，
        //  中间 30 行代码窗口房主被杀 → 加入者 restore 后卡死在"本局结束"）
        // 这种情况把 phase 回退到 RESPONSE，让加入者能继续正常交互。
        if (g.getPhase() == com.majiang.app.majiang.engine.Game.Phase.FINISHED
                && g.getResult() == null) {
            Log.w(TAG, "restore 发现 phase=FINISHED 但 result=null（历史脏快照），"
                    + "回退到 RESPONSE 避免卡死");
            g.setPhase(com.majiang.app.majiang.engine.Game.Phase.RESPONSE);
        }

        room.setGame(g);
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
        public Map<Integer, Set<com.majiang.app.majiang.engine.Action.Type>> options = new LinkedHashMap<>();
        public Map<Integer, com.majiang.app.majiang.engine.Action.Type> responses = new LinkedHashMap<>();
        public Map<Integer, Integer> chiChoices = new LinkedHashMap<>();
        public boolean qiangGang;
        public int gangSeat = -1;
        public int code;
    }
}
