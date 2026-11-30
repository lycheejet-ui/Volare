package com.kingzcheung.xime.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingCandidateCommitRecoveryTest {

    @Test
    fun pendingCommitExpiresAcrossEditorSessionSwitch() {
        val owner = InputCommandOwner(10L, 1001L) {}
        val pending = PendingCandidateCommit(
            owner = owner,
            text = "测试上屏",
            t9 = false,
            createdAtUptimeMs = 5_000L,
            retryCount = 1,
        )
        assertFalse(pending.isExpiredFor(currentSessionId = 1001L, nowUptimeMs = 5_400L))
        assertTrue(pending.isExpiredFor(currentSessionId = 1002L, nowUptimeMs = 5_400L))
    }

    @Test
    fun pendingCommitExpiresAfterMaxAgePreventingPermanentDeadlock() {
        val owner = InputCommandOwner(10L, 1001L) {}
        val pending = PendingCandidateCommit(
            owner = owner,
            text = "太过",
            t9 = false,
            createdAtUptimeMs = 1_000L,
            retryCount = 1,
        )
        assertFalse(pending.isExpiredFor(currentSessionId = 1001L, nowUptimeMs = 2_499L))
        assertTrue(pending.isExpiredFor(currentSessionId = 1001L, nowUptimeMs = 2_501L))
        assertEquals(1_500L, PendingCandidateCommit.MAX_AGE_MS)
    }
}
