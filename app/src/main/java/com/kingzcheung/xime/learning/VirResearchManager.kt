package com.kingzcheung.xime.learning

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Owns the local VIR capture switch and exposes a fast status snapshot for the settings UI. */
object VirResearchManager {
    const val EVENT_LIMIT = 5_000

    private const val PREFS_NAME = "vir_research"
    private const val KEY_ENABLED = "enabled"

    private val lock = Any()
    private val mutableEnabled = MutableStateFlow(true)

    @Volatile
    private var prefs: SharedPreferences? = null

    @Volatile
    private var initialized = false

    /** VIR capture is enabled by default on fresh installs. */
    val enabled: StateFlow<Boolean> = mutableEnabled.asStateFlow()

    data class RecorderStatus(
        val recorderActive: Boolean,
        val initialized: Boolean,
        val eventCount: Int,
        val exposureEventCount: Int,
        val storeBlocked: Boolean,
        val healthStatus: String,
        val pendingCount: Int,
        val storeStatus: String,
    )

    data class VirResearchStatus(
        val enabled: Boolean,
        val recorderActive: Boolean,
        val initialized: Boolean,
        val eventCount: Int,
        val exposureEventCount: Int,
        val storeBlocked: Boolean,
        val healthStatus: String,
        val pendingCount: Int,
        val storeStatus: String,
    )

    /** Load the persisted switch once; all callers see the same process-wide value. */
    fun initialize(context: Context) {
        if (initialized) return
        val appContext = context.applicationContext ?: context
        synchronized(lock) {
            if (initialized) return
            val preferences = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = preferences
            mutableEnabled.value = preferences.getBoolean(KEY_ENABLED, true)
            initialized = true
        }
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        synchronized(lock) {
            val preferences = prefs
                ?: (context.applicationContext ?: context)
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .also { prefs = it }
            // SharedPreferences.apply updates its in-memory value immediately and persists it to disk.
            preferences.edit().putBoolean(KEY_ENABLED, enabled).apply()
            mutableEnabled.value = enabled
        }
    }

    fun isEnabled(): Boolean = mutableEnabled.value

    /** Reads only the recorder's in-memory snapshot; it does not flush or scan the event store. */
    fun readStatus(context: Context): VirResearchStatus {
        initialize(context)
        val recorder = PersonalInputRecorder.readVirResearchStatus(context)
        return VirResearchStatus(
            enabled = mutableEnabled.value,
            recorderActive = recorder.recorderActive,
            initialized = recorder.initialized,
            eventCount = recorder.eventCount,
            exposureEventCount = recorder.exposureEventCount,
            storeBlocked = recorder.storeBlocked,
            healthStatus = recorder.healthStatus,
            pendingCount = recorder.pendingCount,
            storeStatus = recorder.storeStatus,
        )
    }
}
