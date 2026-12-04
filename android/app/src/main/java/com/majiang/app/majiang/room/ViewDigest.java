package com.majiang.app.majiang.room;

import java.util.List;
import java.util.Map;

/**
 * 给一帧房间状态算一个整数版本号（O-01）。
 *
 * <p>为什么不用「改动计数器」：牌局里改状态的地方太多（出牌、摸牌、AI 定时器、托管巡检、骰子节奏），
 * 漏一处计数，客户端就会一直停在旧画面上，比多算一遍糟得多。
 * 这里直接把**已经拼好的那一帧**按内容滚一遍哈希：内容一样号码就一样，内容一变号码必变，
 * 不需要任何一处记得去「通知」。
 *
 * <p>只做算术，不拼字符串、不分配大对象——一帧状态大约几千个节点，滚一遍比序列化成 JSON 便宜得多。
 *
 * @author PC
 */
public final class ViewDigest {

    private ViewDigest() {
    }

    /**
     * 算一帧状态的版本号。
     *
     * @param view {@link GameView#build} 出来的那一帧
     * @return 32 位版本号
     */
    public static int of(Object view) {
        return mix(17, view);
    }

    private static int mix(int h, Object v) {
        if (v == null) {
            return h * 31 + 7;
        }
        if (v instanceof Map) {
            Map<?, ?> m = (Map<?, ?>) v;
            int out = h * 31 + m.size();
            for (Map.Entry<?, ?> e : m.entrySet()) {
                out = mix(out, e.getKey());
                out = mix(out, e.getValue());
            }
            return out;
        }
        if (v instanceof List) {
            List<?> l = (List<?>) v;
            int out = h * 31 + l.size();
            for (Object o : l) {
                out = mix(out, o);
            }
            return out;
        }
        if (v instanceof Number) {
            return h * 31 + ((Number) v).hashCode();
        }
        if (v instanceof Boolean) {
            return h * 31 + (((Boolean) v) ? 1231 : 1237);
        }
        return h * 31 + v.toString().hashCode();
    }
}
