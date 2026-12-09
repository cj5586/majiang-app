//
//  QRScanner.swift
//  青岛麻将 · iOS
//
//  App 内相机扫码（OO-06 加入方视角，iOS 独有）。
//
//  为什么 iOS 要自己做：安卓那边是「房主出示二维码，朋友用系统相机扫开浏览器」，
//  因为安卓的页面就是从房主的机器上加载的。iOS 这边页面装在本机、地址是 127.0.0.1，
//  系统相机扫开只会在 Safari 里打开一个连不通的地址，所以加入方只能在 App 内扫。
//
//  流程与前端配合（见 www/js/core/ios-bridge.js 的 scanQrCode）：
//      同步 XHR /__native/scanQr  ->  立刻回 {"ok":true,"pending":true,"id":N}
//      主线程弹全屏取景器，读到码后 evaluateJavaScript 调 __iosQrResult(N, "{...}")
//  返回 pending 而不是等结果，是因为同步 XHR 跑在页面主线程上，而相机预览必须由主线程跑 ——
//  在那儿死等就成了两层互相卡死（和存相册那条同一个道理）。
//

import AVFoundation
import UIKit

final class QRScanner: NSObject {

    enum Outcome {
        case code(String)
        case cancelled(String)
        case failed(String)
    }

    private var controller: QRScannerViewController?

    /// 在宿主 VC 上盖一层取景器；只会回调一次
    func scan(from host: UIViewController?, completion: @escaping (Outcome) -> Void) {
        if controller != nil {
            // 上一把还没关掉：直接当「已取消」，别叠两层取景器把相机会话抢乱
            completion(.failed("上一次扫码还没关掉，请稍后再试"))
            return
        }

        let status = AVCaptureDevice.authorizationStatus(for: .video)
        switch status {
        case .authorized:
            present(from: host, completion: completion)
        case .notDetermined:
            AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
                DispatchQueue.main.async {
                    if granted {
                        self?.present(from: host, completion: completion)
                    } else {
                        completion(.failed("没有相机权限，请到 设置 → 隐私 → 相机 里允许"))
                    }
                }
            }
        case .denied, .restricted:
            completion(.failed("没有相机权限，请到 设置 → 隐私 → 相机 里允许"))
        @unknown default:
            completion(.failed("这台设备用不了相机"))
        }
    }

    private func present(from host: UIViewController?, completion: @escaping (Outcome) -> Void) {
        guard let host = host else {
            completion(.failed("当前没有可用的界面，扫码打不开"))
            return
        }
        let vc = QRScannerViewController()
        vc.onFinished = { [weak self] outcome in
            self?.controller = nil
            completion(outcome)
        }
        controller = vc
        vc.modalPresentationStyle = .fullScreen
        vc.modalTransitionStyle = .coverVertical
        host.present(vc, animated: true, completion: nil)
    }
}

/// 全屏取景器：黑底 + 相机预览 + 一句提示 + 取消按钮
final class QRScannerViewController: UIViewController, AVCaptureMetadataOutputObjectsDelegate {

    var onFinished: ((QRScanner.Outcome) -> Void)?

    private let session = AVCaptureSession()
    private let sessionQueue = DispatchQueue(label: "com.majiang.qr.session")
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private let hintLabel = UILabel()
    private let cancelButton = UIButton(type: .system)
    private var finished = false
    private var configured = false

