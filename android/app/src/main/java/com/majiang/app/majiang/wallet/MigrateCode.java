package com.majiang.app.majiang.wallet;

import com.majiang.app.security.IoUtil;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * 换手机移机码（爸爸 2026-12-04 口径：换机不常见，换了就只把积分带过去）。
 *
 * <p>为什么需要这个东西：分数账本按「设备 token」记在本机（{@link LedgerKey} / {@code ScoreArchive}），
 * 换一台手机就是另一份存档，旧分不会跟过来。这里做一张一次性纸条：
 * 旧手机把「昵称 + 当前积分 + 生成时间」签个名压成一串短码，新手机输入这串码就能把分写进自己的账本。
 *
 * <p>只迁积分，不带战绩、不带头像称号——新手机上这些本来就是空的，
 * 硬搬过去反而会跟本机的档案打架。
 *
 * <p>码长什么样：{@code MJ1-<载荷十六进制>-<签名十二位>}。
 * 用十六进制不用 Base64 是有意的：玩家是照着念、照着敲的，
 * 十六进制没有大小写和 {@code +/} 的歧义，念起来也不容易错。
 * 签名用内置密钥的 HMAC，改一个字符就对不上——挡不住铁了心反编译的人，
 * 但挡住「手打一串数字把分改成 99999」足够了。
 *
 * @author PC
 */
public final class MigrateCode {

    /** 码前缀：以后换签名算法就换版本号，老码自然失效 */
    private static final String PREFIX = "MJ1";
    /** 签名密钥：内置常量，跟设备无关，旧机新机算出来才一样 */
    private static final String SECRET = "qingdao-mahjong-migrate-v1#2026";
    /** 签名取前几位十六进制（48 位），够挡手改又不至于把码撑太长 */
    private static final int SIG_LEN = 12;
    /** 移机码有效期：90 天。旧手机里的码放太久就当过期，重新生成一张 */
    public static final long TTL_MS = 90L * 24 * 3600 * 1000;
    /** 分数上限：防止有人手搓一个天文数字进来（贷款都没这么高） */
    private static final int SCORE_LIMIT = 100_000;
    /** 称号最长 20 字：档案保存和移机码共用这一个上限，别各写一份 */
    public static final int TITLE_LIMIT = 20;

    /** 工具类，禁止实例化。 */
    private MigrateCode() {
    }

    /** 解出来的一张移机码 */
    public static final class Payload {
        /** 旧手机上的昵称（显示用，新机可以改名） */
        public final String name;
        /** 旧手机上的积分 */
        public final int score;
        /** 生成时间（毫秒） */
        public final long at;
        /** 旧手机上的历史最高积分：身份名按它算，带过去才不会一换机就掉身份 */
        public final int peak;
        /** 旧手机上的称号，空串表示没设 */
        public final String title;

        Payload(String name, int score, long at, int peak, String title) {
            this.name = name;
            this.score = score;
            this.at = at;
            this.peak = peak;
            this.title = title;
        }
    }

    /**
     * 生成移机码。
     *
     * <p>2026-12-10 爸爸口径：换机只带「积分 + 昵称 + 称号 + 历史最高积分」，战绩留在旧手机 ——
     * 战绩是几百条历史，塞进二维码既装不下也没必要；等级是充值算出来的派生值，不迁，新机重新算。
     *
     * @param rawName  昵称
     * @param score    当前积分（可以是负数：欠的分也一起带过去，不然等于白送）
     * @param at       生成时间，毫秒
     * @param peak     历史最高积分（决定身份名）
     * @param rawTitle 称号，可空
     * @return 移机码
     */
    public static String encode(String rawName, int score, long at, int peak, String rawTitle) {
        String name = WalletStore.cleanName(rawName);
        String title = cleanTitle(rawTitle);
        int safePeak = Math.max(-SCORE_LIMIT, Math.min(SCORE_LIMIT, peak));
        String body = name + "\n" + score + "\n" + at + "\n" + safePeak + "\n" + title;
        return PREFIX + "-" + IoUtil.hex(body.getBytes(StandardCharsets.UTF_8)) + "-" + sign(body);
    }

    /**
     * 解移机码。
     *
     * @param code 玩家输入的那串码（容忍前后空白和换行）
     * @param now  当前时间，毫秒
     * @return 解出来的载荷；格式不对、签名不对、过期、数值越界都返回 {@code null}
     */
    public static Payload decode(String code, long now) {
        String raw = code == null ? "" : code.trim();
        if (raw.isEmpty()) {
            return null;
        }
        String[] parts = raw.split("-");
        if (parts.length != 3 || !PREFIX.equals(parts[0])) {
            return null;
        }
        String body = fromHex(parts[1]);
        if (body == null || !sign(body).equals(parts[2])) {
            return null;
        }
        String[] fields = body.split("\n", -1);
        // 老码只有 3 段（昵称 / 积分 / 时间），2.0.182 之后是 5 段；两种都认，老码照样能迁
        if (fields.length != 3 && fields.length != 5) {
            return null;
        }
        int score;
        long at;
        int peak = 0;
        String title = "";
        try {
            score = Integer.parseInt(fields[1].trim());
            at = Long.parseLong(fields[2].trim());
            if (fields.length == 5) {
                peak = Integer.parseInt(fields[3].trim());
                title = cleanTitle(fields[4]);
            }
        } catch (NumberFormatException numberFormatException) {
            return null;
        }
        if (Math.abs((long) score) > SCORE_LIMIT || Math.abs((long) peak) > SCORE_LIMIT) {
            return null;
        }
        if (at <= 0 || now - at > TTL_MS) {
            return null;
        }
        return new Payload(WalletStore.cleanName(fields[0]), score, at, peak, title);
    }

    /**
     * 称号统一收拾：去掉首尾空白，最长 20 字（和档案保存那边同一个上限）。
     *
     * @param rawTitle 原始称号，可空
     * @return 收拾好的称号，空串表示没设
     */
    private static String cleanTitle(String rawTitle) {
        if (rawTitle == null) {
            return "";
        }
        String trimmed = rawTitle.trim();
        return trimmed.length() > TITLE_LIMIT ? trimmed.substring(0, TITLE_LIMIT) : trimmed;
    }

    /** 签名：HMAC-SHA256 取前 {@link #SIG_LEN} 位十六进制；算法不可用时给空串（decode 会当成签名不对） */
    private static String sign(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String full = IoUtil.hex(mac.doFinal(body.getBytes(StandardCharsets.UTF_8)));
            return full.substring(0, SIG_LEN);
        } catch (Exception exception) {
            return "";
        }
    }


    /**
     * 十六进制字符串转回字节数组。
     *
     * @param hexText 十六进制文本
     * @return 原始字节
     */
    private static String fromHex(String hexText) {
        if (hexText == null || hexText.isEmpty() || hexText.length() % 2 != 0) {
            return null;
        }
        byte[] out = new byte[hexText.length() / 2];
        for (int index = 0; index < out.length; index++) {
            int hi = Character.digit(hexText.charAt(index * 2), 16);
            int lo = Character.digit(hexText.charAt(index * 2 + 1), 16);
            if (hi < 0 || lo < 0) {
                return null;
            }
            out[index] = (byte) ((hi << 4) | lo);
        }
        return new String(out, StandardCharsets.UTF_8);
    }
}
