package com.kingzcheung.xime.learning

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.rime.RimeCandidate
import com.kingzcheung.xime.rime.RimeComposition
import com.kingzcheung.xime.rime.RimeRevisionToken
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.rime.XiaoheShadowCoordinator
import com.kingzcheung.xime.rime.u5.U5BaseCandidateInput
import com.kingzcheung.xime.rime.u5.U5CandidateSource
import com.kingzcheung.xime.rime.u5.U5CorrectionRequest
import com.kingzcheung.xime.rime.u5.U5CorrectionResult
import com.kingzcheung.xime.rime.u5.U5DecisionReason
import com.kingzcheung.xime.rime.u5.U5DecisionType
import com.kingzcheung.xime.rime.u5.U5EditOpType
import com.kingzcheung.xime.rime.u5.U5EditOperation
import com.kingzcheung.xime.rime.u5.U5ExpandedCandidate
import com.kingzcheung.xime.rime.u5.U5InputClassification
import com.kingzcheung.xime.rime.u5.U5PhoneticRelation
import com.kingzcheung.xime.rime.u5.U5RankingTrace
import com.kingzcheung.xime.rime.u5.U5ScoreBreakdown
import com.kingzcheung.xime.rime.u5.U5ScoredCandidate
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.service.CandidateTransformCoordinator
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.EditorSessionInputPolicy
import com.kingzcheung.xime.service.ImeSessionController
import com.kingzcheung.xime.service.PredictionManager
import com.kingzcheung.xime.service.SelectionTrigger
import com.kingzcheung.xime.service.T9PartialSegment
import com.kingzcheung.xime.service.TextCommitResult
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.service.XimeInputMethodService
import com.kingzcheung.xime.service.captureSelection
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SpellingPatches
import com.kingzcheung.xime.ui.settings.PersonalAssetsHubScreen
import com.kingzcheung.xime.ui.settings.PersonalInputLearningScreen
import com.kingzcheung.xime.ui.settings.SettingsMainContent
import com.kingzcheung.xime.ui.settings.SettingsRoutes
import com.kingzcheung.xime.ui.theme.XimeTheme
import com.kingzcheung.xime.util.FileLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class PersonalInputProfileAndIsolationJvmTest {

    @get:Rule
    val rule = createComposeRule()

    private var clockMs = 1_796_250_000_000L

    @Before
    fun setUp() {
        PersonalInputKeystoreVault.cipherOverrideForTest =
            PersonalInputKeystoreVault.createInMemoryAesGcmCipherForTest()
        PersonalInputRecorder.clockMillisProvider = { clockMs }
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.resetForTest(ctx)
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
    }

    @After
    fun tearDown() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.resetForTest(ctx)
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        Dispatchers.resetMain()
    }

    @Test
    fun `single app metadata and privacy exclusions and AES-GCM encrypted store work cleanly`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        assertEquals("com.volare.ime", BuildConfig.APPLICATION_ID)
        // 版本号不写死：断言它和构建配置一致（写死会在每次升版时红）。
        assertTrue(BuildConfig.VERSION_NAME.isNotBlank())
        assertTrue(BuildConfig.VERSION_CODE > 0)
        assertEquals("com.volare.ime", BuildConfig.APPLICATION_ID)
        // 录制状态是进程级全局，别的用例可能把它留在 ACTIVE；先归位再断言「默认不录制」。
        PersonalInputRecorder.resetForTest(ctx)
        assertFalse(SpellingPatches.doublePinyinCorrection(ctx))
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(PersonalInputRecorder.isRecordingActive())

        // Verify AndroidManifest registers only one InputMethodService
        val imeServices = ctx.packageManager.queryIntentServices(
            android.content.Intent("android.view.InputMethod"),
            PackageManager.GET_META_DATA,
        )
        assertTrue(imeServices.size <= 1)

        // Start 7-day recording session
        PersonalInputRecorder.startSevenDaySession(ctx)
        PersonalInputRecorder.awaitIdleForTest()
        assertTrue(PersonalInputRecorder.isRecordingActive())

        val canaryRaw = "jqbuysjnle"
        val canaryText = "绝密私人文本991"
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }

        // Privacy exclusions must drop all events before capture/storage
        val passwordEditor = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        val otpEditor = EditorInfo().apply { hintText = "请输入短信验证码" }

        val excludedCalls = listOf(
            // Sensitive password editor
            Triple("double_pinyin_flypy", false, Pair(true, passwordEditor)),
            // OTP editor
            Triple("double_pinyin_flypy", false, Pair(false, otpEditor)),
            // T9 schema
            Triple("t9_pinyin", false, Pair(false, normalEditor)),
            // ASCII mode
            Triple("double_pinyin_flypy", true, Pair(false, normalEditor)),
            // Unsupported schema
            Triple("rime_ice", false, Pair(false, normalEditor)),
        )
        for ((idx, entry) in excludedCalls.withIndex()) {
            val (schemaId, isAscii, edPair) = entry
            val snap = makeSnapshot(idx + 1L, idx + 1L, idx + 10L, canaryRaw, listOf(canaryText, "其他"))
            val state = makeState(snap)
            PersonalInputRecorder.onAcceptedCommit(
                context = ctx,
                committedText = canaryText,
                commitResultName = TextCommitResult.ACCEPTED_HOST.name,
                capture = PendingLearningCommitCapture(
                    capturedSelection = state.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = schemaId),
                    preCommitState = state,
                    schemaId = schemaId,
                    engineGeneration = 1L,
                    commitType = RecordedCommitType.CANDIDATE_SELECTION,
                    continuationType = CommitContinuationType.FULL_COMMIT,
                ),
                isSecretEditor = edPair.first,
                editorInfo = edPair.second,
                isAsciiMode = isAscii,
            )
        }
        // Sensitive editor exclusion
        IncognitoState.sensitiveEditor = true
        val incSnap = makeSnapshot(90L, 90L, 90L, canaryRaw, listOf(canaryText))
        PersonalInputRecorder.onAcceptedCommit(
            context = ctx,
            committedText = canaryText,
            commitResultName = TextCommitResult.ACCEPTED_HOST.name,
            capture = PendingLearningCommitCapture(
                capturedSelection = makeState(incSnap).captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
                preCommitState = makeState(incSnap),
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
                commitType = RecordedCommitType.CANDIDATE_SELECTION,
                continuationType = CommitContinuationType.FULL_COMMIT,
            ),
            isSecretEditor = false,
            editorInfo = normalEditor,
            isAsciiMode = false,
        )
        IncognitoState.sensitiveEditor = false

        PersonalInputRecorder.awaitIdleForTest()
        assertEquals(0, PersonalInputRecorder.snapshotEventsForTest().size)

        // Now record one eligible double_pinyin_flypy event and verify AES-256-GCM at rest + tamper detection + restart behavior
        val goodSnap = makeSnapshot(100L, 100L, 1000L, canaryRaw, listOf("就不用说了", canaryText))
        val goodState = makeState(goodSnap)
        val goodTok = RimeRevisionToken(1L, 1000L, "double_pinyin_flypy", 100L, 100L, goodSnap.snapshotId)
        PersonalInputRecorder.onEligibleSnapshotPublished(ctx, goodTok, canaryRaw, canaryRaw, goodSnap, emptySet(), emptyMap(), 5L)
        PersonalInputRecorder.onAcceptedCommit(
            context = ctx,
            committedText = canaryText,
            commitResultName = TextCommitResult.ACCEPTED_HOST.name,
            capture = PendingLearningCommitCapture(
                capturedSelection = goodState.captureSelection(1, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
                preCommitState = goodState,
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
                commitType = RecordedCommitType.CANDIDATE_SELECTION,
                continuationType = CommitContinuationType.FULL_COMMIT,
                commandSequence = 6L,
            ),
            isSecretEditor = false,
            editorInfo = normalEditor,
            isAsciiMode = false,
        )
        PersonalInputRecorder.awaitIdleForTest()
        assertEquals(1, PersonalInputRecorder.snapshotEventsForTest().size)

        // Encrypted files on disk must contain ZERO plaintext canary strings
        val storageDir = PersonalInputEventStore.defaultDir(ctx)
        val diskBytes = storageDir.listFiles().orEmpty().joinToString("\n") {
            it.readBytes().toString(Charsets.ISO_8859_1)
        }
        assertFalse(diskBytes.contains(canaryRaw))
        assertFalse(diskBytes.contains(canaryText))
        assertFalse(diskBytes.contains("就不用说了"))

        // v3 起是持续本地记录：进程重启后保留记录并自动恢复 ACTIVE（旧版会转 PAUSED）。
        PersonalInputRecorder.simulateProcessRestartForTest(ctx)
        assertTrue(PersonalInputRecorder.isRecordingActive())
        val restartedSummary = PersonalInputRecorder.readUiSummary(ctx)
        assertEquals(RecordingSessionStatus.ACTIVE, restartedSummary.session.status)
        assertFalse(restartedSummary.session.paused_by_process_restart)
        assertEquals(1, restartedSummary.metrics.recordedEventCount)

        // Appending torn trailing bytes recovers cleanly without losing committed record
        val elog = File(storageDir, "events_v1.elog")
        assertTrue(elog.exists())
        FileOutputStream(elog, true).use { it.write(byteArrayOf(0x56, 0x50, 0x49, 0x4C, 0x01, 0x00)) }
        PersonalInputRecorder.simulateProcessRestartForTest(ctx)
        assertEquals(1, PersonalInputRecorder.snapshotEventsForTest().size)

        // SharedPreferences & logs contain zero canary text
        val prefsAll = ctx.getSharedPreferences("rime_ime_prefs", Context.MODE_PRIVATE).all.toString()
        assertFalse(prefsAll.contains(canaryRaw))
        assertFalse(prefsAll.contains(canaryText))

        // v3 起是持续记录：没有 7 天到期，时钟越过 7 天仍保持 ACTIVE，数据照旧。
        PersonalInputRecorder.resumeRecording(ctx)
        assertTrue(PersonalInputRecorder.isRecordingActive())
        clockMs += SEVEN_DAYS_MILLIS + 1_000L
        assertTrue(PersonalInputRecorder.isRecordingActive())
        val afterSevenDays = PersonalInputRecorder.readUiSummary(ctx)
        assertEquals(RecordingSessionStatus.ACTIVE, afterSevenDays.session.status)
        assertEquals(8, afterSevenDays.session.session_day)
        assertEquals(1, afterSevenDays.metrics.recordedEventCount)

        // Continuous recording must retain day granularity beyond the retired
        // seven-day session window.
        clockMs += 23L * 24L * 60L * 60L * 1_000L
        assertEquals(31, PersonalInputRecorder.readUiSummary(ctx).session.session_day)

        // JSON export produces valid schema v1.0 document
        val out = ByteArrayOutputStream()
        val exportedCount = PersonalInputRecorder.exportToStream(ctx, out)
        assertEquals(1, exportedCount)
        val jsonStr = out.toString(Charsets.UTF_8.name())
        val parsed = PersonalInputSchemaMigrator.prettyExportJson.decodeFromString(
            PersonalInputExportDocument.serializer(),
            jsonStr,
        )
        assertEquals("1.0", parsed.schema_version)
        assertEquals(1, parsed.events.size)
        assertEquals(canaryText, parsed.events.first().commit.committed_text)

        // Multi-part export splits cleanly without silent truncation
        val (manifest, parts) = PersonalInputJsonExporter.buildMultiPartExport(
            "2.0.0",
            10607,
            parsed.recording_session,
            PersonalInputProfile.EMPTY,
            parsed.events + parsed.events + parsed.events,
            maxEventsPerPart = 2,
        )
        assertEquals(2, manifest.total_parts)
        assertEquals(3, manifest.total_events)
        assertEquals(2, parts.size)

        // Delete all wipes source events and profile
        PersonalInputRecorder.deleteAllData(ctx)
        PersonalInputRecorder.awaitIdleForTest()
        assertEquals(0, PersonalInputRecorder.snapshotEventsForTest().size)
        assertEquals(0, PersonalInputRecorder.readUiSummary(ctx).profileSummary.total_analyzed_events)
    }

    @Test
    fun `local profile analyzer and personalized shadow evaluator obey smoothing evidence thresholds and reset`() {
        val u5PromoteNiJia = makeU5Result("nijc", "你加", "你家", U5DecisionType.PROMOTE)
        val u5PreserveBase = makeU5Result("nijc", "你加", "你佳", U5DecisionType.PRESERVE_BASE)

        // Insufficient samples (3 < MIN_CODE_SAMPLES=4) -> fallback to Base U5
        val threeEvents = (1..3).map { idx ->
            makeEvent(
                eventId = "event-%06d".format(idx),
                rawCode = "nijc",
                cands = listOf("你加", "你佳"),
                committed = "你佳",
                selectedIndex = 1,
                continuation = CommitContinuationType.FULL_COMMIT,
                u5Judgment = RecordedU5Judgment.fromResult(
                    RimeRevisionToken(1L, 100L + idx, "double_pinyin_flypy", idx.toLong(), idx.toLong(), 500L + idx),
                    idx.toLong(),
                    u5PreserveBase,
                ),
            )
        }
        val smallProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(threeEvents)
        val evalTooFew = LocalPersonalizationEvaluator.evaluate("nijc", listOf("你加", "你佳"), u5PreserveBase, smallProfile)
        assertEquals(PersonalizedEvalStatus.FALLBACK_INSUFFICIENT_EVIDENCE, evalTooFew.status)
        assertEquals(PersonalizationDecisionReason.INSUFFICIENT_CODE_SAMPLES, evalTooFew.reason)
        assertFalse(evalTooFew.differs_from_base_u5)

        // Manual raw commits & partial commits MUST NOT distort full-code candidate weights
        val manualAndPartial = (10..15).map { idx ->
            makeEvent(
                eventId = "event-%06d".format(idx),
                rawCode = "nijc",
                cands = listOf("你加", "你佳"),
                committed = "nijc",
                selectedIndex = null,
                continuation = if (idx % 2 == 0) CommitContinuationType.RAW_MANUAL_COMMIT else CommitContinuationType.PARTIAL_COMMIT,
                u5Judgment = RecordedU5Judgment.unavailable(),
            )
        }
        val manualProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(manualAndPartial)
        assertEquals(0, manualProfile.eligibleFullCommitSamples)
        assertEquals(3, manualProfile.manualCommitCount)
        assertEquals(3, manualProfile.partialCommitCount)
        assertTrue(manualProfile.codePreferences.isEmpty())

        // Strong consistent user preference (5/5 lower-rank selections of "你佳") -> personalized Shadow promotes "你佳" while Base U5 preserves "你加"
        val fiveEvents = (1..5).map { idx ->
            makeEvent(
                eventId = "event-%06d".format(idx),
                rawCode = "nijc",
                cands = listOf("你加", "你佳"),
                committed = "你佳",
                selectedIndex = 1,
                continuation = CommitContinuationType.FULL_COMMIT,
                u5Judgment = RecordedU5Judgment.fromResult(
                    RimeRevisionToken(1L, 200L + idx, "double_pinyin_flypy", idx.toLong(), idx.toLong(), 600L + idx),
                    idx.toLong(),
                    u5PreserveBase,
                ),
            )
        }
        val strongProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(fiveEvents)
        assertEquals(smallProfile.resetGeneration, strongProfile.resetGeneration)
        assertEquals(PersonalInputProfileAnalyzer.rebuildFromEvents(fiveEvents), strongProfile)
        val evalPromote = LocalPersonalizationEvaluator.evaluate("nijc", listOf("你加", "你佳"), u5PreserveBase, strongProfile)
        assertEquals(PersonalizedEvalStatus.EVALUATED, evalPromote.status)
        assertEquals(PersonalizationDecisionReason.PROMOTES_CONSISTENT_USER_PREFERENCE, evalPromote.reason)
        assertEquals(U5DecisionType.PROMOTE, evalPromote.personalized_decision)
        assertEquals("你佳", evalPromote.personalized_suggested_text)
        assertTrue(evalPromote.differs_from_base_u5)
        assertEquals(U5DecisionType.PRESERVE_BASE, evalPromote.base_decision)

        // Conservative partial-commit handling falls back to Base U5
        val evalPartial = LocalPersonalizationEvaluator.evaluate("nijc", listOf("你加", "你佳"), u5PreserveBase, strongProfile, isPartialContext = true)
        assertEquals(PersonalizationDecisionReason.PARTIAL_COMMIT_CONSERVATIVE_ABSTAIN, evalPartial.reason)
        assertFalse(evalPartial.differs_from_base_u5)

        // Repeatedly rejecting U5 promotion in favor of base_top1 -> personalized Shadow suppresses false promotion
        val rejectEvents = (20..24).map { idx ->
            makeEvent(
                eventId = "event-%06d".format(idx),
                rawCode = "nijc",
                cands = listOf("你加", "你家"),
                committed = "你加",
                selectedIndex = 0,
                continuation = CommitContinuationType.FULL_COMMIT,
                u5Judgment = RecordedU5Judgment.fromResult(
                    RimeRevisionToken(1L, 300L + idx, "double_pinyin_flypy", idx.toLong(), idx.toLong(), 700L + idx),
                    idx.toLong(),
                    u5PromoteNiJia,
                ),
            )
        }
        val suppressProfile = PersonalInputProfileAnalyzer.rebuildFromEvents(rejectEvents)
        val evalSuppress = LocalPersonalizationEvaluator.evaluate("nijc", listOf("你加", "你家"), u5PromoteNiJia, suppressProfile)
        assertEquals(PersonalizationDecisionReason.SUPPRESSES_REPEATEDLY_REJECTED_U5_PROMOTION, evalSuppress.reason)
        assertEquals(U5DecisionType.PRESERVE_BASE, evalSuppress.personalized_decision)
        assertEquals("你加", evalSuppress.personalized_suggested_text)
        assertTrue(evalSuppress.differs_from_base_u5)

        // Reset floor timestamp excludes pre-reset events when rebuilding
        val rebuiltAfterReset = PersonalInputProfileAnalyzer.rebuildFromEvents(
            fiveEvents,
            resetGeneration = 1L,
            resetAfterTimestampMs = fiveEvents.last().recorded_at_ms + 1_000L,
        )
        assertEquals(0, rebuiltAfterReset.eligibleFullCommitSamples)
        assertTrue(rebuiltAfterReset.codePreferences.isEmpty())
    }

    @Test
    fun `production candidate lists and ordering remain identical with learning OFF vs ON`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        fun runSequence(enableLearning: Boolean): List<List<String>> {
            PersonalInputRecorder.resetForTest(ctx)
            if (enableLearning) {
                PersonalInputRecorder.startSevenDaySession(ctx)
                PersonalInputRecorder.awaitIdleForTest()
            }
            val service = mock<XimeInputMethodService>()
            val uiState = mutableStateOf(com.kingzcheung.xime.service.InputUIState(inputSessionId = 1L, currentSchemaId = "double_pinyin_flypy"))
            val candState = mutableStateOf(CandidateState())
            val candTransform: CandidateTransformCoordinator = mock()
            whenever(candTransform.transformFor(any())).thenReturn(null)
            whenever(candTransform.transform(any(), any(), any(), any(), any())).thenReturn(null)
            val pred: PredictionManager = mock()
            whenever(pred.lastCommittedText).thenReturn("")
            val partials = mutableListOf<T9PartialSegment>()
            val editorPolicy = EditorSessionInputPolicy()

            whenever(service.applicationContext).thenReturn(ctx)
            whenever(service.packageName).thenReturn(ctx.packageName)
            whenever(service.getSharedPreferences(any(), any())).thenAnswer { inv ->
                ctx.getSharedPreferences(inv.getArgument(0), inv.getArgument(1))
            }
            whenever(service.serviceScope).thenReturn(kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined))
            whenever(service.uiState).thenReturn(uiState)
            whenever(service.candidateState).thenReturn(candState)
            whenever(service.predictionManager).thenReturn(pred)
            whenever(service.editorInputPolicy).thenReturn(editorPolicy)
            whenever(service.isChineseMode).thenReturn(true)
            whenever(service.isSecretEditor()).thenReturn(false)
            whenever(service.isTerminalEditor()).thenReturn(false)
            whenever(service.currentInputEditorInfo).thenReturn(EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT })
            // deepSeekCoordinator retired in AI-1
            whenever(service.t9PartialSegments).thenReturn(partials)
            whenever(service.candidateTransform).thenReturn(candTransform)

            mapOf(
                "uiState" to uiState,
                "candidateState" to candState,
                "editorInputPolicy" to editorPolicy,
                "t9PartialSegments" to partials,
                "predictionManager" to pred,
                "candidateTransform" to candTransform,
            ).forEach { (name, value) ->
                XimeInputMethodService::class.java.getDeclaredField(name).apply {
                    isAccessible = true
                    set(service, value)
                }
            }

            val controller = ImeSessionController(service)
            val snapshots = ArrayList<List<String>>()
            listOf(
                RimeComposition("nihk", "ni'hk", "", arrayOf(RimeCandidate("你好", ""), RimeCandidate("拟好", "")), false, false, false, 11L, schemaId = "double_pinyin_flypy", engineGeneration = 1L),
                RimeComposition("nijc", "ni'jc", "", arrayOf(RimeCandidate("你加", ""), RimeCandidate("你家", "")), false, false, false, 12L, schemaId = "double_pinyin_flypy", engineGeneration = 1L),
                RimeComposition("pamc", "pa'mc", "", arrayOf(RimeCandidate("怕", ""), RimeCandidate("怕猫", "")), false, false, false, 13L, schemaId = "double_pinyin_flypy", engineGeneration = 1L),
            ).forEach { comp ->
                controller.applyComposition(comp)
                snapshots.add(candState.value.candidates)
            }
            controller.shadowCoordinator.close()
            return snapshots
        }

        val offOutputs = runSequence(false)
        val onOutputs = runSequence(true)
        assertEquals(offOutputs, onOutputs)
    }

    @Test
    fun `settings UI entry explicit consent panel statistics zero raw leak and JSON export dialog work`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.startSevenDaySession(ctx)
        PersonalInputRecorder.awaitIdleForTest()

        val canaryRaw = "nihk"
        val canaryText = "隐私泄漏测试词777"
        val snap = makeSnapshot(1L, 1L, 100L, canaryRaw, listOf(canaryText, "你好"))
        val state = makeState(snap)
        PersonalInputRecorder.onAcceptedCommit(
            context = ctx,
            committedText = canaryText,
            commitResultName = TextCommitResult.ACCEPTED_HOST.name,
            capture = PendingLearningCommitCapture(
                capturedSelection = state.captureSelection(0, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
                preCommitState = state,
                schemaId = "double_pinyin_flypy",
                engineGeneration = 1L,
                commitType = RecordedCommitType.CANDIDATE_SELECTION,
                continuationType = CommitContinuationType.FULL_COMMIT,
            ),
            isSecretEditor = false,
            editorInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT },
            isAsciiMode = false,
        )
        PersonalInputRecorder.awaitIdleForTest()

        // Follow the real settings hierarchy from the main page through the personal data hub.
        val currentRoute = mutableStateOf(SettingsRoutes.Main)
        rule.setContent {
            XimeTheme(darkTheme = false) {
                when (currentRoute.value) {
                    SettingsRoutes.Main -> SettingsMainContent(
                        onNavigateToSchema = {},
                        onNavigateToTheme = {},
                        onNavigateToKeyEffect = {},
                        onNavigateToLayoutDisplay = {},
                        onNavigateToSmartPrediction = {},
                        onNavigateToAbout = {},
                        onNavigateToRoute = { route ->
                            if (route == SettingsRoutes.PersonalAssetsHub) currentRoute.value = route
                        },
                    )
                    SettingsRoutes.PersonalAssetsHub -> PersonalAssetsHubScreen(
                        onBack = { currentRoute.value = SettingsRoutes.Main },
                        onNavigateToRoute = { route -> currentRoute.value = route },
                    )
                    SettingsRoutes.PersonalInputLearning -> PersonalInputLearningScreen(
                        onBack = { currentRoute.value = SettingsRoutes.PersonalAssetsHub },
                    )
                    else -> Unit
                }
            }
        }
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("个人数据智能"))
        rule.onNodeWithText("个人数据智能").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("个人输入学习").performScrollTo()
        assertEquals(1, rule.onAllNodesWithText("个人输入学习").fetchSemanticsNodes().size)
        rule.onNodeWithText("个人输入学习").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("统计与关联采集管理").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("持久化健康状态").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("pil_export_json_button").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("确认导出明文 JSON").assertExists()

        val semanticsText = StringBuilder().apply {
            rule.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().forEach { rootNode ->
                collectSemantics(rootNode, this)
            }
        }.toString()
        assertFalse(semanticsText.contains(canaryRaw))
        assertFalse(semanticsText.contains(canaryText))
        assertFalse(semanticsText.contains("你好"))
    }

    @Test
    fun `200 event burst measures submission encryption profile rebuild and personalized eval latency`() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        PersonalInputRecorder.startSevenDaySession(ctx)
        PersonalInputRecorder.awaitIdleForTest()

        Runtime.getRuntime().gc()
        val heapBefore = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()

        val u5Res = makeU5Result("nijc", "你加", "你家", U5DecisionType.PRESERVE_BASE)
        val normalEditor = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        for (i in 1..200) {
            val rev = 1000L + i
            val snap = makeSnapshot(i.toLong(), i.toLong(), rev, "nijc", listOf("你加", "你佳"))
            val state = makeState(snap)
            val tok = RimeRevisionToken(1L, rev, "double_pinyin_flypy", i.toLong(), i.toLong(), snap.snapshotId)
            PersonalInputRecorder.onEligibleSnapshotPublished(ctx, tok, "nijc", "ni'jc", snap, emptySet(), emptyMap(), i.toLong())
            PersonalInputRecorder.onU5Completed(tok, i.toLong(), u5Res)
            PersonalInputRecorder.onAcceptedCommit(
                context = ctx,
                committedText = if (i % 4 == 0) "你加" else "你佳",
                commitResultName = TextCommitResult.ACCEPTED_HOST.name,
                capture = PendingLearningCommitCapture(
                    capturedSelection = state.captureSelection(if (i % 4 == 0) 0 else 1, SelectionTrigger.CANDIDATE_TAP, activeSchemaId = "double_pinyin_flypy"),
                    preCommitState = state,
                    schemaId = "double_pinyin_flypy",
                    engineGeneration = 1L,
                    commitType = RecordedCommitType.CANDIDATE_SELECTION,
                    continuationType = CommitContinuationType.FULL_COMMIT,
                    commandSequence = i.toLong(),
                ),
                isSecretEditor = false,
                editorInfo = normalEditor,
                isAsciiMode = false,
            )
            if (i % 40 == 0) {
                PersonalInputRecorder.awaitIdleForTest()
            }
        }
        assertTrue(PersonalInputRecorder.awaitIdleForTest())

        val summary = PersonalInputRecorder.readUiSummary(ctx)
        val perf = summary.perf
        val heapAfter = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()
        val heapDeltaKb = ((heapAfter - heapBefore) / 1024L).coerceAtLeast(0L)

        println(
            "PERSONAL_LEARNING_PERF_METRICS " +
                "events=${summary.metrics.recordedEventCount} " +
                "dropped=${summary.metrics.queueDroppedCount} " +
                "submit_p50_us=${perf.submitOverhead.p50Us} submit_p95_us=${perf.submitOverhead.p95Us} " +
                "encrypt_persist_p50_us=${perf.persistenceEncrypt.p50Us} encrypt_persist_p95_us=${perf.persistenceEncrypt.p95Us} " +
                "profile_update_p50_us=${perf.profileUpdate.p50Us} profile_update_p95_us=${perf.profileUpdate.p95Us} " +
                "personalized_eval_p50_us=${perf.personalizedEval.p50Us} personalized_eval_p95_us=${perf.personalizedEval.p95Us} " +
                "storage_bytes=${perf.storageFileBytes} heap_delta_kb=$heapDeltaKb",
        )
        assertEquals(200, summary.metrics.recordedEventCount)
        assertEquals(0L, summary.metrics.queueDroppedCount)
        assertTrue(perf.submitOverhead.count >= 200)
        assertTrue(perf.persistenceEncrypt.count >= 200)
        assertTrue(perf.profileUpdate.count >= 1)
    }

    // --- Helpers ---

    private fun collectSemantics(node: SemanticsNode, out: StringBuilder) {
        node.config.getOrNull(SemanticsProperties.Text)?.forEach { out.append(it.text).append('\n') }
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.forEach { out.append(it).append('\n') }
        for (child in node.children) collectSemantics(child, out)
    }

    private fun makeSnapshot(
        compRev: Long,
        candRev: Long,
        engRev: Long,
        input: String,
        texts: List<String>,
    ): CandidateSnapshot {
        val items = texts.mapIndexed { idx, txt ->
            UnifiedCandidate(
                id = CandidateSnapshot.stableId(compRev, CandidateOrigin.RIME, CandidateType.CHINESE, idx, txt),
                displayText = txt,
                commitText = txt,
                origin = CandidateOrigin.RIME,
                type = CandidateType.CHINESE,
                engineIndex = idx,
            )
        }
        return CandidateSnapshot(
            compositionRevision = compRev,
            candidateRevision = candRev,
            engineRevision = engRev,
            inputText = input,
            items = items,
            primaryCandidateId = items.firstOrNull()?.id,
            schemaId = "double_pinyin_flypy",
        )
    }

    private fun makeState(snap: CandidateSnapshot): CandidateState = CandidateState(
        candidates = snap.items.map { it.displayText },
        inputText = snap.inputText,
        preeditText = snap.inputText,
        isComposing = true,
        engineRevision = snap.engineRevision,
        compositionRevision = snap.compositionRevision,
        candidateRevision = snap.candidateRevision,
        snapshot = snap,
    )

    private fun makeEvent(
        eventId: String,
        rawCode: String,
        cands: List<String>,
        committed: String,
        selectedIndex: Int?,
        continuation: CommitContinuationType,
        u5Judgment: RecordedU5Judgment,
    ): PersonalInputEvent = PersonalInputEvent(
        event_id = eventId,
        recording_session_id = "session-test",
        session_day = 1,
        recorded_at = "2026-12-02T18:00:00",
        recorded_at_ms = clockMs,
        composition_session_id = "comp-$eventId",
        correlation_status = CorrelationStatus.CORRELATED,
        input = RecordedInputInfo("double_pinyin_flypy", rawCode, rawCode.length, rawCode, 1L, 10L, 1L, 1L, 100L),
        original_candidates = RecordedCandidateList(
            snapshot_id = 100L,
            total_count = cands.size,
            truncated = false,
            items = cands.mapIndexed { idx, txt ->
                RecordedCandidateItem(idx, txt, txt, "RIME", "CHINESE")
            },
        ),
        u5 = u5Judgment,
        personalized_shadow = RecordedPersonalizedShadowEvaluation(
            PersonalizedEvalStatus.NOT_EVALUATED,
            reason = PersonalizationDecisionReason.BASE_U5_UNAVAILABLE,
        ),
        commit = RecordedCommitInfo(
            committed_text = committed,
            commit_type = RecordedCommitType.CANDIDATE_SELECTION,
            selected_candidate_index = selectedIndex,
            commit_result = TextCommitResult.ACCEPTED_HOST.name,
            commit_success = true,
        ),
        input_state = RecordedInputState(continuation, rawCode, rawCode),
        implicit_feedback = ImplicitFeedbackClassifier.classify(continuation, committed, selectedIndex, u5Judgment),
    )

    private fun makeU5Result(
        input: String,
        baseTop1: String,
        corrected: String,
        decision: U5DecisionType,
    ): U5CorrectionResult {
        val exp = U5ExpandedCandidate(
            originalInput = input,
            normalizedInput = input,
            candidateSpelling = input,
            pinyin = input,
            candidateText = if (decision == U5DecisionType.PROMOTE) corrected else baseTop1,
            candidateSource = U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
            editOperations = if (decision == U5DecisionType.PROMOTE) {
                listOf(U5EditOperation(U5EditOpType.SUBSTITUTION, 2, "c", "x", 1.0, false))
            } else {
                emptyList()
            },
            editDistance = if (decision == U5DecisionType.PROMOTE) 1 else 0,
            phoneticRelationship = U5PhoneticRelation.SINGLE_EDIT_NEIGHBOR,
            generationReason = "test",
        )
        val scored = U5ScoredCandidate(exp, U5ScoreBreakdown(-5.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, -5.0), 0.85, 1.1)
        return U5CorrectionResult(
            inputClassification = if (decision == U5DecisionType.PROMOTE) U5InputClassification.CORRECTABLE_TYPO else U5InputClassification.CORRECT_BASE,
            decisionType = decision,
            decisionReason = if (decision == U5DecisionType.PROMOTE) U5DecisionReason.PROMOTE_SINGLE_EDIT_CORRECTION else U5DecisionReason.PRESERVE_NO_CORRECTION_NEEDED,
            promotedCandidate = if (decision == U5DecisionType.PROMOTE) scored else null,
            rankedCandidates = listOf(scored),
            trace = U5RankingTrace(
                originalInput = input,
                normalizedInput = input,
                compositionRevision = 1L,
                candidateRevision = 1L,
                inputClassification = U5InputClassification.CORRECTABLE_TYPO,
                decisionType = decision,
                decisionReason = U5DecisionReason.PROMOTE_SINGLE_EDIT_CORRECTION,
                baseCandidateText = baseTop1,
                baseCandidateScore = -6.1,
                correctedCandidateText = corrected,
                correctedCandidateScore = -5.0,
                correctionMargin = 1.1,
                runnerUpMargin = 0.7,
                calibratedConfidence = 0.85,
                candidateExpansionCount = 2,
                deduplicatedCandidateCount = 2,
                homophoneExpansionCount = 1,
                rejectedMalformedCount = 0,
                latencyMicros = 90L,
                scoredCandidates = listOf(scored),
                triggeredGuards = emptyList(),
                touchMaxAltLlr = null,
                touchOverlapOrFastSwap = false,
                touchRapidBounce = false,
            ),
        )
    }
}
