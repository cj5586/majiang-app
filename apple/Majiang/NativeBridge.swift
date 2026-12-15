//
//  NativeBridge.swift
//  青岛麻将 · iOS
//
//  对应安卓 MainActivity 里的 NativeBridge（addJavascriptInterface 那一套，18 个方法）。
//
//  调用链：
//     前端 window.MajiangNative.xxx(a, b)
//     -> www/js/core/ios-bridge.js 同步 XHR POST /__native/xxx {"args":[a,b]}
//     -> LocalHTTPServer 把方法名与参数交给这里
//     -> 本类返回 JSON 字符串，XHR 同步拿到，前端拿到的还是那个字符串
//
//  这样前端 40 多处同步调用一行都不用改。注意：本方法可能跑在 HTTP 服务的工作线程上，
//  任何要动 UI 的活儿都必须 async 丢回主线程，不能在这里 sync 到主线程（会死锁）。
//

import Foundation
import UIKit
import Photos
import AVFoundation

final class NativeBridge {

    /// 分享面板要从哪个 VC 弹
    weak var host: UIViewController?

    /// 往页面里推一句话（由 WebViewController 注入 evaluateJavaScript）。
    /// 存相册这类带系统弹窗的操作不能占着同步 XHR 等结果，只能用这条通道回执。
    var emit: ((String) -> Void)?

    /// 屏幕尺寸/倍率这类 UIKit 数据只能在主线程读，而桥跑在 HTTP 线程，
    /// 页面那边又是同步 XHR（主线程正卡着等我们回包，绝不能反过来去等主线程 —— 会死锁）。
    /// 所以开屏时由 WebViewController 在主线程存一份快照，这里只读这份。
    static var screenPoints: CGSize = .zero
    static var screenScale: CGFloat = 0

    /// App 内扫码（见 QRScanner.swift）；一次只允许一把
    private let qrScanner = QRScanner()
    private let qrLock = NSLock()
    private var qrSeq = 0

