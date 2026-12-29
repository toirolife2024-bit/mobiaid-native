package jp.mobiaid.app

import android.content.Context
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/**
 * 指紋・顔でのアプリのロック。
 * ・この端末で画面を見せてよいかだけを決める。ログインや権限の判断には使わない（判断はサーバー）
 * ・指紋や顔のデータはアプリにもサーバーにも渡らない。端末が「本人です」と答えるだけ
 * ・指紋が使えないときは、端末の画面ロック（PIN など）で開ける
 */
class AppLock(private val activity: FragmentActivity, private val root: FrameLayout, private val content: () -> View?) {
    companion object {
        const val PREF_KEY = "app_lock_enabled"
        const val RELOCK_AFTER_MS = 60_000L
        private const val ALLOWED = BiometricManager.Authenticators.BIOMETRIC_WEAK or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL

        /** アプリを離れてから戻るまでの時間で、もう一度確かめるかを決める（端末の時計の変更に左右されない経過時間を使う） */
        fun shouldRelock(enabled: Boolean, leftAt: Long?, now: Long): Boolean =
            enabled && (leftAt == null || now < leftAt || now - leftAt >= RELOCK_AFTER_MS)
    }

    private val prefs = activity.getSharedPreferences("mobiaid_native", Context.MODE_PRIVATE)
    private var cover: View? = null
    private var leftAt: Long? = null
    private var prompting = false
    // 確認の画面を自動で出すのは、アプリに戻るたびに1回だけ（やめた直後に、もう一度勝手に出さない）
    private var autoPrompt = true

    val enabled: Boolean get() = prefs.getBoolean(PREF_KEY, false)
    val locked: Boolean get() = cover != null
    fun available(): Boolean = BiometricManager.from(activity).canAuthenticate(ALLOWED) == BiometricManager.BIOMETRIC_SUCCESS

    /** 起動した直後：ロックが有効なら、画面の中身より先に覆いを出す */
    fun onCreate() { hideInRecents(); if (enabled) showCover() }

    fun onStart() {
        if (!locked && leftAt != null && shouldRelock(enabled, leftAt, SystemClock.elapsedRealtime())) showCover()
        if (locked && autoPrompt) { autoPrompt = false; authenticate() }
    }

    fun onStop() {
        if (prompting) return   // 端末の PIN の画面に移っただけ
        autoPrompt = true
        if (!locked) leftAt = SystemClock.elapsedRealtime()
    }

    /** ON・OFF のどちらも、本人の確認ができたときだけ変える */
    fun setEnabled(value: Boolean, done: (Boolean, String?) -> Unit) {
        if (value == enabled) { done(true, null); return }
        if (!available()) { done(false, "BIOMETRIC_UNAVAILABLE"); return }
        prompt(if (value) "ロックを有効にします" else "ロックを解除します") { ok ->
            if (ok) { prefs.edit().putBoolean(PREF_KEY, value).commit()   // 直後にアプリを終了しても残るように、書き終わるまで待つ
                leftAt = null
                hideInRecents() }
            done(ok, if (ok) null else "BIOMETRIC_CANCELED")
        }
    }

    /** ログアウトしたら解除する（この端末を次に使う人が開けなくならないように） */
    fun clear() {
        prefs.edit().putBoolean(PREF_KEY, false).commit()   // 直後にアプリを終了しても、次の人が開けなくならないように
        leftAt = null
        hideInRecents()
        if (locked) hideCover()
    }

    /** ロックを使う人は、アプリの切り替え画面にも案件や利用者の情報を写さない（Android 13 以降。画面の写真を撮る操作は止めない） */
    private fun hideInRecents() {
        if (android.os.Build.VERSION.SDK_INT >= 33) activity.setRecentsScreenshotEnabled(!enabled)
    }

    private fun authenticate() {
        // 端末の画面ロックそのものが消されたときは確かめようがない。覆いを外さず、設定を直す案内を残す
        if (!available()) return
        prompt(AppProfile.NAME + "を開きます") { ok -> if (ok) hideCover() }
    }

    private fun prompt(title: String, done: (Boolean) -> Unit) {
        if (prompting) { done(false); return }
        prompting = true
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { prompting = false; done(true) }
            override fun onAuthenticationError(code: Int, message: CharSequence) { prompting = false; done(false) }
        }
        try {
            BiometricPrompt(activity, ContextCompat.getMainExecutor(activity), callback).authenticate(
                BiometricPrompt.PromptInfo.Builder().setTitle(title).setSubtitle("指紋・顔、または端末の画面ロックで確認します")
                    .setAllowedAuthenticators(ALLOWED).build()
            )
        } catch (_: RuntimeException) { prompting = false; done(false) }
    }

    private fun hideCover() {
        cover?.let { root.removeView(it) }
        cover = null
        leftAt = null
        content()?.visibility = View.VISIBLE
    }

    private fun showCover() {
        content()?.visibility = View.INVISIBLE   // 読み上げ機能からも中身を読めないようにする
        if (cover != null) return
        val box = CoverView.build(activity, "ロックされています", "指紋・顔、または端末の\n画面ロックで開けます。", "ロックを解除して開く") { authenticate() }
        root.addView(box, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        cover = box
    }
}
