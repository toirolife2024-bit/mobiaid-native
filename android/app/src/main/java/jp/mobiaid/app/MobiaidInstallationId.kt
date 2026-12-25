package jp.mobiaid.app

import android.content.Context
import java.util.UUID

/**
 * Stable per-installation identifier for native push registration.
 */
object MobiaidInstallationId {
    private const val PREFS = "mobiaid_native"
    private const val KEY = "installation_id"

    fun get(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(KEY, null)
        if (!existing.isNullOrBlank()) return existing

        val value = "android-" + UUID.randomUUID().toString().lowercase()
        prefs.edit().putString(KEY, value).apply()
        return value
    }
}