    func handle(method: String, args: [Any]) -> String {
        switch method {

        // MARK: 页面

        case "openWebViewUpdate":
            openSystemSettings()
            return ""

        // MARK: 单机推送

        case "startSoloPush":
            // 与安卓一致：起本机 WebSocket，前端连上后收 room-state 立刻拉一次 /state，
            // 轮询退成对账用的兜底。返回 {ok, wsPort}；起不来就 front 端继续轮询。
            _ = GameRuntime.shared
            let wsPort = WsServer.shared.start(basePort: LocalHTTPServer.shared.port + 1)
            guard wsPort != 0 else {
                return "{\"ok\":false,\"msg\":\"本机推送没起来，继续用轮询\"}"
            }
            return "{\"ok\":true,\"wsPort\":\(wsPort)}"

        // MARK: 局域网

        case "startLan":
            // 房主开桌：HTTP 本来就听全部网卡，这里再起 WS + UDP 广播
            _ = GameRuntime.shared
            let roomId = (args.first as? String) ?? ""
            let info = LanHost.shared.start(roomId: roomId)
            return (NativeBridge.jsonString(info) ?? "{\"ok\":false,\"msg\":\"联机启动失败\"}")

        case "stopLan":
            // 收联机：停 WS + 停 UDP 广播。HTTP 服务不动（WebView 还挂在上面，停了页面就断）
            LanHost.shared.stop()
            return "{\"ok\":true}"

        case "stopLanQuiet":
            // 同上，只是前端不回显任何提示
            LanHost.shared.stop()
            return "{\"ok\":true}"

        case "scanLan":
            // 这一步不依赖引擎：UDP 8890 收房主每秒发的 MAJIA 广播，与安卓协议一致。
            // iOS-B12：改由 LanMonitor 常驻收包（App 启动就开），这里基本是直接读内存；
            // 只有手上一条新广播都没有时才补等，且最多 0.9 秒，不再是原来那样一冻 2.5 秒。
            let ms = min(intArg(args, at: 0, fallback: 1200), 1500)
            return LanScanner.scanJSON(scanMs: ms)

        case "getLocalIp":
            return LanScanner.localIP() ?? "127.0.0.1"

        case "getDeviceToken":
            return DeviceIdentity.shared.json

        case "getDeviceTier":
            // 设备档位：前端拿它决定「省电模式」默认开不开（settings.js 的 ecoModeDefault）。
            // 安卓那边看可用内存 / 核心数 / SDK 版本；iOS 这边同样只看客观三项，
            // 不猜机型名 —— 机型名表隔年就过期，还得多维护一份。
            return NativeBridge.deviceTier()

        // MARK: 扫码（iOS 独有）

        case "scanQr":
            // 房主出示的码在 iOS 上只能由 App 内相机来读：系统相机扫开只会跳 Safari，
            // 而对面那台机器上的页面根本连不通。回 pending 交给后台回执，别冻页面。
            return startQrScan()

        // MARK: 蓝牙一对一

        case "btList":
            // iOS 没有「已配对设备列表」这个概念（系统不对外暴露），
            // 蓝牙联机要么用 MultipeerConnectivity，要么走局域网
            return "{\"ok\":false,\"msg\":\"iPhone 读不到已配对设备，请用「局域网加入」\"}"

        case "btHostStart", "btConnect":
            // 爸爸拍板：入口留着，点了给一句明确的说明（比「引擎未接入」更能指路）
            return "{\"ok\":false,\"msg\":\"iOS 版暂不支持蓝牙联机，请用「创建房间 / 搜索加入」走同一 Wi-Fi\"}"

        case "btHostStop", "btDisconnect", "btStopAll":
            return "{\"ok\":true}"

        case "btInfo":
            return "{\"ok\":false,\"msg\":\"iOS 版蓝牙联机尚未接入\"}"

        case "btBind":
            return "{\"ok\":false,\"msg\":\"iOS 版蓝牙联机尚未接入\"}"

        // MARK: 战绩分享图

        case "saveImage":
            return startSaveImage(args)

        case "shareImage":
            return shareImage(args)

        // MARK: 诊断

        case "exportDiagnostics":
            return exportDiagnostics()

        case "presentFile":
            // 前端拿到文件后要弹系统分享面板（目前只有诊断包用到）
            guard let path = args.first as? String else {
                return "{\"ok\":false,\"msg\":\"缺少文件路径\"}"
            }
            // iOS-B17：只允许分享 Documents 里的文件（诊断包就在那儿），
            // 页面传进来的路径一律当不可信输入，越界直接拒，不给 FileManager 去碰的机会
            guard Self.isInsideDocuments(path) else {
                Log.warn("BRIDGE", "拒绝分享越界路径：\(path)")
                return "{\"ok\":false,\"msg\":\"只能分享诊断包目录里的文件\"}"
            }
            presentShareSheet(url: URL(fileURLWithPath: path))
            return "{\"ok\":true}"

        default:
            return "{\"ok\":false,\"msg\":\"未知方法：\(method)\"}"
        }
    }

    // MARK: - 设备档位

    /// 给前端一个「这机器扛不扛得住满血动效」的判断，省电模式拿它当默认值。
    ///
    /// <p>判据只有内存与核心数两项，都是不随系统版本漂移的客观值：
    /// 低于 3GB 算低端（iPhone 8 / SE 这一代是 2GB，A11 + 2GB 上首页那束光很吃合成），
    /// 6GB 起步算高配，中间给 mid。
    ///
    /// - Returns: high / mid / low
    static func deviceTier() -> String {
        let bytes = ProcessInfo.processInfo.physicalMemory
        let gigabytes = Double(bytes) / (1024 * 1024 * 1024)
        let cores = ProcessInfo.processInfo.processorCount
        if gigabytes >= 6 && cores >= 6 {
            return "high"
        }
        if gigabytes < 3 || cores <= 2 {
            return "low"
        }
        return "mid"
    }

    // MARK: - 系统设置

    /// 老内核提示页上的「点这里更新」：iOS 的 WebKit 跟系统走，没有独立可更新的 WebView，
    /// 所以只能把人送到「设置 → 通用 → 软件更新」附近（直接开 App 的设置页）。
    private func openSystemSettings() {
        DispatchQueue.main.async {
            guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
            UIApplication.shared.open(url, options: [:], completionHandler: nil)
        }
    }

    /// 判定路径是否落在 App 的 Documents 里（用 standardized + 前缀比对，挡掉 ../ 绕路）
    private static func isInsideDocuments(_ path: String) -> Bool {
        guard let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first else {
            return false
        }
        let base = docs.standardizedFileURL.path
        let target = URL(fileURLWithPath: path).standardizedFileURL.path
        return target == base || target.hasPrefix(base + "/")
    }

