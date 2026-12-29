import Network
import UIKit
import WebKit

/// モビエイドの画面（Web）を表示し、通知・写真・共有・印刷・ロックなど端末の機能だけを受け持つ
final class MobiaidWebViewController: UIViewController, WKNavigationDelegate, WKUIDelegate, WKScriptMessageHandler {
    private let appOrigin = URL(string: Bundle.main.object(forInfoDictionaryKey: "MobiaidWebOrigin") as? String ?? "")
        ?? URL(string: "https://app.mobiaid-app.com")!
    private var errorView: UIView?
    private var networkMonitor: NWPathMonitor?
    private var sawFirstPath = false
    private var quickRetries = 0
    /// 今から表示するページが、サーバーの障害の画面か
    private var serverDown = false
    private var webView: WKWebView!
    private var pendingDeepLink: String?
    /// 2026-10-24：今のページの画面側がリンクを受け取れる状態か。runtime.ready で true、別のページに置き換わるたびに false
    private var runtimeReady = false
    private var lastDelivered: (path: String, at: Date)?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white

        let content = WKUserContentController()
        content.add(WeakMessageHandler(self), name: "mobiaid")

        let config = WKWebViewConfiguration()
        config.userContentController = content
        config.websiteDataStore = .default()
        // 2026-10-25：アプリの目印。サーバーはこの目印のあるページにだけネイティブ用の起動スクリプトを足す（Web・PWA の表示は変えない）。
        // 目印は画面の行き先・表示にだけ使い、権限の判断には使わない
        config.applicationNameForUserAgent = "Mobile/15E148 " + AppProfile.userAgentMark

        webView = WKWebView(frame: .zero, configuration: config)
        webView.navigationDelegate = self
        webView.uiDelegate = self
        webView.allowsBackForwardNavigationGestures = true
        webView.scrollView.contentInsetAdjustmentBehavior = .never
        #if DEBUG
        if #available(iOS 16.4, *) { webView.isInspectable = true }   // ストアに出すビルドでは無効
        #endif
        webView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(webView)

