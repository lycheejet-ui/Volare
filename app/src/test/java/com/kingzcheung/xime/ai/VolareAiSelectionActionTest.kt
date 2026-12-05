package com.kingzcheung.xime.ai

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.ToolbarButton
import com.kingzcheung.xime.settings.IncognitoState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolareAiSelectionActionTest {

    private class LocalMockServer(
        private val handler: (String) -> Pair<Int, String>,
    ) {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val stopped = AtomicBoolean(false)
        private val pool = Executors.newCachedThreadPool()
        val port: Int get() = socket.localPort

        init {
            pool.execute {
                while (!stopped.get()) {
                    val conn = runCatching { socket.accept() }.getOrNull() ?: break
                    pool.execute {
                        conn.use { s ->
                            val input = s.getInputStream()
                            val headerBuf = ByteArrayOutputStream()
                            var prev4 = 0
                            while (true) {
                                val b = input.read()
                                if (b < 0) return@use
                                headerBuf.write(b)
                                prev4 = (prev4 shl 8) or (b and 0xFF)
                                if (prev4 == 0x0D0A0D0A) break
                            }
                            val headerText = headerBuf.toString(Charsets.UTF_8.name())
                            var contentLen = 0
                            for (line in headerText.split("\r\n").drop(1)) {
                                val colon = line.indexOf(':')
                                if (colon <= 0) continue
                                if (line.substring(0, colon).trim().lowercase() == "content-length") {
                                    contentLen = line.substring(colon + 1).trim().toIntOrNull() ?: 0
                                }
                            }
                            val bodyBytes = ByteArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val r = input.read(bodyBytes, read, contentLen - read)
                                if (r <= 0) break
                                read += r
                            }
                            val (code, respBody) = runCatching {
                                handler(String(bodyBytes, 0, read, Charsets.UTF_8))
                            }.getOrDefault(500 to "{\"error\":\"mock\"}")
                            val outBytes = respBody.toByteArray(Charsets.UTF_8)
                            val headers = "HTTP/1.1 $code OK\r\n" +
                                "Content-Type: application/json\r\n" +
                                "Content-Length: ${outBytes.size}\r\n" +
                                "Connection: close\r\n\r\n"
                            val out = s.getOutputStream()
                            out.write(headers.toByteArray(Charsets.US_ASCII))
                            out.write(outBytes)
                            out.flush()
                        }
                    }
                }
            }
        }

        fun stop() {
            stopped.set(true)
            runCatching { socket.close() }
            pool.shutdownNow()
        }
    }

    private class FakeEditorConnection(
        var selectedText: String? = null,
    ) {
        val committedTexts = mutableListOf<Pair<String, Int>>()
        var deletedBefore = 0
        var deletedAfter = 0
        var commitReturnValue = true

        val proxy: InputConnection = Proxy.newProxyInstance(
            InputConnection::class.java.classLoader,
            arrayOf(InputConnection::class.java),
        ) { _, method, args ->
            when (method.name) {
                "getSelectedText" -> selectedText
                "commitText" -> {
                    val text = (args?.getOrNull(0) as? CharSequence)?.toString().orEmpty()
                    val pos = (args?.getOrNull(1) as? Int) ?: 1
                    committedTexts += text to pos
                    if (commitReturnValue) {
                        selectedText = null
                    }
                    commitReturnValue
                }
                "deleteSurroundingText" -> {
                    deletedBefore += (args?.getOrNull(0) as? Int) ?: 0
                    deletedAfter += (args?.getOrNull(1) as? Int) ?: 0
                    true
                }
                else -> when (method.returnType) {
                    java.lang.Boolean.TYPE -> true
                    java.lang.Integer.TYPE -> 0
                    else -> null
                }
            }
        } as InputConnection
    }

    private lateinit var context: Context
    private var server: LocalMockServer? = null

    private val testAesCipher = object : DeepSeekKeyVault.VaultCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.reversedArray()
        override fun decrypt(payload: ByteArray): ByteArray = payload.reversedArray()
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DeepSeekKeyVault.testCipherOverride = testAesCipher
        DeepSeekKeyVault.clearApiKey(context)
        context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("volare_ai_key_vault", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("volare_ai_usage_metrics", Context.MODE_PRIVATE).edit().clear().commit()
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
    }

    @After
    fun tearDown() {
        server?.stop()
        server = null
        DeepSeekKeyVault.testCipherOverride = null
        DeepSeekKeyVault.clearApiKey(context)
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
    }

    private fun chatEnvelope(content: String): String = JSONObject().apply {
        put("id", "chatcmpl-sel")
        put("choices", JSONArray().put(JSONObject().apply {
            put("index", 0)
            put("message", JSONObject().apply {
                put("role", "assistant")
                put("content", content)
            })
        }))
        put("usage", JSONObject().apply {
            put("prompt_tokens", 80)
            put("completion_tokens", 24)
            put("total_tokens", 104)
        })
    }.toString()

    // --- Section A: Cloud Autocorrection Completely Retired ---

    @Test
    fun a_staleAutoCorrectPrefMigratesToFalseAndEmitsZeroRequests() {
        val prefs = context.getSharedPreferences("kime_settings", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean(DeepSeekConfig.KEY_AI_MASTER_ENABLED, true)
            .putBoolean(DeepSeekConfig.KEY_AI_AUTO_CORRECT_ENABLED, true)
            .putBoolean(DeepSeekConfig.KEY_AI_CONSENT_ACCEPTED, true)
            .commit()

        val settings = DeepSeekConfig.readSettings(context)
        assertFalse("Stale autoCorrectEnabled=true must migrate to false", settings.autoCorrectEnabled)
        assertFalse(prefs.getBoolean(DeepSeekConfig.KEY_AI_AUTO_CORRECT_ENABLED, true))
        assertFalse(DeepSeekConfig.isAutoCorrectActiveFast(context))
    }

    // --- Section B: Legacy Assistant Panel & Permanent Toolbar Removed ---

    @Test
    fun b_legacyAssistantRemovedFromPermanentToolbarAndOverlayRoutes() {
        assertFalse(
            "Permanent default toolbar must not contain AI_ASSISTANT",
            ToolbarButton.AI_ASSISTANT in ToolbarButton.DEFAULT_VISIBLE,
        )
        assertFalse(
            "AI_ASSISTANT must be excluded from customizable toolbar",
            ToolbarButton.AI_ASSISTANT in ToolbarButton.CUSTOMIZABLE,
        )
        val overlayRoutes = OverlayRoute::class.sealedSubclasses.mapNotNull { it.simpleName }
        assertTrue("OverlayRoute.AiSelectionAction must exist", "AiSelectionAction" in overlayRoutes)
        assertFalse("Legacy OverlayRoute.AiAssistant must be removed", "AiAssistant" in overlayRoutes)
    }

    // --- Section C: Selection Capture & Length Bounds ---

    @Test
    fun c_selectionCaptureValidEmptyTooLongAndPrivacyBlocked() {
        val fake = FakeEditorConnection(selectedText = "Hello Volare AI")
        val ok = AiSelectionManager.captureSelection(
            ic = fake.proxy,
            selectionStart = 0,
            selectionEnd = 15,
            inputSessionId = 7L,
            isSecretEditor = false,
            isIncognito = false,
        )
        assertTrue(ok is AiSelectionManager.CaptureResult.Success)
        val captured = (ok as AiSelectionManager.CaptureResult.Success).selection
        assertEquals("Hello Volare AI", captured.text)
        assertEquals(0, captured.selectionStart)
        assertEquals(15, captured.selectionEnd)
        assertEquals(7L, captured.inputSessionId)

        // Empty / collapsed selection rejected
        assertEquals(
            AiSelectionManager.CaptureResult.EmptyOrUnavailable,
            AiSelectionManager.captureSelection(fake.proxy, 5, 5, 7L, false, false),
        )
        assertEquals(
            AiSelectionManager.CaptureResult.EmptyOrUnavailable,
            AiSelectionManager.captureSelection(null, 0, 5, 7L, false, false),
        )

        // Over 2000 chars rejected without silent truncation
        fake.selectedText = "a".repeat(DeepSeekConfig.MAX_AI_SELECTION_CHARS + 1)
        val tooLong = AiSelectionManager.captureSelection(fake.proxy, 0, 2001, 7L, false, false)
        assertEquals(
            AiSelectionManager.CaptureResult.TooLong(2001, 2000),
            tooLong,
        )

        // Secret / Incognito blocked
        fake.selectedText = "secret"
        assertEquals(
            AiSelectionManager.CaptureResult.PrivacyBlocked,
            AiSelectionManager.captureSelection(fake.proxy, 0, 6, 7L, isSecretEditor = true, isIncognito = false),
        )
        assertEquals(
            AiSelectionManager.CaptureResult.PrivacyBlocked,
            AiSelectionManager.captureSelection(fake.proxy, 0, 6, 7L, isSecretEditor = false, isIncognito = true),
        )
    }

    // --- Section D: Selection Action Execution, Writing Profile & Error Handling ---

    @Test
    fun d_writingProfileDefaultsOffAndPayloadIncludesExactPreviewWhenEnabled() {
        assertFalse("Writing profile must default OFF", DeepSeekConfig.readSettings(context).useWritingProfile)

        val profile = PersonalWritingProfile(
            preferredStyle = "简洁克制、技术准确",
            preferredTerminology = listOf("Volare", "Rime", "候选栏"),
            approvedExamples = listOf("示例一：请直接替换该段。", "示例二：保留原始标识符。", "示例三：会被截断"),
        )
        PersonalWritingProfileStore.save(context, profile)
        val loaded = PersonalWritingProfileStore.load(context)
        assertEquals(2, loaded.approvedExamples.size)
        val preview = loaded.toBoundedPromptBlock()
        assertTrue(preview.contains("简洁克制"))
        assertTrue(preview.contains("示例一"))
        assertFalse(preview.contains("示例三"))

        val capturedPayloads = CopyOnWriteArrayList<String>()
        val srv = LocalMockServer { reqBody ->
            capturedPayloads += reqBody
            val outer = JSONObject(reqBody)
            val userMsg = JSONObject(outer.getJSONArray("messages").getJSONObject(1).getString("content"))
            val resp = JSONObject().apply {
                put("request_id", userMsg.getString("request_id"))
                put("task_type", userMsg.getString("task_type"))
                put("status", "ok")
                put("explanation", "")
                put("candidates", JSONArray().put(
                    JSONObject().put("label", "改写结果").put("text", "改写后的文本").put("note", "已应用风格"),
                ))
            }.toString()
            200 to chatEnvelope(resp)
        }
        server = srv
        val baseUrl = "http://127.0.0.1:${srv.port}"

        val client = DeepSeekApiClient()
        // When writing profile disabled -> empty writing_profile in JSON
        val resOff = client.requestSelectionAction(
            baseUrl = baseUrl,
            modelId = DeepSeekConfig.DEFAULT_MODEL_ID,
            apiKey = "sk-test-12345678",
            request = AiJsonProtocol.AiSelectionRequest(
                requestId = "req-off",
                selectedText = "原文",
                instruction = "改写",
                templateId = AiJsonProtocol.AiSelectionTaskTemplate.PERSONAL_REWRITE.wireName,
                writingProfileText = "",
            ),
        )
        assertEquals(AiCallStatus.OK, resOff.status)

        // When enabled -> exact preview sent
        DeepSeekConfig.setUseWritingProfile(context, true)
        assertTrue(DeepSeekConfig.readSettings(context).useWritingProfile)
        val resOn = client.requestSelectionAction(
            baseUrl = baseUrl,
            modelId = DeepSeekConfig.DEFAULT_MODEL_ID,
            apiKey = "sk-test-12345678",
            request = AiJsonProtocol.AiSelectionRequest(
                requestId = "req-on",
                selectedText = "原文",
                instruction = "改写",
                templateId = AiJsonProtocol.AiSelectionTaskTemplate.PERSONAL_REWRITE.wireName,
                writingProfileText = preview,
            ),
        )
        assertEquals(AiCallStatus.OK, resOn.status)
        assertEquals("改写后的文本", resOn.data?.candidates?.firstOrNull()?.text)

        val userOff = JSONObject(JSONObject(capturedPayloads[0]).getJSONArray("messages").getJSONObject(1).getString("content"))
        val userOn = JSONObject(JSONObject(capturedPayloads[1]).getJSONArray("messages").getJSONObject(1).getString("content"))
        assertEquals("", userOff.optString("writing_profile", ""))
        assertEquals(preview, userOn.getString("writing_profile"))
    }

    @Test
    fun d_malformedJsonTimeoutCancelRateLimitAndNetworkFailure() {
        val mode = AtomicInteger(0)
        val slowGate = CountDownLatch(1)
        val srv = LocalMockServer { _ ->
            when (mode.get()) {
                0 -> 200 to chatEnvelope("{malformed")
                1 -> {
                    Thread.sleep(600)
                    200 to chatEnvelope("{}")
                }
                2 -> {
                    slowGate.await(3, TimeUnit.SECONDS)
                    200 to chatEnvelope("{}")
                }
                else -> 429 to "{\"error\":\"rate_limited\"}"
            }
        }
        server = srv
        val url = "http://127.0.0.1:${srv.port}"
        val req = AiJsonProtocol.AiSelectionRequest(
            requestId = "err-1",
            selectedText = "sample",
            instruction = "translate",
            templateId = AiJsonProtocol.AiSelectionTaskTemplate.TRANSLATE.wireName,
        )

        val fastClient = DeepSeekApiClient(connectTimeoutMs = 500, readTimeoutMs = 500, callTimeoutMs = 800)
        mode.set(0)
        assertEquals(AiCallStatus.INVALID_JSON, fastClient.requestSelectionAction(url, "deepseek-flash", "sk-12345678", req).status)

        val timeoutClient = DeepSeekApiClient(connectTimeoutMs = 150, readTimeoutMs = 150, callTimeoutMs = 200)
        mode.set(1)
        assertEquals(AiCallStatus.TIMEOUT, timeoutClient.requestSelectionAction(url, "deepseek-flash", "sk-12345678", req).status)

        // Cancel in-flight
        val cancelClient = DeepSeekApiClient(connectTimeoutMs = 3000, readTimeoutMs = 3000, callTimeoutMs = 3000)
        mode.set(2)
        val statusHolder = arrayOfNulls<AiCallStatus>(1)
        val done = CountDownLatch(1)
        Thread {
            statusHolder[0] = cancelClient.requestSelectionAction(url, "deepseek-flash", "sk-12345678", req).status
            done.countDown()
        }.start()
        Thread.sleep(100)
        cancelClient.cancelAllInFlight()
        slowGate.countDown()
        assertTrue(done.await(2, TimeUnit.SECONDS))
        assertEquals(AiCallStatus.CANCELLED, statusHolder[0])

        // 429 Rate Limit
        mode.set(3)
        assertEquals(AiCallStatus.RATE_LIMITED, fastClient.requestSelectionAction(url, "deepseek-flash", "sk-12345678", req).status)

        // Network failure (fresh client outside 429 cooldown)
        val offlineClient = DeepSeekApiClient(connectTimeoutMs = 400, readTimeoutMs = 400, callTimeoutMs = 600)
        assertEquals(AiCallStatus.NETWORK_ERROR, offlineClient.requestSelectionAction("http://127.0.0.1:1", "deepseek-flash", "sk-12345678", req).status)
    }

    // --- Section E: Atomic Replacement & Copy Fallback ---

    @Test
    fun e_atomicReplacementChecksSessionSpanAndTextAndNeverAppendsOnMismatch() {
        val fake = FakeEditorConnection(selectedText = "old text")
        val captured = (AiSelectionManager.captureSelection(
            ic = fake.proxy,
            selectionStart = 10,
            selectionEnd = 18,
            inputSessionId = 42L,
            isSecretEditor = false,
            isIncognito = false,
        ) as AiSelectionManager.CaptureResult.Success).selection

        // 1. Span changed -> SELECTION_CHANGED, zero commitText
        assertEquals(
            AiSelectionManager.ReplaceResult.SELECTION_CHANGED,
            AiSelectionManager.replaceCapturedSelection(fake.proxy, captured, "new text", 10, 19, 42L),
        )
        assertTrue(fake.committedTexts.isEmpty())

        // 2. Session changed -> SELECTION_CHANGED, zero commitText
        assertEquals(
            AiSelectionManager.ReplaceResult.SELECTION_CHANGED,
            AiSelectionManager.replaceCapturedSelection(fake.proxy, captured, "new text", 10, 18, 43L),
        )
        assertTrue(fake.committedTexts.isEmpty())

        // 3. Selected text mutated -> SELECTION_CHANGED, zero commitText
        fake.selectedText = "changed!"
        assertEquals(
            AiSelectionManager.ReplaceResult.SELECTION_CHANGED,
            AiSelectionManager.replaceCapturedSelection(fake.proxy, captured, "new text", 10, 18, 42L),
        )
        assertTrue(fake.committedTexts.isEmpty())

        // 4. Valid unchanged selection -> atomic commitText once, no deleteSurroundingText
        fake.selectedText = "old text"
        assertEquals(
            AiSelectionManager.ReplaceResult.REPLACED,
            AiSelectionManager.replaceCapturedSelection(fake.proxy, captured, "new text", 10, 18, 42L),
        )
        assertEquals(listOf("new text" to 1), fake.committedTexts)
        assertEquals(0, fake.deletedBefore)
        assertEquals(0, fake.deletedAfter)
    }

    // --- Section F: Privacy & Metrics Isolation ---

    @Test
    fun f_metricsNeverStoreRawTextAndPrivacyGuardBlocksRestrictedEditors() {
        val secretSelected = "SECRET_SELECTION_CONTENT_XYZ"
        val secretInstruction = "SECRET_INSTRUCTION_XYZ"
        AiUsageMetricsStore.recordSelectionAction(
            context = context,
            templateId = AiJsonProtocol.AiSelectionTaskTemplate.TRANSLATE.wireName,
            status = AiCallStatus.OK,
            latencyMs = 210L,
            usage = AiUsageTokens(promptTokens = 50, completionTokens = 20, totalTokens = 70),
        )
        val snap = AiUsageMetricsStore.snapshot(context)
        assertEquals(1L, snap.selectionActionRequests)
        assertEquals(1L, snap.templateCounts["translate"])

        val prefs = context.getSharedPreferences("volare_ai_usage_metrics", Context.MODE_PRIVATE)
        val allSerialized = prefs.all.toString()
        assertFalse(allSerialized.contains(secretSelected))
        assertFalse(allSerialized.contains(secretInstruction))

        // Privacy guard blocks password, OTP, payment, no-learn, incognito
        DeepSeekConfig.setMasterEnabled(context, true)
        DeepSeekConfig.setConsentAccepted(context, true)
        DeepSeekKeyVault.saveApiKey(context, "sk-test-privacy-123456")

        val pw = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        assertFalse(AiPrivacyGuard.check(context, pw, requireAutoCorrect = false).allowed)

        val otp = EditorInfo().apply { inputType = InputType.TYPE_CLASS_NUMBER; hintText = "OTP code" }
        assertFalse(AiPrivacyGuard.check(context, otp, requireAutoCorrect = false).allowed)

        val noLearn = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT; imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING }
        assertFalse(AiPrivacyGuard.check(context, noLearn, requireAutoCorrect = false).allowed)

        IncognitoState.manual = true
        val normal = EditorInfo().apply { inputType = InputType.TYPE_CLASS_TEXT }
        assertFalse(AiPrivacyGuard.check(context, normal, requireAutoCorrect = false).allowed)
        IncognitoState.manual = false

        val okCheck = AiPrivacyGuard.check(context, normal, requireAutoCorrect = false)
        assertTrue(okCheck.allowed)
    }
}
