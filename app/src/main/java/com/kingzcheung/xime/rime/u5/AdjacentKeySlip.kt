package com.kingzcheung.xime.rime.u5

import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot

enum class AdjacentKeyRelation {
    HORIZONTAL,
    DIAGONAL,
}

enum class KeyboardGeometrySource {
    MEASURED_LAYOUT,
    STANDARD_QWERTY,
}

data class AdjacentKeyReplacement(
    val position: Int,
    val typedKey: Char,
    val replacementKey: Char,
    val relation: AdjacentKeyRelation,
    val keyDistance: Double,
    val typedCode: String,
    val replacementCode: String,
    val syllableCodes: List<String>,
    val geometrySource: KeyboardGeometrySource,
)

data class AdjacentKeyCandidateInput(
    val text: String,
    val pinyin: String,
    val visibleRank: Int,
    val origin: CandidateOrigin,
    val type: CandidateType,
    val engineIndex: Int,
    val rawRimeScore: Float,
)

data class AdjacentKeyCandidateEvidence(
    val candidateText: String,
    val candidateCode: String,
    val visibleRank: Int,
    val engineIndex: Int,
    val rawRimeScore: Float,
    val replacement: AdjacentKeyReplacement,
)

data class AdjacentKeyTransitionPrior(
    val exposureCount: Int,
    val selectedCount: Int,
) {
    init {
        require(exposureCount >= 0)
        require(selectedCount >= 0)
        require(selectedCount <= exposureCount)
    }
}

/** Feature vector keeps the native Rime score, U5 confidence and observed transition rate separate. */
data class AdjacentKeyScoreFeatures(
    val candidateRank: Int,
    val rawRimeScore: Float,
    val physicalRelation: AdjacentKeyRelation,
    val physicalDistance: Double,
    val transitionExposureCount: Int,
    val transitionSelectedCount: Int,
    val transitionSelectionRate: Double?,
    val u5Confidence: Double?,
)

/** Generates single-key alternatives from QWERTY geometry and the authoritative FLYPY syllable codec. */
object AdjacentKeySlipGenerator {
    private const val MAX_CODE_LENGTH = 24
    private const val MAX_DISTANCE = 1.30
    private const val MAX_NEIGHBORS_PER_KEY = 8
    private val alphabet: Set<Char> = ('a'..'z').toSet()

    private data class Neighbor(
        val key: Char,
        val relation: AdjacentKeyRelation,
        val distance: Double,
    )

    private data class KeyboardGeometry(
        val source: KeyboardGeometrySource,
        val neighbors: Map<Char, List<Neighbor>>,
    )

    @Volatile
    private var cachedMeasuredRects: Map<Char, LetterKeyRect>? = null

    @Volatile
    private var cachedMeasuredGeometry: KeyboardGeometry? = null

    private val standardGeometry: KeyboardGeometry by lazy {
        val standardRects = linkedMapOf<Char, LetterKeyRect>()
        val rows = listOf("qwertyuiop" to 0f, "asdfghjkl" to 0.25f, "zxcvbnm" to 0.75f)
        rows.forEachIndexed { row, (letters, offset) ->
            letters.forEachIndexed { column, key ->
                standardRects[key] = LetterKeyRect(column + offset, row.toFloat(), 1f, 1f)
            }
        }
        KeyboardGeometry(KeyboardGeometrySource.STANDARD_QWERTY, buildNeighbors(standardRects))
    }

