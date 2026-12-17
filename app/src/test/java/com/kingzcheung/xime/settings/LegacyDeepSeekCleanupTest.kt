package com.kingzcheung.xime.settings

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LegacyDeepSeekCleanupTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_VAULT_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_METRICS_PREFS, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun tearDown() {
        LegacyDeepSeekCleanup.keystoreDeleterOverride = null
    }

    @Test
    fun `purgeOnce removes legacy DeepSeek keys and vault while preserving other settings`() {
        val settings = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        settings.edit().apply {
            putBoolean("volare_ai_master_enabled", true)
            putString("volare_ai_base_url", "https://api.deepseek.com")
            putString("volare_ai_model_id", "deepseek-flash")
            putString("volare_ai_writing_profile_json", "{\"preferred_style\":\"test\"}")
            putString("keyboard_theme", "hhkb_snow")
        }.commit()

        val vault = context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_VAULT_PREFS, Context.MODE_PRIVATE)
        vault.edit().putString("deepseek_api_key_gcm_v1", "encrypted-blob").commit()

        val metrics = context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_METRICS_PREFS, Context.MODE_PRIVATE)
        metrics.edit().putLong("total_requests", 42L).commit()

        val deletedAliases = mutableListOf<String>()
        LegacyDeepSeekCleanup.keystoreDeleterOverride = { deletedAliases += it }

        assertTrue(LegacyDeepSeekCleanup.purgeOnce(context))

        for (key in LegacyDeepSeekCleanup.LEGACY_SETTINGS_KEYS) {
            assertFalse("Legacy key must be removed: $key", settings.contains(key))
        }
        assertEquals("hhkb_snow", settings.getString("keyboard_theme", null))
        assertTrue(settings.getBoolean(LegacyDeepSeekCleanup.KEY_PURGED, false))
        assertTrue(context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_VAULT_PREFS, Context.MODE_PRIVATE).all.isEmpty())
        assertTrue(context.getSharedPreferences(LegacyDeepSeekCleanup.LEGACY_METRICS_PREFS, Context.MODE_PRIVATE).all.isEmpty())
        assertEquals(listOf(LegacyDeepSeekCleanup.LEGACY_KEYSTORE_ALIAS), deletedAliases)

        // Idempotent on second call
        assertFalse(LegacyDeepSeekCleanup.purgeOnce(context))
        assertEquals(1, deletedAliases.size)
    }
}
