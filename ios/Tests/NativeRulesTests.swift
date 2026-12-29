import XCTest
@testable import MOBIAID

final class NativeRulesTests: XCTestCase {
    func testOnlyServerFailuresShowTheRetryScreen() {
        for s in [500, 502, 503, 521, 530] { XCTAssertTrue(NativeRules.serverDown(s)) }
        for s in [200, 304, 401, 403, 404, 410] { XCTAssertFalse(NativeRules.serverDown(s)) }
    }

    private let app = URL(string: "https://app.mobiaid-app.com")!

    func testOnlyInternalPathsAreOpened() {
        XCTAssertEqual(NativeRules.internalPath(" /core.html?a=1#x "), "/core.html?a=1#x")
        for bad in [nil, "", "core.html", "//evil.example", "/\\evil.example", "https://evil.example", "javascript:alert(1)", "/a\nb"] as [String?] {
            XCTAssertNil(NativeRules.internalPath(bad))
        }
    }

    func testNoticesOpenOnlyKnownShapes() {
        for ok in ["/", "/core.html", "/core.html?core_notice=12345", "/core.html?business_case=1024&core_notice=5", "/core.html?business_view=billing", "/dispatch.html?listing=aaaaaaaa-0000-4000-8000-000000000001&core_notice=5", "/staffing.html?view=nominations", "/staffing.html?staffing_company=82&listing=aaaaaaaa-0000-4000-8000-000000000001&user_notice=7", "/onboarding-support-history.html"] {
            XCTAssertEqual(NativeRules.noticePath(ok), ok)
        }
        XCTAssertEqual(NativeRules.noticePath(nil), "/core.html")
        for bad in ["", "core.html", "https://evil.example/core.html", "//evil.example/core.html", "/\\evil.example", "javascript:alert(1)", "/core.html#access_token=abc", "/core.html?access_token=abc", "/core.html?Token=abc", "/core.html?a=1&code=abc", "/core.html/../login.html", "/CORE.html", "/core.html?x=%0d%0a", "/core.html\n", " /core.html", "/core.html?x=日本語", "/api/company-web-info?url=x", "/core.html?x=<script>", "/core.html?x=" + String(repeating: "a", count: 2000)] {
            XCTAssertEqual(NativeRules.noticePath(bad), "/core.html", bad)
        }
    }

    func testBridgeIsOnlyForTheExactOrigin() {
        XCTAssertTrue(NativeRules.sameOrigin(app, URL(string: "https://app.mobiaid-app.com:443/core.html")))
        for bad in ["http://app.mobiaid-app.com/", "https://app.mobiaid-app.com.evil.example/", "https://evil@app.mobiaid-app.com/", "https://app.mobiaid-app.com:8443/", "about:blank"] {
            XCTAssertFalse(NativeRules.sameOrigin(app, URL(string: bad)), bad)
        }
    }

    func testFileNames() {
        XCTAssertFalse(NativeRules.safeFileName("../../x.csv").contains("/"))
        XCTAssertEqual(NativeRules.safeFileName("案件一覧_2026-12.csv"), "案件一覧_2026-12.csv")
        XCTAssertEqual(NativeRules.safeFileName(" .. "), "MOBIAID-file")
    }

    func testPaymentPagesAreNeverOpened() {
        for raw in ["https://checkout.stripe.com/c/pay/x", "https://billing.stripe.com/p/x", "https://link.com/", "https://pay.stripe.com/invoice/a/b", "http://files.stripe.com/x"] {
            XCTAssertTrue(NativeRules.isPaymentPage(URL(string: raw)!), raw)
        }
        for raw in ["https://pay.stripe.com/invoice/acct_1/live_x/pdf?s=ap", "https://files.stripe.com/links/x", "https://notstripe.com/", "tel:110"] {
            XCTAssertFalse(NativeRules.isPaymentPage(URL(string: raw)!), raw)
        }
    }

    func testRelock() {
        XCTAssertFalse(NativeRules.shouldRelock(enabled: false, leftAt: 0, now: 999))
        XCTAssertTrue(NativeRules.shouldRelock(enabled: true, leftAt: nil, now: 5))
        XCTAssertFalse(NativeRules.shouldRelock(enabled: true, leftAt: 10, now: 69))
        XCTAssertTrue(NativeRules.shouldRelock(enabled: true, leftAt: 10, now: 70))
    }
}
