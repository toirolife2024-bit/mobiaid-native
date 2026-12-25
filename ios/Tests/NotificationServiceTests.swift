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
        XCTAssertEqual(shown.title, "モビエイド"); XCTAssertEqual(shown.body, "新しい通知があります。"); XCTAssertEqual(shown.subtitle, "")
        XCTAssertEqual(shown.categoryIdentifier, ""); XCTAssertTrue(shown.attachments.isEmpty); XCTAssertEqual(shown.badge, 3)
        XCTAssertEqual(shown.userInfo as? [String: String], ["target_path": "/dispatch.html?case=1"])
    }

    func testNoPathStillShowsTheFixedWords() {
        let shown = replaced { $0.body = "見本" }
        XCTAssertEqual(shown.body, "新しい通知があります。"); XCTAssertTrue(shown.userInfo.isEmpty)
    }
}
