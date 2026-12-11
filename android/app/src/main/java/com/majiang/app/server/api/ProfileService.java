package com.majiang.app.server.api;

import android.content.Context;

import com.google.gson.Gson;
import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.room.ApiException;
import com.majiang.app.majiang.room.Room;
import com.majiang.app.majiang.wallet.MigrateCode;
import com.majiang.app.majiang.wallet.OrderStore;
import com.majiang.app.server.DeviceIdentity;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 玩家档案：本机档案文件的读写、头像 / 称号 / VIP / 身份的计算，以及把档案摘要贴到座位上。
 *
 * <p>2026-12-10 口径：档案一律按设备 token 认，昵称只是显示名。同名不同机不会串档案，
 * 同一台手机改名也不会另起一份；老存档是按昵称存的，第一次按 token 读时搬过来。
 *
 * <p>这一块原来散在 {@code ApiRouter} 里，钱包、座位、头像三处都要用同一套规则，
 * 谁改一处忘另一处就会出现「档案里是新名、座位上还是旧名」这种问题，所以收成一个类。
 *
 * @author PC
 */
public class ProfileService extends ApiService {

    /** VIP 等级门槛（累计充值元），从低到高；等级 = 命中档位序号 */
    private static final long[] VIP_YUAN_THRESHOLDS = {
            100, 300, 600, 1000, 2000, 5000, 10000, 20000, 50000, 100000
    };

    /** 身份名门槛（积分），从低到高；和 {@code 白丁…状元} 那张名字表一一对应 */
    private static final long[] IDENTITY_POINT_THRESHOLDS = {
            100, 300, 800, 2000, 5000, 10000, 20000, 50000
    };

    /** 身份名，从最低往上排；下标和 {@link #IDENTITY_POINT_THRESHOLDS} 的档位一一对应 */
    private static final String[] IDENTITY_NAMES = {
            "白丁", "童生", "秀才", "举人", "贡士", "进士", "探花", "榜眼", "状元"
    };

    /** 档案文件名：放在 App 私有目录下 */
    private static final String PROFILE_FILE_NAME = "local-profile.json";

    /** 档案文件的中文名，写坏要回滚时给玩家看的那个 */
    private static final String PROFILE_LABEL = "玩家档案";

    /** 没传昵称时的兜底显示名 */
    private static final String DEFAULT_NAME = "玩家";

    /** 默认头像：麻将牌那张，认不出上报值就用它 */
    private static final String DEFAULT_AVATAR = "a1";

    /** 内置头像的编号规则：a1 ~ a12 */
    private static final String BUILT_IN_AVATAR_PATTERN = "a(1[0-2]|[1-9])";

    /** 自定义头像必须是这种 data URL，别的（外链、脚本）一律不收 */
    private static final String DATA_URL_PATTERN = "^data:image/(png|jpeg|webp);base64,[A-Za-z0-9+/=]+$";

    /**
     * 发给别人的头像引用上限：48×48 的 JPEG 一般只有两三 KB，
     * 超过 16KB 的多半是原图，塞进每 380ms 一帧的房间状态会把包撑爆。
     */
    private static final int AVATAR_REF_MAX_CHARS = 16384;

    /** 存本机的自定义头像上限：比转发上限宽一倍，留出余量 */
    private static final int AVATAR_SAVE_MAX_CHARS = 32768;

    /** 应用上下文：只为定位档案文件，不持有 Activity */
    private final Context context;

    /** 设备账本：档案键、积分都从这儿取 */
    private final DeviceLedger ledger;

    /** 充值订单账：VIP 等级只看累计实付金额 */
    private final OrderStore orderStore;

    /** 本机存档：档案文件落盘走它，带备份与回滚 */
    private final LocalArchive localArchive;

    /** 本机设备身份：档案键就是这台的 token */
    private final DeviceIdentity deviceIdentity;

    /**
     * 自定义头像的短引用表。
     *
     * <p>每 380ms 一帧的状态里塞 data URL 会把包撑大，所以只发 {@code blob:avN}，
     * 前端第一次见到时来 {@code /api/local/avatar/avN} 取一次，之后自己缓存。
     */
    private final Map<String, String> avatarBlobs = new LinkedHashMap<>();

    /** 头像 blob 的流水号，只在内存里递增 */
    private int avatarBlobSeq;

