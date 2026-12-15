package com.majiang.app;

import android.app.Application;
import android.util.Log;

import com.majiang.app.majiang.engine.EngineLog;
import com.majiang.app.majiang.room.ScoreArchive;
import com.majiang.app.security.Integrity;
import com.majiang.app.security.RunLog;
import com.majiang.app.server.GameService;

/**
 * 应用入口。
 *
 * 原来 Spring Boot 靠 @PostConstruct 初始化房间管理器和定时器线程池，
 * 这里改成显式的 onCreate 时机初始化，生命周期由 Application 托管。
 *
 * @author PC
 */
public class MajiangApp extends Application {

    private static MajiangApp instance;
    private GameService gameService;

    public static MajiangApp get() {
        return instance;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        // BUG-132：引擎层不直接引 android.util.Log —— 单测跑在本地 JVM，那里 Log 是抛
        // "Stub!" 的空桩，一句日志就能打断整局。真实出口在这里装，正文原样转给 Logcat。
        EngineLog.install(new EngineLog.Sink() {
            @Override
            public void i(String tag, String message) {
                Log.i(tag, message);
            }

            @Override
            public void w(String tag, String message) {
                Log.w(tag, message);
            }
        });
        // O-29：先把运行日志的落点定下来，后面任何一步出问题都能留下现场
        RunLog.init(this);
        // 积分账本落在应用私有目录，跟钱包、皮肤存档放一块；
        // 存档带签名，密钥由应用签名证书 + 设备号算出（见 Integrity）
        gameService = new GameService(new ScoreArchive(getFilesDir(),
                Integrity.signer(this), Integrity.legacySigner(this)));
        gameService.start();
    }

    /** 全局唯一的房间管理服务，本地 HTTP 服务器所有请求都走它 */
    public GameService gameService() {
        return gameService;
    }

    @Override
    public void onTerminate() {
        if (gameService != null) {
            gameService.stop();
        }
        super.onTerminate();
    }
}
