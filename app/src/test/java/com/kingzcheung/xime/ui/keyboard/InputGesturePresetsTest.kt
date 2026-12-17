package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 用户 11-01「脱裤子放屁的设置项」：互锁的几对开关在设置页合成一个选择，存的值不变。
 * 这里检查旧值组合换算成的选项和键盘实际效果一致，选了以后写回的值也和以前一样。
 */
class InputGesturePresetsTest {
    private val base = KeyboardInputPreferences(cursorGesture = CursorGestureMode.SPACE)

    @Test fun `key label case choice maps the two old switches`() {
        assertEquals(KeyLabelCaseChoice.LOWER, KeyLabelCaseChoice.of(base))
        assertEquals(KeyLabelCaseChoice.UPPER, KeyLabelCaseChoice.of(base.copy(uppercaseKeyLabels = true)))
        assertEquals(KeyLabelCaseChoice.CHINESE_UPPER, KeyLabelCaseChoice.of(base.copy(chineseUppercaseKeyLabels = true)))
        // 加锁以前两个都开着：键盘按「一律大写」画（QwertyRowOptions）。
        assertEquals(KeyLabelCaseChoice.UPPER, KeyLabelCaseChoice.of(
            base.copy(uppercaseKeyLabels = true, chineseUppercaseKeyLabels = true)))
        for (choice in KeyLabelCaseChoice.entries) {
            val applied = choice.applyTo(base.copy(uppercaseKeyLabels = true, chineseUppercaseKeyLabels = true))
            assertEquals(choice, KeyLabelCaseChoice.of(applied))
            assertFalse("$choice writes at most one", applied.uppercaseKeyLabels && applied.chineseUppercaseKeyLabels)
        }
    }

    @Test fun `space hold toggles cursor gesture without changing stored values`() {
        assertEquals(SpaceHoldAction.CURSOR, CursorChoices.spaceHold(base))
        val repeat = CursorChoices.withSpaceHold(base, SpaceHoldAction.REPEAT)
        assertEquals(SpaceHoldAction.REPEAT, CursorChoices.spaceHold(repeat))
        assertEquals(CursorGestureMode.NONE, repeat.cursorGesture)
        assertEquals(CursorGestureMode.SPACE, CursorChoices.withSpaceHold(repeat, SpaceHoldAction.CURSOR).cursorGesture)
    }

    /** 合成一个选择的几对不再产生锁。 */
    @Test fun `merged pairs no longer lock each other`() {
        val everything = base.copy(uppercaseKeyLabels = true, chineseUppercaseKeyLabels = true)
        val merged = setOf(InputGestureLock.Option.UPPERCASE_KEY_LABELS, InputGestureLock.Option.CHINESE_UPPERCASE_KEY_LABELS)
        for (settings in listOf(base, everything)) {
            assertTrue(InputGestureLocks.of(settings).none { it.option in merged })
        }
    }

    @Test fun `keyboard top style reads the rounded top switch`() {
        assertEquals(KeyboardTopStyle.ROUNDED, KeyboardTopStyle.of(roundedTop = true))
        assertEquals(KeyboardTopStyle.SQUARE, KeyboardTopStyle.of(roundedTop = false))
        for (style in KeyboardTopStyle.entries) {
            assertEquals(style, KeyboardTopStyle.of(style.roundedTop))
        }
    }
}
