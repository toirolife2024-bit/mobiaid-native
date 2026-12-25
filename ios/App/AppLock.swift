import LocalAuthentication
import UIKit

/// Face ID・Touch ID・端末のパスコードでのアプリのロック。
/// この端末で画面を見せてよいかだけを決める。ログインや権限の判断には使わない（判断はサーバー）。
/// 顔や指紋のデータはアプリにもサーバーにも渡らない。
@MainActor
final class AppLock {
    static let shared = AppLock()

    private let key = "mobiaid_app_lock_enabled"
    private var cover: UIWindow?
    private weak var scene: UIWindowScene?
    private var leftAt: TimeInterval?
    private var locked = false
    private var prompting = false
    /// 確認の画面を自動で出すのは、アプリに戻るたびに1回だけ（やめた直後に、もう一度勝手に出さない）
    private var autoPrompt = true

    private(set) var enabled: Bool {
        get { UserDefaults.standard.bool(forKey: key) }
        set { UserDefaults.standard.set(newValue, forKey: key) }
    }
    /// 端末がスリープしている間も進む時計（systemUptime は止まるので使わない）
    private static func now() -> TimeInterval { TimeInterval(clock_gettime_nsec_np(CLOCK_MONOTONIC_RAW)) / 1_000_000_000 }
    private var available: Bool { LAContext().canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) }
    var state: [String: Any] { ["available": available, "enabled": enabled] }

    /// 起動した直後：ロックが有効なら、画面の中身より先に覆いを出す
    func attach(to scene: UIWindowScene) {
        hideCover()   // 前の画面（片付けられた scene）の覆いを使い回さない
        self.scene = scene
        if enabled { locked = true; showCover() }
    }

    func willResignActive() { if !prompting { showCover() } }

    func didEnterBackground() {
        autoPrompt = true
        if !locked { leftAt = Self.now() }
        showCover()   // 確認の途中で離れたときも、切り替え画面に中身を残さない
    }

    func didBecomeActive() {
        if prompting { return }
        if !locked, leftAt != nil,
           NativeRules.shouldRelock(enabled: enabled, leftAt: leftAt, now: Self.now()) { locked = true }
        leftAt = nil
        if !locked { hideCover(); return }
        showCover()
        if autoPrompt { autoPrompt = false; authenticate() }
    }

    /// ON・OFF のどちらも、本人の確認ができたときだけ変える
    func setEnabled(_ value: Bool, completion: @escaping @MainActor (Bool) -> Void) {
        if value == enabled { completion(true); return }
        evaluate(reason: value ? "ロックを有効にします" : "ロックをやめます") { ok in
            if ok { self.enabled = value }
            completion(ok)
        }
    }

    /// ログアウトしたら解除する（この端末を次に使う人が開けなくならないように）
    func clear() {
        enabled = false
        locked = false
        if UIApplication.shared.applicationState == .active { hideCover() }
    }

    private func authenticate() {
        evaluate(reason: AppProfile.name + "を開きます") { ok in
            if ok { self.locked = false; self.hideCover() }
        }
    }

    private func evaluate(reason: String, completion: @escaping @MainActor (Bool) -> Void) {
        let context = LAContext()
        guard !prompting, context.canEvaluatePolicy(.deviceOwnerAuthentication, error: nil) else { completion(false); return }
        prompting = true
        context.evaluatePolicy(.deviceOwnerAuthentication, localizedReason: reason) { ok, _ in
            DispatchQueue.main.async {
                self.prompting = false
                completion(ok)
                // 確認の間に画面へ戻っていたときは、ここで覆いの出し外しをやり直す
                if UIApplication.shared.applicationState == .active { self.didBecomeActive() }
            }
        }
    }

    private func hideCover() {
        cover?.isHidden = true
        cover = nil
    }

    private func showCover() {
        guard let scene else { return }
        if cover == nil {
            let window = UIWindow(windowScene: scene)
            window.windowLevel = .alert + 1
            window.rootViewController = CoverViewController()
            cover = window
        }
        cover?.isHidden = false
        (cover?.rootViewController as? CoverViewController)?.configure(locked: locked) { [weak self] in self?.authenticate() }
        if locked { scene.windows.filter { $0 !== cover }.forEach { $0.endEditing(true) } }   // 覆いの下の入力欄に文字を入れられないようにする
    }
}

private final class CoverViewController: UIViewController {
    private let stack = UIStackView()
    private var action: (() -> Void)?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .white
        view.accessibilityViewIsModal = true   // 読み上げ機能でも、覆いの下の中身を読めないようにする
        let title = UILabel()
        title.text = AppProfile.name + "はロックされています"
        title.font = UIFontMetrics(forTextStyle: .title2).scaledFont(for: .boldSystemFont(ofSize: 22))
        let text = UILabel()
        text.text = "Face ID・Touch ID、または端末のパスコードで開けます。"
        text.font = .preferredFont(forTextStyle: .body)
        for label in [title, text] { label.numberOfLines = 0; label.textAlignment = .center; label.adjustsFontForContentSizeCategory = true }
        let button = UIButton(type: .system, primaryAction: UIAction(title: "ロックを解除して開く") { [weak self] _ in self?.action?() })
        button.titleLabel?.font = UIFontMetrics(forTextStyle: .headline).scaledFont(for: .boldSystemFont(ofSize: 18))
        button.heightAnchor.constraint(greaterThanOrEqualToConstant: 56).isActive = true
        stack.axis = .vertical
        stack.spacing = 16
        [title, text, button].forEach(stack.addArrangedSubview)
        stack.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(stack)
        NSLayoutConstraint.activate([
            stack.centerYAnchor.constraint(equalTo: view.centerYAnchor),
            stack.leadingAnchor.constraint(equalTo: view.leadingAnchor, constant: 24),
            stack.trailingAnchor.constraint(equalTo: view.trailingAnchor, constant: -24)
        ])
    }

    func configure(locked: Bool, action: @escaping () -> Void) {
        loadViewIfNeeded()
        self.action = action
        stack.isHidden = !locked
    }
}
