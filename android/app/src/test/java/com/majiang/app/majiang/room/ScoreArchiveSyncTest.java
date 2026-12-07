package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

/**
 * BUG-118：读盘回灌不能把「已改、还没落盘」的分冲掉。
 *
 * <p>出问题的组合是「putDeferred 之后、1.2 秒合并写的窗口之内又来一次读」：
 * 设置页打开「数据安全」走 auditTwoBook，启动自检也走同一条，都会 syncFromDisk；
 * 而 syncFromDisk 以前无脑 apply()，apply 第一件事就是 scores.clear()，
 * 这一拍刚算出来的分就被盘上的旧值抹平了。
 *
 * <p>锁三条：脏的时候 peek 不回退；脏的时候 auditTwoBook 不冲掉；落盘之后重新从磁盘
 * 读出来的是新值（说明那次 flush 真的写进去了，不是只把内存留着）。
 */
public class ScoreArchiveSyncTest {

    private static final String KEY = "d:dev-118";

    /** 脏的时候读到的必须是内存里的新值，不是盘上的旧值 */
    @Test
    public void 未落盘时peek不能退回旧值() throws Exception {
        File dir = Files.createTempDirectory("mj-sync-118a").toFile();
        ScoreArchive a = new ScoreArchive(dir, "test-key-118a");
        a.put(KEY, 100);
        assertEquals("先确认底账落好了", 100, a.peek(KEY));

        // 这 50 分就是「这一手刚算出来、1.2 秒内还没写盘」的那一笔
        a.putDeferred(KEY, 50);
        assertEquals("脏的时候必须以内存为准", 50, a.peek(KEY));

        // 合并写（或结算时的 flushNow）之后，盘上也必须是 50，不能还停在 100
        a.flushNow();
        ScoreArchive b = new ScoreArchive(dir, "test-key-118a");
        assertEquals("落盘后磁盘上应当是新值", 50, b.peek(KEY));
    }

    /** 自检接口（auditTwoBook）踩进窗口里，也不能顺手把玩家的分抹掉 */
    @Test
    public void 自检踩进落盘窗口不会抹掉玩家分() throws Exception {
        File dir = Files.createTempDirectory("mj-sync-118b").toFile();
        ScoreArchive a = new ScoreArchive(dir, "test-key-118b");
        a.put(KEY, 80);
        a.putDeferred(KEY, 35);

        // 设置页一次「数据安全」会走这里；老账本第一次还会顺手建影子账基线
        a.auditTwoBook(Room.MANAGED_POOL_KEY, Room.MANAGED_RAW_KEY);

        assertEquals("自检不能把还没落盘的分抹回旧值", 35, a.peek(KEY));
    }

    /** 建了影子账基线之后，下一次读盘不会把基线弄丢 */
    @Test
    public void 影子账基线落盘后仍然在() throws Exception {
        File dir = Files.createTempDirectory("mj-sync-118c").toFile();
        ScoreArchive a = new ScoreArchive(dir, "test-key-118c");
        a.put(Room.MANAGED_POOL_KEY, -6);

        assertEquals("第一次对账：基线按实际余额建，差记 0", 0,
                a.auditTwoBook(Room.MANAGED_POOL_KEY, Room.MANAGED_RAW_KEY));
        a.flushNow();

        ScoreArchive b = new ScoreArchive(dir, "test-key-118c");
        assertEquals("基线要真写进盘里，重启后不能又当老账本重来", 0,
                b.auditTwoBook(Room.MANAGED_POOL_KEY, Room.MANAGED_RAW_KEY));
        assertEquals("实际科目保持原样", -6, b.peek(Room.MANAGED_POOL_KEY));
    }
}