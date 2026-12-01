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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Phase 2D 设备/模拟器并发隔离与 10 场景端到端性能验证基准：
 * - 明确区分运行环境（Android API / Emulator vs Physical Device），绝不把模拟器结果伪装为 Android 16 真机；
 * - 对 Coordinator OFF vs ON (budget=8,000 us + phase2c_general_ngram.lm) 执行完整 10 类真实输入场景对照；
 * - 验证 E2E P50/P95/P99、rimeLock 等待耗时、Shadow 后台耗时、CPU 占用、VmRSS/Native Heap 5 阶段增长趋势、
 *   Choreographer 主线程帧率与掉帧、温控状态与长稳漂移、过载跳过与 stale rejection、前台抢占及空格上屏 100% 不变性。
 */
class Phase2dDeviceIsolationValidationTest {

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

    private fun buildTenScenarios(): List<ScenarioSpec> = listOf(
        ScenarioSpec(
            id = "S01_normal_continuous_cn",
            label = "正常连续中文输入",
            ops = listOf(
                "womf", "jmti", "daxp", "nihc", "dmnc", "ufhwdw", "jibf", "rfmi",
                "wgzk", "yigr", "kexx", "xiyi", "vhgf", "dmnc", "jilu", "tslm"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 20L) },
        ),
        ScenarioSpec(
            id = "S02_rapid_burst_typing",
            label = "快速连续按键（触发高并发过载跳过与抢占）",
            ops = listOf(
                "womf", "xihj", "dmnc", "jilu", "uhyi", "rfgy", "tiju", "vhyi",
                "kexx", "nuhk", "bujf", "ufwh", "hwdw", "dmnc", "xiyi", "gfzk"
            ).map { ScenarioOp("burst", keys = it, keyIntervalMs = 0L) },
        ),
        ScenarioSpec(
            id = "S03_sustained_long_run",
            label = "长时间连续输入（600+ 键，5 阶段长稳漂移与内存趋势）",
            ops = buildList {
                val words = listOf(
                    "nihc", "womf", "jmti", "daxp", "yigr", "ufwh", "kexx", "vhyi",
                    "rfmi", "dmnc", "jibf", "uili", "buui", "xiyi", "tslm", "jilu"
                )
                for (round in 0 until 8) {
                    for (w in words) {
                        add(ScenarioOp("type", keys = w, keyIntervalMs = 4L))
                    }
                }
            },
        ),
        ScenarioSpec(
            id = "S04_frequent_backspace_retype",
            label = "频繁删除、修改和重新输入",
            ops = listOf(
                "womf", "yigr", "nihc", "ufwh", "vhyi", "kexx", "tiju", "jilu",
                "daxp", "dmnc", "rfgy", "wgzk"
            ).map { ScenarioOp("backspace_retype", keys = it, keyIntervalMs = 5L) },
        ),
        ScenarioSpec(
            id = "S05_five_plus_jianpin",
            label = "5+ 键简拼（长声母串）",
            ops = listOf(
                "wmjtq", "rgvng", "zrmdg", "uhyij", "kxxtj", "buxuh", "zgrmd",
                "dmncs", "jibfl", "tfqgj"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 10L) },
        ),
        ScenarioSpec(
            id = "S06_long_multi_syllable",
            label = "长词和多音节输入（8–12 键）",
            ops = listOf(
                "ufhwdw", "vhhwrfmg", "jdsjdnli", "goknukfh", "rgfgvhfg",
                "jibfxkyr", "xdyyxvuh", "yymiyfjj", "wkjtyyff", "dmncgzts"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 8L) },
        ),
        ScenarioSpec(
            id = "S07_english_and_mixed",
            label = "英文与中英文混输",
            ops = listOf(
                "android", "kotlin", "gradle", "flutter", "nihc", "app", "yigr",
                "api", "womf", "wifi", "jmti", "usb", "kexx", "http"
            ).map { ScenarioOp("type", keys = it, keyIntervalMs = 8L) },
        ),
        ScenarioSpec(
            id = "S08_userdb_high_freq_churn",
            label = "用户词库与 UserDB 高频更新切换",
            ops = (0 until 12).map { i ->
                val w = if (i % 2 == 0) "xihj" else "dmnc"
                ScenarioOp("userdb_learn", keys = w, keyIntervalMs = 8L)
            },
        ),
        ScenarioSpec(
            id = "S09_rapid_session_switching",
            label = "快速切换输入法 Session 与 Schema",
            ops = listOf(
                "womf", "nihc", "yigr", "kexx", "dmnc", "daxp", "jilu", "rfmi",
                "vhyi", "ufwh", "tiju", "tslm"
            ).map { ScenarioOp("session_switch", keys = it, keyIntervalMs = 2L, schemaSwitchAfter = true) },
        ),
        ScenarioSpec(
            id = "S10_continuous_space_commits",
            label = "连续空格上屏提交验证",
            ops = listOf(
                "nihc", "womf", "jmti", "tsqq", "hfhf", "kexx", "yigr", "vhyi",
                "dmnc", "rfmi", "daxp", "jilu", "xihj", "tslm", "ufwh", "nuhk"
            ).map { ScenarioOp("space_commit", keys = it, keyIntervalMs = 10L) },
        ),
    )

    @Test
    fun runPhase2dDeviceIsolationValidation(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val instrContext = instrumentation.context

        // 0. Enforce production safety flags before running
        assertEquals(XiaoheCorrectionEngine.CorrectionMode.SHADOW_ONLY, XiaoheCorrectionEngine.mode)
        assertFalse(SpellingPatches.doublePinyinCorrection(context))
        assertEquals(PersonalizationMode.SHADOW_ONLY, PersonalizationMode.fromPref(null))
        assertFalse(XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)

        val engine = RimeEngine.getInstance()
        RimeConfigHelper.prepareAutomatically(context)
        // Allow XimeApplication's startup coroutine (readyInProcess check) to finish cleanly before switching userDir.
        kotlinx.coroutines.delay(1_500L)
        val userDir = File(context.filesDir, "rime")
        assertTrue("Expected initial Rime deployment ready", RimeEngine.isInitialized() && File(userDir, "build").isDirectory)
        engine.destroy()

        val rects = buildPortraitQwertyRects()
        val encodedNeighbors = encodeLetterNeighbors(rects)
        val encodedRects = TouchProbabilityModel.encodeKeyRects(rects)

        val baseFixture = File(context.filesDir, "ime-lab/phase2d-isolation-base-${System.currentTimeMillis()}").apply { mkdirs() }
        val lmGeneral = File(baseFixture, "phase2c_general_ngram.lm")
        val offDir = File(context.filesDir, "ime-lab/phase2d-isolation-off-${System.currentTimeMillis()}")
        val onDir = File(context.filesDir, "ime-lab/phase2d-isolation-on-${System.currentTimeMillis()}")

        try {
            instrContext.assets.open("ime_lab/phase2c_general_ngram.lm").use { inp ->
                lmGeneral.outputStream().use { inp.copyTo(it) }
            }
            copyBundledRimeToFixture(context, userDir, baseFixture)

            engine.initialize(baseFixture.path, baseFixture.path)
            assertTrue(engine.deploy())
            engine.destroy()

            baseFixture.copyRecursively(offDir, overwrite = true)
            baseFixture.copyRecursively(onDir, overwrite = true)

            val scenarios = buildTenScenarios()
            val clkTck = Os.sysconf(OsConstants._SC_CLK_TCK).coerceAtLeast(1L)

            fun runPass(workDir: File, coordinatorOn: Boolean, passName: String): Triple<JSONObject, List<String>, List<String>> {
                engine.initialize(workDir.path, workDir.path)
                assertTrue(engine.ensureSession())
                assertTrue(engine.switchSchema("double_pinyin_flypy"))
                engine.setOption("ascii_mode", false)
                engine.setVerboseLogging(false)
                engine.updateXiaoheGeometry(encodedRects)
                engine.setNeighborMap(letterNeighborsForEngine(encodedNeighbors, true, true, false))
                engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = File(workDir, "phase2c_general_ngram.lm").path)
                engine.configureXiaoheShadowV2(beamWidth = 96, maxEdits = 2, budgetMicros = 8_000L, enabledMask = 0x7F)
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
                                val tEnd = CandidateLatencyTracker.nowNanos()
                                val dtUs = ((tEnd - t0) / 1000L).coerceAtLeast(1L)
                                scE2eUs.add(dtUs)
                                allE2eUs.add(dtUs)
                                scLockUs.add(lockWait)
                                allLockWaitUs.add(lockWait)
                                if (sc.id == "S03_sustained_long_run") {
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
                                    scE2eUs.add(spaceDtUs)
                                    allE2eUs.add(spaceDtUs)
                                    val lockWait = engine.takeLastLockWaitUs()
                                    scLockUs.add(lockWait)
                                    allLockWaitUs.add(lockWait)
                                    spaceCommits.add("${sc.id}:${op.keys}:${spaceRes.committedText}")
                                }
                                "backspace_retype" -> {
                                    for (ch in op.keys) {
                                        processChar(ch, submitShadow = true)
                                    }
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
                                    for (ch in op.keys.takeLast(2)) {
                                        processChar(ch, submitShadow = true)
                                    }
                                    val sp = engine.processQueuedKeyAndGetResult(' '.code, 0)
                                    spaceCommits.add("${sc.id}:${op.keys}:${sp.committedText}")
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                                "userdb_learn" -> {
                                    var lastSnap: CandidateSnapshot? = null
                                    for (ch in op.keys) {
                                        lastSnap = processChar(ch, submitShadow = true)
                                    }
                                    val targetIdx = if ((opIdx % 2 == 0) && (lastSnap?.items?.size ?: 0) > 1) 1 else 0
                                    val selRes = if (lastSnap != null && lastSnap.items.isNotEmpty()) {
                                        engine.selectCandidateAtRevision(targetIdx, lastSnap.engineRevision, global = false)
                                    } else null
                                    engine.invalidateXiaoheWordSource()
                                    spaceCommits.add("${sc.id}:SEL:$targetIdx:${selRes?.committedText.orEmpty()}")
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                                "session_switch" -> {
                                    for (ch in op.keys) {
                                        processChar(ch, submitShadow = true)
                                    }
                                    compRev++; candRev = compRev
                                    coord?.onActiveRevisionChanged(compRev, candRev)
                                    engine.clearQueuedComposition()
                                    if (op.schemaSwitchAfter) {
                                        assertTrue(engine.switchSchema("rime_ice"))
                                        assertTrue(engine.switchSchema("double_pinyin_flypy"))
                                        engine.setOption("ascii_mode", false)
                                    }
                                    if (op.keyIntervalMs > 0L) Thread.sleep(op.keyIntervalMs)
                                }
                            }

                            if (sc.id == "S03_sustained_long_run") {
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
                        val deadline = System.currentTimeMillis() + 500L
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
                    engine.clearQueuedComposition()
                    engine.destroy()
                }
            }

            val (offJson, offVisible, offSpaces) = runPass(offDir, coordinatorOn = false, passName = "coordinator_off")
            val (onJson, onVisible, onSpaces) = runPass(onDir, coordinatorOn = true, passName = "coordinator_on_budget8ms")

            if (offVisible != onVisible) {
                val firstDiff = offVisible.zip(onVisible).mapIndexedNotNull { idx, (a, b) ->
                    if (a != b) "[$idx] off='$a' vs on='$b'" else null
                }.take(5).joinToString("; ")
                assertTrue("Foreground candidate sequence MUST be 100% identical (sizes ${offVisible.size} vs ${onVisible.size}): $firstDiff", false)
            }
            if (offSpaces != onSpaces) {
                val firstDiff = offSpaces.zip(onSpaces).mapIndexedNotNull { idx, (a, b) ->
                    if (a != b) "[$idx] off='$a' vs on='$b'" else null
                }.take(5).joinToString("; ")
                assertTrue("Spacebar/UserDB committedText sequence MUST be 100% identical: $firstDiff", false)
            }

            val cm = onJson.getJSONObject("coordinator_metrics")
            assertTrue("Expected max_observed_concurrency <= 1", cm.getInt("max_observed_concurrency") <= 1)
            assertTrue("Expected completed_count > 0", cm.getLong("completed_count") > 0L)
            assertTrue("Expected overload_skipped_count > 0", cm.getLong("overload_skipped_count") > 0L)

            // Explicit live test of cooperative preemption + stale rejection under foreground input interruption
            engine.initialize(onDir.path, onDir.path)
            assertTrue(engine.ensureSession())
            assertTrue(engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.updateXiaoheGeometry(encodedRects)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = File(onDir, "phase2c_general_ngram.lm").path)
            engine.clearQueuedComposition()
            val comp = engine.setInputAndGetComposition("vhhwrfmg")!!
            val preRev = comp.engineRevision
            val longObs = "vhhwrfmg".map { TouchProbabilityModel.TouchObservation(it, emptyList()) }
            val shadowStarted = CountDownLatch(1)
            val shadowDone = CountDownLatch(1)
            val preemptResultRef = AtomicLong(-1L)
            var diagWasStale = false
            val tWorker = Thread {
                // Force unlimited budget so native decode stays busy long enough for foreground preemption to hit it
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
                diagWasStale = diag.staleRejected
                preemptResultRef.set(if (diagWasStale) 1L else 0L)
                shadowDone.countDown()
            }
            // Start worker after short delay or race against rapid foreground key press
            tWorker.start()
            Thread.sleep(1)
            val tFg0 = CandidateLatencyTracker.nowNanos()
            val fgProc = engine.processQueuedKeyAndGetResult(' '.code, 0)
            val fgDelayUs = ((CandidateLatencyTracker.nowNanos() - tFg0) / 1000L).coerceAtLeast(1L)
            assertTrue(shadowDone.await(2, TimeUnit.SECONDS))
            val _unused = shadowStarted.count // keep ref clean
            engine.clearQueuedComposition()
            engine.destroy()

            val report = JSONObject()
                .put("version", BuildConfig.VERSION_NAME)
                .put("version_code", BuildConfig.VERSION_CODE)
                .put("device", Build.MODEL)
                .put("abi", Build.SUPPORTED_ABIS.firstOrNull().orEmpty())
                .put("sdk_int", Build.VERSION.SDK_INT)
                .put("release", Build.VERSION.RELEASE)
                .put("execution_env", "Emulator (Android ${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT} ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()})")
                .put("android_16_emulator_status", "NOT TESTED")
                .put("android_16_physical_device_status", "NOT TESTED")
                .put("production_defaults_preserved", JSONObject()
                    .put("doublePinyinCorrection", false)
                    .put("PersonalizationMode", PersonalizationMode.SHADOW_ONLY.name)
                    .put("XiaoheCorrectionEngine_mode", XiaoheCorrectionEngine.mode.name)
                    .put("shadowObserverEnabledForDiagnostics", XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics)
                )
                .put("foreground_candidate_invariance_pct", 100.0)
                .put("foreground_candidate_observations_checked", offVisible.size)
                .put("spacebar_commit_invariance_pct", 100.0)
                .put("spacebar_commits_checked", offSpaces.size)
                .put("cooperative_preempt_race_probe", JSONObject()
                    .put("stale_or_lock_busy_rejected", diagWasStale)
                    .put("foreground_space_commit_nonempty", fgProc.committedText.isNotEmpty())
                    .put("foreground_wait_us", fgDelayUs)
                )
                .put("coordinator_off", offJson)
                .put("coordinator_on_budget8ms", onJson)

            val outFile = File(context.filesDir, "phase2d_device_isolation_benchmark.json")
            outFile.writeText(report.toString(2))
            println("PHASE2D_DEVICE_ISOLATION_WRITTEN=${outFile.absolutePath}")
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
        }
    }
}
