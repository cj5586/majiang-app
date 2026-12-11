package com.majiang.app.server.api;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/**
 * 从 assets 里读文本资源。
 *
 * <p>规则文档、变更日志、皮肤名对照表都放在 assets 里，读法一样：能读出来就用文件里的，
 * 读不到给一句兜底文案，不让页面空着。原来这段长在 {@code ApiRouter} 里，
 * 后来皮肤目录那块也要读，就单独提出来了。
 *
 * @author PC
 */
public final class AssetReader {

    private AssetReader() {
        // 纯工具类，不给实例化
    }

    /**
     * 读 assets 里的一个文本文件（UTF-8）。
     *
     * @param context  应用上下文
     * @param name     assets 下的相对路径
     * @param fallback 读不到时返回的兜底文案
     * @return 文件内容；读不到返回兜底文案
     */
    public static String read(Context context, String name, String fallback) {
        if (context == null || name == null) {
            return fallback;
        }
        try (InputStream in = context.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int readBytes;
            while ((readBytes = in.read(buffer)) > 0) {
                out.write(buffer, 0, readBytes);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        } catch (IOException iOException) {
            return fallback;
        }
    }
}
