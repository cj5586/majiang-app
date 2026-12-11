package com.majiang.app.server.api;

import android.util.Log;

import com.google.gson.Gson;
import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.GameView;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.room.ViewDigest;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.security.JoinThrottle;
import com.majiang.app.security.RunLog;
import com.majiang.app.server.DeviceIdentity;
import com.majiang.app.server.GameService;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 房间与对局的接口实现：建房、入座、准备、摇骰、出牌、托管、退出、踢人、拉快照。
 *
 * <p>为什么从 {@code ApiRouter} 搬出来：这些接口签名长得一模一样
 * （取参数 → 取房间 → 验票 → 调 {@code Room} → 回最新状态），
 * 原来在路由类里各抄八遍，改一处验票规则要翻八个地方。现在骨架收成
 * {@link #requireWithTicket} / {@link #requireWithLooseTicket} / {@link #snapshot} 三个小助手，
 * 每个接口只剩「这一步做什么」。
 *
 * <p>这里不复制任何房间状态：房间本身仍归 {@link GameService} 管，
 * 本类只拿 {@link Room} 的引用调它的方法，不另存座位表、不另算分数，
 * 所以不会出现「两处各记一份、对不上」的问题。
 *
 * @author PC
 */
public class RoomApi extends ApiService {

    private static final String TAG = "RoomApi";

    /** 动作限流窗口：同一座位在这个时长内最多 {@link #ACTION_LIMIT} 个动作 */
    private static final long ACTION_WINDOW_MS = 10000L;

    /** 动作限流上限：正常打牌一秒最多两三手，60 是给「碰完立刻打」留的余量 */
    private static final int ACTION_LIMIT = 60;

    /** 每个座位的动作计数：[0] 窗口起点，[1] 窗口内的动作数 */
    private final Map<String, long[]> actionWindow = new ConcurrentHashMap<>();

    /** 撞号限流的窗口：一分钟 */
    private static final long JOIN_WINDOW_MS = 60 * 1000L;

    /** 撞号限流上限：一分钟内撞空这么多次就不让再试 */
    private static final int JOIN_FAIL_LIMIT = 10;

    /** 按来源地址记「房号撞空」次数，扫房号的会被拦下 */
    private final JoinThrottle joinThrottle = new JoinThrottle(JOIN_WINDOW_MS, JOIN_FAIL_LIMIT);

    /**
     * 这一次请求来自哪个地址。
     *
     * <p>用 ThreadLocal 是因为一个请求从头到尾在同一个线程里跑，
     * 而 {@code joinRoom} / {@code exists} 深处才知道要用它，一路传参会污染所有签名。
     */
    private static final ThreadLocal<String> REMOTE_IP = new ThreadLocal<>();

    /** 房间表与房间生命周期：本类不持有房间状态，只借它的入口 */
    private final GameService gameService;

    /** 玩家档案：建房、入座时把头像 / 称号 / VIP 贴到座位上 */
    private final ProfileService profileService;

    /** 设备账本：坐下时把钱包里的分并上桌 */
    private final DeviceLedger ledger;

    /** 本机设备身份：建房人自己的 token */
    private final DeviceIdentity deviceIdentity;

    /**
     * @param gson           序列化器（与路由共用同一个实例）
     * @param gameService    房间表
     * @param profileService 玩家档案
     * @param ledger         设备账本
     * @param deviceIdentity 本机设备身份
     */
    public RoomApi(Gson gson, GameService gameService, ProfileService profileService,
                   DeviceLedger ledger, DeviceIdentity deviceIdentity) {
        super(gson);
        this.gameService = gameService;
        this.profileService = profileService;
        this.ledger = ledger;
        this.deviceIdentity = deviceIdentity;
    }

    /* ================================================================== */
    /* 请求体                                                              */
    /* ================================================================== */

    /** 建房请求体 */
    public static class CreateRequest {
        public String playerName;
        public String roomName;
        public String mode;
        public GameSettings settings;
        /** 建房间这位的头像 / 称号 / VIP：同房其他人要看得见（BUG-073） */
        public String avatar;
        public String title;
        public Integer vip;
    }

    /** 入座请求体 */
    public static class JoinRequest {
        public String roomId;
        public String playerName;
        /**
         * 加入者自己的设备 token。LAN 联机时 API 跑在房主手机上，
         * 服务端的 deviceIdentity 是房主身份；不带上加入者的 token 会被当成房主本人。
         */
        public String deviceToken;
        /** 加入者的头像 / 称号 / VIP：同房其他人要看得见（BUG-073） */
        public String avatar;
        public String title;
        public Integer vip;
    }

    /** 只带 token 与票的请求体：准备、摇骰、托管这些接口共用 */
    public static class TokenRequest {
        public String token;
        /** 借分用：看完广告后服务端发的票 */
        public String ticket;
    }

    /** 打牌动作请求体 */
    public static class ActionRequest {
        public String token;
        public String type;
        public Integer tileId;
        public Integer tileCode;
        public Integer chiIndex;
        /** O-06：入座时发的那张会话票据，光有 token 不动这一座 */
        public String ticket;
        /**
         * O-07：这一手的序号，前端按座位只增不减。
         * 弱网重发时带同一个号，服务端认出来就不再执行第二遍；老客户端不带（null）照旧。
         */
        public Integer seq;
    }

    /* ================================================================== */
    /* 来源地址                                                            */
    /* ================================================================== */

    /**
     * 记下这一次请求的来源地址（由路由在入口处调用）。
     *
     * @param remote 来源 IP，null 表示不限制
     */
    public static void bindRemote(String remote) {
        REMOTE_IP.set(remote);
    }

    /** 请求结束，清掉线程上的来源地址，避免线程复用串号 */
    public static void clearRemote() {
        REMOTE_IP.remove();
    }

    /* ================================================================== */
    /* 重复骨架的小助手                                                    */
    /* ================================================================== */

    /**
     * 取房间 + 严格验票（O-06）。
     *
     * <p>会改房间状态的接口统一走这条：光有 token 不够，还得带上入座时发的那张票。
     *
     * @param roomId 房号
     * @param token  座位凭据
     * @param ticket 会话票据
     * @return 房间
     */
    private Room requireWithTicket(String roomId, String token, String ticket) {
        Room room = gameService.require(roomId);
        SeatGuard.check(room, token, ticket);
        return room;
    }

    /**
     * 取房间 + 宽松验票（BUG-108）。
     *
     * <p>托管中的座位 token 已经变成 {@code ai-*}，严格验票必然不过；
     * 这里认 reclaimToken 上那张票，让本人还能把座位收回来。
     *
     * @param roomId 房号
     * @param token  座位凭据
     * @param ticket 会话票据
     * @return 房间
     */
    private Room requireWithLooseTicket(String roomId, String token, String ticket) {
        Room room = gameService.require(roomId);
        if (!room.checkTicketLoose(token, ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
        return room;
    }

    /**
     * 请求体里的 token；请求体没带就是 null。
     *
     * @param request 请求体，可为 null
     * @return token 或 null
     */
    private static String tokenOf(TokenRequest request) {
        return request == null ? null : request.token;
    }

    /**
     * 请求体里的会话票；请求体没带就是 null。
     *
     * @param request 请求体，可为 null
     * @return 票或 null
     */
    private static String ticketOf(TokenRequest request) {
        return request == null ? null : request.ticket;
    }

    /**
     * 房间层返回的错误码转成接口异常。
     *
     * <p>{@link Room} 的方法用「返回错误文案、不抛异常」的写法（它不依赖 HTTP 层），
     * 到这里统一变成前端认识的失败响应。
     *
     * @param error 房间返回的错误文案，null 表示成功
     */
    private static void checkRoomError(String error) {
        if (error != null) {
            throw new ApiException(error);
        }
    }

    /**
     * 取某一座的房间视图（结账、认回座位、找座、标记在线、巡检托管都在 {@link Room#prepareState} 里合成一次锁）。
     *
     * @param room  房间
     * @param token 座位凭据
     * @return 状态视图
     */
    private Map<String, Object> viewOf(Room room, String token) {
        GamePlayer me = room.prepareState(token);
        if (me == null) {
            throw new ApiException("你已不在该房间中");
        }
        return GameView.build(room, me);
    }

    /**
     * 动作成功后的统一回包：最新状态 + 标记这间房要广播给其它连接。
     *
     * @param room  房间
     * @param token 座位凭据
     * @return 三段式响应
     */
    private ApiResult snapshot(Room room, String token) {
        return broadcast(json(ok(viewOf(room, token))), room.getId());
    }

    /**
     * 把 ApiResult 标记为需要 LAN 广播。
     *
     * <p>写操作（建房/加入/开局/准备/摇骰/打牌/离开/聊天）成功后，
     * 房主手机会把新房间状态推给所有 WebSocket 连接上的加入者。
     * 单机模式下这个字段被 LocalServer 忽略，不会广播。
     *
     * @param result 结果
     * @param roomId 房号
     * @return 同一个结果，带上广播标记
     */
    private ApiResult broadcast(ApiResult result, String roomId) {
        return result.broadcastTo(roomId);
    }

    /* ================================================================== */
    /* 入座                                                                */
    /* ================================================================== */

    /**
     * 建房：按请求体里的房间名 / 昵称 / 规则建一个房间，并把建房人坐上第一个空座。
     *
     * @param body JSON 请求体（roomName、playerName、mode、settings）
     * @return 房间号、房主 token 与首帧状态
     */
    public ApiResult createRoom(String body) {
        CreateRequest request = parse(body, CreateRequest.class);
        if (request == null) {
            request = new CreateRequest();
        }
        String playerName = cleanName(request.playerName, "玩家");
        boolean single = "single".equalsIgnoreCase(request.mode);
        Room room = gameService.createRoom(request.roomName, playerName, request.settings, single,
                deviceIdentity.token());
        GamePlayer host = room.getSeats()[0] == null ? room.getSeats()[1] : room.getSeats()[0];
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        // BUG-073：房主自己的头像 / 称号 / VIP 也记上，加入者才看得见
        profileService.applyProfile(room, host, request.avatar, request.title, request.vip);
        // 之前充的分还在钱包里，坐下就上桌
        ledger.mergeWallet(room, playerName, host.getToken());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", host.getToken());
        // O-06：房主也拿一张票，自己那一座的动作同样要验
        data.put("ticket", host.getTicket());
        data.put("seat", host.getSeat());
        data.put("single", room.isSinglePlayer());
        data.put("state", GameView.build(room, host));
        return broadcast(json(ok(data)), room.getId());
    }

    /**
     * 处理 `POST /api/rooms/join`：按房号入座，顺手发 token 与这张会话票。
     *
     * @param body 请求体（房号、昵称、设备 token、头像档案）
     * @return 座位信息 + 这一座的初始状态
     */
    public ApiResult joinRoom(String body) {
        JoinRequest request = parse(body, JoinRequest.class);
        if (request == null) {
            throw new ApiException("参数错误");
        }
        String playerName = cleanName(request.playerName, "玩家");
        // 加入者带了设备 token 就用他的：LAN 模式下服务端在本机（房主），
        // 直接用 deviceIdentity 会把所有加入者都识别成房主本人，永远占不到新座位
        String joinToken = request.deviceToken == null ? "" : request.deviceToken.trim();
        // 空 token 绝不能退回房主自己的 deviceIdentity：LAN 模式下服务端就跑在房主这台机器上，
        // 退回去等于把每个加入者都当成房主本人（同一个 token 命中「已在座」，座位、分数、
        // 房主身份一起被接管）。空 token 交给 addHuman 用随机 UUID 新开一座。
        // 扫码进房（浏览器，没有原生桥）以前就踩在这里，见 change.md 第一百零七节。
        // OO-13：先看这个来源这一分钟撞空几次，撞够了直接拒，不再往下遍历房间表
        String ip = REMOTE_IP.get();
        if (!joinAllowed(ip)) {
            throw new ApiException("试得太频繁了，等一分钟再试");
        }
        GamePlayer me;
        try {
            me = gameService.joinRoom(request.roomId, playerName, joinToken.isEmpty() ? null : joinToken);
        } catch (ApiException apiException) {
            // 只有「房间不存在」算撞号；房间满了、已经开局这些是正常失败，不计
            if (apiException.getMessage() != null && apiException.getMessage().contains("房间不存在")) {
                noteJoinMiss(ip, request.roomId);
            }
            throw apiException;
        }
        Room room = gameService.require(request.roomId);
        // BUG-073：把加入者的头像 / 称号 / VIP 记到座位上，别人才看得见
        profileService.applyProfile(room, me, request.avatar, request.title, request.vip);
        // 之前充的分还在钱包里，坐下就上桌
        ledger.mergeWallet(room, playerName, me.getToken());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", me.getToken());
        // O-06：会话票据，跟着入座一起发；之后动这一座都要带上它
        data.put("ticket", me.getTicket());
        data.put("seat", me.getSeat());
        data.put("state", GameView.build(room, me));
        return broadcast(json(ok(data)), room.getId());
    }

    /**
     * 房号存不存在。只回一个布尔，房名 / 人数 / 开局状态一律不给。
     *
     * @param roomId 房号
     * @return {exists: true|false}
     */
    public ApiResult exists(String roomId) {
        // OO-02：只回「有没有」。房名、人数、开没开局都是别人局里的信息，
        // 不能让局域网里随便一台设备靠枚举房号看出来（BUG-040 那次只砍了列表，这里漏着）。
        String ip = REMOTE_IP.get();
        Room room = gameService.find(roomId);
        if (room == null) {
            // 查一间不存在的房 = 撞号，和 join 共用同一个窗口计数，扫房号的照样被拦
            if (!joinAllowed(ip)) {
                throw new ApiException("试得太频繁了，等一分钟再试");
            }
            noteJoinMiss(ip, roomId);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("exists", room != null);
        return json(ok(data));
    }

    /**
     * OO-13：这个来源还能不能再试一次入座。计数逻辑全在 {@link JoinThrottle}。
     *
     * @param ip 来源地址，null / 空表示不限制
     * @return 还能试返回 true
     */
    private boolean joinAllowed(String ip) {
        return joinThrottle.allowed(ip, System.currentTimeMillis());
    }

    /**
     * OO-13：记一次「房号撞空」，到达阈值时往运行日志里留一条（设置页导出能看到来源）。
     *
     * @param ip     来源地址，null / 空不记
     * @param roomId 试过的房号
     */
    private void noteJoinMiss(String ip, String roomId) {
        if (ip == null || ip.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (joinThrottle.miss(ip, now)) {
            // 同一窗口只报一次：撞够阈值那一下记一条，导出运行日志时能看出是谁在扫
            RunLog.warn("JOIN", "来源 " + ip + " 一分钟内撞了 " + joinThrottle.count(ip, now)
                    + " 次房号（最后一次 " + roomId + "），后面的请求先拒掉");
        }
    }

    /* ================================================================== */
    /* 开局与动作                                                          */
    /* ================================================================== */

    /**
     * 开局（发牌定庄）。前端现在不直接调，改由「四家都准备」自动触发。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 开局后的状态
     */
    public ApiResult start(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        // BUG-108：开局会改房间状态（发牌、定庄、所有人进 PLAYING），光有 token 不够。
        // 前端已经不再直接调 /start（改由 ready 四家齐自动开局），这里加验票不影响现有流程。
        Room room = requireWithTicket(roomId, token, ticketOf(request));
        checkRoomError(room.start(token));
        return snapshot(room, token);
    }

    /**
     * 等待房间里点「准备」：四家都准备好就自动开局。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 准备后的状态
     */
    public ApiResult ready(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        // BUG-108：会改房间状态的接口统一验票。以前这块只认 token，同网段抓到 token
        // 就能替别人准备 / 加电脑 / 开下一局。
        Room room = requireWithTicket(roomId, token, ticketOf(request));
        checkRoomError(room.ready(token));
        return snapshot(room, token);
    }

    /**
     * 往空位补一个电脑玩家。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 补位后的状态
     */
    public ApiResult addAi(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        Room room = requireWithTicket(roomId, token, ticketOf(request));
        if (!room.isOwner(token)) {
            throw new ApiException("只有房主可以添加电脑");
        }
        if (room.getStatus() == Room.Status.PLAYING) {
            throw new ApiException("游戏已开始");
        }
        if (room.freeSeat() < 0) {
            throw new ApiException("房间已满");
        }
        room.addAi();
        room.touch();
        return snapshot(room, token);
    }

    /**
     * 玩家点「投骰子」：开局摇骰这一步等真人点了才滚骰子。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 摇骰后的状态
     */
    public ApiResult roll(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        // BUG-108：托管中座位 token 已是 ai-*，这里用宽松验票（认 reclaimToken 上的票）
        Room room = requireWithLooseTicket(roomId, token, ticketOf(request));
        // BUG-051：托管中被摇醒了，点一下骰子就把座位收回
        room.reclaim(token, true);
        checkRoomError(room.rollDice(token));
        return snapshot(room, token);
    }

    /**
     * 本局结束后的「再来一局」：清桌面、回到等待，或直接开下一手。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 推进后的状态
     */
    public ApiResult next(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        Room room = requireWithTicket(roomId, token, ticketOf(request));
        checkRoomError(room.nextHand(token));
        return snapshot(room, token);
    }

    /**
     * 借分：拿看完广告的那张票换分，够开局就把牌局推起来。
     *
     * @param roomId 房号
     * @param body   请求体（token + 广告票）
     * @return 借完分后的状态
     */
    public ApiResult loan(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        Room room = gameService.require(roomId);
        checkRoomError(room.loan(token, ticketOf(request)));
        return snapshot(room, token);
    }

    /**
     * 开始看借分广告：领一张票。
     *
     * <p>票记在服务端，看满 30 秒才允许换分；前端切后台、刷新页面都绕不过这张票。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return {ticket, seconds}
     */
    public ApiResult startLoanAd(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        // BUG-108：借分票据等同于「凭票可以换分」，比开局还敏感，必须验票
        Room room = requireWithTicket(roomId, token, ticketOf(request));
        Room.LoanAdTicket ticket = room.startLoanAd(token);
        if (ticket.error != null) {
            throw new ApiException(ticket.error);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ticket", ticket.ticket);
        data.put("seconds", ticket.seconds);
        return json(ok(data));
    }

    /**
     * 吃 / 碰 / 杠 / 扭 这些按钮摆出来以后一直没人点 —— 客户端到点调这里，
     * 把这一座交给电脑接着打，另外三家不用干等。
     *
     * <p>和 {@link #reclaimSeat} 是一对：托管之后玩家点一下「托管中」的胶囊就收回来。
     * 已经转成电脑了也不报错，直接把最新状态给他。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 托管后的状态
     */
    public ApiResult manageSeat(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        if (token == null || token.trim().isEmpty()) {
            throw new ApiException("缺少令牌");
        }
        // BUG-108：托管之后 token 变成 ai-*，宽松验票认 reclaimToken 那张票
        Room room = requireWithLooseTicket(roomId, token, ticketOf(request));
        room.manageByToken(token, "按钮摆着没点");
        return snapshot(room, token);
    }

    /**
     * BUG-051：托管中的人主动点「托管中」那个角标，把座位收回来。
     *
     * <p>只认原设备 token（掉线转电脑后座位 token 已是 ai-*）。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 收回后的状态
     */
    public ApiResult reclaimSeat(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        if (token == null || token.trim().isEmpty()) {
            throw new ApiException("缺少令牌");
        }
        // BUG-108：同上，托管座位用宽松验票
        Room room = requireWithLooseTicket(roomId, token, ticketOf(request));
        // 收不回来（本来就不是托管）也不报错：直接把最新状态给他
        room.reclaim(token, true);
        return snapshot(room, token);
    }

    /**
     * 打牌动作：出牌 / 吃 / 碰 / 杠 / 胡 / 摇混，统一从这里进。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票 + 动作 + 序号）
     * @return 动作后的状态
     */
    public ApiResult action(String roomId, String body) {
        ActionRequest request = parse(body, ActionRequest.class);
        Room room = gameService.require(roomId);
        if (request == null || request.type == null) {
            throw new ApiException("参数错误");
        }
        Action action = new Action(parseType(request.type));
        if (request.tileId != null) {
            action.setTileId(request.tileId);
        }
        if (request.tileCode != null) {
            action.setTileCode(request.tileCode);
        }
        if (request.chiIndex != null) {
            action.setChiIndex(request.chiIndex);
        }
        // BUG-051 / BUG-070：人一动手，托管的座位立刻还给他（这一手算他自己的）
        room.reclaim(request.token, true);
        // O-06：光有 token 不动这一座，还得带上入座时发的那张票
        SeatGuard.check(room, request.token, request.ticket);
        int seq = request.seq == null ? 0 : request.seq;
        if (room.isReplayAction(request.token, seq)) {
            // O-07：同一个 seq 又来了一遍（上一次其实已经执行，只是回包丢了）。
            // 不再执行，直接把当前快照回给他，前端看到的就是「打出去了」。
            Log.i(TAG, "重复动作，直接回快照：room=" + roomId + " seq=" + seq);
            return snapshot(room, request.token);
        }
        if (tooManyActions(request.token)) {
            throw new ApiException("操作太频繁，缓一下再点");
        }
        checkRoomError(room.act(request.token, action));
        room.markActionSeq(request.token, seq);
        return snapshot(room, request.token);
    }

    /**
     * O-06 粗限流：同一个座位 10 秒内最多 60 个动作。
     *
     * <p>正常打牌一秒最多两三手，60 是给「碰完立刻打」这种连招留的余量；
     * 超过这个数不是脚本就是有东西在死循环重发。
     *
     * @param token 座位凭据
     * @return 超了给 true
     */
    private boolean tooManyActions(String token) {
        if (token == null || token.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        long[] slot = actionWindow.get(token);
        if (slot == null || now - slot[0] > ACTION_WINDOW_MS) {
            actionWindow.put(token, new long[]{now, 1});
            return false;
        }
        slot[1]++;
        return slot[1] > ACTION_LIMIT;
    }

    /**
     * 把前端传来的动作字符串转成动作枚举，大小写不敏感。
     *
     * @param type 动作名，如 discard / gang
     * @return 对应的 {@link Action.Type}
     */
    private Action.Type parseType(String type) {
        try {
            return Action.Type.valueOf(type.trim().toUpperCase());
        } catch (Exception exception) {
            throw new ApiException("未知操作：" + type);
        }
    }

    /* ================================================================== */
    /* 退出与踢人                                                          */
    /* ================================================================== */

    /**
     * 本人离开房间：等待中直接清座，牌局中按中途退出扣分。
     *
     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 离开结果
     */
    public ApiResult leave(String roomId, String body) {
        TokenRequest request = parse(body, TokenRequest.class);
        String token = tokenOf(request);
        Room room = gameService.find(roomId);
        // O-06：退出也要验票——不然拿别人 token 就能把人从牌桌上踹下来（未打完还要扣分）
        if (room != null && room.findByToken(token) != null) {
            SeatGuard.check(room, token, ticketOf(request));
        }
        if (room != null) {
            // 退房这一刻的分先记账：quit 之后这个座位就没人了，分数再也找不回来
            room.persistScores();
            // 牌局中也要能真退：这一家转电脑托管，别家不用干等（removeByToken 在牌局中会直接拒绝）
            room.quitByToken(token);
            if (!room.hasHuman()) {
                // 一个真人都不剩（单机退出就是这种）：整间散掉，别让电脑自己打给自己看
                room.close();
                gameService.remove(roomId);
            }
        }
        return broadcast(json(ok(null)), roomId);
    }

    /**
     * 房主踢人：房主（ownerToken 对得上）可以踢掉任意玩家，包括电脑。
     *
     * <p>规则（BUG-046 按产品口径收紧）：
     * - 只在**摇骰子开局之前**能踢：等待房间里、或上一局已结算还没开下一局；
     * - 牌局一旦开打就不能踢人，被踢者牌都在手上了，一踢就转电脑、桌面分跟账本对不上；
     * - 想走只能本人点退出，未打完的退出按 {@link Room#QUIT_PENALTY} 扣分；
     * - 房主踢自己 = leave；
     * - 最后一个真人自行退出 → 整间散场，散场前按荒庄结一次（{@link Room#close()}）。
     *
     * @param roomId 房间号
     * @param body   {token: 房主token, targetSeat: 被踢者座位号}（旧的 targetToken 仍兼容）
     * @return 踢人结果
     */
    public ApiResult kick(String roomId, String body) {
        Map<?, ?> map = parse(body, Map.class);
        String token = map == null || map.get("token") == null ? null : String.valueOf(map.get("token"));
        String target = map == null || map.get("targetToken") == null ? null
                : String.valueOf(map.get("targetToken"));
        // BUG-071：token 只发给本人（BUG-001），房主那一份里别人座位没有 token，
        // 所以踢人改按座位号寻址；targetToken 只留给老前端兜底。
        int targetSeat = -1;
        if (map != null && map.get("targetSeat") != null) {
            // BUG-119：gson 把 body 解析成 Map 时，JSON 里的数字是 Double（1 → 1.0），
            // 原来直接 Integer.parseInt("1.0") 必抛 —— 前端「叉出去」按座位号传的正是不带引号的数字，
            // 所以这个按钮一直是「按一下就报座位号不对」。这里按 double 解析再取整，字符串 "1" 照样能过。
            try {
                targetSeat = (int) Math.round(Double.parseDouble(String.valueOf(map.get("targetSeat")).trim()));
            } catch (NumberFormatException numberFormatException) {
                throw new ApiException("座位号不对");
            }
        }
        Room room = gameService.find(roomId);
        if (room == null) {
            throw new ApiException("房间不存在或已关闭");
        }
        // BUG-108：踢人是最该验票的一个（能踢任何人、还是即时生效），光靠 isOwner(token) 不够 ——
        // 同网段抓到房主 token 就能把人踹下桌。body 是裸 Map，票从 map 里取。
        SeatGuard.check(room, token,
                map == null || map.get("ticket") == null ? null : String.valueOf(map.get("ticket")));
        if (!room.isOwner(token)) {
            throw new ApiException("只有房主才能踢人");
        }
        GamePlayer me = room.findByToken(token);
        if (targetSeat >= 0) {
            if (me != null && me.getSeat() == targetSeat) {
                throw new ApiException("不能踢自己");
            }
            if (targetSeat > 3) {
                throw new ApiException("座位号不对");
            }
            target = room.getSeats()[targetSeat] == null ? null : room.getSeats()[targetSeat].getToken();
            if (target == null) {
                throw new ApiException("这个座位已经没人了");
            }
        } else if (target == null || target.equals(token)) {
            throw new ApiException("不能踢自己");
        }
        if (room.isPlaying()) {
            throw new ApiException("牌局已开始，不能踢人；要离开只能本人点退出，未打完会扣分");
        }
        GamePlayer victim = room.findByToken(target);
        if (victim == null) {
            throw new ApiException("这个玩家已经不在房间里了");
        }
        room.persistScores();
        // 等待中（WAITING）→ 直接移除；牌局中（PLAYING）→ 转 AI 托管
        boolean removed = room.removeByToken(target);
        if (!removed) {
            room.quitByToken(target);
        }
        if (!room.hasHuman()) {
            room.close();
            gameService.remove(roomId);
        }
        Log.i(TAG, "kick: room=" + roomId + " 房主踢 " + victim.getName() + "(" + target + ") removed=" + removed);
        return broadcast(json(ok(null)), roomId);
    }

    /* ================================================================== */
    /* 快照                                                                */
    /* ================================================================== */

    /**
     * 拉一次房间快照（O-06 起要验票，O-01 起带版本号）。
     *
     * <p>以前光凭 token 就能拿到自己那一手牌——同一个局域网里知道别人 token 的人就能「看牌」。
     * 现在入座时发的那张票据对不上就不给。
     *
     * <p>O-01：客户端把上一帧的 {@code seq} 当 {@code since} 带回来，内容一模一样就只回
     * {@code {unchanged:true, seq}} 这一小段（几十字节），前端直接跳过重绘。
     * 380ms 一帧的轮询里绝大多数帧都是没变化的，省下的是带宽和发热，界面一个像素都不用改。
     *
     * @param roomId 房间号
     * @param token  座位凭据
     * @param ticket 会话票据
     * @param since  客户端手上那一帧的版本号；空 / 解析不了就回全量
     * @return 状态
     */
    public ApiResult state(String roomId, String token, String ticket, String since) {
        Room room = gameService.require(roomId);
        // 掉线被转电脑的座位先按原 token 认回来，再验票——不然「人回来了却打不开牌桌」
        room.reclaim(token, false);
        SeatGuard.check(room, token, ticket);
        Map<String, Object> view = viewOf(room, token);
        // P1：这一座的动作序号起点。前端 seq 只活在页面内存里，刷新 / 重进房间会从 1 重数，
        // 而服务端已经记到十几，会被当重复请求丢掉（点了没反应），所以把起点一起带下去
        view.put("actSeq", room.lastActionSeqOf(token));
        int seq = ViewDigest.of(view);
        view.put("seq", seq);
        view.put("unchanged", false);
        Integer was = null;
        if (since != null && !since.isEmpty()) {
            try {
                was = Integer.valueOf(since.trim());
            } catch (NumberFormatException ignore) {
                // 老前端 / 脏参数：当没带，回全量
            }
        }
        if (was != null && was == seq) {
            Map<String, Object> light = new LinkedHashMap<>();
            light.put("unchanged", true);
            light.put("seq", seq);
            // 读秒不计入摘要（见 ViewDigest），所以单独带回去：前端拿它校准本地倒计时
            light.put("remainingSeconds", view.get("remainingSeconds"));
            light.put("rollWaitSeconds", view.get("rollWaitSeconds"));
            return json(ok(light));
        }
        return json(ok(view));
    }
}
