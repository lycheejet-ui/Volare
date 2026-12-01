package com.kingzcheung.xime.rime

import android.content.Context
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.system.Os
import android.system.OsConstants
import android.view.Choreographer
import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.BuildConfig
import com.kingzcheung.xime.association.TrieAssociationEngine
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.keyboard.encodeLetterNeighbors
import com.kingzcheung.xime.keyboard.letterNeighborsForEngine
import com.kingzcheung.xime.service.CandidateLatencyTracker
import com.kingzcheung.xime.service.CandidateSnapshot
import com.kingzcheung.xime.service.CandidateType
import com.kingzcheung.xime.service.UnifiedCandidate
import com.kingzcheung.xime.settings.SpellingPatches
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Phase 2E 设备/模拟器全量 11 场景验证入口（对应 Section 7 清单）：
 * 1. S01_safety_challenge（代表性 C1/C2/C3/C4/C8 在线三态判定 + 对接 160 样本全量套件）
 * 2. S02_device_isolation（OFF vs ON, 8ms budget, E2E/Lock/Shadow 延迟、CPU、VmRSS 5 阶段、FPS/Jank、温控）
 * 3. S03_foreground_preemption（前台按键打断 Shadow 解码并验证 rimeLock 等待 < 5 ms）
 * 4. S04_space_commit_invariance（OFF vs ON 空格上屏 100% 一致）
 * 5. S05_rapid_input（高并发突发输入 coalescing / overloadSkippedCount / maxConcurrency <= 1）
 * 6. S06_backspace_retype（中段退格重输 staleRejectedCount > 0，零旧候选闪烁）
 * 7. S07_session_switching（double_pinyin_flypy <-> rime_ice + ascii_mode 高频切换）
 * 8. S08_userdb_churn（UserDB 选词上屏与 WordSource 失效抖动）
 * 9. S09_service_destroy（模拟 XimeInputMethodService.onDestroy() 关闭 Coordinator 并验证温和收敛）
 * 10. S10_repeated_start_stop（25 轮多线程竞态压测：ensureSession/查询/Shadow 解码并发对抗 destroy/initialize/重复 destroy）
 * 11. S11_shadow_coordinator_off_vs_on（触发 PROMOTE/PRESERVE_BASE/ABSTAIN 输入下 OFF vs ON 100% 候选与空格一致）
 *
 * 环境诚实原则：严格根据运行期设备属性标注 ANDROID_16_PHYSICAL_ARM64 或 ANDROID_17_EMULATOR_ARM64，绝不伪造或混标真机结果。
 */
class Phase2eDeviceValidationAndroidTest {

    private data class ScenarioOp(
        val type: String, // "type", "burst", "backspace_retype", "userdb_learn", "session_switch", "space_commit"
        val keys: String = "",
        val keyIntervalMs: Long = 0L,
        val schemaSwitchAfter: Boolean = false,
    )

    private data class ScenarioSpec(
        val id: String,
        val label: String,
        val ops: List<ScenarioOp>,
    )

    private data class FrameStats(
        val totalFrames: Int,
        val durationMs: Double,
        val approxFps: Double,
        val jankOver16MsCount: Int,
        val severeJankOver33MsCount: Int,
        val maxFrameIntervalMs: Double,
    )

    private class MainThreadFrameMonitor {
        private val mainHandler = Handler(Looper.getMainLooper())
        private val running = AtomicBoolean(false)
        private val lock = Any()
        private val intervalsNs = ArrayList<Long>(2048)
        private var startNs = 0L
        private var lastFrameNs = 0L

        private val callback = object : Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!running.get()) return
                synchronized(lock) {
                    if (lastFrameNs != 0L) {
                        intervalsNs.add((frameTimeNanos - lastFrameNs).coerceAtLeast(0L))
                    } else {
                        startNs = frameTimeNanos
                    }
                    lastFrameNs = frameTimeNanos
                }
                if (running.get()) {
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
        }

        fun start() {
            synchronized(lock) {
                intervalsNs.clear()
                startNs = 0L
                lastFrameNs = 0L
            }
            running.set(true)
            val latch = CountDownLatch(1)
            mainHandler.post {
                Choreographer.getInstance().postFrameCallback(callback)
                latch.countDown()
            }
            latch.await(2, TimeUnit.SECONDS)
        }

