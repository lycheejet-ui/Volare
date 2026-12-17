package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.viewmodel.KeyboardShiftState
import com.kingzcheung.xime.viewmodel.ShiftMode
import org.junit.Assert.assertEquals
import org.junit.Test

class ShiftTapLocksTest {
    @Test fun singleTapCapitalizesOneCharacter() {
        val shift = KeyboardShiftState()
        shift.singleTap()
        assertEquals(ShiftMode.SINGLE, shift.mode.value)
        shift.onCharacterTyped()
        assertEquals(ShiftMode.OFF, shift.mode.value)
    }

    /** 键盘把 shift_caps 交给 doubleTap：双击锁定，打字不掉，再双击回小写。 */
    @Test fun `one tap locks, typing keeps it, next tap unlocks`() {
        val shift = KeyboardShiftState()
        shift.doubleTap()
        assertEquals(ShiftMode.CAPS, shift.mode.value)
        repeat(3) { shift.onCharacterTyped() }
        assertEquals(ShiftMode.CAPS, shift.mode.value)
        shift.doubleTap()
        assertEquals(ShiftMode.OFF, shift.mode.value)
        // 句首自动大写（单次大写）时点一下也是锁定。
        shift.setShifted(true)
        assertEquals(ShiftMode.SINGLE, shift.mode.value)
        shift.doubleTap()
        assertEquals(ShiftMode.CAPS, shift.mode.value)
    }
}
