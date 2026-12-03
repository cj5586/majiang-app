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
 * 再叠荒庄翻倍（下局翻倍）能到 564 分。200 这个线只适合「常见局」，大牌触顶属正常。
 * 线上限到底提到多少、还是改成按牌型理论上限动态算，属产品口径，待定后只改这个常量。
 *
 * @author PC
 */
public final class ScoreAudit {

    /** 单人一局的波动提示线：超过就单独写一条（不是判负，是提示回查倍数；合法大牌也会触顶，见类注释） */
    public static final int MAX_HAND_DELTA = 200;

    private ScoreAudit() {
    }

    /**
     * 对一局的四家净变化做体检。
     *
     * @param deltas 四个座位本局的净变化（可以带负数：输超了就是负数，靠看广告/充值补正）
     * @return 有问题返回说明；账对得上返回 {@code null}
     */
    public static String check(int[] deltas) {
        if (deltas == null || deltas.length != 4) {
            return "对账异常：本局分数快照不完整";
        }
        int sum = 0;
        for (int d : deltas) {
            sum += d;
        }
        if (sum != 0) {
            return "对账异常：四家净变化合计 " + sum + " 分（应为 0），疑似重复落账或漏记";
        }
        for (int seat = 0; seat < deltas.length; seat++) {
            if (Math.abs(deltas[seat]) > MAX_HAND_DELTA) {
                return "对账提示：" + seat + " 号位本局 " + deltas[seat]
                        + " 分，超过单人上限 " + MAX_HAND_DELTA + "，请回查番型倍数"
                        + "（庄家自摸是单副分 ×6、荒庄翻倍再 ×2，大牌触顶属正常，不一定是错）";
            }
        }
        return null;
    }
}
