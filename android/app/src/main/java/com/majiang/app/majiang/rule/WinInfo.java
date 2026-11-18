package com.majiang.app.majiang.rule;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次胡牌的判定结果与计分。
 * @author PC
 */
@Getter
@Setter
public class WinInfo {

    /** 是否可以胡 */
    private boolean win;

    /** 牌型名称，如「碰碰胡」「清一色」 */
    private List<String> types = new ArrayList<>();

    /** 牌型分之和（已含屁胡底分 2 与手把一 / 杠上开花 / 海底捞 / 抢杠胡的加分） */
    private int base;

    /** 倍数（扣听 / 荒庄翻倍），每命中一项 ×2 */
    private int multiplier = 1;

    /** 最终得分 = base * multiplier */
    private int score;

    /** 是否自摸 */
    private boolean selfDraw;

    /** 将牌是否为 2/5/8 */
    private boolean pair258;

    /** 花牌作将 */
    private boolean flowerPair;

    /** 七对相关 */
    private boolean sevenPairs;
    private boolean luxurySeven;
    private boolean superLuxurySeven;

    /** 不胡的原因（调试 / 前端提示） */
    private String reason;

    public static WinInfo noWin(String reason) {
        WinInfo info = new WinInfo();
        info.win = false;
        info.reason = reason;
        return info;
    }

    public void addType(String type) {
        types.add(type);
    }

    public void addMultiplier(String type) {
        types.add(type);
        multiplier *= 2;
    }

    @Override
    public String toString() {
        return "WinInfo{win=" + win + ", types=" + types + ", base=" + base
                + ", multiplier=" + multiplier + ", score=" + score + ", reason=" + reason + "}";
    }
}
