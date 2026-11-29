package com.kingzcheung.xime.clipboard

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * In-memory, transient holder for one-time SMS verification codes obtained via GMS SMS User Consent.
 * Never persists codes to Room DB, SharedPreferences, or system ClipboardManager.
 */
object TransientOtpStore {
    const val OTP_CLIP_LABEL = "volare_verification_code"
    const val OTP_TTL_MS = 10 * 60_000L
    const val OTP_SUGGESTION_MS = 3 * 60_000L

    @Volatile
    internal var clock: () -> Long = System::currentTimeMillis

    private val _code = MutableStateFlow<ClipboardItem?>(null)
    val code: StateFlow<ClipboardItem?> = _code.asStateFlow()

    fun offer(rawCode: String, now: Long = clock()): Boolean {
        val candidate = rawCode.trim()
        if (!VerificationCodeExtractor.isCode(candidate)) return false
        _code.value = ClipboardItem(text = candidate, timestamp = now)
        return true
    }

    fun activeCode(now: Long = clock()): ClipboardItem? {
        val current = _code.value ?: return null
        if (now - current.timestamp >= OTP_TTL_MS) {
            _code.value = null
            return null
        }
        return current
    }

    fun activeSuggestion(now: Long = clock()): ClipboardItem? {
        val current = activeCode(now) ?: return null
        return if (now - current.timestamp < OTP_SUGGESTION_MS) current else null
    }

    fun dismiss(timestamp: Long? = null) {
        val current = _code.value ?: return
        if (timestamp == null || current.timestamp == timestamp) {
            _code.value = null
        }
    }

    fun clearIfMatches(text: String) {
        if (_code.value?.text == text) {
            _code.value = null
        }
    }

    fun clear() {
        _code.value = null
    }
}