    // MARK: - 存相册
    //
    // 为什么不等结果再返回：前端那条调用是同步 XHR，跑在 JS 主线程上。
    // 写相册本身几百毫秒，但首次要弹「允许访问照片」的系统弹窗 —— 玩家犹豫十秒，
    // 整个页面就冻十秒，连 spinner 都停。所以这里先回 pending，真正的结果走 emit 回执。

    /// dataURL 的字符数上限（iOS-B15）：服务端 body 上限 16MB，这里留一档余量，
    /// 超了立刻回话，别让前端等到超时才弹一句「原生桥未响应」
    private static let maxInlineImageChars = 12 * 1024 * 1024

    private func startSaveImage(_ args: [Any]) -> String {
        guard let dataURL = args.first as? String, let data = Self.decodeImage(dataURL) else {
            return "{\"ok\":false,\"msg\":\"图片数据无效\"}"
        }
        if dataURL.utf8.count > Self.maxInlineImageChars || data.count > Self.maxInlineImageChars {
            return Self.tooLargeJSON(megabytes: data.count)
        }
        let name = Self.cleanName(args.count > 1 ? args[1] as? String : nil)

        let status = PHPhotoLibrary.authorizationStatus(for: .addOnly)
        if status == .denied || status == .restricted {
            return "{\"ok\":false,\"msg\":\"没有相册权限，请到 设置 → 隐私 → 照片 里允许\"}"
        }

        DispatchQueue.global(qos: .userInitiated).async { [weak self] in
            guard let self = self else { return }
            var allowed = (status == .authorized || status == .limited)

            if !allowed {
                // .addOnly 只申请「往相册加照片」这一档，iOS 14 起不会弹整库读取权限
                let sem = DispatchSemaphore(value: 0)
                DispatchQueue.main.async {
                    PHPhotoLibrary.requestAuthorization(for: .addOnly) { result in
                        allowed = (result == .authorized || result == .limited)
                        sem.signal()
                    }
                }
                // 玩家一直不点，最长等 60 秒就当没给，别把线程永久挂住
                _ = sem.wait(timeout: .now() + 60)
            }

            guard allowed else {
                self.emitSave(ok: false, msg: "没有相册权限，请到 设置 → 隐私 → 照片 里允许")
                return
            }

            var ok = false
            let sem = DispatchSemaphore(value: 0)
            PHPhotoLibrary.shared().performChanges({
                let request = PHAssetCreationRequest.forAsset()
                let options = PHAssetResourceCreationOptions()
                options.originalFilename = name
                request.addResource(with: .photo, data: data, options: options)
            }, completionHandler: { success, _ in
                ok = success
                sem.signal()
            })
            _ = sem.wait(timeout: .now() + 20)

            self.emitSave(ok: ok, msg: ok ? "已存到相册" : "相册写入失败，请重试")
        }

        return "{\"ok\":true,\"pending\":true}"
    }

    /// 把结果推回页面：window.__iosBridgeResult(ok, msg) 由 ios-bridge.js 挂上
    private func emitSave(ok: Bool, msg: String) {
        guard let data = try? JSONSerialization.data(withJSONObject: [ok, msg], options: []),
              let text = String(data: data, encoding: .utf8) else { return }
        let args = String(text.dropFirst().dropLast())   // ["a","b"] -> "a","b"
        emit?("window.__iosBridgeResult && window.__iosBridgeResult(\(args));")
    }

    // MARK: - 扫码

    /// 开相机扫码：立刻回 {ok, pending, id}，读到码后由 emitQr 带着同一个 id 回执。
    /// 不在这里等，是因为同步 XHR 卡着页面主线程，而取景器必须由主线程跑。
    private func startQrScan() -> String {
        let status = AVCaptureDevice.authorizationStatus(for: .video)
        if status == .denied || status == .restricted {
            return "{\"ok\":false,\"msg\":\"没有相机权限，请到 设置 → 隐私 → 相机 里允许\"}"
        }

        qrLock.lock()
        qrSeq += 1
        let seq = qrSeq
        qrLock.unlock()

        DispatchQueue.main.async { [weak self] in
            guard let self = self else { return }
            self.qrScanner.scan(from: self.host) { [weak self] outcome in
                guard let self = self else { return }
                switch outcome {
                case .code(let text):
                    self.emitQr(id: seq, ok: true, fields: ["code": text])
                case .cancelled(let msg), .failed(let msg):
                    self.emitQr(id: seq, ok: false, fields: ["msg": msg])
                }
            }
        }
        return "{\"ok\":true,\"pending\":true,\"id\":\(seq)}"
    }

