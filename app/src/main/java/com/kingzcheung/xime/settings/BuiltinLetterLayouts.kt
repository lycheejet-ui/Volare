package com.kingzcheung.xime.settings

import kotlin.math.roundToInt

data class CustomKeyboardLayout(
    val id: String,
    val name: String,
    val rows: List<List<String>>,
    val redVowels: Boolean = false,
    val redMoved: Boolean = true,
    val widths: Map<String, Float> = emptyMap(),
) {
    val mergedGroups: List<String> = rows.flatten().filter { it.length > 1 }
    val honeycomb: Boolean get() = rows.map { it.size } == HONEYCOMB_ROWS

    fun widthOf(key: String): Float = widths[key] ?: key.length.toFloat()

    fun rowWidths(row: List<String>): List<Float> {
        val nominal = row.sumOf { it.length }.toFloat().coerceAtLeast(0.001f)
        val total = row.sumOf { widthOf(it).toDouble() }.toFloat().coerceAtLeast(0.001f)
        return row.map { widthOf(it) * nominal / total }
    }

    fun typingRows(): List<List<String>> = rows.map { row -> row.filterNot { it == EMPTY_SLOT } }
    fun hasSemicolon() = rows.any { ";" in it }
    private fun hasExtraSlot() = hasSemicolon() || rows.any { EMPTY_SLOT in it }

    private fun referenceRows() = when {
        id == Cyletix10Layout.ID -> Cyletix10Layout.referenceRows
        hasExtraSlot() -> listOf(BASE[0], BASE[1] + ";", BASE[2])
        else -> BASE
    }

    fun movedLetters(): Set<Char> = if (honeycomb) emptySet() else rows.zip(referenceRows()).flatMap { (row, original) ->
        row.joinToString("").zip(original).filter { (letter, base) -> letter != base && letter in 'a'..'z' }.map { it.first }
    }.toSet()

    fun isRed(letter: Char): Boolean = letter.lowercaseChar().let {
        it in 'a'..'z' && ((redVowels && it in "aeiou") || (redMoved && it in movedLetters()))
    }

    fun positionLetter(key: String): String? {
        if (honeycomb) return key.takeIf { it.length == 1 && rows.any { row -> key in row } }
        val reference = referenceRows()
        val slots = buildMap<String, Char> {
            rows.forEachIndexed { rowIndex, row ->
                var column = 0
                row.forEach { cell ->
                    reference.getOrNull(rowIndex)?.getOrNull(column)?.let { put(cell, it) }
                    column += if (cell == EMPTY_SLOT) 1 else cell.length
                }
            }
        }
        fun letter(c: String) = c.length == 1 && c[0] in 'a'..'z'
        val slot = slots[key]?.takeIf { letter(key) } ?: return null
        if (slot in 'a'..'z') return slot.toString()
        val stranded = slots.filter { (cell, at) -> letter(cell) && at !in 'a'..'z' }.keys.toList()
        val freed = slots.filter { (cell, at) -> !letter(cell) && at in 'a'..'z' }.values.toList()
        return freed.getOrNull(stranded.indexOf(key))?.toString()
    }

    fun gestures(base: Map<String, KeyGestureConfig>): Map<String, KeyGestureConfig> {
        val result = base.toMutableMap()
        rows.forEachIndexed { rowIndex, row ->
            var column = 0
            row.forEach { key ->
                if (key == EMPTY_SLOT) { column++; return@forEach }
                val source = base[key.first().toString()] ?: KeyGestureConfig()
                val hint = if (honeycomb) source.swipeUp else base[referenceRows()[rowIndex][column].toString()]?.swipeUp
                result[key] = source.copy(
                    tap = GestureDef(label = key, value = key.first().toString()), swipeUp = hint,
                    longPress = if (key.length == 1) source.longPress else mergedLongPress(key, base)
                )
                column += key.length
            }
        }
        return result
    }

    private fun mergedLongPress(key: String, base: Map<String, KeyGestureConfig>): LongPressConfig =
        LongPressConfig("bubble", key.flatMap { c ->
            base[c.toString()]?.longPress?.values?.takeIf { it.isNotEmpty() }
                ?: listOf(GestureDef(label = c.toString(), value = c.toString()), GestureDef(label = c.uppercase(), value = c.uppercase()))
        }.distinctBy { it.label })

    fun encode(text: String) = text.map { c -> rows.flatten().firstOrNull { c in it }?.first() ?: c }.joinToString("")
    fun mergedRules(): String = mergedGroups.joinToString("") { "    - derive/[${it.drop(1)}]/${it[0]}/\n" }

    companion object {
        const val EMPTY_SLOT = "_"
        val HONEYCOMB_ROWS = listOf(6, 7, 6, 7)
        val BASE = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
    }
}

/** Colemak on a phone: the 10/10/7 letter rows; ,./ stay on the control row like Cyletix10. */
internal object ColemakLayout {
    const val ID = "pinyin_colemak"
    val rows = listOf("qwfpgjluy;", "arstdhneio", "zxcvbkm").map { it.map(Char::toString) }
    val preset = CustomKeyboardLayout(ID, "Colemak", rows)
}

/** Typewise's honeycomb: four staggered rows; Shift and delete flank the third row. */
internal object TypewiseLayout {
    const val ID = "pinyin_typewise"
    val rows = listOf("wetyio", "qsrgukp", "adfhjl", "zxcvbnm").map { it.map(Char::toString) }
    val preset = CustomKeyboardLayout(ID, "Typewise", rows, redMoved = false)
}

/**
 * Built-in letter arrangements. Each one is a pinyin schema generated from rime_ice at build time
 * (build-logic/tasks-chinese.gradle.kts) and, through [LetterLayouts], also an arrangement for
 * English and Japanese romaji. Adding one here adds it to all three languages.
 */
internal object BuiltinLetterLayouts {
    val all: List<CustomKeyboardLayout> = listOf(QwjrtkLayout.preset, Cyletix10Layout.preset, ColemakLayout.preset,
        TypewiseLayout.preset)
    val ids: Set<String> = all.mapTo(linkedSetOf()) { it.id }
    fun find(id: String): CustomKeyboardLayout? = all.firstOrNull { it.id == id }
}
