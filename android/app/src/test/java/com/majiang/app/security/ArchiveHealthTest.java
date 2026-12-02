package com.majiang.app.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/**
 * 存档写失败必须留痕（BUG-058）。
 *
 * <p>锁住两条底线：签名不可用时 {@code save} 必须返回 false 且一个字节都不落盘；
 * 调用点把 false 交回来之后，失败要进独立错误通道（不是篡改记录），设置页才读得到。
 */
public class ArchiveHealthTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File file() {
        return new File(folder.getRoot(), "scores.json");
    }

    /**
     * 签不出来：不写盘、返回 false，也不会写出一个下次必判篡改的坏信封
     */
    @Test
    public void brokenSignerRefusesToWrite() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), new BrokenSigner(), null);
        assertFalse(store.save("{\"老王\":20}"));
        assertFalse(file().exists());
    }

    /**
     * 调用点记一笔之后，失败能从独立通道读出来，且不算篡改
     */
    @Test
    public void failureIsRecordedSeparately() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), new BrokenSigner(), null);
        assertFalse(store.save("{\"老王\":20}"));
        store.noteSaveFailure("分数账本写入失败，本局分数可能丢失");

        assertTrue(ArchiveHealth.hasFailure(folder.getRoot()));
        // 记录里带文件名，设置页能说清是哪份存档没写进去
        assertTrue(ArchiveHealth.lastReason(folder.getRoot())
                .contains("scores.json 分数账本写入失败，本局分数可能丢失"));
        assertFalse(ArchiveHealth.lastTime(folder.getRoot()).isEmpty());
        // 写失败不是「有人改存档」，不能塞进篡改记录里让客服误判
        assertTrue(TamperLog.read(folder.getRoot()).isEmpty());
    }

    /**
     * 同一个失败连着记多次不要刷屏：只留一条
     */
    @Test
    public void sameFailureIsNotRepeated() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), new BrokenSigner(), null);
        store.noteSaveFailure("分数账本写入失败，本局分数可能丢失");
        store.noteSaveFailure("分数账本写入失败，本局分数可能丢失");
        assertEquals(1, ArchiveHealth.read(folder.getRoot()).size());
    }

    /**
     * 永远签不出来、也永远验不过：模拟 Keystore 坏掉
     */
    private static final class BrokenSigner implements ArchiveSigner {
        @Override
        public String sign(String payload) {
            return null;
        }

        @Override
        public boolean verify(String payload, String sig) {
            return false;
        }

        @Override
        public String id() {
            return "broken";
        }
    }
}
