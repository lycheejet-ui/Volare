package com.kingzcheung.xime.ai

import android.content.Context
import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.rime.PersonalizationGuard
import com.kingzcheung.xime.service.EditorFieldPolicy
import com.kingzcheung.xime.service.EditorInfoClassifier
import com.kingzcheung.xime.settings.IncognitoState

/**
 * Volare 云端 AI 隐私硬闸门：
 * 在发送任何网络请求前统一校验总开关、用户告知同意、API Key、无痕模式、
 * 密码/PIN/OTP/支付/终端字段及 IME_FLAG_NO_PERSONALIZED_LEARNING。
 */
object AiPrivacyGuard {

    enum class AiBlockReason {
        ALLOWED,
        MASTER_DISABLED,
        AUTO_CORRECT_DISABLED,
        CONSENT_NOT_ACCEPTED,
        API_KEY_MISSING,
        INCOGNITO_ACTIVE,
        SECRET_OR_PASSWORD_FIELD,
        NO_PERSONALIZED_LEARNING,
        OTP_OR_PAYMENT_FIELD,
        RESTRICTED_NUMBER_OR_PHONE_FIELD,
    }

    data class PrivacyCheckResult(
        val allowed: Boolean,
        val reason: AiBlockReason,
    )

    private val PAYMENT_OR_PIN_MARKERS = listOf(
        "card", "credit", "debit", "cvv", "cvc", "pay", "payment", "wallet",
        "pin", "otp", "one_time", "one-time", "verification", "verify_code", "auth_code",
        "支付", "银行卡", "卡号", "安全码", "验证码", "口令", "密码", "交易",
    )

    fun isPaymentOrOtpEditor(info: EditorInfo?): Boolean {
        if (info == null) return false
        if (PersonalizationGuard.isOtpOrSensitiveEditor(info)) return true
        val meta = buildString {
            info.privateImeOptions?.let { append(it).append(' ') }
            info.hintText?.let { append(it).append(' ') }
            info.label?.let { append(it).append(' ') }
            info.fieldName?.let { append(it) }
        }.lowercase()
        if (meta.isBlank()) return false
        return PAYMENT_OR_PIN_MARKERS.any { marker -> marker in meta }
    }

    fun check(
        settings: DeepSeekConfig.DeepSeekSettings,
        hasApiKey: Boolean,
        incognitoActive: Boolean,
        editorInfo: EditorInfo?,
        requireAutoCorrect: Boolean,
    ): PrivacyCheckResult {
        if (!settings.masterEnabled) {
            return PrivacyCheckResult(false, AiBlockReason.MASTER_DISABLED)
        }
        if (requireAutoCorrect && !settings.autoCorrectEnabled) {
            return PrivacyCheckResult(false, AiBlockReason.AUTO_CORRECT_DISABLED)
        }
        if (!settings.consentAccepted) {
            return PrivacyCheckResult(false, AiBlockReason.CONSENT_NOT_ACCEPTED)
        }
        if (!hasApiKey) {
            return PrivacyCheckResult(false, AiBlockReason.API_KEY_MISSING)
        }
        if (incognitoActive) {
            return PrivacyCheckResult(false, AiBlockReason.INCOGNITO_ACTIVE)
        }
        if (editorInfo != null) {
            if ((editorInfo.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) {
                return PrivacyCheckResult(false, AiBlockReason.NO_PERSONALIZED_LEARNING)
            }
            if (EditorInfoClassifier.isSecretEditor(editorInfo) || IncognitoState.isSensitiveEditor(editorInfo)) {
                return PrivacyCheckResult(false, AiBlockReason.SECRET_OR_PASSWORD_FIELD)
            }
            if (isPaymentOrOtpEditor(editorInfo)) {
                return PrivacyCheckResult(false, AiBlockReason.OTP_OR_PAYMENT_FIELD)
            }
            val policy = EditorFieldPolicy.from(editorInfo)
            if (policy.kind == EditorFieldPolicy.Kind.PASSWORD ||
                policy.kind == EditorFieldPolicy.Kind.VISIBLE_PASSWORD ||
                policy.kind == EditorFieldPolicy.Kind.NUMBER_PASSWORD ||
                policy.kind == EditorFieldPolicy.Kind.PHONE
            ) {
                return PrivacyCheckResult(false, AiBlockReason.RESTRICTED_NUMBER_OR_PHONE_FIELD)
            }
        }
        return PrivacyCheckResult(true, AiBlockReason.ALLOWED)
    }

    fun check(
        context: Context,
        editorInfo: EditorInfo?,
        requireAutoCorrect: Boolean,
    ): PrivacyCheckResult = check(
        settings = DeepSeekConfig.readSettings(context),
        hasApiKey = DeepSeekKeyVault.hasApiKey(context),
        incognitoActive = IncognitoState.active,
        editorInfo = editorInfo,
        requireAutoCorrect = requireAutoCorrect,
    )

    /** 按 Unicode 字素簇（BreakIterator）从末尾安全截取，绝不截断 UTF-16 代理对或组合表情。 */
    private fun takeLastGraphemes(text: String, maxGraphemes: Int): String {
        if (text.isEmpty() || maxGraphemes <= 0) return ""
        val it = java.text.BreakIterator.getCharacterInstance(java.util.Locale.ROOT)
        it.setText(text)
        var boundary = it.last()
        var count = 0
        while (count < maxGraphemes) {
            val prev = it.previous()
            if (prev == java.text.BreakIterator.DONE) return text
            boundary = prev
            count++
        }
        return text.substring(boundary)
    }

    /** 清理控制字符并按 Unicode 字素簇严格截断至光标前最多 [DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS] (32) 字。 */
    fun sanitizeLeftContext(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val window = takeLastGraphemes(raw, 96)
        val cleaned = buildString(window.length) {
            for (ch in window) {
                if (ch == '\n' || ch == '\r' || ch == '\t') append(' ')
                else if (!ch.isISOControl()) append(ch)
            }
        }.trim()
        return takeLastGraphemes(cleaned, DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS)
    }

    fun sanitizeToolSnippet(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val window = takeLastGraphemes(raw, DeepSeekConfig.MAX_TOOL_SNIPPET_CHARS + 16)
        val cleaned = buildString(window.length) {
            for (ch in window) {
                if (!ch.isISOControl() || ch == '\n') append(ch)
            }
        }.trim()
        return takeLastGraphemes(cleaned, DeepSeekConfig.MAX_TOOL_SNIPPET_CHARS)
    }
}
