package com.majiang.app.server;

import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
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
import com.majiang.app.security.TamperLog;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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

    /** 图片套系目录（assets 内）：往这里放图就生效，不用改代码 */
    private static final String SKIN_DIR = "images/skins";

    /**
     * 文件名的意思：套系名-部位.扩展名。
     *
     * <p>套系名允许带连字符和中文，所以前半段是贪婪匹配；
     * 部位只认 bg（首页背景）、desk（台面）、face（牌面）、back（牌背）四个。
     */
    private static final Pattern SKIN_FILE = Pattern.compile(
            "(.+?)-(bg|desk|face|back)\\.(png|jpg|jpeg|webp)$", Pattern.CASE_INSENSITIVE);

    /** 部位清单，顺序就是返回时的顺序 */
    private static final List<String> SKIN_ROLES = Arrays.asList("bg", "desk", "face", "back");

    /** 缩略图最长边：卡片在横屏只有 38~58px 高，按 3 倍屏给到 320 已经够用 */
    private static final int SKIN_THUMB_MAX = 320;

    /** VIP 等级门槛（累计充值元），从低到高；等级 = 命中档位序号 */
    private static final long[] VIP_YUAN_THRESHOLDS = {
            100, 300, 600, 1000, 2000, 5000, 10000, 20000, 50000, 100000
    };

    /** 身份名门槛（积分），从低到高；和 {@code 白丁…状元} 那张名字表一一对应 */
    private static final long[] IDENTITY_POINT_THRESHOLDS = {
            100, 300, 800, 2000, 5000, 10000, 20000, 50000
    };

    /** 本机存档统一用 JSON 后缀 */
    private static final String JSON_SUFFIX = ".json";

    /** 老版本（全机一份、不分玩家）的战绩文件名，只在首次搬迁时读一次 */
    private static final String LEGACY_HISTORY_FILE = "local-history.json";

    /** 老版本（全机一份）的战绩累计文件名，同上 */
    private static final String LEGACY_HISTORY_TOTALS_FILE = "local-history-totals.json";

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

    public ApiRouter(Context context, GameService gameService) {
        this.context = context.getApplicationContext();
        this.gameService = gameService;
        this.walletStore = new WalletStore(this.context);
        this.orderStore = new OrderStore(this.context);
        this.linkStore = new LinkGameStore(this.context);
        this.deviceIdentity = DeviceIdentity.get(this.context);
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

    /** 路由结果：正文 + MIME 类型 */
    public static class Result {
        public final String body;
        public final String mimeType;
        /** 写操作后需要广播的房间号（null 表示不需要广播） */
        public String broadcastRoomId;

        Result(String body, String mimeType) {
            this.body = body;
            this.mimeType = mimeType;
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
    public Result handle(String method, String path, Map<String, List<String>> query, String body) {
        return handle(method, path, query, body, null);
    }

    /**
     * OO-13：带来源地址的入口 —— 撞号限频要知道是谁在试。
     *
     * @param remote 来源 IP，可为 null（单机进程内调用 / 单测）
     */
    public Result handle(String method, String path, Map<String, List<String>> query, String body,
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
    private Result joinRoom(String body) {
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
    private Result dispatch(String method, String path, Map<String, List<String>> query, String body) {
        String[] arguments = path.split("/");
        // p[0] 是空串，p[1] = "api"

        if (arguments.length < 3) {
            return json(fail("接口不存在"));
        }

        /* ---------------------------- 文档 ---------------------------- */
        if ("rules".equals(arguments[2]) && arguments.length == 3) {
            return new Result(readAsset("RULES.md", "# 规则暂不可用"), "text/markdown; charset=utf-8");
        }
        if ("changelog".equals(arguments[2]) && arguments.length == 3) {
            return new Result(readAsset("CHANGELOG.md", "# 变更日志暂不可用"), "text/markdown; charset=utf-8");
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
            return backupStatus();
        }
        // O-29：运行日志导出成文件，落到「下载/麻将App」
        if ("log".equals(arguments[2]) && arguments.length == 4 && "export".equals(arguments[3])) {
            return exportRunLog();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "settings".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return saveLocalSettings(body);
            }
            return loadLocalSettings();
        }

        /* ---------------------- 最近战绩存档 -------------------------- */
        // 战绩跟设置、皮肤一样存文件：WebView 的 localStorage 按端口分，
        // 端口一变玩家打完的牌局就全没了，存文件跟端口无关
        if ("local".equals(arguments[2]) && arguments.length == 5 && "history".equals(arguments[3])
                && "summary".equals(arguments[4])) {
            // BUG-080：战绩列表只留最近 50 条，总局 / 胜场另记一份累计值
            return loadHistorySummary();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "history".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return saveLocalHistory(body);
            }
            return loadLocalHistory();
        }

        /* ---------------------- 联机：别人的头像 ---------------------- */
        // BUG-073：头像只发 blob 引用（blob:avN），前端第一次见到来这儿取一次 data URL，
        // 之后自己缓存；不把图片塞进每 380ms 一帧的房间状态
        if ("local".equals(arguments[2]) && arguments.length == 5 && "avatar".equals(arguments[3])) {
            String blob = avatarBlobs.get(arguments[4]);
            Result result = new Result(blob == null ? "" : blob, "text/plain; charset=utf-8");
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
                return saveLocalSkins(body);
            }
            return loadLocalSkins();
        }
        if ("local".equals(arguments[2]) && arguments.length == 4 && "skins".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return saveLocalSkins(body);
            }
            return loadLocalSkins();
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
    private Result createRoom(String body) {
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
    private Result exists(String roomId) {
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
    private Result start(String roomId, String body) {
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
    private Result ready(String roomId, String body) {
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
    private Result addAi(String roomId, String body) {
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
    private Result roll(String roomId, String body) {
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
    private Result next(String roomId, String body) {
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
    private Result loan(String roomId, String body) {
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
    private Result manageSeat(String roomId, String body) {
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
    private Result reclaimSeat(String roomId, String body) {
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
    private Result startLoanAd(String roomId, String body) {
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
    private Result linkStart(String body) {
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
    private Result linkStatus(String playerName) {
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
    private Result linkReport(String body) {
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
    private Result securityStatus() {
        return securityStatus(0);
    }

    /**
     * 同上，多带一个「本次刚关掉几条」的计数（BUG-060 的 ack 接口用）
     *
     * @param cleared 刚标成已恢复的条数
     * @return 同 {@link #securityStatus()}
     */
    private Result securityStatus(int cleared) {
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
    private Result ackWriteErrors() {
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
    private Result walletInfo(String playerName, String roomId, String token) {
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
    private Result payConfig() {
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
    private Result createPayOrder(String body) {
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
    private Result queryPayOrder(String orderNo, String playerName) {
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
    private Result renameWallet(String body) {
        RenameRequest request = parse(body, RenameRequest.class);
        if (request == null || request.from == null || request.to == null
                || request.from.trim().isEmpty() || request.to.trim().isEmpty()) {
            throw new ApiException("改名要把新旧昵称都带上");
        }
        String oldName = WalletStore.cleanName(request.from);
        String newName = WalletStore.cleanName(request.to);
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = readLocalJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：改名时顺手搬进 token 键下，别让档案留在旧名字那一格里
            myProfile = copyProfileEntry(allProfiles.get(oldName));
        }
        myProfile.put("name", newName);
        allProfiles.put(profileKey, myProfile);
        saveLocalJson(profileFile(), gson.toJson(allProfiles), "玩家档案");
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
    private Result exportMigrate(String playerName) {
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
    private Result importMigrate(String body) {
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
        Map<String, Object> allProfiles = readLocalJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(ledgerKey));
        myProfile.put("name", payload.name);
        if (!payload.title.isEmpty()) {
            myProfile.put("title", payload.title);
        }
        myProfile.put("peak", Math.max(payload.peak, payload.score));
        allProfiles.put(ledgerKey, myProfile);
        saveLocalJson(profileFile(), gson.toJson(allProfiles), "玩家档案");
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
    private Result leave(String roomId, String body) {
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
    private Result kick(String roomId, String body) {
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
    private Result action(String roomId, String body) {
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
    private Result state(String roomId, String token, String ticket, String since) {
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
     * 列出 assets/images/skins 目录里能凑成套的图片。
     *
     * <p>这套做法是从网页版搬过来的：只认文件名，一套四张
     * {@code 套系名-bg/desk/face/back.扩展名}，扫出几套就返回几套，
     * 前端拿到清单自己拼样式、自己画卡片 —— 以后加图只放文件，不用改代码。
     *
     * <p>同一部位放了好几种格式时按 png &gt; webp &gt; jpg 取一个；
     * 只放了一部分也算一套，缺的部位前端会保留玩家自己选的那层。
     *
     * @return {@code {success, data:[{id, name, bg, desk, face, back, layers}]}}
     */
    private Result skinSets() {
        Map<String, Map<String, String>> groups = new TreeMap<>();
        String[] files;
        try {
            files = context.getAssets().list(SKIN_DIR);
        } catch (IOException iOException) {
            Log.w(TAG, "读取图片套系目录失败，按空处理", iOException);
            return json(ok(new ArrayList<Map<String, Object>>()));
        }
        if (files == null) {
            return json(ok(new ArrayList<Map<String, Object>>()));
        }

        for (String file : files) {
            if (file == null) {
                continue;
            }
            Matcher matcher = SKIN_FILE.matcher(file);
            if (!matcher.matches()) {
                continue;
            }
            String id = matcher.group(1);
            String role = matcher.group(2).toLowerCase(Locale.ROOT);
            String ext = matcher.group(3).toLowerCase(Locale.ROOT);
            Map<String, String> group = groups.get(id);
            if (group == null) {
                group = new LinkedHashMap<>();
                groups.put(id, group);
            }
            String old = group.get(role);
            if (old == null || skinRank(ext) < skinRank(extOf(old))) {
                group.put(role, file);
            }
        }

        Map<String, String> names = skinSetNames();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map.Entry<String, Map<String, String>> entry : groups.entrySet()) {
            String id = entry.getKey();
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            String name = names.get(id);
            item.put("name", name == null || name.trim().isEmpty() ? id : name.trim());
            int layers = 0;
            for (String role : SKIN_ROLES) {
                String file = entry.getValue().get(role);
                if (file != null) {
                    // 路径照原样带中文，前端拿去做 CSS 之前会自己 encodeURI
                    item.put(role, "/" + SKIN_DIR + "/" + file);
                    // 缩略图走本机缩图接口：几百 KB 的原图缩到 320px 再给卡片用，
                    // 设置一打开不用解码十几张原图，也不会把内存顶爆
                    item.put(role + "Thumb", "/thumbs/" + file);
                    layers++;
                }
            }
            item.put("layers", layers);
            out.add(item);
        }
        return json(ok(out));
    }

    /**
     * 皮肤缩略图：把 assets 里的原图缩到 320px，缓存在 cacheDir，给设置面板的小卡片用。
     *
     * <p>原图动辄几百 KB 到 1MB，十二套拆进三组后一屏要几十张，直接拿原图解码会把
     * 低端机的内存顶爆。缩略图第一次请求时生成，之后读缓存。
     *
     * <p>缓存文件名带上原图字节数：换了图自然生成新文件，不会一直吃旧缓存；
     * 旧文件留在缓存目录里由系统按空间回收，不值得为它加清理逻辑。
     *
     * @param name assets/images/skins 下的纯文件名，不含路径
     * @return 生成好的 JPEG；文件名不合法、图读不出来时返回 null
     */
    public File skinThumbFile(String name) {
        if (name == null || name.isEmpty()
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || !SKIN_FILE.matcher(name).matches()) {
            return null;
        }
        File dir = new File(context.getCacheDir(), "skin-thumbs");
        if (!dir.isDirectory() && !dir.mkdirs()) {
            return null;
        }

        byte[] raw;
        try (InputStream in = context.getAssets().open(SKIN_DIR + "/" + name)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int readBytes;
            while ((readBytes = in.read(chunk)) > 0) {
                buf.write(chunk, 0, readBytes);
            }
            raw = buf.toByteArray();
        } catch (IOException iOException) {
            Log.w(TAG, "缩略图读原图失败：" + name, iOException);
            return null;
        }

        File out = new File(dir, name + "-" + raw.length + ".jpg");
        if (out.isFile() && out.length() > 0) {
            return out;
        }

        Bitmap src = null;
        Bitmap scaled = null;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(raw, 0, raw.length, bounds);
            int sample = 1;
            int longest = Math.max(bounds.outWidth, bounds.outHeight);
            while (longest / (sample * 2) >= SKIN_THUMB_MAX) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            src = BitmapFactory.decodeByteArray(raw, 0, raw.length, opts);
            if (src == null) {
                return null;
            }
            int sourceWidth = src.getWidth();
            int sourceHeight = src.getHeight();
            float scale = Math.min(1f, SKIN_THUMB_MAX / (float) Math.max(sourceWidth, sourceHeight));
            scaled = scale < 1f
                    ? Bitmap.createScaledBitmap(src, Math.max(1, Math.round(sourceWidth * scale)),
                    Math.max(1, Math.round(sourceHeight * scale)), true)
                    : src;
            File tmp = new File(dir, out.getName() + ".tmp");
            try (FileOutputStream fo = new FileOutputStream(tmp)) {
                if (!scaled.compress(Bitmap.CompressFormat.JPEG, 82, fo)) {
                    //noinspection ResultOfMethodCallIgnored
                    tmp.delete();
                    return null;
                }
            }
            if (!tmp.renameTo(out)) {
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
                return null;
            }
            return out;
        } catch (Exception exception) {
            Log.w(TAG, "生成皮肤缩略图失败：" + name, exception);
            return null;
        } finally {
            if (scaled != null && scaled != src) {
                scaled.recycle();
            }
            if (src != null) {
                src.recycle();
            }
        }
    }

    /**
     * 读图片套系的中文名对照表。
     *
     * <p>同目录放一个 {@code skins.json}，写成 {@code {"stack": "栈桥实拍"}}；
     * 没写或写坏了都不影响出卡片，只是卡片上显示套系名本身。
     *
     * @return 套系名到显示名的映射，读不到就给空表
     */
    private Map<String, String> skinSetNames() {
        Map<String, String> out = new LinkedHashMap<>();
        String text = readAsset(SKIN_DIR + "/skins.json", null);
        if (text == null) {
            return out;
        }
        try {
            Map<?, ?> raw = gson.fromJson(text, Map.class);
            if (raw == null) {
                return out;
            }
            for (Map.Entry<?, ?> entry : raw.entrySet()) {
                if (entry.getKey() != null && entry.getValue() instanceof String) {
                    out.put(String.valueOf(entry.getKey()), (String) entry.getValue());
                }
            }
        } catch (Exception exception) {
            Log.w(TAG, "图片套系名称表格式不对，改用套系名显示", exception);
        }
        return out;
    }

    /**
     * 扩展名优先级：数字小的先选中。
     *
     * @param ext 小写扩展名
     * @return png 0、webp 1、jpg 2、其余 3
     */
    private static int skinRank(String ext) {
        if ("png".equals(ext)) {
            return 0;
        }
        if ("webp".equals(ext)) {
            return 1;
        }
        if ("jpg".equals(ext) || "jpeg".equals(ext)) {
            return 2;
        }
        return 3;
    }

    /**
     * 取文件名的扩展名。
     *
     * @param file 文件名
     * @return 小写扩展名，没有点号时给空串
     */
    private static String extOf(String file) {
        int dot = file.lastIndexOf('.');
        return dot < 0 ? "" : file.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** 从 assets 读文档，读不到时返回兜底文案 */
    private String readAsset(String name, String fallback) {
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int readBytes;
            while ((readBytes = in.read(buf)) > 0) {
                out.write(buf, 0, readBytes);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException iOException) {
            return fallback;
        }
    }

    /* ================================================================== */
    /* 本机设置存档                                                        */
    /* ================================================================== */

    /**
     * 设置另外存一份文件。
     * <p>
     * WebView 里的 localStorage 是按 origin 分的：本机服务首选 8888，
     * 被占用时会顺延到 8889，origin 一变 localStorage 就读不到了，
     * 玩家会觉得「设好的 30 秒启动后又变回 15 秒」。存文件跟端口无关。
     */
    private File settingsFile() {
        return new File(context.getFilesDir(), "local-settings.json");
    }

    /** 皮肤存档：主题、桌面、牌面，一样存文件，跟端口无关 */
    private File skinsFile() {
        return new File(context.getFilesDir(), "local-skins.json");
    }

    /**
     * 最近战绩存档：打完的牌局记一份文件，跟端口无关。
     *
     * <p>按本机设备 token 分文件（OO-22，2026-12-10）：以前全机共用
     * {@code local-history.json}，换机码迁入别人的战绩、或一台机上先后两个账号，
     * 战绩会互相覆盖。现在一人一份，老文件在首次访问时搬给本机 token，玩家无感。
     *
     * @return 本机玩家的战绩文件
     */
    private File historyFile() {
        return perDeviceFile(LEGACY_HISTORY_FILE);
    }

    /**
     * 读本机设置（设置页下拉时用）。

     * @return 设置内容；文件坏了返回兜底值
     */
    private Result loadLocalSettings() {
        return json(ok(readLocalJson(settingsFile())));
    }

    /**
     * 存本机设置。

     * @param body 设置 JSON
     * @return 保存后的设置
     */
    private Result saveLocalSettings(String body) {
        return saveLocalJson(settingsFile(), body, "设置");
    }

    /**
     * 读本机皮肤选择。

     * @return 皮肤选择
     */
    private Result loadLocalSkins() {
        return json(ok(readLocalJson(skinsFile())));
    }

    /**
     * 存本机皮肤选择。

     * @param body 皮肤 JSON
     * @return 保存后的选择
     */
    private Result saveLocalSkins(String body) {
        return saveLocalJson(skinsFile(), body, "皮肤");
    }

    /**
     * 读本机战绩列表（最近若干局）。

     * @return 战绩列表
     */
    private Result loadLocalHistory() {
        // 战绩是个数组，readLocalJson 按对象读会丢掉顺序，这里直接读原文转数组返回
        return json(ok(readLocalArray(historyFile())));
    }

    /**
     * 累计战绩计数（BUG-080）：总局 / 胜场单独记一份，不受「只留最近 50 条」影响。
     *
     * <p>以前玩家卡拿 {@code loadHistory()} 的条数当总局，而它固定只留 50 条，
     * 打满 50 局以后数字就不动了；胜率其实只是「最近 ≤50 局」。
     */
    private File historyTotalsFile() {
        return perDeviceFile(LEGACY_HISTORY_TOTALS_FILE);
    }

    /**
     * 按本机设备 token 拼出一个数据文件，顺手把老版本的全机单文件搬过来一次。
     *
     * <p>搬的时候不删老文件：万一回退到老版本，老数据还在原处能读。
     *
     * @param legacyFileName 老版本文件名，如 {@code local-history.json}
     * @return 归本机 token 的那个文件
     */
    private File perDeviceFile(String legacyFileName) {
        String baseName = legacyFileName.endsWith(JSON_SUFFIX)
                ? legacyFileName.substring(0, legacyFileName.length() - JSON_SUFFIX.length())
                : legacyFileName;
        File deviceFile = new File(context.getFilesDir(), baseName + "-" + deviceFileTag() + JSON_SUFFIX);
        if (!deviceFile.exists()) {
            String legacyText = readTextFile(new File(context.getFilesDir(), legacyFileName));
            if (legacyText != null) {
                try {
                    writeTextFile(deviceFile, legacyText);
                } catch (IOException exception) {
                    Log.w(TAG, "老数据按 token 搬迁失败：" + legacyFileName, exception);
                }
            }
        }
        return deviceFile;
    }

    /**
     * 文件名里能用的设备标识：token 里的分隔符一律去掉，只留字母和数字。
     *
     * @return 文件名片段；拿不到 token 时用 {@code nodevice}
     */
    private String deviceFileTag() {
        String token = deviceIdentity.token();
        String tag = token == null ? "" : token.replaceAll("[^A-Za-z0-9]", "");
        return tag.isEmpty() ? "nodevice" : tag;
    }

    /**
     * 战绩汇总：累计总局 / 累计胜场 + 最近一窗的局数与胜场。
     *
     * @return {played, wins, recentPlayed, recentWins}
     */
    private Result loadHistorySummary() {
        Map<String, Object> totals = readLocalJson(historyTotalsFile());
        List<Object> recent = readLocalArray(historyFile());
        int recentPlayed = recent.size();
        int recentWins = countWinRecords(recent);
        int played = intOf(totals.get("played"));
        int wins = intOf(totals.get("wins"));
        if (!totals.containsKey("played")) {
            // 头一次升级上来：以现有战绩条数为起点，历史更早的局数已经无从得知，
            // 从这里往后只增不减
            played = recentPlayed;
            wins = recentWins;
            totals.put("played", played);
            totals.put("wins", wins);
            totals.put("lastSig", topSig(recent));
            writeTotals(totals);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("played", played);
        data.put("wins", wins);
        data.put("recentPlayed", recentPlayed);
        data.put("recentWins", recentWins);
        return json(ok(data));
    }

    /**
     * 保存战绩时顺带累计（BUG-080）：只在新的一条记录（sig 变了）时加一，
     * 轮询重画、重复保存都不会重复计数。
     */
    private void tallyHistory(List<Object> list) {
        if (list == null || list.isEmpty()) {
            return;
        }
        Map<String, Object> totals = readLocalJson(historyTotalsFile());
        String sig = topSig(list);
        String last = totals.get("lastSig") == null ? "" : String.valueOf(totals.get("lastSig"));
        if (!totals.containsKey("played")) {
            // 没有累计文件：这一份列表就是起点，一条都不重复加
            int recentWins = countWinRecords(list);
            totals.put("played", list.size());
            totals.put("wins", recentWins);
            totals.put("lastSig", sig);
            writeTotals(totals);
            return;
        }
        if (sig.isEmpty() || sig.equals(last)) {
            return;
        }
        totals.put("played", intOf(totals.get("played")) + 1);
        totals.put("wins", intOf(totals.get("wins")) + (isWinRecord(list.get(0)) ? 1 : 0));
        totals.put("lastSig", sig);
        writeTotals(totals);
    }

    /**
     * 把战绩累计写回磁盘，写失败只记日志不打断页面。

     * @param totals 累计数据（played / wins / lastSig）
     */
    private void writeTotals(Map<String, Object> totals) {
        // 汇总坏了不影响打牌，写完就算了；失败只记日志
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(historyTotalsFile()),
                StandardCharsets.UTF_8)) {
            writer.write(gson.toJson(totals));
        } catch (IOException iOException) {
            Log.w(TAG, "战绩汇总写盘失败", iOException);
        }
    }

    /**
     * 数一份战绩列表里有几条是赢的。
     *
     * @param records 战绩记录列表，可为空
     * @return 赢的条数
     */
    private static int countWinRecords(List<Object> records) {
        if (records == null || records.isEmpty()) {
            return 0;
        }
        int winCount = 0;
        for (Object record : records) {
            if (isWinRecord(record)) {
                winCount++;
            }
        }
        return winCount;
    }

    /**
     * 把 JSON 里读出来的数字转成 int，认不出就当 0。
     *
     * @param rawValue 原始值，可能是 Integer / Long / Double 或 null
     * @return 转出来的整数
     */
    private static int intOf(Object rawValue) {
        return rawValue instanceof Number ? ((Number) rawValue).intValue() : 0;
    }

    /**
     * 取战绩列表第一条的指纹，用来判断「有没有新的一局」。

     * @param list 战绩列表
     * @return 指纹串；空列表返回空串
     */
    private static String topSig(List<Object> list) {
        if (list == null || list.isEmpty()) {
            return "";
        }
        Object top = list.get(0);
        if (top instanceof Map) {
            Object sig = ((Map<?, ?>) top).get("sig");
            return sig == null ? "" : String.valueOf(sig);
        }
        return "";
    }

    /**
     * 一条战绩算不算「我赢了」：优先看 winners 里有没有我；老记录没有 winners
     * 就退回「本手进分为正」（BUG-080：以前一律按输，把胜率压低）。
     */
    private static boolean isWinRecord(Object record) {
        if (!(record instanceof Map)) {
            return false;
        }
        Map<?, ?> map = (Map<?, ?>) record;
        Object mySeat = map.get("mySeat");
        Object winners = map.get("winners");
        if (winners instanceof List) {
            for (Object winner : (List<?>) winners) {
                if (winner instanceof Map
                        && Objects.equals(((Map<?, ?>) winner).get("seat"), mySeat)) {
                    return true;
                }
            }
        }
        Object delta = map.get("myDelta");
        return delta instanceof Number && ((Number) delta).intValue() > 0;
    }

    /**
     * 存战绩（整份覆盖），顺带累计总局数与胜局数。

     * @param body 战绩列表 JSON
     * @return 保存后的汇总
     */
    private Result saveLocalHistory(String body) {
        Result saved = saveLocalJson(historyFile(), body, "战绩");
        try {
            tallyHistory(readLocalArray(historyFile()));
        } catch (Exception exception) {
            Log.w(TAG, "战绩累计更新失败", exception);
        }
        return saved;
    }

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
        return copyProfileEntry(readLocalJson(profileFile()).get(profileKey));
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
    private Result loadLocalProfile(String playerName) {
        String requestedName = clean(playerName, "玩家");
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = readLocalJson(profileFile());
        Map<String, Object> myProfile = copyProfileEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：第一次按 token 读时搬过来，之后一律以 token 为准
            Map<String, Object> legacyProfile = copyProfileEntry(allProfiles.get(requestedName));
            if (!legacyProfile.isEmpty()) {
                myProfile = legacyProfile;
                allProfiles.put(profileKey, myProfile);
                saveLocalJson(profileFile(), gson.toJson(allProfiles), "玩家档案");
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
            saveLocalJson(profileFile(), gson.toJson(allProfiles), "玩家档案");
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
    private Result saveLocalProfile(String body) {
        ProfileRequest request = parse(body, ProfileRequest.class);
        if (request == null) {
            throw new ApiException("参数错误");
        }
        String displayName = clean(request.playerName, "玩家");
        String profileKey = localLedgerKey();
        Map<String, Object> allProfiles = readLocalJson(profileFile());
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
        saveLocalJson(profileFile(), gson.toJson(allProfiles), "玩家档案");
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
     * 累计实付金额（元）对应的 VIP 等级：0 ~ 10。
     *
     * <p>门槛先按常见的充值档位定，后面要做 VIP 专属功能直接读这个等级即可。
     *
     * @param yuan 累计实付金额（元）
     * @return VIP 等级
     */

    /**
     * 发一条牌桌聊天。
     *
     * @param roomId 房间号
     * @param body   {@code {token, text}}
     * @return 发送后的新消息
     */
    private Result postChat(String roomId, String body) {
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
        Result result = json(ok(data));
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
    private Result getChat(String roomId, String token, String ticket, String since) {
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

    /** 本机存档的备份后缀：设置 / 皮肤 / 战绩都是裸 JSON，写坏了没处回滚（O-22） */
    private static final String BAK_SUFFIX = ".bak";

    /** 自动恢复过的提示：前端拉一次 /api/local/backup 就取走，只说一遍 */
    private static final AtomicReference<String> RESTORE_NOTE =
            new AtomicReference<>();

    /**
     * 读一份数组形式的本机存档（战绩列表）。
     *
     * @param f 存档文件
     * @return 内容数组；文件不在或者读坏了就给空表
     */
    private List<Object> readLocalArray(File file) {
        List<Object> data = new ArrayList<>();
        String text = readOrRestore(file);
        if (text == null) {
            return data;
        }
        try {
            Object saved = gson.fromJson(text, Object.class);
            if (saved instanceof List) {
                data.addAll((List<?>) saved);
            }
        } catch (Exception exception) {
            Log.w(TAG, "本机战绩存档解析失败：" + file.getName(), exception);
        }
        return data;
    }

    /**
     * 读一份本机存档。
     *
     * @param f 存档文件
     * @return 内容；文件不在或者读坏了就给空表，不能让首页因为一个坏文件打不开
     */
    private Map<String, Object> readLocalJson(File file) {
        Map<String, Object> data = new LinkedHashMap<>();
        String text = readOrRestore(file);
        if (text == null) {
            return data;
        }
        try {
            Map<?, ?> saved = gson.fromJson(text, Map.class);
            if (saved != null) {
                for (Map.Entry<?, ?> exception : saved.entrySet()) {
                    data.put(String.valueOf(exception.getKey()), exception.getValue());
                }
            }
        } catch (Exception exception) {
            Log.w(TAG, "本机存档解析失败：" + file.getName(), exception);
        }
        return data;
    }

    /** 备份文件名：主文件后面加 .bak，跟 SecureJsonFile 一个叫法 */
    private File bakFile(File file) {
        return file == null ? null : new File(file.getParentFile(), file.getName() + BAK_SUFFIX);
    }

    /**
     * 读主存档；主文件不在或被写坏了，自动退回 .bak 并把它写回主文件（O-22）。
     *
     * <p>「自动」的意思是玩家什么都不用点：清缓存、写一半断电、升级迁移写坏，
     * 下次启动读到的就是备份里那份好的，同时在前端设置页留一句「已从自动备份恢复」。
     *
     * @param f 主存档
     * @return 可用的 JSON 原文；主备都读不出来返回 null
     */
    private String readOrRestore(File file) {
        if (file == null) {
            return null;
        }
        String text = readTextFile(file);
        if (parsesJson(text)) {
            return text;
        }
        File bak = bakFile(file);
        String bakText = readTextFile(bak);
        if (!parsesJson(bakText)) {
            return null;
        }
        try {
            writeTextFile(file, bakText);
            RESTORE_NOTE.set(localLabel(file) + "已从自动备份恢复（" + fmtTime(bak.lastModified()) + "）");
            RunLog.warn("backup", "主存档不可用，已从备份恢复 " + file.getName());
        } catch (Exception exception) {
            RunLog.warn("backup", "从备份恢复失败 " + file.getName(), exception);
        }
        return bakText;
    }

    /** 写之前把「上一版好的」挪进 .bak：坏内容不能顶掉备份里真正能用的那份 */
    private void backupBeforeWrite(File file) {
        if (file == null || !file.isFile() || file.length() == 0) {
            return;
        }
        String old = readTextFile(file);
        if (!parsesJson(old)) {
            return;
        }
        try {
            writeTextFile(bakFile(file), old);
        } catch (Exception exception) {
            RunLog.warn("backup", "自动备份失败 " + file.getName(), exception);
        }
    }

    /**
     * 读一个文本文件（UTF-8）。

     * @param f 文件
     * @return 内容；读不到返回 null
     */
    private String readTextFile(File file) {
        if (file == null || !file.isFile() || file.length() == 0) {
            return null;
        }
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int readBytes;
            while ((readBytes = in.read(buf)) > 0) {
                out.write(buf, 0, readBytes);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (Exception exception) {
            return null;
        }
    }

    /**
     * 写文本文件（UTF-8，覆盖）。

     * @param f    目标文件
     * @param text 内容
     * @throws IOException 写失败
     */
    private void writeTextFile(File file, String text) throws IOException {
        File parent = file.getParentFile();
        if (parent != null && !parent.exists()) {
            //noinspection ResultOfMethodCallIgnored
            parent.mkdirs();
        }
        try (Writer writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8)) {
            writer.write(text);
        }
    }

    /**
     * 判断一段文本是不是完整的 JSON 对象 / 数组，用来识别写了一半的存档。

     * @param text 文本
     * @return 是完整 JSON 返回 true
     */
    private boolean parsesJson(String text) {
        if (text == null || text.trim().isEmpty()) {
            return false;
        }
        try {
            Object parsed = gson.fromJson(text, Object.class);
            // Gson 在宽松模式下连裸字符串 / 数字都认（写了一半的 {"turnSeconds": 会读成 ""），
            // 存档只可能是对象或数组；别的一律当半截文件，交给 .bak 顶上
            return parsed instanceof Map || parsed instanceof List;
        } catch (Exception exception) {
            return false;
        }
    }

    /**
     * 把本地文件名翻成人话（设置 / 皮肤 / 战绩 …），备份列表里给用户看。

     * @param f 文件
     * @return 中文标签；认不出返回文件名
     */
    private String localLabel(File file) {
        String fileName = file == null ? "" : file.getName();
        if (fileName.startsWith("local-settings")) {
            return "设置";
        }
        if (fileName.startsWith("local-skins")) {
            return "皮肤";
        }
        if (fileName.startsWith("local-history-totals")) {
            return "战绩总计";
        }
        if (fileName.startsWith("local-history")) {
            return "战绩";
        }
        if (fileName.startsWith("local-profile")) {
            return "档案";
        }
        return fileName;
    }

    /**
     * 时间戳格式化成「月-日 时:分」。

     * @param ms 毫秒时间戳
     * @return 展示用时间串
     */
    private String fmtTime(long ms) {
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(ms));
    }

    /**
     * 自动备份状态（O-22）：设置页那一行小字照这个显示，顺带把「刚恢复过」的话带出去。
     */
    private Result backupStatus() {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("settings", backupInfo(settingsFile()));
        map.put("skins", backupInfo(skinsFile()));
        map.put("history", backupInfo(historyFile()));
        String note = RESTORE_NOTE.getAndSet(null);
        if (note != null) {
            map.put("restored", note);
        }
        return json(ok(map));
    }

    /**
     * 一份文件的自动备份状态（主文件 / .bak 各自的最后修改时间）。

     * @param f 主文件
     * @return {main, bak, …}
     */
    private Map<String, Object> backupInfo(File file) {
        Map<String, Object> map = new LinkedHashMap<>();
        File bak = bakFile(file);
        map.put("main", file != null && file.isFile() ? fmtTime(file.lastModified()) : "");
        map.put("bak", bak != null && bak.isFile() ? fmtTime(bak.lastModified()) : "");
        map.put("bytes", file != null && file.isFile() ? file.length() : 0L);
        return map;
    }

    /**
     * 导出运行日志（O-29，爸爸要「文件」）：优先落到系统的「下载/麻将App」，
     * 落不进去（个别 ROM 关了 MediaStore 写入）退回应用私有目录，把路径一起返回。
     */
    private Result exportRunLog() {
        String version = "";
        try {
            version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
            version = "";
        }
        String text = RunLog.dump(version,
                Build.MANUFACTURER + " " + Build.MODEL + " / Android " + Build.VERSION.RELEASE);
        String name = "麻将App日志-"
                + new SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(new Date()) + ".txt";
        String where = "";
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ContentValues contentvalues = new ContentValues();
                contentvalues.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                contentvalues.put(MediaStore.MediaColumns.MIME_TYPE, "text/plain");
                contentvalues.put(MediaStore.MediaColumns.RELATIVE_PATH,
                        Environment.DIRECTORY_DOWNLOADS + "/麻将App");
                Uri uri = context.getContentResolver()
                        .insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentvalues);
                if (uri != null) {
                    try (OutputStream os = context.getContentResolver().openOutputStream(uri)) {
                        if (os != null) {
                            os.write(text.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                    where = "下载/麻将App/" + name;
                }
            }
        } catch (Exception exception) {
            RunLog.warn("log", "导出到下载目录失败，改存应用私有目录", exception);
        }
        if (where.isEmpty()) {
            try {
                File file = new File(context.getFilesDir(), "logs/" + name);
                writeTextFile(file, text);
                where = file.getAbsolutePath();
            } catch (Exception exception) {
                return json(fail("日志导出失败：" + exception.getMessage()));
            }
        }
        RunLog.info("log", "日志已导出 " + where);
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("name", name);
        map.put("where", where);
        map.put("lines", text.split("\n").length);
        return json(ok(map));
    }

    /**
     * 覆盖写一份本机存档。
     *
     * @param f      存档文件
     * @param body   前端提交的 JSON 原文
     * @param label  报错时用的名字，比如「设置」
     * @return 接口结果
     */
    private Result saveLocalJson(File file, String body, String label) {
        if (body == null || body.trim().isEmpty()) {
            return json(fail("没有收到" + label + "内容"));
        }
        if (!parsesJson(body)) {
            // 半截 JSON 写进去，下次启动读不出来，等于把玩家的设置清空
            return json(fail(label + "内容格式不对，这次没保存"));
        }
        try {
            backupBeforeWrite(file);
            writeTextFile(file, body);
        } catch (Exception exception) {
            Log.w(TAG, "本机存档写入失败：" + file.getName(), exception);
            RunLog.exception("archive", label + "写入失败 " + file.getName(), exception);
            return json(fail(label + "保存失败：" + exception.getMessage()));
        }
        Map<String, Object> otherMap = new LinkedHashMap<>();
        otherMap.put("success", true);
        return json(otherMap);
    }

    /**
     * 把业务结果包成 HTTP 响应（页面 / 接口都走它）。

     * @param obj 结果对象
     * @return HTTP 响应
     */
    private Result json(Object obj) {
        return new Result(gson.toJson(obj), "application/json; charset=utf-8");
    }

    /**
     * 把 Result 标记为需要 LAN 广播。
     *
     * <p>写操作（建房/加入/开局/准备/摇骰/打牌/离开/聊天）成功后，
     * 房主手机会把新房间状态推给所有 WebSocket 连接上的加入者。
     * 单机模式下这个字段被 LocalServer 忽略，不会广播。
     */
    private Result broadcast(Result result, String roomId) {
        result.broadcastRoomId = roomId;
        return result;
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