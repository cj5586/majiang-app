package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.engine.GamePlayer;
import com.majiang.app.majiang.rule.GameSettings;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;

/**
 * BUG-075：同名的人能进同一桌，但账必须各记各的。
 *
 * <p>用户口径（2026-12-04）：「同名进入房间的时候可以进，没问题，也可以加个 123 区分一下，
 * 玩家、玩家1、玩家2 这样，但是所有和积分挂钩的地方，都不能按照昵称来调整，必须按照对应的 token。」
 *
 * <p>所以这里钉两件事：同名只改显示名（加 1、2、3），不改能进；分永远按设备 token 落账，
 * 两个「爸爸」的账本键必须不同、分数互不影响。
 */
public class NameDedupTest {

    private static List<String> names(Room room) {
        List<String> list = new ArrayList<>();
        for (GamePlayer p : room.getSeats()) {
            if (p != null && !p.isAi()) {
                list.add(p.getName());
            }
        }
        return list;
    }

    @Test
    public void 同名照进_显示名依次加123() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r1", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("爸爸", "t1");
            room.addHuman("爸爸", "t2");
            room.addHuman("爸爸", "t3");

            List<String> got = names(room);
            assertEquals("三个人都要坐进去，不能因为重名被拦", 3, got.size());
            assertTrue(got.contains("爸爸"));
            assertTrue(got.contains("爸爸1"));
            assertTrue(got.contains("爸爸2"));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 空昵称默认玩家_第二个起加序号() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r2", "测试房", new GameSettings(), false, scheduler, 0);
            room.addHuman("", "t1");
            room.addHuman(null, "t2");
            List<String> got = names(room);
            assertTrue(got.contains("玩家"));
            assertTrue(got.contains("玩家1"));
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 同名两人的账本键按token分开_分数互不影响() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        File dir = Files.createTempDirectory("mj-name-dedup").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-dedup");
        try {
            // 先给 t1 记 88 分，再让两个同名的人进房
            archive.put("d:t1", 88);
            Room room = new Room("r3", "测试房", new GameSettings(), false, scheduler, 0);
            room.setScoreArchive(archive);
            GamePlayer a = room.addHuman("爸爸", "t1");
            GamePlayer b = room.addHuman("爸爸", "t2");

            assertEquals("甲的分按设备读出来", 88, a.getTotalScore());
            assertEquals("乙是新设备，拿开局分，不能读到甲的分",
                    new GameSettings().getInitialScore(), b.getTotalScore());
            assertEquals("d:t1", a.getLedgerKey());
            assertEquals("d:t2", b.getLedgerKey());
            assertNotEquals("同名也必须是两本账", a.getLedgerKey(), b.getLedgerKey());
            assertFalse("账本键里不许出现昵称", a.getLedgerKey().contains("爸爸"));

            // 乙把分花到 5 分，甲不受影响
            b.setTotalScore(5);
            assertEquals(88, archive.peek("d:t1"));
            assertEquals("甲还是 88", 88, a.getTotalScore());
            assertEquals("乙只剩 5", 5, b.getTotalScore());
        } finally {
            scheduler.shutdownNow();
        }
    }

    @Test
    public void 同一台设备再来一次算重连_不多占座位() throws Exception {
        ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
        try {
            Room room = new Room("r4", "测试房", new GameSettings(), false, scheduler, 0);
            GamePlayer first = room.addHuman("爸爸", "t1");
            GamePlayer again = room.addHuman("爸爸", "t1");
            assertSame("同 token 直接返回原来那位", first, again);
            assertEquals(1, names(room).size());
            assertEquals("不给自己加序号", "爸爸", again.getName());
        } finally {
            scheduler.shutdownNow();
        }
    }
}
