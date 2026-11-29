package com.kingzcheung.xime.ui.settings

import com.kingzcheung.xime.ui.keyboard.NineGridFrame
import com.kingzcheung.xime.ui.keyboard.SideSymbolTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class SideSymbolPagesTest {
    @Test fun remainingSideSymbolPagesKeepTheirLabels() {
        val pages = SideSymbolTarget.entries.filter { sideSymbolPage(it) == it }
        assertEquals(SideSymbolTarget.entries.toList(), pages)
        assertEquals("笔画侧栏", sideSymbolPageLabel(SideSymbolTarget.STROKE))
    }

    @Test fun framesMatchTheKeyboards() {
        // 九键、笔画最下一排正好是主键区宽。
        assertEquals(NineGridFrame.MAIN,
            NineGridFrame.BOTTOM_MODE + NineGridFrame.BOTTOM_SPACE + NineGridFrame.BOTTOM_LANGUAGE, 1e-4f)
    }
}
