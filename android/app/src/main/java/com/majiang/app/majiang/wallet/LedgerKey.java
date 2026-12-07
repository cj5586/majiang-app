package com.majiang.app.majiang.wallet;

/**
 * 账本主键（BUG-056 / O-31）：真人的分按「设备 token」记账，昵称只做显示。
 *
 * <p>为什么换主键：昵称不唯一、也没有注册，早期把昵称当主键，
 * 于是「昵称从 5 字放宽到 8 字」之后只能靠「前 5 字相同 = 同一个人」去猜老账归属，
 * 一台手机上两个前缀相同的人会把账吞成一笔（BUG-056）。
 * 设备 token 是 {@code DeviceIdentity} 一机一份、终身不变的串，
 * 换名字、重启、换 WiFi 都不变，天然的玩家主键。
 *
 * <p>键前缀：
 * <ul>
 *   <li>{@code d:} + 设备 token —— 正常路径；</li>
 *   <li>{@code n:} + 昵称 —— 拿不到 token 时的退路（老客户端、单元测试里的假玩家）；</li>
 *   <li>没有前缀的键是升级前的老账（按昵称记的），读出时直接丢弃，不再参与计算。</li>
 * </ul>
 *
 * @author PC
 */
public final class LedgerKey {

    /** 设备 token 前缀 */
    private static final String DEVICE = "d:";
    /** 昵称退路前缀 */
    private static final String NAME = "n:";
    /**
     * 系统科目前缀（2026-12-07）：不是玩家，是账本用来吸差额的公共科目
     * （例如「托管差额」）。它不是老账，读出时必须保留。
     */
    private static final String SYSTEM = "s:";

    /** 工具类，禁止实例化。 */
    private LedgerKey() {
    }

    /**
     * 设备 token → 账本键。
     *
     * @param token 设备 token，可为 null / 空
     * @return 键；token 为空时返回 null（调用方应改用 {@link #ofName(String)}）
     */
    public static String ofDevice(String token) {
        String trimmedToken = token == null ? "" : token.trim();
        return trimmedToken.isEmpty() ? null : DEVICE + trimmedToken;
    }

    /**
     * 昵称 → 账本键（只在没有设备 token 时用）。
     *
     * @param rawName 昵称
     * @return 键
     */
    public static String ofName(String rawName) {
        return NAME + WalletStore.cleanName(rawName);
    }

    /**
     * 有 token 用 token，没有就退回昵称。
     *
     * @param token   设备 token，可为 null
     * @param rawName 昵称
     * @return 账本键
     */
    public static String of(String token, String rawName) {
        String byToken = ofDevice(token);
        return byToken != null ? byToken : ofName(rawName);
    }

    /**
     * 是不是升级前按昵称记的老账（没有任何前缀）。
     *
     * @param key 存档里的键
     * @return 老账返回 true
     */
    public static boolean isLegacy(String key) {
        return key != null && !key.startsWith(DEVICE) && !key.startsWith(NAME)
                && !key.startsWith(SYSTEM);
    }

    /**
     * 系统科目 → 账本键（不是玩家，用来吸差额，保证账本整体平）。
     *
     * @param code 科目代号
     * @return 键
     */
    public static String ofSystem(String code) {
        return SYSTEM + code;
    }
}
