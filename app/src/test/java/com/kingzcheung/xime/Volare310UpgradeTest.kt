package com.kingzcheung.xime

import com.kingzcheung.xime.archive.LanguageArchiveProfileAnalyzer
import com.kingzcheung.xime.archive.LanguageSession
import com.kingzcheung.xime.archive.SessionLanguageProfile
import com.kingzcheung.xime.archive.SessionLengthBucket
import com.kingzcheung.xime.archive.SessionReconstructionStatus
import com.kingzcheung.xime.feedback.CorrectionCaseStatus
import com.kingzcheung.xime.feedback.CorrectionCaseStore
import com.kingzcheung.xime.feedback.CorrectionFeedbackCase
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.shouldSkipXiaoheFastPath
import com.kingzcheung.xime.settings.DynamicPhraseVariables
import com.kingzcheung.xime.stats.TypingStatsData
import com.kingzcheung.xime.stats.TypingStatsData.Day
import com.kingzcheung.xime.touch.TouchGeometryDisplay
import com.kingzcheung.xime.touch.TouchOrientationClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Calendar
import java.util.TimeZone

class Volare310UpgradeTest {

    @Test
    fun typingStatsDualMetricsAndLegacyCompat() {
        // 1. Legacy 11-column encoded stats decodes cleanly with zero fabricated dual metrics
        val legacyText = """
            v=1
            total=500,10,1200,80,200,160,30,12,60000,100,450
            hours=0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0,0
            sources=0,100,400,0,0,0,0
            fixes=5,3,2,2
            pairs=
            best=120,500,20400
            d20400=500,10,1200,80,200,160,30,12,60000,100,450
        """.trimIndent()
        val decoded = TypingStatsData.decode(legacyText)
        assertEquals(500L, decoded.total[Day.CHARS])
        assertEquals(200L, decoded.total[Day.PICKS])
        assertEquals(160L, decoded.total[Day.FIRST_PICKS])
        assertEquals(0.8, decoded.firstPickRate()!!, 1e-6)
        assertEquals(0L, decoded.total[Day.COMPOSITIONS])
        assertEquals(0L, decoded.total[Day.SEGMENTS])
        assertEquals(0L, decoded.lastUpdatedMs)
        assertEquals(0, decoded.dualMetricStartDay)
        assertTrue(decoded.oneShotFirstPickStat().isInsufficient)
        assertNull(decoded.oneShotFirstPickStat().rate)

        // 2. Dual metrics + freshness round-trip encode/decode
        decoded.dualMetricStartDay = 20401
        decoded.lastUpdatedMs = 1_765_000_000_000L
        decoded.add(20401, Day.COMPOSITIONS, 20)
        decoded.add(20401, Day.ONE_SHOT_FIRST_PICKS, 17)
        decoded.add(20401, Day.UNKNOWN_COMPOSITIONS, 2)
        decoded.add(20401, Day.SEGMENTS, 25)
        decoded.add(20401, Day.SEGMENT_FIRST_PICKS, 20)
        decoded.add(20401, Day.UNKNOWN_SEGMENTS, 1)

        val roundTrip = TypingStatsData.decode(decoded.encode())
        assertEquals(1_765_000_000_000L, roundTrip.lastUpdatedMs)
        assertEquals(20401, roundTrip.dualMetricStartDay)
        val oneShot = roundTrip.oneShotFirstPickStat()
        assertEquals(17L, oneShot.numerator)
        assertEquals(20L, oneShot.denominator)
        assertEquals(2L, oneShot.unknown)
        assertEquals(0.85, oneShot.rate!!, 1e-6)

        val seg = roundTrip.segmentFirstPickStat()
        assertEquals(20L, seg.numerator)
        assertEquals(25L, seg.denominator)
        assertEquals(1L, seg.unknown)
        assertEquals(0.80, seg.rate!!, 1e-6)

        val series = roundTrip.dailySegmentFirstPickSeries(today = 20401, count = 7)
        assertEquals(7, series.size)
        assertEquals(0.80, series.last().rate!!, 1e-6)
    }

