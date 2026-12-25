import Foundation
import UserNotifications

/// 通知を押したときの行き先を、画面の準備ができてから渡す
final class MobiaidNotificationRouter: NSObject, UNUserNotificationCenterDelegate {
    static let shared = MobiaidNotificationRouter()

    private var pendingPath: String?
    var openPath: ((String) -> Void)? {
        didSet {
            guard let openPath, let pendingPath else { return }
            self.pendingPath = nil
            openPath(pendingPath)
        }
    }

    func configure() {
        UNUserNotificationCenter.current().delegate = self
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping @Sendable (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .sound, .badge])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping @Sendable () -> Void
    ) {
        let info = response.notification.request.content.userInfo
        let path = NativeRules.noticePath(info["target_path"] as? String)
        DispatchQueue.main.async {
            if let openPath = self.openPath { openPath(path) } else { self.pendingPath = path }
            completionHandler()
        }
    }
}
