package com.majiang.app.server;

import android.content.Context;
import android.util.Log;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.wallet.OrderStore;
import com.majiang.app.majiang.wallet.WalletStore;
import com.majiang.app.security.ArchiveHealth;
import com.majiang.app.security.RunLog;
import com.majiang.app.security.TamperLog;
import com.majiang.app.server.api.ApiResponses;
import com.majiang.app.server.api.ApiResult;
import com.majiang.app.server.api.AssetReader;
import com.majiang.app.server.api.ChatService;
import com.majiang.app.server.api.DeviceLedger;
import com.majiang.app.server.api.EnvRisk;
import com.majiang.app.server.api.LinkService;
import com.majiang.app.server.api.LocalArchive;
import com.majiang.app.server.api.PayService;
import com.majiang.app.server.api.ProfileService;
import com.majiang.app.server.api.RoomApi;
import com.majiang.app.server.api.ApiService;
import com.majiang.app.server.api.SkinCatalog;
import com.majiang.app.server.api.WalletService;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * API 路由：把原来 Spring 的 GameController / RulesController 手写实现一遍。
 *
 * 前端调用方式与网页版完全一致，返回体同样是 {success, data, message} 三段式，
 * 所以 assets 里的前端代码一行都不用改。
 *
 * <p>本类只做两件事：认路径、把活派给 api 包里的业务域。
 * 房间与对局的那一大块在 {@link RoomApi}，钱包在 {@link WalletService}，档案在 {@link ProfileService}。
 *
 * @author PC
 */
public class ApiRouter extends ApiService {

    private static final String TAG = "ApiRouter";

    private final GameService gameService;
    private final Context context;
    /**
     * 本机设备身份：一台机器一个不可变 token，入座时当玩家身份用
     */
    private final DeviceIdentity deviceIdentity;

    /** 图片套系目录：扫 assets/images/skins，顺带出缩略图 */
    private final SkinCatalog skinCatalog;

    /** 本机存档：设置 / 皮肤 / 战绩，以及备份状态和日志导出 */
    private final LocalArchive localArchive;

    /** 充值支付：档位表、下单、查单 */
    private final PayService payService;

    /** 连连看休息局：每天前三局记分，带票据防刷 */
    private final LinkService linkService;

    /** 牌桌聊天 */
    private final ChatService chatService;

    /** 钱包：余额、改名、换机码 */
    private final WalletService walletService;

    /** 玩家档案：本机档案文件与座位上的头像 / 称号 / VIP */
    private final ProfileService profileService;

    /** 房间与对局：建房、入座、准备、摇骰、出牌、托管、退出、踢人（2.0.195 从本类拆出） */
    private final RoomApi roomApi;

    public ApiRouter(Context context, GameService gameService) {
        this(context, gameService, new GsonBuilder().serializeNulls().create());
    }

    /**
     * 带序列化器的构造：Java 要求 {@code super()} 只能是第一句，所以拆成两层。
     *
     * <p>为什么要共用同一个 {@link Gson}：路由与各个业务域如果各建一个，
     * 同一份数据在不同接口里可能序列化成两种形状，前端得写两套解析。
     *
     * @param context     上下文
     * @param gameService 房间表
     * @param gson        序列化器
     */
    private ApiRouter(Context context, GameService gameService, Gson gson) {
        super(gson);
        this.context = context.getApplicationContext();
        this.gameService = gameService;
        this.deviceIdentity = DeviceIdentity.get(this.context);
        WalletStore walletStore = new WalletStore(this.context);
        OrderStore orderStore = new OrderStore(this.context);
        // 设备账本：积分读写的唯一出口（按 token 认，昵称只做显示名）
        DeviceLedger ledger = new DeviceLedger(this.gameService, walletStore, this.deviceIdentity);
        this.skinCatalog = new SkinCatalog(this.context);
        this.localArchive = new LocalArchive(this.context, this.deviceIdentity);
        this.payService = new PayService(gson, orderStore, ledger);
        this.linkService = new LinkService(this.context, gson, walletStore, ledger);
        this.chatService = new ChatService(gson, this.gameService);
        this.profileService = new ProfileService(this.context, gson, ledger, orderStore,
                this.localArchive, this.deviceIdentity);
        this.walletService = new WalletService(gson, this.gameService, ledger, orderStore,
                walletStore, this.profileService);
        this.roomApi = new RoomApi(gson, this.gameService, this.profileService, ledger, this.deviceIdentity);
        this.walletService.dedupeWalletAgainstArchive();
    }

