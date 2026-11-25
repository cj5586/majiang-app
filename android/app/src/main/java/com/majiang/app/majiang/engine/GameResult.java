package com.majiang.app.majiang.engine;

import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * 一局结算结果。
 * @author PC
 */
@Getter
@Setter
public class GameResult {

    /** 是否荒庄 */
    private boolean drawGame;

    private List<Winner> winners = new ArrayList<>();

    /**
     * 4 家分数变化（本局净变化）。
     * 花牌分、杠分在发生时就已经当场结清并记进各家的本局分数，
     * 这里只把胡牌这一下的收支叠上去，不再单独区分「花杠」。
     */
    private int[] deltas = new int[4];

    /**
     * 拆开看：这一局里花牌分 + 杠分（当场结清那部分）的净变化。
     * deltas 减去它就是胡牌这一下的进出，用来给玩家解释「胡了怎么还是减分」。
     */
    private int[] flushDeltas = new int[4];

    /** 胡牌这一下的进出（自摸三家各付 / 接炮只点炮者付），荒庄时全 0 */
    private int[] huDeltas = new int[4];

    /** 拆得更细：这一局花分的净变化（扭花 / 补花 / 清花） */
    private int[] flowerDeltas = new int[4];

    /** 这一局杠分的净变化（直杠 / 暗杠 / 续杠） */
    private int[] gangDeltas = new int[4];

    /** 第 X 手：每一家本局的摸牌 + 吃碰杠 + 打 + 最后胡，扭牌不计。4 家都算，结算面板和战绩都要用 */
    private int[] handTurns = new int[4];

    private String summary = "";

    /** 本局结束后分数见底的玩家座位（需要借分才能继续） */
    private List<Integer> bankruptSeats = new ArrayList<>();

    @Getter
    @Setter
    public static class Winner {
        private int seat;
        private String name;
        private List<String> types = new ArrayList<>();
        private int base;
        private int multiplier;
        private int score;
        private boolean selfDraw;
        /** 点炮者座位，-1 表示自摸 */
        private int fromSeat = -1;
        private String fromName;
        /** 胡的那张牌（0~33），-1 表示未知；结算提示要念「胡的什么牌」 */
        private int winTile = -1;
        /** 支付说明：自摸各家分别付多少、庄家翻倍，服务端拼好给前端显示 */
        private String payText = "";
        /** 第 X 手：该玩家本局摸牌 + 吃碰杠 + 打 + 最后胡，扭牌不计 */
        private int handTurn = 1;
    }
}
