package com.kingzcheung.xime.rime

import android.content.Context
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.service.EditorInfoClassifier
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SettingsPreferences

/**
 * 个性化自适应运行模式：
 * - [OFF]: 仅使用基础词库与默认 QWERTY 触点先验
 * - [SHADOW_ONLY]: 后台对照评估（默认），记录一致性与收益指标，不改变当前候选顺序
 * - [ACTIVE]: 启用触点偏移自适应与上下文候选重排（仍严禁自动上屏）
 */
enum class PersonalizationMode {
    OFF,
    SHADOW_ONLY,
    ACTIVE,
    ;

    fun toPref(): String = when (this) {
        OFF -> PREF_OFF
        SHADOW_ONLY -> PREF_SHADOW
        ACTIVE -> PREF_ACTIVE
    }

    companion object {
        const val PREF_OFF = "off"
        const val PREF_SHADOW = "shadow"
        const val PREF_ACTIVE = "active"

        fun fromPref(value: String?): PersonalizationMode = when (value?.lowercase()) {
            PREF_OFF -> OFF
            PREF_ACTIVE -> ACTIVE
            else -> SHADOW_ONLY
        }
    }
}

/**
 * Phase 4 隐私与防漂移统一闸门：
 * 密码、无痕模式、OTP/验证码输入框、锁定词序、IME_FLAG_NO_PERSONALIZED_LEARNING 以及暂停学习时，
 * 严禁写入任何触点偏移、按键混淆或个人词频统计。
 */
object PersonalizationGuard {

    private val SENSITIVE_HINTS = listOf(
        "otp",
        "one_time",
        "one-time",
        "verification",
        "verify_code",
        "auth_code",
        "验证码",
        "口令",
        "密码",
        "cvv",
        "pin",
    )

    fun isOtpOrSensitiveEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        if (EditorInfoClassifier.isSecretEditor(info)) return true
        if ((info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return true
        val meta = buildString {
            info.privateImeOptions?.let { append(it).append(' ') }
            info.hintText?.let { append(it).append(' ') }
            info.label?.let { append(it) }
        }.lowercase()
        if (meta.isBlank()) return false
        return SENSITIVE_HINTS.any { marker -> marker in meta }
    }

    fun canLearn(
        paused: Boolean,
        incognitoActive: Boolean,
        lockWordOrder: Boolean,
        editorInfo: EditorInfo?,
    ): Boolean = !paused && !incognitoActive && !lockWordOrder && !isOtpOrSensitiveEditor(editorInfo)

    fun canLearn(context: Context, editorInfo: EditorInfo?): Boolean = canLearn(
        paused = SettingsPreferences.isPersonalizationPaused(context),
        incognitoActive = IncognitoState.active,
        lockWordOrder = SettingsPreferences.isLockWordOrder(context),
        editorInfo = editorInfo,
    )
}
