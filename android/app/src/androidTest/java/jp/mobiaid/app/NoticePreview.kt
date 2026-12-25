package jp.mobiaid.app

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** 目で見る用：渡した中身（Base64 の JSON の配列）を通知に出し、写真を撮る間だけ待つ。引数が無いときは何もしない
 *  adb shell am instrument -w -e class jp.mobiaid.app.NoticePreview -e data <Base64> -e seconds 30 jp.mobiaid.app.debug.test/androidx.test.runner.AndroidJUnitRunner */
class NoticePreview {
    @Test fun show() {
        val args = InstrumentationRegistry.getArguments(); val raw = args.getString("data"); assumeTrue(raw != null)
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        InstrumentationRegistry.getInstrumentation().uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        context.getSharedPreferences("mobiaid_native", Context.MODE_PRIVATE).edit().putBoolean("native_push_enabled", true).remove("shown_notices").commit()
        val list = org.json.JSONArray(String(android.util.Base64.decode(raw, android.util.Base64.DEFAULT)))
        for (i in 0 until list.length()) { val o = list.getJSONObject(i); assertTrue(NotificationPresenter.show(context, o.keys().asSequence().associateWith { o.getString(it) })) }
        Thread.sleep((args.getString("seconds")?.toLong() ?: 20) * 1000)
    }
}
