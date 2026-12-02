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
     * BUG-060：之后真写成功了，提示必须自己灭掉，但失败历史不能被抹掉
     */
    @Test
    public void successClearsUnrecoveredFailure() throws Exception {
        SecureJsonFile broken = new SecureJsonFile(file(), new BrokenSigner(), null);
        assertFalse(broken.save("{\"老王\":20}"));
        broken.noteSaveFailure("分数账本写入失败，本局分数可能丢失");
        assertTrue(ArchiveHealth.hasFailure(folder.getRoot()));

        // 换了能签的通道、同一份存档写成功：不靠玩家删文件，提示该自己消失
        SecureJsonFile healthy = new SecureJsonFile(file(), new HmacSigner("k"));
        assertTrue(healthy.save("{\"老王\":20}"));

        assertFalse(ArchiveHealth.hasFailure(folder.getRoot()));
        assertTrue(ArchiveHealth.outstandingFailures(folder.getRoot()).isEmpty());
        // 历史留两行：一条失败、一条已恢复，客服回查「哪次丢过、什么时候好的」都看得见
        assertEquals(2, ArchiveHealth.read(folder.getRoot()).size());
        assertTrue(ArchiveHealth.read(folder.getRoot()).get(0).contains("FAIL"));
        assertTrue(ArchiveHealth.read(folder.getRoot()).get(1).contains("OK"));
    }

    /**
     * BUG-058 刚上线时的两段格式没有状态位：升级上来必须还认得出「没恢复」
     */
    @Test
    public void legacyLineWithoutStateStillReports() throws Exception {
        java.nio.file.Files.write(
                new File(folder.getRoot(), "archive-errors.log").toPath(),
                "2026-12-03 00:30:00|scores.json 分数账本写入失败\n"
                        .getBytes("UTF-8"));
        assertTrue(ArchiveHealth.hasFailure(folder.getRoot()));
        assertTrue(ArchiveHealth.lastReason(folder.getRoot())
                .contains("scores.json 分数账本写入失败"));
    }

    /**
     * 设置页点了「知道了」：不再提示，但历史留着；再点一次不重复记账
     */
    @Test
    public void ackAllStopsPromptingButKeepsHistory() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), new BrokenSigner(), null);
        store.noteSaveFailure("分数账本写入失败，本局分数可能丢失");

        assertEquals(1, ArchiveHealth.ackAll(folder.getRoot()));
        assertFalse(ArchiveHealth.hasFailure(folder.getRoot()));
        assertEquals(2, ArchiveHealth.read(folder.getRoot()).size());
        // 已经恢复了，再点一次不该往日志里再堆一行
        assertEquals(0, ArchiveHealth.ackAll(folder.getRoot()));
    }

    /**
     * 一直写得好好的玩家，日志里不能因为每局都存一次就堆满 OK 行
     */
    @Test
    public void healthySaveDoesNotSpamLog() throws Exception {
        SecureJsonFile healthy = new SecureJsonFile(file(), new HmacSigner("k"));
        assertTrue(healthy.save("{\"老王\":20}"));
        assertTrue(healthy.save("{\"老王\":30}"));
        assertTrue(ArchiveHealth.read(folder.getRoot()).isEmpty());
    }

    /**
     * BUG-061：文件名自带空格时，自愈也必须生效
     *
     * <p>060 那版把「文件名 原因」用一个空格拼在一段里、读的时候按第一个空格切，
     * 文件名含空格就只切到前半截，和 markHealthy 传进来的全名对不上，一行 OK 都不写，
     * 于是「存档写入失败」又变成只亮不灭。文件名必须单独占一段。
     */
    @Test
    public void fileNameWithSpaceStillRecovers() throws Exception {
        File spaced = new File(folder.getRoot(), "my score.json");
        SecureJsonFile broken = new SecureJsonFile(spaced, new BrokenSigner(), null);
        assertFalse(broken.save("{\"老王\":20}"));
        broken.noteSaveFailure("分数账本写入失败，本局分数可能丢失");
        assertTrue(ArchiveHealth.hasFailure(folder.getRoot()));
        assertTrue(ArchiveHealth.lastReason(folder.getRoot())
                .contains("my score.json 分数账本写入失败，本局分数可能丢失"));

        SecureJsonFile healthy = new SecureJsonFile(spaced, new HmacSigner("k"));
        assertTrue(healthy.save("{\"老王\":20}"));

        assertFalse(ArchiveHealth.hasFailure(folder.getRoot()));
        assertEquals(2, ArchiveHealth.read(folder.getRoot()).size());
        assertTrue(ArchiveHealth.read(folder.getRoot()).get(1).contains("OK|my score.json"));
    }

    /**
     * BUG-060 那版的三段行（文件名和原因糊在一段）升级上来也要认得出「没恢复」
     */
    @Test
    public void legacyThreeSegmentLineStillReports() throws Exception {
        java.nio.file.Files.write(
                new File(folder.getRoot(), "archive-errors.log").toPath(),
                "2026-12-03 09:47:00|FAIL|wallet.json 钱包记录写入失败\n".getBytes("UTF-8"));
        assertTrue(ArchiveHealth.hasFailure(folder.getRoot()));
        assertTrue(ArchiveHealth.lastReason(folder.getRoot())
                .contains("wallet.json 钱包记录写入失败"));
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
