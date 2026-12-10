package com.majiang.app.majiang.wallet;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

/**
 * 换手机移机码：只迁积分，签名字段挡手改（爸爸 2026-12-04 口径）。
 */
public class MigrateCodeTest {

    private static final long NOW = 1_800_000_000_000L;

    @Test
    public void 生成的码能解回昵称和积分() {
        String code = MigrateCode.encode("老王", 37, NOW, 88, "老江湖");
        MigrateCode.Payload payload = MigrateCode.decode(code, NOW + 1000);
        assertNotNull("刚生成的码应该解得出来", payload);
        assertEquals("老王", payload.name);
        assertEquals(37, payload.score);
        assertEquals(NOW, payload.at);
        assertEquals("历史最高分要一起带过去，否则新机一登就掉身份", 88, payload.peak);
        assertEquals("称号也带过去", "老江湖", payload.title);
    }

    @Test
    public void 欠的分也一起带过去() {
        String code = MigrateCode.encode("老王", -45, NOW, 0, "");
        MigrateCode.Payload payload = MigrateCode.decode(code, NOW + 1000);
        assertNotNull(payload);
        assertEquals(-45, payload.score);
    }

    @Test
    public void 改一位就对不上() {
        String code = MigrateCode.encode("老王", 37, NOW, 37, "");
        char[] chars = code.toCharArray();
        int at = code.length() - 1;
        chars[at] = chars[at] == 'a' ? 'b' : 'a';
        assertNull("签名不对必须拒掉", MigrateCode.decode(new String(chars), NOW));
    }

    @Test
    public void 过期的码不能用() {
        String code = MigrateCode.encode("老王", 37, NOW, 37, "");
        assertNull(MigrateCode.decode(code, NOW + MigrateCode.TTL_MS + 1));
    }

    @Test
    public void 乱输入不炸() {
        assertNull(MigrateCode.decode(null, NOW));
        assertNull(MigrateCode.decode("", NOW));
        assertNull(MigrateCode.decode("随便打的", NOW));
        assertNull(MigrateCode.decode("MJ1-zz-00", NOW));
    }
}