    /**
     * @param context        应用上下文
     * @param gson           序列化器
     * @param ledger         设备账本
     * @param orderStore     充值订单账
     * @param localArchive   本机存档
     * @param deviceIdentity 本机设备身份
     */
    public ProfileService(Context context, Gson gson, DeviceLedger ledger, OrderStore orderStore,
                          LocalArchive localArchive, DeviceIdentity deviceIdentity) {
        super(gson);
        this.context = context.getApplicationContext();
        this.ledger = ledger;
        this.orderStore = orderStore;
        this.localArchive = localArchive;
        this.deviceIdentity = deviceIdentity;
    }

    /**
     * 档案文件在哪。
     *
     * @return 档案文件（App 私有目录下的 local-profile.json）
     */
    private File profileFile() {
        return new File(context.getFilesDir(), PROFILE_FILE_NAME);
    }

    /**
     * 把存档整份读出来：键是档案键（设备 token），值是该玩家那一份。
     *
     * @return 全部档案，文件不存在或读坏时是空表（不会返回 null）
     */
    public Map<String, Object> readAllProfiles() {
        return LocalStore.readJson(profileFile());
    }

    /**
     * 整份档案写回磁盘。
     *
     * @param allProfiles 全部档案，键为档案键
     */
    public void saveAllProfiles(Map<String, Object> allProfiles) {
        localArchive.saveDocument(profileFile(), gson.toJson(allProfiles), PROFILE_LABEL);
    }

