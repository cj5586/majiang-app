package com.majiang.app.server;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.majiang.app.majiang.engine.Action;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.GameView;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.majiang.room.ViewDigest;
import com.majiang.app.majiang.rule.GameSettings;
import com.majiang.app.majiang.wallet.LedgerKey;
import com.majiang.app.majiang.wallet.LinkGameStore;
import com.majiang.app.majiang.wallet.MigrateCode;
import com.majiang.app.majiang.wallet.OrderStore;
import com.majiang.app.majiang.wallet.PayConfig;
import com.majiang.app.majiang.wallet.PayOrder;
import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.security.ArchiveHealth;
import com.majiang.app.security.EnvGuard;
import com.majiang.app.security.JoinThrottle;
import com.majiang.app.security.RunLog;
import com.majiang.app.security.TamperLog;import com.majiang.app.server.api.ApiResponses;
import com.majiang.app.server.api.AssetReader;
import com.majiang.app.server.api.ApiResult;
import com.majiang.app.server.api.LocalArchive;
import com.majiang.app.server.api.LocalStore;
import com.majiang.app.server.api.SkinCatalog;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * API 路由：把原来 Spring 的 GameController / RulesController 手写实现一遍。
 *
 * 前端调用方式与网页版完全一致，返回体同样是 {success, data, message} 三段式，
 * 所以 assets 里的前端代码一行都不用改。
 *
 * @author PC
 */
public class ApiRouter {

    private static final String TAG = "ApiRouter";
    /** O-06 限流窗口：10 秒 */
    private static final long ACTION_WINDOW_MS = 10000L;
    /** O-06 限流额度：一个座位 10 秒最多 60 个动作 */
    private static final int ACTION_LIMIT = 60;
    /** 座位 token → {窗口起点, 窗口内动作数}，只在内存里，重启即清 */
    private final Map<String, long[]> actionWindow = new ConcurrentHashMap<>();
    /**
     * OO-13：撞号限频的窗口长度。房间号只有 6 位，一万个号挨个试是可行的，
     * 但同一个人一分钟撞 10 次就不像「记错房号」了。
     */
    private static final long JOIN_WINDOW_MS = 60 * 1000L;
    /** OO-13：同一来源一分钟内允许撞空几次，超过就一分钟内一律拒 */
    private static final int JOIN_FAIL_LIMIT = 10;
    /** OO-13：撞号的窗口计数，逻辑在 {@link JoinThrottle} 里（单独一个类好单测） */
    private final JoinThrottle joinThrottle = new JoinThrottle(JOIN_WINDOW_MS, JOIN_FAIL_LIMIT);
    /**
     * 当前请求的来源 IP。由 {@code LocalServer} 在 handle 时放进来，线程内有效。
     * <p>用 ThreadLocal 不用成员变量：NanoHTTPD 一个线程一个请求，共用成员会串到别人身上。
     * 单测直接调 handle 时没有来源，限频自动跳过。
     */
    private static final ThreadLocal<String> REMOTE_IP = new ThreadLocal<>();
    /** 充值比例：1 元 = 20 分，跟网页版 WalletController 保持一致 */
    private static final int POINTS_PER_YUAN = 20;
    /**
     * 充值赠送档位：充得越多送得越多，198 元封顶翻倍。
     * 和前端 wallet.js 的 WALLET_BONUS_TIERS 一一对应，改一边必须同步改另一边。
     */
    private static final int[] BONUS_MIN_YUAN = {198, 68, 30, 6};
    private static final double[] BONUS_MULT = {2.0, 1.5, 1.2, 1.1};

    /** 订单号里的时间戳格式（SimpleDateFormat 非线程安全，用的时候现 new 一个） */
    private static final String ORDER_TIME = "yyyyMMddHHmmss";
    /** 单笔下限（元） */
    private static final int MIN_YUAN = 1;

    /** 充值只认这四个档（前端 wallet 弹窗就这四颗按钮，BUG-033/034） */
    private static final int[] PAY_TIERS = {6, 30, 68, 198};
    /** 单笔上限（元），防手滑 */
    private static final int MAX_YUAN = 10000;


    /** VIP 等级门槛（累计充值元），从低到高；等级 = 命中档位序号 */
    private static final long[] VIP_YUAN_THRESHOLDS = {
            100, 300, 600, 1000, 2000, 5000, 10000, 20000, 50000, 100000
    };

    /** 身份名门槛（积分），从低到高；和 {@code 白丁…状元} 那张名字表一一对应 */
    private static final long[] IDENTITY_POINT_THRESHOLDS = {
            100, 300, 800, 2000, 5000, 10000, 20000, 50000
    };




    private final GameService gameService;
    private final Context context;
    private final Gson gson;
    /** 本机钱包：不在牌局里充的分先存这儿，坐进牌桌时再上分 */
    private final WalletStore walletStore;
    /** 充值订单账：钱没到账之前，谁也不能凭订单加分 */
    private final OrderStore orderStore;
    /**
     * 局间休息的连连看：每天前 3 局各记 2 分，次数按昵称记在这台机器上
     */
    private final LinkGameStore linkStore;
    /**
     * 本机设备身份：一台机器一个不可变 token，入座时当玩家身份用
     */
    private final DeviceIdentity deviceIdentity;

    /** 图片套系目录：扫 assets/images/skins，顺带出缩略图 */
    private final SkinCatalog skinCatalog;

    /** 本机存档：设置 / 皮肤 / 战绩，以及备份状态和日志导出 */
    private final LocalArchive localArchive;

    public ApiRouter(Context context, GameService gameService) {
        this.context = context.getApplicationContext();
        this.gameService = gameService;
        this.walletStore = new WalletStore(this.context);
        this.orderStore = new OrderStore(this.context);
        this.linkStore = new LinkGameStore(this.context);
        this.deviceIdentity = DeviceIdentity.get(this.context);
        this.skinCatalog = new SkinCatalog(this.context);
        this.localArchive = new LocalArchive(this.context, this.deviceIdentity);
        // 不要序列化 null，和 Spring 的 Jackson 默认行为保持一致，省流量也更干净
        this.gson = new GsonBuilder().serializeNulls().create();
        dedupeWalletAgainstArchive();
    }

    /**
     * 把 GameService 暴露给 LocalServer / WsServer 的 Listener 用来查房间、调 markDisconnected / markReconnected
     */
    public GameService gameService() {
        return gameService;
    }

    /**
     * 老存档对账：以前的版本充值时会把同一笔分同时写进钱包和账本，
     * 下次坐进牌桌再 {@code mergeWallet} 一次，等于加了两遍。
     *
     * <p>两个数完全一样，说明钱包那份是当初重复写的，清掉；不一样（比如打完牌
     * 账本是 35、钱包里另充了 100）就说明是两笔钱，留着不动。
     */
    private void dedupeWalletAgainstArchive() {
        ScoreArchive archive = gameService.scoreArchive();
        if (archive == null) {
            return;
        }
        for (Map.Entry<String, Integer> entry : walletStore.snapshot().entrySet()) {
            Integer pending = entry.getValue();
            if (pending == null || pending <= 0) {
                continue;
            }
            if (archive.peek(entry.getKey()) == pending) {
                walletStore.clear(entry.getKey());
                Log.i(TAG, "钱包与账本重复记账，清掉钱包里的 " + entry.getKey() + " " + pending);
            }
        }
    }

    /* ================================================================== */
    /* 统一入口                                                            */
    /* ================================================================== */

    /**
     * @param method HTTP 方法（GET / POST）
     * @param path   不带 query 的路径，例如 /api/rooms/123456/state
     * @param query  query 参数（token 等）
     * @param body   POST 的原始请求体（可能是 null）
     */
    public ApiResult handle(String method, String path, Map<String, List<String>> query, String body) {
        return handle(method, path, query, body, null);
    }

    /**
     * OO-13：带来源地址的入口 —— 撞号限频要知道是谁在试。
     *
     * @param remote 来源 IP，可为 null（单机进程内调用 / 单测）
     */
    public ApiResult handle(String method, String path, Map<String, List<String>> query, String body,
                         String remote) {
        REMOTE_IP.set(remote);
        try {
            return dispatch(method, path, query, body);
        } catch (ApiException apiException) {
            return json(fail(apiException.getMessage()));
        } catch (Exception exception) {
            Log.e(TAG, "接口处理异常: " + method + " " + path, exception);
            // O-29：光在 logcat 里没用，玩家导出时得能看到这一条
            RunLog.exception("api", "接口处理异常 " + method + " " + path, exception);
            return json(fail("服务器异常：" + exception.getMessage()));
        } finally {
            REMOTE_IP.remove();
        }
    }

    /**
     * 某笔充值实际到账多少分：基础分 × 档位倍率，向下抹到 10 分。
     *
     * <p>和前端 wallet.js 的 walletPointsFor 是同一套算法：页面上写着多少，到账就是多少。
     *
     * @param yuan 金额（元）
     * @return 到账分数
     */
    private static int pointsFor(int yuan) {
        double mult = 1.0;
        for (int bonusIndex = 0; bonusIndex < BONUS_MIN_YUAN.length; bonusIndex++) {
            if (yuan >= BONUS_MIN_YUAN[bonusIndex]) {
                mult = BONUS_MULT[bonusIndex];
                break;
            }
        }
        return (int) (Math.floor(yuan * POINTS_PER_YUAN * mult / 10.0) * 10);
    }

