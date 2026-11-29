package com.kingzcheung.xime.clipboard

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TransientOtpStoreTest {
    private var now = 1_000_000L

    @Before fun setUp() {
        now = 1_000_000L
        TransientOtpStore.clock = { now }
        TransientOtpStore.clear()
    }

    @After fun tearDown() {
        TransientOtpStore.clear()
        TransientOtpStore.clock = System::currentTimeMillis
    }

    @Test fun offerAcceptsValidOtpAndRejectsNonCodes() {
        assertFalse(TransientOtpStore.offer("123"))
        assertFalse(TransientOtpStore.offer("abcdef"))
        assertNull(TransientOtpStore.activeCode())

        assertTrue(TransientOtpStore.offer("482910"))
        assertEquals("482910", TransientOtpStore.activeCode()?.text)
        assertEquals("482910", TransientOtpStore.activeSuggestion()?.text)
    }

    @Test fun suggestionWindowAndTenMinuteTtlExpireCleanly() {
        assertTrue(TransientOtpStore.offer("918273"))

        now += TransientOtpStore.OTP_SUGGESTION_MS - 1
        assertEquals("918273", TransientOtpStore.activeSuggestion()?.text)

        now += 2
        assertNull(TransientOtpStore.activeSuggestion())
        assertEquals("918273", TransientOtpStore.activeCode()?.text)

        now = 1_000_000L + TransientOtpStore.OTP_TTL_MS
        assertNull(TransientOtpStore.activeCode())
        assertNull(TransientOtpStore.code.value)
    }

    @Test fun clearIfMatchesAndDismissClearStore() {
        TransientOtpStore.offer("123456")
        TransientOtpStore.clearIfMatches("654321")
        assertEquals("123456", TransientOtpStore.activeCode()?.text)

        TransientOtpStore.clearIfMatches("123456")
        assertNull(TransientOtpStore.activeCode())

        TransientOtpStore.offer("778899")
        TransientOtpStore.dismiss()
        assertNull(TransientOtpStore.activeCode())
    }
}
