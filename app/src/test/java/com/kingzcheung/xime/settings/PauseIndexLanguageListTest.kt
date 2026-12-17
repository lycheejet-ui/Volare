package com.kingzcheung.xime.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pause-index schemas and retired auxiliary schemas remain hidden as internal dependencies. */
class PauseIndexLanguageListTest {
    @Test fun internalSchemasAreDependenciesAndDoNotBecomeInputModes() {
        for (base in listOf("double_pinyin_flypy", "double_pinyin_mspy", "double_pinyin", "double_pinyin_abc",
            DoublePinyinScheme.CUSTOM_PREFIX + "0".repeat(32))) {
            assertTrue(base, CyimeInputDefaults.isDependency(DoublePinyinScheme.pauseId(base)))
        }
        assertTrue(CyimeInputDefaults.isDependency("cyime_aux_flypy"))
        assertFalse(CyimeInputDefaults.isDependency("wanxiang"))
    }
}
