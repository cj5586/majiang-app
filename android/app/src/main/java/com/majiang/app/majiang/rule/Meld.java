package com.majiang.app.majiang.rule;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 已亮出的副露（吃 / 碰 / 杠）。
 * @author PC
 */
@Getter
@Setter
public class Meld {

    public enum Type {
        /** 吃：顺子 */
        CHI,
        /** 碰 */
        PENG,
        /** 直杠（明杠）：别人打出的牌 + 手中三张 */
        MING_GANG,
        /** 暗杠：自己手中四张 */
        AN_GANG,
        /** 续杠（补杠）：已碰的牌再摸到第四张 */
        BU_GANG,
        /** 扭牌：东、南、西、北 四张（混牌可替代） */
        NIU_WIND,
        /** 扭牌：幺鸡 + 东 + 南 */
        NIU_JI_DONG_NAN,
        /** 扭牌：中、发、白 */
        NIU_ZFB
    }

    private Type type;

    /** 组成副露的牌（杠为 4 张） */
    private List<TileItem> tiles = new ArrayList<>();

    /** 这张副露是从哪一家要来的（自摸 / 暗杠时为 -1） */
    private int fromSeat = -1;

    /** 被要的那张牌的 code */
    private int claimedCode = -1;

    public Meld() {
    }

    public Meld(Type type, List<TileItem> tiles, int fromSeat, int claimedCode) {
        this.type = type;
        this.tiles = tiles;
        this.fromSeat = fromSeat;
        this.claimedCode = claimedCode;
    }

    public boolean isGang() {
        return type == Type.MING_GANG || type == Type.AN_GANG || type == Type.BU_GANG;
    }

    /** 是否为扭牌（东南西北 / 幺鸡东南 / 中发白） */
    public boolean isNiu() {
        return type == Type.NIU_WIND || type == Type.NIU_JI_DONG_NAN || type == Type.NIU_ZFB;
    }

    /** 是否可以当作刻子参与「碰碰胡」判断（扭牌不算刻子） */
    public boolean isTripletLike() {
        return type == Type.PENG || isGang();
    }

    /** 副露中参与手牌的牌数（杠算 3 张面子） */
    public int meldSize() {
        return 3;
    }

    /** 该副露的牌编码 */
    public int code() {
        return tiles.isEmpty() ? -1 : tiles.get(0).getCode();
    }

    public Meld copy() {
        Meld m = new Meld();
        m.type = type;
        m.tiles = new ArrayList<>(tiles);
        m.fromSeat = fromSeat;
        m.claimedCode = claimedCode;
        return m;
    }
}
