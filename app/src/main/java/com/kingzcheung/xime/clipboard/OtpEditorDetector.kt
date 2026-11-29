package com.kingzcheung.xime.clipboard

import android.text.InputType
import android.view.inputmethod.EditorInfo

/**
 * Detects input fields that are likely waiting for an SMS one-time verification code
 * without inspecting field contents or requesting SMS permissions.
 */
object OtpEditorDetector {
    private val EXTRA_OTP_KEYS = listOf("autofillHints", "android.view.autofill.extra.AUTOFILL_HINTS", "otp", "oneTimeCode")
    private val TEXT_OTP_KEYWORDS = listOf(
        "验证码",
        "校验码",
        "动态码",
        "确认码",
        "verification code",
        "verify code",
        "security code",
        "auth code",
        "one-time",
        "one time",
        "onetimecode",
        "smsotpcode",
        "otp",
    )

    fun shouldPrepareConsent(info: EditorInfo?): Boolean {
        if (info == null) return false

        val extras = info.extras
        if (extras != null) {
            for (key in extras.keySet()) {
                val raw = extras.getString(key)
                    ?: extras.getStringArray(key)?.joinToString(" ")
                    ?: extras.getStringArrayList(key)?.joinToString(" ")
                if (raw != null && containsOtpKeyword(raw)) return true
                if (EXTRA_OTP_KEYS.any { key.contains(it, ignoreCase = true) } && extras.getBoolean(key, false)) {
                    return true
                }
            }
        }

        if (info.privateImeOptions?.let(::containsOtpKeyword) == true) {
            return true
        }

        val hintOrLabel = listOfNotNull(info.hintText?.toString(), info.label?.toString())
        if (hintOrLabel.any(::containsOtpKeyword)) {
            return true
        }

        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        val variation = info.inputType and InputType.TYPE_MASK_VARIATION
        if (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD) {
            return true
        }

        return false
    }

    private fun containsOtpKeyword(raw: String): Boolean {
        val lower = raw.lowercase()
        return TEXT_OTP_KEYWORDS.any { keyword -> lower.contains(keyword) }
    }
}
