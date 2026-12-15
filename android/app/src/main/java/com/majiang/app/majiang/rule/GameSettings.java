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
    private boolean require258 = false;

    /** 自摸胡：勾选后只能自摸，不能接炮 */
    private boolean selfDrawOnly = false;

    /** 平度 8 张：胡牌时手里必须有一门花色达到 8 张 */
    private boolean pingDu8 = false;

    /**
     * 是否开启扣听（扣听后番数 ×2）；默认开，和前端 settings.js 的 DEFAULTS.kouTing 保持一致
     */
    private boolean kouTing = true;

    /** 荒庄翻倍：本局荒庄，下一局胡牌翻倍 */
    private boolean huangZhuangDouble = true;

    /** 是否启用混牌（翻混儿） */
    private boolean hunEnabled = true;

    /** 本局混牌编码（-1 表示未翻混或未启用） */
    private int hunCode = -1;

    /** 每步操作限时（秒），超时自动随机出牌 / 自动过 */
    private int turnSeconds = 15;

    /** 是否允许吃牌（青岛麻将默认允许） */
    private boolean allowChi = true;

    /** 每人初始分（带入牌局的本钱） */
    private int initialScore = 20;

    /** 分数见底后一次「借分」补多少（模拟看广告借分），与初始分同档 */
    private int loanScore = 20;

    /** 电脑难度：low 低级 / mid 中级（默认）/ high 高级 */
    private String aiLevel = "mid";

    /**
     * 精简发牌：跳过「一家两叠、连抓三轮、庄家跳牌」的过场，开局直接把整手牌发完。
     * <p>
     * 牌桌是精简布局（只看自己的手牌和牌河，牌墙根本不显示），抓牌过程本来就看不出什么，
     * 这个开关打开后一次发到位。默认关，想看过场的人照旧能看到四手抓牌。
     */
    private boolean fastDeal = false;

    public GameSettings copy() {
        GameSettings gamesettings = new GameSettings();
        gamesettings.require258 = require258;
        gamesettings.selfDrawOnly = selfDrawOnly;
        gamesettings.pingDu8 = pingDu8;
        gamesettings.kouTing = kouTing;
        gamesettings.huangZhuangDouble = huangZhuangDouble;
        gamesettings.hunEnabled = hunEnabled;
        gamesettings.hunCode = hunCode;
        gamesettings.turnSeconds = turnSeconds;
        gamesettings.allowChi = allowChi;
        gamesettings.initialScore = initialScore;
        gamesettings.loanScore = loanScore;
        gamesettings.aiLevel = aiLevel;
        gamesettings.fastDeal = fastDeal;
        return gamesettings;
    }
}
