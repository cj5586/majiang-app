package com.majiang.app.majiang.rule;

/**
 * 牌的编码约定（0 ~ 35）：
 * 0-8   万 1-9
 * 9-17  条 1-9
 * 18-26 筒 1-9
 * 27-30 东 南 西 北
 * 31-33 中 发 白
 * 34    花牌「春」
 * 35    花牌「夏」
 *
 * 数牌 + 字牌共 34 种，称为「普通牌」；花牌单独处理，不参与牌型构成（可作将）。
 * @author PC
 */
public final class Tile {

    public static final int KIND_COUNT = 34;
    public static final int FLOWER_SPRING = 34;
    public static final int FLOWER_SUMMER = 35;

    public static final int SUIT_WAN = 0;
    public static final int SUIT_TIAO = 1;
    public static final int SUIT_TONG = 2;

    private static final String[] NUM_SUIT_NAME = {"万", "条", "筒"};
    private static final String[] HONOR_NAME = {"东", "南", "西", "北", "中", "发", "白"};
    private static final String[] FLOWER_NAME = {"春", "夏"};

    /** 工具类，禁止实例化。 */
    private Tile() {
    }

    /** 是否为花牌 */
    public static boolean isFlower(int code) {
        return code == FLOWER_SPRING || code == FLOWER_SUMMER;
    }

    /** 是否为数牌（万条筒） */
    public static boolean isNumber(int code) {
        return code >= 0 && code <= 26;
    }

    /** 是否为字牌（风牌 + 箭牌） */
    public static boolean isHonor(int code) {
        return code >= 27 && code <= 33;
    }

    /** 花色：0 万 / 1 条 / 2 筒 / -1 字牌或花牌 */
    public static int suit(int code) {
        return isNumber(code) ? code / 9 : -1;
    }

    /** 点数：数牌 1-9，字牌与花牌返回 0 */
    public static int rank(int code) {
        return isNumber(code) ? code % 9 + 1 : 0;
    }

    /** 是否为幺九牌（1、9 与全部字牌） */
    public static boolean isTerminalOrHonor(int code) {
        return isHonor(code) || (isNumber(code) && (rank(code) == 1 || rank(code) == 9));
    }

    /** 是否为 2、5、8（小胡将牌要求） */
    public static boolean is258(int code) {
        if (!isNumber(code)) {
            return false;
        }
        int tileRank = rank(code);
        return tileRank == 2 || tileRank == 5 || tileRank == 8;
    }

    public static String name(int code) {
        if (isNumber(code)) {
            return rank(code) + NUM_SUIT_NAME[suit(code)];
        }
        if (isHonor(code)) {
            return HONOR_NAME[code - 27];
        }
        if (isFlower(code)) {
            return FLOWER_NAME[code - FLOWER_SPRING];
        }
        return "?";
    }

    /** 十三幺需要的 13 种牌 */
    public static final int[] THIRTEEN_ORPHANS_KINDS = {
            0, 8, 9, 17, 18, 26, 27, 28, 29, 30, 31, 32, 33
    };

    /** 参与洗牌的普通牌种类（每种 4 张） */
    public static boolean inWall(int code) {
        return code >= 0 && code < KIND_COUNT;
    }

    /** 判断牌编码是否合法 */
    public static boolean isValid(int code) {
        return code >= 0 && code <= FLOWER_SUMMER;
    }
}