    /**
     * 把存档里的一节拷成可写的副本。
     *
     * @param rawEntry 存档里读到的那一节，可能是 null / 不是 Map
     * @return 可写的档案副本，永不为 null
     */
    public static Map<String, Object> copyEntry(Object rawEntry) {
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
     * @return 档案副本，没有就空表
     */
    public Map<String, Object> readProfile(String profileKey) {
        return copyEntry(readAllProfiles().get(profileKey));
    }

    /**
     * 取一个自定义头像的原始 data URL。
     *
     * @param blobId 前端从状态里拿到的 blob 编号，例如 {@code av3}
     * @return data URL；编号认不出返回 null（前端按姓氏首字兜底）
     */
    public String avatarBlob(String blobId) {
        return blobId == null ? null : avatarBlobs.get(blobId);
    }

    /**
     * 把玩家上报的档案摘要记到座位上。
     *
     * @param room        房间
     * @param player      座位
     * @param avatarValue 头像（a1~a12 或 data URL）
     * @param title       称号
     * @param vip         VIP 等级，可为 null
     */
    public void applyProfile(Room room, GamePlayer player, String avatarValue, String title, Integer vip) {
        int level = vip == null ? 0 : Math.max(0, Math.min(10, vip));
        room.setSeatProfile(player.getSeat(), avatarRef(avatarValue), cleanTitle(title), level);
    }

    /**
     * 头像在网络上只发引用：内置的 a1~a12 原样发，自定义头像存进内存换一个 blob id。
     *
     * @param avatarValue 头像字段
     * @return 引用，认不出给 null（前端按姓氏首字兜底）
     */
    public String avatarRef(String avatarValue) {
        String value = avatarValue == null ? "" : avatarValue.trim();
        if (value.matches(BUILT_IN_AVATAR_PATTERN)) {
            return value;
        }
        if (value.length() <= AVATAR_REF_MAX_CHARS && value.matches(DATA_URL_PATTERN)) {
            String blobId = "av" + (++avatarBlobSeq);
            avatarBlobs.put(blobId, value);
            return "blob:" + blobId;
        }
        return null;
    }

    /**
     * 把称号洗干净：去首尾空白，超过 20 个字截断（前端卡片放不下更长的）。
     *
     * @param title 原始称号，可为 null
     * @return 洗过的称号，null 当空串
     */
    public static String cleanTitle(String title) {
        String trimmedTitle = title == null ? "" : title.trim();
        return trimmedTitle.length() > MigrateCode.TITLE_LIMIT
                ? trimmedTitle.substring(0, MigrateCode.TITLE_LIMIT) : trimmedTitle;
    }

    /**
     * 读本机档案，并顺带算出 VIP、积分与身份。
     *
     * <p>VIP 只跟「累计实付金额」有关，充值越多等级越高，后续做专属功能也认这个口子；
     * 身份按历史最高分分档，涨上去自动升，是纯派生值不用额外存。
     *
     * @param playerName 昵称（只做显示，档案里记着最新那个）
     * @return 档案
     */
    public ApiResult loadLocalProfile(String playerName) {
        String requestedName = cleanName(playerName, DEFAULT_NAME);
        String profileKey = ledger.localKey();
        Map<String, Object> allProfiles = readAllProfiles();
        Map<String, Object> myProfile = copyEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            // 老存档按昵称存：第一次按 token 读时搬过来，之后一律以 token 为准
            Map<String, Object> legacyProfile = copyEntry(allProfiles.get(requestedName));
            if (!legacyProfile.isEmpty()) {
                myProfile = legacyProfile;
                allProfiles.put(profileKey, myProfile);
                saveAllProfiles(allProfiles);
            }
        }
        int points = ledger.archivedBalance(profileKey);
        int storedPeak = myProfile.get("peak") instanceof Number
                ? ((Number) myProfile.get("peak")).intValue() : 0;
        int peak = Math.max(points, storedPeak);
        if (points > storedPeak) {
            myProfile.put("peak", points);
            allProfiles.put(profileKey, myProfile);
            saveAllProfiles(allProfiles);
        }
        // 显示名也从档案里取：改过名就以档案里那个为准
        String shownName = myProfile.get("name") == null
                ? requestedName : String.valueOf(myProfile.get("name"));
        long rechargeYuan = orderStore.paidYuan(shownName);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("playerName", shownName);
        data.put("avatar", myProfile.get("avatar") == null ? DEFAULT_AVATAR : myProfile.get("avatar"));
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
     * <p>键是设备 token，昵称另存在档案里当显示名 —— 改名不会另起一份档案。
     *
     * @param body {@code {playerName, avatar, title}}
     * @return 保存后的完整档案
     */
    public ApiResult saveLocalProfile(String body) {
        ProfileRequest request = parse(body, ProfileRequest.class);
        if (request == null) {
            throw new ApiException("参数错误");
        }
        String displayName = cleanName(request.playerName, DEFAULT_NAME);
        String profileKey = ledger.localKey();
        Map<String, Object> allProfiles = readAllProfiles();
        Map<String, Object> myProfile = copyEntry(allProfiles.get(profileKey));
        if (myProfile.isEmpty()) {
            myProfile = copyEntry(allProfiles.get(displayName));
        }
        myProfile.put("name", displayName);
        if (request.avatar != null) {
            myProfile.put("avatar", cleanAvatar(request.avatar));
        }
        if (request.title != null) {
            myProfile.put("title", cleanTitle(request.title));
        }
        allProfiles.put(profileKey, myProfile);
        saveAllProfiles(allProfiles);
        return loadLocalProfile(displayName);
    }

    /**
     * 头像存本机前的清洗：内置只认 a1 ~ a12；自定义头像则是前端裁成 48×48 后转出的
     * 图片 data URL，限制在 32KB 以内（48×48 的 JPEG 正常只有两三 KB），
     * 别的一律退回默认的 a1（麻将牌）。
     *
     * @param avatarValue 上报的头像字段
     * @return 能存下来的头像
     */
    private String cleanAvatar(String avatarValue) {
        String value = avatarValue == null ? "" : avatarValue.trim();
        if (value.matches(BUILT_IN_AVATAR_PATTERN)) {
            return value;
        }
        if (value.length() <= AVATAR_SAVE_MAX_CHARS && value.matches(DATA_URL_PATTERN)) {
            return value;
        }
        return DEFAULT_AVATAR;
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
     *
     * <p>VIP 等级和身份名两处原来各写了一遍同样的循环，这里收成一份。
     *
     * @param value      用来比大小的值
     * @param thresholds 阈值数组，必须从小到大排列
     * @return 命中的档位序号；一档都没到返回 0
     */
    private static int levelByThresholds(long value, long[] thresholds) {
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
     * @param points 当前积分（按历史最高分算，不掉档）
     * @return 身份名
     */
    private String identityName(int points) {
        int level = levelByThresholds(points, IDENTITY_POINT_THRESHOLDS);
        return IDENTITY_NAMES[level];
    }

    /**
     * 保存档案的请求体。
     *
     * <p>三个字段都可空：只改头像就只带 avatar，只改称号就只带 title。
     */
    public static class ProfileRequest {
        /** 昵称（显示名） */
        public String playerName;
        /** 头像：a1~a12 或 data URL */
        public String avatar;
        /** 称号 */
        public String title;
    }
}
