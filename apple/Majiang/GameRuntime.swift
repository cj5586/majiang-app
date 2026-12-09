//
//  GameRuntime.swift
//  青岛麻将 · iOS · 牌局运行环境
//
//  把「账本、胜率、房间管理、接口路由」凑成一台，进程里只建一份（单例）：
//  安卓那边由 MajiangApp.onCreate 建 GameService，iOS 由 WebViewController 第一次
//  起页面时调这里；重复进页面也只会拿到同一份，房间不会越开越多。
//

import Foundation

final class GameRuntime {

    static let shared = GameRuntime()

    /// 本机存档目录：Documents（跟诊断包、战绩图同一个地方，玩家在「文件」App 里能看到）
    let filesDir: URL
    /// 本机积分账本
    let archive: ScoreArchive
    /// 胜率记录
    let stats: PlayStats
    /// 房间管理
    let service: GameService
    /// 接口路由
    let router: ApiRouter

    private init() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? URL(fileURLWithPath: NSTemporaryDirectory())
        try? FileManager.default.createDirectory(at: docs, withIntermediateDirectories: true)
        filesDir = docs
        archive = ScoreArchive(directory: docs)
        stats = PlayStats(directory: docs)
        service = GameService(scoreArchive: archive, stats: stats)
        router = ApiRouter(service: service,
                           wwwRoot: LocalHTTPServer.shared.rootURL,
                           filesDir: docs,
                           deviceToken: DeviceIdentity.shared.token)
        service.start()
    }
}
