package com.majiang.app.majiang.rule;

import lombok.Getter;
import lombok.Setter;
import lombok.ToString;

/**
 * 房间 / 对局规则设置（对应 README 第七节「特殊房间选项」）。
 * @author PC
 */
@Getter
@Setter
@ToString
public class GameSettings {

    /** 258 将：小胡（屁胡）必须以 2/5/8 做将 */
    private boolean require258 = true;

    /** 自摸胡：勾选后只能自摸，不能接炮 */
    private boolean selfDrawOnly = false;

    /** 平度 8 张：胡牌时手里必须有一门花色达到 8 张 */
    private boolean pingDu8 = false;

    /** 是否开启扣听（扣听后番数 ×2） */
    private boolean kouTing = false;

    /** 荒庄翻倍：本局荒庄，下一局胡牌翻倍 */
    private boolean huangZhuangDouble = false;

    /** 是否启用混牌（翻混儿） */
    private boolean hunEnabled = false;

    /** 本局混牌编码（-1 表示未翻混或未启用） */
    private int hunCode = -1;

    /** 一炮多响模式：NEAREST 最近一家 / ALL 全部胡 / FIRST 仅第一家 */
    private String multiWinMode = "NEAREST";

    /** 每步操作限时（秒），超时自动随机出牌 / 自动过 */
    private int turnSeconds = 15;

    /** 每局最多连打圈数（0 表示不限），仅在「联机」房间中用于打满一圈后提示 */
    private int maxHands = 0;

    /** 是否允许吃牌（青岛麻将默认允许） */
    private boolean allowChi = true;

    /** 每人初始分（带入牌局的本钱） */
    private int initialScore = 20;

    /** 分数见底后一次「借分」补多少（模拟看广告借分），与初始分同档 */
    private int loanScore = 20;

    public GameSettings copy() {
        GameSettings s = new GameSettings();
        s.require258 = require258;
        s.selfDrawOnly = selfDrawOnly;
        s.pingDu8 = pingDu8;
        s.kouTing = kouTing;
        s.huangZhuangDouble = huangZhuangDouble;
        s.hunEnabled = hunEnabled;
        s.hunCode = hunCode;
        s.multiWinMode = multiWinMode;
        s.turnSeconds = turnSeconds;
        s.maxHands = maxHands;
        s.allowChi = allowChi;
        s.initialScore = initialScore;
        s.loanScore = loanScore;
        return s;
    }
}
