package com.kingzcheung.xime.settings

import android.content.Context
import androidx.annotation.VisibleForTesting
import java.security.KeyStore

/**
 * One-time safe cleanup for legacy DeepSeek AI configuration and encrypted API key vault
 * removed in Volare 3.3.0.
 *
 * - Removes only DeepSeek-exclusive keys from `kime_settings`, `volare_ai_key_vault`,
 *   `volare_ai_usage_metrics`, and the AndroidKeyStore alias `volare_deepseek_api_key_v1`.
 * - Never reads or logs any legacy API key material.
 * - Preserves all unrelated user settings and local personalization data.
 */
object LegacyDeepSeekCleanup {

    private const val SETTINGS_PREFS = "kime_settings"
    internal const val KEY_PURGED = "volare_legacy_deepseek_purged_v1"
    internal const val LEGACY_VAULT_PREFS = "volare_ai_key_vault"
    internal const val LEGACY_METRICS_PREFS = "volare_ai_usage_metrics"
    internal const val LEGACY_KEYSTORE_ALIAS = "volare_deepseek_api_key_v1"

    internal val LEGACY_SETTINGS_KEYS = listOf(
        "volare_ai_master_enabled",
        "volare_ai_auto_correct_enabled",
        "volare_ai_consent_accepted",
        "volare_ai_send_context_enabled",
        "volare_ai_use_writing_profile",
        "volare_ai_writing_profile_json",
        "volare_ai_base_url",
        "volare_ai_model_id",
        "volare_ai_debounce_ms",
        "volare_ai_min_composing_len",
    )

    @VisibleForTesting
    @Volatile
    internal var keystoreDeleterOverride: ((String) -> Unit)? = null

    fun purgeOnce(context: Context): Boolean {
        val prefs = context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_PURGED, false)) return false

        prefs.edit().apply {
            for (key in LEGACY_SETTINGS_KEYS) {
                remove(key)
            }
            putBoolean(KEY_PURGED, true)
        }.apply()

        purgePrefsFile(context, LEGACY_VAULT_PREFS)
        purgePrefsFile(context, LEGACY_METRICS_PREFS)
        deleteKeystoreAlias(LEGACY_KEYSTORE_ALIAS)
        return true
    }

    private fun purgePrefsFile(context: Context, name: String) {
        runCatching {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        runCatching {
            context.deleteSharedPreferences(name)
        }
    }

    private fun deleteKeystoreAlias(alias: String) {
        val override = keystoreDeleterOverride
        if (override != null) {
            runCatching { override(alias) }
            return
        }
        runCatching {
            val keyStore = KeyStore.getInstance("AndroidKeyStore")
            keyStore.load(null)
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias)
            }
        }
    }
}
