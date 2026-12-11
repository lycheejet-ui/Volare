package com.kingzcheung.xime.ui.theme

import org.junit.Assert.*
import org.junit.Test

class VisualStyleTest {
    @Test fun materialsNeverOverrideThemeOrBrightness() {
        val original = VisualStyles.current
        try {
            val expected = KeyboardThemes.getThemeById(KeyboardThemes.DEFAULT_THEME_ID)
            VisualStyle.entries.forEach { style ->
                VisualStyles.current = style
                assertNull(style.dark)
                assertEquals(expected, KeyboardThemes.getRenderingScheme(KeyboardThemes.DEFAULT_THEME_ID))
            }
        } finally { VisualStyles.current = original }
    }
    @Test fun storedStyleIdsRemainCompatible() {
        // 3.0 起只保留「原有外观」：旧 id 仍要能读进来，但一律落到 ORIGINAL。
        assertEquals(listOf("original"), VisualStyle.offered.map { it.id })
        assertEquals(VisualStyle.ORIGINAL, VisualStyle.fromId("unknown"))
        listOf("original", "neon", "glass", "facet", "frost").forEach { id ->
            assertEquals(id, VisualStyle.ORIGINAL, VisualStyle.fromId(id))
        }
        assertEquals(VisualStyle.ORIGINAL, VisualStyle.fromId(null))
    }
    /** 11-03：流光玻璃、毛玻璃和真玻璃重复，列表只留三种；选过的人按原有外观画，存的值不动。 */
    @Test fun fakeGlassStylesAreNoLongerOfferedAndDrawAsOriginal() {
        // 霓光描边、柔光折面也一起下线，只留 ORIGINAL。
        assertEquals(listOf(VisualStyle.ORIGINAL), VisualStyle.offered)
        VisualStyle.entries.forEach { style ->
            assertEquals(style.name, VisualStyle.ORIGINAL, VisualStyle.forKeyboard(style))
        }
    }
}
