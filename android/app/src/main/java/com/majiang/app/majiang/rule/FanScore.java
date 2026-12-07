package com.majiang.app.majiang.rule;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 番型分值常量表（O-09）。
 *
 * <p>为什么要有这张表：分值以前是「{@code cand.types.add("清一色(10)")} + {@code cand.points += 10}」
 * 两处各写一遍数字，改一处漏一处就会出现「显示 10 分、实算 5 分」这种对不上账的错，
 * 而且散在几百行里没人能一眼看全。现在名字和分值绑在一个 {@link Fan} 上，
 * 由 {@link HandAnalyzer} 统一写入，两者不可能再分叉。
 *
 * <p>**这张表只做搬运，不发明数值**：每个数都等于抽取当时 {@code HandAnalyzer} 里算的值，
 * {@code FanScoreTableTest} 会把整张表钉死。要改分值是产品口径，先改 RULES.md 第 4 节、
 * 再改这里、再改那个测试，三步一起走。
 */
public final class FanScore {

    /** 屁胡底分：所有胡牌先记 2 分，命中的番型再各自往上加 */
    public static final int BASE = 2;

    // —— 万能牌 / 七对 / 十三幺 / 十三不靠 ——
    public static final Fan SI_HUN_MAN_GUAN = new Fan("四混满贯", 20);
    public static final Fan HUN_JIANG = new Fan("混将", 5);
    public static final Fan HUN_FU = new Fan("混符", 10);
    public static final Fan QI_DUI = new Fan("七对", 5);
    public static final Fan HAO_HUA_QI_DUI = new Fan("豪华七对", 10);
    public static final Fan CHAO_JI_HAO_HUA_QI_DUI = new Fan("超级豪华七对", 15);
    public static final Fan SHI_SAN_YAO = new Fan("十三幺", 10);
    public static final Fan SHI_SAN_BU_KAO = new Fan("十三不靠", 20);

    // —— 刻子 / 花色 / 三元四喜 ——
    public static final Fan DUI_DUI_HU = new Fan("对对胡", 5);
    public static final Fan YAO_JIU_DUI_DAO = new Fan("幺九对倒", 10);
    public static final Fan SAN_AN_KE = new Fan("三暗刻", 5);
    public static final Fan SI_AN_KE = new Fan("四暗刻", 10);
    public static final Fan DA_SAN_YUAN = new Fan("大三元", 20);
    public static final Fan XIAO_SAN_YUAN = new Fan("小三元", 10);
    public static final Fan DA_SI_XI = new Fan("大四喜", 20);
    public static final Fan XIAO_SI_XI = new Fan("小四喜", 10);
    public static final Fan ZI_YI_SE = new Fan("字一色", 10);
    public static final Fan QING_YI_SE = new Fan("清一色", 10);
    public static final Fan HUN_YI_SE = new Fan("混一色", 5);

    // —— 龙 / 凤 ——
    public static final Fan QING_LONG = new Fan("青龙", 10);
    public static final Fan HUN_LONG = new Fan("混龙", 5);
    public static final Fan QING_FENG = new Fan("清凤", 10);
    public static final Fan HUN_FENG = new Fan("混凤", 5);

    // —— 与牌型无关的胡法 ——
    public static final Fan TIAN_HU = new Fan("天胡", 20);
    public static final Fan DI_HU = new Fan("地胡", 10);
    public static final Fan SHOU_BA_YI = new Fan("手把一", 5);
    public static final Fan GANG_SHANG_KAI_HUA = new Fan("杠上开花", 5);
    public static final Fan HAI_DI_LAO = new Fan("海底捞", 5);
    public static final Fan QIANG_GANG_HU = new Fan("抢杠胡", 5);

    /** 屁胡只是给前端显示的名字，分值为 0（2 分底分已经在 {@link #BASE} 里） */
    public static final Fan PI_HU = new Fan("屁胡", 0);

    /** 全部番型，供自检与测试遍历 */
    public static final List<Fan> ALL = Collections.unmodifiableList(Arrays.asList(
            SI_HUN_MAN_GUAN, HUN_JIANG, HUN_FU, QI_DUI, HAO_HUA_QI_DUI, CHAO_JI_HAO_HUA_QI_DUI,
            SHI_SAN_YAO, SHI_SAN_BU_KAO, DUI_DUI_HU, YAO_JIU_DUI_DAO, SAN_AN_KE, SI_AN_KE,
            DA_SAN_YUAN, XIAO_SAN_YUAN, DA_SI_XI, XIAO_SI_XI, ZI_YI_SE, QING_YI_SE, HUN_YI_SE,
            QING_LONG, HUN_LONG, QING_FENG, HUN_FENG, TIAN_HU, DI_HU, SHOU_BA_YI,
            GANG_SHANG_KAI_HUA, HAI_DI_LAO, QIANG_GANG_HU, PI_HU));

    /** 工具类，禁止实例化。 */
    private FanScore() {
    }

    /**
     * 一个番型：名字 + 分值绑在一起。
     *
     * <p>{@link #toString()} 就是前端和结算页认识的「清一色(10)」格式，
     * 所以牌型名字和数字只可能来自同一处。
     */
    public static final class Fan {

        private final String name;
        private final int score;

        Fan(String name, int score) {
            this.name = name;
            this.score = score;
        }

        public String name() {
            return name;
        }

        public int score() {
            return score;
        }

        /** 「清一色(10)」；0 分的（屁胡）只给名字 */
        @Override
        public String toString() {
            return score == 0 ? name : name + "(" + score + ")";
        }
    }
}
