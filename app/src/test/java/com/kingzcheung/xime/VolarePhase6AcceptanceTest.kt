package com.kingzcheung.xime

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.ai.DeepSeekAutoCorrectionCoordinator
import com.kingzcheung.xime.ai.DeepSeekConfig
import com.kingzcheung.xime.ai.DeepSeekKeyVault
import com.kingzcheung.xime.clipboard.ClipboardCard
import com.kingzcheung.xime.clipboard.ClipboardFilter
import com.kingzcheung.xime.clipboard.ClipboardItem
import com.kingzcheung.xime.clipboard.clipboardMatches
import com.kingzcheung.xime.data.EmojiSearchIndex
import com.kingzcheung.xime.data.RecentUsageStore
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchAdaptationModel
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.ContextualCandidateReranker
import com.kingzcheung.xime.rime.EditorScene
import com.kingzcheung.xime.rime.PersonalEntityStore
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.KeyEffectPreferences
import com.kingzcheung.xime.settings.PersonalDictManager
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.ui.theme.KeyboardThemes
import com.kingzcheung.xime.ui.theme.VolareDesignSystem
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolarePhase6AcceptanceTest {

    private lateinit var context: Context

    private val testCipher = object : DeepSeekKeyVault.VaultCipher {
        private val key: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val rng = SecureRandom()
        override fun encrypt(plain: ByteArray): ByteArray {
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, iv))
            return iv + c.doFinal(plain)
        }
        override fun decrypt(blob: ByteArray): ByteArray {
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, blob.copyOfRange(0, 12)))
            return c.doFinal(blob.copyOfRange(12, blob.size))
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        RecentUsageStore.clear(context)
        DeepSeekKeyVault.testCipherOverride = testCipher
    }

    @After
    fun tearDown() {
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        RecentUsageStore.clear(context)
        DeepSeekKeyVault.clearApiKey(context)
        DeepSeekKeyVault.testCipherOverride = null
    }

    @Test
    fun designSystemTokensAndIndependentFeedbackAndHeightPersistence() {
        val clean = VolareDesignSystem.cleanThemeScheme()
        assertEquals("volare_clean", clean.id)
        assertTrue(clean in KeyboardThemes.themes)
        assertFalse(VolareDesignSystem.CleanDefaults.glassDefault)
        assertFalse(VolareDesignSystem.CleanDefaults.glowDefault)
        assertFalse(VolareDesignSystem.CleanDefaults.neonDefault)
        assertTrue(VolareDesignSystem.DimensionTokens.candidateBarHeightDp <= 44f)

        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit().clear().apply()
        assertFalse(KeyEffectPreferences.glowEnabled(prefs))
        KeyEffectPreferences.setAnimationEnabled(prefs, false)
        assertFalse(KeyEffectPreferences.animationEnabled(prefs))
        SettingsPreferences.setSoundEnabled(context, true)
        assertTrue(SettingsPreferences.isSoundEnabled(context))

        SettingsPreferences.setKeyboardHeightDp(context, 312, isLandscape = false)
        SettingsPreferences.setKeyboardHeightDp(context, 224, isLandscape = true)
        assertEquals(312, SettingsPreferences.getKeyboardHeightDp(context, isLandscape = false))
        assertEquals(224, SettingsPreferences.getKeyboardHeightDp(context, isLandscape = true))
    }

    @Test
    fun emojiOfflineChineseEnglishSearchFavoritesAndPrivacy() {
        assertTrue("😂" in EmojiSearchIndex.search("笑哭"))
        assertTrue("😂" in EmojiSearchIndex.search("xiaoku"))
        assertTrue("❤️" in EmojiSearchIndex.search("heart"))
        assertTrue("❤️" in EmojiSearchIndex.search("爱心"))
        assertTrue("☕" in EmojiSearchIndex.search("coffee"))
        assertTrue("☕" in EmojiSearchIndex.search("咖啡"))
        assertTrue("👍" in EmojiSearchIndex.search("赞"))
        assertTrue(EmojiSearchIndex.search("食物").isNotEmpty())
        assertTrue(EmojiSearchIndex.search("food").isNotEmpty())

        val latenciesNs = LongArray(200)
        val queries = listOf("笑哭", "heart", "咖啡", "赞", "food", "电脑", "ok", "party")
        repeat(200) { i ->
            val t0 = System.nanoTime()
            val hits = EmojiSearchIndex.search(queries[i % queries.size])
            latenciesNs[i] = System.nanoTime() - t0
            assertTrue(hits.isNotEmpty())
        }
        val sorted = latenciesNs.sorted()
        val p95Ms = sorted[(sorted.size * 0.95).roundToInt().coerceIn(0, sorted.lastIndex)] / 1_000_000.0
        assertTrue("Emoji offline search P95 must be < 10ms, got $p95Ms", p95Ms < 10.0)

        // Favorites add/remove + incognito isolation
        val fav1 = RecentUsageStore.toggleFavorite(context, "😀")
        assertEquals(listOf("😀"), fav1)
        val fav2 = RecentUsageStore.toggleFavorite(context, "☕")
        assertEquals(listOf("☕", "😀"), fav2)
        assertEquals(listOf("😀"), RecentUsageStore.toggleFavorite(context, "☕"))

        IncognitoState.manual = true
        val blocked = RecentUsageStore.toggleFavorite(context, "🔥")
        assertFalse("🔥" in blocked)
        IncognitoState.manual = false
    }

    @Test
    fun clipboardSmartClassificationAndPrivacyBounds() {
        fun card(text: String) = ClipboardCard.Text(ClipboardItem(id = 1, text = text, timestamp = 1L))
        assertTrue(clipboardMatches(card("https://api.deepseek.com/chat/completions"), ClipboardFilter.LINK))
        assertTrue(clipboardMatches(card("contact@volare.im"), ClipboardFilter.EMAIL))
        assertTrue(clipboardMatches(card("联系电话 138-0013-8000"), ClipboardFilter.PHONE))
        assertTrue(clipboardMatches(card("上海市浦东新区张江路888号"), ClipboardFilter.ADDRESS))
        assertTrue(clipboardMatches(card("会议安排在 2026-11-26 下午"), ClipboardFilter.DATE))
        assertTrue(clipboardMatches(card("截止日期 11月26日"), ClipboardFilter.DATE))
        assertFalse(clipboardMatches(card("验证码 482910"), ClipboardFilter.PHONE))
    }

    @Test
    fun personalDictValidationRollbackAndEntityImport() {
        val initialText = "初始词\tcsc\t10\n"
        val ok1 = PersonalDictManager.importCustomPhrasesValidated(
            context = context,
            rawBytes = initialText.toByteArray(Charsets.UTF_8),
            schemaId = "double_pinyin_flypy",
            merge = false,
        )
        assertTrue(ok1.success)
        assertEquals(1, ok1.importedCount)

        // Domain terms, names, companies, abbreviations
        val batchText = """
            # Volare Phase 6 test entities
            小鹤双拼	xhsp	100
            陈明远	cmy	80
            星澜科技	xlkj	80
            DeepSeek	deepseek	90
            SDK	sdk	70
        """.trimIndent()
        val ok2 = PersonalDictManager.importCustomPhrasesValidated(
            context = context,
            rawBytes = batchText.toByteArray(Charsets.UTF_8),
            schemaId = "double_pinyin_flypy",
            merge = true,
        )
        assertTrue(ok2.success)
        assertEquals(5, ok2.importedCount)

        // Corrupt binary payload -> MUST fail AND keep existing 6 entries untouched
        val corruptRes = PersonalDictManager.importCustomPhrasesValidated(
            context = context,
            rawBytes = byteArrayOf(0x00, 0x01, 0x02, 0x7F, 0x55),
            schemaId = "double_pinyin_flypy",
            merge = false,
        )
        assertFalse(corruptRes.success)
        val afterCorrupt = PersonalDictManager.loadCustomPhrases(context, "double_pinyin_flypy")
        assertEquals(6, afterCorrupt.size)
        assertTrue(afterCorrupt.any { it.word == "星澜科技" })
        assertTrue(afterCorrupt.any { it.word == "DeepSeek" })
    }

    @Test
    fun localPipelineP95Under100msAndUnblockedBySlowAi() {
        // Slow local HTTP server sleeping 1.5s to ensure background AI never stalls local processing
        val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
        val stopped = AtomicBoolean(false)
        val pool = Executors.newCachedThreadPool()
        pool.execute {
            while (!stopped.get()) {
                val conn = runCatching { socket.accept() }.getOrNull() ?: break
                pool.execute {
                    conn.use { s ->
                        val input = s.getInputStream()
                        val buf = ByteArrayOutputStream()
                        var p4 = 0
                        while (true) {
                            val b = input.read()
                            if (b < 0) break
                            buf.write(b)
                            p4 = (p4 shl 8) or (b and 0xFF)
                            if (p4 == 0x0D0A0D0A) break
                        }
                        Thread.sleep(1500)
                        val body = "{\"choices\":[{\"message\":{\"content\":\"{}\"}}]}".toByteArray()
                        val hdr = "HTTP/1.1 200 OK\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        s.getOutputStream().write(hdr.toByteArray())
                        s.getOutputStream().write(body)
                        s.getOutputStream().flush()
                    }
                }
            }
        }

        try {
            DeepSeekKeyVault.saveApiKey(context, "sk-test-nonblocking-12345678")
            DeepSeekConfig.setBaseUrl(context, "http://127.0.0.1:${socket.localPort}")
            DeepSeekConfig.setConsentAccepted(context, true)
            DeepSeekConfig.setMasterEnabled(context, true)
            DeepSeekConfig.setAutoCorrectEnabled(context, true)
            DeepSeekConfig.setDebounceMs(context, 300L)

            val coordinator = DeepSeekAutoCorrectionCoordinator(ioDispatcher = Dispatchers.IO, mainDispatcher = Dispatchers.Default)
            val normalInfo = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
            val state = CandidateState(candidates = listOf("我们", "我门"), inputText = "wome", isComposing = true, engineRevision = 1L)
            coordinator.onComposingUpdated(context, normalInfo, state, "double_pinyin_flypy", leftContext = "你好", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})

            // Benchmark 200 local touch + contextual reranker updates concurrently
            val rects = ('a'..'z').mapIndexed { idx, ch ->
                ch to LetterKeyRect(x = (idx % 10) * 100f, y = (idx / 10) * 140f, width = 96f, height = 136f)
            }.toMap()
            val adaptation = TouchAdaptationModel()
            val entityStore = PersonalEntityStore()
            val cands = (0 until 6).map { i ->
                ContextualCandidateReranker.RerankCandidateInput(text = "词$i", baseScore = 10.0 - i * 0.2)
            }
            val timesNs = LongArray(200)
            repeat(200) { i ->
                val t0 = System.nanoTime()
                val rectW = rects.getValue('w')
                val obs = TouchProbabilityModel.scoreTouchAdapted(
                    typedKey = 'w',
                    touchX = rectW.x + rectW.width * 0.5f,
                    touchY = rectW.y + rectW.height * 0.5f,
                    rects = rects,
                    posture = InputPosture.PORTRAIT_TWO_HAND,
                    adaptation = adaptation,
                    mode = PersonalizationMode.ACTIVE,
                )
                val out = ContextualCandidateReranker.rerank(
                    candidates = cands,
                    ctx = ContextualCandidateReranker.RerankContext(leftContext = "今天", scene = EditorScene.CHAT),
                    entityStore = entityStore,
                    mode = PersonalizationMode.ACTIVE,
                )
                timesNs[i] = System.nanoTime() - t0
                assertTrue(obs.candidates.isNotEmpty() && out.size == 6)
            }
            coordinator.cancelAll()

            val sorted = timesNs.sorted()
            val p50Ms = sorted[sorted.size / 2] / 1_000_000.0
            val p95Ms = sorted[(sorted.size * 0.95).roundToInt().coerceIn(0, sorted.lastIndex)] / 1_000_000.0
            val maxMs = sorted.last() / 1_000_000.0
            println(String.format(java.util.Locale.US, "PHASE6_LOCAL_LATENCY | runs=200 p50=%.3fms p95=%.3fms max=%.3fms", p50Ms, p95Ms, maxMs))
            assertTrue("Local P95 latency must stay <= 100ms (observed=$p95Ms)", p95Ms <= 100.0)
            assertTrue("Local Max latency must stay <= 100ms (observed=$maxMs)", maxMs <= 100.0)
        } finally {
            stopped.set(true)
            runCatching { socket.close() }
            pool.shutdownNow()
        }
    }
}