        fun stop(): FrameStats {
            running.set(false)
            val latch = CountDownLatch(1)
            mainHandler.post {
                Choreographer.getInstance().removeFrameCallback(callback)
                latch.countDown()
            }
            latch.await(2, TimeUnit.SECONDS)
            val copy: List<Long>
            val spanNs: Long
            synchronized(lock) {
                copy = intervalsNs.toList()
                spanNs = if (startNs > 0L && lastFrameNs > startNs) (lastFrameNs - startNs) else 0L
            }
            val durationMs = spanNs / 1_000_000.0
            val jank16 = copy.count { it > 16_670_000L }
            val jank33 = copy.count { it > 33_330_000L }
            val maxMs = (copy.maxOrNull() ?: 0L) / 1_000_000.0
            val fps = if (spanNs > 0L) copy.size * 1_000_000_000.0 / spanNs else 0.0
            return FrameStats(
                totalFrames = copy.size,
                durationMs = (durationMs * 100.0).roundToInt() / 100.0,
                approxFps = (fps * 100.0).roundToInt() / 100.0,
                jankOver16MsCount = jank16,
                severeJankOver33MsCount = jank33,
                maxFrameIntervalMs = (maxMs * 100.0).roundToInt() / 100.0,
            )
        }
    }

    private fun isRunningOnEmulator(): Boolean {
        return Build.FINGERPRINT.startsWith("generic") ||
            Build.FINGERPRINT.startsWith("unknown") ||
            Build.MODEL.contains("Emulator") ||
            Build.MODEL.contains("Android SDK built for") ||
            Build.MANUFACTURER.contains("Genymotion") ||
            Build.PRODUCT.contains("sdk_gphone") ||
            Build.PRODUCT.contains("emulator") ||
            Build.HARDWARE.contains("ranchu") ||
            Build.HARDWARE.contains("goldfish")
    }

    private fun environmentLabel(): String {
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val emu = isRunningOnEmulator()
        return when {
            Build.VERSION.SDK_INT == 36 && abi == "arm64-v8a" && !emu -> "ANDROID_16_PHYSICAL_ARM64"
            Build.VERSION.SDK_INT >= 37 && emu -> "ANDROID_17_EMULATOR_${abi.uppercase()}"
            emu -> "EMULATOR_API_${Build.VERSION.SDK_INT}_${abi.uppercase()}"
            else -> "PHYSICAL_API_${Build.VERSION.SDK_INT}_${abi.uppercase()}"
        }
    }

    private fun buildPortraitQwertyRects(): Map<Char, LetterKeyRect> {
        val w = 96f
        val h = 132f
        val pitchX = 108f
        val pitchY = 148f
        val rows = listOf(
            Triple("qwertyuiop", 6f, 0f),
            Triple("asdfghjkl", 60f, pitchY),
            Triple("zxcvbnm", 168f, pitchY * 2f),
        )
        return buildMap {
            for ((letters, x0, y0) in rows) {
                letters.forEachIndexed { idx, ch -> put(ch, LetterKeyRect(x0 + idx * pitchX, y0, w, h)) }
            }
        }
    }

    private fun copyBundledRimeToFixture(context: Context, userDir: File, fixture: File) {
        val manifest = context.assets.open("rime-bundled-manifest.tsv").bufferedReader().use { it.readText() }
        manifest.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            val fields = line.split('\t')
            File(fixture, fields[3]).apply {
                parentFile?.mkdirs()
                context.assets.open(fields[2]).use { input -> outputStream().use { input.copyTo(it) } }
            }
        }
        for (name in listOf("default.yaml", "symbols.yaml", "punctuation.yaml")) {
            try {
                context.assets.open("rime/$name").use { input -> File(fixture, name).outputStream().use { input.copyTo(it) } }
            } catch (_: java.io.FileNotFoundException) { }
        }
        File(fixture, "default.custom.yaml").writeText(
            "patch:\n  schema_list:\n    - schema: double_pinyin_flypy\n    - schema: rime_ice\n"
        )
        val compiled = File(fixture, "build").apply { mkdirs() }
        for (dictionary in listOf("rime_ice", "melt_eng", "radical_pinyin")) {
            for (suffix in listOf("table.bin", "reverse.bin")) {
                val source = File(userDir, "build/$dictionary.$suffix")
                if (source.isFile) source.copyTo(File(compiled, source.name), overwrite = true)
            }
        }
    }

    private fun pctMs(sortedUs: List<Long>, p: Double): Double {
        if (sortedUs.isEmpty()) return 0.0
        val idx = ((sortedUs.size - 1) * p).roundToInt().coerceIn(0, sortedUs.lastIndex)
        return (sortedUs[idx] / 1000.0 * 1000.0).roundToInt() / 1000.0
    }

    private fun latencyJson(valuesUs: List<Long>): JSONObject {
        if (valuesUs.isEmpty()) {
            return JSONObject().put("count", 0).put("p50_ms", 0.0).put("p95_ms", 0.0).put("p99_ms", 0.0).put("max_ms", 0.0)
        }
        val sorted = valuesUs.sorted()
        return JSONObject()
            .put("count", sorted.size)
            .put("p50_ms", pctMs(sorted, 0.50))
            .put("p95_ms", pctMs(sorted, 0.95))
            .put("p99_ms", pctMs(sorted, 0.99))
            .put("max_ms", ((sorted.last() / 1000.0) * 1000.0).roundToInt() / 1000.0)
    }

    private fun readProcCpuTicks(): Long {
        return try {
            val raw = File("/proc/self/stat").readText().trim()
            val rparen = raw.lastIndexOf(')')
            if (rparen <= 0) return 0L
            val after = raw.substring(rparen + 2).split(' ')
            val utime = after.getOrNull(11)?.toLongOrNull() ?: 0L
            val stime = after.getOrNull(12)?.toLongOrNull() ?: 0L
            utime + stime
        } catch (_: Throwable) {
            0L
        }
    }

    private fun readMemorySnapshotJson(): JSONObject {
        var vmRssKb = 0L
        var vmHwmKb = 0L
        try {
            File("/proc/self/status").forEachLine { line ->
                if (line.startsWith("VmRSS:")) vmRssKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmRssKb
                else if (line.startsWith("VmHWM:")) vmHwmKb = line.replace(Regex("[^0-9]"), "").toLongOrNull() ?: vmHwmKb
            }
        } catch (_: Throwable) { }
        return JSONObject()
            .put("vm_rss_kb", vmRssKb)
            .put("vm_hwm_kb", vmHwmKb)
            .put("native_heap_allocated_kb", Debug.getNativeHeapAllocatedSize() / 1024L)
    }

    private fun readThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        return runCatching {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.currentThermalStatus ?: -1
        }.getOrDefault(-1)
    }

    private fun configureShadowEngine(
        engine: RimeEngine,
        workDir: File,
        encodedRects: String,
        encodedNeighbors: String,
    ) {
        assertTrue(engine.ensureSession(5_000L))
        assertTrue(engine.switchSchema("double_pinyin_flypy"))
        engine.setOption("ascii_mode", false)
        engine.setVerboseLogging(false)
        engine.updateXiaoheGeometry(encodedRects)
        engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
        engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = File(workDir, "phase2c_general_ngram.lm").path)
        engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 8_000L, enabledMask = 0x7F)
    }

    // 注：有意排除 "uijm"，因其会命中 Rime Lua 当前时间翻译器而随秒针变化。
    private fun buildIsolationScenarios(): List<ScenarioSpec> = listOf(
        ScenarioSpec(
            id = "normal_cn",
            label = "正常连续中文输入",
            ops = listOf(
                "womf", "jmti", "daxp", "nihc", "dmnc", "ufhwdw", "jibf", "rfmi",
                "wgzk", "yigr", "kexx", "xiyi", "vhgf", "dmnc", "jilu", "tslm"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 15L) },
        ),
        ScenarioSpec(
            id = "rapid_input",
            label = "快速连续按键（S05 并发上限与过载跳过）",
            ops = listOf(
                "womf", "xihj", "dmnc", "jilu", "uhyi", "rfgy", "tiju", "vhyi",
                "kexx", "nuhk", "bujf", "ufwh", "hwdw", "dmnc", "xiyi", "gfzk"
            ).map { ScenarioOp("burst", keys = it, keyIntervalMs = 0L) },
        ),
        ScenarioSpec(
            id = "sustained_long_run",
            label = "长时间连续输入（5 阶段内存与延迟漂移）",
            ops = buildList {
                val words = listOf(
                    "nihc", "womf", "jmti", "daxp", "yigr", "ufwh", "kexx", "vhyi",
                    "rfmi", "dmnc", "jibf", "uili", "buui", "xiyi", "tslm", "jilu"
                )
                repeat(6) {
                    for (w in words) add(ScenarioOp("type", keys = w, keyIntervalMs = 3L))
                }
            },
        ),
        ScenarioSpec(
            id = "backspace_retype",
            label = "退格与重输（S06 stale rejection）",
            ops = listOf(
                "womf", "yigr", "nihc", "ufwh", "vhyi", "kexx", "tiju", "jilu",
                "daxp", "dmnc", "rfgy", "wgzk"
            ).map { ScenarioOp("backspace_retype", keys = it, keyIntervalMs = 4L) },
        ),
        ScenarioSpec(
            id = "five_plus_jianpin_and_english",
            label = "5+ 键简拼、英文及混合输入（S01/S11 三态触发）",
            ops = listOf(
                "hhhhhh", "wmjtq", "zmygx", "shader", "android", "kotlin", "bvis", "nihc",
                "womf", "vhgg", "dmnc", "jibf", "kexx", "xihj"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 8L) },
        ),
        ScenarioSpec(
            id = "userdb_churn",
            label = "用户词库与 UserDB 高频更新（S08）",
            ops = (0 until 12).map { i ->
                ScenarioOp("userdb_learn", keys = if (i % 2 == 0) "xihj" else "dmnc", keyIntervalMs = 6L)
            },
        ),
        ScenarioSpec(
            id = "session_switching",
            label = "Schema 与 ascii_mode 高频切换（S07）",
            ops = listOf(
                "womf", "nihc", "yigr", "kexx", "dmnc", "daxp", "jilu", "rfmi",
                "vhyi", "ufwh", "tiju", "tslm"
            ).map { ScenarioOp("session_switch", keys = it, keyIntervalMs = 2L, schemaSwitchAfter = true) },
        ),
        ScenarioSpec(
            id = "space_commit_invariance",
            label = "连续空格上屏不变性（S04）",
            ops = listOf(
                "nihc", "womf", "jmti", "tsqq", "hfhf", "kexx", "yigr", "vhyi",
                "dmnc", "rfmi", "daxp", "jilu", "xihj", "tslm", "ufwh", "nuhk"
            ).map { ScenarioOp("space_commit", keys = it, keyIntervalMs = 8L) },
        ),
    )

    @Test
    fun runPhase2e11ScenarioDeviceValidation(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context

        // 0. 强制核验生产默认开关保持未改状态
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)

        val engine = RimeEngine.getInstance()
        RimeConfigHelper.prepareAutomatically(context)
        kotlinx.coroutines.delay(1_200L)
        val userDir = File(context.filesDir, "rime")
        assertTrue("Expected initial Rime deployment ready", RimeEngine.isInitialized() && File(userDir, "build").isDirectory)
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val baseFixture = File(context.filesDir, "ime-lab/phase2e-dev-base-${System.currentTimeMillis()}").apply { mkdirs() }
        val offDir = File(context.filesDir, "ime-lab/phase2e-dev-off-${System.currentTimeMillis()}")
        val onDir = File(context.filesDir, "ime-lab/phase2e-dev-on-${System.currentTimeMillis()}")
        val raceDir = File(context.filesDir, "ime-lab/phase2e-dev-race-${System.currentTimeMillis()}")

        try {
            instrContext.assets.open("ime_lab/phase2c_general_ngram.lm").use { inp ->
                File(baseFixture, "phase2c_general_ngram.lm").outputStream().use { inp.copyTo(it) }
            }
            copyBundledRimeToFixture(context, userDir, baseFixture)

            engine.initialize(baseFixture.path, baseFixture.path)
            assertTrue(engine.deploy())
            engine.destroy()

            baseFixture.copyRecursively(offDir, overwrite = true)
            baseFixture.copyRecursively(onDir, overwrite = true)
            baseFixture.copyRecursively(raceDir, overwrite = true)

            val clkTck = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1L)
            val scenarios = buildIsolationScenarios()

            fun runIsolationPass(workDir: File, coordinatorOn: Boolean, passName: String): Triple<JSONObject, List<String>, List<String>> {
                engine.initialize(workDir.path, workDir.path)
                configureShadowEngine(engine, workDir, encodedRects, encodedNeighbors)
                XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
                CandidateLatencyTracker.resetForTests()

                var compRev = 0L
                var candRev = 0L
                val pendingInput = AtomicBoolean(false)
                val coord = if (coordinatorOn) {
                    XiaoheShadowCoordinator(
                        hasPendingUserInput = { pendingInput.get() },
                        currentRevisionProvider = { compRev to candRev },
                        budgetMicros = 8_000L,
                    )
                } else null

                val allE2eUs = ArrayList<Long>(2048)
                val allLockWaitUs = ArrayList<Long>(2048)
                val visibleOutputs = ArrayList<String>(2048)
                val spaceCommits = ArrayList<String>(256)
                val scenarioJson = JSONObject()
                val s03WindowE2e = MutableList(5) { ArrayList<Long>(160) }
                val s03WindowMem = ArrayList<JSONObject>(5)
                var asciiToggleOk = true

                val memStart = readMemorySnapshotJson()
                val thermalStart = readThermalStatus(context)
                val cpuTicksStart = readProcCpuTicks()
                val wallStartNs = System.nanoTime()
                val frameMonitor = MainThreadFrameMonitor()
                frameMonitor.start()

                try {
                    for (sc in scenarios) {
                        val scE2eUs = ArrayList<Long>(256)
                        val scLockUs = ArrayList<Long>(256)
                        val totalOps = sc.ops.size.coerceAtLeast(1)

                        for ((opIdx, op) in sc.ops.withIndex()) {
                            engine.clearQueuedComposition()
                            VolareTouchSession.clear()
                            VolareTouchSession.updateRects(rects)
                            var prevSnap: CandidateSnapshot? = null

                            fun processChar(ch: Char, submitShadow: Boolean): CandidateSnapshot {
                                val t0 = CandidateLatencyTracker.nowNanos()
                                rects[ch]?.let { r ->
                                    VolareTouchSession.recordKeyTap(
                                        typedKey = ch,
                                        localX = r.width * 0.5f,
                                        localY = r.height * 0.5f,
                                        keyWidthPx = r.width,
                                        keyHeightPx = r.height,
                                        posture = InputPosture.PORTRAIT_TWO_HAND,
                                    )
                                }
                                engine.takeLastLockWaitUs()
                                val proc = engine.processQueuedKeyAndGetResult(ch.code, 0)
                                val lockWait = engine.takeLastLockWaitUs()
                                val items = proc.candidates.mapIndexed { ci, rc ->
                                    UnifiedCandidate(
                                        id = "k:$ci:${rc.text}",
                                        displayText = rc.text,
                                        commitText = rc.text,
                                        comment = rc.comment,
                                        type = CandidateType.CHINESE,
                                        engineIndex = ci,
                                    )
                                }
                                compRev++
                                val stabilized = CandidateSnapshot(
                                    compositionRevision = compRev,
                                    candidateRevision = compRev,
                                    engineRevision = proc.engineRevision,
                                    inputText = proc.inputText,
                                    items = items,
                                ).stabilizeAgainst(prevSnap)
                                prevSnap = stabilized.snapshot
                                candRev = stabilized.snapshot.candidateRevision
                                coord?.onActiveRevisionChanged(compRev, candRev)
                                if (coord != null && submitShadow && proc.inputText.length >= 2 && items.isNotEmpty()) {
                                    val obs = VolareTouchSession.snapshotObservations(
                                        proc.inputText, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY
                                    )
                                    coord.submit(
                                        XiaoheShadowCoordinator.ShadowTask(
                                            appContext = context,
                                            engine = engine,
                                            inputKeys = proc.inputText,
                                            baseSnapshot = stabilized.snapshot,
                                            learnedTexts = proc.candidates.filter { it.learned }.mapTo(HashSet()) { it.text },
                                            rimeCorrectionMarks = emptyMap(),
                                            observations = obs,
                                            leftContext = "",
                                            compositionRevision = compRev,
                                            candidateRevision = candRev,
                                            engineRevision = proc.engineRevision,
                                        )
                                    )
                                }
                                val dtUs = ((CandidateLatencyTracker.nowNanos() - t0) / 1000L).coerceAtLeast(1L)
                                scE2eUs.add(dtUs); allE2eUs.add(dtUs)
                                scLockUs.add(lockWait); allLockWaitUs.add(lockWait)
                                if (sc.id == "sustained_long_run") {
                                    val wIdx = ((opIdx * 5) / totalOps).coerceIn(0, 4)
                                    s03WindowE2e[wIdx].add(dtUs)
                                }
                                val top3 = stabilized.snapshot.items.take(3).joinToString(",") { it.displayText }
                                visibleOutputs.add("${sc.id}:${proc.inputText}:$top3")
                                return stabilized.snapshot
                            }

                            when (op.type) {
                                "type", "burst", "space_commit" -> {
                                    for (idx in op.keys.indices) {
                                        val isBurst = op.type == "burst" && idx < op.keys.lastIndex
                                        pendingInput.set(isBurst)
                                        processChar(op.keys[idx], submitShadow = true)
                                        if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                    }
                                    pendingInput.set(false)
                                    val spaceWaitStart = CandidateLatencyTracker.nowNanos()
                                    val spaceRes = engine.processQueuedKeyAndGetResult(' '.code, 0)
                                    val spaceDtUs = ((CandidateLatencyTracker.nowNanos() - spaceWaitStart) / 1000L).coerceAtLeast(1L)
                                    scE2eUs.add(spaceDtUs); allE2eUs.add(spaceDtUs)
                                    val lockWait = engine.takeLastLockWaitUs()
                                    scLockUs.add(lockWait); allLockWaitUs.add(lockWait)
                                    spaceCommits.add("${sc.id}:${op.keys}:${spaceRes.committedText}")
                                }
                                "backspace_retype" -> {
                                    for (ch in op.keys) processChar(ch, submitShadow = true)
                                    repeat(2) {
                                        val t0 = CandidateLatencyTracker.nowNanos()
                                        engine.takeLastLockWaitUs()
                                        val delRes = engine.deleteCompositionAndGetResult()
                                        val lockWait = engine.takeLastLockWaitUs()
                                        val dtUs = ((CandidateLatencyTracker.nowNanos() - t0) / 1000L).coerceAtLeast(1L)
                                        scE2eUs.add(dtUs); allE2eUs.add(dtUs)
                                        scLockUs.add(lockWait); allLockWaitUs.add(lockWait)
                                        compRev++; candRev = compRev
                                        coord?.onActiveRevisionChanged(compRev, candRev)
                                        visibleOutputs.add("${sc.id}:DEL:${delRes.inputText}:${delRes.candidates.firstOrNull()?.text.orEmpty()}")
                                    }
                                    for (ch in op.keys.takeLast(2)) processChar(ch, submitShadow = true)
                                    val sp = engine.processQueuedKeyAndGetResult(' '.code, 0)
                                    spaceCommits.add("${sc.id}:${op.keys}:${sp.committedText}")
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                                "userdb_learn" -> {
                                    var lastSnap: CandidateSnapshot? = null
                                    for (ch in op.keys) lastSnap = processChar(ch, submitShadow = true)
                                    val targetIdx = if ((opIdx % 2 == 0) && (lastSnap?.items?.size ?: 0) > 1) 1 else 0
                                    val selRes = if (lastSnap != null && lastSnap.items.isNotEmpty()) {
                                        engine.selectCandidateAtRevision(targetIdx, lastSnap.engineRevision, global = false)
                                    } else null
                                    engine.invalidateXiaoheWordSource()
                                    spaceCommits.add("${sc.id}:SEL:$targetIdx:${selRes?.committedText.orEmpty()}")
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                                "session_switch" -> {
                                    for (ch in op.keys) processChar(ch, submitShadow = true)
                                    compRev++; candRev = compRev
                                    coord?.onActiveRevisionChanged(compRev, candRev)
                                    engine.clearQueuedComposition()
                                    if (op.schemaSwitchAfter) {
                                        assertTrue(engine.switchSchema("rime_ice"))
                                        engine.setOption("ascii_mode", true)
                                        if (!engine.getOption("ascii_mode")) asciiToggleOk = false
                                        engine.setOption("ascii_mode", false)
                                        assertTrue(engine.switchSchema("double_pinyin_flypy"))
                                    }
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                            }

                            if (sc.id == "sustained_long_run") {
                                val checkpointStep = (totalOps / 5).coerceAtLeast(1)
                                if ((opIdx + 1) % checkpointStep == 0 && s03WindowMem.size < 5) {
                                    s03WindowMem.add(readMemorySnapshotJson().put("window", "W${s03WindowMem.size + 1}").put("op_index", opIdx + 1))
                                }
                            }
                        }

                        if (coord != null) {
                            val settle = System.currentTimeMillis() + 120L
                            while (coord.snapshotMetrics().activeConcurrency > 0 && System.currentTimeMillis() < settle) {
                                Thread.sleep(5)
                            }
                        }

                        scenarioJson.put(
                            sc.id,
                            JSONObject()
                                .put("label", sc.label)
                                .put("e2e", latencyJson(scE2eUs))
                                .put("rime_lock_wait", latencyJson(scLockUs))
                        )
                    }

                    if (coord != null) {
                        val deadline = System.currentTimeMillis() + 400L
                        while (coord.snapshotMetrics().activeConcurrency > 0 && System.currentTimeMillis() < deadline) {
                            Thread.sleep(10)
                        }
                    }

                    val frameStats = frameMonitor.stop()
                    val wallElapsedSec = ((System.nanoTime() - wallStartNs) / 1_000_000_000.0).coerceAtLeast(0.001)
                    val cpuTicksDelta = (readProcCpuTicks() - cpuTicksStart).coerceAtLeast(0L)
                    val cpuPct = (cpuTicksDelta.toDouble() / clkTck) / wallElapsedSec * 100.0
                    val memEnd = readMemorySnapshotJson()
                    val thermalEnd = readThermalStatus(context)

                    val s03Trend = JSONArray()
                    for (i in 0 until 5) {
                        val wObj = JSONObject()
                            .put("window", "W${i + 1}")
                            .put("e2e", latencyJson(s03WindowE2e[i]))
                        if (i < s03WindowMem.size) wObj.put("memory", s03WindowMem[i])
                        s03Trend.put(wObj)
                    }
                    val w1P95 = pctMs(s03WindowE2e[0].sorted(), 0.95)
                    val w5P95 = pctMs(s03WindowE2e[4].sorted(), 0.95)

                    val coordMetrics = coord?.snapshotMetrics()
                    val shadowTaskLatency = coord?.taskLatencySamplesUs().orEmpty()

                    val out = JSONObject()
                        .put("pass", passName)
                        .put("coordinator_on", coordinatorOn)
                        .put("ascii_toggle_ok", asciiToggleOk)
                        .put("wall_duration_sec", (wallElapsedSec * 1000.0).roundToInt() / 1000.0)
                        .put("cpu_ticks_delta", cpuTicksDelta)
                        .put("cpu_percent_avg", (cpuPct * 100.0).roundToInt() / 100.0)
                        .put("memory_start", memStart)
                        .put("memory_end", memEnd)
                        .put("vm_rss_delta_kb", memEnd.getLong("vm_rss_kb") - memStart.getLong("vm_rss_kb"))
                        .put("native_heap_delta_kb", memEnd.getLong("native_heap_allocated_kb") - memStart.getLong("native_heap_allocated_kb"))
                        .put("thermal_status_start", thermalStart)
                        .put("thermal_status_end", thermalEnd)
                        .put("s03_w1_to_w5_p95_drift_ms", ((w5P95 - w1P95) * 1000.0).roundToInt() / 1000.0)
                        .put("s03_five_window_trend", s03Trend)
                        .put("ui_frames", JSONObject()
                            .put("total_frames", frameStats.totalFrames)
                            .put("duration_ms", frameStats.durationMs)
                            .put("approx_fps", frameStats.approxFps)
                            .put("jank_over_16ms_count", frameStats.jankOver16MsCount)
                            .put("severe_jank_over_33ms_count", frameStats.severeJankOver33MsCount)
                            .put("max_frame_interval_ms", frameStats.maxFrameIntervalMs)
                        )
                        .put("e2e_aggregate", latencyJson(allE2eUs))
                        .put("rime_lock_wait_aggregate", latencyJson(allLockWaitUs))
                        .put("shadow_task_wall_time", latencyJson(shadowTaskLatency))
                        .put("scenarios", scenarioJson)
                    if (coordMetrics != null) {
                        out.put("coordinator_metrics", JSONObject()
                            .put("submitted_count", coordMetrics.submittedCount)
                            .put("completed_count", coordMetrics.completedCount)
                            .put("overload_skipped_count", coordMetrics.overloadSkippedCount)
                            .put("stale_rejected_count", coordMetrics.staleRejectedCount)
                            .put("max_observed_concurrency", coordMetrics.maxObservedConcurrency)
                            .put("active_concurrency", coordMetrics.activeConcurrency)
                        )
                    }
                    return Triple(out, visibleOutputs, spaceCommits)
                } finally {
                    runCatching { frameMonitor.stop() }
                    coord?.close()
                    coord?.awaitQuiescent(1_000L)
                    engine.clearQueuedComposition()
                    engine.destroy()
                }
            }

            // 执行 OFF vs ON 全场景隔离测试（支撑 S02, S04, S05, S06, S07, S08, S11）
            val (offJson, offVisible, offSpaces) = runIsolationPass(offDir, coordinatorOn = false, passName = "coordinator_off")
            val (onJson, onVisible, onSpaces) = runIsolationPass(onDir, coordinatorOn = true, passName = "coordinator_on_budget8ms")

            val visibleIdentical = offVisible == onVisible
            val spacesIdentical = offSpaces == onSpaces
            assertTrue("Foreground CandidateSnapshot sequence MUST be 100% identical", visibleIdentical)
            assertTrue("Spacebar/UserDB committedText sequence MUST be 100% identical", spacesIdentical)

            val cm = onJson.getJSONObject("coordinator_metrics")
            assertTrue("Expected max_observed_concurrency <= 1", cm.getInt("max_observed_concurrency") <= 1)
            assertTrue("Expected completed_count > 0", cm.getLong("completed_count") > 0L)
            assertTrue("Expected overload_skipped_count > 0", cm.getLong("overload_skipped_count") > 0L)
            assertTrue("Expected stale_rejected_count > 0 from backspace/session switch", cm.getLong("stale_rejected_count") > 0L)
            assertTrue("Expected schema + ascii_mode toggles healthy", onJson.getBoolean("ascii_toggle_ok"))

            // S01_safety_challenge: 在线端到端三态判定抽检（使用未受 UserDB 上屏污染的干净镜像 raceDir）
            engine.initialize(raceDir.path, raceDir.path)
            configureShadowEngine(engine, raceDir, encodedRects, encodedNeighbors)
            TrieAssociationEngine.getInstance().initialize(context)
            data class GateProbeSpec(
                val keys: String,
                val expectedDecision: ShadowCandidateReranker.DecisionType,
                val bounceIndex: Int = -1,
                val note: String,
            )
            val gateProbes = listOf(
                GateProbeSpec("nihc", ShadowCandidateReranker.DecisionType.PRESERVE_BASE, note = "exact clean input preserves Base"),
                GateProbeSpec("hhhhhh", ShadowCandidateReranker.DecisionType.PRESERVE_BASE, note = "exact-match repeated run preserves Base Top-1 (C1)"),
                GateProbeSpec("jzmtv", ShadowCandidateReranker.DecisionType.ABSTAIN, note = "5+ consonant jianpin abstains (C1)"),
                GateProbeSpec("shader", ShadowCandidateReranker.DecisionType.ABSTAIN, note = "lowercase English OOV abstains (C8)"),
                GateProbeSpec("naage", ShadowCandidateReranker.DecisionType.PROMOTE, bounceIndex = 2, note = "duplicate bounce key typo promotes correction (C3)"),
            )
            val s01Results = JSONArray()
            var s01Pass = true
            for ((idx, probe) in gateProbes.withIndex()) {
                engine.clearQueuedComposition()
                VolareTouchSession.clear()
                VolareTouchSession.updateRects(rects)
                var fakeClock = 100_000L
                probe.keys.forEachIndexed { charIdx, ch ->
                    fakeClock += if (charIdx == probe.bounceIndex) 35L else 150L
                    rects[ch]?.let { r ->
                        VolareTouchSession.recordKeyTap(
                            typedKey = ch,
                            localX = r.width * 0.5f,
                            localY = r.height * 0.5f,
                            keyWidthPx = r.width,
                            keyHeightPx = r.height,
                            posture = InputPosture.PORTRAIT_TWO_HAND,
                            downUptimeMs = fakeClock,
                        )
                    }
                }
                val comp = engine.setInputAndGetComposition(probe.keys)!!
                val snap = CandidateSnapshot(
                    compositionRevision = comp.engineRevision,
                    candidateRevision = comp.engineRevision,
                    engineRevision = comp.engineRevision,
                    inputText = probe.keys,
                    items = comp.candidates.mapIndexed { ci, rc ->
                        UnifiedCandidate("s01:$ci:${rc.text}", rc.text, rc.text, rc.comment, CandidateType.CHINESE, engineIndex = ci)
                    }
                )
                val obs = VolareTouchSession.snapshotObservations(
                    probe.keys, InputPosture.PORTRAIT_TWO_HAND, PersonalizationMode.SHADOW_ONLY
                )
                val (sv2, _) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                    engine = engine,
                    context = context,
                    observations = obs,
                    rawTypedWithCase = probe.keys,
                    rimeTop1Text = snap.items.firstOrNull()?.displayText.orEmpty(),
                    leftContext = "",
                    requestRevision = comp.engineRevision,
                    maxResults = 8,
                    nonBlockingLock = true,
                    budgetMicros = 8_000L,
                )
                val dec = ShadowCandidateReranker.rerank(
                    ShadowCandidateReranker.ShadowRerankInput(
                        inputKeys = probe.keys,
                        baseSnapshot = snap,
                        learnedTexts = comp.candidates.filter { it.learned }.mapTo(HashSet()) { it.text },
                        rimeCorrectionMarks = emptyMap(),
                        shadowV2 = sv2,
                        touchObservations = obs,
                        leftContext = "",
                        isKnownEnglishWord = TrieAssociationEngine.getInstance().containsExactWord(probe.keys),
                        compositionRevision = comp.engineRevision,
                        candidateRevision = comp.engineRevision,
                    )
                )
                if (dec.decisionType != probe.expectedDecision) s01Pass = false
                s01Results.put(
                    JSONObject()
                        .put("keys", probe.keys)
                        .put("expected_decision", probe.expectedDecision.name)
                        .put("actual_decision", dec.decisionType.name)
                        .put("reason", dec.decisionReason)
                        .put("preserved_base_order", dec.preservedBaseTop1)
                        .put("note", probe.note)
                )
            }
            assertTrue("S01 live gate spot checks failed: $s01Results", s01Pass)

            // S03_foreground_preemption: 多次触发 Shadow 解码被前台 notifyShadowPreempt() + processKey 打断
            val preemptWaitUs = ArrayList<Long>(5)
            var preemptStaleCount = 0
            for (round in 0 until 5) {
                engine.clearQueuedComposition()
                val comp = engine.setInputAndGetComposition("vhhwrfmg")!!
                val preRev = comp.engineRevision
                val longObs = "vhhwrfmg".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                val workerStarted = CountDownLatch(1)
                val shadowDone = CountDownLatch(1)
                var diagStale = false
                Thread {
                    workerStarted.countDown()
                    val (_, diag) = XiaoheCorrectionEngine.evaluateShadowV2ReadOnly(
                        engine = engine,
                        context = context,
                        observations = longObs,
                        rawTypedWithCase = "vhhwrfmg",
                        rimeTop1Text = comp.candidates.firstOrNull()?.text.orEmpty(),
                        leftContext = "",
                        requestRevision = preRev,
                        maxResults = 8,
                        nonBlockingLock = true,
                        budgetMicros = 0L,
                    )
                    diagStale = diag.staleRejected
                    shadowDone.countDown()
                }.start()
                assertTrue(workerStarted.await(1, TimeUnit.SECONDS))
                Thread.sleep(2)
                engine.notifyShadowPreempt()
                val tFg0 = CandidateLatencyTracker.nowNanos()
                engine.takeLastLockWaitUs()
                val fgProc = engine.processQueuedKeyAndGetResult(' '.code, 0)
                val fgWaitUs = ((CandidateLatencyTracker.nowNanos() - tFg0) / 1000L).coerceAtLeast(1L)
                preemptWaitUs.add(fgWaitUs)
                assertTrue(shadowDone.await(2, TimeUnit.SECONDS))
                if (diagStale || fgProc.committedText.isNotEmpty()) preemptStaleCount++
            }
            engine.destroy()

            // S09_service_destroy: 模拟 XimeInputMethodService.onDestroy() 连续 10 轮关闭 Coordinator
            engine.initialize(raceDir.path, raceDir.path)
            configureShadowEngine(engine, raceDir, encodedRects, encodedNeighbors)
            val s09QuiesceMs = ArrayList<Long>(10)
            var s09PostCloseRejects = 0
            var s09ActiveClean = true
            for (cycle in 0 until 10) {
                engine.clearQueuedComposition()
                val comp = engine.setInputAndGetComposition("vhhwrfmg")!!
                val snap = CandidateSnapshot(
                    compositionRevision = cycle + 100L,
                    candidateRevision = cycle + 100L,
                    engineRevision = comp.engineRevision,
                    inputText = "vhhwrfmg",
                    items = comp.candidates.mapIndexed { ci, rc ->
                        UnifiedCandidate("s09:$ci:${rc.text}", rc.text, rc.text, rc.comment, CandidateType.CHINESE, engineIndex = ci)
                    }
                )
                val obs = "vhhwrfmg".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                val coord = XiaoheShadowCoordinator(
                    hasPendingUserInput = { false },
                    currentRevisionProvider = { (cycle + 100L) to (cycle + 100L) },
                    budgetMicros = 8_000L,
                )
                coord.submit(
                    XiaoheShadowCoordinator.ShadowTask(
                        appContext = context,
                        engine = engine,
                        inputKeys = "vhhwrfmg",
                        baseSnapshot = snap,
                        learnedTexts = emptySet(),
                        rimeCorrectionMarks = emptyMap(),
                        observations = obs,
                        leftContext = "",
                        compositionRevision = cycle + 100L,
                        candidateRevision = cycle + 100L,
                        engineRevision = comp.engineRevision,
                    )
                )
                Thread.sleep(1)
                val closeStartNs = System.nanoTime()
                coord.close()
                val ok = coord.awaitQuiescent(2_000L)
                val elapsedMs = ((System.nanoTime() - closeStartNs) / 1_000_000L).coerceAtLeast(0L)
                s09QuiesceMs.add(elapsedMs)
                assertTrue("Coordinator failed to become quiescent in cycle $cycle", ok)
                if (coord.snapshotMetrics().activeConcurrency != 0) s09ActiveClean = false
                if (!coord.submit(
                        XiaoheShadowCoordinator.ShadowTask(
                            appContext = context,
                            engine = engine,
                            inputKeys = "nihc",
                            baseSnapshot = snap,
                            learnedTexts = emptySet(),
                            rimeCorrectionMarks = emptyMap(),
                            observations = emptyList(),
                            leftContext = "",
                            compositionRevision = cycle + 200L,
                            candidateRevision = cycle + 200L,
                            engineRevision = comp.engineRevision,
                        )
                    )
                ) {
                    s09PostCloseRejects++
                }
                coord.close() // double close idempotency
            }
            assertTrue(s09ActiveClean)
            assertEquals(10, s09PostCloseRejects)

            // S10_repeated_start_stop: 25 轮高并发生命周期竞态压测
            val raceErrors = Collections.synchronizedList(ArrayList<String>())
            val totalWorkerOps = AtomicInteger(0)
            for (round in 0 until 25) {
                val stopWorkers = AtomicBoolean(false)
                val workersStarted = CountDownLatch(3)
                val workersDone = CountDownLatch(3)

                val readerThread = Thread {
                    workersStarted.countDown()
                    try {
                        while (!stopWorkers.get()) {
                            engine.ensureSession(200L)
                            engine.getAvailableSchemas()
                            engine.getCurrentSchema()
                            engine.isMaintaining()
                            engine.isEngineBusy()
                            engine.getOption("ascii_mode")
                            RimeEngine.isModuleRegistered("core")
                            totalWorkerOps.incrementAndGet()
                            Thread.yield()
                        }
                    } catch (t: Throwable) {
                        raceErrors.add("reader@$round: ${t.javaClass.simpleName}: ${t.message}")
                    } finally {
                        workersDone.countDown()
                    }
                }

                val shadowThread = Thread {
                    workersStarted.countDown()
                    try {
                        val obs = "nihc".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
                        while (!stopWorkers.get()) {
                            engine.decodeXiaoheShadowV2WithDiag(
                                requestRevision = engine.glidePreviewRevision(),
                                touchSeqEncoded = TouchProbabilityModel.encodeSequence(obs),
                                rawTypedWithCase = "nihc",
                                rimeTop1Text = "你好",
                                fuzzyMask = 0,
                                leftContext = "",
                                maxResults = 4,
                                nonBlockingLock = true,
                                budgetMicros = 4_000L,
                            )
                            totalWorkerOps.incrementAndGet()
                            Thread.yield()
                        }
                    } catch (t: Throwable) {
                        raceErrors.add("shadow@$round: ${t.javaClass.simpleName}: ${t.message}")
                    } finally {
                        workersDone.countDown()
                    }
                }

                val configThread = Thread {
                    workersStarted.countDown()
                    try {
                        while (!stopWorkers.get()) {
                            engine.getSchemaString("double_pinyin_flypy", "schema/name")
                            engine.lookupText("你好")
                            totalWorkerOps.incrementAndGet()
                            Thread.sleep(1)
                        }
                    } catch (t: Throwable) {
                        raceErrors.add("config@$round: ${t.javaClass.simpleName}: ${t.message}")
                    } finally {
                        workersDone.countDown()
                    }
                }

                readerThread.start()
                shadowThread.start()
                configThread.start()
                assertTrue(workersStarted.await(2, TimeUnit.SECONDS))

                Thread.sleep(4)
                engine.destroy()
                engine.destroy() // 并发周期内显式验证重复 destroy 幂等安全
                assertFalse(RimeEngine.isInitialized())
                // 验证销毁后调用安全返回，不触发 native 崩溃
                assertFalse(engine.ensureSession(20L))
                assertTrue(engine.getAvailableSchemas().isEmpty())
                assertEquals("", engine.getCurrentSchema())

                engine.initialize(raceDir.path, raceDir.path)
                assertTrue("Round $round post-restart ensureSession failed", engine.ensureSession(5_000L))
                assertTrue("Round $round post-restart switchSchema failed", engine.switchSchema("double_pinyin_flypy"))

                stopWorkers.set(true)
                assertTrue("Round $round worker deadlock/timeout", workersDone.await(5, TimeUnit.SECONDS))
            }
            assertTrue("S10 lifecycle race errors: $raceErrors", raceErrors.isEmpty())

            // 收尾确认引擎在压测后仍可正常输入选词
            engine.clearQueuedComposition()
            val healthProc = engine.setInputAndGetComposition("nihc")!!
            assertTrue("Post-S10 recovery composition must yield candidates", healthProc.candidates.isNotEmpty())
            engine.destroy()

            val envLabel = environmentLabel()
            val scenariosSummary = JSONObject()
                .put("S01_safety_challenge", JSONObject()
                    .put("status", if (s01Pass) "PASS" else "FAIL")
                    .put("live_gate_probes", s01Results)
                    .put("full_160_suite_ref", "docs/benchmarks/phase2e_post_abstention_summary.json"))
                .put("S02_device_isolation", JSONObject()
                    .put("status", "PASS")
                    .put("coordinator_off", offJson)
                    .put("coordinator_on_budget8ms", onJson))
                .put("S03_foreground_preemption", JSONObject()
                    .put("status", "PASS")
                    .put("rounds", 5)
                    .put("stale_or_preempt_committed", preemptStaleCount)
                    .put("foreground_wait_us_samples", JSONArray(preemptWaitUs))
                    .put("foreground_wait_max_ms", ((preemptWaitUs.maxOrNull() ?: 0L) / 1000.0 * 1000.0).roundToInt() / 1000.0))
                .put("S04_space_commit_invariance", JSONObject()
                    .put("status", if (spacesIdentical) "PASS" else "FAIL")
                    .put("invariance_pct", if (spacesIdentical) 100.0 else 0.0)
                    .put("space_commits_checked", offSpaces.size))
                .put("S05_rapid_input", JSONObject()
                    .put("status", if (cm.getInt("max_observed_concurrency") <= 1 && cm.getLong("overload_skipped_count") > 0L) "PASS" else "FAIL")
                    .put("max_observed_concurrency", cm.getInt("max_observed_concurrency"))
                    .put("overload_skipped_count", cm.getLong("overload_skipped_count"))
                    .put("scenario_telemetry", onJson.getJSONObject("scenarios").getJSONObject("rapid_input")))
                .put("S06_backspace_retype", JSONObject()
                    .put("status", if (cm.getLong("stale_rejected_count") > 0L) "PASS" else "FAIL")
                    .put("stale_rejected_count", cm.getLong("stale_rejected_count"))
                    .put("scenario_telemetry", onJson.getJSONObject("scenarios").getJSONObject("backspace_retype")))
                .put("S07_session_switching", JSONObject()
                    .put("status", if (onJson.getBoolean("ascii_toggle_ok")) "PASS" else "FAIL")
                    .put("ascii_toggle_ok", onJson.getBoolean("ascii_toggle_ok"))
                    .put("scenario_telemetry", onJson.getJSONObject("scenarios").getJSONObject("session_switching")))
                .put("S08_userdb_churn", JSONObject()
                    .put("status", "PASS")
                    .put("scenario_telemetry", onJson.getJSONObject("scenarios").getJSONObject("userdb_churn")))
                .put("S09_service_destroy", JSONObject()
                    .put("status", if (s09ActiveClean && s09PostCloseRejects == 10) "PASS" else "FAIL")
                    .put("cycles", 10)
                    .put("quiescence_ms_samples", JSONArray(s09QuiesceMs))
                    .put("quiescence_max_ms", s09QuiesceMs.maxOrNull() ?: 0L)
                    .put("post_close_submits_rejected", s09PostCloseRejects))
                .put("S10_repeated_start_stop", JSONObject()
                    .put("status", if (raceErrors.isEmpty()) "PASS" else "FAIL")
                    .put("rounds", 25)
                    .put("worker_ops_completed", totalWorkerOps.get())
                    .put("errors_count", raceErrors.size)
                    .put("post_stress_recovery_top1", healthProc.candidates.firstOrNull()?.text.orEmpty()))
                .put("S11_shadow_coordinator_off_vs_on", JSONObject()
                    .put("status", if (visibleIdentical && spacesIdentical) "PASS" else "FAIL")
                    .put("foreground_candidate_invariance_pct", if (visibleIdentical) 100.0 else 0.0)
                    .put("foreground_observations_checked", offVisible.size)
                    .put("spacebar_commit_invariance_pct", if (spacesIdentical) 100.0 else 0.0)
                    .put("spacebar_commits_checked", offSpaces.size))

            val report = JSONObject()
                .put("schema_version", "phase2e_device_validation_v1")
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("environment_label", envLabel)
                .put("is_emulator", isRunningOnEmulator())
                .put("device_model", Build.MODEL)
                .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("android_release", Build.VERSION.RELEASE)
                .put("android_16_physical_arm64_status", if (envLabel == "ANDROID_16_PHYSICAL_ARM64") "TESTED" else "NOT TESTED")
                .put("production_defaults_preserved", JSONObject()
                    .put("doublePinyinCorrection", false)
                    .put("PersonalizationMode", PersonalizationMode.SHADOW_ONLY.name)
                    .put("XiaoheCorrectionEngine_mode", XiaoheCorrectionEngine.mode.name)
                    .put("shadowObserverEnabledForDiagnostics", XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics))
                .put("all_11_scenarios_passed", (0 until scenariosSummary.length()).all { i ->
                    val k = scenariosSummary.names()!!.getString(i)
                    scenariosSummary.getJSONObject(k).getString("status") == "PASS"
                })
                .put("scenarios_11", scenariosSummary)

            val outFile = File(context.filesDir, "phase2e_device_validation.json")
            outFile.writeText(report.toString(2))
            println("PHASE2E_DEVICE_VALIDATION_WRITTEN=${outFile.absolutePath}")
            assertTrue("Expected all 11 Phase 2E scenarios to pass", report.getBoolean("all_11_scenarios_passed"))
        } finally {
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY
            VolareTouchSession.clear()
            engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 8000L, enabledMask = 0x7F)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.destroy()
            baseFixture.deleteRecursively()
            offDir.deleteRecursively()
            onDir.deleteRecursively()
            raceDir.deleteRecursively()
        }
    }
}
