package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.*
import org.junit.Test

class KeyboardAspectGeometryTest {
    private val letters = KeyboardAspectLimits.Letters

    @Test fun wideTabletIsNarrowedAndCenteredWithoutChangingHeight() {
        val size = protectKeyboardSize(1493, 1493, 366, 230, letters)
        assertEquals(750, size.width)
        assertEquals(366, size.height)
        assertEquals(0, size.offsetX)
    }

    @Test fun narrowSavedKeyboardWidensBeforeLosingHeight() {
        val size = protectKeyboardSize(934, 360, 500, -180, letters)
        assertEquals(621, size.width)
        assertEquals(500, size.height)
        assertEquals(0, size.offsetX)
    }

    @Test fun narrowWindowLowersKeyboardWhenWideningIsImpossible() {
        val size = protectKeyboardSize(280, 400, 600, 20, letters)
        assertEquals(280, size.width)
        assertEquals(252, size.height)
        assertEquals(0, size.offsetX)
    }

    @Test fun ordinaryPhoneAndValidManualPositionArePreserved() {
        assertEquals(ProtectedKeyboardSize(360, 280, 0), protectKeyboardSize(360, 360, 280, 0, letters))
        assertEquals(ProtectedKeyboardSize(600, 350, -210), protectKeyboardSize(1200, 600, 350, -210, letters))
    }

    @Test fun confirmedCustomProportionsArePreservedOutsidePreferredRange() {
        val custom = protectKeyboardSize(1600, 1000, 350, 80, letters, customSize = true)
        assertEquals(ProtectedKeyboardSize(1000, 350, 80), custom)
        assertTrue(protectKeyboardSize(1600, 1000, 350, 80, letters).width < custom.width)
        val extreme = protectKeyboardSize(2000, 1900, 250, 0, letters, customSize = true)
        assertEquals(1900, extreme.width)
    }

    @Test fun windowAndSavedSizeMatrixIsBoundedAndIdempotent() {
        // Phone, narrow multi-window, unfolded square, portrait/landscape tablet and desktop window.
        for (limits in listOf(letters, KeyboardAspectLimits.Keypad))
            for (available in listOf(180, 280, 360, 600, 720, 934, 1493, 2200))
                for (width in listOf(200, 360, 700, 1493, 3000))
                    for (height in listOf(160, 228, 280, 400, 650, 1000)) {
                        val size = protectKeyboardSize(available, width, height, 5000, limits)
                        assertTrue(size.width in 1..available)
                        assertTrue(size.height in 1..height)
                        assertTrue(kotlin.math.abs(size.offsetX) <= (available - size.width) / 2)
                        assertTrue(size.width >= limits.minWidth(size.height.toFloat()) - 1f)
                        assertTrue(size.width <= limits.maxWidth(size.height.toFloat()) + 1f)
                        assertEquals(size, protectKeyboardSize(available, size.width, size.height, size.offsetX, limits))
                    }
    }

    @Test fun rotationUsesWindowNotOrientationSpecificAspectAndDoesNotAlterPreferences() {
        val savedWidth = 1000
        val savedHeight = 450
        val wide = protectKeyboardSize(1493, savedWidth, savedHeight, 0, letters)
        val portrait = protectKeyboardSize(934, savedWidth, savedHeight, 0, letters)
        assertEquals(wide.height, portrait.height)
        assertEquals(wide, protectKeyboardSize(1493, savedWidth, savedHeight, 0, letters))
        assertEquals(1000, savedWidth)
        assertEquals(450, savedHeight)
    }
}
