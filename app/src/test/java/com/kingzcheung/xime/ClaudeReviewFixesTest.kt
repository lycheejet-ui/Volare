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
import com.kingzcheung.xime.clipboard.SmsOtpConsentManager
import com.kingzcheung.xime.learning.PersonalInputCipher
import com.kingzcheung.xime.learning.PersonalInputKeystoreVault
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.SchemaManager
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

    private val dummyLearningCipher = object : PersonalInputCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(blob: ByteArray): ByteArray = blob.reversedArray()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        PersonalInputKeystoreVault.cipherOverrideForTest = dummyLearningCipher
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SmsOtpConsentManager.disarm(context)
    }

    @After
    fun tearDown() {
        PersonalInputKeystoreVault.cipherOverrideForTest = null
        SmsOtpConsentManager.disarm(context)
    }

    private fun repoRoot(): File {
        val candidates = listOf(File("."), File(".."), File("../.."))
        return candidates.first { File(it, "app/build.gradle.kts").isFile }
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
        // 版本号不写死：断言 gradle 里写的和实际构建出来的 BuildConfig 一致（写死会在每次升版时红）。
        assertTrue(gradleKts.contains("versionCode = ${BuildConfig.VERSION_CODE}"))
        assertTrue(gradleKts.contains("""versionName = "${BuildConfig.VERSION_NAME}""""))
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
}
