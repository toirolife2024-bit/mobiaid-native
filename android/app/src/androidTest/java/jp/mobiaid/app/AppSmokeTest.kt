package jp.mobiaid.app

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewFeature
import java.net.InetAddress
import java.net.ServerSocket
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 対応する Android の版ごとに、起動・目印・つながらないとき・サーバーの障害・戻れたときを確かめる。つなぐ先は端末の中の小さなページだけ（-PmobiaidWebOrigin=http://localhost:8788 のビルドで動かす） */
@RunWith(AndroidJUnit4::class)
class AppSmokeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private var activity: MainActivity? = null
    private var server: ServerSocket? = null
    @Volatile private var status = 200
    @Volatile private var agent = ""
    @Volatile private var gap = 0L
    private val gate = Object()

    @Before fun only() = assumeTrue("手元のページ用のビルドだけ", BuildConfig.WEB_ORIGIN == "http://localhost:8788")
    @After fun close() { activity?.let { a -> instrumentation.runOnMainSync { a.finish() } }; stop() }

    private fun start() {
        val s = ServerSocket(8788, 20, InetAddress.getByName("127.0.0.1")); server = s
        Thread {
            while (!s.isClosed) runCatching {
                val c = s.accept()
                Thread { runCatching { c.use {
                    c.soTimeout = 3000
                    val lines = generateSequence { c.getInputStream().readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    lines.firstOrNull { it.startsWith("User-Agent:", true) }?.let { agent = it }
                    // 画像だけ、次に障害の番号を返す瞬間まで待たせる：前の画面の「読み終わった」が、次の画面の「障害」の直後に届く場面を作る
                    if (lines.first().contains("/slow.png")) synchronized(gate) { gate.wait(20_000) }
                    val body = "<!doctype html><meta charset=utf-8><title>ready</title><h1>確認</h1><img src=/slow.png>".toByteArray()
                    c.getOutputStream().apply {
                        write("HTTP/1.1 $status X\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n".toByteArray())
                        if (status == 503 && !lines.first().contains("/slow.png")) { flush(); Thread.sleep(gap); synchronized(gate) { gate.notifyAll() } }
                        write(body); flush()
                    }
                } } }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun stop() { server?.close(); server = null }

    private fun java.io.InputStream.readLine(): String? {
        val b = StringBuilder()
        while (true) { val c = read(); if (c < 0) return if (b.isEmpty()) null else b.toString(); if (c == 10) return b.toString().trimEnd('\r'); b.append(c.toChar()) }
    }

    private fun views(v: View): Sequence<View> = sequence { yield(v); if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(views(v.getChildAt(i))) }
    private fun <T> main(f: () -> T): T { var r: Result<T>? = null; instrumentation.runOnMainSync { r = runCatching(f) }; return r!!.getOrThrow() }
    private fun find(text: String): TextView? = main { views(activity!!.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == text && it.isShown } }
    private fun title(): String? = main { views(activity!!.window.decorView).filterIsInstance<WebView>().firstOrNull()?.title }
    private fun until(label: String, check: () -> Boolean) {
        val end = android.os.SystemClock.elapsedRealtime() + 60_000   // 端末の起動直後は数十秒かかることがある
        while (android.os.SystemClock.elapsedRealtime() < end) { if (check()) return; Thread.sleep(200) }
        fail("時間内に起きない：$label")
    }

    private fun open() {
        val intent = android.content.Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
    }

    @Test fun opensAndRecoversOnThisVersion() {
        open()
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            // 画面の部品が古い端末：更新の案内を出し、中身は読み込まない
            android.util.Log.i("MobiaidSmoke", "old WebView: update notice")
            assertNull(title()); assertFalse(activity!!.isFinishing); return
        }
        until("つながらないときの案内") { find("通信できません") != null }
        start()
        find("もう一度開く")?.let { b -> instrumentation.runOnMainSync { b.performClick() } }
        until("つながったら開く") { title() == "ready" && find("通信できません") == null }
        assertTrue(agent, agent.contains(AppProfile.USER_AGENT_MARK))

        for (n in 0 until 24) {   // 届く順番が変わるすき間は数ミリ秒。間を少しずつ変えてくり返す
            gap = n % 8 * 3L; status = 503
            instrumentation.runOnMainSync { views(activity!!.window.decorView).filterIsInstance<WebView>().first().reload() }
            until("サーバーの障害の案内（$n 回目）") { find("ただいま開けません") != null }
            Thread.sleep(700)
            assertNotNull("障害の案内が消えた（$n 回目）", find("ただいま開けません"))
            status = 200
            until("障害が終わったら開く（$n 回目）") { find("もう一度開く")?.let { b -> instrumentation.runOnMainSync { b.performClick() } }; title() == "ready" && find("ただいま開けません") == null }
        }
        android.util.Log.i("MobiaidSmoke", "ok")
    }
}
