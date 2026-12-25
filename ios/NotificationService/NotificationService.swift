import UserNotifications

/// サーバーが誤って詳しい文面を送っても、ロック画面には決まった文面だけを出す。
/// 氏名・住所・医療の情報は、アプリを開いてログインと権限を確かめてから画面で表示する。
final class NotificationService: UNNotificationServiceExtension {
    private var handler: ((UNNotificationContent) -> Void)?
    private var original: UNNotificationContent?

    override func didReceive(_ request: UNNotificationRequest, withContentHandler contentHandler: @escaping (UNNotificationContent) -> Void) {
        handler = contentHandler
        original = request.content
        finish()
    }

    override func serviceExtensionTimeWillExpire() { finish() }

    private func finish() {
        guard let handler else { return }
        self.handler = nil
        let safe = UNMutableNotificationContent()
        safe.title = AppProfile.name
        safe.body = "新しい通知があります。"
        safe.sound = .default
        safe.badge = original?.badge
        safe.threadIdentifier = original?.threadIdentifier ?? ""
        if let path = original?.userInfo["target_path"] as? String { safe.userInfo = ["target_path": path] }
        handler(safe)
    }
}