    @Test
    fun dynamicPhraseVariablesDateLunarLeapMonthAndTimezone() {
        // Ordinary phrase without placeholders returns identical string
        assertEquals("你好世界", DynamicPhraseVariables.expand("你好世界"))
        assertEquals("plain {unknown} text", DynamicPhraseVariables.expand("plain {unknown} text"))

        // Timezone boundary: 2026-12-13 17:30 UTC -> 2026-12-14 01:30 Asia/Shanghai
        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(2026, Calendar.DECEMBER, 13, 17, 30, 0)
        }
        val utcMs = utcCal.timeInMillis
        assertEquals("2026-12-13", DynamicPhraseVariables.expand("{date}", utcMs, TimeZone.getTimeZone("UTC")))
        assertEquals("2026-12-14", DynamicPhraseVariables.expand("{date}", utcMs, TimeZone.getTimeZone("Asia/Shanghai")))
        assertEquals("2026年12月14日", DynamicPhraseVariables.expand("{date:yyyy年M月d日}", utcMs, TimeZone.getTimeZone("Asia/Shanghai")))

        // Lunar leap month: 2025-07-25 is 乙巳年闰六月初一
        val leap = DynamicPhraseVariables.solarToLunar(2025, 7, 25)
        assertNotNull(leap)
        assertTrue(leap!!.isLeapMonth)
        assertEquals(6, leap.month)
        assertEquals(1, leap.day)
        assertEquals("乙巳年闰六月初一", leap.formatChinese())