    /// 把扫码结果推回页面：window.__iosQrResult(id, '{"ok":true,"code":"..."}')
    private func emitQr(id: Int, ok: Bool, fields: [String: String]) {
        var payload: [String: Any] = ["ok": ok]
        for (key, value) in fields {
            payload[key] = value
        }
        guard let payloadData = try? JSONSerialization.data(withJSONObject: payload, options: []),
              let payloadText = String(data: payloadData, encoding: .utf8),
              let argsData = try? JSONSerialization.data(withJSONObject: [id, payloadText], options: []),
              let argsText = String(data: argsData, encoding: .utf8) else {
            return
        }
        // [1,"{...}"] -> 1,"{...}"：正好是 __iosQrResult(id, text) 的两个实参，
        // 中间的引号转义交给 JSONSerialization，别自己拼字符串
        let args = String(argsText.dropFirst().dropLast())
        emit?("window.__iosQrResult && window.__iosQrResult(\(args));")
    }

    // MARK: - 分享

    private func shareImage(_ args: [Any]) -> String {
        guard let dataURL = args.first as? String, let data = Self.decodeImage(dataURL) else {
            return "{\"ok\":false,\"msg\":\"图片数据无效\"}"
        }
        if dataURL.utf8.count > Self.maxInlineImageChars || data.count > Self.maxInlineImageChars {
            return Self.tooLargeJSON(megabytes: data.count)
        }
        let name = Self.cleanName(args.count > 1 ? args[1] as? String : nil)
        let fileURL = FileManager.default.temporaryDirectory.appendingPathComponent(name)
        do {
            try data.write(to: fileURL, options: .atomic)
        } catch {
            return "{\"ok\":false,\"msg\":\"临时文件写入失败\"}"
        }
        presentShareSheet(url: fileURL)
        return "{\"ok\":true}"
    }

