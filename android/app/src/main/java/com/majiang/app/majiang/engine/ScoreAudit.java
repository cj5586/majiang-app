package com.majiang.app.majiang.engine;

/**
 * 一局打完的分数对账（BUG-057）。
 *
 * <p>麻将是一笔零和账：一局里四家的净变化加起来必须是 0——你赢的每一分都是别人输的。
 * 只要不为 0，就不是「分算错了」这么简单，而是有一笔**记重了或者漏了**：
 * 掉线重进重复结算、动作接口重放、退款回滚写了两遍，都会在这里露头。
 *
 * <p>分是整数，没有四舍五入的余地，所以容差就是 0；不设「差几分算正常」——
 * 留容差等于给重复落账开口子。
 *
 * <p>另一条是单人波动上限：青岛麻将一局常见几十到一两百，超过 {@link #MAX_HAND_DELTA}
 * 的多半是倍数算错（混一色叠四混、庄家翻倍连乘），单独告警便于回查。
 *
 * <p>BUG-062：这条提示会在**合法大牌**上亮起来，别把它当错误看。
 * 收付算法见 {@code ScoreBook.huPays}：自摸时三家各付一份，付款方或赢家是庄家则 ×2，
 * 所以庄家自摸一局进账 = 单副分 ×2×3 = 单副分 ×6；「四混+清一色」单副 47 分就是 282 分，
 * 再叠荒庄翻倍（下局翻倍）能到 564 分。
 *
 * <p>所以线上限按「合法大牌打满」定在 600（2026-12-03 用户拍板：600 分，基本不会有人一局超过）。
 * 原来写 200 是按常见局估的，庄家自摸一局就必亮，告警成噪声反而盖住真问题。
 * 这条线只是**提示**、不判负；真正的错账由上面的零和校验（合计必须 0、容差 0）兜住，
 * 抬线不会漏账，只是少喊。
 *
 * @author PC
 */
public final class ScoreAudit {

    /**
     * 单人一局的波动提示线：超过就单独写一条（不是判负，是提示回查倍数）。
     *
     * <p>600 = 合法大牌打满的余量：庄家自摸 = 单副分 ×6，荒庄再 ×2，
     * 「四混+清一色」47 分算到 564；再高基本只剩记错账（2026-12-03 用户拍板 600）。
     */
    public static final int MAX_HAND_DELTA = 600;

    /** 工具类，禁止实例化。 */
    private ScoreAudit() {
    }

    /**
     * 对一局的四家净变化做体检（用默认提示线）。
     *
     * @param deltas 四个座位本局的净变化（可以带负数：输超了就是负数，靠看广告/充值补正）
     * @return 有问题返回说明；账对得上返回 {@code null}
     */
    public static String check(int[] deltas) {
        return check(deltas, MAX_HAND_DELTA);
    }

    /**
     * 对一局的四家净变化做体检（提示线由本局牌型算出来）。
     *
     * <p>BUG-062 二次复核：固定 600 还是会被合法大牌顶穿——扣听 ×2 与荒庄 ×2 会叠乘，
     * 庄家自摸再 ×6，单副 47 分就能走到 1128。所以提示线不写死，
     * 由结算处按「本局最大赢家得分 ×6（庄家自摸）+ 杠花余量」现算：
     * 牌越大线越高，真正的重复落账（多写一遍、重放一次）照样越线。
     *
     * @param deltas 四个座位本局的净变化
     * @param limit  本局允许的单人最大波动，小于等于 0 时按 {@link #MAX_HAND_DELTA}
     * @return 有问题返回说明；账对得上返回 {@code null}
     */
    public static String check(int[] deltas, int limit) {
        if (deltas == null || deltas.length != 4) {
            return "对账异常：本局分数快照不完整";
        }
        int sum = 0;
        for (int delta : deltas) {
            sum += delta;
        }
        if (sum != 0) {
            return "对账异常：四家净变化合计 " + sum + " 分（应为 0），疑似重复落账或漏记";
        }
        int line = limit > 0 ? limit : MAX_HAND_DELTA;
        for (int seat = 0; seat < deltas.length; seat++) {
            if (Math.abs(deltas[seat]) > line) {
                return "对账提示：" + seat + " 号位本局 " + deltas[seat]
                        + " 分，超过本局提示线 " + line + "，请回查番型倍数"
                        + "（庄家自摸是单副分 ×6、扣听与荒庄各 ×2 会叠乘，大牌触顶属正常，不一定是错）";
            }
        }
        return null;
    }
}
