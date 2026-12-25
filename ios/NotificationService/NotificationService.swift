import UserNotifications

/// 配信処理がブラウザ版と同じ部品で作った文（display_version の印付き）だけを出し、それ以外は決まった文に置き換える。
/// iPhone はロック画面だけ別の文にできないので、配信処理は、ロック画面に出してよい文（公開してよい事業所名・日時・場所まで。氏名・個人宅・番地は無し）だけを送る。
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
        let marked = original.flatMap { Self.marked($0) }
        safe.title = marked?.title ?? AppProfile.name
        safe.body = marked?.body ?? "モビエイドを開いて内容を確認してください。"
        safe.sound = .default
        safe.badge = original?.badge
        safe.threadIdentifier = original?.threadIdentifier ?? ""
        if let path = original?.userInfo["target_path"] as? String { safe.userInfo = ["target_path": path] }
        handler(safe)
    }

    private static func marked(_ sent: UNNotificationContent) -> (title: String, body: String)? {
        func ok(_ value: String, _ max: Int, lines: Bool) -> Bool {
            !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && value.utf16.count <= max && value.unicodeScalars.allSatisfy {
                if lines && $0 == "\n" { return true }
                return !($0.value < 0x20 || (0x7F...0x9F).contains($0.value) || (0x2028...0x202E).contains($0.value) || (0x2066...0x2069).contains($0.value))
            }
        }
        guard sent.userInfo["display_version"] as? String == "1202", ok(sent.title, 160, lines: false), ok(sent.body, 300, lines: true) else { return nil }
        return (sent.title, sent.body)
    }
}
