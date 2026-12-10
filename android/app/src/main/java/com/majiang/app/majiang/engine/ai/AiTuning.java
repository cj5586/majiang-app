package com.majiang.app.majiang.engine.ai;

/**
 * 三档电脑的强度参数表。
 * <p>
 * BUG-085 之前，三档的「强弱手感」散在 {@code MidAiStrategy} / {@code HighAiStrategy} /
 * {@code AiHelper#planRoute} 三处硬编码里，改一个数要翻三个文件，也没法做 A/B。
 * 现在所有跟强度相关的数字都收到这里，策略类只读常量，调参只动这一个文件。
 * <p>
 * 出牌评分的量纲（{@code BaseAiStrategy#chooseDiscard}）：
 * <pre>
 *   score = 向听 × 1000 − 进张 × ukeireWeight − 保留价值 + 危险度 × guard
 * </pre>
 * 所以「1 向听 = 1000」，而一张满危险（4）的牌在 guard=26 时要扣 104 分——
 * 相当于 0.1 向听、也相当于 15 张进张，高级电脑因此把智力全花在躲炮上，
 * 实测「中→高」没有任何优势（详见测试报告 BUG-085 与 03 页 TC-AI-01）。
 * <p>
 * 调参约束：
 * <ul>
 *   <li>三档必须单调——低级 &lt; 中级 &lt; 高级，靠 {@code AiSelfPlaySim} 回归；</li>
 *   <li>只动这里的数，不动规则（番型分值、258 / 平度 8 的判定顺序照旧）；</li>
 *   <li>低级的「新手错误」是产品定位，不参与调参。</li>
 * </ul>
 *
 * @author PC
 */
public final class AiTuning {

    /** 工具类，禁止实例化。 */
    private AiTuning() {
    }

    /* ------------------------------------------------------------------ */
    /* 出牌评分：进张权重                                                  */
    /* ------------------------------------------------------------------ */

    /**
     * 中级：一张进张值多少分（牌效为主）
     */
    public static final int MID_UKEIRE_WEIGHT = 4;

    /**
     * 高级：真进张更可信，权重略高
     */
    public static final int HIGH_UKEIRE_WEIGHT = 9;

    /* ------------------------------------------------------------------ */
    /* 出牌评分：防守权重 guard                                            */
    /* ------------------------------------------------------------------ */

    /**
     * 中级：手牌三向听以外才防，权重按危险度直接乘
     */
    public static final int MID_GUARD_FAR = 8;
    /**
     * 中级：两向听时轻防
     */
    public static final int MID_GUARD_MID = 4;

    /**
     * 高级：手牌还远（≥2 向听）时的防守权重。
     * <p>
     * BUG-085 前是 26：危险度 ×26 能压过 0.3 向听，等于「只要能躲炮就不提速」。
     * 实测低→中 +1.2 分/局、中→高 ≈0，全被这一项吃掉。收到 14 后
     * 满危险牌 ≈0.06 向听，仍是「能躲就躲」，但不再压过牌效。
     */
    public static final int HIGH_GUARD_FAR = 14;

    /**
     * 高级：已经一向听 / 听牌时的防守权重（和牌优先）
     */
    public static final int HIGH_GUARD_NEAR = 5;

    /**
     * 高级领先时把 guard 放大 4/3（分数拉开才需要守）
     */
    public static final int HIGH_GUARD_LEAD_NUM = 4;
    public static final int HIGH_GUARD_LEAD_DEN = 3;

    /**
     * 高级垫底时把 guard 收到 2/3（落后要敢冲）
     */
    public static final int HIGH_GUARD_LAST_NUM = 2;
    public static final int HIGH_GUARD_LAST_DEN = 3;

    /**
     * 牌墙剩这么多张起，海底捞优先，防守砍半
     */
    public static final int HIGH_WALL_END = 6;

    /* ------------------------------------------------------------------ */
    /* 高分路线：止损巡目与进张止损                                        */
    /* ------------------------------------------------------------------ */

    /**
     * 中级：高分路线最多走到的巡目
     */
    public static final int MID_ROUTE_GIVEUP_TURN = 8;

    /**
     * 高级：常态止损巡目。
     * <p>
     * BUG-085 前是 11（落后还给到 13），而七对 / 十三幺 / 十三不靠期间
     * {@code routeAllowsMeld} 一律禁吃碰——前十巡全在自断提速手段，
     * 中局才发现做不成再回标准型，已经晚了一手。
     */
    public static final int HIGH_ROUTE_GIVEUP_TURN = 9;
    /**
     * 高级领先：更早收手做标准型
     */
    public static final int HIGH_ROUTE_GIVEUP_TURN_LEAD = 7;
    /**
     * 高级垫底：也只多给一巡，不再拖到 13
     */
    public static final int HIGH_ROUTE_GIVEUP_TURN_LAST = 10;

