package com.majiang.majiang.engine;

import com.majiang.majiang.rule.GameSettings;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/** 临时统计：扭牌在真实对局中的出现频率。 */
public class NiuStatsTest {

    @Test
    public void count() {
        ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
        int games = 200;
        int niu = 0;
        int wind = 0;
        int jdn = 0;
        int zfb = 0;
        StringBuilder sb = new StringBuilder();
        for (int g = 0; g < games; g++) {
            GameSettings settings = new GameSettings();
            settings.setHunEnabled(g % 2 == 0);
            List<GamePlayer> players = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                players.add(new GamePlayer(i, "电脑" + i, "AI" + i, true));
            }
            Game game = new Game(settings, players, new Random(g * 7919L), scheduler, 0);
            game.start(g % 4, false);
            for (String line : game.getLogs()) {
                if (line.contains("扭牌")) {
                    niu++;
                    if (line.contains("东南西北") || (line.contains("「东") && line.contains("北"))) {
                        wind++;
                    }
                    if (line.contains("中") && line.contains("发") && line.contains("白")) {
                        zfb++;
                    }
                    if (sb.length() < 220) {
                        sb.append(line).append(" | ");
                    }
                }
            }
        }
        scheduler.shutdownNow();
        System.out.println("NIU_STATS games=" + games + " niu=" + niu + " wind=" + wind + " zfb=" + zfb);
        System.out.println("NIU_SAMPLE " + sb);
    }
}
