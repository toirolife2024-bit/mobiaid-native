package jp.mobiaid.app

import org.junit.Assert.*
import org.junit.Test

class NativeRulesTest {
    @Test fun onlyServerFailuresShowTheRetryScreen() {
        for (s in listOf(500, 502, 503, 521, 530)) assertTrue(NativeRules.serverDown(s))
        for (s in listOf(200, 304, 401, 403, 404, 410)) assertFalse(NativeRules.serverDown(s))
    }

    private val app = "https://app.mobiaid-app.com"

    @Test fun onlyInternalPathsAreOpened() {
        assertEquals("/core.html?a=1#x", NativeRules.internalPath(" /core.html?a=1#x "))
        for (bad in listOf(null, "", "core.html", "//evil.example", "/\\evil.example", "https://evil.example", "javascript:alert(1)", "/a\nb", "/" + "a".repeat(2000)))
            assertNull("$bad", NativeRules.internalPath(bad))
    }

    @Test fun noticesOpenOnlyKnownShapes() {
        for (ok in listOf("/", "/core.html", "/core.html?core_notice=12345", "/core.html?business_case=1024&core_notice=5", "/core.html?business_view=billing", "/dispatch.html?listing=aaaaaaaa-0000-4000-8000-000000000001&core_notice=5", "/staffing.html?view=nominations", "/staffing.html?staffing_company=82&listing=aaaaaaaa-0000-4000-8000-000000000001&user_notice=7", "/onboarding-support-history.html"))
            assertEquals(ok, NativeRules.noticePath(ok))
        for (bad in listOf(null, "", "core.html", "https://evil.example/core.html", "//evil.example/core.html", "/\\evil.example", "javascript:alert(1)", "/core.html#access_token=abc", "/core.html?access_token=abc", "/core.html?Token=abc", "/core.html?a=1&code=abc", "/core.html/../login.html", "/CORE.html", "/core.html?x=%0d%0a", "/core.html\n", " /core.html", "/core.html?x=日本語", "/api/company-web-info?url=x", "/core.html?x=<script>", "/core.html?x=" + "a".repeat(2000)))
            assertEquals("$bad", "/core.html", NativeRules.noticePath(bad))
    }

    @Test fun bridgeIsOnlyForTheExactOrigin() {
        assertTrue(NativeRules.sameOrigin(app, "$app/core.html"))
        assertTrue(NativeRules.sameOrigin(app, "https://app.mobiaid-app.com:443"))
        for (bad in listOf(null, "", "http://app.mobiaid-app.com/", "https://app.mobiaid-app.com.evil.example/", "https://evil.example/app.mobiaid-app.com",
            "https://app.mobiaid-app.com@evil.example/", "https://evil@app.mobiaid-app.com/", "https://app.mobiaid-app.com:8443/", "data:text/html,x", "about:blank"))
            assertFalse("$bad", NativeRules.sameOrigin(app, bad))
    }

    @Test fun fileNamesCannotLeaveTheShareFolder() {

        assertFalse(NativeRules.safeFileName("../../x.csv").contains("/"))
        assertEquals("案件一覧_2026-12.csv", NativeRules.safeFileName("案件一覧_2026-12.csv"))
        assertEquals("MOBIAID-file", NativeRules.safeFileName(" .. "))
    }

    @Test fun lockComesBackAfterOneMinuteAway() {
        assertFalse(AppLock.shouldRelock(false, 0, 999_999))
        assertTrue(AppLock.shouldRelock(true, null, 5))
        assertFalse(AppLock.shouldRelock(true, 1_000, 60_999))
        assertTrue(AppLock.shouldRelock(true, 1_000, 61_000))
        assertTrue("clock went back", AppLock.shouldRelock(true, 5_000, 1_000))
    }

    @Test fun paymentPagesAreNeverOpened() {
        for (url in listOf("https://checkout.stripe.com/c/pay/x", "https://billing.stripe.com/p/x", "https://buy.stripe.com/x", "https://link.com/", "https://CHECKOUT.STRIPE.COM./x", "https://pay.stripe.com/invoice/a/b", "http://files.stripe.com/x", "https://pay.stripe.com:8443/invoice/a/pdf"))
            assertTrue(url, NativeRules.isPaymentPage(url))
        for (url in listOf("https://pay.stripe.com/invoice/acct_1/live_x/pdf?s=ap", "https://files.stripe.com/links/x", "https://notstripe.com/", "https://example.com/?q=stripe.com", "tel:110", "mailto:a@example.test"))
            assertFalse(url, NativeRules.isPaymentPage(url))
    }

    @Test fun sameNoticeIsShownOnlyOnce() {
        val first = NativeRules.rememberNotice(null, "mobiaid-10")
        assertEquals("mobiaid-10", first)
        assertEquals(null, NativeRules.rememberNotice(first, "mobiaid-10"))
        assertEquals("mobiaid-1,mobiaid-10", NativeRules.rememberNotice(first, "mobiaid-1"))   // 番号の一部が同じでも別の通知
        assertEquals(first, NativeRules.rememberNotice(first, "/dispatch.html"))
        var many: String? = null
        for (i in 1..150) many = NativeRules.rememberNotice(many, "mobiaid-$i")
        assertEquals(100, many!!.split(',').size)
    }

    @Test fun lockScreenTextIsFixed() {
        assertEquals("モビエイド", NotificationPresenter.TITLE)
        assertEquals("モビエイドを開いて内容を確認してください。", NotificationPresenter.BODY)
    }

    @Test fun onlyMarkedTextIsShown() {
        val body = "12月26日 10:30\n架空病院 → 架空駅"
        assertEquals("題名" to body, NativeRules.noticeText("1202", "題名", body))
        for ((v, t, b) in listOf(Triple(null, "題名", body), Triple("1201", "題名", body), Triple("1202", null, body), Triple("1202", " ", body),
            Triple("1202", "題\n名", body), Triple("1202", "題名", "a\u202Eb"), Triple("1202", "題名", "あ".repeat(301)), Triple("1202", "あ".repeat(161), body))) assertNull(NativeRules.noticeText(v, t, b))
    }
}