    /* ================================================================== */
    /* 请求体                                                              */
    /* ================================================================== */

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

    /**
     * 自定义头像（data URL）的短引用表（BUG-073）。
     *
     * <p>每 380ms 一帧的状态里塞 data URL 会把包撑大，所以只发 {@code blob:avN}，
     * 前端第一次见到时来 {@code /api/local/avatar/avN} 取一次，之后自己缓存。
     */
    private final Map<String, String> avatarBlobs = new LinkedHashMap<>();
    private int avatarBlobSeq;

    /**
     * 把玩家上报的档案摘要记到座位上（BUG-073）。
     *
     * @param room   房间
     * @param p      座位
     * @param avatar 头像（a1~a12 或 data URL）
     * @param title  称号
     * @param vip    VIP 等级
     */
    private void applyProfile(Room room, GamePlayer player, String avatar, String title, Integer vip) {
        int level = vip == null ? 0 : Math.max(0, Math.min(10, vip));
        room.setSeatProfile(player.getSeat(), avatarRef(avatar), cleanTitle(title), level);
    }

    /**
     * 头像在网络上只发引用：内置的 a1~a12 原样发，自定义头像存进内存换一个 blob id。
     *
     * @param avatar 头像字段
     * @return 引用，认不出给 null（前端按姓氏首字兜底）
     */
    private String avatarRef(String avatar) {
        String avatarValue = avatar == null ? "" : avatar.trim();
        if (avatarValue.matches("a(1[0-2]|[1-9])")) {
            return avatarValue;
        }
        // 16KB 以内：48×48 的 JPEG 一般只有两三 KB，超出的多半是原图，不收
        if (avatarValue.length() <= 16384
                && avatarValue.matches("^data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+$")) {
            String blobId = "av" + (++avatarBlobSeq);
            avatarBlobs.put(blobId, avatarValue);
            return "blob:" + blobId;
        }
        return null;
    }

    /**
     * 把称号洗干净：去首尾空白，超过 20 个字截断（前端卡片放不下更长的）。

     * @param title 原始称号，可为 null
     * @return 洗过的称号，null 当空串
     */
    private static String cleanTitle(String title) {
        String trimmedTitle = title == null ? "" : title.trim();
        return trimmedTitle.length() > 20 ? trimmedTitle.substring(0, 20) : trimmedTitle;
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

    /**
     * 处理 `POST /api/rooms/join`：按房号入座，顺手发 token 与这张会话票。

     * @param body 请求体（房号、昵称、设备 token、头像档案）
     * @return 座位信息 + 这一座的初始状态
     */
    private ApiResult joinRoom(String body) {
        JoinRequest req = parse(body, JoinRequest.class);
        if (req == null) {
            throw new ApiException("参数错误");
        }
        String playerName = clean(req.playerName, "玩家");
        // 加入者带了设备 token 就用他的：LAN 模式下服务端在本机（房主），
        // 直接用 deviceIdentity 会把所有加入者都识别成房主本人，永远占不到新座位
        String joinToken = req.deviceToken == null ? "" : req.deviceToken.trim();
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
            me = gameService.joinRoom(req.roomId, playerName,
                    joinToken.isEmpty() ? null : joinToken);
        } catch (ApiException apiException) {
            // 只有「房间不存在」算撞号；房间满了、已经开局这些是正常失败，不计
            if (apiException.getMessage() != null && apiException.getMessage().contains("房间不存在")) {
                noteJoinMiss(ip, req.roomId);
            }
            throw apiException;
        }
        Room room = gameService.require(req.roomId);
        // BUG-073：把加入者的头像 / 称号 / VIP 记到座位上，别人才看得见
        applyProfile(room, me, req.avatar, req.title, req.vip);
        // 之前充的分还在钱包里，坐下就上桌
        mergeWallet(room, playerName, me.getToken());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("roomId", room.getId());
        data.put("token", me.getToken());
        // O-06：会话票据，跟着入座一起发；之后动这一座都要带上它
        data.put("ticket", me.getTicket());
        data.put("seat", me.getSeat());
        data.put("state", GameView.build(room, me));
        return broadcast(json(ok(data)), room.getId());
    }

    public static class TokenRequest {
        public String token;
        /** 借分用：看完广告后服务端发的票 */
        public String ticket;
    }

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

    public static class RenameRequest {
        public String from;
        public String to;
    }

    /** 玩家档案提交：头像 / 称号，只改带上来的字段 */
    public static class ProfileRequest {
        public String playerName;
        public String avatar;
        public String title;
    }

    /** 牌桌聊天提交 */
    public static class ChatRequest {
        public String token;
        /** O-06：会话票据 */
        public String ticket;
        public String text;
    }

    /**
     * 总路由：按请求方法 + 路径段分派到具体业务方法。

     * @param method HTTP 方法（GET / POST …）
     * @param path   路径，例如 /api/rooms/123456/ready
     * @param query  查询串参数
     * @param body   请求体原文，可能为空
     * @return 统一的三段式返回
     */
    private ApiResult dispatch(String method, String path, Map<String, List<String>> query, String body) {
        String[] arguments = path.split("/");
        // p[0] 是空串，p[1] = "api"

        if (arguments.length < 3) {
            return json(fail("接口不存在"));
        }

        /* ---------------------------- 文档 ---------------------------- */
        if ("rules".equals(arguments[2]) && arguments.length == 3) {
            return new ApiResult(AssetReader.read(context, "RULES.md", "# 规则暂不可用"), "text/markdown; charset=utf-8");
        }
        if ("changelog".equals(arguments[2]) && arguments.length == 3) {
            return new ApiResult(AssetReader.read(context, "CHANGELOG.md", "# 变更日志暂不可用"), "text/markdown; charset=utf-8");
        }

        /* ---------------------- 图片套系清单 -------------------------- */
        // 跟网页版一样：把「套系名-部位.png」丢进 assets/images/skins 就出现在设置里，
        // 加一套图不用改 CSS、不用改面板、不用改联动表。
        if ("skin-sets".equals(arguments[2]) && arguments.length == 3) {
            return skinSets();
        }

        /* ---------------------- 本机设置存档 -------------------------- */
        // O-22：自动备份状态。玩家不用点导出，设置页只显示「上次自动备份是什么时候」
        if ("local".equals(arguments[2]) && arguments.length == 4 && "backup".equals(arguments[3])) {
            return localArchive.backupStatus();
        }
        // O-29：运行日志导出成文件，落到「下载/麻将App」
        if ("log".equals(arguments[2]) && arguments.length == 4 && "export".equals(arguments[3])) {
            return localArchive.exportRunLog();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "settings".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return localArchive.saveSettings(body);
            }
            return localArchive.loadSettings();
        }

