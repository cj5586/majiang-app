package com.majiang.app.majiang.wallet;

import static org.junit.Assert.assertEquals;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/**
 * 连连看计次：每天前 3 局各 2 分，第 4 局起不加分，隔天重新计数。
 *
 * <p>次数账在服务端，前端只是把「消掉多少对」报上来；这里锁住的是
 * 「多报分数也换不到更多分」「一天只给 3 次」这两条底线。
 */
public class LinkGameStoreTest {

    /**
     * 单测用固定密钥：正式环境由 Integrity 按签名证书 + 设备号现算
     */
    private static final String KEY = "unit-test-key";
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private LinkGameStore store() throws Exception {
        return new LinkGameStore(new File(folder.getRoot(), "link-game.json"), KEY);
    }

    /**
     * 一天三局都能拿分，第四局开始不加分
     */
    @Test
    public void rewardsOnlyFirstThreeGamesPerDay() throws Exception {
        LinkGameStore s = store();
        assertEquals(LinkGameStore.REWARD, s.report("老王", "2026-12-01"));
        assertEquals(LinkGameStore.REWARD, s.report("老王", "2026-12-01"));
        assertEquals(LinkGameStore.REWARD, s.report("老王", "2026-12-01"));
        assertEquals(0, s.report("老王", "2026-12-01"));
        assertEquals(LinkGameStore.DAILY_LIMIT, s.played("老王", "2026-12-01"));
        assertEquals(0, s.remaining("老王", "2026-12-01"));
    }

    /**
     * 剩余次数一局一局往下退
     */
    @Test
    public void remainingDropsOneByOne() throws Exception {
        LinkGameStore s = store();
        assertEquals(3, s.remaining("阿珍", "2026-12-01"));
        s.report("阿珍", "2026-12-01");
        assertEquals(2, s.remaining("阿珍", "2026-12-01"));
        s.report("阿珍", "2026-12-01");
        assertEquals(1, s.remaining("阿珍", "2026-12-01"));
    }

    /**
     * 换一天整份清零：昨天打满不影响今天
     */
    @Test
    public void resetsOnNextDay() throws Exception {
        LinkGameStore s = store();
        s.report("老王", "2026-12-01");
        s.report("老王", "2026-12-01");
        s.report("老王", "2026-12-01");
        assertEquals(0, s.report("老王", "2026-12-01"));
        // 第二天第一局照常给分
        assertEquals(LinkGameStore.REWARD, s.report("老王", "2026-12-02"));
        assertEquals(1, s.played("老王", "2026-12-02"));
    }

    /**
     * 次数落在文件里：关掉 App 再开（重新 new 一个 store）还是同一天的进度
     */
    @Test
    public void persistsAcrossRestart() throws Exception {
        File file = new File(folder.getRoot(), "link-game.json");
        LinkGameStore first = new LinkGameStore(file, KEY);
        assertEquals(LinkGameStore.REWARD, first.report("老王"));
        LinkGameStore again = new LinkGameStore(file, KEY);
        assertEquals(1, again.played("老王"));
        assertEquals(2, again.remaining("老王"));
    }

    /**
     * 昵称会按钱包同一套规则清洗，空名字记在「玩家」名下
     */
    @Test
    public void cleansPlayerName() throws Exception {
        LinkGameStore s = store();
        assertEquals(LinkGameStore.REWARD, s.report("   ", "2026-12-01"));
        assertEquals(1, s.played("玩家", "2026-12-01"));
    }
}
