package com.majiang.app.security;

/**
 * 关流与十六进制转换的公共工具。
 * <p>账本、局域网、蓝牙几条链上都要用这两件事，原先每处各抄一份，
 * 现在统一收在这里，以后改行为只改一处。
 *
 * @author PC
 */
public final class IoUtil {

    /** 工具类，禁止实例化。 */
    private IoUtil() {
    }

    /**
     * 静默关流：关的时候出异常也吞掉，免得盖住真正的错误。
     *
     * @param closeable 要关的资源，允许为 null
     */
    public static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 关闭失败没有补救手段，忽略
        }
    }

    /**
     * 字节数组转小写十六进制字符串。
     *
     * @param raw 原始字节
     * @return 十六进制文本，入参为 null 时返回空串
     */
    public static String hex(byte[] raw) {
        if (raw == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(raw.length * 2);
        for (byte dataByte : raw) {
            builder.append(Character.forDigit((dataByte >> 4) & 0xF, 16));
            builder.append(Character.forDigit(dataByte & 0xF, 16));
        }
        return builder.toString();
    }
}
