package com.kingzcheung.xime.touch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.settings.IncognitoState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = android.app.Application::class)
class TouchCoordinateAndRecordingTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        TouchModelStore.cipherOverrideForTest = TouchModelStore.createInMemoryAesGcmCipherForTest()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        PersonalTouchRecorder.resetForTest(context)
    }

    @After
    fun tearDown() {
        PersonalTouchRecorder.resetForTest(context)
        TouchModelStore.cipherOverrideForTest = null
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
    }

    @Test
    fun `coordinate normalizer scales consistently across screen resolutions and rejects invalid coords`() {
        val rects1080 = buildStandardQwertyRects(keyWidth = 100f, keyHeight = 140f)
        val rects720 = buildStandardQwertyRects(keyWidth = 68f, keyHeight = 95f)
        val geom1080 = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects1080)!!
        val geom720 = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects720)!!

        assertNotEquals(geom1080.fingerprint, geom720.fingerprint)

        val tRect1080 = rects1080.getValue('t')
        val tRect720 = rects720.getValue('t')

        val out1080 = TouchCoordinateNormalizer.normalize(
            keyChar = 'T',
            keyLocalX = tRect1080.width * 0.72f,
            keyLocalY = tRect1080.height * 0.68f,
            geometry = geom1080,
            pointerCount = 1,
            pointerId = 1L,
            monotonicSeq = 1L,
            timestampMs = 100L,
        ) as TouchNormalizationOutcome.Valid

        val out720 = TouchCoordinateNormalizer.normalize(
            keyChar = 't',
            keyLocalX = tRect720.width * 0.72f,
            keyLocalY = tRect720.height * 0.68f,
            geometry = geom720,
            pointerCount = 1,
            pointerId = 1L,
            monotonicSeq = 1L,
            timestampMs = 100L,
        ) as TouchNormalizationOutcome.Valid

        assertEquals(0.72, out1080.sample.normalizedX, 1e-3)
        assertEquals(0.68, out1080.sample.normalizedY, 1e-3)
        assertEquals(out1080.sample.normalizedX, out720.sample.normalizedX, 1e-3)
        assertEquals(out1080.sample.normalizedY, out720.sample.normalizedY, 1e-3)

        val multiTouch = TouchCoordinateNormalizer.normalize(
            keyChar = 't',
            keyLocalX = 50f,
            keyLocalY = 70f,
            geometry = geom1080,
            pointerCount = 2,
            pointerId = 1L,
            monotonicSeq = 2L,
            timestampMs = 200L,
        ) as TouchNormalizationOutcome.Excluded
        assertEquals(TouchExclusionReason.MULTI_TOUCH, multiTouch.reason)

        val outOfBounds = TouchCoordinateNormalizer.normalize(
            keyChar = 't',
            keyLocalX = -90f,
            keyLocalY = 70f,
            geometry = geom1080,
            pointerCount = 1,
            pointerId = 1L,
            monotonicSeq = 3L,
            timestampMs = 300L,
        ) as TouchNormalizationOutcome.Excluded
        assertEquals(TouchExclusionReason.OUT_OF_RANGE, outOfBounds.reason)

        val nonAlpha = TouchCoordinateNormalizer.normalize(
            keyChar = '1',
            keyLocalX = 20f,
            keyLocalY = 20f,
            geometry = geom1080,
            pointerCount = 1,
            pointerId = 1L,
            monotonicSeq = 4L,
            timestampMs = 400L,
        ) as TouchNormalizationOutcome.Excluded
        assertEquals(TouchExclusionReason.NON_ALPHABETIC, nonAlpha.reason)
    }

    @Test
    fun `geometry fingerprint isolates portrait landscape split and one-hand layouts`() {
        val rects = buildStandardQwertyRects(keyWidth = 100f, keyHeight = 130f)
        val portrait = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects)!!
        val landscape = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.LANDSCAPE, rects)!!
        val split = TouchGeometrySnapshot.fromKeyRects("qwerty_split", TouchOrientationClass.PORTRAIT_STANDARD, rects)!!
        val oneHand = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_ONE_HAND_LEFT, rects)!!

        assertEquals(4, setOf(portrait.fingerprint, landscape.fingerprint, split.fingerprint, oneHand.fingerprint).size)
    }

    @Test
    fun `recording defaults OFF, respects start-pause-stop and blocks password or incognito editors`() {
        val rects = buildStandardQwertyRects(100f, 130f)
        PersonalTouchRecorder.updateGeometry(rects, "qwerty", TouchOrientationClass.PORTRAIT_STANDARD)

        // 默认采集与自适应全关
        assertEquals(TouchRecordingState.STOPPED, PersonalTouchRecorder.recordingState)
        assertFalse(PersonalTouchRecorder.shadowComparisonEnabled)
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)

        PersonalTouchRecorder.handleEligibleTap('t', 60f, 70f, 100f, 130f, pointerId = 1L, downUptimeMs = 10L, nowMs = 10L)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalEligibleVisualizationSamples)

        // 开启采集 + 密码敏感框阻断
        PersonalTouchRecorder.startRecording(context)
        PersonalTouchRecorder.setPrivacyBlocked(true)
        PersonalTouchRecorder.handleEligibleTap('t', 60f, 70f, 100f, 130f, pointerId = 2L, downUptimeMs = 20L, nowMs = 20L)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalEligibleVisualizationSamples)

        // 解除敏感框但开启无痕模式 -> 依然阻断
        PersonalTouchRecorder.setPrivacyBlocked(false)
        IncognitoState.manual = true
        PersonalTouchRecorder.handleEligibleTap('t', 60f, 70f, 100f, 130f, pointerId = 3L, downUptimeMs = 30L, nowMs = 30L)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalEligibleVisualizationSamples)

        // 正常场景采集并晋升
        IncognitoState.manual = false
        PersonalTouchRecorder.handleEligibleTap('t', 65f, 80f, 100f, 130f, pointerId = 4L, downUptimeMs = 40L, nowMs = 40L)
        // 相同 pointerId + downUptimeMs 去重
        PersonalTouchRecorder.handleEligibleTap('t', 65f, 80f, 100f, 130f, pointerId = 4L, downUptimeMs = 40L, nowMs = 41L)
        PersonalTouchRecorder.onCompositionCommitted()
        PersonalTouchRecorder.recomputeAndRefreshAsync(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(1, PersonalTouchRecorder.uiSummary.value.shadowProfile.keyOrNeutral('t').trustedSamples)

        // 暂停后不再采集
        PersonalTouchRecorder.pauseRecording(context)
        PersonalTouchRecorder.handleEligibleTap('t', 65f, 80f, 100f, 130f, pointerId = 5L, downUptimeMs = 50L, nowMs = 50L)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(1, PersonalTouchRecorder.uiSummary.value.shadowProfile.keyOrNeutral('t').trustedSamples)
    }

    @Test
    fun `classifier demotes deleted tap within 1200ms followed by nearby key to CORRECTION_RELATED`() {
        val rects = buildStandardQwertyRects(100f, 130f)
        val geom = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects)!!
        val classifier = TouchSampleClassifier()

        val firstTap = (TouchCoordinateNormalizer.normalize('y', 10f, 65f, geom, 1, 10L, 1L, 1_000L) as TouchNormalizationOutcome.Valid).sample
        classifier.onValidTap(firstTap, rects)
        classifier.onBackspace(nowMs = 1_400L)
        val correctedTap = (TouchCoordinateNormalizer.normalize('t', 85f, 65f, geom, 1, 11L, 2L, 1_800L) as TouchNormalizationOutcome.Valid).sample
        val res = classifier.onValidTap(correctedTap, rects)

        assertTrue(res.settledSamples.any { it.keyChar == 'y' && it.quality == TouchSampleQuality.CORRECTION_RELATED })
        assertTrue(res.settledSamples.any { it.keyChar == 't' && it.quality == TouchSampleQuality.PROVISIONAL })

        val committed = classifier.onCompositionCommitted()
        assertTrue(committed.any { it.keyChar == 't' && it.quality == TouchSampleQuality.TRUSTED })
    }

    companion object {
        fun buildStandardQwertyRects(keyWidth: Float, keyHeight: Float): Map<Char, LetterKeyRect> {
            val map = LinkedHashMap<Char, LetterKeyRect>(26)
            val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            val xOffsets = listOf(0f, keyWidth * 0.5f, keyWidth * 1.5f)
            rows.forEachIndexed { r, chars ->
                chars.forEachIndexed { c, ch ->
                    map[ch] = LetterKeyRect(
                        x = xOffsets[r] + c * keyWidth,
                        y = r * keyHeight,
                        width = keyWidth,
                        height = keyHeight,
                    )
                }
            }
            return map
        }
    }
}
