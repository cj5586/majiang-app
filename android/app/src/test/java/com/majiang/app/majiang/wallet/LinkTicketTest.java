package com.majiang.app.majiang.wallet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;

/**
 * 连连看开局票据（BUG-026）。
 *
 * <p>锁住四条底线：没票不给、票不够时长不给、票只能用一次、票换了名字不给。
 * 这四条在，脚本「不玩、直接连调三次上报」就领不到那一共 6 分。
 */
public class LinkTicketTest {

    /**
     * 单测用固定密钥
     */
    private static final String KEY = "unit-test-key";
    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private File file() throws Exception {
        return new File(folder.getRoot(), "link-game.json");
    }

    private LinkGameStore store() throws Exception {
        return new LinkGameStore(file(), KEY);
    }

    /**
     * 一张票都没领就拿不到次数
     */
    @Test
    public void noTicketNoReward() throws Exception {
        LinkGameStore s = store();
        assertFalse(s.consumeTicket("老王", null));
        assertFalse(s.consumeTicket("老王", ""));
        assertFalse(s.consumeTicket("老王", "made-up-ticket"));
        assertEquals(-1L, s.ticketAgeMs());
    }

    /**
     * 刚开的票（不到 45 秒）不能核销：这条挡住「秒开秒交」
     */
    @Test
    public void tooShortIsRejected() throws Exception {
        LinkGameStore s = store();
        String t = s.issueTicket("老王");
        assertTrue(s.ticketAgeMs() >= 0);
        assertFalse(s.consumeTicket("老王", t));
        // 没核销掉，票还在
        assertNotEquals(-1L, s.ticketAgeMs());
    }

    /**
     * 够时长的票能核销，而且只核销一次
     */
    @Test
    public void consumedOnlyOnce() throws Exception {
        LinkGameStore s = store();
        String t = s.issueTicketAt("老王", System.currentTimeMillis() - 60_000L);
        assertTrue(s.consumeTicket("老王", t));
        assertFalse(s.consumeTicket("老王", t));
        assertEquals(-1L, s.ticketAgeMs());
    }

    /**
     * 票认名字：同一个账号体系下换名字不能用别人的票
     */
    @Test
    public void ticketBelongsToPlayer() throws Exception {
        LinkGameStore s = store();
        String t = s.issueTicketAt("老王", System.currentTimeMillis() - 60_000L);
        assertFalse(s.consumeTicket("阿珍", t));
        // 本人还能接着用
        assertTrue(s.consumeTicket("老王", t));
    }

    /**
     * 票据要落盘：重启 App（新建一个 store 读同一个文件）还得认得出票
     */
    @Test
    public void ticketSurvivesRestart() throws Exception {
        String t = store().issueTicketAt("老王", System.currentTimeMillis() - 60_000L);
        LinkGameStore reopened = new LinkGameStore(file(), KEY);
        assertTrue(reopened.consumeTicket("老王", t));
    }

    /**
     * 重新开一局就换一张新票，旧票作废
     */
    @Test
    public void newGameInvalidatesOldTicket() throws Exception {
        LinkGameStore s = store();
        String first = s.issueTicketAt("老王", System.currentTimeMillis() - 60_000L);
        String second = s.issueTicketAt("老王", System.currentTimeMillis() - 60_000L);
        assertNotEquals(first, second);
        assertFalse(s.consumeTicket("老王", first));
        assertTrue(s.consumeTicket("老王", second));
    }
}
