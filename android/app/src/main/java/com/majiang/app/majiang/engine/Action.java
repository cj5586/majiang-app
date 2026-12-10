package com.majiang.app.majiang.engine;

import lombok.Getter;
import lombok.Setter;

/**
 * 玩家的一个操作。
 * @author PC
 */
@Getter
@Setter
public class Action {

    public enum Type {
        /** 出牌 */
        DISCARD,
        /** 吃 */
        CHI,
        /** 碰 */
        PENG,
        /** 直杠（明杠） */
        GANG,
        /** 暗杠 */
        AN_GANG,
        /** 续杠（补杠） */
        BU_GANG,
        /** 胡 */
        HU,
        /** 过 */
        PASS,
        /** 扭花 */
        NIU_HUA,
        /** 扭牌：东南西北四张（从牌尾补一张） */
        NIU_WIND,
        /** 扭牌：幺鸡 + 东 + 南 */
        NIU_JI_DONG_NAN,
        /** 扭牌：中发白 */
        NIU_ZFB,
        /** 续扭：本局已出过牌，但手里又摸到了之前扭出去的那组牌里的牌 */
        NIU_MORE,
        /** 扣听 */
        TING,
        /** 庄家摇骰定混（发完牌后进行） */
        ROLL_HUN
    }

    private Type type;
    private int tileId;
    private int tileCode;
    private int chiIndex;
    /** 超时自动执行 */
    private boolean auto;

    public Action(Type type) {
        this.type = type;
    }

    public static Action discard(int tileId) {
        Action action = new Action(Type.DISCARD);
        action.tileId = tileId;
        return action;
    }

    public static Action of(Type type) {
        return new Action(type);
    }

    public static Action code(Type type, int code) {
        Action action = new Action(type);
        action.tileCode = code;
        return action;
    }

    public static Action chi(int chiIndex) {
        Action action = new Action(Type.CHI);
        action.chiIndex = chiIndex;
        return action;
    }

    @Override
    public String toString() {
        return type + (type == Type.DISCARD ? "#" + tileId : "") + (tileCode >= 0 ? "/" + tileCode : "");
    }
}
