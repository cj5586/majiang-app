//
//  SceneDelegate.swift
//  青岛麻将 · iOS
//
//  前后台与安卓 MainActivity.onPause / onResume 对齐：
//  切后台 -> window.appPause()（停轮询、停语音、BGM 只暂停）
//  回前台 -> window.appResume()（恢复 BGM、立刻刷一次房间状态）
//

import UIKit

final class SceneDelegate: UIResponder, UIWindowSceneDelegate {

    var window: UIWindow?
    private weak var controller: WebViewController?
    private var audioObservers: [NSObjectProtocol] = []

    func scene(_ scene: UIScene,
               willConnectTo session: UISceneSession,
               options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene else { return }

        let window = UIWindow(windowScene: windowScene)
        let root = WebViewController()
        window.rootViewController = root
        window.backgroundColor = WebViewController.splashBackground
        window.makeKeyAndVisible()

        self.window = window
        self.controller = root

        // 来电/闹钟打断结束时，会话虽然重新激活了，页面里的 BGM 还停在「被系统按暂停」那一刻。
        // 借 appPause / appResume 这对现成入口把它拉回来，和切前后的处理完全一致。
        let center = NotificationCenter.default
        audioObservers.append(center.addObserver(forName: AudioSessionManager.didInterrupt,
                                                 object: nil, queue: .main) { [weak self] _ in
            self?.controller?.runJS("window.appPause && window.appPause();")
        })
        audioObservers.append(center.addObserver(forName: AudioSessionManager.didResume,
                                                 object: nil, queue: .main) { [weak self] _ in
            self?.controller?.runJS("window.appResume && window.appResume();")
        })
    }

    func sceneWillResignActive(_ scene: UIScene) {
        controller?.runJS("window.appPause && window.appPause();")
    }

    func sceneDidBecomeActive(_ scene: UIScene) {
        // 回到前台先把音频会话要回来，再让页面恢复播放（顺序反了会哑半秒）
        AudioSessionManager.shared.activate()
        controller?.runJS("window.appResume && window.appResume();")
    }

    func sceneDidEnterBackground(_ scene: UIScene) {
        // 让出音频会话：走电话时用户的音乐/播客能立刻响起来
        AudioSessionManager.shared.deactivateForBackground()
    }
}
