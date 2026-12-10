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
 * <p>唯一的例外是 {@code remainingSeconds}：它每秒都会减一，但它不是牌局状态。
 * 早年把它一起混进来，结果「一帧没变」的轮询永远判成「变了」，增量接口等于没做。
 *
 * @author PC
 */
public final class ViewDigest {

    /** 读秒字段名：它每秒都在变，不算牌局状态，见 {@link #mix}。 */
    private static final String COUNTDOWN_KEY = "remainingSeconds";

    /** 工具类，禁止实例化。 */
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

    /**
     * 把一个字段的哈希混进种子，逐步累加出整个视图的指纹。
     *
     * @param seed  当前的指纹
     * @param value 要混进来的字段
     * @return 混入后的新指纹
     */
    private static int mix(int seed, Object value) {
        if (value == null) {
            return seed * 31 + 7;
        }
        if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            int out = seed * 31 + map.size();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                // 读秒不是牌局状态：它每秒都在变，混进来号码就每秒都变，
                // 增量接口（unchanged）永远命中不了。牌桌读秒本来就是前端本地跑的，
                // 服务端这一份只当校准值用，所以这里跳过它。
                if (COUNTDOWN_KEY.equals(entry.getKey())) {
                    continue;
                }
                out = mix(out, entry.getKey());
                out = mix(out, entry.getValue());
            }
            return out;
        }
        if (value instanceof List) {
            List<?> list = (List<?>) value;
            int out = seed * 31 + list.size();
            for (Object item : list) {
                out = mix(out, item);
            }
            return out;
        }
        if (value instanceof Number) {
            return seed * 31 + ((Number) value).hashCode();
        }
        if (value instanceof Boolean) {
            return seed * 31 + (((Boolean) value) ? 1231 : 1237);
        }
        return seed * 31 + value.toString().hashCode();
    }
}
