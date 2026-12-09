package probe;

import com.majiang.app.majiang.entity.MeldType;
import com.majiang.app.majiang.rule.*;

import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * 用安卓 rule 包跑出一批「标准答案」，供 iOS Swift 版逐条对账。
 *
 * 输出分三段：
 *   1. cases   —— 每种输入的 counts / 花牌 / 混牌 / 副露 / 规则开关，以及判定的期望结果；
 *   2. shapes  —— 向听、听牌、进张的输入与期望值；
 *   3. wall    —— 固定种子下洗牌、骰子、摸牌、翻混、跳牌、从尾取牌的期望序列。
 *
 * 期望值是这份文件的唯一价值：Swift 侧读同一份输入重算，逐项比对即可。
 * 规则改了口径（RULES.md 第 4 节），先改安卓、再跑这个脚本、再让 Swift 追平。
 */
public class Main {

    public static void main(String[] args) throws Exception {
        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append("  \"source\": \"android rule package, JDK 1.8\",\n");
        sb.append("  \"wall\": ").append(wallFixtures()).append(",\n");
        sb.append("  \"cases\": [\n    ").append(cases()).append("],\n");
        sb.append("  \"shapes\": [").append(shapes()).append("]\n");
        sb.append("}\n");
        PrintWriter pw = new PrintWriter(new OutputStreamWriter(
                new FileOutputStream(args[0]), "UTF-8"));
        pw.print(sb.toString());
        pw.close();
        System.out.println("写出 " + args[0]);
    }

    // ---------- 工具 ----------

    static int[] counts(int... codes) {
        int[] c = new int[Tile.KIND_COUNT];
        for (int code : codes) {
            c[code]++;
        }
        return c;
    }

    static String q(String s) {
        if (s == null) return "null";
        StringBuilder b = new StringBuilder("\"");
        for (char ch : s.toCharArray()) {
            if (ch == '"' || ch == '\\') b.append('\\').append(ch);
            else if (ch == '\n') b.append("\\n");
            else b.append(ch);
        }
        return b.append('"').toString();
    }

