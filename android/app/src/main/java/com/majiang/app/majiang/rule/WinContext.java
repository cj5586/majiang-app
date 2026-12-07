package com.majiang.app.majiang.rule;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 胡牌判定所需的上下文（纯数据，方便单元测试）。
 * @author PC
 */
@Getter
@Setter
public class WinContext {

    /** 手牌计数（不含花牌、不含混牌），长度 34 */
    private int[] counts = new int[Tile.KIND_COUNT];

    /** 手牌中花牌的张数（0 ~ 2） */
    private int flowerCount;

    /** 手牌中混牌的张数（混牌已从 counts 中剔除） */
    private int hunCount;

    /** 副露 */
    private List<Meld> melds = new ArrayList<>();

    private boolean selfDraw;

    /** 天胡（庄家起手胡） */
    private boolean tianHu;
    /** 地胡（闲家第一张自摸胡） */
    private boolean diHu;
    /** 杠上花 */
    private boolean gangShangHua;
    /** 海底捞（摸最后一张牌胡） */
    private boolean haiDiLao;
    /** 抢杠胡 */
    private boolean qiangGangHu;
    /** 手把一（吃碰后手中只剩一张牌） */
    private boolean shouBaYi;
    /** 扣听 */
    private boolean kouTingHu;
    /** 荒庄翻倍（上一局荒庄） */
    private boolean huangZhuangDouble;

    private GameSettings settings = new GameSettings();

    public static WinContext of(Collection<TileItem> hand, List<Meld> melds, GameSettings settings) {
        WinContext ctx = new WinContext();
        ctx.settings = settings == null ? new GameSettings() : settings;
        ctx.melds = melds == null ? new ArrayList<>() : new ArrayList<>(melds);
        int hunCode = -1;
        for (TileItem t : hand) {
            if (Tile.isFlower(t.getCode())) {
                ctx.flowerCount++;
            } else if (settings != null && settings.isHunEnabled() && t.getCode() == settings.getHunCode()) {
                ctx.hunCount++;
            } else {
                ctx.counts[t.getCode()]++;
            }
        }
        return ctx;
    }

    public int totalTiles() {
        int sum = flowerCount + hunCount;
        for (int tileCount : counts) {
            sum += tileCount;
        }
        return sum;
    }

    public int meldCount() {
        return melds.size();
    }

    public WinContext copy() {
        WinContext c = new WinContext();
        c.counts = counts.clone();
        c.flowerCount = flowerCount;
        c.hunCount = hunCount;
        c.melds = new ArrayList<>(melds);
        c.selfDraw = selfDraw;
        c.tianHu = tianHu;
        c.diHu = diHu;
        c.gangShangHua = gangShangHua;
        c.haiDiLao = haiDiLao;
        c.qiangGangHu = qiangGangHu;
        c.shouBaYi = shouBaYi;
        c.kouTingHu = kouTingHu;
        c.huangZhuangDouble = huangZhuangDouble;
        c.settings = settings;
        return c;
    }
}
