package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * BUG-046：散场落账不能把「中途退出转电脑」的那几座漏掉。
 *
 * <p>真机上的顺序是：最后一个人点退出 → quitByToken 先把他转成电脑 → 房间再按荒庄结算
 * → persistScores 只写非 AI 座位 → 荒庄算出来的进出全作废，账本上四个人的分也不零和。
 *
 * <p>这里不起整局牌（发牌、摇骰、抓牌对这条规则没用），只把房间摆成「进行中」，
 * 走一遍「真人退出转电脑 → 荒庄把分算进这一座 → 落账」这段。
 */
public class CloseLedgerTest {

    /** Room.status 是私有的，测试里直接摆成「牌局进行中」 */
    private static void markPlaying(Room room) throws Exception {
        Field f = Room.class.getDeclaredField("status");
        f.setAccessible(true);
        f.set(room, Room.Status.PLAYING);
    }

    private static GamePlayer byName(Room room, String name) {
        for (GamePlayer p : room.getSeats()) {
            if (p != null && name.equals(p.getName())) {
                return p;
            }
        }
        return null;
    }

    @Test
    public void 散场落账要写中途退出转电脑的那一座() throws Exception {
        File dir = Files.createTempDirectory("mj-close-ledger").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-only");
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r1", "测试房", new GameSettings(), false, scheduler, 0);
            room.setScoreArchive(archive);
            room.addHuman("甲", "t1");
            room.addHuman("乙", "t2");
            room.addAi();
            room.addAi();
            markPlaying(room);

            // 甲 中途退出：这一座转成电脑，退出当场只落「扣分」那一笔
            assertTrue("退出要退掉", room.quitByToken("t1"));
            GamePlayer jia = byName(room, "甲");
            assertTrue("退出后这一座应该是电脑在打", jia.isAi());
            assertTrue("要记住这一座原本是真人", jia.isTookOverFromHuman());

            // 散场按荒庄结算：这一局算下来甲 还有 7 分进出
            jia.setScore(7);
            jia.setTotalScore(7);

            // 平日的落账（结算、借分、充值时都走它）仍然跳过电脑座位 —— BUG-030 口径不变
            room.persistScores();
            assertTrue("平日落账不该把退出的座位当成真人写回去",
                    archive.peek(jia.getLedgerKey()) != 7);

            // 散场这一次必须写：不写这 7 分就凭空蒸发了
            room.persistScoresAtClose();
            assertEquals("散场要把荒庄算出的进出落进账本", 7, archive.peek(jia.getLedgerKey()));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 一直没退出的真人照常落账() throws Exception {
        File dir = Files.createTempDirectory("mj-close-ledger2").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-only2");
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r2", "测试房", new GameSettings(), false, scheduler, 0);
            room.setScoreArchive(archive);
            room.addHuman("乙", "t2");
            markPlaying(room);

            GamePlayer yi = byName(room, "乙");
            yi.setTotalScore(12);
            room.persistScoresAtClose();
            assertEquals(12, archive.peek(yi.getLedgerKey()));
            // 纯电脑座位不记名字：addAi 加的那几家不该出现在账本里（peek 没记到时给负数）
            assertTrue("电脑不该占账本条目", archive.peek("n:电脑1") < 0);
        } finally {
            scheduler.shutdownNow();
        }
    }

    /**
     * BUG-113：托管差额科目写回时不能把负值钳成 0。
     *
     * <p>托管者先输 10 分 → 科目 -10（这 10 分是「账上多记出去、欠着的」）；
     * 再托管一次赢了 10 分 → 差额是 -10，科目应当回到 0。
     * 旧代码先把 -10 钳成 0 再接 -10，结果是 +10：两次下来玩家账本合计比真实分多 10，
     * 而且没有任何地方记着这 10 分。
     */
    @Test
    public void 连续两次托管先输后赢_公共科目不会被划平() throws Exception {
        File dir = Files.createTempDirectory("mj-managed-diff").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-113");
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            // 第一次托管：电脑替甲输了 10 分，账本照托管前的 100 记，差额进公共科目
            Room first = new Room("r113a", "测试房A", new GameSettings(), false, scheduler, 0);
            first.setScoreArchive(archive);
            first.addHuman("甲", "t1");
            markPlaying(first);
            GamePlayer a = byName(first, "甲");
            a.setManagedPenalty(true);
            a.setManagedFromScore(100);
            a.setTotalScore(90);
            first.persistScoresAtClose();
            assertEquals("先输这一段：科目应当是 -10", -10, archive.peek(Room.MANAGED_POOL_KEY));

            // 第二次托管：电脑替甲赢了 10 分，差额 -10，科目回到 0
            Room second = new Room("r113b", "测试房B", new GameSettings(), false, scheduler, 0);
            second.setScoreArchive(archive);
            second.addHuman("甲", "t1");
            markPlaying(second);
            GamePlayer b = byName(second, "甲");
            b.setManagedPenalty(true);
            b.setManagedFromScore(100);
            b.setTotalScore(110);
            second.persistScoresAtClose();
            assertEquals("先输后赢：科目要回到 0，不能被钳成 0 再累加", 0,
                    archive.peek(Room.MANAGED_POOL_KEY));
        } finally {
            scheduler.shutdownNow();
        }
    }
}