    static String intArray(int[] a) {
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < a.length; i++) {
            if (i > 0) b.append(',');
            b.append(a[i]);
        }
        return b.append(']').toString();
    }

    static String expectOf(WinInfo info) {
        StringBuilder b = new StringBuilder();
        b.append("{\"win\":").append(info.isWin());
        b.append(",\"types\":[");
        List<String> ts = info.getTypes();
        for (int i = 0; i < ts.size(); i++) {
            if (i > 0) b.append(',');
            b.append(q(ts.get(i)));
        }
        b.append("],\"base\":").append(info.getBase());
        b.append(",\"multiplier\":").append(info.getMultiplier());
        b.append(",\"score\":").append(info.getScore());
        b.append(",\"reason\":").append(info.getReason() == null ? "null" : q(info.getReason()));
        return b.append('}').toString();
    }

    /** 一次判定的完整描述：输入 + 期望 */
    static String caseJson(String name, int[] c, int flowers, GameSettings st,
                           List<Meld> melds, boolean selfDraw,
                           boolean kouTingHu, boolean huangZhuangDouble) {
        WinContext ctx = HandAnalyzer.buildContext(c, flowers, 0, melds, st, selfDraw);
        ctx.setKouTingHu(kouTingHu);
        ctx.setHuangZhuangDouble(huangZhuangDouble);
        WinInfo info = HandAnalyzer.evaluate(ctx);

        StringBuilder b = new StringBuilder();
        b.append("{\"name\":").append(q(name));
        b.append(",\"counts\":").append(intArray(c));
        b.append(",\"flowers\":").append(flowers);
        b.append(",\"hunEnabled\":").append(st.isHunEnabled());
        b.append(",\"hunCode\":").append(st.getHunCode());
        b.append(",\"require258\":").append(st.isRequire258());
        b.append(",\"pingDu8\":").append(st.isPingDu8());
        b.append(",\"selfDraw\":").append(selfDraw);
        b.append(",\"kouTingHu\":").append(kouTingHu);
        b.append(",\"huangZhuangDouble\":").append(huangZhuangDouble);
        b.append(",\"melds\":[");
        for (int i = 0; i < melds.size(); i++) {
            if (i > 0) b.append(',');
            Meld m = melds.get(i);
            b.append("{\"type\":").append(q(m.getType().name()));
            b.append(",\"code\":").append(m.code()).append('}');
        }
        b.append("],\"expect\":").append(expectOf(info)).append('}');
        return b.toString();
    }

    static List<Meld> pengs(int... codes) {
        List<Meld> list = new ArrayList<Meld>();
        int id = 900;
        for (int code : codes) {
            List<TileItem> ts = new ArrayList<TileItem>();
            for (int i = 0; i < 3; i++) ts.add(new TileItem(id++, code));
            list.add(new Meld(MeldType.PENG, ts, 0, code));
        }
        return list;
    }

    // ---------- 牌墙 ----------

    static String wallFixtures() {
        StringBuilder b = new StringBuilder("[");

        // 1) 固定种子：骰子 + 前 20 张
        Wall w = new Wall(new java.util.Random(12345L));
        b.append("{\"kind\":\"deal\",\"seed\":12345,\"skipStacks\":0,\"draws\":20,");
        b.append("\"expect\":{\"diceA\":").append(w.getDiceA());
        b.append(",\"diceB\":").append(w.getDiceB());
        b.append(",\"codes\":[");
        for (int i = 0; i < 20; i++) {
            TileItem t = w.draw();
            if (i > 0) b.append(',');
            b.append(t == null ? -1 : t.getCode());
        }
        b.append("],\"remaining\":").append(w.remaining());
        b.append(",\"frontTaken\":").append(w.getFrontTaken()).append("}}");

        // 2) 开门 + 翻混 + 正面摸 + 尾部取
        Wall w2 = new Wall(new java.util.Random(777L));
        w2.skipFrontStacks(5);
        TileItem flip = w2.flipFromTail(7);
        b.append(",{\"kind\":\"flip\",\"seed\":777,\"skipStacks\":5,\"flipStacks\":7,\"draws\":6,\"tails\":3,");
        b.append("\"expect\":{\"flipCode\":").append(flip == null ? -1 : flip.getCode());
        b.append(",\"flipSlot\":").append(w2.getFlippedSlot());
        b.append(",\"hun\":").append(flip == null ? -1 : Wall.hunOf(flip.getCode()));
        b.append(",\"codes\":[");
        for (int i = 0; i < 6; i++) {
            TileItem t = w2.draw();
            if (i > 0) b.append(',');
            b.append(t == null ? -1 : t.getCode());
        }
        b.append("],\"tails\":[");
        for (int i = 0; i < 3; i++) {
            TileItem t = w2.drawFromTail();
            if (i > 0) b.append(',');
            b.append(t == null ? -1 : t.getCode());
        }
        b.append("],\"remaining\":").append(w2.remaining());
        b.append(",\"tailTaken\":").append(w2.getTailTaken()).append("}}");

        // 3) 庄家跳牌：留洞、洞位、剩余张数
        Wall w3 = new Wall(new java.util.Random(888L));
        w3.skipFrontStacks(6);
        TileItem first = w3.draw();
        TileItem jump = w3.drawJump();
        b.append(",{\"kind\":\"jump\",\"seed\":888,\"skipStacks\":6,");
        b.append("\"expect\":{\"first\":").append(first == null ? -1 : first.getCode());
        b.append(",\"jump\":").append(jump == null ? -1 : jump.getCode());
        b.append(",\"holeStacks\":[");
        List<Integer> hs = w3.getHoleStacks();
        for (int i = 0; i < hs.size(); i++) {
            if (i > 0) b.append(',');
            b.append(hs.get(i));
        }
        b.append("],\"remaining\":").append(w3.remaining()).append("}}");

        return b.append(']').toString();
    }

    // ---------- 胡牌计分 ----------

    static String cases() {
        List<String> out = new ArrayList<String>();
        List<Meld> none = new ArrayList<Meld>();

        GameSettings plain = new GameSettings();
        GameSettings need258 = new GameSettings();
        need258.setRequire258(true);

        // 1 屁胡：123万 456万 789筒 123条 + 55条将（不构成龙 / 凤）
        out.add(caseJson("屁胡-258将", counts(0, 1, 2, 3, 4, 5, 24, 25, 26, 9, 10, 11, 13, 13),
                0, need258, none, true, false, false));

        // 2 对对胡 + 清一色：四副万子刻子 + 5万将
        out.add(caseJson("对对胡-清一色", counts(0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4),
                0, plain, none, true, false, false));

        // 3 七对 + 清一色
        out.add(caseJson("七对-清一色", counts(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6),
                0, plain, none, true, false, false));

        // 4 豪华七对（一组四张）
        out.add(caseJson("豪华七对", counts(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5),
                0, plain, none, true, false, false));

        // 5 十三幺（多一张 1 万）
        out.add(caseJson("十三幺", counts(0, 0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33),
                0, plain, none, true, false, false));

        // 6 十三不靠（每门隔三、字牌各一）
        out.add(caseJson("十三不靠", counts(0, 3, 6, 9, 12, 15, 18, 21, 24, 27, 28, 29, 30, 31),
                0, plain, none, true, false, false));

        // 7 四混满贯（混 = 1 万，手里四张）
        GameSettings hun4 = new GameSettings();
        hun4.setHunCode(0);
        out.add(caseJson("四混满贯", counts(0, 0, 0, 0, 1, 2, 3, 9, 10, 11, 18, 19, 20, 27),
                0, hun4, none, true, false, false));

        // 8 平度 8 不达标
        GameSettings pd8 = new GameSettings();
        pd8.setPingDu8(true);
        out.add(caseJson("平度8不达", counts(9, 10, 11, 12, 13, 14, 15, 0, 1, 2, 3, 3, 3, 4),
                0, pd8, none, true, false, false));

        // 9 258 将不达标（东东作将，无结构牌型）
        out.add(caseJson("258将不达", counts(0, 1, 2, 3, 4, 5, 24, 25, 26, 9, 10, 11, 27, 27),
                0, need258, none, true, false, false));

        // 10 两张花牌作将（普通牌 12 张）
        out.add(caseJson("花牌作将", counts(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11),
                2, plain, none, true, false, false));

        // 11 青龙（123 456 789 同门 + 123 条 + 55 条将）
        out.add(caseJson("青龙", counts(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 13),
                0, plain, none, true, false, false));

        // 12 大三元（三副箭牌刻子 + 123万 + 11条将）
        out.add(caseJson("大三元", counts(31, 31, 31, 32, 32, 32, 33, 33, 33, 0, 1, 2, 9, 9),
                0, plain, none, true, false, false));

        // 13 混一色（万子 111 234 567 + 东东东 + 南南，不成龙）
        out.add(caseJson("混一色", counts(0, 0, 0, 1, 2, 3, 4, 5, 6, 27, 27, 27, 28, 28),
                0, plain, none, true, false, false));

        // 14 混将：4 副露 + 手里两张混
        GameSettings hunPair = new GameSettings();
        hunPair.setHunCode(0);
        out.add(caseJson("混将-手把一", counts(0, 0), 0, hunPair, pengs(9, 12, 18, 21),
                true, false, false));

        // 15 混符：三张混自己凑一坎 + 三副面子 + 一对将
        out.add(caseJson("混符", counts(0, 0, 0, 9, 10, 11, 18, 19, 20, 27, 27, 27, 31, 31),
                0, hunPair, none, true, false, false));

        // 16 倍数：扣听 + 荒庄翻倍（屁胡 x4）
        out.add(caseJson("扣听+荒庄翻倍", counts(0, 1, 2, 3, 4, 5, 24, 25, 26, 9, 10, 11, 13, 13),
                0, plain, none, true, true, true));

        // 17 四暗刻（四副自己摸成的刻子 + 5万将）
        out.add(caseJson("四暗刻", counts(0, 0, 0, 1, 1, 1, 2, 2, 2, 3, 3, 3, 4, 4),
                0, plain, none, false, false, false));

        // 18 接炮（selfDraw=false）
        out.add(caseJson("接炮-屁胡", counts(0, 1, 2, 3, 4, 5, 24, 25, 26, 9, 10, 11, 13, 13),
                0, plain, none, false, false, false));

        StringBuilder b = new StringBuilder();
        for (int i = 0; i < out.size(); i++) {
            if (i > 0) b.append(",\n    ");
            b.append(out.get(i));
        }
        return b.toString();
    }

    // ---------- 向听 / 听牌 / 进张 ----------

    static String shapes() {
        StringBuilder b = new StringBuilder();
        b.append(shapeJson("标准型13张", counts(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 13), 0, 0, 0));
        b.append(",").append(shapeJson("七对向听", counts(0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 6, 7), 0, 0, 0));
        b.append(",").append(shapeJson("十三幺13种", counts(0, 0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32), 0, 0, 0));
        b.append(",").append(shapeJson("带花牌手牌", counts(9, 10, 11, 18, 19, 20, 27, 27), 2, 0, 3));
        b.append(",").append(shapeJson("两面子+搭子", counts(0, 1, 2, 3, 4, 5, 9, 10, 13, 14, 18, 18, 19), 0, 0, 0));
        return b.toString();
    }

    static String shapeJson(String name, int[] c, int flowers, int hun, int melds) {
        int shanten = HandShape.shanten(c, melds, hun);
        int[] winCounts = c.clone();
        List<Integer> winning = HandShape.winningTiles(winCounts, melds, hun);
        int[] ukeCounts = c.clone();
        int uke = HandShape.ukeire(ukeCounts, melds, hun);
        StringBuilder b = new StringBuilder();
        b.append("{\"name\":").append(q(name));
        b.append(",\"counts\":").append(intArray(c));
        b.append(",\"flowers\":").append(flowers);
        b.append(",\"hun\":").append(hun);
        b.append(",\"melds\":").append(melds);
        b.append(",\"expect\":{\"shanten\":").append(shanten);
        b.append(",\"ukeire\":").append(uke);
        b.append(",\"winningTiles\":[");
        for (int i = 0; i < winning.size(); i++) {
            if (i > 0) b.append(',');
            b.append(winning.get(i));
        }
        return b.append("]}}").toString();
    }
}
