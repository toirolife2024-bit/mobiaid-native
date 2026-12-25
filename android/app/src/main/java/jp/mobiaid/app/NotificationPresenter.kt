package jp.mobiaid.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/**
 * 通知を画面に出す。
 * 文面は配信処理がブラウザ版と同じ部品で作る。その印（display_version）が付いた文だけを出し、それ以外は決まった文にする。
 * ロック画面に出してよい文だけが届く前提（配信処理が、公開してよい事業所名・日時・場所だけに絞る。氏名・個人宅・番地は送られない）。端末の設定が「ロック中もすべて表示」だと、
 * 非公開と指定しても同じ文が出るため。設定が「内容を隠す」のときは決まった文になる。
 * 氏名・住所・医療の情報は通知に入れない。アプリを開いてログインと権限を確かめてから画面で表示する。
 */
object NotificationPresenter {
    const val CHANNEL = "mobiaid-default"
    const val TITLE = AppProfile.NAME
    const val BODY = "モビエイドを開いて内容を確認してください。"
    const val TEXT_VERSION = "1202"

    fun createChannel(context: Context) {
        val channel = NotificationChannel(CHANNEL, AppProfile.NAME + "のお知らせ", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "代行配車・応援マッチの大切な連絡"
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            enableVibration(true)   // 指定しないと、音が鳴ってもふるえない端末がある
            setShowBadge(true)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    @SuppressLint("MissingPermission")   // 直前に areNotificationsEnabled で確かめている
    fun show(context: Context, data: Map<String, String>): Boolean {
        // ログアウト・通知の停止のあとに遅れて届いたものは出さない
        val prefs = context.getSharedPreferences("mobiaid_native", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("native_push_enabled", false)) return false
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        createChannel(context)   // アプリを一度も開かずに届いたときのため

        val path = NativeRules.noticePath(data["target_path"])
        // 同じ連絡が続けて届いても、通知は1つにまとめる
        val tag = data["tag"]?.take(160)?.takeIf { it.isNotBlank() } ?: path
        // 開いた・消した後に同じ通知がもう一度届いても、鳴らさない
        val shown = NativeRules.rememberNotice(prefs.getString("shown_notices", null), tag) ?: return false
        val id = tag.hashCode()
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            this.data = Uri.parse(BuildConfig.WEB_ORIGIN + path)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val open = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val text = NativeRules.noticeText(data["display_version"], data["title"], data["body"]) ?: (TITLE to BODY)
        val locked = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mobiaid_notification).setColor(AppProfile.COLOR)
            .setContentTitle(TITLE).setContentText(BODY).build()
        manager.notify(tag, id, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_mobiaid_notification)
            .setColor(AppProfile.COLOR)
            .setContentTitle(text.first)
            .setContentText(text.second)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text.second))
            .setAutoCancel(true)
            .setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(locked)
            .setNumber(data["badge"]?.toIntOrNull()?.coerceIn(0, 999) ?: 0)
            .build())
        prefs.edit().putString("shown_notices", shown).commit()
        return true
    }
}