    override var prefersStatusBarHidden: Bool { true }
    override var supportedInterfaceOrientations: UIInterfaceOrientationMask { .landscape }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        setupUI()
        configureSession()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        previewLayer?.frame = view.bounds
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        guard configured else { return }
        // startRunning 会阻塞几百毫秒，绝不能放主线程（会卡住转场动画）
        sessionQueue.async { [session] in
            if !session.isRunning {
                session.startRunning()
            }
        }
    }

    override func viewWillDisappear(_ animated: Bool) {
        super.viewWillDisappear(animated)
        stopSession()
    }

    // MARK: - UI

    private func setupUI() {
        let preview = AVCaptureVideoPreviewLayer(session: session)
        preview.videoGravity = .resizeAspectFill
        preview.frame = view.bounds
        view.layer.addSublayer(preview)
        previewLayer = preview

        // 中间一个取景框，纯装饰，让玩家知道往哪儿对
        let frameView = UIView()
        frameView.translatesAutoresizingMaskIntoConstraints = false
        frameView.layer.borderColor = UIColor(red: 0.98, green: 0.83, blue: 0.39, alpha: 1).cgColor
        frameView.layer.borderWidth = 2
        frameView.layer.cornerRadius = 12
        frameView.backgroundColor = .clear
        view.addSubview(frameView)

        hintLabel.translatesAutoresizingMaskIntoConstraints = false
        hintLabel.text = "对准房主的「扫码进房」二维码"
        hintLabel.textColor = UIColor(white: 1, alpha: 0.92)
        hintLabel.font = UIFont.systemFont(ofSize: 16, weight: .medium)
        hintLabel.numberOfLines = 0
        hintLabel.textAlignment = .center
        view.addSubview(hintLabel)

        cancelButton.translatesAutoresizingMaskIntoConstraints = false
        cancelButton.setTitle("取消", for: .normal)
        cancelButton.setTitleColor(UIColor(red: 0.98, green: 0.83, blue: 0.39, alpha: 1), for: .normal)
        cancelButton.titleLabel?.font = UIFont.systemFont(ofSize: 17, weight: .medium)
        cancelButton.addTarget(self, action: #selector(cancelTapped), for: .touchUpInside)
        view.addSubview(cancelButton)

        NSLayoutConstraint.activate([
            frameView.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            frameView.centerYAnchor.constraint(equalTo: view.centerYAnchor, constant: -10),
            frameView.widthAnchor.constraint(equalToConstant: 220),
            frameView.heightAnchor.constraint(equalToConstant: 220),

            hintLabel.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            hintLabel.topAnchor.constraint(equalTo: frameView.bottomAnchor, constant: 16),
            hintLabel.leadingAnchor.constraint(greaterThanOrEqualTo: view.leadingAnchor, constant: 24),
            hintLabel.trailingAnchor.constraint(lessThanOrEqualTo: view.trailingAnchor, constant: -24),

            cancelButton.centerXAnchor.constraint(equalTo: view.centerXAnchor),
            cancelButton.topAnchor.constraint(equalTo: hintLabel.bottomAnchor, constant: 12)
        ])
    }

    // MARK: - 相机会话

    private func configureSession() {
        guard let device = AVCaptureDevice.default(for: .video),
              let input = try? AVCaptureDeviceInput(device: device) else {
            hintLabel.text = "这台设备打不开相机"
            return
        }
        session.beginConfiguration()
        session.sessionPreset = .high
        if session.canAddInput(input) {
            session.addInput(input)
        }
        let output = AVCaptureMetadataOutput()
        if session.canAddOutput(output) {
            session.addOutput(output)
            // 主线程队列：回调里要收相机、关界面，别在采集线程上折腾 UI
            output.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
            output.metadataObjectTypes = [.qr]
        }
        session.commitConfiguration()
        configured = true
    }

    private func stopSession() {
        sessionQueue.async { [session] in
            if session.isRunning {
                session.stopRunning()
            }
        }
    }

    // MARK: - 回调

    func metadataOutput(_ output: AVCaptureMetadataOutput,
                        didOutput metadataObjects: [AVMetadataObject],
                        from connection: AVCaptureConnection) {
        guard let object = metadataObjects.first as? AVMetadataMachineReadableCodeObject,
              let text = object.stringValue,
              !text.isEmpty else {
            return
        }
        finish(.code(text))
    }

    @objc private func cancelTapped() {
        finish(.cancelled("已取消扫码"))
    }

    private func finish(_ outcome: QRScanner.Outcome) {
        // 一帧里可能连着来好几个回调，只认第一个
        guard !finished else { return }
        finished = true
        stopSession()
        let callback = onFinished
        onFinished = nil
        dismiss(animated: true) {
            callback?(outcome)
        }
    }
}
