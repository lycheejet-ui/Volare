package com.kingzcheung.xime.keyboard

import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState

/**
 * 一次性符号输入自动返回策略：
 * 在符号/扩展符号面板成功提交非数字、非纯字母的符号后自动切回字母 QWERTY 主键盘；
 * 数字键、未确认提交的按键，以及输入数字时常见的连接符号 `.` `:` `-` `/`（含全角形式）
 * 保持当前面板不变，避免连续输入数字被打断（如 1.5、18:30、1-6、3/4）。
 */
internal object SymbolAutoReturnPolicy {

    /** 输入数字类内容时常用的连接符号：选中后留在符号页/面板，方便接着输入后续数字。 */
    private val numericContinuationSymbols = setOf(".", ":", "-", "/", "．", "：", "－", "／")

    fun isSymbolPage(page: KeyboardPage, layoutState: KeyboardLayoutState): Boolean =
        when (page) {
            is KeyboardPage.Panel -> page.type == PanelType.COMMON_SYMBOL
            is KeyboardPage.Overlay -> page.route is OverlayRoute.Symbol
            is KeyboardPage.Main -> layoutState == KeyboardLayoutState.CommonSymbol
        }

    fun isNumericContinuationSymbol(text: String): Boolean = text in numericContinuationSymbols

    fun isAutoReturnSymbol(text: String): Boolean {
        if (text.isEmpty() || text.isBlank()) return false
        if (isNumericContinuationSymbol(text)) return false
        if (text.all { it in '0'..'9' || it in '０'..'９' }) return false
        if (text.all { it in 'a'..'z' || it in 'A'..'Z' }) return false
        return true
    }

    fun shouldAutoReturn(
        page: KeyboardPage,
        layoutState: KeyboardLayoutState,
        committedText: String,
        commitAccepted: Boolean,
    ): Boolean = commitAccepted && isSymbolPage(page, layoutState) && isAutoReturnSymbol(committedText)
}