    /// 系统分享面板：从宿主 VC 弹，iPad 上按 popover 的规矩给一个锚点
    private func presentShareSheet(url: URL) {
        DispatchQueue.main.async { [weak self] in
            guard let host = self?.host else { return }
            // 已经有一个面板在弹（连点两下），别叠着弹第二层
            if host.presentedViewController is UIActivityViewController { return }
            let sheet = UIActivityViewController(activityItems: [url], applicationActivities: nil)
            if let pop = sheet.popoverPresentationController {
                pop.sourceView = host.view
                pop.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY,
                                        width: 0, height: 0)
                pop.permittedArrowDirections = []
            }
            host.present(sheet, animated: true, completion: nil)
        }
    }

    // MARK: - 诊断包（OO-i10）
    //
    // 设置页那个「导出运行日志」在安卓上是走 /api/log/export 写进「下载/麻将App」；
    // iOS 没有公共下载目录，这里改成：把页面日志 + 设备信息拼成一份 txt 落到 App 自己的
    // Documents（文件 App 里能看到「青岛麻将」文件夹），然后直接把分享面板弹出来，
    // 玩家点「存储到文件 / 微信 / 邮件」就能发出来。

    private func exportDiagnostics() -> String {
        let text = diagnosticsText()

        let name = "majiang-diagnostics-\(Self.stampForName()).txt"
        var dir = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first?
            .appendingPathComponent("诊断包", isDirectory: true)
        if dir == nil {
            dir = FileManager.default.temporaryDirectory
        }
        guard let folder = dir else {
            return "{\"ok\":false,\"msg\":\"找不到可写目录\"}"
        }
        do {
            // UIFileSharingEnabled 打开后，文件 App 里能直接看到这个目录
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            let fileURL = folder.appendingPathComponent(name)
            try text.write(to: fileURL, atomically: true, encoding: .utf8)
            presentShareSheet(url: fileURL)
            let json: [String: Any] = [
                "ok": true,
                "where": "文件 App / 我的 iPhone / 青岛麻将 / 诊断包",
                "path": fileURL.path,
                "bytes": text.utf8.count
            ]
            return Self.jsonString(json) ?? "{\"ok\":true}"
        } catch {
            return "{\"ok\":false,\"msg\":\"诊断包写入失败：\(error.localizedDescription)\"}"
        }
    }

    private func diagnosticsText() -> String {
        let info = Bundle.main.infoDictionary
        let short = info?["CFBundleShortVersionString"] as? String ?? "?"
        let build = info?["CFBundleVersion"] as? String ?? "?"
        let system = ProcessInfo.processInfo.operatingSystemVersion
        let points = Self.screenPoints
        let scale = Self.screenScale

        var lines: [String] = []
        lines.append("青岛麻将 iOS 诊断包")
        lines.append("生成时间：\(Self.fullStamp())")
        lines.append("App 版本：\(short) (\(build))")
        lines.append("系统版本：iOS \(system.majorVersion).\(system.minorVersion).\(system.patchVersion)")
        lines.append("机型：\(Self.machineModel())")
        lines.append("屏幕：\(Int(points.width))x\(Int(points.height)) pt @\(Int(scale))x")
        lines.append("本机服务：\(LocalHTTPServer.shared.baseURL)，资源目录 \(LocalHTTPServer.shared.rootURL.lastPathComponent)")
        lines.append("设备标识：\(Self.masked(DeviceIdentity.shared.json))")
        lines.append("")
        lines.append("---- 运行日志（最近 500 条，新的在后）----")
        lines.append(Log.dump())
        return lines.joined(separator: "\n")
    }

    /// 机型标识（iPhone15,3 这种）——比 UIDevice.model 的 "iPhone" 有用得多
    private static func machineModel() -> String {
        var system = utsname()
        uname(&system)
        let machine = withUnsafeBytes(of: &system.machine) { raw -> String in
            let bytes = Array(raw.prefix(while: { $0 != 0 }))
            return String(decoding: bytes, as: UTF8.self)
        }
        return machine.isEmpty ? "未知机型" : machine
    }

    /// 设备 token 只留前后各 6 位：诊断包里不该出现完整的设备标识
    private static func masked(_ json: String) -> String {
        guard let data = json.data(using: .utf8),
              let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let token = obj["deviceToken"] as? String else {
            return "（读不到）"
        }
        guard token.count > 12 else { return token }
        return "\(token.prefix(6))…\(token.suffix(6))"
    }

    private static func jsonString(_ obj: [String: Any]) -> String? {
        guard let data = try? JSONSerialization.data(withJSONObject: obj, options: []),
              let text = String(data: data, encoding: .utf8) else { return nil }
        return text
    }

    private static func stampForName() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyyMMdd-HHmmss"
        return f.string(from: Date())
    }

    private static func fullStamp() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: Date())
    }

    // MARK: - 工具

    /// 图片过大时的统一回话：ok:false + 明确 msg，前端直接弹出来（iOS-B15）
    private static func tooLargeJSON(megabytes: Int) -> String {
        let mb = max(1, megabytes / 1024 / 1024)
        let obj: [String: Any] = [
            "ok": false,
            "error": "tooLarge",
            "msg": "图片太大（约 \(mb)MB），请减少局数后再保存"
        ]
        return jsonString(obj) ?? "{\"ok\":false,\"msg\":\"图片太大\"}"
    }

    private func intArg(_ args: [Any], at index: Int, fallback: Int) -> Int {
        guard args.count > index else { return fallback }
        if let n = args[index] as? NSNumber { return n.intValue }
        if let s = args[index] as? String, let n = Int(s) { return n }
        return fallback
    }

    /// data:image/png;base64,xxx -> 字节
    private static func decodeImage(_ dataURL: String) -> Data? {
        guard let comma = dataURL.firstIndex(of: ",") else { return nil }
        let base64 = String(dataURL[dataURL.index(after: comma)...])
        return Data(base64Encoded: base64, options: .ignoreUnknownCharacters)
    }

    /// 文件名清洗：只留字母数字和 . _ -（中文名保留，iOS 相册认中文文件名），
    /// 路径分隔符与引号一律滤掉，避免拿玩家输入去拼路径
    private static func cleanName(_ raw: String?) -> String {
        var name = (raw ?? "").filter { ch in
            ch.isLetter || ch.isNumber || ch == "." || ch == "_" || ch == "-"
        }
        if name.isEmpty || name.count > 64 {
            let ts = Int(Date().timeIntervalSince1970 * 1000)
            name = "majiang-\(ts).png"
        }
        if !name.lowercased().hasSuffix(".png") {
            name += ".png"
        }
        return name
    }
}