    /** One immutable geometry snapshot is read per evaluation. Complete measured layouts are cached. */
    fun generateSingleKeyAlternates(
        rawCode: String,
        measuredRects: Map<Char, LetterKeyRect> = VolareTouchSession.currentRects,
        maxResults: Int = 128,
    ): List<AdjacentKeyReplacement> {
        val code = XiaoheSyllableCodec.normalizeInput(rawCode)
        if (code.length !in 2..MAX_CODE_LENGTH || code.length % 2 != 0 || code.any { it !in alphabet }) return emptyList()
        val resultLimit = maxResults.coerceIn(0, 128)
        if (resultLimit == 0) return emptyList()
        val geometry = geometryFor(measuredRects)
        val byCode = LinkedHashMap<String, AdjacentKeyReplacement>()
        for (position in code.indices) {
            val typed = code[position]
            for (neighbor in geometry.neighbors[typed].orEmpty()) {
                val alternate = StringBuilder(code).also { it.setCharAt(position, neighbor.key) }.toString()
                val syllables = XiaoheSyllableCodec.segmentExactSyllables(alternate) ?: continue
                byCode.putIfAbsent(
                    alternate,
                    AdjacentKeyReplacement(
                        position = position,
                        typedKey = typed,
                        replacementKey = neighbor.key,
                        relation = neighbor.relation,
                        keyDistance = neighbor.distance,
                        typedCode = code,
                        replacementCode = alternate,
                        syllableCodes = syllables,
                        geometrySource = geometry.source,
                    ),
                )
                if (byCode.size >= resultLimit) return byCode.values.toList()
            }
        }
        return byCode.values.toList()
    }

    internal fun resetGeometryCacheForTest() {
        synchronized(this) {
            cachedMeasuredRects = null
            cachedMeasuredGeometry = null
        }
    }

    private fun geometryFor(rects: Map<Char, LetterKeyRect>): KeyboardGeometry {
        if (!isCompleteMeasuredLayout(rects)) return standardGeometry
        cachedMeasuredGeometry?.let { cached ->
            if (cachedMeasuredRects == rects) return cached
        }
        return synchronized(this) {
            cachedMeasuredGeometry?.takeIf { cachedMeasuredRects == rects } ?: run {
                val geometry = KeyboardGeometry(KeyboardGeometrySource.MEASURED_LAYOUT, buildNeighbors(rects))
                cachedMeasuredRects = rects.toMap()
                cachedMeasuredGeometry = geometry
                geometry
            }
        }
    }

    private fun isCompleteMeasuredLayout(rects: Map<Char, LetterKeyRect>): Boolean =
        rects.keys == alphabet && rects.values.all {
            it.x.isFinite() && it.y.isFinite() && it.width.isFinite() && it.height.isFinite() &&
                it.width > 0f && it.height > 0f
        }

    private fun buildNeighbors(rects: Map<Char, LetterKeyRect>): Map<Char, List<Neighbor>> =
        rects.mapValues { (key, from) ->
            rects.asSequence()
                .filter { it.key != key }
                .map { (other, to) ->
                    val dx = ((to.x + to.width / 2f) - (from.x + from.width / 2f)) /
                        ((to.width + from.width) / 2f)
                    val dy = ((to.y + to.height / 2f) - (from.y + from.height / 2f)) /
                        ((to.height + from.height) / 2f)
                    val distance = hypot(dx.toDouble(), dy.toDouble())
                    val relation = if (kotlin.math.abs(dy) < 0.35f) {
                        AdjacentKeyRelation.HORIZONTAL
                    } else {
                        AdjacentKeyRelation.DIAGONAL
                    }
                    Neighbor(other, relation, distance)
                }
                .filter { it.distance in 0.01..MAX_DISTANCE }
                .sortedWith(compareBy<Neighbor> { it.distance }.thenBy { it.key })
                .take(MAX_NEIGHBORS_PER_KEY)
                .toList()
        }
}

