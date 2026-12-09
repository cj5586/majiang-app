//
//  AppDelegate.swift
//  青岛麻将 · iOS
//

import AVFoundation
import UIKit

@main
final class AppDelegate: UIResponder, UIApplicationDelegate {

    func application(_ application: UIApplication,
                     didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        Log.info("APP", "启动，版本 \(Bundle.main.infoDictionary?["CFBundleShortVersionString"] ?? "?")")
        // 音频会话必须在页面开始播之前就配好，否则第一声「碰」会哑掉
        AudioSessionManager.shared.configure()
        return true
    }

    func application(_ application: UIApplication,
                     configurationForConnecting connectingSceneSession: UISceneSession,
                     options: UIScene.ConnectionOptions) -> UISceneConfiguration {
        let config = UISceneConfiguration(name: "Default Configuration",
                                          sessionRole: connectingSceneSession.role)
        config.delegateClass = SceneDelegate.self
        return config
    }
}

/// 音频会话：决定「iPhone 静音键拨到静音时，牌桌还出不出声」，以及来电之后能不能恢复。
///
/// <p>安卓那边 setMediaPlaybackRequiresUserGesture(false) 之后有声就出，不看任何开关；
/// 为了对齐，这里用 {@code .playback}：静音键拨到静音也照出。
/// 想让 App 尊重静音键（拨到静音就全场无声），把下面的 .playback 换成 .ambient，只改这一处。
///
/// <p>{@code .mixWithOthers}：用户后台开着网易云/播客时不打断别人，我们的音效混进去。
/// 不加这条，一进游戏就会把用户的音乐掐掉，体验比没声音还差。
final class AudioSessionManager {

    static let shared = AudioSessionManager()

    /// 打断结束 / 媒体服务被重置：页面得把 BGM、语音重新拉起来（SceneDelegate 监听）
    static let didResume = Notification.Name("MajiangAudioDidResume")
    /// 被打断（来电、闹钟）：页面按「切后台」处理，先停语音和轮询
    static let didInterrupt = Notification.Name("MajiangAudioDidInterrupt")

    private let session = AVAudioSession.sharedInstance()
    private var observing = false

    private init() {}

    func configure() {
        applyCategory()
        activate()
        guard !observing else { return }
        observing = true

        let center = NotificationCenter.default
        center.addObserver(forName: AVAudioSession.interruptionNotification,
                           object: nil, queue: .main) { [weak self] note in
            guard let raw = note.userInfo?[AVAudioSessionInterruptionTypeKey] as? UInt,
                  let type = AVAudioSession.InterruptionType(rawValue: raw) else { return }
            switch type {
            case .began:
                Log.info("AUDIO", "音频被打断（来电/闹钟）")
                center.post(name: AudioSessionManager.didInterrupt, object: nil)
            case .ended:
                // 系统只把会话置为 inactive，不重新 setActive 的话整局都不会再有声音
                Log.info("AUDIO", "打断结束，重新激活")
                self?.applyCategory()
                self?.activate()
                center.post(name: AudioSessionManager.didResume, object: nil)
            @unknown default:
                break
            }
        }

        center.addObserver(forName: AVAudioSession.mediaServicesWereResetNotification,
                           object: nil, queue: .main) { [weak self] _ in
            // 媒体服务整体重启（少见，但重启后旧配置全废），必须重新配一遍
            Log.warn("AUDIO", "媒体服务被系统重置，重新配置")
            self?.applyCategory()
            self?.activate()
            center.post(name: AudioSessionManager.didResume, object: nil)
        }
    }

    /// 切后台时把会话交还系统，别的 App 的音乐能立刻接上
    func deactivateForBackground() {
        do {
            try session.setActive(false, options: .notifyOthersOnDeactivation)
        } catch {
            Log.warn("AUDIO", "会话让出失败：\(error)")
        }
    }

    func activate() {
        do {
            try session.setActive(true)
        } catch {
            Log.error("AUDIO", "会话激活失败：\(error)")
        }
    }

    private func applyCategory() {
        do {
            try session.setCategory(.playback, mode: .default, options: [.mixWithOthers])
        } catch {
            Log.error("AUDIO", "会话分类设置失败：\(error)")
        }
    }
}