    /**
     * 进张止损：标准型已经到一向听（或更好）时，不再为了大牌拆手牌。
     * <p>
     * 报告建议的「不要只按巡目止损」，这是其中一条：手牌本来就快成了，
     * 大牌路线价值再高也不该把它拆回去。
     */
    public static final int HIGH_ROUTE_GIVEUP_SHANTEN = 1;

    /**
     * 七对 / 十三幺 / 十三不靠 这些「必须门清」的路线，只在前这么多巡守。
     * <p>
     * 过了这个巡目还没做成，就放开吃碰（{@link AiHelper#planRoute} 直接回标准型），
     * 别再为了门清空耗前十巡的提速机会。
     */
    public static final int HIGH_CLOSED_ROUTE_TURNS = 6;

    /* ------------------------------------------------------------------ */
    /* 高分路线：阈值（异色张数 / 特殊牌型距离）                            */
    /* ------------------------------------------------------------------ */

    /**
     * 中级：走清一色 / 混一色时允许的异色张数
     */
    public static final int MID_SUIT_MAX_OFF = 3;
    /**
     * 高级：异色张数放宽到 5（中级 3）。
     * <p>
     * A/B 过 4：做大牌的成功率补不回拆手的损失，高级均分反而从 +0.55 掉到 +0.33 一档，
     * 所以维持 5 不动——高级的赢分本来就靠大牌，收太紧等于把长板砍掉。
     */
    public static final int HIGH_SUIT_MAX_OFF = 5;

    /**
     * 中级：十三幺 / 十三不靠 的起手距离门槛
     */
    public static final int MID_ORPHAN_MAX_DIST = 2;
    public static final int MID_UNRELATED_MAX_DIST = 1;
    /**
     * 高级：放宽到 3 / 2（中级 2 / 1），起手异色多也敢拆
     */
    public static final int HIGH_ORPHAN_MAX_DIST = 3;
    public static final int HIGH_UNRELATED_MAX_DIST = 2;

    /**
     * 中级：有这么多对子、且七对向听够近才走七对
     */
    public static final int MID_SEVEN_PAIRS_MIN_PAIRS = 4;
    public static final int MID_SEVEN_PAIRS_MAX_DIST = 2;
    /**
     * 高级：三对、三向听就敢往七对拐（七对不要求 258 将，番也大）
     */
    public static final int HIGH_SEVEN_PAIRS_MIN_PAIRS = 3;
    public static final int HIGH_SEVEN_PAIRS_MAX_DIST = 3;

    /* ------------------------------------------------------------------ */
    /* 杠                                                                  */
    /* ------------------------------------------------------------------ */

    /**
     * 高级：中张补杠「缓一缓」的向听线。
     * <p>
     * 杠分当场结清（庄家翻倍），缓一手就是白送；BUG-085 前这里比中级还严
     * （中级 ≤1 就杠，高级 ≤2 就缓），现在和中级对齐。
     */
    public static final int HIGH_BUGANG_MAX_SHANTEN = 1;

    /* ------------------------------------------------------------------ */
    /* 让牌（放掉别人的小胡等自摸）                                        */
    /* ------------------------------------------------------------------ */

    /**
     * 高级是否启用让牌。
     * <p>
     * 让牌本身是负期望（{@code shouldYieldWin} 的老注释就写着），BUG-085 实测里
     * 高级输就输在这种「多拿几分」上。默认关掉，留着开关做 A/B。
     */
    public static final boolean HIGH_YIELD_WIN = false;

    /* ------------------------------------------------------------------ */
    /* 工具                                                                */
    /* ------------------------------------------------------------------ */

    /**
     * 高级的路线止损巡目：按分数局势分三档
     */
    public static int highRouteGiveUpTurn(AiContext context) {
        if (!context.hasScoreSpread()) {
            return HIGH_ROUTE_GIVEUP_TURN;
        }
        if (context.rank() == 0) {
            return HIGH_ROUTE_GIVEUP_TURN_LEAD;
        }
        if (context.rank() >= 2) {
            return HIGH_ROUTE_GIVEUP_TURN_LAST;
        }
        return HIGH_ROUTE_GIVEUP_TURN;
    }
}
