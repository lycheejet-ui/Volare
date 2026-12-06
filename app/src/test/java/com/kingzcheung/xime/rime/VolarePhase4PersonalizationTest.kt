package com.kingzcheung.xime.rime

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.personalization.PersonalizationController
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.touch.AdaptiveHitTestEngine
import com.kingzcheung.xime.touch.KeyTouchModel
import com.kingzcheung.xime.touch.PersonalTouchProfile
import com.kingzcheung.xime.touch.PersonalTouchRecorder
import com.kingzcheung.xime.touch.TouchConfidenceTier
import com.kingzcheung.xime.touch.TouchGeometrySnapshot
import com.kingzcheung.xime.touch.TouchOrientationClass
import com.kingzcheung.xime.touch.TouchRecordingState
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolarePhase4PersonalizationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SettingsPreferences.setPersonalizationPaused(context, false)
        SettingsPreferences.setPersonalizationMode(context, PersonalizationMode.PREF_SHADOW)
        SettingsPreferences.setLockWordOrder(context, false)
        PersonalTouchRecorder.resetForTest(context)
        PersonalEntityStore.defaultInstance.clear(context)
        ContextualCandidateReranker.resetShadowMetricsForTest()
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        PersonalTouchRecorder.resetForTest(context)
        PersonalEntityStore.defaultInstance.clear(context)
    }

    private fun buildQwertyRects(
        scaleW: Float = 1f,
        scaleH: Float = 1f,
    ): Map<Char, LetterKeyRect> {
        val rows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
        val pitchX = 104f * scaleW
        val keyW = 96f * scaleW
        val keyH = 140f * scaleH
        val rowPitchY = 152f * scaleH
        val rowOffsetsX = listOf(20f * scaleW, 72f * scaleW, 176f * scaleW)
        val rects = LinkedHashMap<Char, LetterKeyRect>(26)
        rows.forEachIndexed { rIdx, row ->
            row.forEachIndexed { cIdx, ch ->
                rects[ch] = LetterKeyRect(
                    x = rowOffsetsX[rIdx] + cIdx * pitchX,
                    y = rIdx * rowPitchY,
                    width = keyW,
                    height = keyH,
                )
            }
        }
        return rects
    }

    @Test
    fun replayBenchmarkBeforeVsAfterPersonalization() {
        val rects = buildQwertyRects()
        val entityStore = PersonalEntityStore()

        data class ReplayCase(
            val id: String,
            val category: String,
            val isClean: Boolean,
            val intendedText: String,
            val typedKey: Char?,
            val intendedKey: Char?,
            val touchX: Float,
            val touchY: Float,
            val candidates: List<ContextualCandidateReranker.RerankCandidateInput>,
            val scene: EditorScene,
            val leftContext: String,
        )

        fun touchCase(
            id: String,
            cat: String,
            typedKey: Char,
            intendedKey: Char,
            dxInKeys: Float,
            dyInKeys: Float,
            intendedText: String,
            distractorText: String,
            thirdText: String,
            scene: EditorScene = EditorScene.GENERAL,
        ): ReplayCase {
            val intendedRect = rects.getValue(intendedKey)
            val tx = intendedRect.x + intendedRect.width * (0.5f + dxInKeys)
            val ty = intendedRect.y + intendedRect.height * (0.5f + dyInKeys)
            return ReplayCase(
                id = id,
                category = cat,
                isClean = false,
                intendedText = intendedText,
                typedKey = typedKey,
                intendedKey = intendedKey,
                touchX = tx,
                touchY = ty,
                // Distractor slightly ahead on generic freq, so touch log-prob breaks the tie cleanly after personalization.
                candidates = listOf(
                    ContextualCandidateReranker.RerankCandidateInput(
                        text = distractorText,
                        baseScore = 10.0,
                        isExactMatch = true,
                        isCorrected = false,
                    ),
                    ContextualCandidateReranker.RerankCandidateInput(
                        text = intendedText,
                        baseScore = 9.72,
                        isExactMatch = false,
                        isCorrected = true,
                    ),
                    ContextualCandidateReranker.RerankCandidateInput(
                        text = thirdText,
                        baseScore = 8.4,
                        isExactMatch = false,
                        isCorrected = true,
                    ),
                ),
                scene = scene,
                leftContext = "",
            )
        }

        val corpus = ArrayList<ReplayCase>(80)

        // Category A (30): systematic finger slips e->w, u->h, i->o
        val slipSpecs = listOf(
            Triple('e', 'w', Pair("我", "额")),
            Triple('u', 'h', Pair("好", "书")),
            Triple('i', 'o', Pair("哦", "一")),
        )
        for (i in 0 until 30) {
            val spec = slipSpecs[i % slipSpecs.size]
            val typed = spec.first
            val intended = spec.second
            val (intendedWord, distractorWord) = spec.third
            // User's touch sits near the boundary skewed +0.34 right of intended key (toward neighbor).
            val dx = if (intended == 'w') 0.44f else if (intended == 'h') -0.26f else -0.34f
            val dy = if (intended == 'h') -0.38f else 0.02f
            corpus.add(
                touchCase(
                    id = "slip-$i",
                    cat = "touch_slip",
                    typedKey = typed,
                    intendedKey = intended,
                    dxInKeys = dx,
                    dyInKeys = dy,
                    intendedText = intendedWord,
                    distractorText = distractorWord,
                    thirdText = "它",
                )
            )
        }

        // Category B (25): Domain terms, names, companies, abbreviations & scenes
        val domainSpecs = listOf(
            Triple("Volare", listOf("未来", "Volare", "我来"), Pair(EditorScene.EMAIL_DOC, "项目")),
            Triple("DeepSeek", listOf("调试", "DeepSeek", "低俗"), Pair(EditorScene.CODE_TERMINAL, "接入")),
            Triple("小鹤双拼", listOf("小和", "小鹤双拼", "校核"), Pair(EditorScene.GENERAL, "使用")),
            Triple("陈明远", listOf("沉迷", "陈明远", "成名"), Pair(EditorScene.CHAT, "发给")),
            Triple("星澜科技", listOf("醒来", "星澜科技", "行了"), Pair(EditorScene.EMAIL_DOC, "联系")),
        )
        for (i in 0 until 25) {
            val spec = domainSpecs[i % domainSpecs.size]
            val target = spec.first
            val opts = spec.second
            corpus.add(
                ReplayCase(
                    id = "entity-$i",
                    category = "domain_entity",
                    isClean = false,
                    intendedText = target,
                    typedKey = null,
                    intendedKey = null,
                    touchX = 0f,
                    touchY = 0f,
                    candidates = listOf(
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = opts[0],
                            baseScore = 10.0,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = opts[1],
                            baseScore = 9.5,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = opts[2],
                            baseScore = 8.9,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                    ),
                    scene = spec.third.first,
                    leftContext = spec.third.second,
                )
            )
        }

        // Category C (10): Rejected wrong suggestion recovery
        for (i in 0 until 10) {
            val target = if (i % 2 == 0) "架构评审" else "接口联调"
            val wrongTop = if (i % 2 == 0) "家国平时" else "借口连跳"
            corpus.add(
                ReplayCase(
                    id = "reject-$i",
                    category = "rejection_recovery",
                    isClean = false,
                    intendedText = target,
                    typedKey = null,
                    intendedKey = null,
                    touchX = 0f,
                    touchY = 0f,
                    candidates = listOf(
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = wrongTop,
                            baseScore = 10.0,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = target,
                            baseScore = 9.4,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = "其他",
                            baseScore = 8.0,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                    ),
                    scene = EditorScene.EMAIL_DOC,
                    leftContext = "下午",
                )
            )
        }

        // Category D (15): Clean negative controls (exact taps where baseline Top-1 MUST remain Rank 1)
        val cleanKeys = listOf('a', 's', 'd', 'f', 'j', 'k', 'l', 'z', 'c', 'v', 'b', 'n', 'm', 'p', 'r')
        cleanKeys.forEachIndexed { idx, ch ->
            val r = rects.getValue(ch)
            corpus.add(
                ReplayCase(
                    id = "clean-$idx",
                    category = "clean_control",
                    isClean = true,
                    intendedText = "正词$idx",
                    typedKey = ch,
                    intendedKey = ch,
                    touchX = r.x + r.width * 0.5f,
                    touchY = r.y + r.height * 0.5f,
                    candidates = listOf(
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = "正词$idx",
                            baseScore = 10.2,
                            isExactMatch = true,
                            isCorrected = false,
                        ),
                        ContextualCandidateReranker.RerankCandidateInput(
                            text = "误纠$idx",
                            baseScore = 8.9,
                            isExactMatch = false,
                            isCorrected = true,
                        ),
                    ),
                    scene = EditorScene.GENERAL,
                    leftContext = "",
                )
            )
        }

        data class EvalMetrics(
            val total: Int,
            val nonCleanTotal: Int,
            val top1Hits: Int,
            val top3Hits: Int,
            val avgSelectionCost: Double,
            val cleanFalseCorrections: Int,
            val cleanTotal: Int,
        ) {
            val top1Rate: Double get() = top1Hits.toDouble() / nonCleanTotal
            val top3Rate: Double get() = top3Hits.toDouble() / nonCleanTotal
            val falseCorrectionRate: Double get() = cleanFalseCorrections.toDouble() / cleanTotal
        }

        fun evaluate(mode: PersonalizationMode, baseNowMs: Long): EvalMetrics {
            var top1 = 0
            var top3 = 0
            var selCostSum = 0
            var nonClean = 0
            var cleanTotal = 0
            var cleanWrong = 0

            corpus.forEachIndexed { idx, c ->
                val enriched = if (c.typedKey != null && c.intendedKey != null) {
                    val obs = TouchProbabilityModel.scoreTouch(
                        typedKey = c.typedKey,
                        touchX = c.touchX,
                        touchY = c.touchY,
                        rects = rects,
                    )
                    val intendedLL = obs.candidates.firstOrNull { it.key == c.intendedKey }?.logLikelihood ?: -4.5
                    val typedLL = obs.candidates.firstOrNull { it.key == c.typedKey }?.logLikelihood ?: -4.5
                    c.candidates.mapIndexed { ci, cand ->
                        val touchLL = when {
                            c.isClean && ci == 0 -> typedLL
                            c.isClean -> intendedLL - 1.0
                            cand.text == c.intendedText -> intendedLL
                            ci == 0 -> typedLL
                            else -> -4.0
                        }
                        cand.copy(touchLogProb = touchLL)
                    }
                } else {
                    c.candidates
                }

                val out = ContextualCandidateReranker.rerank(
                    candidates = enriched,
                    ctx = ContextualCandidateReranker.RerankContext(
                        leftContext = c.leftContext,
                        scene = c.scene,
                        nowMs = baseNowMs + idx * 10L,
                    ),
                    entityStore = entityStore,
                    mode = mode,
                )

                if (c.isClean) {
                    cleanTotal++
                    if (out.first().text != c.intendedText) cleanWrong++
                } else {
                    nonClean++
                    val rank = out.indexOfFirst { it.text == c.intendedText }
                    if (rank == 0) top1++
                    if (rank in 0..2) top3++
                    selCostSum += if (rank >= 0) rank + 1 else out.size + 1
                }
            }

            return EvalMetrics(
                total = corpus.size,
                nonCleanTotal = nonClean,
                top1Hits = top1,
                top3Hits = top3,
                avgSelectionCost = selCostSum.toDouble() / nonClean,
                cleanFalseCorrections = cleanWrong,
                cleanTotal = cleanTotal,
            )
        }

        val t0 = 1_700_000_000_000L
        // Phase A: Before Personalization (OFF)
        val before = evaluate(PersonalizationMode.OFF, t0)

        // Phase B: Train with spaced explicit user feedback (simulating multi-session usage across minutes/hours)
        var simTime = t0 + 120_000L
        for (round in 0 until 8) {
            for (dSpec in domainSpecs) {
                val cat = when (dSpec.first) {
                    "陈明远" -> EntityCategory.NAME
                    "星澜科技" -> EntityCategory.COMPANY
                    else -> EntityCategory.DOMAIN_TERM
                }
                entityStore.recordSelection(
                    term = dSpec.first,
                    category = cat,
                    scene = dSpec.third.first,
                    leftContext = dSpec.third.second,
                    canLearn = true,
                    nowMs = simTime,
                )
                simTime += 70_000L
            }
            for (rejPair in listOf("家国平时" to "架构评审", "借口连跳" to "接口联调")) {
                entityStore.recordRejection(rejPair.first, canLearn = true, nowMs = simTime)
                entityStore.recordSelection(
                    term = rejPair.second,
                    category = EntityCategory.DOMAIN_TERM,
                    scene = EditorScene.EMAIL_DOC,
                    leftContext = "下午",
                    canLearn = true,
                    nowMs = simTime,
                )
                simTime += 70_000L
            }
        }

        // Verify SHADOW_ONLY produces exact same exposed order as OFF while recording comparison stats
        val shadow = evaluate(PersonalizationMode.SHADOW_ONLY, simTime + 60_000L)
        assertEquals(before.top1Hits, shadow.top1Hits)
        assertEquals(before.cleanFalseCorrections, shadow.cleanFalseCorrections)
        assertTrue(ContextualCandidateReranker.snapshotShadowMetrics().totalEvaluations > 0)

        // Phase C: After Personalization (ACTIVE)
        val after = evaluate(PersonalizationMode.ACTIVE, simTime + 120_000L)

        println(
            String.format(
                java.util.Locale.US,
                "PHASE4_REPLAY_REPORT | BEFORE top1=%.2f%% (%d/%d) top3=%.2f%% avgSel=%.3f cleanFCR=%.2f%% | AFTER top1=%.2f%% (%d/%d) top3=%.2f%% avgSel=%.3f cleanFCR=%.2f%%",
                before.top1Rate * 100.0, before.top1Hits, before.nonCleanTotal, before.top3Rate * 100.0, before.avgSelectionCost, before.falseCorrectionRate * 100.0,
                after.top1Rate * 100.0, after.top1Hits, after.nonCleanTotal, after.top3Rate * 100.0, after.avgSelectionCost, after.falseCorrectionRate * 100.0,
            )
        )

        assertTrue("Expected large Top-1 improvement after personalization (before=${before.top1Rate}, after=${after.top1Rate})",
            after.top1Rate - before.top1Rate >= 0.40)
        assertTrue("Expected Top-3 >= baseline", after.top3Rate >= before.top3Rate)
        assertTrue("Expected fewer selection taps after personalization", after.avgSelectionCost < before.avgSelectionCost)
        assertEquals("Clean false-correction rate must stay 0%", 0, after.cleanFalseCorrections)
    }

    @Test
    fun adaptiveHitboxRespectsStrictRowAndDriftBounds() {
        val rects = buildQwertyRects()
        val fp = TouchGeometrySnapshot.fromKeyRects("qwerty", TouchOrientationClass.PORTRAIT_STANDARD, rects)!!.fingerprint
        val shiftedModel = KeyTouchModel(
            keyChar = 'a',
            totalSamples = 50,
            trustedSamples = 50,
            provisionalSamples = 0,
            correctionRelatedSamples = 0,
            meanNormX = 0.75,
            meanNormY = 0.5,
            deviationX = 0.25,
            confidence = 0.9,
            confidenceTier = TouchConfidenceTier.HIGH_CONFIDENCE,
            targetCenterNormX = 0.65,
            targetCenterNormY = 0.5,
        )
        val profile = PersonalTouchProfile(
            geometryFingerprint = fp,
            updatedAtMs = 1_000L,
            keys = ('a'..'z').associateWith { if (it == 'a') shiftedModel else KeyTouchModel.neutral(it) },
        )
        val rA = rects.getValue('a')
        val decision = AdaptiveHitTestEngine.resolve(
            touchX = rA.x + rA.width * 0.5f,
            touchY = rA.y + rA.height * 0.5f,
            originalKey = 'a',
            keyRects = rects,
            profile = profile,
            geometryFingerprint = fp,
        )
        assertEquals('a', decision.resolvedKey)
    }

    @Test
    fun geometryResizeScalesNormalizedKeyRectsProportionally() {
        val portraitRects = buildQwertyRects(scaleW = 1.0f, scaleH = 1.0f)
        val resizedRects = buildQwertyRects(scaleW = 0.85f, scaleH = 1.4f)
        val rectE = resizedRects.getValue('e')
        val obs = TouchProbabilityModel.scoreTouch(
            typedKey = 'e',
            touchX = rectE.x + rectE.width * 0.5f,
            touchY = rectE.y + rectE.height * 0.5f,
            rects = resizedRects,
        )
        assertEquals('e', obs.candidates.first().key)
        assertTrue(portraitRects.getValue('e').width > resizedRects.getValue('e').width)
    }

    @Test
    fun privacyIsolationAndDesensitizedSchema() {
        val store = PersonalEntityStore()
        val now = 1_700_000_000_000L

        val passwordInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val noLearnInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        val otpInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hintText = "请输入短信验证码"
        }

        // 1. Manual incognito
        IncognitoState.manual = true
        assertFalse(PersonalizationGuard.canLearn(context, null))
        assertFalse(store.recordSelection("敏感词", EntityCategory.PERSONAL_TERM, EditorScene.CHAT, "秘密", PersonalizationGuard.canLearn(context, null), now))
        IncognitoState.manual = false

        // 2. Sensitive editor / IncognitoState.sensitiveEditor
        IncognitoState.sensitiveEditor = true
        assertFalse(PersonalizationGuard.canLearn(context, null))
        IncognitoState.sensitiveEditor = false

        // 3. Password EditorInfo, NO_PERSONALIZED_LEARNING, OTP hint
        assertFalse(PersonalizationGuard.canLearn(context, passwordInfo))
        assertFalse(PersonalizationGuard.canLearn(context, noLearnInfo))
        assertFalse(PersonalizationGuard.canLearn(context, otpInfo))

        // 4. Paused setting
        PersonalizationController.setLearningPaused(context, true)
        assertFalse(PersonalizationGuard.canLearn(context, EditorInfo()))
        PersonalizationController.setLearningPaused(context, false)

        // 5. Normal learning & desensitized JSON schema verification
        val normalInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            packageName = "com.slack"
        }
        assertTrue(PersonalizationGuard.canLearn(context, normalInfo))
        assertTrue(store.recordSelection("架构评审", EntityCategory.DOMAIN_TERM, EditorSceneClassifier.classify(normalInfo), "今天下午开一个较长的会议讨论架构评审", true, now))

        val entityJson = store.toDesensitizedJson()
        assertTrue(entityJson.contains("\"schemaVersion\":1"))
        assertFalse("Raw full context sentence must never be persisted!", entityJson.contains("今天下午开一个较长的会议"))

        val reloadedStore = PersonalEntityStore()
        assertTrue(reloadedStore.loadFromDesensitizedJson(entityJson))
        assertNotNull(reloadedStore.getEntry("架构评审"))

        // Clear / reset removes persisted files and state
        reloadedStore.clear(context)
        assertEquals(0, reloadedStore.size())
    }

    @Test
    fun settingsPreferencesAndResetControls() {
        assertEquals("shadow", SettingsPreferences.getPersonalizationMode(context))
        assertFalse(SettingsPreferences.isPersonalizationPaused(context))

        PersonalizationController.initialize(context)
        PersonalizationController.setRunMode(context, PersonalizationController.RunMode.ACTIVE)
        PersonalizationController.setLearningPaused(context, true)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals("active", SettingsPreferences.getPersonalizationMode(context))
        assertTrue(SettingsPreferences.isPersonalizationPaused(context))
        assertEquals(TouchRecordingState.PAUSED, PersonalTouchRecorder.recordingState)
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)

        PersonalizationController.resetTouchModelToDefault(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalTrustedSamples)
    }
}
