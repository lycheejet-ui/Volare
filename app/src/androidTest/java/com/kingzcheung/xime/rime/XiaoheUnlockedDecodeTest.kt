package com.kingzcheung.xime.rime

import androidx.test.platform.app.InstrumentationRegistry
import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Exercises JNI task ownership and the nonblocking per-query Rime boundary. */
class XiaoheUnlockedDecodeTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private val prepare get() = RimeEngine::class.java.getDeclaredMethod(
        "nativeXiaohePrepareShadowV2",
        String::class.java, String::class.java, String::class.java,
        Int::class.javaPrimitiveType, String::class.java, Int::class.javaPrimitiveType,
        Long::class.javaPrimitiveType, Long::class.javaPrimitiveType,
        Long::class.javaPrimitiveType, Long::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
    ).apply { isAccessible = true }
    private val decode get() = RimeEngine::class.java.getDeclaredMethod(
        "nativeXiaoheDecodePreparedShadowV2", Long::class.javaPrimitiveType,
    ).apply { isAccessible = true }
    private val release get() = RimeEngine::class.java.getDeclaredMethod(
        "nativeXiaoheReleasePreparedShadowV2", Long::class.javaPrimitiveType,
    ).apply { isAccessible = true }

    private fun prepare(engine: RimeEngine): Long {
        RimeEngine.rimeLock.lock()
        return try {
            val token = engine.currentRevisionToken()
            prepare.invoke(
                engine, "n:n=0|i:i=0|h:h=0|k:k=0", "nihk", "你好", 0, "", 8,
                engine.currentCandidateRevision(), token.engineGeneration, 12000L, 0L, false,
            ) as Long
        } finally {
            RimeEngine.rimeLock.unlock()
        }
    }

    private fun assertPreempted(raw: String) {
        assertEquals("1", raw.lineSequence().first().split('\t').getOrNull(12))
        assertFalse(raw.lineSequence().any { it.startsWith("CANDV2\t") })
    }

    @Test fun productionEvaluatorUsesPreparedV2AndRejectsReentrantLockOwner(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val engine = RimeEngine.getInstance()
        val previousSchema = engine.getCurrentSchema()
        val previousMode = XiaoheCorrectionEngine.mode
        try {
            assertTrue(engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.setInput("nihk")
            val base = engine.getCandidates().firstOrNull().orEmpty()
            val observations = "nihk".map { key ->
                TouchProbabilityModel.TouchObservation(
                    typedKey = key,
                    candidates = listOf(TouchProbabilityModel.KeyLikelihood(key, 0.0, 1.0)),
                )
            }
            XiaoheCorrectionEngine.mode = XiaoheCorrectionEngine.CorrectionMode.RERANK_ENABLED
            val evaluated = XiaoheCorrectionEngine.evaluateWithEngineDiag(
                engine = engine, context = context, observations = observations,
                leftContext = "", requestRevision = engine.currentCandidateRevision(),
                rimeTop1Text = base,
            )
            assertTrue(evaluated.diag.jniInvoked)
            assertTrue(evaluated.diag.normalReturn)
            assertTrue(requireNotNull(evaluated.diag.rawTsv).startsWith("METAV2\t"))
            assertNotNull(evaluated.shadow)
            assertFalse(RimeEngine.rimeLock.isHeldByCurrentThread)

            RimeEngine.rimeLock.lock()
            try {
                val reentrant = XiaoheCorrectionEngine.evaluateWithEngineDiag(
                    engine = engine, context = context, observations = observations,
                    leftContext = "", requestRevision = engine.currentCandidateRevision(),
                    rimeTop1Text = base,
                )
                assertFalse(reentrant.diag.jniInvoked)
                assertTrue(reentrant.diag.staleRejected)
            } finally {
                RimeEngine.rimeLock.unlock()
            }
        } finally {
            XiaoheCorrectionEngine.mode = previousMode
            engine.clearQueuedComposition()
            if (previousSchema.isNotBlank()) engine.switchSchema(previousSchema)
        }
    }

    @Test fun normalDecodeLeavesRealRimeCandidatesUntouchedAcrossLongEdits(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val engine = RimeEngine.getInstance()
        val previousSchema = engine.getCurrentSchema()
        var handle = 0L
        try {
            assertTrue(engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            val base = "womfjbtm".repeat(6)
            val inputs = listOf("nihk", base.take(24), base, base.dropLast(1),
                base.replaceRange(12, 13, "n"))
            for (raw in inputs) {
                engine.clearQueuedComposition()
                engine.setInput(raw)
                val before = engine.getCandidates()
                val call = engine.decodeXiaoheShadowV2WithDiag(
                    engine.currentCandidateRevision(), raw.map { "$it:$it=0" }.joinToString("|"),
                    raw, before.firstOrNull().orEmpty(), 0, "",
                    budgetMicros = 12000L, incrementalPreviousHandle = handle, incrementalEnabled = true,
                )
                engine.releaseXiaoheIncremental(handle)
                handle = call.incrementalHandle
                assertTrue("Expected actual JNI call for ${raw.length} keys", call.jniInvoked)
                assertFalse(call.staleRejected)
                assertTrue(call.normalReturn)
                assertEquals(before, engine.getCandidates())
                val parsed = XiaoheCorrectionEngine.parseShadowV2Output(
                    engine.currentCandidateRevision(), raw, requireNotNull(call.rawTsv))
                assertNotNull(parsed)
                assertEquals(parsed!!.candidates.size, parsed.candidates.distinctBy { it.text }.size)
                assertTrue(parsed.candidates.all { !it.score.ngramFeaturesEvaluated })
                println("VOLARE350_DECODE keys=${raw.length} totalUs=${parsed.perf.totalUs} " +
                    "budgetStop=${parsed.budgetExceeded} candidates=${parsed.candidates.size}")
            }
        } finally {
            engine.releaseXiaoheIncremental(handle)
            engine.clearQueuedComposition()
            if (previousSchema.isNotBlank()) engine.switchSchema(previousSchema)
        }
    }

    @Test fun preparedTaskYieldsWhenRimeLockIsBusyAndRejectsChangedRevision(): Unit = runBlocking {
        assertTrue(RimeConfigHelper.prepareEngine(context))
        val engine = RimeEngine.getInstance()
        val previousSchema = engine.getCurrentSchema()
        try {
            assertTrue(engine.switchSchema("double_pinyin_flypy"))
            engine.setOption("ascii_mode", false)
            engine.setXiaoheBenchOptions(forceHostLexicon = false, ngramOverridePath = "")
            engine.clearQueuedComposition()
            engine.setInput("nihk")
            val busyHandle = prepare(engine)
            assertTrue(busyHandle > 0L)
            try {
                RimeEngine.rimeLock.lock()
                try {
                    // The caller deliberately owns the lock until native decoding returns.
                    // A full-decode lock or blocking query would fail this bounded wait.
                    val result = CompletableFuture.supplyAsync { decode.invoke(engine, busyHandle) as String }
                    assertPreempted(result.get(2, TimeUnit.SECONDS))
                } finally {
                    RimeEngine.rimeLock.unlock()
                }
            } finally {
                release.invoke(engine, busyHandle)
            }

            val staleHandle = prepare(engine)
            assertTrue(staleHandle > 0L)
            try {
                engine.setInput("womf")
                assertPreempted(decode.invoke(engine, staleHandle) as String)
                assertEquals("", decode.invoke(engine, staleHandle) as String)
            } finally {
                release.invoke(engine, staleHandle)
            }

            // The production wrapper must refuse a reentrant caller that would leave
            // an outer lock held throughout native sentence DP.
            RimeEngine.rimeLock.lock()
            try {
                val result = engine.decodeXiaoheShadowV2WithDiag(
                    engine.currentCandidateRevision(), "w:w=0|o:o=0|m:m=0|f:f=0",
                    "womf", "我们", 0, "",
                )
                assertFalse(result.jniInvoked)
                assertTrue(result.staleRejected)
            } finally {
                RimeEngine.rimeLock.unlock()
            }
        } finally {
            engine.clearQueuedComposition()
            if (previousSchema.isNotBlank()) engine.switchSchema(previousSchema)
        }
    }
}
