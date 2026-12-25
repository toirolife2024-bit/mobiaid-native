import XCTest

/// シミュレーターで実際に操作して確かめる。ページと通知は ios/ci/smoke.mjs が出す（このパソコンの中だけ）
final class AppUITests: XCTestCase {
    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() { continueAfterFailure = false; ask("page/start") }

    /// 確認用のサーバーへ頼む（ページを止める・始める・通知を出す）
    private func ask(_ what: String) {
        let done = expectation(description: what)
        // 起動したばかりのシミュレーターでは、通知を渡すだけで1分以上かかることがある
        URLSession.shared.dataTask(with: URLRequest(url: URL(string: "http://127.0.0.1:8789/" + what)!, timeoutInterval: 240)) { _, response, error in
            XCTAssertNil(error, what); XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 200, what); done.fulfill()
        }.resume()
        wait(for: [done], timeout: 250)
    }

    private func photo(_ name: String) {
        let picture = XCTAttachment(screenshot: XCUIScreen.main.screenshot()); picture.name = name; picture.lifetime = .keepAlways; add(picture)
    }

    private func text(_ words: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", words)).firstMatch
    }

    /// 通知を押すと、開いているときも、閉じているときも、決まった画面へ進む
    func testNoticeOpensItsPage() {
        app.launch()
        XCTAssertTrue(app.buttons["通知を使う"].waitForExistence(timeout: 60)); app.buttons["通知を使う"].tap()
        let alert = springboard.alerts.firstMatch
        XCTAssertTrue(alert.waitForExistence(timeout: 20), "許可の質問が出ない"); photo("1-許可の質問")
        alert.buttons.element(boundBy: 1).tap()
        XCTAssertTrue(text("通知の許可：granted").waitForExistence(timeout: 40), "許可が画面に伝わらない")
        tapNotice("push/open"); XCTAssertTrue(text("行き先：/dispatch.html?case=open").waitForExistence(timeout: 20), "開いているときの行き先"); photo("2-開いているとき")
        app.terminate()
        tapNotice("push/closed"); XCTAssertTrue(app.wait(for: .runningForeground, timeout: 30))
        XCTAssertTrue(text("行き先：/dispatch.html?case=closed").waitForExistence(timeout: 60), "閉じているときの行き先"); photo("4-閉じていたとき")
    }

    private func tapNotice(_ what: String) {
        ask(what)
        // 文面で探す。シミュレーターの通知は文面を置き換える部品を通らないので、送った文面のまま出る（置き換えは NotificationServiceTests で確かめる）
        let words = NSPredicate(format: "label CONTAINS %@ OR label CONTAINS %@", "試験用の詳しい文面", "新しい通知があります")
        let notice = springboard.descendants(matching: .any).matching(words).firstMatch
        for n in 1...15 {
            photo("3-通知 " + what.replacingOccurrences(of: "/", with: "-") + " \(n)")
            if notice.exists { break }
            if n == 8 && app.state != .runningForeground {   // 帯が消えた後は、通知センターを開いて探す
                springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.001)).press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.8)))
            }
            sleep(1)
        }
        XCTAssertTrue(notice.exists, "通知が出ない")
        print("NOTICE_LABEL", what, notice.elementType.rawValue, notice.identifier, notice.label)
        notice.tap()
    }

    /// つながらないときは理由とボタンが出て、つながれば開ける
    func testOfflineAndBack() { offline(size: nil) }
    /// 文字を一番大きくしても、ボタンが画面の中にあって押せる
    func testOfflineWithLargestText() { offline(size: "UICTContentSizeCategoryAccessibilityXXXL") }

    private func offline(size: String?) {
        ask("page/stop")
        if let size { app.launchArguments = ["-UIPreferredContentSizeCategoryName", size] }
        app.launch()
        XCTAssertTrue(app.staticTexts["通信できません"].waitForExistence(timeout: 60), "説明が出ない")
        // アプリは3秒後と10秒後に自動で開き直す。その2回が終わって、画面が動かなくなってから見る
        sleep(30)
        let button = app.buttons["もう一度開く"]
        XCTAssertTrue(button.waitForExistence(timeout: 30), "ボタンが出ない")
        XCTAssertTrue(button.isHittable); XCTAssertGreaterThanOrEqual(button.frame.height, 55.9)
        XCTAssertTrue(app.windows.firstMatch.frame.contains(button.frame), "ボタンがはみ出している"); photo(size == nil ? "5-つながらない" : "6-つながらない（文字が最大）")
        ask("page/start")
        button.tap()
        XCTAssertTrue(app.buttons["通知を使う"].waitForExistence(timeout: 60), "つながっても開かない")
    }
}
