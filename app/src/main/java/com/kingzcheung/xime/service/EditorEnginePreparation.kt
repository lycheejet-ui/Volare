package com.kingzcheung.xime.service

/** Runs in the input FIFO before this editor's first key, never on the UI thread. */
internal fun prepareEditorEngine(
    currentSchema: String,
    targetSchema: String,
    switchSchema: (String) -> Boolean,
    clearComposition: () -> Unit,
    restoreOptions: () -> Unit,
): Boolean {
    // Re-selecting an unchanged schema rebuilds translators and their dictionaries.
    if (currentSchema != targetSchema && !switchSchema(targetSchema)) return false
    clearComposition()
    restoreOptions()
    return true
}

/** A clipboard notification cannot replace an unfinished word or a key awaiting delivery. */
internal fun canShowClipboardSuggestions(composing: Boolean, pendingEnglish: String, inputPending: Boolean) =
    !composing && pendingEnglish.isEmpty() && !inputPending

/**
 * 收到带 Ctrl / Alt / Meta 的按键：是手势工具、自动化、无障碍服务注入的 Ctrl+C / V / A / X / Z 这类编辑快捷键，
 * 一律交给应用处理。
 */
internal fun passesInjectedShortcutToApp(ctrl: Boolean, alt: Boolean, meta: Boolean) =
    ctrl || alt || meta
