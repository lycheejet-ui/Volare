package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.settings.KeysConfigHelper

/**
 * 「按键符号」中按位置设置第二输入的固定栏。每个位置可填一个符号或一个短语。
 * [slots] 为固定格数（手写侧栏 3 格、展开栏 6 格）；null 表示可增删、超出时键盘侧滚动。
 */
enum class SideSymbolTarget(val key: String, val label: String, val where: String, val slots: Int?, val vertical: Boolean) {
    T9("t9", "九键侧栏", "九键左侧一列，空闲时显示", null, true),
    STROKE("stroke", "笔画侧栏", "笔画键盘左侧一列", null, true),
    COMMON("common", "常用符号栏", "符号键盘「常用」页最前面", null, false),
    /** 数字键盘左侧一列（用户 11-09：原来固定 + - * /，不能改、不能滑）；多于四格时上下滑。 */
    NUMBER("number", "数字侧栏", "数字键盘左侧一列，多于 4 格时上下滑", null, true);

    val prefKey: String get() = "side_symbols_$key"

    /** 未设置时键盘使用的默认内容（九键、笔画来自 xime.yaml）。 */
    fun defaults(): List<String> = when (this) {
        T9 -> KeysConfigHelper.getT9SideSymbols()
        STROKE -> KeysConfigHelper.getStrokeSideSymbols()
        COMMON -> emptyList()
        NUMBER -> NUMBER_SIDE_DEFAULT
    }

    /** 旧的共用快捷符号列表只给原来那几条栏兜底；数字侧栏没单独设置就用自己的默认。 */
    val usesLegacyList: Boolean get() = this != NUMBER

    /** 键盘实际显示的内容：固定格数的栏位不足时用默认补齐，多出的截掉。 */
    fun resolve(custom: List<String>?): List<String> = slots?.let { n ->
        val own = custom.orEmpty().take(n)
        own + defaults().drop(own.size).take(n - own.size)
    } ?: (custom ?: defaults())

    companion object {
        /** 数字键盘左栏默认的四个运算符，和改动前一样。 */
        val NUMBER_SIDE_DEFAULT = listOf("+", "-", "*", "/")

        /**
         * 存的一行就是一格，原样读出（用户 11-22：九键侧栏填「, 」，后面的空格被吞了）：不去前后空格，
         * 只丢掉完全空的行（结尾换行、删空的格）。以前保存时已经去过空格，旧数据读出来和原来一样。
         */
        fun parse(raw: String?): List<String>? = raw?.lines()?.map { it.removeSuffix("\r") }?.filter { it.isNotEmpty() }
            ?.takeIf { it.isNotEmpty() }

        /** 小框里写的一格：原样保留空格，只去掉换行（一行一格，换行会把一格拆成两格）。 */
        fun cellText(draft: String): String = draft.filter { it != '\n' && it != '\r' }
    }
}
