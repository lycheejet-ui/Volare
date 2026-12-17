package com.kingzcheung.xime.service

import android.view.inputmethod.EditorInfo
import com.kingzcheung.xime.settings.IncognitoState

/**
 * The service's one writer of [IncognitoState]. Each source (the current field, clipboard search)
 * changes only here, and every change re-applies the engine's learning switch, so no source can
 * change without the engine following it. Readers keep reading [IncognitoState].
 */
internal class InputPrivacy(private val applyEngine: (active: Boolean) -> Unit) {
    private var applied: Boolean? = null
    private var lockWordOrder = false

    /** 「锁定词序」：只关引擎的学习，不算隐私保护，剪贴板和联想照常。启动时同样等第一个输入框。 */
    fun loadLockWordOrder(on: Boolean) { lockWordOrder = on }

    fun setLockWordOrder(on: Boolean) { lockWordOrder = on; apply() }

    /** A new field: password fields and fields asking for no personalized learning stay private. */
    fun beginEditor(attribute: EditorInfo?) {
        IncognitoState.sensitiveEditor = IncognitoState.isSensitiveEditor(attribute)
        IncognitoState.passwordField = IncognitoState.isPasswordField(attribute)
        apply()
    }

    /** The field closed: a copy made after this did not come from a password field. Learning waits for the next field. */
    fun endEditor() { IncognitoState.passwordField = false }

    /** Its own source: a field change while search is open must not overwrite it, nor be restored by it. */
    fun setClipboardSearch(open: Boolean) { IncognitoState.clipboardSearch = open; apply() }

    private fun apply() {
        val active = IncognitoState.active || lockWordOrder
        if (applied == active) return
        applied = active
        applyEngine(active)
    }
}
