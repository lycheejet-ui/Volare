package com.kingzcheung.xime.data

import org.junit.Assert.assertEquals
import org.junit.Test

class ManualGreekSymbolPanelTest {
    @Test fun greekAlphabetFollowsMathematicalSymbolsInTheManualPanel() {
        val ids = SymbolData.categories.map { it.id }
        assertEquals(listOf("punctuationSymbols", "englishSymbols", "mathematicalSymbols", "greekAlphabet"), ids.take(4))
    }
}
