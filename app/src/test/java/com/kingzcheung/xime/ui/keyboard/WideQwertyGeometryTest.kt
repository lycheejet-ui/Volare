package com.kingzcheung.xime.ui.keyboard

import org.junit.Assert.*
import org.junit.Test

class WideQwertyGeometryTest {
    private val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { it.map(Char::toString) }
    private val target = CALIBRATED_QWERTY_REFERENCE_CELL_DP

    @Test fun aDensityChangeKeepsTheSamePhysicalRowOffsets() {
        val physical = 15f
        var last: Pair<Float, Float>? = null
        for (density in listOf(1f, 1.875f, 3f)) {
            val metrics = KeyboardPhysicalMetrics.from(density, 266.471f)!!
            val cell = metrics.dpFromMillimeters(physical.toDouble())
            val geometry = standardLetterRowGeometry(rows, cell, false, false)!!
            val values = metrics.millimetersFromDp(geometry.middleRowInsetDp) to
                metrics.millimetersFromDp(geometry.outerKeyWeight * cell)
            last?.let { assertEquals(it.first, values.first, .001f); assertEquals(it.second, values.second, .001f) }
            last = values
        }
    }
}
