package com.kingzcheung.xime.keyboard

import android.app.Application
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.ui.keyboard.KeyPressOrder
import com.kingzcheung.xime.ui.keyboard.mapOuterTouchToKeycap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.exp
import kotlin.math.ln

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class SpatialTouchModelPhase1_5ValidationTest {

    @Before
    fun setUp() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        VolareTouchSession.clear()
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        VolareTouchSession.clear()
    }

    private fun buildQwertyRects(keyW: Float, keyH: Float, gapX: Float = 12f, gapY: Float = 16f): Map<Char, LetterKeyRect> {
        val px = keyW + gapX
        val py = keyH + gapY
        val rows = listOf(
            Triple("qwertyuiop", 6f, 0f),
            Triple("asdfghjkl", 6f + px * 0.5f, py),
            Triple("zxcvbnm", 6f + px * 1.5f, py * 2f),
        )
        val out = linkedMapOf<Char, LetterKeyRect>()
        for ((letters, x0, y0) in rows) {
            letters.forEachIndexed { c, ch ->
                out[ch] = LetterKeyRect(x0 + c * px, y0, keyW, keyH)
            }
        }
        return out
    }

    private fun full26KeyDistribution(
        rects: Map<Char, LetterKeyRect>,
        touchX: Float,
        touchY: Float,
        cfg: TouchProbabilityModel.SpatialModelConfig,
    ): Pair<Double, Double> {
        // Returns (fullEntropyH26, top5CapturedMass)
        val minY = rects.values.minOf { it.y + it.height * 0.5f }
        val maxY = rects.values.maxOf { it.y + it.height * 0.5f }
        val spanY = (maxY - minY).coerceAtLeast(1f)
        val refSx = cfg.rowSigmaScaleX[1]
        val refSy = cfg.rowSigmaScaleY[1]
        val rowFallback = mapOf(
            'q' to 0, 'w' to 0, 'e' to 0, 'r' to 0, 't' to 0, 'y' to 0, 'u' to 0, 'i' to 0, 'o' to 0, 'p' to 0,
            'a' to 1, 's' to 1, 'd' to 1, 'f' to 1, 'g' to 1, 'h' to 1, 'j' to 1, 'k' to 1, 'l' to 1,
            'z' to 2, 'x' to 2, 'c' to 2, 'v' to 2, 'b' to 2, 'n' to 2, 'm' to 2,
        )
        val scores = rects.map { (ch, rect) ->
            val rel = ((rect.y + rect.height * 0.5f) - minY) / spanY
            val row = when {
                spanY <= 1f -> rowFallback.getValue(ch)
                rel < 1f / 3f -> 0
                rel < 2f / 3f -> 1
                else -> 2
            }
            val sx = rect.width * cfg.rowSigmaScaleX[row]
            val sy = rect.height * cfg.rowSigmaScaleY[row]
            val cy = rect.y + rect.height * (0.5 + cfg.rowCenterBiasY[row])
            val dx = (touchX - (rect.x + rect.width * 0.5)) / sx
            val dy = (touchY - cy) / sy
            val pen = ln((cfg.rowSigmaScaleX[row] * cfg.rowSigmaScaleY[row]) / (refSx * refSy))
            ch to (-0.5 * (dx * dx + dy * dy) - pen)
        }.sortedByDescending { it.second }
        val m = scores.first().second
        val exps = scores.map { exp(it.second - m) }
        val sum = exps.sum()
        var h26 = 0.0
        for (e in exps) {
            val p = e / sum
            if (p > 1e-12) h26 -= p * ln(p)
        }
        val top5Mass = exps.take(5).sum() / sum
        return h26 to top5Mass
    }

    @Test
    fun check1And2_topKTruncationEntropyVsFull26AndResidualOtherMass() {
        val rects = buildQwertyRects(96f, 132f)
        val cfg = TouchProbabilityModel.SpatialModelConfig.CALIBRATED_V1
        val rq = rects.getValue('q')
        val rt = rects.getValue('t')
        val rb = rects.getValue('b')

        val scenarios = listOf(
            "center" to Pair(rq.x + rq.width * 0.5f, rq.y + rq.height * 0.5f),
            "boundary_2key" to Pair(rq.x + rq.width * 1.02f, rq.y + rq.height * 0.5f),
            "quad_4way" to Pair(rt.x + rt.width + 6f, rt.y + rt.height + 8f),
            "outlier_gutter" to Pair(rb.x + rb.width * 0.5f, rb.y + rb.height * 1.45f),
        )
        for ((name, pt) in scenarios) {
            val obs = TouchProbabilityModel.scoreTouch('t', pt.first, pt.second, rects, cfg.topK, config = cfg)
            val (h26, top5Mass) = full26KeyDistribution(rects, pt.first, pt.second, cfg)
            val residualMass = 1.0 - top5Mass
            println(
                String.format(
                    java.util.Locale.US,
                    "SPATIAL_ENTROPY_CHECK scenario=%s H_top5=%.4f H26=%.4f residual_other_mass=%.6f",
                    name, obs.entropy, h26, residualMass,
                )
            )
            assertTrue("$name residual tail $residualMass should be finite in [0, 1]", residualMass in 0.0..1.0)
            if (name == "center") {
                assertTrue("Center tap top-5 captures >99.5% probability mass (residual=$residualMass)", residualMass < 0.005)
                // Clamping minCandidateLogRatio=-6.5 lifts rank 4-5 keys slightly at center, keeping difference small (<0.03)
                assertTrue(kotlin.math.abs(obs.entropy - h26) < 0.03)
            } else {
                // On ambiguous boundaries/intersections/outliers, Top-K truncation underestimates H26
                assertTrue("$name entropy top5 (${obs.entropy}) <= H26 ($h26) + 0.02", obs.entropy <= h26 + 0.02)
            }
        }
    }

    @Test
    fun check3_noDoubleWeightingAndLlrContract() {
        val rects = buildQwertyRects(96f, 132f)
        val rq = rects.getValue('q')
        val obs = TouchProbabilityModel.scoreTouch('q', rq.x + rq.width * 0.98f, rq.y + rq.height * 0.5f, rects)
        // Best candidate has LLR = 0.0; remaining candidates <= 0.0; C++ decoder multiplies LLR by single config_.touch_weight.
        assertEquals(0.0, obs.candidates.first().logLikelihood, 1e-6)
        assertTrue(obs.candidates.all { it.logLikelihood <= 1e-9 })
        // Kotlin XiaoheCorrectionEngine does NOT re-add spatial logLikelihood on top of C++ totalScore.
        val parsed = XiaoheCorrectionEngine.parseNativeOutput(
            1L, "qi", "META\t100\t0\t1\t20\nCAND\t气\tqi\tqi\tsub_init:w->q\t-4.0\t-0.3\t-3.7\t1\t1\t0"
        )!!
        assertEquals(-4.0, parsed.candidates.first().totalScore, 1e-6)
    }

    @Test
    fun check4_dynamicHeightRowClassificationStability() {
        val heights = listOf(84f, 96f, 132f, 188f, 220f)
        for (h in heights) {
            val rects = buildQwertyRects(keyW = 96f, keyH = h)
            // Tap near bottom-row 'c' with calibrated rowCenterBiasY = +0.04 on row 2
            val rc = rects.getValue('c')
            val obs = TouchProbabilityModel.scoreTouch('c', rc.x + rc.width * 0.5f, rc.y + rc.height * 0.54f, rects)
            assertEquals("Row 2 sweet-spot should hold for keyH=$h", 'c', obs.candidates.first().key)
            val ra = rects.getValue('a')
            val obsA = TouchProbabilityModel.scoreTouch('a', ra.x + ra.width * 0.5f, ra.y + ra.height * 0.5f, rects)
            assertEquals("Row 1 center should hold for keyH=$h", 'a', obsA.candidates.first().key)
        }
    }

    @Test
    fun check5_edgeContentPaddingEquivalenceWithLetterGeometry() {
        // Key outer = 132x140, left padding = 24, right padding = 12 -> inner keycap = 96x140 placed at (24, 0).
        val mapped = mapOuterTouchToKeycap(
            outerX = 72f, // outer x=72 is inner keycap center (24 + 96/2 = 72)
            outerY = 70f,
            outerW = 132f,
            outerH = 140f,
            padLeftPx = 24f,
            padTopPx = 0f,
            padRightPx = 12f,
            padBottomPx = 0f,
        )
        assertEquals(96f, mapped.widthPx, 1e-4f)
        assertEquals(140f, mapped.heightPx, 1e-4f)
        assertEquals(48f, mapped.localX, 1e-4f)
        assertEquals(70f, mapped.localY, 1e-4f)
    }

    @Test
    fun check6And8_touchLifecycleAndMultiPostureSanity() {
        val portrait = buildQwertyRects(96f, 132f)
        VolareTouchSession.updateRects(portrait)
        val rE = portrait.getValue('e')
        VolareTouchSession.recordKeyTap(
            typedKey = 'e',
            localX = rE.width * 0.5f,
            localY = rE.height * 0.5f,
            keyWidthPx = rE.width,
            keyHeightPx = rE.height,
            posture = InputPosture.PORTRAIT_TWO_HAND,
            downUptimeMs = 5000L,
        )
        // Switching geometry mid-session keeps normalized relDx=0, relDy=0 intact on sample even before next rect update
        val sBefore = VolareTouchSession.snapshotSamples().single()
        assertEquals(0.0, sBefore.relDx, 1e-4)

        // All postures produce valid centered key probabilities
        val landscape = buildQwertyRects(145f, 92f)
        val adaptation = TouchAdaptationModel()
        for (posture in listOf(
            InputPosture.PORTRAIT_TWO_HAND,
            InputPosture.PORTRAIT_ONE_HAND_LEFT,
            InputPosture.PORTRAIT_ONE_HAND_RIGHT,
            InputPosture.LANDSCAPE,
        )) {
            val useRects = if (posture == InputPosture.LANDSCAPE) landscape else portrait
            val rq = useRects.getValue('q')
            val obs = TouchProbabilityModel.scoreTouchAdapted(
                typedKey = 'q',
                touchX = rq.x + rq.width * 0.5f,
                touchY = rq.y + rq.height * 0.5f,
                rects = useRects,
                posture = posture,
                adaptation = adaptation,
                mode = PersonalizationMode.SHADOW_ONLY,
            )
            assertEquals('q', obs.candidates.first().key)
            assertTrue(obs.candidates.first().posterior > 0.70)
        }
    }

    @Test
    fun check7_keyPressOrderOverlapLifecycleReturnsHeldCountToZero() {
        val baseHeld = KeyPressOrder.heldCount
        var settledFirst = false
        val p1 = KeyPressOrder.begin { settledFirst = true }
        assertEquals(baseHeld + 1, KeyPressOrder.heldCount)
        val p2 = KeyPressOrder.begin { }
        assertEquals(baseHeld + 2, KeyPressOrder.heldCount)
        // Finger 2 lifts first -> settleOlderThan settles p1 first while both are held
        KeyPressOrder.settleOlderThan(p2)
        assertTrue(settledFirst)
        KeyPressOrder.end(p2)
        KeyPressOrder.end(p1)
        assertEquals(baseHeld, KeyPressOrder.heldCount)
        assertEquals(0, KeyPressOrder.pendingCount)
    }
}
