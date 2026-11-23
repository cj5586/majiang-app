package com.majiang.app.majiang.rule;

import lombok.Getter;
import com.majiang.app.majiang.entity.MeldType;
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

    private MeldType type;

    /** 组成副露的牌（杠为 4 张） */
    private List<TileItem> tiles = new ArrayList<>();

    /** 这张副露是从哪一家要来的（自摸 / 暗杠时为 -1） */
    private int fromSeat = -1;

    /** 被要的那张牌的 code */
    private int claimedCode = -1;

    /**
    * 空构造：给 JSON 反序列化和测试用。
    */
    public Meld() {
    }

    /**
    * 造一组副露。
    *
    * @param type        类型（吃/碰/杠/扭）
    * @param tiles       组成这副露的牌
    * @param fromSeat    从哪家要来的，自摸/暗杠为 -1
    * @param claimedCode 被要的那张牌编码，没要别人的牌为 -1
    */
    public Meld(MeldType type, List<TileItem> tiles, int fromSeat, int claimedCode) {
        this.type = type;
        this.tiles = tiles;
        this.fromSeat = fromSeat;
        this.claimedCode = claimedCode;
    }

    /**
    * 是不是杠（明杠 / 暗杠 / 续杠）。
    *
    * <p>三种杠在计分上等价，靠类型前缀就能判断，不需要再看张数。
    *
    * @return 是杠返回 {@code true}
    */
    public boolean isGang() {
        return type == MeldType.MING_GANG || type == MeldType.AN_GANG || type == MeldType.BU_GANG;
    }

    /** 是否为扭牌（东南西北 / 幺鸡东南 / 中发白） */
    public boolean isNiu() {
        return type == MeldType.NIU_WIND || type == MeldType.NIU_JI_DONG_NAN || type == MeldType.NIU_ZFB;
    }

    /** 是否可以当作刻子参与「碰碰胡」判断（扭牌不算刻子） */
    public boolean isTripletLike() {
        return type == MeldType.PENG || isGang();
    }

    /** 副露中参与手牌的牌数（杠算 3 张面子） */
    public int meldSize() {
        return 3;
    }

    /** 该副露的牌编码 */
    public int code() {
        return tiles.isEmpty() ? -1 : tiles.get(0).getCode();
    }

    /**
    * 复制一组副露：牌列表新建，牌对象本身复用（牌是不可变的）。
    *
    * <p>回滚试算时用，避免两套状态共用一个 list。
    *
    * @return 独立副本
    */
    public Meld copy() {
        Meld copy = new Meld();
        copy.type = type;
        copy.tiles = new ArrayList<>(tiles);
        copy.fromSeat = fromSeat;
        copy.claimedCode = claimedCode;
        return copy;
    }
}
