package com.kingzcheung.xime.rime.u5

import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.rime.XiaoheCorrectionEngine
import com.kingzcheung.xime.service.CandidateOrigin
import com.kingzcheung.xime.service.CandidateType

enum class U5CandidateSource {
    BASE_RIME,
    SHADOW_EXACT,
    SHADOW_CORRECTION,
    U5_SINGLE_EDIT_EXPANSION,
    U5_HOMOPHONE_EXPANSION,
    U5_USER_LEXICON,
}

enum class U5EditOpType {
    NONE,
    SUBSTITUTION,
    INSERTION,
    DELETION,
    TRANSPOSITION,
    MULTI_EDIT,
}

enum class U5PhoneticRelation {
    EXACT,
    HOMOPHONE,
    SINGLE_EDIT_NEIGHBOR,
    SINGLE_EDIT_STRUCTURAL,
    MULTI_EDIT_VARIANT,
}

enum class U5InputClassification {
    CORRECT_BASE,
    CORRECTABLE_TYPO,
    AMBIGUOUS_INPUT,
    UNRECOVERABLE_INPUT,
}

enum class U5DecisionType {
    PROMOTE,
    PRESERVE_BASE,
    ABSTAIN,
}

enum class U5DecisionReason {
    PRESERVE_CLEAN_EXACT_BASE,
    PRESERVE_ENGLISH_OR_MIXED,
    PRESERVE_USER_OR_CELL_DICT,
    PRESERVE_SINGLE_CHAR_OR_SHORT_EXACT,
    PRESERVE_EXACT_MATCH_DOMINATES,
    PRESERVE_NO_CORRECTION_NEEDED,
    ABSTAIN_STALE_OR_INVALID_REVISION,
    ABSTAIN_INVALID_XIAOHE_SPELLING,
    ABSTAIN_INCOMPLETE_EVIDENCE,
    ABSTAIN_LOW_CORRECTION_MARGIN,
    ABSTAIN_LOW_CONFIDENCE,
    ABSTAIN_AMBIGUOUS_COMPETITION,
    ABSTAIN_UNCORROBORATED_SWAP,
    ABSTAIN_UNSUPPORTED_SPATIAL_SUB,
    ABSTAIN_ENGLISH_OR_JIANPIN_RISK,
    ABSTAIN_REPEATED_KEY_RUN,
    ABSTAIN_MULTI_EDIT_RESTRICTED,
    ABSTAIN_SHRINKAGE_BLOCKED,
    ABSTAIN_LOW_LEXICON_QUALITY,
    ABSTAIN_NO_VIABLE_CANDIDATE,
    PROMOTE_SINGLE_EDIT_CORRECTION,
    PROMOTE_SINGLE_EDIT_OVER_WEAK_EXACT,
    PROMOTE_STRUCTURAL_EDIT_CORRECTION,
    PROMOTE_HOMOPHONE_CORRECTION,
    PROMOTE_HIGH_CONFIDENCE_MULTI_EDIT,
}

data class U5EditOperation(
    val type: U5EditOpType,
    val position: Int,
    val fromKeys: String,
    val toKeys: String,
    val qwertyDistance: Double = 0.0,
    val corroboratedByTouch: Boolean = false,
)

data class U5BaseCandidateInput(
    /** Original Rime list rank. Unverified plugin rows use -1 and cannot enter Stage 3.5. */
    val index: Int,
    val text: String,
    val pinyinComment: String = "",
    val isLearnedOrUser: Boolean = false,
    val isAsciiOrEnglish: Boolean = false,
    val correctionHint: String = "",
    val origin: CandidateOrigin = CandidateOrigin.RIME,
    val type: CandidateType = CandidateType.CHINESE,
    val engineIndex: Int = index,
) {
    /** Display rank and engine index are different concepts. Promotion requires both provenance fields. */
    val hasVerifiedRimeOrigin: Boolean
        get() = origin == CandidateOrigin.RIME && type == CandidateType.CHINESE &&
            engineIndex >= 0 && index == engineIndex
}

