package com.kingzcheung.xime.learning.pem

import kotlinx.serialization.Serializable

@Serializable
enum class PemErrorType {
    TOUCH_MISS,
    SHUANGPIN_CODE_ERROR,
    PERSONAL_SHORTCUT,
    CANDIDATE_PREFERENCE,
    CONTEXT_AMBIGUOUS,
}

@Serializable
enum class PemMemoryKind {
    CONFIRMED_ERROR,
    PERSONAL_SHORTCUT,
    CANDIDATE_PREFERENCE,
}

@Serializable
enum class PemEvidenceLevel(val level: Int) {
    E0_BROWSE(0),
    E1_NON_TOP1_SELECT(1),
    E2_POST_COMMIT_RESELECT(2),
    E3_CODE_REVISION_COMMIT(3),
    E4_EXPLICIT_USER_CONFIRM(4),
}

@Serializable
enum class PemMemoryStatus {
    SHADOW,
    SUGGEST,
    PROMOTE,
    DISABLED,
}

@Serializable
data class PersonalCorrectionMemory(
    val id: String,
    val inputPattern: String,
    val inputScheme: String,
    val correctedPattern: String? = null,
    val intendedOutput: String,
    val errorType: PemErrorType,
    val memoryKind: PemMemoryKind,
    val evidenceLevel: Int,
    val positiveCount: Int = 1,
    val rejectionCount: Int = 0,
    val successfulCorrectionCount: Int = 0,
    val lastSeenAtMs: Long = 0L,
    val lastConfirmedAtMs: Long = 0L,
    val confidence: Float = 0f,
    val contextFeatures: List<String> = emptyList(),
    val status: PemMemoryStatus = PemMemoryStatus.SHADOW,
    val modelVersion: Int = 1,
)

@Serializable
data class PemTombstone(
    val inputScheme: String,
    val inputPattern: String,
    val intendedOutput: String,
    val deletedAtMs: Long,
)

@Serializable
data class PemStoreDocument(
    val version: Int = 1,
    val memories: List<PersonalCorrectionMemory> = emptyList(),
    val tombstones: List<PemTombstone> = emptyList(),
)

data class PemSuggestion(
    val memoryId: String,
    val intendedOutput: String,
    val memoryKind: PemMemoryKind,
    val status: PemMemoryStatus,
    val confidence: Float,
    val matchType: String,
)

data class PemDiagnostics(
    val totalMemories: Int = 0,
    val shadowCount: Int = 0,
    val suggestCount: Int = 0,
    val promoteCount: Int = 0,
    val disabledCount: Int = 0,
    val tombstoneCount: Int = 0,
    val totalHits: Int = 0,
    val totalRejections: Int = 0,
)
