package com.majiang.app.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;

/**
 * 带签名的本地存档：改文件能被认出来，并按约定回滚到上一版。
 *
 * <p>锁住的是三条底线：
 * <ul>
 *   <li>正常读写不受影响；</li>
 *   <li>明文改了内容 → 判定篡改 + 回滚到 .bak；</li>
 *   <li>老版本明文存档第一次读到会自动升级，升级后再改就认得出。</li>
 * </ul>
 */
public class SecureJsonFileTest {

    private static final String KEY = "unit-test-key";
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File file() {
        return new File(folder.getRoot(), "wallet.json");
    }

    /**
     * 正常存了再读，拿回来的还是原来那份 JSON，而且不算篡改
     */
    @Test
    public void savesAndLoads() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        assertTrue(store.save("{\"老王\":100}"));
        assertEquals("{\"老王\":100}", new SecureJsonFile(file(), KEY).load());
        assertFalse(store.isTampered());
    }

    /**
     * 内容没变不重复落盘，读回来也不受影响
     */
    @Test
    public void skipsUnchangedPayload() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        store.save("{\"老王\":100}");
        assertTrue(store.save("{\"老王\":100}"));
        assertEquals("{\"老王\":100}", new SecureJsonFile(file(), KEY).load());
    }

    /**
     * 把文件改成别的分数：签名对不上 → 判定篡改 + 回滚到上一版
     */
    @Test
    public void tamperedFileRollsBackToBackup() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        store.save("{\"老王\":10}");
        store.save("{\"老王\":20}");
        // 直接改文件内容，签名没跟着改
        write(file(), "{\"老王\":99999}");

        SecureJsonFile again = new SecureJsonFile(file(), KEY);
        assertEquals("{\"老王\":10}", again.load());
        assertTrue(again.isTampered());
        assertTrue(TamperLog.read(folder.getRoot()).size() > 0);
        // 回滚后的内容会被重新签名，下次读不再算篡改
        assertEquals("{\"老王\":10}", new SecureJsonFile(file(), KEY).load());
    }

    /**
     * 主文件和备份都被改坏：只能按「没有存档」处理，绝不把篡改后的值交出去
     */
    @Test
    public void bothBrokenReturnsNull() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        store.save("{\"老王\":10}");
        write(file(), "{\"老王\":99999}");
        write(new File(folder.getRoot(), "wallet.json.bak"), "{\"老王\":88888}");

        SecureJsonFile again = new SecureJsonFile(file(), KEY);
        assertNull(again.load());
        assertTrue(again.isTampered());
    }

    /**
     * 老版本明文存档：第一次读到认下并自动签名，之后再改文件就认得出
     */
    @Test
    public void migratesLegacyPlainJson() throws Exception {
        write(file(), "{\"老王\":30}");
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        assertEquals("{\"老王\":30}", store.load());
        assertFalse(store.isTampered());
        // 升级后文件已经是信封格式，再改回明文会被拦下。
        // BUG-053 之后明文通道由「锁 / 标记 / 备份」三证据共同关闭，这份存档没有 .bak 落点，
        // 所以契约是「拒收 + 判篡改 + 按无存档处理」，不能再退回旧值
        write(file(), "{\"老王\":99999}");
        SecureJsonFile again = new SecureJsonFile(file(), KEY);
        assertNull(again.load());
        assertTrue(again.isTampered());
        assertTrue(TamperLog.read(folder.getRoot()).size() > 0);
    }

    /**
     * 同一个目录里几份老明文存档先后升级：不能因为第一个先升级就把后面的当篡改
     */
    @Test
    public void migratesSeveralFilesInOneDirectory() throws Exception {
        File wallet = new File(folder.getRoot(), "wallet.json");
        File scores = new File(folder.getRoot(), "scores.json");
        write(wallet, "{\"老王\":10}");
        write(scores, "{\"老王\":20}");

        assertEquals("{\"老王\":10}", new SecureJsonFile(wallet, KEY).load());
        SecureJsonFile second = new SecureJsonFile(scores, KEY);
        assertEquals("{\"老王\":20}", second.load());
        assertFalse(second.isTampered());
    }

    /**
     * 主存档被删、备份还在：从备份恢复并记一笔，不是悄无声息地归零
     */
    @Test
    public void restoresWhenMainDeleted() throws Exception {
        SecureJsonFile store = new SecureJsonFile(file(), KEY);
        store.save("{\"老王\":10}");
        assertTrue(file().delete());

        SecureJsonFile again = new SecureJsonFile(file(), KEY);
        assertEquals("{\"老王\":10}", again.load());
        assertTrue(again.isTampered());
    }

    private void write(File target, String text) throws Exception {
        Writer writer = new OutputStreamWriter(new FileOutputStream(target),
                StandardCharsets.UTF_8);
        writer.write(text);
        writer.flush();
        writer.close();
    }
}