/** Matches generated alternates to confirmed Rime rows. It never creates or commits candidates. */
object AdjacentKeySlipCandidateEvaluator {
    fun evaluateExistingRimeCandidates(
        rawCode: String,
        candidates: List<AdjacentKeyCandidateInput>,
        measuredRects: Map<Char, LetterKeyRect> = VolareTouchSession.currentRects,
    ): List<AdjacentKeyCandidateEvidence> {
        val alternates = AdjacentKeySlipGenerator.generateSingleKeyAlternates(rawCode, measuredRects)
            .associateBy { it.replacementCode }
        if (alternates.isEmpty()) return emptyList()
        return candidates.asSequence()
            .filter {
                it.text.isNotBlank() && it.visibleRank >= 0 && it.origin == CandidateOrigin.RIME &&
                    it.type == CandidateType.CHINESE && it.engineIndex >= 0
            }
            .mapNotNull { candidate ->
                val code = XiaoheSyllableCodec.encodePinyinPhrase(candidate.pinyin)?.replace(" ", "") ?: return@mapNotNull null
                val replacement = alternates[code] ?: return@mapNotNull null
                AdjacentKeyCandidateEvidence(
                    candidateText = candidate.text,
                    candidateCode = code,
                    visibleRank = candidate.visibleRank,
                    engineIndex = candidate.engineIndex,
                    rawRimeScore = candidate.rawRimeScore,
                    replacement = replacement,
                )
            }
            .sortedWith(compareBy<AdjacentKeyCandidateEvidence> { it.visibleRank }.thenBy { it.replacement.keyDistance })
            .toList()
    }
}

/** Keeps feature values interpretable and avoids adding U5 confidence to native Rime weights. */
object AdjacentKeySlipScorer {
    fun scoreFeatures(
        evidence: AdjacentKeyCandidateEvidence,
        prior: AdjacentKeyTransitionPrior,
        u5Confidence: Double?,
    ): AdjacentKeyScoreFeatures = AdjacentKeyScoreFeatures(
        candidateRank = evidence.visibleRank,
        rawRimeScore = evidence.rawRimeScore,
        physicalRelation = evidence.replacement.relation,
        physicalDistance = evidence.replacement.keyDistance,
        transitionExposureCount = prior.exposureCount,
        transitionSelectedCount = prior.selectedCount,
        transitionSelectionRate = prior.exposureCount.takeIf { it > 0 }?.let { prior.selectedCount.toDouble() / it },
        u5Confidence = u5Confidence,
    )
}

/** D stays in Shadow until its independent chronological validation gate is explicitly passed. */
object AdjacentKeySlipPromotionGate {
    fun isEligible(
        evidence: AdjacentKeyCandidateEvidence,
        stage35Authorized: Boolean,
        u5Confidence: Double,
        algorithmValidatedForRuntime: Boolean = false,
    ): Boolean = algorithmValidatedForRuntime && stage35Authorized &&
        evidence.visibleRank in 1..U5DecisionProfile.DEFAULT.maxPromotableBaseRank &&
        evidence.engineIndex >= 0 && u5Confidence.isFinite() &&
        u5Confidence >= U5DecisionProfile.DEFAULT.minPromoteConfidence
}

/** Aggregate-only runtime counters. Candidate text and input code are never retained here. */
object AdjacentKeySlipDiagnostics {
    data class Snapshot(
        val evaluations: Long,
        val generatedAlternates: Long,
        val reachableCandidates: Long,
        val adjacentU5Targets: Long,
    )

    private val evaluations = AtomicLong(0L)
    private val generatedAlternates = AtomicLong(0L)
    private val reachableCandidates = AtomicLong(0L)
    private val adjacentU5Targets = AtomicLong(0L)

    fun record(
        alternateCount: Int,
        evidence: List<AdjacentKeyCandidateEvidence>,
        u5TargetText: String?,
    ) {
        evaluations.incrementAndGet()
        generatedAlternates.addAndGet(alternateCount.toLong().coerceAtLeast(0L))
        reachableCandidates.addAndGet(evidence.size.toLong())
        if (!u5TargetText.isNullOrBlank() && evidence.any { it.candidateText == u5TargetText }) {
            adjacentU5Targets.incrementAndGet()
        }
    }

    fun snapshot(): Snapshot = Snapshot(
        evaluations = evaluations.get(),
        generatedAlternates = generatedAlternates.get(),
        reachableCandidates = reachableCandidates.get(),
        adjacentU5Targets = adjacentU5Targets.get(),
    )

    internal fun resetForTest() {
        evaluations.set(0L)
        generatedAlternates.set(0L)
        reachableCandidates.set(0L)
        adjacentU5Targets.set(0L)
    }
}
