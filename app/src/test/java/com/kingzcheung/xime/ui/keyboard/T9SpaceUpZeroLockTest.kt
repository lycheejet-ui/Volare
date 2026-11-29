package com.kingzcheung.xime.ui.keyboard

import com.kingzcheung.xime.ui.settings.t9SpaceUpZeroSubtitle
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class T9SpaceUpZeroLockTest {
    @Test fun subtitleFollowsMergedZero() {
        assertTrue(t9SpaceUpZeroSubtitle(false).contains("→"))
        assertFalse(t9SpaceUpZeroSubtitle(true).contains("→"))
    }
}
