package com.majiang.app.majiang.engine;

/**
 * 引擎层的日志出口。
 * <p>
 * 引擎包（rule / engine / room 里的纯逻辑）必须保持「纯 JVM 可测」：单测跑在本地 JVM 上，
 * 那里 {@code android.util.Log} 只是一个抛 {@code RuntimeException: Stub!} 的空桩，
 * 任何一句日志都会把整局打断（BUG-132：163 条单测红 2 条、三个台架全跑成假绿）。
 * <p>
 * 所以引擎层不直接引 android.*，统一从这里出去：Android 端启动时装一个真实实现，
 * 单测 / 台架上没人装就是空实现，一句日志也不花。
 */
public final class EngineLog {

    /** Android 端装进来的真实出口（tag + 正文）。 */
    public interface Sink {
        void i(String tag, String message);

        void w(String tag, String message);
    }

    private static volatile Sink sink;

    private EngineLog() {
    }

    /**
     * 装上真实出口；重复调用以最后一次为准（幂等，不会叠加）。
     *
     * @param target 出口，传 null 等于关掉
     */
    public static void install(Sink target) {
        sink = target;
    }

    /**
     * 普通信息。
     *
     * @param tag     日志标签
     * @param message 正文
     */
    public static void i(String tag, String message) {
        Sink target = sink;
        if (target != null) {
            target.i(tag, message);
        }
    }

    /**
     * 警告。
     *
     * @param tag     日志标签
     * @param message 正文
     */
    public static void w(String tag, String message) {
        Sink target = sink;
        if (target != null) {
            target.w(tag, message);
        }
    }
}