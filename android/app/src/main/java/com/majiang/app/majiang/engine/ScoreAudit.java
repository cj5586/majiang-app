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
 * @author PC
 */
public final class ScoreAudit {

    /** 单人一局的波动上限：超过就单独告警（不是判负，是提示回查倍数） */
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
                        + " 分，超过单人上限 " + MAX_HAND_DELTA + "，请回查番型倍数";
            }
        }
        return null;
    }
}
