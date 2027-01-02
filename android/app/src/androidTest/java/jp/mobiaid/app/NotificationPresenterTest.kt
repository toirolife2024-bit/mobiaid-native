package jp.mobiaid.app

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 端末（エミュレーター・実機）の上で、通知の見え方を確かめる。FCM からの本当の配信は含まない */
@RunWith(AndroidJUnit4::class)
class NotificationPresenterTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences("mobiaid_native", Context.MODE_PRIVATE)
    private val leak = mapOf("title" to "山田太郎様", "body" to "横浜市中区1-2-3 透析", "patient" to "山田太郎", "target_path" to "/dispatch.html?listing=5", "tag" to "n-1", "badge" to "4")

    @Before fun on() {
        if (android.os.Build.VERSION.SDK_INT >= 33) InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        prefs.edit().putBoolean("native_push_enabled", true).commit()
    }

    @After fun off() { manager.cancelAll(); prefs.edit().remove("native_push_enabled").commit() }

    private fun notices() = manager.activeNotifications.filter { it.tag != NotificationPresenter.SUMMARY }

    private fun active(count: Int): List<Notification> {
        for (i in 0 until 300) {   // 端末の起動直後は、OS が混み合って通知の表示・消去に数秒かかる
            if (notices().size == count) break; Thread.sleep(50) }
        assertEquals(count, notices().size)
        return notices().map { it.notification }
    }

    @Test fun unmarkedTextIsReplacedByTheFixedWords() {
        assertTrue(NotificationPresenter.show(context, leak))
        val n = active(1).single()
        assertEquals("モビエイド", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("モビエイドを開いて内容を確認してください。", n.extras.getString(Notification.EXTRA_TEXT))
        assertFalse(n.extras.toString().contains("山田") || n.extras.toString().contains("横浜"))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals(4, n.number)
        val channel = manager.getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNotNull("sound", channel.sound)
    }

    @Test fun markedTextIsShownButNotWhileLocked() {
        val body = "12月26日 10:30\n架空病院 → 架空駅"
        assertTrue(NotificationPresenter.show(context, mapOf("display_version" to "1202", "title" to "架空ケアタクシーから代行配車の募集が来ています。", "body" to body, "tag" to "n-9")))
        val n = active(1).single()
        assertEquals("架空ケアタクシーから代行配車の募集が来ています。", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(body, n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()); assertEquals(body, n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals("モビエイド", n.publicVersion.extras.getString(Notification.EXTRA_TITLE)); assertEquals("モビエイドを開いて内容を確認してください。", n.publicVersion.extras.getString(Notification.EXTRA_TEXT))
        assertFalse(n.publicVersion.extras.toString().contains("架空"))
    }

    @Test fun sameTagIsShownOnce() {
        repeat(3) { NotificationPresenter.show(context, leak) }
        active(1)
        NotificationPresenter.show(context, leak + ("tag" to "n-2"))
        active(2)
    }

    /** 束を押すとホームを開き、1件ずつの通知は消えない。束は音を鳴らさず、中身が無くなれば片づく */
    @Test fun aBundleOpensHomeAndKeepsTheNotices() {
        fun summary(there: Boolean): Notification? {
            for (i in 0 until 300) { if (manager.activeNotifications.any { it.tag == NotificationPresenter.SUMMARY } == there) break; Thread.sleep(50) }
            return manager.activeNotifications.firstOrNull { it.tag == NotificationPresenter.SUMMARY }?.notification
        }
        NotificationPresenter.show(context, leak + ("tag" to "b-1")); active(1)
        assertNull("1件だけなら束を作らない", manager.activeNotifications.firstOrNull { it.tag == NotificationPresenter.SUMMARY })
        NotificationPresenter.show(context, leak + ("tag" to "b-2")); active(2)
        val s = summary(true)!!
        assertEquals("モビエイド", s.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(Notification.GROUP_ALERT_CHILDREN, s.groupAlertBehavior)
        assertEquals("押しても束を消さない", 0, s.flags and Notification.FLAG_AUTO_CANCEL)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        instrumentation.uiAutomation.executeShellCommand("cmd statusbar collapse").close()
        s.contentIntent.send(context, 0, null, null, null, null, android.app.ActivityOptions.makeBasic().apply {
            if (android.os.Build.VERSION.SDK_INT >= 34) setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }.toBundle())
        val activity = instrumentation.waitForMonitorWithTimeout(monitor, 30_000)
        assertNotNull(activity); assertEquals("/core.html", activity.intent.data?.path)
        active(2)
        for (n in notices()) manager.cancel(n.tag, n.id)
        active(0); NotificationPresenter.tidy(context); assertNull(summary(false))
        activity.finish()
    }

    @Test fun tappingOpensTheCaseInsideTheApp() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        for ((target, expected) in listOf("/dispatch.html?listing=5" to "/dispatch.html?listing=5", "https://evil.example/x" to "/core.html", "//evil.example" to "/core.html")) {
            manager.cancelAll()
            active(0)
            NotificationPresenter.show(context, leak + ("target_path" to target))
            val intent = active(1).single().contentIntent
            val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
            val options = android.app.ActivityOptions.makeBasic()
            if (android.os.Build.VERSION.SDK_INT >= 34) options.setPendingIntentBackgroundActivityStartMode(android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            // 終わるまで待つ：遅い端末では、次の通知を押した後にホームへ戻ってしまう
            android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent 3")).use { it.readBytes() }
            Thread.sleep(500)
            intent.send(context, 0, null, null, null, null, options.toBundle())
            // 起動直後の遅さで落とさず、最後に正しい画面が開くかを見る。かかった時間は記録に残す
            val started = android.os.SystemClock.elapsedRealtime()
            val opened = monitor.waitForActivityWithTimeout(40_000)
            android.util.Log.i("MobiaidTap", "opened=" + (opened != null) + " ms=" + (android.os.SystemClock.elapsedRealtime() - started) + " " + target)
            instrumentation.removeMonitor(monitor)
            assertNotNull("did not open: " + target, opened)
            assertEquals(BuildConfig.WEB_ORIGIN + expected, opened.intent.dataString)
            instrumentation.runOnMainSync { opened.finish() }
        }
    }

    @Test fun nothingIsShownAfterLogout() {
        prefs.edit().putBoolean("native_push_enabled", false).commit()
        assertFalse(NotificationPresenter.show(context, leak))
        Thread.sleep(300)
        active(0)
    }
}
