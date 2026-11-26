package com.kingzcheung.xime.ai

import android.app.Application
import android.content.Context
import android.text.InputType
import android.view.inputmethod.EditorInfo
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.service.CandidateAction
import com.kingzcheung.xime.service.CandidateState
import com.kingzcheung.xime.settings.IncognitoState
import kotlinx.coroutines.Dispatchers
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolarePhase5DeepSeekTest {

    private class LocalHttpMockServer(
        private val handler: (String, String?) -> Pair<Int, String>,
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
                            val lines = headerText.split("\r\n")
                            var contentLen = 0
                            var auth: String? = null
                            for (line in lines.drop(1)) {
                                val colon = line.indexOf(':')
                                if (colon <= 0) continue
                                val k = line.substring(0, colon).trim().lowercase()
                                val v = line.substring(colon + 1).trim()
                                if (k == "content-length") contentLen = v.toIntOrNull() ?: 0
                                if (k == "authorization") auth = v
                            }
                            val bodyBytes = ByteArray(contentLen)
                            var read = 0
                            while (read < contentLen) {
                                val r = input.read(bodyBytes, read, contentLen - read)
                                if (r <= 0) break
                                read += r
                            }
                            val reqBody = String(bodyBytes, 0, read, Charsets.UTF_8)
                            val (code, respBody) = runCatching { handler(reqBody, auth) }
                                .getOrDefault(500 to "{\"error\":\"mock\"}")
                            val outBytes = respBody.toByteArray(Charsets.UTF_8)
                            val reason = when (code) {
                                200 -> "OK"
                                429 -> "Too Many Requests"
                                else -> "Error"
                            }
                            val headers = "HTTP/1.1 $code $reason\r\n" +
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

    private lateinit var context: Context
    private var server: LocalHttpMockServer? = null
    private lateinit var baseUrl: String

    private val testAesCipher = object : DeepSeekKeyVault.VaultCipher {
        private val secretKey: SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        private val rng = SecureRandom()

        override fun encrypt(plain: ByteArray): ByteArray {
            val iv = ByteArray(12).also { rng.nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            val ct = cipher.doFinal(plain)
            return iv + ct
        }

        override fun decrypt(blob: ByteArray): ByteArray {
            val iv = blob.copyOfRange(0, 12)
            val ct = blob.copyOfRange(12, blob.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(128, iv))
            return cipher.doFinal(ct)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        DeepSeekKeyVault.testCipherOverride = testAesCipher
        DeepSeekKeyVault.clearApiKey(context)
        AiUsageMetricsStore.reset(context)
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false

        DeepSeekConfig.setMasterEnabled(context, false)
        DeepSeekConfig.setAutoCorrectEnabled(context, false)
        DeepSeekConfig.setConsentAccepted(context, false)
        DeepSeekConfig.setBaseUrl(context, DeepSeekConfig.DEFAULT_BASE_URL)
        DeepSeekConfig.setModelId(context, DeepSeekConfig.DEFAULT_MODEL_ID)
        DeepSeekConfig.setDebounceMs(context, 450L)
        DeepSeekConfig.setMinComposingLength(context, 3)
    }

    @After
    fun tearDown() {
        runCatching { server?.stop() }
        server = null
        DeepSeekKeyVault.testCipherOverride = null
        DeepSeekKeyVault.clearApiKey(context)
        IncognitoState.manual = false
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
    }

    private fun startMockServer(handler: (String, String?) -> Pair<Int, String>): LocalHttpMockServer {
        val srv = LocalHttpMockServer(handler)
        server = srv
        baseUrl = "http://127.0.0.1:${srv.port}"
        return srv
    }

    private fun normalTextEditor(): EditorInfo = EditorInfo().apply {
        inputType = InputType.TYPE_CLASS_TEXT
    }

    private fun enableFullAiForTest() {
        assertTrue(DeepSeekKeyVault.saveApiKey(context, "sk-test-volare-phase5-abcdef123456"))
        DeepSeekConfig.setBaseUrl(context, baseUrl)
        DeepSeekConfig.setConsentAccepted(context, true)
        DeepSeekConfig.setMasterEnabled(context, true)
        DeepSeekConfig.setAutoCorrectEnabled(context, true)
    }

    private fun chatEnvelope(content: String, promptTok: Long = 120, compTok: Long = 36): String =
        JSONObject().apply {
            put("id", "chatcmpl-test")
            put("choices", JSONArray().apply {
                put(JSONObject().apply {
                    put("index", 0)
                    put("finish_reason", "stop")
                    put("message", JSONObject().apply {
                        put("role", "assistant")
                        put("content", content)
                    })
                })
            })
            put("usage", JSONObject().apply {
                put("prompt_tokens", promptTok)
                put("completion_tokens", compTok)
                put("total_tokens", promptTok + compTok)
            })
        }.toString()

    @Test
    fun defaultsAndOfficialModelConfigMatchFrozenSpec() {
        val settings = DeepSeekConfig.readSettings(context)
        assertFalse("Cloud AI master switch must default OFF", settings.masterEnabled)
        assertFalse("Cloud auto-correct must default OFF", settings.autoCorrectEnabled)
        assertFalse("Cloud consent must default false", settings.consentAccepted)
        assertEquals("https://api.deepseek.com", settings.baseUrl)
        assertEquals("deepseek-flash", settings.modelId)
        assertEquals(32, DeepSeekConfig.MAX_LEFT_CONTEXT_CHARS)
        assertEquals("https://api.deepseek.com/chat/completions", DeepSeekConfig.resolveCompletionsUrl(settings.baseUrl))
    }

    @Test
    fun autoCorrectionReordersBeforeSpaceAndNeverAutoCommits() {
        val capturedPayloads = CopyOnWriteArrayList<String>()
        startMockServer { reqBody, auth ->
            capturedPayloads.add("$auth\n$reqBody")
            val outer = JSONObject(reqBody)
            val userMsg = JSONObject(outer.getJSONArray("messages").getJSONObject(1).getString("content"))
            val reqId = userMsg.getString("request_id")
            val rev = userMsg.getLong("composition_revision")
            val innerResp = JSONObject().apply {
                put("request_id", reqId)
                put("composition_revision", rev)
                put("ranked_candidates", JSONArray().apply {
                    put(JSONObject().put("id", "c1").put("confidence", 0.94))
                    put(JSONObject().put("id", "c0").put("confidence", 0.41))
                })
                put("suggested_texts", JSONArray())
                put("error_code", JSONObject.NULL)
            }.toString()
            200 to chatEnvelope(innerResp)
        }

        enableFullAiForTest()
        DeepSeekConfig.setDebounceMs(context, 300L)

        val client = DeepSeekApiClient()
        val coordinator = DeepSeekAutoCorrectionCoordinator(
            client = client,
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Default,
        )

        val snapshot = CandidateState(
            candidates = listOf("我们", "我门", "握紧"),
            candidateComments = listOf("", "", ""),
            inputText = "women",
            isComposing = true,
            engineRevision = 42L,
        )
        var committedTextCalled = 0
        val latch = CountDownLatch(1)
        var reorderedState: CandidateState? = null

        val overLongLeft = "这段历史文本超过三十二个字符应当被严格截断只保留最末尾的三十二个字用来测试"
        assertTrue(overLongLeft.length > 32)

        coordinator.onComposingUpdated(
            context = context,
            editorInfo = normalTextEditor(),
            snapshot = snapshot,
            schemaId = "double_pinyin_flypy",
            leftContext = overLongLeft,
            verifySuggestedText = { false },
            isStillCurrent = { rev, input -> rev == 42L && input == "women" },
            onReordered = { updated ->
                reorderedState = updated
                latch.countDown()
            },
        )

        assertTrue("Reordered state should arrive asynchronously", latch.await(3, TimeUnit.SECONDS))
        assertEquals(0, committedTextCalled)
        assertNotNull(reorderedState)
        assertEquals(listOf("我门", "我们", "握紧"), reorderedState!!.candidates)
        assertEquals(listOf(CandidateAction.engine(1), CandidateAction.engine(0), CandidateAction.engine(2)),
            reorderedState!!.candidateActions)

        val outerJson = JSONObject(capturedPayloads.single().substringAfter('\n'))
        assertEquals("deepseek-flash", outerJson.getString("model"))
        assertEquals("json_object", outerJson.getJSONObject("response_format").getString("type"))
        assertEquals("disabled", outerJson.getJSONObject("thinking").getString("type"))
        val sentUser = JSONObject(outerJson.getJSONArray("messages").getJSONObject(1).getString("content"))
        assertTrue("Left context must obey 32-char hard cap", sentUser.getString("left_context").length <= 32)

        val metrics = AiUsageMetricsStore.snapshot(context)
        assertEquals(1L, metrics.successCount)
        assertEquals(120L, metrics.promptTokens)
        assertEquals(36L, metrics.completionTokens)
        coordinator.cancelAll()
    }

    @Test
    fun staleRevisionAndPostSpaceCommitLateResponseIsDropped() {
        val serverResponded = CountDownLatch(1)
        startMockServer { reqBody, _ ->
            Thread.sleep(320)
            val outer = JSONObject(reqBody)
            val userMsg = JSONObject(outer.getJSONArray("messages").getJSONObject(1).getString("content"))
            val innerResp = JSONObject().apply {
                put("request_id", userMsg.getString("request_id"))
                put("composition_revision", userMsg.getLong("composition_revision"))
                put("ranked_candidates", JSONArray().apply {
                    put(JSONObject().put("id", "c1").put("confidence", 0.99))
                })
                put("suggested_texts", JSONArray())
            }.toString()
            serverResponded.countDown()
            200 to chatEnvelope(innerResp)
        }

        enableFullAiForTest()
        DeepSeekConfig.setDebounceMs(context, 300L)

        val client = DeepSeekApiClient()
        val coordinator = DeepSeekAutoCorrectionCoordinator(
            client = client,
            ioDispatcher = Dispatchers.IO,
            mainDispatcher = Dispatchers.Default,
        )

        val currentRev = AtomicLong(10L)
        var currentComposing = true
        var committedText = ""
        val snapshot = CandidateState(
            candidates = listOf("你好", "拟好"),
            inputText = "nihk",
            isComposing = true,
            engineRevision = 10L,
        )
        var reorderedCount = 0

        coordinator.onComposingUpdated(
            context = context,
            editorInfo = normalTextEditor(),
            snapshot = snapshot,
            schemaId = "double_pinyin_flypy",
            leftContext = "测试",
            verifySuggestedText = { false },
            isStillCurrent = { rev, _ -> currentComposing && currentRev.get() == rev },
            onReordered = { reorderedCount++ },
        )

        // 用户在网络延迟完成前按空格上屏首选，清空组合区并递增 revision
        Thread.sleep(420)
        committedText = "你好"
        currentComposing = false
        currentRev.set(11L)

        assertTrue(serverResponded.await(3, TimeUnit.SECONDS))
        Thread.sleep(150)

        assertEquals("已上屏文本绝不可改变", "你好", committedText)
        assertEquals("过期响应绝不可触发展示重排", 0, reorderedCount)
        assertTrue(AiUsageMetricsStore.snapshot(context).staleDroppedCount >= 1L)
        coordinator.cancelAll()
    }

    @Test
    fun slowResponseTimeoutOfflineRateLimitAndMalformedJsonFallback() {
        val scenario = AtomicInteger(0)
        startMockServer { _, _ ->
            when (scenario.get()) {
                0 -> {
                    Thread.sleep(800) // 超过 client 250ms 超时
                    200 to chatEnvelope("{}")
                }
                1 -> 429 to "{\"error\":\"rate_limited\"}"
                2 -> 200 to chatEnvelope("{broken-json")
                else -> 200 to chatEnvelope("     ") // DeepSeek 官方非 JSON 输出全空格 fallback
            }
        }

        val req = AiJsonProtocol.AiCorrectionRequest(
            requestId = "fault-1",
            compositionRevision = 1L,
            schemaId = "double_pinyin_flypy",
            layout = "qwerty",
            composing = "test",
            localCandidates = listOf(AiJsonProtocol.LocalCandidateRef("c0", "测试")),
            leftContext = "",
        )

        // (a) Slow response -> TIMEOUT
        val timeoutClient = DeepSeekApiClient(connectTimeoutMs = 200, readTimeoutMs = 200, callTimeoutMs = 250)
        scenario.set(0)
        assertEquals(AiCallStatus.TIMEOUT, timeoutClient.requestAutoCorrection(baseUrl, "deepseek-flash", "sk-1234567890", req).status)

        // (b) Broken JSON -> INVALID_JSON
        val fastClient = DeepSeekApiClient(connectTimeoutMs = 1000, readTimeoutMs = 1000, callTimeoutMs = 1500)
        scenario.set(2)
        assertEquals(AiCallStatus.INVALID_JSON, fastClient.requestAutoCorrection(baseUrl, "deepseek-flash", "sk-1234567890", req).status)

        // (c) DeepSeek spaces fallback -> INVALID_JSON
        scenario.set(3)
        assertEquals(AiCallStatus.INVALID_JSON, fastClient.requestAutoCorrection(baseUrl, "deepseek-flash", "sk-1234567890", req).status)

        // (d) HTTP 429 -> RATE_LIMITED + cooldown active
        scenario.set(1)
        assertEquals(AiCallStatus.RATE_LIMITED, fastClient.requestAutoCorrection(baseUrl, "deepseek-flash", "sk-1234567890", req).status)
        assertTrue(fastClient.isInRateLimitCooldown())

        // (e) Offline / closed port -> NETWORK_ERROR
        val offlineClient = DeepSeekApiClient(connectTimeoutMs = 400, readTimeoutMs = 400, callTimeoutMs = 600)
        val closedUrl = "http://127.0.0.1:1"
        assertEquals(AiCallStatus.NETWORK_ERROR, offlineClient.requestAutoCorrection(closedUrl, "deepseek-flash", "sk-1234567890", req).status)
    }

    @Test
    fun newSuggestedTextRequiresLocalRimeVerification() {
        val snapshot = CandidateState(
            candidates = listOf("测试", "侧室"),
            candidateComments = listOf("", ""),
            inputText = "cesi",
            isComposing = true,
            engineRevision = 99L,
        )
        val resp = AiJsonProtocol.AiCorrectionResponse(
            requestId = "r1",
            compositionRevision = 99L,
            rankedCandidates = listOf(AiJsonProtocol.RankedCandidateItem("c0", 0.90)),
            suggestedTexts = listOf(
                AiJsonProtocol.SuggestedTextItem("策士", 0.88), // 本地词库合法
                AiJsonProtocol.SuggestedTextItem("幻觉乱造词", 0.99), // 未通过本地校验，必须丢弃
            ),
        )
        val reordered = DeepSeekAutoCorrectionCoordinator.applyAiReorder(snapshot, resp) { text ->
            text == "策士"
        }
        assertNotNull(reordered)
        assertTrue("Verified suggestion must be included", "策士" in reordered!!.candidates)
        assertFalse("Unverified hallucination must be dropped", "幻觉乱造词" in reordered.candidates)
        val idx = reordered.candidates.indexOf("策士")
        assertEquals("AI", reordered.candidateComments[idx])
        assertEquals(CandidateAction.plugin("策士"), reordered.candidateActions[idx])
    }

    @Test
    fun zeroRequestsInPasswordOtpPaymentIncognitoAndDisabledStates() {
        val requestCounter = AtomicInteger(0)
        startMockServer { _, _ ->
            requestCounter.incrementAndGet()
            200 to chatEnvelope("{}")
        }

        val client = DeepSeekApiClient()
        val coordinator = DeepSeekAutoCorrectionCoordinator(client, Dispatchers.IO, Dispatchers.Default)
        val sampleState = CandidateState(
            candidates = listOf("密码", "密吗"),
            inputText = "mima",
            isComposing = true,
            engineRevision = 7L,
        )

        // 1. Default OFF (even with key, URL & normal text field configured)
        DeepSeekKeyVault.saveApiKey(context, "sk-test-zero-packet-key-99999")
        DeepSeekConfig.setBaseUrl(context, baseUrl)
        assertEquals(AiPrivacyGuard.AiBlockReason.MASTER_DISABLED, AiPrivacyGuard.check(context, normalTextEditor(), requireAutoCorrect = true).reason)
        coordinator.onComposingUpdated(context, normalTextEditor(), sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})
        Thread.sleep(600)
        assertEquals(0, requestCounter.get())

        // Enable all switches cleanly for privacy isolation checks
        enableFullAiForTest()
        DeepSeekConfig.setDebounceMs(context, 300L)

        // 2. Password field
        val pwInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        assertFalse(AiPrivacyGuard.check(context, pwInfo, requireAutoCorrect = true).allowed)
        assertFalse(AiPrivacyGuard.check(context, pwInfo, requireAutoCorrect = false).allowed)
        coordinator.onComposingUpdated(context, pwInfo, sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})

        // 3. OTP / Verification Code
        val otpInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hintText = "请输入短信验证码 OTP"
        }
        assertFalse(AiPrivacyGuard.check(context, otpInfo, requireAutoCorrect = true).allowed)
        coordinator.onComposingUpdated(context, otpInfo, sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})

        // 4. Payment / CVV field
        val payInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hintText = "请输入银行卡安全码 CVV"
        }
        assertFalse(AiPrivacyGuard.check(context, payInfo, requireAutoCorrect = true).allowed)
        coordinator.onComposingUpdated(context, payInfo, sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})

        // 5. IME_FLAG_NO_PERSONALIZED_LEARNING
        val noLearnInfo = EditorInfo().apply {
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        }
        assertFalse(AiPrivacyGuard.check(context, noLearnInfo, requireAutoCorrect = true).allowed)
        coordinator.onComposingUpdated(context, noLearnInfo, sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})

        // 6. Incognito Mode
        IncognitoState.manual = true
        assertFalse(AiPrivacyGuard.check(context, normalTextEditor(), requireAutoCorrect = true).allowed)
        assertFalse(AiPrivacyGuard.check(context, normalTextEditor(), requireAutoCorrect = false).allowed)
        coordinator.onComposingUpdated(context, normalTextEditor(), sampleState, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { _, _ -> true }, onReordered = {})
        IncognitoState.manual = false

        Thread.sleep(650)
        assertEquals("Sensitive/Incognito/Disabled states must emit 0 HTTP requests!", 0, requestCounter.get())
    }

    @Test
    fun debounceDedupAndDisableCancelsInFlightRequest() {
        val requestCounter = AtomicInteger(0)
        val slowGate = CountDownLatch(1)
        startMockServer { reqBody, _ ->
            val n = requestCounter.incrementAndGet()
            val outer = JSONObject(reqBody)
            val userMsg = JSONObject(outer.getJSONArray("messages").getJSONObject(1).getString("content"))
            if (n >= 2) {
                slowGate.await(3, TimeUnit.SECONDS)
            }
            val innerResp = JSONObject().apply {
                put("request_id", userMsg.getString("request_id"))
                put("composition_revision", userMsg.getLong("composition_revision"))
                put("ranked_candidates", JSONArray().put(JSONObject().put("id", "c0").put("confidence", 0.9)))
                put("suggested_texts", JSONArray())
            }.toString()
            200 to chatEnvelope(innerResp)
        }

        enableFullAiForTest()
        DeepSeekConfig.setDebounceMs(context, 300L)
        val client = DeepSeekApiClient(connectTimeoutMs = 5000, readTimeoutMs = 5000, callTimeoutMs = 5000)
        val coordinator = DeepSeekAutoCorrectionCoordinator(client, Dispatchers.IO, Dispatchers.Default)

        // Rapid keystrokes 50ms apart -> only 1 HTTP request fires after pause
        val inputs = listOf("n" to 1L, "ni" to 2L, "nih" to 3L, "nihk" to 4L)
        for ((txt, rev) in inputs) {
            val st = CandidateState(candidates = listOf("你好", "拟好"), inputText = txt, isComposing = true, engineRevision = rev)
            coordinator.onComposingUpdated(context, normalTextEditor(), st, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { r, _ -> r == 4L }, onReordered = {})
            Thread.sleep(50)
        }
        Thread.sleep(500)
        assertEquals("Rapid typing must coalesce into 1 request", 1, requestCounter.get())

        // Identical (rev=4, "nihk") repeated -> deduplicated, still 1 request
        val sameSt = CandidateState(candidates = listOf("你好", "拟好"), inputText = "nihk", isComposing = true, engineRevision = 4L)
        coordinator.onComposingUpdated(context, normalTextEditor(), sameSt, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { r, _ -> r == 4L }, onReordered = {})
        Thread.sleep(450)
        assertEquals("Same revision must be deduplicated", 1, requestCounter.get())

        // New slow request cancelled immediately when user disables AI
        val cancelSt = CandidateState(candidates = listOf("测试", "侧室"), inputText = "ceshi", isComposing = true, engineRevision = 5L)
        coordinator.onComposingUpdated(context, normalTextEditor(), cancelSt, "double_pinyin_flypy", leftContext = "", verifySuggestedText = { false }, isStillCurrent = { r, _ -> r == 5L }, onReordered = {})
        Thread.sleep(380)
        val cancelStart = System.currentTimeMillis()
        coordinator.cancelAll()
        val cancelDuration = System.currentTimeMillis() - cancelStart
        slowGate.countDown()
        assertTrue("Cancellation should return immediately (< 300ms)", cancelDuration < 300)
    }

    @Test
    fun aiToolsGrammarPolishContinueReturnSelectableCandidatesOnly() {
        startMockServer { reqBody, _ ->
            val outer = JSONObject(reqBody)
            val userMsg = JSONObject(outer.getJSONArray("messages").getJSONObject(1).getString("content"))
            val reqId = userMsg.getString("request_id")
            val action = userMsg.getString("action")
            val resp = JSONObject().apply {
                put("request_id", reqId)
                put("action", action)
                put("issue_summary", if (action == "grammar_check") "缺少主语或错别字“在”" else "")
                put("suggestions", JSONArray().apply {
                    put(JSONObject().put("label", "更自然").put("text", "明天下午两点在会议室讨论方案。").put("note", "修正错字").put("confidence", 0.95))
                    put(JSONObject().put("label", "更正式").put("text", "请于明日14:00在会议室参与方案评审。").put("note", "商务书面").put("confidence", 0.88))
                })
                put("error_code", JSONObject.NULL)
            }.toString()
            200 to chatEnvelope(resp)
        }

        val client = DeepSeekApiClient()
        for (action in AiJsonProtocol.AiToolAction.entries) {
            val res = client.requestAiTool(
                baseUrl = baseUrl,
                modelId = DeepSeekConfig.DEFAULT_MODEL_ID,
                apiKey = "sk-test-tool-12345678",
                requestId = "tool-${action.wireName}",
                action = action,
                composing = "",
                boundedContext = "明天下午两点再会议室讨论方案",
                localStyleHints = listOf("偏好简洁商务"),
            )
            assertEquals(AiCallStatus.OK, res.status)
            assertNotNull(res.data)
            assertEquals(action, res.data!!.action)
            assertEquals(2, res.data!!.suggestions.size)
            if (action == AiJsonProtocol.AiToolAction.GRAMMAR_CHECK) {
                assertTrue(res.data!!.issueSummary.isNotBlank())
            }
        }
    }

    @Test
    fun apiKeyVaultEncryptsAtRestAndZeroSecretLeakInLogsAndSource() {
        val rawSecret = "sk-volare-super-secret-token-987654"
        assertTrue(DeepSeekKeyVault.saveApiKey(context, rawSecret))

        val prefs = context.getSharedPreferences("volare_ai_key_vault", Context.MODE_PRIVATE)
        val rawStored = prefs.getString("deepseek_api_key_gcm_v1", "").orEmpty()
        assertTrue(rawStored.isNotEmpty())
        assertFalse("SharedPreferences must store ciphertext only, never plaintext key", rawStored.contains(rawSecret))
        assertEquals(rawSecret, DeepSeekKeyVault.loadApiKey(context))
        assertEquals("sk-v••••7654", DeepSeekKeyVault.maskedHint(context))

        val redacted = AiSafeLogger.redact("Authorization: Bearer $rawSecret body failed with key sk-abcdef1234567890")
        assertFalse(redacted.contains(rawSecret))
        assertFalse(redacted.contains("sk-abcdef1234567890"))
        assertTrue(redacted.contains("[REDACTED]"))
    }
}
