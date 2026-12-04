package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.majiang.app.majiang.wallet.LedgerKey;

import org.junit.Test;

import java.io.File;
import java.nio.file.Files;

/**
 * BUG-056：账本主键从昵称换成设备 token。
 *
 * <p>老做法按昵称记账，昵称又能重、又只有 5 个字的上限，
 * 于是升级放宽到 8 字之后只能靠「前 5 字相同 = 同一个人」猜归属，
 * 同一台手机上两个前缀相同的人会被吞成一笔。
 *
 * <p>这里钉住三件事：键怎么拼；同名不同设备必须各记各的；没有前缀的老账不再参与计算。
 */
public class LedgerKeyTest {

    @Test
    public void 设备token优先于昵称() {
        assertEquals("d:t1", LedgerKey.ofDevice("t1"));
        assertEquals("n:青岛老王", LedgerKey.ofName("青岛老王"));
        // 有 token 就用 token，昵称怎么改都不影响账本
        assertEquals("d:t1", LedgerKey.of("t1", "青岛老王"));
        assertEquals("d:t1", LedgerKey.of("t1", "完全换了个名"));
        // 没有 token 才退回昵称
        assertEquals("n:青岛老王", LedgerKey.of(null, "青岛老王"));
        assertEquals("n:青岛老王", LedgerKey.of("   ", "青岛老王"));
    }

    @Test
    public void 没有前缀的键是升级前的老账() {
        assertTrue(LedgerKey.isLegacy("青岛老王"));
        assertTrue(LedgerKey.isLegacy("玩家"));
        assertFalse(LedgerKey.isLegacy("d:t1"));
        assertFalse(LedgerKey.isLegacy("n:青岛老王"));
    }

    @Test
    public void 同名不同设备各记各的账() throws Exception {
        File dir = Files.createTempDirectory("mj-ledger-key").toFile();
        ScoreArchive archive = new ScoreArchive(dir, "test-key-ledger");
        String a = LedgerKey.of("device-a", "青岛老王");
        String b = LedgerKey.of("device-b", "青岛老王");

        archive.put(a, 30);
        archive.put(b, 99);

        assertEquals("甲设备的分不能被乙设备读到", 30, archive.peek(a));
        assertEquals("乙设备的分也不能被甲设备读到", 99, archive.peek(b));
        assertEquals("没记过的设备给 -1", -1, archive.peek(LedgerKey.of("device-c", "青岛老王")));
        // 昵称退路（没有 token 的老客户端）另记一本，同样不会串
        assertEquals(-1, archive.peek(LedgerKey.ofName("青岛老王")));
    }
}
