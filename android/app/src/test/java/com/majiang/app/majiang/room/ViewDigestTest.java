package com.majiang.app.majiang.room;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * O-01：状态帧的版本号。
 *
 * <p>版本号是「不重绘」的唯一判据，所以它必须做到两件事：内容一模一样时号码一定一样
 * （否则省不下重绘），内容只要动一个字段号码就得变（否则画面会停住）。
 */
public class ViewDigestTest {

    private static Map<String, Object> frame() {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("roomId", "8888");
        v.put("phase", "TURN");
        v.put("currentSeat", 0);
        v.put("wallCount", 42);
        List<Map<String, Object>> players = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Map<String, Object> p = new LinkedHashMap<>();
            p.put("seat", i);
            p.put("name", "P" + i);
            p.put("score", 20);
            p.put("handCount", 13);
            players.add(p);
        }
        v.put("players", players);
        List<Object> logs = new ArrayList<>();
        logs.add("开局");
        v.put("logs", logs);
        return v;
    }

    @Test
    public void 同样的一帧号码相同() {
        assertEquals(ViewDigest.of(frame()), ViewDigest.of(frame()));
    }

    @Test
    public void 分数变一位号码就变() {
        Map<String, Object> a = frame();
        Map<String, Object> b = frame();
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> pb = (List<Map<String, Object>>) b.get("players");
        pb.get(2).put("score", 18);
        assertNotEquals(ViewDigest.of(a), ViewDigest.of(b));
    }

    @Test
    public void 列表长度变化号码也变() {
        Map<String, Object> a = frame();
        Map<String, Object> b = frame();
        @SuppressWarnings("unchecked")
        List<Object> logs = (List<Object>) b.get("logs");
        logs.add("P0 打出 3 万");
        assertNotEquals(ViewDigest.of(a), ViewDigest.of(b));
    }

    @Test
    public void 空帧不炸() {
        assertEquals(ViewDigest.of(null), ViewDigest.of(null));
    }

    @Test
    public void 只有读秒变号码不变() {
        Map<String, Object> a = frame();
        Map<String, Object> b = frame();
        a.put("remainingSeconds", 12);
        b.put("remainingSeconds", 11);
        // 读秒每秒都变，它要是进了摘要，增量接口就永远命中不了
        assertEquals(ViewDigest.of(a), ViewDigest.of(b));
    }
}