        NSLayoutConstraint.activate([
            webView.leadingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.leadingAnchor),
            webView.trailingAnchor.constraint(equalTo: view.safeAreaLayoutGuide.trailingAnchor),
            webView.topAnchor.constraint(equalTo: view.safeAreaLayoutGuide.topAnchor),
            webView.bottomAnchor.constraint(equalTo: view.safeAreaLayoutGuide.bottomAnchor)
        ])

        webView.load(URLRequest(url: appOrigin))
    }

    func userContentController(_ userContentController: WKUserContentController, didReceive message: WKScriptMessage) {
        guard message.name == "mobiaid",
              message.frameInfo.isMainFrame,
              message.frameInfo.securityOrigin.protocol == appOrigin.scheme,
              message.frameInfo.securityOrigin.host == appOrigin.host,
              isTrustedPage(),
              let body = message.body as? [String: Any],
              let action = body["action"] as? String else { return }

        let requestID = body["request_id"] as? String

        switch action {
        case "runtime.ready":
            // ready は「リンクを受け取れる」という合図だけ。ログインや権限の判断には使わない（判断は画面とサーバー）
            runtimeReady = true
            quickRetries = 0
            if let path = pendingDeepLink {
                pendingDeepLink = nil
                deliverDeepLink(path: path)
            }

        case "openExternal":
            guard let raw = body["url"] as? String,
                  let url = URL(string: raw),
                  ["https", "http", "tel", "mailto"].contains(url.scheme?.lowercased() ?? ""),
                  !NativeRules.isPaymentPage(url) else {
                respond(requestID: requestID, ok: false, code: "INVALID_URL", error: "invalid external URL")
                return
            }
            UIApplication.shared.open(url)
            respond(requestID: requestID, ok: true, result: ["opened": true])

        case "push.getState":
            MobiaidPushManager.shared.refreshState { state in
                DispatchQueue.main.async { self.respond(requestID: requestID, ok: true, result: state) }
            }

        case "push.enable":
            MobiaidPushManager.shared.enable { result in
                DispatchQueue.main.async {
                    switch result {
                    case .success(let state):
                        self.respond(requestID: requestID, ok: true, result: state)
                    case .failure(let error):
                        self.respond(requestID: requestID, ok: false, code: "PUSH_ENABLE_FAILED", error: error.localizedDescription)
                    }
                }
            }

        case "push.disable":
            MobiaidPushManager.shared.disable { state in
                DispatchQueue.main.async { self.respond(requestID: requestID, ok: true, result: state) }
            }

        case "badge.set":
            let count = body["count"] as? Int ?? 0
            MobiaidPushManager.shared.setBadge(count)
            respond(requestID: requestID, ok: true, result: ["count": max(0, count)])

        case "badge.clear":
            MobiaidPushManager.shared.clearBadge()
            respond(requestID: requestID, ok: true, result: ["count": 0])

        case "location.ensurePermission":
            MobiaidLocationPermissionManager.shared.ensureWhenInUse { granted in
                DispatchQueue.main.async {
                    if granted {
                        self.respond(requestID: requestID, ok: true, result: ["granted": true])
                    } else {
                        self.respond(requestID: requestID, ok: false, code: "LOCATION_PERMISSION_DENIED", error: "location permission denied")
                    }
                }
            }

        case "clipboard.write":
            guard let value = body["text"] as? String,
                  value.count <= 10_000 else {
                respond(requestID: requestID, ok: false, code: "INVALID_CLIPBOARD_TEXT", error: "invalid clipboard text")
                return
            }
            UIPasteboard.general.string = value
            respond(requestID: requestID, ok: true, result: ["copied": true])

        case "file.share":
            guard let base64 = body["base64"] as? String,
                  let data = Data(base64Encoded: base64),
                  !data.isEmpty,
                  data.count <= 5_000_000 else {
                respond(requestID: requestID, ok: false, code: "INVALID_FILE", error: "invalid file payload")
                return
            }
            let rawName = String((body["filename"] as? String ?? AppProfile.filePrefix + "-file").prefix(180))
            let fileName = NativeRules.safeFileName(rawName)
            let url = FileManager.default.temporaryDirectory.appendingPathComponent(fileName)
            do {
                try data.write(to: url, options: .atomic)
                let activity = UIActivityViewController(activityItems: [url], applicationActivities: nil)
                activity.completionWithItemsHandler = { _, _, _, _ in
                    try? FileManager.default.removeItem(at: url)
                }
                guard let host = presenter() else {
                    try? FileManager.default.removeItem(at: url)
                    respond(requestID: requestID, ok: false, code: "FILE_SHARE_FAILED", error: "another dialog is open")
                    return
                }
                activity.popoverPresentationController?.sourceView = host.view
                activity.popoverPresentationController?.sourceRect = CGRect(x: host.view.bounds.midX, y: host.view.bounds.midY, width: 1, height: 1)
                host.present(activity, animated: true)
                respond(requestID: requestID, ok: true, result: ["presented": true])
            } catch {
                respond(requestID: requestID, ok: false, code: "FILE_WRITE_FAILED", error: error.localizedDescription)
            }

        case "document.printHtml":
            guard let html = body["html"] as? String,
                  !html.isEmpty,
                  html.utf8.count <= 1_000_000 else {
                respond(requestID: requestID, ok: false, code: "INVALID_PRINT_DOCUMENT", error: "invalid print document")
                return
            }
            let title = String((body["title"] as? String ?? AppProfile.name).prefix(120))
            let printInfo = UIPrintInfo(dictionary: nil)
            printInfo.outputType = .general
            printInfo.jobName = title
            let controller = UIPrintInteractionController.shared
            controller.printInfo = printInfo
            controller.printFormatter = UIMarkupTextPrintFormatter(markupText: html)
            presentPrinter(controller)
            respond(requestID: requestID, ok: true, result: ["presented": true])

        case "page.print":
            let info = UIPrintInfo(dictionary: nil)
            info.outputType = .general
            info.jobName = String((body["title"] as? String ?? AppProfile.name).prefix(120))
            let controller = UIPrintInteractionController.shared
            controller.printInfo = info
            controller.printFormatter = webView.viewPrintFormatter()
            presentPrinter(controller)
            respond(requestID: requestID, ok: true, result: ["presented": true])

        case "lock.getState":
            respond(requestID: requestID, ok: true, result: AppLock.shared.state)

        case "lock.set":
            AppLock.shared.setEnabled(body["enabled"] as? Bool ?? false) { ok in
                if ok { self.respond(requestID: requestID, ok: true, result: AppLock.shared.state) }
                else { self.respond(requestID: requestID, ok: false, code: "LOCK_FAILED", error: "app lock was not changed") }
            }

        case "session.signedOut":
            AppLock.shared.clear()
            MobiaidPushManager.shared.clearBadge()
            respond(requestID: requestID, ok: true, result: AppLock.shared.state)

        case "device.getInfo":
            let info = Bundle.main.infoDictionary ?? [:]
            respond(requestID: requestID, ok: true, result: [
                "platform": "ios",
                "os_version": UIDevice.current.systemVersion,
                "app_version": info["CFBundleShortVersionString"] as? String ?? "",
                "build_number": info["CFBundleVersion"] as? String ?? "",
                "installation_id": MobiaidInstallationID.get()
            ])

        case "device.openSettings":
            guard let url = URL(string: UIApplication.openSettingsURLString) else {
                respond(requestID: requestID, ok: false, code: "SETTINGS_UNAVAILABLE", error: "settings URL unavailable")
                return
            }
            UIApplication.shared.open(url)
            respond(requestID: requestID, ok: true, result: ["opened": true])

        default:
            respond(requestID: requestID, ok: false, code: "UNKNOWN_ACTION", error: "unknown native action")
        }
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptAlertPanelWithMessage message: String,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping @MainActor @Sendable () -> Void
    ) {
        let alert = UIAlertController(title: AppProfile.name, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in completionHandler() })
        guard let host = presenter() else { completionHandler(); return }
        host.present(alert, animated: true)
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptConfirmPanelWithMessage message: String,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping @MainActor @Sendable (Bool) -> Void
    ) {
        let alert = UIAlertController(title: AppProfile.name, message: message, preferredStyle: .alert)
        alert.addAction(UIAlertAction(title: "キャンセル", style: .cancel) { _ in completionHandler(false) })
        alert.addAction(UIAlertAction(title: "OK", style: .default) { _ in completionHandler(true) })
        guard let host = presenter() else { completionHandler(false); return }
        host.present(alert, animated: true)
    }

    func webView(
        _ webView: WKWebView,
        runJavaScriptTextInputPanelWithPrompt prompt: String,
        defaultText: String?,
        initiatedByFrame frame: WKFrameInfo,
        completionHandler: @escaping @MainActor @Sendable (String?) -> Void
    ) {
        let alert = UIAlertController(title: AppProfile.name, message: prompt, preferredStyle: .alert)
        alert.addTextField { field in field.text = defaultText }
        alert.addAction(UIAlertAction(title: "キャンセル", style: .cancel) { _ in completionHandler(nil) })
        alert.addAction(UIAlertAction(title: "OK", style: .default) { [weak alert] _ in
            completionHandler(alert?.textFields?.first?.text)
        })
        guard let host = presenter() else { completionHandler(nil); return }
        host.present(alert, animated: true)
    }

    /// 新しく画面を重ねる相手。共有の画面などが出ている間は、いちばん手前の画面に重ねる。
    /// 重ねられないまま答えを返さないと、WebKit がアプリを落とすので、呼ぶ側は nil のときも必ず答えを返す
    private func presenter() -> UIViewController? {
        var top: UIViewController = self
        while let next = top.presentedViewController { top = next }
        return top.isBeingDismissed || top.viewIfLoaded?.window == nil ? nil : top
    }

    /// iPad では、印刷の画面は画面の中の位置を決めて出す
    private func presentPrinter(_ controller: UIPrintInteractionController) {
        if UIDevice.current.userInterfaceIdiom == .pad {
            controller.present(from: CGRect(x: view.bounds.midX, y: view.bounds.midY, width: 1, height: 1), in: view, animated: true)
        } else {
            controller.present(animated: true)
        }
    }

    private func isTrustedPage() -> Bool { NativeRules.sameOrigin(appOrigin, webView?.url) }

    private func respond(requestID: String?, ok: Bool, result: [String: Any]? = nil, code: String? = nil, error: String? = nil) {
        guard let requestID else { return }
        var detail: [String: Any] = ["request_id": requestID, "ok": ok]
        if let result { detail["result"] = result }
        if let code { detail["code"] = code }
        if let error { detail["error"] = error }

        guard let json = try? JSONSerialization.data(withJSONObject: detail),
              let text = String(data: json, encoding: .utf8) else { return }

        let js = "window.dispatchEvent(new CustomEvent('mobiaid:native-response',{detail:\(text)}));"
        webView.evaluateJavaScript(js)
    }

    /// ページが置き換わったとき。読み込みを途中でやめたとき（外部のアプリへ渡したファイルなど）は、前のページがそのまま残るので変えない。
    /// リンクは runtime.ready の合図のあとに渡す（ここでは渡さない）
    func webView(_ webView: WKWebView, didCommit navigation: WKNavigation!) {
        runtimeReady = false
        hideLoadError()
        if serverDown { serverDown = false; showCover(title: "ただいま開けません", text: "モビエイドが混み合っているか、点検中の可能性があります。\n少し待ってから、もう一度開いてください。") }
    }

    func webView(_ webView: WKWebView, decidePolicyFor navigationAction: WKNavigationAction,
                 decisionHandler: @escaping @MainActor @Sendable (WKNavigationActionPolicy) -> Void) {
        guard let url = navigationAction.request.url else {
            decisionHandler(.cancel)
            return
        }

        // 地図などの埋め込み（画面の一部）は止めない。画面全体の移動だけを見張る
        if navigationAction.targetFrame?.isMainFrame == false || NativeRules.sameOrigin(appOrigin, url) || url.absoluteString == "about:blank" {
            decisionHandler(.allow)
            return
        }

        let scheme = url.scheme?.lowercased() ?? ""
        if ["https", "http", "tel", "mailto"].contains(scheme), !NativeRules.isPaymentPage(url) {
            UIApplication.shared.open(url)
        }
        decisionHandler(.cancel)
    }

    /// 画面に表示できないファイル・保存用のファイルは、Android と同じように端末のブラウザに渡す（blob: の書き出しは画面側が受け持つ）
    func webView(_ webView: WKWebView, decidePolicyFor navigationResponse: WKNavigationResponse,
                 decisionHandler: @escaping @MainActor @Sendable (WKNavigationResponsePolicy) -> Void) {
        // 通信はできたのにサーバーが答えられないとき（障害・工事中）。英語のエラー画面で行き止まりにせず、置き換わった後に案内を重ねる
        if navigationResponse.isForMainFrame {
            serverDown = NativeRules.serverDown((navigationResponse.response as? HTTPURLResponse)?.statusCode ?? 200)
            if serverDown { decisionHandler(.allow); return }
        }
        let disposition = (navigationResponse.response as? HTTPURLResponse)?.value(forHTTPHeaderField: "Content-Disposition") ?? ""
        if navigationResponse.canShowMIMEType && !disposition.lowercased().hasPrefix("attachment") {
            decisionHandler(.allow)
            return
        }
        if let url = navigationResponse.response.url, url.scheme?.lowercased() == "https", !NativeRules.isPaymentPage(url) {
            UIApplication.shared.open(url)
        }
        decisionHandler(.cancel)
    }

    /// 「新しいタブで開く」リンク。アプリにタブは無いので、モビエイドの中のページは同じ画面で開く
    func webView(_ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
                 for navigationAction: WKNavigationAction, windowFeatures: WKWindowFeatures) -> WKWebView? {
        if NativeRules.sameOrigin(appOrigin, navigationAction.request.url) { webView.load(navigationAction.request) }
        return nil
    }

    func webView(_ webView: WKWebView, didFailProvisionalNavigation navigation: WKNavigation!, withError error: Error) {
        showLoadError(error)
    }

    func webView(_ webView: WKWebView, didFail navigation: WKNavigation!, withError error: Error) {
        showLoadError(error)
    }

    func webViewWebContentProcessDidTerminate(_ webView: WKWebView) {
        // Preserve the current internal MOBIAID route where possible.
        runtimeReady = false
        if NativeRules.sameOrigin(appOrigin, webView.url) {
            webView.reload()
        } else {
            webView.load(URLRequest(url: appOrigin))
        }
    }

    /// 通信できないときの画面。つながったら自動で開き直す
    private func showLoadError(_ error: Error) {
        let code = (error as NSError).code
        // 画面の切り替えで前の読み込みを止めただけのとき（-999・102）は、失敗ではない
        if code == NSURLErrorCancelled || code == 102 { return }
        showCover(title: "通信できません", text: "電波やWi-Fiを確認してください。\nつながると自動で開きます。")
    }

    private func showCover(title titleText: String, text bodyText: String) {
        guard errorView == nil else { return }
        let title = UILabel()
        title.text = titleText
        title.font = UIFontMetrics(forTextStyle: .title2).scaledFont(for: .boldSystemFont(ofSize: 22))
        let text = UILabel()
        text.text = bodyText
        text.font = .preferredFont(forTextStyle: .body)
        let button = UIButton(type: .system, primaryAction: UIAction(title: "もう一度開く") { [weak self] _ in self?.retryLoad() })
        button.titleLabel?.font = UIFontMetrics(forTextStyle: .headline).scaledFont(for: .boldSystemFont(ofSize: 18))
        button.heightAnchor.constraint(greaterThanOrEqualToConstant: 56).isActive = true
        for label in [title, text] { label.numberOfLines = 0; label.textAlignment = .center; label.adjustsFontForContentSizeCategory = true }
        let stack = UIStackView(arrangedSubviews: [title, text, button])
        stack.axis = .vertical
        stack.spacing = 16
        let box = UIView(frame: view.bounds)
        box.backgroundColor = .white
        box.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        stack.translatesAutoresizingMaskIntoConstraints = false
        box.addSubview(stack)
        view.addSubview(box)
        NSLayoutConstraint.activate([
            stack.centerYAnchor.constraint(equalTo: box.centerYAnchor),
            stack.leadingAnchor.constraint(equalTo: box.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(equalTo: box.trailingAnchor, constant: -24)
        ])
        errorView = box
        sawFirstPath = false
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            // 登録した直後の1回は今の状態の知らせなので使わない
            let online = path.status == .satisfied
            MainActor.assumeIsolated { self?.networkChanged(online: online) }
        }
        monitor.start(queue: .main)
        networkMonitor = monitor
    }

    private func networkChanged(online: Bool) {
        defer { sawFirstPath = true }
        // 電波はあるのに一瞬だけ失敗したとき（回線の切り替わりなど）は、少し待って2回まで自動で開き直す
        if !sawFirstPath, online, quickRetries < 2, let box = errorView {
            DispatchQueue.main.asyncAfter(deadline: .now() + (quickRetries == 0 ? 3 : 10)) { [weak self, weak box] in
                guard let self, let box, self.errorView === box else { return }
                self.quickRetries += 1
                self.retryLoad()
            }
        }
        if sawFirstPath && online && errorView != nil { retryLoad() }
    }

    private func hideLoadError() {
        networkMonitor?.cancel()
        networkMonitor = nil
        errorView?.removeFromSuperview()
        errorView = nil
    }

    private func retryLoad() {
        hideLoadError()
        if NativeRules.sameOrigin(appOrigin, webView.url) { webView.reload() } else { webView.load(URLRequest(url: appOrigin)) }
    }

    func handleIncomingURL(_ url: URL) {
        guard NativeRules.sameOrigin(appOrigin, url) else { return }
        var path = url.path.isEmpty ? "/" : url.path
        if let query = url.query, !query.isEmpty { path += "?" + query }
        if let fragment = url.fragment, !fragment.isEmpty { path += "#" + fragment }
        queueDeepLink(path: path)
    }

    func queueDeepLink(path: String) {
        guard NativeRules.internalPath(path) != nil else { return }
        if webView?.url == nil || !isTrustedPage() || !runtimeReady {
            pendingDeepLink = path   // 最後に届いたものだけを残す
            if webView?.url == nil { webView?.load(URLRequest(url: appOrigin)) }
            return
        }
        deliverDeepLink(path: path)
    }

    func deliverDeepLink(path: String) {
        guard NativeRules.internalPath(path) != nil else { return }
        if let last = lastDelivered, last.path == path, Date().timeIntervalSince(last.at) < 2 { return }
        lastDelivered = (path, Date())
        let detail = ["target": path]
        guard let data = try? JSONSerialization.data(withJSONObject: detail),
              let text = String(data: data, encoding: .utf8) else { return }
        let js = "window.dispatchEvent(new CustomEvent('mobiaid:native-deeplink',{detail:\(text)}));"
        webView.evaluateJavaScript(js)
    }
}

/// WKUserContentController は受け手を強く持ち続けるので、間に弱い参照を挟んで画面が片付けられるようにする
private final class WeakMessageHandler: NSObject, WKScriptMessageHandler {
    weak var target: WKScriptMessageHandler?
    init(_ target: WKScriptMessageHandler) { self.target = target }
    func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
        target?.userContentController(controller, didReceive: message)
    }
}
