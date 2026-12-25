import XCTest

/// シミュレーターで実際に操作して確かめる。ページと通知は ios/ci/smoke.mjs が出す（このパソコンの中だけ）
final class AppUITests: XCTestCase {
    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    override func setUp() { continueAfterFailure = false; ask("page/start") }

    /// 通知センターを開いたまま終わると、次のテストのボタンを覆うので、必ず閉じる
    override func tearDown() { app.terminate(); XCUIDevice.shared.press(.home); sleep(1); XCUIDevice.shared.press(.home) }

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
        // 同じ端末で繰り返すと2回目からは聞かれない。1回目に聞かれたことは ios/ci/smoke.sh が記録（PERMISSION_ASKED）で確かめる
        if alert.waitForExistence(timeout: 20) { photo("1-許可の質問"); print("PERMISSION_ASKED"); alert.buttons.element(boundBy: 1).tap() }
        XCTAssertTrue(text("通知の許可：granted").waitForExistence(timeout: 40), "許可が画面に伝わらない")
        tapNotice("open", "開いているとき")
        XCUIDevice.shared.press(.home); XCTAssertTrue(app.wait(for: .runningBackground, timeout: 20) || app.state == .runningBackgroundSuspended)
        tapNotice("back", "ほかの画面にいるとき")
        app.terminate()
        tapNotice("closed", "閉じているとき")
    }

    /// 開いているときに届いた通知は通知センターに残り、通知を止めた（ログアウトした）後に届いた通知は出ない
    func testNoticeStaysUntilStopped() {
        continueAfterFailure = true
        app.launch()
        XCTAssertTrue(app.buttons["通知を使う"].waitForExistence(timeout: 60)); app.buttons["通知を使う"].tap()
        let alert = springboard.alerts.firstMatch
        if alert.waitForExistence(timeout: 10) { alert.buttons.element(boundBy: 1).tap() }
        XCTAssertTrue(text("通知の許可：granted").waitForExistence(timeout: 40), "許可が画面に伝わらない")

        ask("push/stay"); XCTAssertTrue(notice("stay").waitForExistence(timeout: 15), "開いているときに帯が出ない")
        sleep(12); XCTAssertFalse(notice("stay").exists && notice("stay").isHittable, "帯が消えない")
        openCenter(); photo("7-通知センター（開いているときに届いた）")
        XCTAssertTrue(notice("stay").waitForExistence(timeout: 10), "通知センターに残っていない")

        app.activate(); XCTAssertTrue(app.wait(for: .runningForeground, timeout: 20)); sleep(2)
        app.buttons["通知を止める"].tap(); XCTAssertTrue(text("通知を止めた：true").waitForExistence(timeout: 20), "止められない")
        ask("push/stopped"); XCTAssertFalse(notice("stopped").waitForExistence(timeout: 10), "止めた後の通知が出た"); photo("8-止めた後")
        openCenter(); photo("9-通知センター（止めた後）")
        XCTAssertFalse(notice("stopped").exists, "止めた後の通知が残っている"); XCTAssertFalse(notice("stay").exists, "前の通知が残っている")
    }

    private func notice(_ kind: String) -> XCUIElement {
        springboard.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "試験用の詳しい文面 " + kind)).firstMatch
    }

    private func openCenter() {
        XCUIDevice.shared.press(.home); sleep(2)
        springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.001)).press(forDuration: 0.1, thenDragTo: springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.3, dy: 0.8))); sleep(2)
    }

    /// 「通知が出た」と「押した操作がアプリへ届いた」を分けて確かめる。
    /// 帯は約5秒で消えるので、混んだ Mac では押す前に消えることがある。そのときは通知が通知センターに残っている（＝まだ押されていない）ので、そこから押す。
    /// 残っていないのに画面が進まないときは、押したのにアプリが進まない不具合なので、失敗にする。
    private func tapNotice(_ kind: String, _ when: String) {
        let place = text("行き先：/dispatch.html?case=" + kind)
        ask("push/" + kind)
        // シミュレーターの通知は文面を置き換える部品を通らないので、送った文面のまま出る（置き換えは NotificationServiceTests で確かめる）
        var way = "帯"
        if notice(kind).waitForExistence(timeout: 15) { print("NOTICE_SHOWN", kind, "帯"); notice(kind).tap() } else { way = "" }
        if way.isEmpty || !place.waitForExistence(timeout: 20) {
            photo("3-帯では進まない " + kind)
            openCenter()
            XCTAssertTrue(notice(kind).waitForExistence(timeout: 10), way.isEmpty ? when + "：通知が出ない" : when + "：押したのに、アプリが進まない")
            print("NOTICE_SHOWN", kind, "通知センター"); way = "通知センター"
            notice(kind).tap()
            XCTAssertTrue(app.wait(for: .runningForeground, timeout: 60), when + "：押してもアプリが開かない")
            XCTAssertTrue(place.waitForExistence(timeout: 60), when + "：行き先")
        }
        print("TAP_REACHED_APP", kind, way); photo("2-" + when)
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
