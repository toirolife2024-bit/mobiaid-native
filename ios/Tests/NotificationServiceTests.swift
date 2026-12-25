import UserNotifications
import XCTest

/// サーバーが誤って詳しい文面を送っても、端末で決まった文面に置き換わる（シミュレーターの通知はこの部品を通らないので、直接確かめる）
final class NotificationServiceTests: XCTestCase {
    private func replaced(_ fill: (UNMutableNotificationContent) -> Void) -> UNNotificationContent {
        let sent = UNMutableNotificationContent(); fill(sent)
        var shown: UNNotificationContent?
        NotificationService().didReceive(UNNotificationRequest(identifier: "x", content: sent, trigger: nil)) { shown = $0 }
        return shown!
    }

    func testDetailsNeverReachTheLockScreen() {
        let shown = replaced {
            $0.title = "見本 太郎 様"; $0.subtitle = "見本病院"; $0.body = "見本市1-2-3 へお迎え"; $0.badge = 3
            $0.categoryIdentifier = "見本"; $0.userInfo = ["target_path": "/dispatch.html?case=1", "name": "見本 太郎", "aps": ["alert": "見本市1-2-3"]]
        }
        XCTAssertEqual(shown.title, "モビエイド"); XCTAssertEqual(shown.body, "モビエイドを開いて内容を確認してください。"); XCTAssertEqual(shown.subtitle, "")
        XCTAssertEqual(shown.categoryIdentifier, ""); XCTAssertTrue(shown.attachments.isEmpty); XCTAssertEqual(shown.badge, 3)
        XCTAssertEqual(shown.userInfo as? [String: String], ["target_path": "/dispatch.html?case=1"])
    }

    /// ブラウザ版と同じ部品で作った文は、そのまま出る。印が無い・形がおかしい文は出ない
    func testMarkedTextIsShown() {
        let info: [String: Any] = ["display_version": "1202", "target_path": "/dispatch.html?case=1"]
        let shown = replaced { $0.title = "代行配車に応募がありました。"; $0.body = "モビエイドを開いて詳細を確認してください。"; $0.userInfo = info }
        XCTAssertEqual(shown.title, "代行配車に応募がありました。"); XCTAssertEqual(shown.body, "モビエイドを開いて詳細を確認してください。")
        for (title, body) in [("", "見本"), ("見\n本", "見本"), ("見本", "a\u{202E}b"), ("見本", String(repeating: "あ", count: 301))] {
            let bad = replaced { $0.title = title; $0.body = body; $0.userInfo = info }
            XCTAssertEqual(bad.title, "モビエイド"); XCTAssertEqual(bad.body, "モビエイドを開いて内容を確認してください。")
        }
    }

    func testNoPathStillShowsTheFixedWords() {
        let shown = replaced { $0.body = "見本" }
        XCTAssertEqual(shown.body, "モビエイドを開いて内容を確認してください。"); XCTAssertTrue(shown.userInfo.isEmpty)
    }
}
