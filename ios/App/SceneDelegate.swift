import UIKit

/// 画面の表示・ロック・リンクと通知の行き先をつなぐ
final class SceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?
    private var controller: MobiaidWebViewController?

    func scene(
        _ scene: UIScene,
        willConnectTo session: UISceneSession,
        options connectionOptions: UIScene.ConnectionOptions
    ) {
        guard let windowScene = scene as? UIWindowScene else { return }

        let root = MobiaidWebViewController()
        controller = root
        let window = UIWindow(windowScene: windowScene)
        window.rootViewController = root
        self.window = window
        window.makeKeyAndVisible()
        AppLock.shared.attach(to: windowScene)

        MobiaidNotificationRouter.shared.openPath = { [weak root] path in
            root?.queueDeepLink(path: path)
        }

        if let activity = connectionOptions.userActivities.first,
           let url = activity.webpageURL {
            root.handleIncomingURL(url)
        }
    }

    func scene(_ scene: UIScene, continue userActivity: NSUserActivity) {
        guard let url = userActivity.webpageURL else { return }
        controller?.handleIncomingURL(url)
    }

    // アプリの切り替え画面に、案件や利用者の情報が写らないようにする
    func sceneWillResignActive(_ scene: UIScene) { AppLock.shared.willResignActive() }
    func sceneDidEnterBackground(_ scene: UIScene) { AppLock.shared.didEnterBackground() }
    func sceneDidBecomeActive(_ scene: UIScene) { AppLock.shared.didBecomeActive() }
    // 未読の数は、画面が数え直して合わせる（開いただけでは消さない）
}
