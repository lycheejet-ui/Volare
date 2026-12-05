package com.kingzcheung.xime

import android.app.Application
import android.content.Context
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.ai.AiCallStatus
import com.kingzcheung.xime.ai.AiJsonProtocol
import com.kingzcheung.xime.ai.DeepSeekApiClient
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.clipboard.SmsOtpConsentManager
import com.kingzcheung.xime.learning.PersonalInputCipher
import com.kingzcheung.xime.learning.PersonalInputKeystoreVault
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SchemaManager
import com.kingzcheung.xime.ui.keyboard.AiAssistantPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.Serializable
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h914dp-xhdpi")
class ClaudeReviewFixesTest {

    @get:Rule
    val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Serializable
    private data class AliasTestDoc(
        val base: String = "",
        val refs: List<String> = emptyList(),
    )

    private lateinit var context: Context

    private val dummyVaultCipher = object : DeepSeekKeyVault.VaultCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    private val dummyLearningCipher = object : PersonalInputCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DeepSeekKeyVault.testCipherOverride = dummyVaultCipher
        PersonalInputKeystoreVault.cipherOverrideForTest = dummyLearningCipher
        DeepSeekConfig.setMasterEnabled(context, false)
        DeepSeekConfig.setAutoCorrectEnabled(context, false)
        DeepSeekConfig.setConsentAccepted(context, false)
        DeepSeekConfig.setBaseUrl(context, DeepSeekConfig.DEFAULT_BASE_URL)
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SmsOtpConsentManager.disarm(context)
    }

    @After
    fun tearDown() {
        DeepSeekKeyVault.testCipherOverride = null
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        SmsOtpConsentManager.disarm(context)
    }

    private fun repoRoot(): File {
        val candidates = listOf(File("."), File(".."), File("../.."))
        return candidates.first { File(it, "app/build.gradle.kts").isFile }
    }

    @Test
    fun `S-1 resolveCompletionsUrl allows HTTPS and loopback HTTP only and blocks remote HTTP`() {
        assertEquals(
            "https://api.deepseek.com/chat/completions",
            DeepSeekConfig.resolveCompletionsUrl("https://api.deepseek.com"),
        )
        assertEquals(
            "https://api.deepseek.com/v1/chat/completions",
            DeepSeekConfig.resolveCompletionsUrl("https://api.deepseek.com/v1/chat/completions"),
        )
        assertEquals(
            "http://127.0.0.1:8080/chat/completions",
            DeepSeekConfig.resolveCompletionsUrl("http://127.0.0.1:8080"),
        )
        assertEquals(
            "http://localhost:11434/v1/chat/completions",
            DeepSeekConfig.resolveCompletionsUrl("http://localhost:11434/v1"),
        )
        assertEquals(
            "http://[::1]:8080/chat/completions",
            DeepSeekConfig.resolveCompletionsUrl("http://[::1]:8080"),
        )

        assertNull(DeepSeekConfig.resolveCompletionsUrl("http://api.deepseek.com"))
        assertNull(DeepSeekConfig.resolveCompletionsUrl("http://192.168.1.10:8000/v1"))
        assertNull(DeepSeekConfig.resolveCompletionsUrl("http://evil.example.com"))
        assertNull(DeepSeekConfig.resolveCompletionsUrl("ftp://api.deepseek.com"))
        assertNull(DeepSeekConfig.resolveCompletionsUrl("api.deepseek.com"))
        assertNull(DeepSeekConfig.resolveCompletionsUrl(""))

        val client = DeepSeekApiClient()
        val req = AiJsonProtocol.AiCorrectionRequest(
            requestId = "s1-test",
            compositionRevision = 1L,
            schemaId = "double_pinyin_flypy",
            layout = "qwerty",
            composing = "test",
            localCandidates = listOf(AiJsonProtocol.LocalCandidateRef("c0", "测试")),
            leftContext = "",
        )
        val result = client.requestAutoCorrection("http://api.deepseek.com", "deepseek-flash", "sk-test", req)
        assertEquals(AiCallStatus.BLOCKED, result.status)
    }

    @Test
    fun `S-1 S-2 S-4 XML configs and proguard harden cleartext backups and null checks`() {
        val root = repoRoot()
        val netXml = File(root, "app/src/main/res/xml/network_security_config.xml").readText()
        assertTrue(netXml.contains("""<base-config cleartextTrafficPermitted="false""""))
        assertTrue(netXml.contains(">127.0.0.1<"))
        assertTrue(netXml.contains(">localhost<"))

        val dataRules = File(root, "app/src/main/res/xml/data_extraction_rules.xml").readText()
        val backupRules = File(root, "app/src/main/res/xml/backup_rules.xml").readText()
        listOf(dataRules, backupRules).forEach { xml ->
            assertTrue(xml.contains("""path="volare_ai_key_vault.xml""""))
            assertTrue(xml.contains("""path="personal_input_learning""""))
            assertTrue(xml.contains("""path="personal_touch_model""""))
            assertTrue(xml.contains("""path="personal_language_archive""""))
        }

        val proguard = File(root, "app/proguard-rules.pro").readText()
        assertFalse(proguard.contains("-processkotlinnullchecks remove"))
    }

    @Test
    fun `S-5 and A-3 SchemaManager YAML parser caps alias expansion`() {
        val validYaml = """
            base: &a "xiaohe"
            refs:
              - *a
              - *a
        """.trimIndent()
        val parsed = SchemaManager.yaml.decodeFromString(AliasTestDoc.serializer(), validYaml)
        assertEquals(listOf("xiaohe", "xiaohe"), parsed.refs)

        val bomb = buildString {
            appendLine("base: &a \"boom\"")
            appendLine("refs:")
            repeat(300) {
                appendLine("  - *a")
            }
        }
        var thrown: Throwable? = null
        try {
            SchemaManager.yaml.decodeFromString(AliasTestDoc.serializer(), bomb)
        } catch (t: Throwable) {
            thrown = t
        }
        assertNotNull("Expected YAML alias bomb (>256 aliases) to be rejected", thrown)
    }

    @Test
    fun `C-1 C-2 C-3 DeepSeekAutoCorrectionCoordinator skips fast when disabled and handles cancel races safely`() {
        val coordinator = DeepSeekAutoCorrectionCoordinator(
            client = DeepSeekApiClient(),
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Default,
        )
        val callbacks = AtomicInteger(0)
        val snapshot = CandidateState(
            candidates = listOf("测试", "侧室"),
            candidateComments = listOf("", ""),
            candidateActions = listOf(CandidateAction.engine(0), CandidateAction.engine(1)),
            isComposing = true,
            inputText = "ceui",
            engineRevision = 7L,
        )

        // Disabled -> fast-path return without crash or callbacks
        coordinator.onComposingUpdated(
            context = context,
            editorInfo = EditorInfo(),
            snapshot = snapshot,
            schemaId = "double_pinyin_flypy",
            leftContext = "",
            verifySuggestedText = { true },
            isStillCurrent = { _, _ -> true },
            onReordered = { callbacks.incrementAndGet() },
        )
        assertEquals(0, callbacks.get())

        // Rapid concurrent updates + cancellations under enabled state
        DeepSeekConfig.setMasterEnabled(context, true)
        DeepSeekConfig.setAutoCorrectEnabled(context, true)
        DeepSeekConfig.setConsentAccepted(context, true)
        DeepSeekConfig.setBaseUrl(context, "http://127.0.0.1:1")
        DeepSeekKeyVault.saveApiKey(context, "sk-1234567890")

        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(20)
        repeat(20) { i ->
            pool.execute {
                try {
                    coordinator.onComposingUpdated(
                        context = context,
                        editorInfo = EditorInfo(),
                        snapshot = snapshot.copy(engineRevision = i.toLong() + 1L),
                        schemaId = "double_pinyin_flypy",
                        leftContext = "",
                        verifySuggestedText = { false },
                        isStillCurrent = { _, _ -> false },
                        onReordered = { callbacks.incrementAndGet() },
                    )
                    if (i % 2 == 0) coordinator.cancelAll()
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        coordinator.cancelAll()
        pool.shutdownNow()
        assertEquals(0, callbacks.get())
    }

    @Test
    fun `C-4 SmsOtpConsentManager concurrent arm and disarm remain consistent`() {
        val pool = Executors.newFixedThreadPool(4)
        val latch = CountDownLatch(16)
        repeat(16) { idx ->
            pool.execute {
                try {
                    if (idx % 2 == 0) {
                        SmsOtpConsentManager.arm(context)
                    } else {
                        SmsOtpConsentManager.disarm(context)
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue(latch.await(5, TimeUnit.SECONDS))
        SmsOtpConsentManager.disarm(context)
        pool.shutdownNow()
        assertFalse(SmsOtpConsentManager.isArmed)
    }

    @Test
    fun `B-1 B-2 CI workflows clean up dead CyIME plugin references and bump Volare 2_0_1`() {
        val root = repoRoot()
        val gradleKts = File(root, "app/build.gradle.kts").readText()
        assertTrue(gradleKts.contains("versionCode = 10612"))
        assertTrue(gradleKts.contains("""versionName = "2.2.1""""))
        assertTrue(gradleKts.contains("allowDebugSignedRelease"))
        assertTrue(gradleKts.contains("allowUnsignedRelease"))

        listOf("build.yml", "test.yml", "nightly.yml", "release.yml").forEach { name ->
            val yml = File(root, ".github/workflows/$name").readText()
            assertFalse("$name still references downloadOnnx", yml.contains("downloadOnnx"))
            assertFalse("$name still references :plugin-core", yml.contains(":plugin-core"))
            assertFalse("$name still references build-plugins.sh", yml.contains("build-plugins.sh"))
            assertFalse("$name still references CyIME", yml.contains("CyIME"))
        }
    }

    @Test
    fun `U-1 AiAssistantPanel puts 3 hero actions above muted hint and unclipped bottom row`() {
        var openedAi = 0
        var openedSettings = 0
        var backClicked = 0

        rule.setContent {
            MaterialTheme {
                Box(
                    modifier = Modifier
                        .width(411.dp)
                        .height(220.dp)
                        .testTag("ai-panel-host"),
                ) {
                    AiAssistantPanel(
                        composingText = "nihk",
                        readLeftContext = { "" },
                        currentEditorInfo = { null },
                        onApplyCandidate = {},
                        onOpenAiSettings = { openedAi++ },
                        onOpenSettings = { openedSettings++ },
                        onBack = { backClicked++ },
                        backgroundColor = Color(0xFF1F2329),
                        textColor = Color.White,
                        accentColor = Color(0xFF4C8BF5),
                        keyBgColor = Color(0xFF2D333B),
                        bottomPaddingDp = 0.dp,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }

        val hostBounds = rule.onNodeWithTag("ai-panel-host").fetchSemanticsNode().boundsInRoot
        val grammarNode = rule.onNodeWithText("语法检查").assertIsDisplayed()
        rule.onNodeWithText("语句润色").assertIsDisplayed()
        rule.onNodeWithText("智能续写").assertIsDisplayed()
        val hintNode = rule.onNodeWithText("Volare AI 助手 · 本地习惯优先 · 仅上传当前片段").assertIsDisplayed()
        val aiSettingsNode = rule.onNodeWithText("AI 设置").assertIsDisplayed()
        val settingsNode = rule.onNodeWithText("设置").assertIsDisplayed()
        val backNode = rule.onNodeWithText("返回键盘").assertIsDisplayed()

        val grammarBounds = grammarNode.fetchSemanticsNode().boundsInRoot
        val hintBounds = hintNode.fetchSemanticsNode().boundsInRoot
        val aiSettingsBounds = aiSettingsNode.fetchSemanticsNode().boundsInRoot
        val settingsBounds = settingsNode.fetchSemanticsNode().boundsInRoot
        val backBounds = backNode.fetchSemanticsNode().boundsInRoot

        // Hierarchy: 3 hero actions at top -> subtle hint in middle -> action row at bottom
        assertTrue(grammarBounds.bottom < hintBounds.top)
        assertTrue(hintBounds.bottom < aiSettingsBounds.top)
        assertTrue(hintBounds.bottom < backBounds.top)

        // Single-line horizontal rendering (never vertically squeezed) & zero bottom clipping
        assertTrue(aiSettingsBounds.width > aiSettingsBounds.height)
        assertTrue(settingsBounds.width > settingsBounds.height)
        assertTrue(backBounds.width > backBounds.height)
        assertTrue(aiSettingsBounds.bottom <= hostBounds.bottom + 1f)
        assertTrue(backBounds.bottom <= hostBounds.bottom + 1f)

        aiSettingsNode.performClick()
        settingsNode.performClick()
        backNode.performClick()

        assertEquals(1, openedAi)
        assertEquals(1, openedSettings)
        assertEquals(1, backClicked)
    }
}