    /**
     * 把 GameService 暴露给 LocalServer / WsServer 的 Listener 用来查房间、调 markDisconnected / markReconnected
     */
    public GameService gameService() {
        return gameService;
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
        RoomApi.bindRemote(remote);
        try {
            return dispatch(method, path, query, body);
        } catch (ApiException apiException) {
            return json(ApiResponses.fail(apiException.getMessage()));
        } catch (Exception exception) {
            Log.e(TAG, "接口处理异常: " + method + " " + path, exception);
            // O-29：光在 logcat 里没用，玩家导出时得能看到这一条
            RunLog.exception("api", "接口处理异常 " + method + " " + path, exception);
            return json(ApiResponses.fail("服务器异常：" + exception.getMessage()));
        } finally {
            RoomApi.clearRemote();
        }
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
            return json(ApiResponses.fail("接口不存在"));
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
            String blob = profileService.avatarBlob(arguments[4]);
            ApiResult result = new ApiResult(blob == null ? "" : blob, "text/plain; charset=utf-8");
            return result;
        }

        /* ---------------------- 本机玩家档案 -------------------------- */        // 头像、称号这类东西跟设置一样存文件：端口变了、清了缓存也还在
        if ("local".equals(arguments[2]) && arguments.length == 4 && "profile".equals(arguments[3])) {
            if ("POST".equals(method)) {
                return profileService.saveLocalProfile(body);
            }
            return profileService.loadLocalProfile(first(query, "playerName"));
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
                return payService.payConfig();
            }
            if (arguments.length == 4 && "orders".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(ApiResponses.fail("请用 POST 下单"));
                }
                return payService.createPayOrder(body);
            }
            if (arguments.length == 5 && "orders".equals(arguments[3])) {
                return payService.queryPayOrder(arguments[4], first(query, "playerName"));
            }
        }

        /* ---------------------------- 钱包 ---------------------------- */
        if ("wallet".equals(arguments[2])) {
            if (arguments.length == 3) {
                return walletService.walletInfo(first(query, "playerName"), first(query, "roomId"), first(query, "token"));
            }
            if (arguments.length == 4 && "recharge".equals(arguments[3])) {
                // 直充入口下线：钱没到就加分等于白送，改走 /api/pay/orders 下单
                return json(ApiResponses.fail("充值已改为支付到账后自动加分，请用微信或支付宝完成支付"));
            }
            if (arguments.length == 4 && "rename".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(ApiResponses.fail("请用 POST 提交改名"));
                }
                return walletService.renameWallet(body);
            }
            // 换手机：只把积分带走（爸爸 2026-12-04 口径），战绩头像不迁
            if (arguments.length == 4 && "migrate".equals(arguments[3])) {
                if ("POST".equals(method)) {
                    return walletService.importMigrate(body);
                }
                return walletService.exportMigrate(first(query, "playerName"));
            }
            return json(ApiResponses.fail("接口不存在"));
        }

        /* ------------------------ 连连看休息局 ------------------------ */
        // 局间休息的小游戏：玩多少局都行，只有每天前 3 局各记 2 分。
        // 奖励金额固定在服务端（LinkGameStore.REWARD），前端上报的分数只作记录，
        // 不参与折算，改前端也刷不出更多分。
        if ("link".equals(arguments[2])) {
            if (arguments.length == 4 && "status".equals(arguments[3])) {
                return linkService.linkStatus(first(query, "playerName"));
            }
            if (arguments.length == 4 && "start".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(ApiResponses.fail("请用 POST 领开局票据"));
                }
                return linkService.linkStart(body);
            }
            if (arguments.length == 4 && "report".equals(arguments[3])) {
                if (!"POST".equals(method)) {
                    return json(ApiResponses.fail("请用 POST 上报本局成绩"));
                }
                return linkService.linkReport(body);
            }
            return json(ApiResponses.fail("接口不存在"));
        }

        if (!"rooms".equals(arguments[2])) {
            return json(ApiResponses.fail("接口不存在"));
        }

        /* ------------------------- /api/rooms ------------------------- */
        if (arguments.length == 3) {
            if ("POST".equals(method)) {
                return roomApi.createRoom(body);
            }
            // OO-02：房间列表下线。以前 GET /api/rooms 把这一网段所有开着的房间
            // （房号 + 人数 + 状态）一次吐出来，谁都能扫一遍就知道有哪几桌。
            // 加入只认房号：房主念号，或者扫二维码里带地址的那串，不再靠「第一间」瞎蒙。
            return json(ApiResponses.fail("房间列表已下线，请用房号加入"));
        }
        if (arguments.length == 4 && !"join".equals(arguments[3])) {
            // BUG-121：前端「带房号直连」一直在调 GET /api/rooms/{id}，服务端以前
            // 没有这条路由，回的是「接口不存在」，于是房号填对了也报
            // 「房主这台机器上没有房间 XXX」。这里补上，只回存在与否。
            return roomApi.exists(arguments[3]);
        }

        /* ---------------------- /api/rooms/join ----------------------- */
        if (arguments.length == 4 && "join".equals(arguments[3])) {
            return roomApi.joinRoom(body);
        }
        // 兜底：有人把 roomId 也塞进路径了（/api/rooms/{id}/join），照样能进
        if (arguments.length == 5 && "join".equals(arguments[4])) {
            return roomApi.joinRoom(body);
        }

        if (arguments.length < 4) {
            return json(ApiResponses.fail("接口不存在"));
        }

        String roomId = arguments[3];

        /* ------------------- /api/rooms/{id}/exists ------------------- */
        if (arguments.length == 5 && "exists".equals(arguments[4])) {
            return roomApi.exists(roomId);
        }

        /* ------------------- /api/rooms/{id}/{op} -------------------- */
        if (arguments.length == 5) {
            String op = arguments[4];
            if ("state".equals(op)) {
                return roomApi.state(roomId, first(query, "token"), first(query, "ticket"),
                    first(query, "since"));
            }
            if ("start".equals(op)) {
                return roomApi.start(roomId, body);
            }
            if ("ready".equals(op)) {
                return roomApi.ready(roomId, body);
            }
            if ("addAi".equals(op)) {
                return roomApi.addAi(roomId, body);
            }
            if ("roll".equals(op)) {
                return roomApi.roll(roomId, body);
            }
            if ("next".equals(op)) {
                return roomApi.next(roomId, body);
            }
            if ("loan".equals(op)) {
                return roomApi.loan(roomId, body);
            }
            if ("adStart".equals(op)) {
                return roomApi.startLoanAd(roomId, body);
            }
            // BUG-051：托管中的人点一下就把座位收回去（前端点「托管中」那个角标走这里）
            if ("reclaim".equals(op)) {
                return roomApi.reclaimSeat(roomId, body);
            }
            // 吃 / 碰 / 杠 / 扭 的按钮摆着没人点，前端到点直接把这一座交给电脑
            if ("manage".equals(op)) {
                return roomApi.manageSeat(roomId, body);
            }
            if ("leave".equals(op)) {
                return roomApi.leave(roomId, body);
            }
            // 房主踢人：房主踢掉任意玩家（包括 AI），被踢者牌局中转 AI 托管、等待中直接移除
            if ("kick".equals(op)) {
                return roomApi.kick(roomId, body);
            }
            if ("action".equals(op)) {
                return roomApi.action(roomId, body);
            }
            if ("chat".equals(op)) {
                if ("POST".equals(method)) {
                    return chatService.postChat(roomId, body);
                }
                return chatService.getChat(roomId, first(query, "token"), first(query, "ticket"), first(query, "since"));
            }
        }

        return json(ApiResponses.fail("接口不存在"));
    }

    /* ================================================================== */
    /* 钱包                                                                */
    /* ================================================================== */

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
        List<String> reasons = EnvRisk.reasons(context);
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
            data.put("message", "设备环境异常（" + EnvRisk.describe(reasons) + "），计分奖励已关闭");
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

    /* ================================================================== */
    /* 工具                                                                */
    /* ================================================================== */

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

}