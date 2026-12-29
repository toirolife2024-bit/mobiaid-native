package jp.mobiaid.app

import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging

/**
 * Requires Firebase Messaging and the real Android applicationId/signing setup.
 */
class MobiaidPushManager(
    private val context: Context,
    private val permissionLauncher: ActivityResultLauncher<String>
) {
    private var pendingEnable: ((Result<Map<String, Any?>>) -> Unit)? = null
    private val prefs = context.getSharedPreferences("mobiaid_native", Context.MODE_PRIVATE)

    /** 2026-10-25：Firebase の設定（google-services.json）が入っていないビルドでは通知を使えない。落とさずに「使えない」と返す */
    private fun firebaseReady(): Boolean = runCatching { FirebaseApp.getApps(context).isNotEmpty() }.getOrDefault(false)

    private fun appVersion(): String {
        return runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "" }.getOrDefault("")
    }

    fun getState(onResult: (Map<String, Any?>) -> Unit) {
        val permission = currentPermission()
        if (!prefs.getBoolean("native_push_enabled", false) || !firebaseReady()) {
            onResult(
                mapOf(
                    "permission" to permission,
                    "provider" to "fcm",
                    "platform" to "android",
                    "installation_id" to MobiaidInstallationId.get(context),
                    "app_version" to appVersion(),
                    "enabled" to false,
                    "registered" to false,
                    "token_present" to false
                )
            )
            return
        }
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                onResult(
                    mapOf(
                        "permission" to permission,
                        "provider" to "fcm",
                        "platform" to "android",
                        "installation_id" to MobiaidInstallationId.get(context),
                        "app_version" to appVersion(),
                        "enabled" to true,
                        "registered" to false,
                        "token_present" to token.isNotBlank(),
                        "token" to token
                    )
                )
            }
            .addOnFailureListener {
                onResult(
                    mapOf(
                        "permission" to permission,
                        "provider" to "fcm",
                        "platform" to "android",
                        "installation_id" to MobiaidInstallationId.get(context),
                        "app_version" to appVersion(),
                        "enabled" to true,
                        "registered" to false,
                        "token_present" to false
                    )
                )
            }
    }

    fun enable(onResult: (Result<Map<String, Any?>>) -> Unit) {
        prefs.edit().putBoolean("native_push_enabled", true).apply()
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            if (pendingEnable != null) {
                onResult(Result.failure(IllegalStateException("notification permission request already in progress")))
                return
            }
            pendingEnable = onResult
            prefs.edit().putBoolean("notification_permission_asked", true).apply()
            permissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        fetchToken(onResult)
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        val callback = pendingEnable ?: return
        pendingEnable = null
        if (!granted) {
            prefs.edit().putBoolean("native_push_enabled", false).apply()
            callback(
                Result.failure(
                    SecurityException("notification permission denied")
                )
            )
            return
        }
        fetchToken(callback)
    }

    private fun fetchToken(onResult: (Result<Map<String, Any?>>) -> Unit) {
        if (!firebaseReady()) {
            onResult(Result.failure(IllegalStateException("push unavailable in this build")))
            return
        }
        FirebaseMessaging.getInstance().token
            .addOnSuccessListener { token ->
                if (token.isBlank()) {
                    onResult(Result.failure(IllegalStateException("FCM token unavailable")))
                } else {
                    onResult(
                        Result.success(
                            mapOf(
                                "permission" to currentPermission(),
                                "provider" to "fcm",
                                "platform" to "android",
                                "installation_id" to MobiaidInstallationId.get(context),
                                "app_version" to appVersion(),
                                "enabled" to true,
                                "token" to token
                            )
                        )
                    )
                }
            }
            .addOnFailureListener { onResult(Result.failure(it)) }
    }

    fun disable(onResult: (Map<String, Any?>) -> Unit) {
        prefs.edit().putBoolean("native_push_enabled", false).commit()   // ログアウト直後に終了しても、前の人あての通知を出さない
        // 2026-10-25：ログアウト・通知の停止のときは、通知欄に残っている前の人の通知も消す
        clearBadge()
        if (!firebaseReady()) {
            onResult(mapOf("permission" to currentPermission(), "provider" to "fcm", "platform" to "android", "installation_id" to MobiaidInstallationId.get(context)))
            return
        }
        FirebaseMessaging.getInstance().deleteToken()
            .addOnCompleteListener {
                onResult(
                    mapOf(
                        "permission" to currentPermission(),
                        "provider" to "fcm",
                        "platform" to "android",
                        "installation_id" to MobiaidInstallationId.get(context)
                    )
                )
            }
    }

    fun setBadge(count: Int) {
        // Android launcher badge behavior is vendor/launcher dependent.
        // Notification count should be represented by active notifications.
        if (count <= 0) clearBadge()
    }

    fun clearBadge() {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancelAll()
    }

    /** 端末の設定で「モビエイドのお知らせ」だけを切った人（アプリの許可は残ったまま、何も表示されない） */
    private fun channelOff(): Boolean = (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        .getNotificationChannel(NotificationPresenter.CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    private fun currentPermission(): String {
        if (channelOff()) return "denied"
        if (Build.VERSION.SDK_INT < 33) {
            return if (NotificationManagerCompat.from(context).areNotificationsEnabled()) "granted" else "denied"
        }
        if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            return "granted"
        }
        return if (prefs.getBoolean("notification_permission_asked", false)) "denied" else "notDetermined"
    }
}