        /* ---------------------- 最近战绩存档 -------------------------- */
        // 战绩跟设置、皮肤一样存文件：WebView 的 localStorage 按端口分，
        // 端口一变玩家打完的牌局就全没了，存文件跟端口无关
        if ("local".equals(arguments[2]) && arguments.length == 5 && "history".equals(arguments[3])
                && "summary".equals(arguments[4])) {
            // BUG-080：战绩列表只留最近 50 条，总局 / 胜场另记一份累计值
            return localArchive.historySummary();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "history".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return localArchive.saveHistory(body);
            }
            return localArchive.loadHistory();
        }

        /* ---------------------- 联机：别人的头像 ---------------------- */
        // BUG-073：头像只发 blob 引用（blob:avN），前端第一次见到来这儿取一次 data URL，
        // 之后自己缓存；不把图片塞进每 380ms 一帧的房间状态
        if ("local".equals(arguments[2]) && arguments.length == 5 && "avatar".equals(arguments[3])) {
            String blob = avatarBlobs.get(arguments[4]);
            ApiResult result = new ApiResult(blob == null ? "" : blob, "text/plain; charset=utf-8");
            return result;
        }

        /* ---------------------- 本机玩家档案 -------------------------- */        // 头像、称号这类东西跟设置一样存文件：端口变了、清了缓存也还在
        if ("local".equals(arguments[2]) && arguments.length == 4 && "profile".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return saveLocalProfile(body);
            }
            return loadLocalProfile(first(query, "playerName"));
        }

        /* ---------------------- 本机设备身份 -------------------------- */
        // 一台机器一个不可变 token（IP + 时间戳生成，落盘 device-id.json），
        // 只读，不提供修改入口，避免被前端或玩家改掉身份
        if ("local".equals(arguments[2]) && arguments.length == 4 && "device".equals(arguments[3])) {
            return json(ok(deviceIdentity.toMap()));
        }

        /* ---------------------- 数据安全状态 -------------------------- */
        // 设置页展示用：存档被改过没有、设备环境有没有风险（root / 调试器 / 注入框架）
        if ("security".equals(arguments[2]) && arguments.length == 4 && "status".equals(arguments[3])) {
            return securityStatus();
        }
        // BUG-060：设置页「知道了」——把没恢复的写入失败标成已恢复（历史留着给客服回查）
        if ("security".equals(arguments[2]) && arguments.length == 5 && "write-errors".equals(arguments[3])
                && "ack".equals(arguments[4])) {
            return ackWriteErrors();
        }

        /* ---------------------- 皮肤存档 ------------------------------ */
        // 主题、桌面、牌面是玩家一张张点出来的，跟设置一样得存在文件里：
        // WebView 的 localStorage 按端口分，端口一变玩家的选择就没了
        // 路径跟网页版保持一致（SkinsController 的 /api/skins），前端 settings.js 调的就是这个
        if ("skins".equals(arguments[2]) && arguments.length == 3) {
            if ("POST".equals(method)) {
                return localArchive.saveSkins(body);
            }
            return localArchive.loadSkins();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "skins".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return localArchive.saveSkins(body);
            }
            return localArchive.loadSkins();
        }

        /* ---------------------------- 支付 ---------------------------- */
        if ("pay".equals(arguments[2])) {
            if (arguments.length == 4 && "config".equals(arguments[3])) {
                return payConfig();
            }
            if (arguments.length == 4 && "orders".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(fail("请用 POST 下单"));
                }
                return createPayOrder(body);
            }
            if (arguments.length == 5 && "orders".equals(arguments[3])) {
                return queryPayOrder(arguments[4], first(query, "playerName"));
            }
        }

        /* ---------------------------- 钱包 ---------------------------- */
        if ("wallet".equals(arguments[2])) {
            if (arguments.length == 3) {
                return walletInfo(first(query, "playerName"), first(query, "roomId"), first(query, "token"));
            }
            if (arguments.length == 4 && "recharge".equals(arguments[3])) {
                // 直充入口下线：钱没到就加分等于白送，改走 /api/pay/orders 下单
                return json(fail("充值已改为支付到账后自动加分，请用微信或支付宝完成支付"));
            }
            if (arguments.length == 4 && "rename".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(fail("请用 POST 提交改名"));
                }
                return renameWallet(body);
            }
            // 换手机：只把积分带走（爸爸 2026-12-04 口径），战绩头像不迁
            if (arguments.length == 4 && "migrate".equals(arguments[3])) {
                if ("POST".equals(method)) {
                    return importMigrate(body);
                }
                return exportMigrate(first(query, "playerName"));
            }
            return json(fail("接口不存在"));
        }

        /* ------------------------ 连连看休息局 ------------------------ */
        // 局间休息的小游戏：玩多少局都行，只有每天前 3 局各记 2 分。
        // 奖励金额固定在服务端（LinkGameStore.REWARD），前端上报的分数只作记录，
        // 不参与折算，改前端也刷不出更多分。
        if ("link".equals(arguments[2])) {
            if (arguments.length == 4 && "status".equals(arguments[3])) {
                return linkStatus(first(query, "playerName"));
            }
            if (arguments.length == 4 && "start".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(fail("请用 POST 领开局票据"));
                }
                return linkStart(body);
            }
            if (arguments.length == 4 && "report".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(fail("请用 POST 上报本局成绩"));
                }
                return linkReport(body);
            }
            return json(fail("接口不存在"));
        }

        if (!"rooms".equals(arguments[2])) {
            return json(fail("接口不存在"));
        }

        /* ------------------------- /api/rooms ------------------------- */
        if (arguments.length == 3) {
            if ("POST".equals(method)) {
                return createRoom(body);
            }
            // OO-02：房间列表下线。以前 GET /api/rooms 把这一网段所有开着的房间
            // （房号 + 人数 + 状态）一次吐出来，谁都能扫一遍就知道有哪几桌。
            // 加入只认房号：房主念号，或者扫二维码里带地址的那串，不再靠「第一间」瞎蒙。
            return json(fail("房间列表已下线，请用房号加入"));
        }
        if (arguments.length == 4 && !"join".equals(arguments[3])) {
            // BUG-121：前端「带房号直连」一直在调 GET /api/rooms/{id}，服务端以前
            // 没有这条路由，回的是「接口不存在」，于是房号填对了也报
            // 「房主这台机器上没有房间 XXX」。这里补上，只回存在与否。
            return exists(arguments[3]);
        }

        /* ---------------------- /api/rooms/join ----------------------- */
        if (arguments.length == 4 && "join".equals(arguments[3])) {
            return joinRoom(body);
        }
        // 兜底：有人把 roomId 也塞进路径了（/api/rooms/{id}/join），照样能进
        if (arguments.length == 5 && "join".equals(arguments[4])) {
            return joinRoom(body);
        }

        if (arguments.length < 4) {
            return json(fail("接口不存在"));
        }

        String roomId = arguments[3];

        /* ------------------- /api/rooms/{id}/exists ------------------- */
        if (arguments.length == 5 && "exists".equals(arguments[4])) {
            return exists(roomId);
        }

        /* ------------------- /api/rooms/{id}/{op} -------------------- */
        if (arguments.length == 5) {
            String op = arguments[4];
            if ("state".equals(op)) {
                return state(roomId, first(query, "token"), first(query, "ticket"),
                    first(query, "since"));
            }
            if ("start".equals(op)) {
                return start(roomId, body);
            }
            if ("ready".equals(op)) {
                return ready(roomId, body);
            }
            if ("addAi".equals(op)) {
                return addAi(roomId, body);
            }
            if ("roll".equals(op)) {
                return roll(roomId, body);
            }
            if ("next".equals(op)) {
                return next(roomId, body);
            }
            if ("loan".equals(op)) {
                return loan(roomId, body);
            }
            if ("adStart".equals(op)) {
                return startLoanAd(roomId, body);
            }
            // BUG-051：托管中的人点一下就把座位收回去（前端点「托管中」那个角标走这里）
            if ("reclaim".equals(op)) {
                return reclaimSeat(roomId, body);
            }
            // 吃 / 碰 / 杠 / 扭 的按钮摆着没人点，前端到点直接把这一座交给电脑
            if ("manage".equals(op)) {
                return manageSeat(roomId, body);
            }
            if ("leave".equals(op)) {
                return leave(roomId, body);
            }
            // 房主踢人：房主踢掉任意玩家（包括 AI），被踢者牌局中转 AI 托管、等待中直接移除
            if ("kick".equals(op)) {
                return kick(roomId, body);
            }
            if ("action".equals(op)) {
                return action(roomId, body);
            }
            if ("chat".equals(op)) {
                if ("POST".equals(method)) {
                    return postChat(roomId, body);
                }
                return getChat(roomId, first(query, "token"), first(query, "ticket"), first(query, "since"));
            }
        }

        return json(fail("接口不存在"));
    }

    /**
     * 把请求体 JSON 解析成指定类型。

     * @param body 请求体原文
     * @param type 目标类型
     * @param <T>  目标类型
     * @return 解析结果；body 为空时返回 null
     * @throws ApiException 格式不对时抛「参数格式错误」
     */
    private <T> T parse(String body, Class<T> type) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            return gson.fromJson(body, type);
        } catch (Exception exception) {
            throw new ApiException("参数格式错误");
        }
    }

    /* ================================================================== */
    /* 业务                                                                */
    /* ================================================================== */

    /**
     * 建房：按请求体里的房间名 / 昵称 / 规则建一个房间，并把建房人坐上第一个空座。
     *
     * @param body JSON 请求体（roomName、playerName、mode、settings）
     * @return 房间号、房主 token 与首帧状态
     */
    private ApiResult createRoom(String body) {
        CreateRequest req = parse(body, CreateRequest.class);
        if (req == null) {
            req = new CreateRequest();
        }
        String playerName = clean(req.playerName, "玩家");
        boolean single = "single".equalsIgnoreCase(req.mode);
        Room room = gameService.createRoom(req.roomName, playerName, req.settings, single, deviceIdentity.token());
        GamePlayer host = room.getSeats()[0] == null ? room.getSeats()[1] : room.getSeats()[0];
        if (host == null) {
            throw new ApiException("房间创建失败");
        }
        // BUG-073：房主自己的头像 / 称号 / VIP 也记上，加入者才看得见
        applyProfile(room, host, req.avatar, req.title, req.vip);
        // 之前充的分还在钱包里，坐下就上桌
        mergeWallet(room, playerName, host.getToken());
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
     * 取某座位的房间状态视图，带增量判断（`since` 没变就回 unchanged）。

     * @param room  房间
     * @param token 座位令牌
     * @return 状态视图
     */
    private Map<String, Object> state(Room room, String token) {
        // O-03：结账、认回座位、找座、标记在线、巡检托管合并成一次锁，
        // 后面的视图拼装（GameView.build）不在临界区里，别让出牌排在快照后面
        GamePlayer me = room.prepareState(token);
        if (me == null) {
            throw new ApiException("你已不在该房间中");
        }
        return GameView.build(room, me);
    }

    /**
     * 房号存不存在。只回一个布尔，房名 / 人数 / 开局状态一律不给。

     * @param roomId 房号
     * @return {exists: true|false}
     */
    private ApiResult exists(String roomId) {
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
     * 开局（发牌定庄）。前端现在不直接调，改由「四家都准备」自动触发。

     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 开局后的状态
     */
    private ApiResult start(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        // BUG-108：开局会改房间状态（发牌、定庄、所有人进 PLAYING），光有 token 不够。
        // 前端已经不再直接调 /start（改由 ready 四家齐自动开局），这里加验票不影响现有流程。
        checkSeat(room, token, req == null ? null : req.ticket);
        String err = room.start(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /** 等待房间里点「准备」：四家都准备好就自动开局 */
    private ApiResult ready(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        // BUG-108：会改房间状态的接口统一验票。以前这块只认 token，同网段抓到 token
        // 就能替别人准备 / 加电脑 / 开下一局。
        checkSeat(room, token, req == null ? null : req.ticket);
        String err = room.ready(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * 往空位补一个电脑玩家。

     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 补位后的状态
     */
    private ApiResult addAi(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        checkSeat(room, token, req == null ? null : req.ticket);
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
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /** 玩家点「投骰子」：开局摇骰这一步等真人点了才滚骰子 */
    private ApiResult roll(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        // BUG-108：托管中座位 token 已是 ai-*，这里用宽松验票（认 reclaimToken 上的票）
        if (!room.checkTicketLoose(token, req == null ? null : req.ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
        // BUG-051：托管中被摇醒了，点一下骰子就把座位收回
        room.reclaim(token, true);
        String err = room.rollDice(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * 本局结束后的「再来一局」：清桌面、回到等待，或直接开下一手。

     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 推进后的状态
     */
    private ApiResult next(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        checkSeat(room, token, req == null ? null : req.ticket);
        String err = room.nextHand(token);
        if (err != null) {
            throw new ApiException(err);
        }
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * 借分：拿看完广告的那张票换分，够开局就把牌局推起来。

     * @param roomId 房号
     * @param body   请求体（token + 广告票）
     * @return 借完分后的状态
     */
    private ApiResult loan(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        String err = room.loan(token, req == null ? null : req.ticket);
        if (err != null) {
            throw new ApiException(err);
        }
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * 吃 / 碰 / 杠 / 扭 这些按钮摆出来以后一直没人点 —— 客户端到点调这里，
     * 把这一座交给电脑接着打，另外三家不用干等。
     *
     * <p>和 {@link #reclaimSeat} 是一对：托管之后玩家点一下「托管中」的胶囊就收回来。
     * 已经转成电脑了也不报错，直接把最新状态给他。
     */
    private ApiResult manageSeat(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        if (token == null || token.trim().isEmpty()) {
            throw new ApiException("缺少令牌");
        }
        // BUG-108：托管之后 token 变成 ai-*，宽松验票认 reclaimToken 那张票
        if (!room.checkTicketLoose(token, req == null ? null : req.ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
        room.manageByToken(token, "按钮摆着没点");
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * BUG-051：托管中的人主动点「托管中」那个角标，把座位收回来。
     * <p>只认原设备 token（掉线转电脑后座位 token 已是 ai-*）。
     */
    private ApiResult reclaimSeat(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        if (token == null || token.trim().isEmpty()) {
            throw new ApiException("缺少令牌");
        }
        // BUG-108：同上，托管座位用宽松验票
        if (!room.checkTicketLoose(token, req == null ? null : req.ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
        // 收不回来（本来就不是托管）也不报错：直接把最新状态给他
        room.reclaim(token, true);
        return broadcast(json(ok(state(room, token))), roomId);
    }

    /**
     * 开始看借分广告：领一张票。
     *
     * <p>票记在服务端，看满 30 秒才允许换分；前端切后台、刷新页面都绕不过这张票。
     */
    private ApiResult startLoanAd(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.require(roomId);
        // BUG-108：借分票据等同于「凭票可以换分」，比开局还敏感，必须验票
        checkSeat(room, token, req == null ? null : req.ticket);
        Room.LoanAdTicket ticket = room.startLoanAd(token);
        if (ticket.error != null) {
            throw new ApiException(ticket.error);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("ticket", ticket.ticket);
        data.put("seconds", ticket.seconds);
        return json(ok(data));
    }

    /* ================================================================== */
    /* 钱包                                                                */
    /* ================================================================== */

    /**
     * 查当前分数。
     *
     * <p>在牌局里以座位分为准（充完能当场看见），不在牌局里就报钱包余额。
     *
     * @param playerName 昵称，钱包按名字记账
     * @param roomId     房间号，可为空
     * @param token      座位凭据，可为空
     * @return {playerName, balance, rate, minYuan, maxYuan}
     */
    /* ---------------------------- 连连看 ---------------------------- */

    /**
     * 今日连连看计分次数：进小游戏时问一次，用来写「今日计分 x/3」。
     *
     * @param playerName 昵称，次数按名字记
     * @return {playerName, reward, dailyLimit, playedToday, remaining}
     */
    /**
     * 领一张开局票据（BUG-026）：每局开始先来这一下，结算上报时原样带回去。
     *
     * <p>票只认最近一张、只核销一次，所以「连点三次上报」拿不到三次奖励。
     *
     * @param body {playerName}
     * @return {playerName, ticket, minSeconds, minPairs}
     */
    private ApiResult linkStart(String body) {
        LinkStartRequest req = parse(body, LinkStartRequest.class);
        String name = WalletStore.cleanName(req == null ? null : req.playerName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("ticket", linkStore.issueTicket(name));
        data.put("minSeconds", LinkGameStore.MIN_MS / 1000);
        data.put("minPairs", 20);
        return json(ok(data));
    }

    /**
     * 连连看休息局的今日状态：还能领几次、每次多少分。

     * @param playerName 玩家昵称
     * @return {remain, reward, playedToday …}
     */
    private ApiResult linkStatus(String playerName) {
        String name = WalletStore.cleanName(playerName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("reward", LinkGameStore.REWARD);
        data.put("dailyLimit", LinkGameStore.DAILY_LIMIT);
        data.put("playedToday", linkStore.played(name));
        data.put("remaining", linkStore.remaining(name));
        return json(ok(data));
    }

    /**
     * 上报连连看一局：有没有分只看「今天打了第几局」，跟局内消了多少对无关。
     *
     * <p>到账的分进钱包（待上桌余额），跟充值同一本账：首页立刻能看到，
     * 下次坐进牌桌时由 {@code mergeWallet} 带上桌。
     *
     * @param body {playerName, pairs, cleared, durationMs}
     * @return {playerName, pairs, cleared, awarded, balance, playedToday, remaining, dailyLimit, message}
     */
    private ApiResult linkReport(String body) {
        LinkReportRequest req = parse(body, LinkReportRequest.class);
        if (req == null) {
            throw new ApiException("请上报本局成绩");
        }
        String name = WalletStore.cleanName(req.playerName);
        // 上报的消对数只作记录：夹到 0~50 之间，别让它把界面撑坏
        int pairs = req.pairs == null ? 0 : Math.max(0, Math.min(50, req.pairs));
        // 高风险环境（root / 调试器 / 注入框架）只关加分口子：局照玩，奖励不给，
        // 当天次数也不扣，免得「环境问题」白白吃掉玩家的三次机会
        List<String> risk = EnvGuard.get(context).reasons();
        int awarded = 0;
        // BUG-026：以前只数「今天第几局」，脚本连调三次 /link/report 就把奖励领完了。
        // 光加「20 对 + 45 秒」还不行——这两样都是前端自己报的，凑得出来。
        // 现在再加一道服务端签发的局票据：开局领票、上报核销一次，时长也按签发时刻自己算。
        long age = linkStore.ticketAgeMs();
        String reject = null;
        if (risk.isEmpty()) {
            if (req.ticket == null || req.ticket.isEmpty()) {
                reject = "这一局没有开局票据，不计次数（回游戏里重新开一局）";
            } else if (age < 0) {
                reject = "开局票据已经用掉了，这局不计次数";
            } else if (age < LinkGameStore.MIN_MS) {
                reject = "这局不到 " + (LinkGameStore.MIN_MS / 1000) + " 秒，不算次数";
            } else if (pairs < 20) {
                reject = "消对数不足 20 对，这局不算次数";
            } else if (!linkStore.consumeTicket(name, req.ticket)) {
                reject = "开局票据对不上，这局不算次数";
            } else {
                awarded = linkStore.report(name);
                if (awarded > 0) {
                    walletStore.recharge(localLedgerKey(), awarded);
                }
            }
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("pairs", pairs);
        data.put("cleared", req.cleared != null && req.cleared);
        data.put("awarded", awarded);
        data.put("balance", archivedBalance(localLedgerKey()));
        data.put("playedToday", linkStore.played(name));
        data.put("remaining", linkStore.remaining(name));
        data.put("dailyLimit", LinkGameStore.DAILY_LIMIT);
        data.put("risk", !risk.isEmpty());
        data.put("message", !risk.isEmpty()
                ? "当前设备环境存在风险（" + joinReasons(risk) + "），本局不计分，次数也不扣"
                : reject != null
                ? reject
                : awarded > 0
                ? "本局 +" + awarded + " 分已到账"
                : "今天 " + LinkGameStore.DAILY_LIMIT + " 局计分已经打满，这局不加分");
        return json(ok(data));
    }

    /**
     * 数据安全状态：存档有没有被改过、设备环境有没有风险。
     *
     * <p>设置页拿这个提示玩家「数据异常」或「计分奖励已关闭」。
     *
     * @return {tampered,lastTamperAt,tamperCount,writeFailed,lastWriteFailAt,writeFailNote,highRisk,reasons,message}
     */
    private ApiResult securityStatus() {
        return securityStatus(0);
    }

    /**
     * 同上，多带一个「本次刚关掉几条」的计数（BUG-060 的 ack 接口用）
     *
     * @param cleared 刚标成已恢复的条数
     * @return 同 {@link #securityStatus()}
     */
    private ApiResult securityStatus(int cleared) {
        File dir = context.getFilesDir();
        List<String> logs = TamperLog.read(dir);
        // BUG-058：存档没写进去（Keystore 异常、磁盘满）以前是静默的，玩家只会觉得「分丢了」。
        // 走独立通道读出来，跟「被改过」分开提示——两者处理方式完全不同。
        // BUG-060：只取「还没恢复」的那些，写成功过一次就不再报，否则一次瞬时失败会永久误报
        List<String> writeErrors = ArchiveHealth.outstandingFailures(dir);
        List<String> reasons = EnvGuard.get(context).reasons();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("tampered", !logs.isEmpty());
        data.put("lastTamperAt", logs.isEmpty() ? "" : TamperLog.lastTime(dir));
        data.put("tamperCount", logs.size());
        data.put("writeFailed", !writeErrors.isEmpty());
        data.put("lastWriteFailAt", writeErrors.isEmpty() ? "" : ArchiveHealth.lastTime(dir));
        data.put("writeFailNote", writeErrors.isEmpty() ? "" : ArchiveHealth.lastReason(dir));
        data.put("cleared", cleared);
        data.put("highRisk", !reasons.isEmpty());
        data.put("reasons", reasons);
        // OO-08：账目自检 —— 托管差额的实际账与影子账必须相等，不等就是账面被改过/裁过
        int ledgerDiff = 0;
        if (gameService != null && gameService.scoreArchive() != null) {
            ledgerDiff = gameService.scoreArchive()
                    .auditTwoBook(Room.MANAGED_POOL_KEY, Room.MANAGED_RAW_KEY);
        }
        data.put("ledgerDiff", ledgerDiff);
        data.put("ledgerOk", ledgerDiff == 0);
        if (ledgerDiff != 0) {
            data.put("message", "账本异常：托管差额两本账差 " + ledgerDiff
                    + " 分，账目可能被改动或裁掉，已留运行日志");
        } else if (!logs.isEmpty()) {
            data.put("message", "数据异常：" + TamperLog.lastTime(dir) + " 检测到存档被改动，已回滚到上一次正常值");
        } else if (!writeErrors.isEmpty()) {
            data.put("message", "存档写入失败：" + ArchiveHealth.lastTime(dir) + " "
                    + ArchiveHealth.lastReason(dir) + "；请检查存储空间，或重启后再打一局确认分数");
        } else if (!reasons.isEmpty()) {
            data.put("message", "设备环境异常（" + joinReasons(reasons) + "），计分奖励已关闭");
        } else {
            data.put("message", "数据正常");
        }
        return json(ok(data));
    }

    /**
     * 设置页「知道了」：把还没恢复的写入失败标成已恢复（BUG-060）。
     *
     * <p>为什么需要这个入口：{@link ArchiveHealth#markHealthy} 只管「写成功过一次」，
     * 但玩家可能早就卸了那个出问题的功能（比如再没打过连连看），
     * 那份存档的失败标记就永远挂着，设置页就一直报「分数可能丢失」。
     * 给他一个能自己关掉的办法，比让他删 App 数据讲道理。
     *
     * <p>只改状态不删历史：客服回查「那天到底丢没丢分」还看得见。
     *
     * @return 同 {@link #securityStatus()}，前端直接拿去重绘
     */
    private ApiResult ackWriteErrors() {
        int cleared = ArchiveHealth.ackAll(context.getFilesDir());
        // 直接回一份新状态，前端拿到就重绘；cleared 顺带回给排查用
        return securityStatus(cleared);
    }

    /**
     * 把命中项拼成一句话，给前端直接展示
     */
    private String joinReasons(List<String> reasons) {
        StringBuilder sb = new StringBuilder();
        for (String reasonText : reasons) {
            if (sb.length() > 0) {
                sb.append("、");
            }
            sb.append(reasonText);
        }
        return sb.toString();
    }

    /**
     * 钱包页要的那一份：余额、充值档、身份名、VIP 等级。

     * @param playerName 玩家昵称
     * @param roomId     所在房号，可为空
     * @param token      座位令牌，可为空
     * @return 钱包信息
     */
    private ApiResult walletInfo(String playerName, String roomId, String token) {
        String name = WalletStore.cleanName(playerName);
        int seat = seatBalance(roomId, token);
        // 房间没了（关过 App、散过场）不能退回开局分：先看本机账本记的上一场
        int balance = seat >= 0 ? seat : archivedBalance(ledgerKeyOf(token));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", name);
        data.put("balance", balance);
        data.put("rate", POINTS_PER_YUAN);
        data.put("minYuan", MIN_YUAN);
        data.put("maxYuan", MAX_YUAN);
        return json(ok(data));
    }

    /**
     * 支付配置：前端据此决定「去支付」能不能点、要不要提示联系管理员。
     *
     * @return {enabled, channels, adminConfirm, rate, minYuan, maxYuan}
     */
    private ApiResult payConfig() {
        List<Map<String, Object>> channels = new ArrayList<>();
        channels.add(channelInfo(PayConfig.CHANNEL_WECHAT, "微信支付"));
        channels.add(channelInfo(PayConfig.CHANNEL_ALIPAY, "支付宝"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("enabled", PayConfig.ENABLED);
        data.put("channels", channels);
        // BUG-004：人工确认到账的入口已下线，口令不可能再编进 APK
        data.put("adminConfirm", false);
        data.put("rate", POINTS_PER_YUAN);
        data.put("minYuan", MIN_YUAN);
        data.put("maxYuan", MAX_YUAN);
        // BUG-034：档位表由服务端下发给前端，别两边各写一份
        data.put("tiers", tiersJson());
        return json(ok(data));
    }

    /**
     * 充值档位表：{yuan, points} 列表，前端照它画按钮（BUG-034）。
     *
     * @return 四个固定档
     */
    private List<Map<String, Object>> tiersJson() {
        List<Map<String, Object>> list = new ArrayList<>();
        for (int tierYuan : PAY_TIERS) {
            Map<String, Object> tierMap = new LinkedHashMap<>();
            tierMap.put("yuan", tierYuan);
            tierMap.put("points", pointsFor(tierYuan));
            list.add(tierMap);
        }
        return list;
    }

    /**
     * 渠道信息：带一个 ready，前端据此给按钮加「未开通」提示。
     *
     * @param id   渠道标识
     * @param name 渠道名
     * @return {id, name, ready}
     */
    private Map<String, Object> channelInfo(String id, String name) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("id", id);
        info.put("name", name);
        info.put("ready", PayConfig.channelReady(id));
        return info;
    }

    /**
     * 下单：生成一张待支付订单，钱到之前不加分。
     *
     * <p>金额、渠道、折算好的分数都存进订单，确认到账时照单加分，不再信外部参数。
     *
     * @param body 下单请求体
     * @return {orderNo, yuan, points, channel, status, payReady, message}
     */
    private ApiResult createPayOrder(String body) {
        PayOrderRequest req = parse(body, PayOrderRequest.class);
        if (req == null) {
            throw new ApiException("请填写充值信息");
        }
        String channel = req.channel == null ? "" : req.channel.trim();
        if (!PayConfig.CHANNEL_WECHAT.equals(channel) && !PayConfig.CHANNEL_ALIPAY.equals(channel)) {
            throw new ApiException("请选择微信或支付宝");
        }
        int yuan = req.yuan == null ? 0 : req.yuan;
        if (yuan < MIN_YUAN) {
            throw new ApiException("充值金额至少 " + MIN_YUAN + " 元");
        }
        if (yuan > MAX_YUAN) {
            throw new ApiException("单笔最多 " + MAX_YUAN + " 元");
        }
        // BUG-033：金额以前只卡上下限，7 元、13 元这种都能下单，
        // 赠点按档次算，等于能用零钱凑出高档的赠送比例。只收固定档。
        boolean tier = false;
        for (int tierYuan : PAY_TIERS) {
            if (tierYuan == yuan) {
                tier = true;
                break;
            }
        }
        if (!tier) {
            throw new ApiException("充值档位只有 6 / 30 / 68 / 198 元");
        }
        String name = WalletStore.cleanName(req.playerName);

        PayOrder order = new PayOrder();
        order.orderNo = newOrderNo();
        order.playerName = name;
        order.roomId = req.roomId;
        order.token = req.token;
        order.channel = channel;
        order.amountFen = yuan * 100L;
        order.points = pointsFor(yuan);
        order.status = PayOrder.STATUS_PENDING;
        order.createdAt = System.currentTimeMillis();
        orderStore.create(order);

        boolean ready = PayConfig.channelReady(channel);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.orderNo);
        data.put("yuan", yuan);
        data.put("points", order.points);
        data.put("channel", channel);
        data.put("status", order.status);
        data.put("payReady", ready);
        data.put("message", ready
                ? "请在弹出的收银台完成支付，到账后自动加分"
                : "支付通道还没开通：请联系管理员转账，并把订单号 " + order.orderNo + " 一起发给他");
        return json(ok(data));
    }

    /**
     * 查订单状态：付完款前台轮询这里，看到 PAID 才刷新分数。
     *
     * @param orderNo    订单号
     * @param playerName 玩家昵称，必须是下单人自己
     * @return {orderNo, status, points, yuan, balance, paidAt}
     */
    private ApiResult queryPayOrder(String orderNo, String playerName) {
        String name = WalletStore.cleanName(playerName);
        PayOrder order = orderStore.find(orderNo);
        if (order == null || !name.equals(order.playerName)) {
            throw new ApiException("订单不存在");
        }
        // 轮询回来的是「总积分」，不是钱包里那一截：在牌局里就报座位分
        int seat = seatBalance(order.roomId, order.token);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("orderNo", order.orderNo);
        data.put("status", order.status);
        data.put("points", order.points);
        data.put("yuan", order.yuanText());
        data.put("paidAt", order.paidAt);
        data.put("balance", seat >= 0 ? seat : archivedBalance(ledgerKeyOf(order.token)));
        return json(ok(data));
    }

    /**
     * 往本机账本里记一笔分。
     *
     * <p>BUG-056：账本按设备 token 记账（{@link LedgerKey}），昵称只是显示名。
     *
     * @param ledgerKey 账本键
     * @param score     要记的分
     */
    private void archiveScore(String ledgerKey, int score) {
        ScoreArchive archive = gameService.scoreArchive();
        if (archive != null) {
            archive.put(ledgerKey, score);
        }
    }

    /**
     * 生成订单号：M + 年月日时分秒 + 4 位随机数。
     *
     * <p>不用 UUID：玩家打电话报单号时得能念得出来，也看得出是哪天下的单。
     *
     * @return 订单号
     */
    private String newOrderNo() {
        String stamp = new SimpleDateFormat(ORDER_TIME, Locale.CHINA).format(new Date());
        int salt = ThreadLocalRandom.current().nextInt(1000, 10000);
        return "M" + stamp + salt;
    }

    /**
     * 改名：只换显示名，积分和档案都按设备 token 认，分一个都不用动。
     *
     * <p>2026-12-10 爸爸口径：档案、战绩、积分统一按设备 token，昵称只是给人看的。
     * 所以改名要做三件事：档案里记下新名字、充值订单上的名字一起换（VIP 是充值算的）、
     * 把老存档（按昵称存的）搬进 token 键下。分本身跟 token 走，碰都不用碰。
     *
     * @param body {from, to}
     * @return {playerName, balance}
     */
    private ApiResult renameWallet(String body) {
        RenameRequest request = parse(body, RenameRequest.class);
        if (request == null || request.from == null || request.to == null
                || request.from.trim().isEmpty() || request.to.trim().isEmpty()) {
            throw new ApiException("改名要把新旧昵称都带上");
        }
        String oldName = WalletStore.cleanName(request.from);
        String newName = WalletStore.cleanName(request.to);
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = LocalStore.readJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：改名时顺手搬进 token 键下，别让档案留在旧名字那一格里
            myProfile = copyProfileEntry(allProfiles.get(oldName));
        }
        myProfile.put("name", newName);
        allProfiles.put(profileKey, myProfile);
        localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), "玩家档案");
        orderStore.renamePlayer(oldName, newName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", newName);
        data.put("balance", archivedBalance(profileKey));
        return json(ok(data));
    }

    /**
     * 换手机第一步：旧手机生成一张移机码，把「昵称 + 积分 + 称号 + 历史最高分」签名压成短码。
     *
     * <p>2026-12-10 爸爸口径：换机用二维码，扫一下就过去；只带积分、昵称、称号这些要紧的，
     * 战绩留在旧手机。码里带 HMAC 签名，手改一个字就解不出来。
     *
     * @param playerName 昵称（只做显示，新机可以改）
     * @return {code, name, score, peak, title, message}
     */
    private ApiResult exportMigrate(String playerName) {
        String ledgerKey = localLedgerKey();
        int score = archivedBalance(ledgerKey);
        String name = WalletStore.cleanName(playerName);
        Map<String, Object> myProfile = readProfileEntry(ledgerKey);
        int peak = myProfile.get("peak") instanceof Number
                ? ((Number) myProfile.get("peak")).intValue() : score;
        String title = myProfile.get("title") == null ? "" : String.valueOf(myProfile.get("title"));
        String code = MigrateCode.encode(name, score, System.currentTimeMillis(), peak, title);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("code", code);
        data.put("name", name);
        data.put("score", score);
        data.put("peak", peak);
        data.put("title", title);
        data.put("message", "把这张二维码给新手机扫一下（" + (MigrateCode.TTL_MS / 86400000) + " 天内有效）");
        return json(ok(data));
    }

    /**
     * 换手机第二步：新手机扫到旧机那张码，把积分、昵称、称号、历史最高分写进本机。
     *
     * <p>积分只往高里取（{@code max(本机, 码里)}）：迁入是来救分的，不该把新机上已有的分改小。
     * 钱包里「充了还没上桌」的余额不参与——那是另一笔账，跟着本机走。
     *
     * @param body {code}
     * @return {name, score, peak, title, balance, message}
     */
    private ApiResult importMigrate(String body) {
        Map<?, ?> requestMap = parse(body, Map.class);
        String code = requestMap == null || requestMap.get("code") == null
                ? null : String.valueOf(requestMap.get("code"));
        MigrateCode.Payload payload = MigrateCode.decode(code, System.currentTimeMillis());
        if (payload == null) {
            throw new ApiException("移机码不对或已经过期，请让旧手机重新生成一张");
        }
        String ledgerKey = localLedgerKey();
        ScoreArchive archive = gameService.scoreArchive();
        int archived = archive == null ? -1 : archive.peek(ledgerKey);
        int base = archived >= 0 ? archived : WalletStore.OPENING_SCORE;
        boolean taken = archive != null && payload.score > base;
        if (taken) {
            archiveScore(ledgerKey, payload.score);
        }
        // 昵称 / 称号 / 历史最高分跟着进本机档案；档案键是设备 token，昵称只做显示
        Map<String, Object> allProfiles = LocalStore.readJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(ledgerKey));
        myProfile.put("name", payload.name);
        if (!payload.title.isEmpty()) {
            myProfile.put("title", payload.title);
        }
        myProfile.put("peak", Math.max(payload.peak, payload.score));
        allProfiles.put(ledgerKey, myProfile);
        localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), "玩家档案");
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", payload.name);
        data.put("score", payload.score);
        data.put("peak", Math.max(payload.peak, payload.score));
        data.put("title", payload.title);
        data.put("balance", archivedBalance(ledgerKey));
        data.put("message", taken
                ? "已从旧手机迁入 " + payload.score + " 分，昵称和称号也一起带过来了"
                : "旧手机那笔分不比本机多，保持本机 " + base + " 分不变；昵称和称号已带过来");
        return json(ok(data));
    }

    /**
     * 本机玩家的账本键：这台手机的设备 token。
     *
     * <p>首页、充值、改名、档案这些接口都是本机 WebView 自己调的，
     * 服务端和调用方是同一台机器，直接用 {@code DeviceIdentity} 的 token 就对了。
     *
     * @return 账本键
     */
    private String localLedgerKey() {
        return LedgerKey.ofDevice(deviceIdentity.token());
    }

    /**
     * 请求方（或订单）带来的 token → 账本键；没 token 就按本机算。
     *
     * <p>联机时别的手机把状态打到房主这台机上，请求里带的是那台自己的设备 token，
     * 不能拿房主的身份去查别人的分。
     *
     * @param token 设备/座位 token，可为 null；给不出来时按本机身份算
     * @return 账本键
     */
    private String ledgerKeyOf(String token) {
        String byToken = LedgerKey.ofDevice(token);
        return byToken != null ? byToken : localLedgerKey();
    }

    /**
     * 玩家的总积分 = 账本里的分（下桌时剩的）+ 钱包余额（充了还没上桌的）。
     *
     * <p>只有这一处合成，首页、充值弹窗、支付轮询都调它，局内显示的座位分也是同一笔：
     * 入座时 {@code Room.addHuman} 从账本里读分、{@code mergeWallet} 把钱包余额带上去，
     * 退房时再把座位分写回账本。三个数始终是同一个数。
     *
     * <p>账本没记过（第一次打开 App）才按开局分 {@link WalletStore#OPENING_SCORE} 打底，
     * 这样首页不会显示 0，也不会像以前那样把开局分和余额重复相加。
     *
     * @param ledgerKey 账本键（{@link LedgerKey}）
     * @return 首页和充值弹窗上显示的分
     */
    private int archivedBalance(String ledgerKey) {
        ScoreArchive archive = gameService.scoreArchive();
        int archived = archive == null ? -1 : archive.peek(ledgerKey);
        // 跟 ScoreArchive.restore 一个规矩：只有「压根没记过账」（-1）才按开局分打底。
        // 记过 0 分就是 0：原来 0 分也回落到 20，玩家一发现「输光退出重进又满血」，
        // 看广告借分那条路就白搭了
        int base = archived >= 0 ? archived : WalletStore.OPENING_SCORE;
        return base + walletStore.balance(ledgerKey);
    }

    /**
     * 座位分数：房间还在、凭据也对得上才返回，否则给 -1 表示「不在牌局里」。
     *
     * @param roomId 房间号
     * @param token  座位凭据
     * @return 座位分，或 -1
     */
    private int seatBalance(String roomId, String token) {
        Room room = gameService.find(roomId);
        if (room == null) {
            return -1;
        }
        GamePlayer player = room.findByToken(token);
        return player == null ? -1 : player.getTotalScore();
    }

    /**
     * 坐进牌桌时把钱包里的分数带上去：取出来就清零，同一笔钱只上一次桌。
     *
     * <p>钱包只认设备 token（用户口径：凡是跟积分挂钩的地方都不许按昵称算）。
     * 没有 token 的请求取不出钱包——宁可不带分，也不能拿别人的昵称去把分领走。
     *
     * @param room       刚创建或刚加入的房间
     * @param playerName 昵称（只用于日志，不参与记账）
     * @param token      座位凭据
     */
    private void mergeWallet(Room room, String playerName, String token) {
        String key = LedgerKey.ofDevice(token);
        if (key == null) {
            Log.w(TAG, "没有设备 token，跳过带分进房：" + playerName);
            return;
        }
        int bonus = walletStore.take(key);
        if (bonus <= 0) {
            return;
        }
        room.addScore(token, bonus, "带分进房");
    }

    /**
     * 本人离开房间：等待中直接清座，牌局中按中途退出扣分。

     * @param roomId 房号
     * @param body   请求体（token + 会话票）
     * @return 离开结果
     */
    private ApiResult leave(String roomId, String body) {
        TokenRequest req = parse(body, TokenRequest.class);
        String token = req == null ? null : req.token;
        Room room = gameService.find(roomId);
        // O-06：退出也要验票——不然拿别人 token 就能把人从牌桌上踹下来（未打完还要扣分）
        if (room != null && room.findByToken(token) != null) {
            checkSeat(room, token, req == null ? null : req.ticket);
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
     * <p>
     * 规则（BUG-046 按产品口径收紧）：
     * - 只在**摇骰子开局之前**能踢：等待房间里、或上一局已结算还没开下一局；
     * - 牌局一旦开打就不能踢人，被踢者牌都在手上了，一踢就转电脑、桌面分跟账本对不上；
     * - 想走只能本人点退出，未打完的退出按 {@link Room#QUIT_PENALTY} 扣分；
     * - 房主踢自己 = leave；
     * - 最后一个真人自行退出 → 整间散场，散场前按荒庄结一次（{@link Room#close()}）。
     *
     * @param roomId 房间号
     * @param body   {token: 房主token, targetSeat: 被踢者座位号}（旧的 targetToken 仍兼容）
     */
    private ApiResult kick(String roomId, String body) {
        Map<?, ?> map = parse(body, Map.class);
        String token = map == null || map.get("token") == null ? null : String.valueOf(map.get("token"));
        String target = map == null || map.get("targetToken") == null ? null : String.valueOf(map.get("targetToken"));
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
        // 同网段抓到房主 token 就能把人踹下桌。body 是裸 Map，票从 m 里取。
        checkSeat(room, token, map == null || map.get("ticket") == null ? null : String.valueOf(map.get("ticket")));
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

    /**
     * 打牌动作：出牌 / 吃 / 碰 / 杠 / 胡 / 摇混，统一从这里进。

     * @param roomId 房号
     * @param body   请求体（token + 会话票 + 动作 + 序号）
     * @return 动作后的状态
     */
    private ApiResult action(String roomId, String body) {
        ActionRequest req = parse(body, ActionRequest.class);
        Room room = gameService.require(roomId);
        if (req == null || req.type == null) {
            throw new ApiException("参数错误");
        }
        Action action = new Action(parseType(req.type));
        if (req.tileId != null) {
            action.setTileId(req.tileId);
        }
        if (req.tileCode != null) {
            action.setTileCode(req.tileCode);
        }
        if (req.chiIndex != null) {
            action.setChiIndex(req.chiIndex);
        }
        // BUG-051 / BUG-070：人一动手，托管的座位立刻还给他（这一手算他自己的）
        room.reclaim(req.token, true);
        // O-06：光有 token 不动这一座，还得带上入座时发的那张票
        checkSeat(room, req.token, req.ticket);
        int seq = req.seq == null ? 0 : req.seq;
        if (room.isReplayAction(req.token, seq)) {
            // O-07：同一个 seq 又来了一遍（上一次其实已经执行，只是回包丢了）。
            // 不再执行，直接把当前快照回给他，前端看到的就是「打出去了」。
            Log.i(TAG, "重复动作，直接回快照：room=" + roomId + " seq=" + seq);
            return broadcast(json(ok(state(room, req.token))), roomId);
        }
        if (tooManyActions(req.token)) {
            throw new ApiException("操作太频繁，缓一下再点");
        }
        String err = room.act(req.token, action);
        if (err != null) {
            throw new ApiException(err);
        }
        room.markActionSeq(req.token, seq);
        return broadcast(json(ok(state(room, req.token))), roomId);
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
    private ApiResult state(String roomId, String token, String ticket, String since) {
        Room room = gameService.require(roomId);
        // 掉线被转电脑的座位先按原 token 认回来，再验票——不然「人回来了却打不开牌桌」
        room.reclaim(token, false);
        checkSeat(room, token, ticket);
        Map<String, Object> view = state(room, token);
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

    /**
     * 验座：这一座在不在、票对不对。
     *
     * @param room   房间
     * @param token  座位凭据
     * @param ticket 会话票据
     */
    private void checkSeat(Room room, String token, String ticket) {
        if (room.findByToken(token) == null) {
            throw new ApiException("你已不在该房间中");
        }
        if (!room.checkTicket(token, ticket)) {
            throw new ApiException("会话已过期，请重新进房");
        }
    }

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

    /* ================================================================== */
    /* 工具                                                                */
    /* ================================================================== */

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

    /**
     * 昵称兜底：去空白、截 8 个字，空的就用默认名。

     * @param name     原始昵称
     * @param fallback 兜底名字
     * @return 能上桌的名字
     */
    private String clean(String name, String fallback) {
        if (name == null || name.trim().isEmpty()) {
            return fallback;
        }
        // 跟钱包、账本同一套规则（最多 8 个字符，BUG-052 从 5 字放宽）；三处各写一份就会把同一个人记成两本账
        return WalletStore.cleanName(name);
    }

    /**
     * 取查询串里某个键的第一个值。

     * @param query 查询串参数表
     * @param key   参数名
     * @return 第一个值，没有就返回 null
     */
    private static String first(Map<String, List<String>> query, String key) {
        if (query == null) {
            return null;
        }
        List<String> list = query.get(key);
        return list == null || list.isEmpty() ? null : list.get(0);
    }

    /* ================================================================== */
    /* 图片套系                                                            */
    /* ================================================================== */

    /**
     * 图片套系清单：扫 assets/images/skins，扫出几套返回几套。
     *
     * <p>实现见 {@link SkinCatalog}，这里只负责把清单包成响应体。
     *
     * @return {@code {success, data:[{id, name, bg, desk, face, back, layers}]}}
     */
    private ApiResult skinSets() {
        return json(ok(skinCatalog.list()));
    }

    /**
     * 皮肤缩略图：实现见 {@link SkinCatalog#thumbFile(String)}，
     * 保留这个方法是因为 LocalServer 按文件名找缩略图，走这里最顺。
     *
     * @param name assets/images/skins 下的纯文件名，不含路径
     * @return 生成好的 JPEG；文件名不合法、图读不出来时返回 null
     */
    public File skinThumbFile(String name) {
        return skinCatalog.thumbFile(name);
    }





    /* ================================================================== */
    /* 本机设置存档                                                        */
    /* ================================================================== */




















    /* ================================================================== */
    /* 玩家档案：头像 / 称号 / VIP / 身份                                   */
    /* ================================================================== */

    /**
     * 玩家档案存档：按设备 token 分别记。
     *
     * <p>2026-12-10 爸爸口径：档案、战绩、积分统一按设备 token 认，昵称只是显示名。
     * 同名不同机不会串档案，同一台手机改名也不会另起一份。
     *
     * @return 档案文件
     */
    private File profileFile() {
        return new File(context.getFilesDir(), "local-profile.json");
    }

    /**
     * 把存档里的一节拷成可写的副本。
     *
     * @param rawEntry 存档里读到的那一节，可能是 null / 不是 Map
     * @return 可写的档案副本，永不为 null
     */
    private Map<String, Object> copyProfileEntry(Object rawEntry) {
        Map<String, Object> entry = new LinkedHashMap<>();
        if (rawEntry instanceof Map) {
            for (Map.Entry<?, ?> field : ((Map<?, ?>) rawEntry).entrySet()) {
                entry.put(String.valueOf(field.getKey()), field.getValue());
            }
        }
        return entry;
    }

    /**
     * 按设备 token 读本机档案（只读，不落盘）。
     *
     * @param profileKey 档案键 = 本机设备 token
     * @return 档案副本，没有就空
     */
    private Map<String, Object> readProfileEntry(String profileKey) {
        return copyProfileEntry(LocalStore.readJson(profileFile()).get(profileKey));
    }

    /**
     * 读本机档案，并顺带算出 VIP、积分与身份。
     *
     * <p>VIP 只跟「累计实付金额」有关，充值越多等级越高，后续做专属功能也认这个口子；
     * 身份按当前积分分档，积分涨上去自动升，是纯派生值不用存。
     * <p>键一律用设备 token（2026-12-10）：老存档是按昵称存的，第一次按 token 读时搬过来。
     *
     * @param playerName 昵称（只做显示，档案里记着最新那个）
     * @return 档案
     */
    private ApiResult loadLocalProfile(String playerName) {
        String requestedName = clean(playerName, "玩家");
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = LocalStore.readJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：第一次按 token 读时搬过来，之后一律以 token 为准
            Map<String, Object> legacyProfile = copyProfileEntry(allProfiles.get(requestedName));
            if (!legacyProfile.isEmpty()) {
                myProfile = legacyProfile;
                allProfiles.put(profileKey, myProfile);
                localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), "玩家档案");
            }
        }
        int points = archivedBalance(profileKey);
        int peak = points;
        Object storedPeak = myProfile.get("peak");
        if (storedPeak instanceof Number) {
            peak = Math.max(points, ((Number) storedPeak).intValue());
        }
        if (points > (storedPeak instanceof Number ? ((Number) storedPeak).intValue() : 0)) {
            myProfile.put("peak", points);
            allProfiles.put(profileKey, myProfile);
            localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), "玩家档案");
        }
        // 名次（昵称）也从档案里取：改过名就以档案里那个为准
        String shownName = myProfile.get("name") == null
                ? requestedName : String.valueOf(myProfile.get("name"));
        long rechargeYuan = orderStore.paidYuan(shownName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", shownName);
        data.put("avatar", myProfile.get("avatar") == null ? "a1" : myProfile.get("avatar"));
        data.put("title", myProfile.get("title") == null ? "" : myProfile.get("title"));
        data.put("points", points);
        data.put("rechargeYuan", rechargeYuan);
        data.put("vip", vipLevel(rechargeYuan));
        data.put("identity", identityName(peak));
        // 设备 token 跟着档案一起返回：前端可以存一份，但服务端这份才是准的，且不可修改
        data.put("deviceToken", deviceIdentity.token());
        return json(ok(data));
    }

    /**
     * 保存档案：只覆盖带上来的字段，头像和称号可以分开改。
     *
     * <p>2026-12-10：键是设备 token，昵称另存在档案里当显示名 —— 改名不会另起一份档案。
     *
     * @param body {@code {playerName, avatar, title}}
     * @return 保存后的完整档案
     */
    private ApiResult saveLocalProfile(String body) {
        ProfileRequest request = parse(body, ProfileRequest.class);
        if (request == null) {
            throw new ApiException("参数错误");
        }
        String displayName = clean(request.playerName, "玩家");
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = LocalStore.readJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            myProfile = copyProfileEntry(allProfiles.get(displayName));
        }
        myProfile.put("name", displayName);
        if (request.avatar != null) {
            myProfile.put("avatar", cleanAvatar(request.avatar));
        }
        if (request.title != null) {
            String trimmedTitle = request.title.trim();
            myProfile.put("title", trimmedTitle.length() > MigrateCode.TITLE_LIMIT
                    ? trimmedTitle.substring(0, MigrateCode.TITLE_LIMIT) : trimmedTitle);
        }
        allProfiles.put(profileKey, myProfile);
        localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), "玩家档案");
        return loadLocalProfile(displayName);
    }

    /**
     * 头像：内置只认 a1 ~ a12；自定义头像则是前端裁成 48×48 后转出的图片 data URL，
     * 限制在 32KB 以内（48×48 的 JPEG 正常只有两三 KB），别的一律退回默认的 a1（麻将牌）。
     */
    private String cleanAvatar(String avatar) {
        String value = avatar == null ? "" : avatar.trim();
        if (value.matches("a(1[0-2]|[1-9])")) {
            return value;
        }
        if (value.length() <= 32768
                && value.matches("^data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+$")) {
            return value;
        }
        return "a1";
    }

    /**
     * 发一条牌桌聊天。
     *
     * @param roomId 房间号
     * @param body   {@code {token, text}}
     * @return 发送后的新消息
     */
    private ApiResult postChat(String roomId, String body) {
        ChatRequest req = parse(body, ChatRequest.class);
        if (req == null) {
            throw new ApiException("参数错误");
        }
        Room room = gameService.require(roomId);
        // BUG-051：聊一句也算「人回来了」，托管座位照样收回
        room.reclaim(req.token, true);
        // O-06：聊天同样验票，省得有人拿别人 token 冒名说话
        checkSeat(room, req.token, req.ticket);
        String err = room.chat(req.token, req.text);
        if (err != null) {
            throw new ApiException(err);
        }
        List<Map<String, Object>> list = room.chatSince(0);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messages", list);
        ApiResult result = json(ok(data));
        // 聊天不推进 turnToken，不主动广播的话对手要等下一次出牌才看到这句话。
        // 标记房间后由 LocalServer 立刻推一帧，前端收到就顺带把聊天拉走。
        result.broadcastRoomId = roomId;
        return result;
    }

    /**
     * 按累计充值金额算 VIP 等级。
     *
     * @param yuan 累计充值金额（元）
     * @return 等级，0 表示还没到第一档
     */
    private int vipLevel(long yuan) {
        return levelByThresholds(yuan, VIP_YUAN_THRESHOLDS);
    }

    /**
     * 按阈值表算档位：从低到高扫一遍，落在哪一档就返回档序号（从 1 起）。
     * <p>VIP 等级和身份名两处原来各写了一遍同样的循环，这里收成一份。
     *
     * @param value      用来比大小的值
     * @param thresholds 阈值数组，必须从小到大排列
     * @return 命中的档位序号；一档都没到返回 0
     */
    private int levelByThresholds(long value, long[] thresholds) {
        int level = 0;
        for (int thresholdIndex = 0; thresholdIndex < thresholds.length; thresholdIndex++) {
            if (value >= thresholds[thresholdIndex]) {
                level = thresholdIndex + 1;
            }
        }
        return level;
    }

    /**
     * 积分对应的身份，从最低的「白丁」往上排。
     *
     * @param points 当前积分
     * @return 身份名
     */
    private String identityName(int points) {
        String[] names = {"白丁", "童生", "秀才", "举人", "贡士", "进士", "探花", "榜眼", "状元"};
        int level = levelByThresholds(points, IDENTITY_POINT_THRESHOLDS);
        return names[level];
    }

    /* ================================================================== */
    /* 牌桌聊天                                                            */
    /* ================================================================== */

    /**
     * 连连看成绩上报：奖励固定，pairs / cleared 只作记录
     */
    /**
     * 领开局票据的请求体。
     */
    public static class LinkStartRequest {
        /**
         * 玩家昵称
         */
        public String playerName;
    }

    public static class LinkReportRequest {        public String playerName;
        public Integer pairs;
        public Boolean cleared;
        public Long durationMs;
        /**
         * 开局时从 /api/link/start 领到的一次性票据（BUG-026）
         */
        public String ticket;
    }

    /**
     * 拉取 seq 之后的聊天（增量轮询）。
     *
     * @param roomId 房间号
     * @param token  座位令牌
     * @param since  已经收到的最大 seq
     * @return 新消息
     */
    private ApiResult getChat(String roomId, String token, String ticket, String since) {
        Room room = gameService.require(roomId);
        // O-06：看聊天也要验票，光有 token 不算数
        checkSeat(room, token, ticket);
        int from = 0;
        try {
            from = since == null ? 0 : Integer.parseInt(since.trim());
        } catch (NumberFormatException ignored) {
            from = 0;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("messages", room.chatSince(from));
        return json(ok(data));
    }






    /**
     * 把业务结果包成 HTTP 响应（页面 / 接口都走它）。

     * @param obj 结果对象
     * @return HTTP 响应
     */
    private ApiResult json(Object obj) {
        return ApiResponses.json(gson, obj);
    }

    /**
     * 把 ApiResult 标记为需要 LAN 广播。
     *
     * <p>写操作（建房/加入/开局/准备/摇骰/打牌/离开/聊天）成功后，
     * 房主手机会把新房间状态推给所有 WebSocket 连接上的加入者。
     * 单机模式下这个字段被 LocalServer 忽略，不会广播。
     */
    private ApiResult broadcast(ApiResult result, String roomId) {
        return result.broadcastTo(roomId);
    }

    /**
     * 成功返回体的壳：{success:true, data:…}。

     * @param data 业务数据
     * @return 三段式里的前两段
     */
    private Map<String, Object> ok(Object data) {
        Map<String, Object> currentMap = new LinkedHashMap<>();
        currentMap.put("success", true);
        currentMap.put("data", data);
        return currentMap;
    }

    /**
     * 失败返回体的壳：{success:false, message:…}。

     * @param message 给用户看的原因
     * @return 三段式
     */
    private Map<String, Object> fail(String message) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("success", false);
        map.put("message", message == null ? "操作失败" : message);
        return map;
    }
}