data class U5ShadowCandidateInput(
    val text: String,
    val pinyin: String,
    val xiaoheCodes: String,
    val primaryEditType: String,
    val editTrace: String,
    val editCount: Int,
    val isCorrected: Boolean,
    val isIncompleteTail: Boolean = false,
    val source: String = "RIME_STATIC_DICT",
    val calibratedLexiconScore: Double = -12.0,
    val rawRimeWeight: Double = 0.0,
    val wordCohesionBonus: Double = 0.0,
    val acousticTouchScore: Double = 0.0,
    val editCost: Double = 0.0,
    val ngramUnigramScore: Double = -12.0,
    val ngramBigramScore: Double = 0.0,
    val ngramTrigramScore: Double = 0.0,
    val totalShadowScore: Double = -12.0,
    val userDbCommitCount: Int = 0,
) {
    companion object {
        fun fromShadowV2(c: XiaoheCorrectionEngine.ShadowCandidateV2Kt): U5ShadowCandidateInput =
            U5ShadowCandidateInput(
                text = c.text,
                pinyin = c.pinyin,
                xiaoheCodes = c.xiaoheCodes,
                primaryEditType = c.primaryEditType,
                editTrace = c.editTrace,
                editCount = c.editCount,
                isCorrected = c.isCorrected,
                isIncompleteTail = c.isIncompleteTail,
                source = c.score.source,
                calibratedLexiconScore = c.score.calibratedLexiconScore,
                rawRimeWeight = c.score.rawRimeWeight,
                wordCohesionBonus = c.score.wordCohesionBonus,
                acousticTouchScore = c.score.acousticTouchScore,
                editCost = c.score.editCost,
                ngramUnigramScore = c.score.ngramUnigramScore,
                ngramBigramScore = c.score.ngramBigramScore,
                ngramTrigramScore = c.score.ngramTrigramScore,
                totalShadowScore = c.score.totalShadowScore,
                userDbCommitCount = c.score.userDbCommitCount,
            )
    }
}

data class U5ExpandedCandidate(
    val originalInput: String,
    val normalizedInput: String,
    val candidateSpelling: String,
    val pinyin: String,
    val candidateText: String,
    val candidateSource: U5CandidateSource,
    val editOperations: List<U5EditOperation>,
    val editDistance: Int,
    val phoneticRelationship: U5PhoneticRelation,
    val generationReason: String,
    val baseRank: Int? = null,
    val rawLexiconLogProb: Double? = null,
    val rawNgramBigram: Double = 0.0,
    val rawNgramTrigram: Double = 0.0,
    val rawAcousticScore: Double? = null,
    val rawEditCost: Double = 0.0,
    val rawWordCohesion: Double = 0.0,
    val rawTotalShadowScore: Double? = null,
    val userDbCommits: Int = 0,
    val sourceTag: String = "U5",
    val isIncompleteTail: Boolean = false,
    val primaryEditTypeRaw: String = "",
)

data class U5ScoreBreakdown(
    val lexiconComponent: Double,
    val ngramComponent: Double,
    val acousticComponent: Double,
    val phoneticComponent: Double,
    val editPenalty: Double,
    val uncorroboratedSwapPenalty: Double,
    val multiEditPenalty: Double,
    val unifiedScore: Double,
    val wordCohesionComponent: Double = 0.0,
    val nativeScoreAnchored: Boolean = false,
)

data class U5ScoredCandidate(
    val candidate: U5ExpandedCandidate,
    val scores: U5ScoreBreakdown,
    val calibratedConfidence: Double,
    val marginVsBase: Double,
)

