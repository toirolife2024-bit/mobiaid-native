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
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        manager.cancelAll()
        prefs.edit().putBoolean("native_push_enabled", true).commit()
    }

    @After fun off() { manager.cancelAll(); prefs.edit().remove("native_push_enabled").commit() }

    private fun active(count: Int): List<Notification> {
        for (i in 0 until 40) { if (manager.activeNotifications.size == count) break; Thread.sleep(50) }
        assertEquals(count, manager.activeNotifications.size)
        return manager.activeNotifications.map { it.notification }
    }

    @Test fun textIsFixedEvenIfTheServerSendsPersonalData() {
        assertTrue(NotificationPresenter.show(context, leak))
        val n = active(1).single()
        assertEquals("モビエイド", n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals("新しい通知があります。", n.extras.getString(Notification.EXTRA_TEXT))
        assertFalse(n.extras.toString().contains("山田") || n.extras.toString().contains("横浜"))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertEquals(4, n.number)
        val channel = manager.getNotificationChannel(n.channelId)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertNotNull("sound", channel.sound)
    }

    @Test fun sameTagIsShownOnce() {
        repeat(3) { NotificationPresenter.show(context, leak) }
        active(1)
        NotificationPresenter.show(context, leak + ("tag" to "n-2"))
        active(2)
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
            instrumentation.uiAutomation.executeShellCommand("input keyevent 3").close()
            Thread.sleep(500)
            intent.send(context, 0, null, null, null, null, options.toBundle())
            val opened = monitor.waitForActivityWithTimeout(10_000)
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