        // Cross-year Spring Festival: 2026-02-17 is 丙午年正月初一
        val cny = DynamicPhraseVariables.solarToLunar(2026, 2, 17)
        assertNotNull(cny)
        assertFalse(cny!!.isLeapMonth)
        assertEquals(2026, cny.year)
        assertEquals(1, cny.month)
        assertEquals(1, cny.day)
        assertEquals("丙午年正月初一", cny.formatChinese())
    }

    @Test
    fun languageArchiveProfileMetrics() {
        val sessions = listOf(
            LanguageSession("s1", "2026-12-12", "10:00", "10:01", SessionReconstructionStatus.CONTIGUOUS, 1, 0, 0, 5, 5, 0, SessionLengthBucket.SHORT, SessionLanguageProfile.CHINESE, false, "今天天气真好！", emptyList()),
            LanguageSession("s2", "2026-12-12", "10:05", "10:06", SessionReconstructionStatus.EDITED, 2, 0, 0, 20, 12, 2, SessionLengthBucket.MEDIUM, SessionLanguageProfile.MIXED, false, "测试 Volare Android 输入法？", emptyList()),
            LanguageSession("s3", "2026-12-13", "11:00", "11:05", SessionReconstructionStatus.CONTIGUOUS, 5, 0, 0, 75, 70, 0, SessionLengthBucket.LONG, SessionLanguageProfile.CHINESE, false, "这是一段超过六十个字的长会话记录用于验证长会话占比和平均字数统计是否完全准确无误。", emptyList()),
            LanguageSession("s4", "2026-12-13", "11:10", "11:10", SessionReconstructionStatus.CONTIGUOUS, 0, 0, 0, 0, 0, 0, SessionLengthBucket.SHORT, SessionLanguageProfile.OTHER, false, "", emptyList()),
        )
        val profile = LanguageArchiveProfileAnalyzer.compute(sessions)
        assertEquals(3, profile.validSessionCount)
        assertEquals(1, profile.emptySkippedCount)
        assertEquals(100, profile.totalChars)
        assertEquals(100.0 / 3.0, profile.avgSessionChars, 1e-4)
        assertEquals(1, profile.shortCount)
        assertEquals(1, profile.mediumCount)
        assertEquals(1, profile.longCount)
        assertEquals(1.0 / 3.0, profile.longSessionRatio, 1e-4)
        assertEquals(1.0 / 3.0, profile.mixedLanguageRatio, 1e-4)
        assertEquals(1, profile.incompleteSessionCount)
        assertEquals(1.0 / 3.0, profile.questionEndingRatio, 1e-4)
        assertEquals(1.0 / 3.0, profile.exclamationEndingRatio, 1e-4)
        assertEquals(1.0 / 3.0, profile.periodEndingRatio, 1e-4)
        assertEquals(listOf("2026-12-12" to 2, "2026-12-13" to 1), profile.dailySessionCounts)
    }

    @Test
    fun touchGeometryDisplayHumanReadableDp() {
        assertEquals(
            TouchOrientationClass.PORTRAIT_STANDARD,
            TouchGeometryDisplay.parseOrientation("qwerty|PORTRAIT_STANDARD|360x240|abcd1234"),
        )
        val label = TouchGeometryDisplay.formatHumanReadable("qwerty|PORTRAIT_ONE_HAND_LEFT|304x224|1234", null)
        assertTrue(label.contains("单手左侧"))
        assertTrue(label.contains("304 × 224 px"))
        assertFalse(label.contains("pt"))
    }

    @Test
    fun correctionCaseStoreCrudAndExport() {
        val dir = Files.createTempDirectory("volare_ccl_test").toFile()
        try {
            val store = CorrectionCaseStore(dir)
            val c1 = CorrectionFeedbackCase(
                id = "case-1",
                createdAtMs = 1000L,
                rawInput = "nihc",
                displayedCandidates = listOf("你从", "你好"),
                chosenCandidate = "你从",
                expectedText = "",
                inputMode = "小鹤双拼",
            )
            assertEquals(CorrectionCaseStatus.PENDING_EXPECTED, c1.status)
            store.addCase(c1)
            assertEquals(1, store.loadAll().size)

            val updated = store.updateExpectedText("case-1", "你好", "按偏了")
            assertEquals(CorrectionCaseStatus.MARKED, updated.first().status)
            assertEquals("你好", updated.first().expectedText)

            val jsonl = store.exportJsonl()
            assertTrue(jsonl.contains("\"raw_input\":\"nihc\""))
            assertTrue(jsonl.contains("\"expected_text\":\"你好\""))

            store.deleteCase("case-1")
            assertTrue(store.loadAll().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun u5FastPathPolicyAndCorrectedTagsChain() {
        fun sample(key: Char, dx: Double, dy: Double) = VolareTouchSession.RawTouchSample(
            typedKey = key,
            touchX = 50f,
            touchY = 60f,
            relDx = dx,
            relDy = dy,
            posture = InputPosture.entries.first(),
        )

        // 1. Clean exact input with slight offset -> skips U4 fast-path
        assertTrue(
            shouldSkipXiaoheFastPath(
                fuzzyOff = true,
                rawSamples = listOf(sample('n', 0.05, 0.04), sample('i', 0.18, 0.10)),
                preeditText = "ni",
                inputText = "ni",
            ),
        )
        // 2. Medium/large touch offset (neighbor slip) -> enters U4
        assertFalse(
            shouldSkipXiaoheFastPath(
                fuzzyOff = true,
                rawSamples = listOf(sample('n', 0.05, 0.04), sample('o', 0.28, 0.05)),
                preeditText = "no",
                inputText = "no",
            ),
        )
        assertFalse(
            shouldSkipXiaoheFastPath(
                fuzzyOff = true,
                rawSamples = listOf(sample('w', 0.42, 0.10), sample('o', 0.02, 0.01)),
                preeditText = "wo",
                inputText = "wo",
            ),
        )
        // 3. No touch samples + clean full syllable match -> skips U4
        assertTrue(
            shouldSkipXiaoheFastPath(
                fuzzyOff = true,
                rawSamples = emptyList(),
                preeditText = "ni hao",
                inputText = "nihk",
            ),
        )
        // 4. No touch samples + incomplete syllable parse -> does NOT blindly skip U4!
        assertFalse(
            shouldSkipXiaoheFastPath(
                fuzzyOff = true,
                rawSamples = emptyList(),
                preeditText = "wp",
                inputText = "wpxyz",
            ),
        )
        // 5. Fuzzy enabled -> never skips U4
        assertFalse(
            shouldSkipXiaoheFastPath(
                fuzzyOff = false,
                rawSamples = emptyList(),
                preeditText = "ni",
                inputText = "ni",
            ),
        )
        // 6. CandidateState preserves xiaoheCorrectedTags independently from correctedCandidates
        val cs = CandidateState(
            correctedCandidates = mapOf("你好" to "nihc=ni hao"),
            xiaoheCorrectedTags = mapOf("你好" to "sub_init:c->o", "测试" to "extra_mid:n"),
        )
        assertEquals("extra_mid:n", cs.xiaoheCorrectedTags["测试"])
        assertNull(cs.correctedCandidates["测试"])
    }
}
