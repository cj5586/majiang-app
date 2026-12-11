package com.majiang.app.server.api;

import android.content.Context;

import com.majiang.app.security.EnvGuard;

import java.util.List;

/**
 * 设备环境风险：有没有 root、调试器、注入框架，以及怎么把这几条原因说给玩家听。
 *
 * <p>{@link EnvGuard} 只负责查，怎么说人话归这里管——连连看上报和设置页的安全状态
 * 都要拼同一句话，两处各写一份迟早说错。
 *
 * @author PC
 */
public final class EnvRisk {

    private EnvRisk() {
        // 纯工具类，不给实例化
    }

    /**
     * 当前设备的环境风险清单。
     *
     * @param context 上下文
     * @return 风险原因，空表示没查出问题
     */
    public static List<String> reasons(Context context) {
        return EnvGuard.get(context).reasons();
    }

    /**
     * 把多条原因拼成一句中文，用「、」隔开。
     *
     * @param reasons 风险原因
     * @return 拼好的文案，空清单返回空串
     */
    public static String describe(List<String> reasons) {
        StringBuilder text = new StringBuilder();
        for (String reasonText : reasons) {
            if (text.length() > 0) {
                text.append("、");
            }
            text.append(reasonText);
        }
        return text.toString();
    }
}
