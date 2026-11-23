package com.majiang.app.majiang.entity;

/**
 * 副露（吃 / 碰 / 杠 / 扭）的类型。
 *
 * <p>和 {@link ActionType} 的区别：动作是「玩家点了什么」，副露类型是「桌面上摆着的是什么」。
 * 一次动作可能生成一个副露，也可能只是出牌、过这种不留痕迹的操作。
 *
 * @author PC
 */
public enum MeldType {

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