data class U5DecisionProfile(
    val profileId: String = "u5_tuned_v1",
    val maxSingleEditSpellings: Int = 32,
    val maxHomophoneExpansions: Int = 10,
    val maxCandidatesReturned: Int = 24,
    val maxPromotableEditDistance: Int = 2,
    val cleanCenterTapMaxAltLlr: Double = -2.35,
    val minSpatialSubAltLlr: Double = -2.15,
    val neighborSlipOverrideLlr: Double = -2.05,
    val uncorroboratedSwapPenalty: Double = 2.30,
    val uncorroboratedSwapMinMargin: Double = 2.60,
    val uncorroboratedSwapMinConfidence: Double = 0.72,
    val multiEditExtraPenalty: Double = 0.15,
    val multiEditMinMargin: Double = 0.60,
    val multiEditMinRunnerUpMargin: Double = 0.40,
    val multiEditMinConfidence: Double = 0.46,
    val multiEditMinPerCharLex: Double = -4.60,
    val minCorrectionMargin: Double = 0.25,
    val minRunnerUpMargin: Double = 0.20,
    val minCalibratedConfidence: Double = 0.44,
    val minPerCharLexPromote: Double = -7.00,
    val exactDisplacementMinMargin: Double = 1.40,
    val exactDisplacementMinLexGain: Double = 1.60,
    val exactDisplacementMinTouchAltLlr: Double = -2.15,
    val weakExactMaxPerCharLex: Double = -5.95,
    val cohesiveExactMinPromoteMargin: Double = 4.20,
    val highMarginSpatialSubOverrideMargin: Double = 1.90,
    val highMarginSpatialSubMinPerCharLex: Double = -5.20,
    val ambiguityBandThreshold: Double = 0.30,
    val confidenceSlope: Double = 0.62,
    val confidenceMarginCenter: Double = 0.70,
    val confidenceLexWeight: Double = 0.14,
    val confidenceLexCenter: Double = -5.50,
    val allowExactPathRecovery: Boolean = true,
    /**
     * Promotion reachability gate: a promoted text must already exist in the Rime candidate
     * list, and its Rime rank must be <= this value (`0` == already top-1, i.e. no-op).
     *
     * Evidence (offline replay over 5015 labelled events, PROMOTE n=434):
     *  - 99 promotions (22.8%) targeted a text absent from the Rime list; for 65 of them
     *    Rime top-1 was already correct => measurable harm, never a measurable help.
     *  - Accepted promotions by Rime rank: 0-2 => 47/138, 3-5 => 4/46, 6-10 => 0/21, 11+ => 0/130.
     */
    val maxPromotableBaseRank: Int = 2,
    /**
     * Minimum calibrated confidence required to promote. Below 0.20 the promote branch is
     * measurably negative (accepted 3/53, harm 38, help 3).
     */
    val minPromoteConfidence: Double = 0.20,
    /**
     * When false, U5 never promotes a candidate whose only provenance is the pristine Rime
     * candidate list (no user/cell lexicon, no shadow evidence). Evidence: 10/10 such
     * promotions at reachable ranks were harmful.
     */
    val allowBaseRimePromotion: Boolean = false,
) {
    companion object {
        val DEFAULT = U5DecisionProfile()
    }
}

data class U5CorrectionRequest(
    val originalInput: String,
    val leftContext: String = "",
    val compositionRevision: Long = 1L,
    val candidateRevision: Long = 1L,
    val expectedCandidateRevision: Long = 1L,
    val baseCandidates: List<U5BaseCandidateInput> = emptyList(),
    val shadowCandidates: List<U5ShadowCandidateInput> = emptyList(),
    val touchObservations: List<TouchProbabilityModel.TouchObservation> = emptyList(),
    val exactPathValid: Boolean? = null,
    val englishGuardTriggered: Boolean = false,
    val isKnownEnglishWord: Boolean = false,
    val baseTop1SingleDictEntry: Boolean = false,
    val baseTop1LexiconLp: Double = -99.0,
    val baseTop1SpanLen: Int = -1,
    val baseSegLen: Int = -1,
    val baseHasFullSpanAscii: Boolean = false,
    /** 3.2.0 (B2)：P2 简拼已开启时为 true，避免 U5 重复派生裸声母候选。 */
    val baseAlreadyCoversBareInitial: Boolean = false,
    /** 3.2.0 (A3)：当前模糊音掩码，仅用于五维诊断统计，不参与打分。 */
    val fuzzyMask: Int = 0,
    val profile: U5DecisionProfile = U5DecisionProfile.DEFAULT,
    /** Append-only suggestions may introduce a native candidate absent from the Rime list. */
    val appendOnlySuggestions: Boolean = false,
)

data class U5RankingTrace(
    val originalInput: String,
    val normalizedInput: String,
    val compositionRevision: Long,
    val candidateRevision: Long,
    val inputClassification: U5InputClassification,
    val decisionType: U5DecisionType,
    val decisionReason: U5DecisionReason,
    val baseCandidateText: String,
    val baseCandidateScore: Double,
    val correctedCandidateText: String?,
    val correctedCandidateScore: Double?,
    val correctionMargin: Double,
    val runnerUpMargin: Double,
    val calibratedConfidence: Double,
    val candidateExpansionCount: Int,
    val deduplicatedCandidateCount: Int,
    val homophoneExpansionCount: Int,
    val rejectedMalformedCount: Int,
    val latencyMicros: Long,
    val scoredCandidates: List<U5ScoredCandidate>,
    val triggeredGuards: List<String>,
    val touchMaxAltLlr: Double?,
    val touchOverlapOrFastSwap: Boolean,
    val touchRapidBounce: Boolean,
)

data class U5CorrectionResult(
    val inputClassification: U5InputClassification,
    val decisionType: U5DecisionType,
    val decisionReason: U5DecisionReason,
    val promotedCandidate: U5ScoredCandidate?,
    val rankedCandidates: List<U5ScoredCandidate>,
    val trace: U5RankingTrace,
)
