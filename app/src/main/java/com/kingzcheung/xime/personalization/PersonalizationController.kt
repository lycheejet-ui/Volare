package com.kingzcheung.xime.personalization

import android.content.Context
import com.kingzcheung.xime.archive.LanguageArchiveRecorder
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.association.PersonalLearningData
import com.kingzcheung.xime.data.RecentUsageStore
import com.kingzcheung.xime.learning.PersonalInputRecorder
import com.kingzcheung.xime.learning.VirResearchManager
import com.kingzcheung.xime.rime.PersonalEntityStore
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.touch.PersonalTouchRecorder
import com.kingzcheung.xime.touch.TouchRecordingState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Volare 统一「个人化输入」控制中心（不混淆各子模型的数据与算法职责）：
 * - 第一维度 [RunMode]：关闭（[DISABLED]）/ 仅对照（[SHADOW]）/ 启用自适应（[ACTIVE]）
 * - 第二维度 [LearningState]：正常学习（[ENABLED]）/ 暂停学习（[PAUSED]）
 *
 * 统一驱动：
 * 1. 个人触点模型（[PersonalTouchRecorder]，隐形热区自适应 + 加密 `touch_model_v1.enc`）
 * 2. 候选排序个性化（[PersonalizationMode] -> `ContextualCandidateReranker` / `PersonalEntityStore`）
 */
object PersonalizationController {

    const val KEY_PERSONALIZATION_V3_MIGRATION_VERSION = "volare_personalization_v3_migration_version"
    const val CURRENT_V3_MIGRATION_VERSION = 1
    private const val PREFS_NAME = "kime_settings"

    enum class RunMode {
        DISABLED,
        SHADOW,
        ACTIVE,
        ;

        fun toPref(): String = when (this) {
            DISABLED -> PersonalizationMode.PREF_OFF
            SHADOW -> PersonalizationMode.PREF_SHADOW
            ACTIVE -> PersonalizationMode.PREF_ACTIVE
        }

        fun toPersonalizationMode(): PersonalizationMode = when (this) {
            DISABLED -> PersonalizationMode.OFF
            SHADOW -> PersonalizationMode.SHADOW_ONLY
            ACTIVE -> PersonalizationMode.ACTIVE
        }

        companion object {
            fun fromPref(value: String?): RunMode = when (value?.lowercase()) {
                PersonalizationMode.PREF_OFF -> DISABLED
                PersonalizationMode.PREF_ACTIVE -> ACTIVE
                else -> SHADOW
            }

            fun fromPersonalizationMode(mode: PersonalizationMode): RunMode = when (mode) {
                PersonalizationMode.OFF -> DISABLED
                PersonalizationMode.SHADOW_ONLY -> SHADOW
                PersonalizationMode.ACTIVE -> ACTIVE
            }
        }
    }

    enum class LearningState {
        ENABLED,
        PAUSED,
        ;

        val isPaused: Boolean get() = this == PAUSED
    }

    data class PersonalizationState(
        val runMode: RunMode = RunMode.SHADOW,
        val learningState: LearningState = LearningState.ENABLED,
    ) {
        val touchShadowEnabled: Boolean
            get() = runMode != RunMode.DISABLED

        val touchAdaptiveEnabled: Boolean
            get() = runMode == RunMode.ACTIVE

        val effectiveRecordingState: TouchRecordingState
            get() = when {
                learningState == LearningState.PAUSED -> TouchRecordingState.PAUSED
                runMode == RunMode.DISABLED -> TouchRecordingState.STOPPED
                else -> TouchRecordingState.RECORDING
            }
    }

    private val _state = MutableStateFlow(PersonalizationState())
    val state: StateFlow<PersonalizationState> = _state.asStateFlow()

    fun currentState(context: Context): PersonalizationState {
        val app = context.applicationContext ?: context
        val runMode = RunMode.fromPref(SettingsPreferences.getPersonalizationMode(app))
        val learningState = if (SettingsPreferences.isPersonalizationPaused(app)) {
            LearningState.PAUSED
        } else {
            LearningState.ENABLED
        }
        return PersonalizationState(runMode = runMode, learningState = learningState)
    }

    /**
     * 启动时初始化唯一触点模型存储，执行 Volare 3.0 一次性状态迁移（默认开启持续本地记录，
     * 同时保留用户显式 STOPPED / 手动 PAUSED 选择），并把用户已保存的运行模式（含老用户的 active）
     * 和学习状态同步到 [PersonalTouchRecorder]、[PersonalInputRecorder] 与 [LanguageArchiveRecorder]。
     */
    fun initialize(context: Context): PersonalizationState {
        val app = context.applicationContext ?: context
        VirResearchManager.initialize(app)
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getInt(KEY_PERSONALIZATION_V3_MIGRATION_VERSION, 0) < CURRENT_V3_MIGRATION_VERSION) {
            PersonalInputRecorder.migrateToV3DefaultActive(app)
            LanguageArchiveRecorder.migrateToV3DefaultActive(app)
            prefs.edit().putInt(KEY_PERSONALIZATION_V3_MIGRATION_VERSION, CURRENT_V3_MIGRATION_VERSION).apply()
        }
        val current = currentState(app)
        _state.value = current
        PersonalTouchRecorder.initializeAsync(app)
        syncTouchRecorder(app, current)
        PersonalInputRecorder.ensureInitialized(app)
        com.kingzcheung.xime.learning.pem.PersonalErrorMemoryEngine.initializeAsync(app)
        LanguageArchiveRecorder.initializeAsync(app)
        return current
    }

    fun setRunMode(context: Context, mode: RunMode): PersonalizationState {
        val app = context.applicationContext ?: context
        SettingsPreferences.setPersonalizationMode(app, mode.toPref())
        val updated = currentState(app).copy(runMode = mode)
        _state.value = updated
        syncTouchRecorder(app, updated)
        return updated
    }

    fun setLearningState(context: Context, learning: LearningState): PersonalizationState {
        val app = context.applicationContext ?: context
        SettingsPreferences.setPersonalizationPaused(app, learning.isPaused)
        val updated = currentState(app).copy(learningState = learning)
        _state.value = updated
        syncTouchRecorder(app, updated)
        return updated
    }

    fun setLearningPaused(context: Context, paused: Boolean): PersonalizationState =
        setLearningState(context, if (paused) LearningState.PAUSED else LearningState.ENABLED)

    /** 仅重置触点模型分布与统计为默认，不清空个人实体词、最近用词和联想词库。 */
    fun resetTouchModelToDefault(context: Context) {
        val app = context.applicationContext ?: context
        PersonalTouchRecorder.resetModelDataPreservingControl(app)
    }

    /** 清空全部本机个性化学习数据（触点模型 + 个人实体词 + 最近用词 + 联想学习）。 */
    suspend fun clearAllPersonalizationData(context: Context) {
        val app = context.applicationContext ?: context
        PersonalTouchRecorder.resetModelDataPreservingControl(app)
        PersonalEntityStore.defaultInstance.clear(app)
        RecentUsageStore.clear(app)
        AssociationManager.importLearningData(app, PersonalLearningData(), merge = false)
    }

    private fun syncTouchRecorder(context: Context, state: PersonalizationState) {
        PersonalTouchRecorder.syncUnifiedControl(
            context = context,
            recording = state.effectiveRecordingState,
            shadowEnabled = state.touchShadowEnabled,
            adaptiveEnabled = state.touchAdaptiveEnabled,
        )
    }
}
