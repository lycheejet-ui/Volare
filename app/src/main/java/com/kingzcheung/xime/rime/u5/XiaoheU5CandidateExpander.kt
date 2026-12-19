package com.kingzcheung.xime.rime.u5

import kotlin.math.abs

/**
 * Pure-Kotlin candidate generator implementing:
 * - U5-A: Homophone and phonetic candidate expansion within strict search bounds
 * - U5-B: Conservative single-edit preference & traceable edit provenance
 * - Deterministic deduplication preserving lowest edit distance & Base rank
 */
object XiaoheU5CandidateExpander {

    data class ExpansionOutput(
        val candidates: List<U5ExpandedCandidate>,
        val rawExpandedCount: Int,
        val deduplicatedCount: Int,
        val homophoneExpandedCount: Int,
        val rejectedMalformedCount: Int,
    )

    fun expand(
        request: U5CorrectionRequest,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        lexiconProvider: U5LexiconProvider? = null,
    ): ExpansionOutput {
        val original = request.originalInput
        val norm = XiaoheSyllableCodec.normalizeInput(original)
        if (norm.isEmpty() || !XiaoheSyllableCodec.isAsciiLettersOnly(norm)) {
            return ExpansionOutput(emptyList(), 0, 0, 0, 0)
        }

        val profile = request.profile
        val pool = ArrayList<U5ExpandedCandidate>(32)
        val baseRankByText = HashMap<String, Int>(request.baseCandidates.size)
        var rejectedMalformed = 0

        // 1. Ingest Base Rime candidates (dedup rank map preserved).
        for (base in request.baseCandidates) {
            if (base.text.isBlank()) continue
            if (base.hasVerifiedRimeOrigin) baseRankByText.putIfAbsent(base.text, base.index)
            if (base.isAsciiOrEnglish || !XiaoheSyllableCodec.isPureHanziText(base.text)) {
                continue
            }
            val resolvedPinyin = XiaoheU5HomophoneIndex.normalizePinyinPhrase(
                base.pinyinComment.ifBlank { lexiconProvider?.pinyinForText(base.text).orEmpty() }
            )
            val resolvedCodeStr = if (resolvedPinyin.isNotBlank()) {
                XiaoheSyllableCodec.encodePinyinPhrase(resolvedPinyin).orEmpty()
            } else ""
            val compactCode = resolvedCodeStr.replace(" ", "")
            val (dist, ops) = if (compactCode.isNotEmpty()) {
                computeMinimalOps(norm, compactCode, touchSignals)
            } else {
                0 to emptyList()
            }
            if (dist > profile.maxPromotableEditDistance + 1 && base.index > 0) {
                continue
            }
            val rel = classifyRelation(dist, ops.firstOrNull()?.type ?: U5EditOpType.NONE)
            pool.add(
                U5ExpandedCandidate(
                    originalInput = original,
                    normalizedInput = norm,
                    candidateSpelling = resolvedCodeStr.ifBlank { norm },
                    pinyin = resolvedPinyin,
                    candidateText = base.text,
                    candidateSource = if (base.isLearnedOrUser) U5CandidateSource.U5_USER_LEXICON else U5CandidateSource.BASE_RIME,
                    editOperations = ops,
                    editDistance = dist,
                    phoneticRelationship = rel,
                    generationReason = if (base.correctionHint.isNotBlank()) "base_rime_hint:" + base.correctionHint
                        else if (base.hasVerifiedRimeOrigin) "base_rime_rank:" + base.index else "base_unverified_source",
                    baseRank = base.index.takeIf { base.hasVerifiedRimeOrigin },
                    rawLexiconLogProb = if (base.index == 0 && request.baseTop1SingleDictEntry && request.baseTop1LexiconLp > -30.0) {
                        request.baseTop1LexiconLp
                    } else {
                        lexiconProvider?.frequencyScore(base.text)
                    },
                    userDbCommits = if (base.isLearnedOrUser) 1 else 0,
                    sourceTag = when {
                        base.isLearnedOrUser -> "RIME_USER_DB"
                        base.hasVerifiedRimeOrigin -> "BASE_RIME"
                        else -> "BASE_UNVERIFIED_SOURCE"
                    },
                    primaryEditTypeRaw = if (dist == 0) "EXACT_MATCH" else "BASE_HINT",
                )
            )
        }

        // 2. Ingest Shadow candidates with strict Xiaohe spelling validation & traceable ops.
        for ((idx, sc) in request.shadowCandidates.withIndex()) {
            if (sc.text.isBlank() || !XiaoheSyllableCodec.isPureHanziText(sc.text)) continue
            val normPy = XiaoheU5HomophoneIndex.normalizePinyinPhrase(sc.pinyin)
            val derivedCodes = sc.xiaoheCodes.trim().lowercase().ifBlank {
                XiaoheSyllableCodec.encodePinyinPhrase(normPy).orEmpty()
            }
            if (derivedCodes.isNotBlank() && !XiaoheSyllableCodec.validateSpaceSeparatedSpelling(derivedCodes)) {
                rejectedMalformed++
                continue
            }
            val ops = parseShadowEditOperations(sc, norm, touchSignals)
            val editDist = sc.editCount.coerceAtLeast(if (sc.isCorrected) 1 else 0)
            val primaryOp = ops.firstOrNull()?.type ?: if (sc.isCorrected) U5EditOpType.SUBSTITUTION else U5EditOpType.NONE
            val rel = classifyRelation(editDist, primaryOp)
            val candSource = when {
                sc.source == "RIME_USER_DB" || sc.userDbCommitCount > 0 -> U5CandidateSource.U5_USER_LEXICON
                !sc.isCorrected || editDist == 0 -> U5CandidateSource.SHADOW_EXACT
                else -> U5CandidateSource.SHADOW_CORRECTION
            }
            pool.add(
                U5ExpandedCandidate(
                    originalInput = original,
                    normalizedInput = norm,
                    candidateSpelling = derivedCodes.ifBlank { norm },
                    pinyin = normPy,
                    candidateText = sc.text,
                    candidateSource = candSource,
                    editOperations = ops,
                    editDistance = editDist,
                    phoneticRelationship = rel,
                    generationReason = "shadow_v2_rank:$idx:${sc.primaryEditType}:${sc.editTrace}",
                    baseRank = baseRankByText[sc.text],
                    rawLexiconLogProb = sc.calibratedLexiconScore,
                    rawNgramBigram = sc.ngramBigramScore,
                    rawNgramTrigram = sc.ngramTrigramScore,
                    rawAcousticScore = sc.acousticTouchScore,
                    rawEditCost = sc.editCost,
                    rawWordCohesion = sc.wordCohesionBonus,
                    rawTotalShadowScore = sc.totalShadowScore,
                    userDbCommits = sc.userDbCommitCount,
                    sourceTag = sc.source,
                    isIncompleteTail = sc.isIncompleteTail,
                    primaryEditTypeRaw = sc.primaryEditType,
                )
            )
        }

        // 3. Pure-Kotlin Standalone Single-Edit Expansion when lexiconProvider is present.
        if (lexiconProvider != null && norm.length <= 24) {
            expandStandaloneSingleEdits(
                original = original,
                norm = norm,
                touchSignals = touchSignals,
                lexiconProvider = lexiconProvider,
                profile = profile,
                baseRankByText = baseRankByText,
                baseAlreadyCoversBareInitial = request.baseAlreadyCoversBareInitial,
                pool = pool,
            )
        }

        // 4. U5-A: Bounded Homophone-Aware Expansion around verified interpretations.
        var homophoneExpandedCount = 0
        if (lexiconProvider != null && norm.length <= 24 && profile.maxHomophoneExpansions > 0) {
            homophoneExpandedCount = expandBoundedHomophones(
                original = original,
                norm = norm,
                lexiconProvider = lexiconProvider,
                profile = profile,
                baseRankByText = baseRankByText,
                pool = pool,
            )
        }

        val rawCount = pool.size

        // 5. Deterministic Deduplication (preserve lowest editDistance, richest score, best Base rank).
        val dedupedMap = LinkedHashMap<String, U5ExpandedCandidate>(pool.size)
        for (cand in pool) {
            val prev = dedupedMap[cand.candidateText]
            if (prev == null) {
                dedupedMap[cand.candidateText] = cand
            } else {
                dedupedMap[cand.candidateText] = chooseBetterDuplicate(prev, cand)
            }
        }

        val dedupedList = dedupedMap.values.sortedWith(
            compareBy<U5ExpandedCandidate> { it.editDistance }
                .thenByDescending { it.rawTotalShadowScore ?: (it.rawLexiconLogProb ?: -99.0) }
                .thenBy { it.baseRank ?: Int.MAX_VALUE }
                .thenBy { it.candidateSpelling }
                .thenBy { it.candidateText }
        )

        return ExpansionOutput(
            candidates = dedupedList.take(profile.maxCandidatesReturned),
            rawExpandedCount = rawCount,
            deduplicatedCount = dedupedList.size,
            homophoneExpandedCount = homophoneExpandedCount,
            rejectedMalformedCount = rejectedMalformed,
        )
    }

    private fun expandStandaloneSingleEdits(
        original: String,
        norm: String,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
        lexiconProvider: U5LexiconProvider,
        profile: U5DecisionProfile,
        baseRankByText: Map<String, Int>,
        baseAlreadyCoversBareInitial: Boolean,
        pool: MutableList<U5ExpandedCandidate>,
    ) {
        val seenSpellings = HashSet<String>(profile.maxSingleEditSpellings + 4)

        // 3a. Exact Xiaohe syllable sequence
        val exactSegs = XiaoheSyllableCodec.segmentExactSyllables(norm)
        exactSegs?.let { segs ->
            val spaced = segs.joinToString(" ")
            seenSpellings.add(norm)
            for (entry in lexiconProvider.lookupByXiaoheSpelling(spaced, 4)) {
                pool.add(
                    U5ExpandedCandidate(
                        originalInput = original,
                        normalizedInput = norm,
                        candidateSpelling = entry.xiaoheCodes,
                        pinyin = entry.pinyin,
                        candidateText = entry.text,
                        candidateSource = if (entry.isUserWord) U5CandidateSource.U5_USER_LEXICON else U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
                        editOperations = emptyList(),
                        editDistance = 0,
                        phoneticRelationship = U5PhoneticRelation.EXACT,
                        generationReason = "u5_exact_xiaohe:$spaced",
                        baseRank = baseRankByText[entry.text],
                        rawLexiconLogProb = entry.estimatedLexiconLogProb,
                        sourceTag = if (entry.isUserWord) "RIME_USER_DB" else "U5_EXACT",
                        primaryEditTypeRaw = "EXACT_MATCH",
                    )
                )
            }
        }

        if (norm.length > 10) return

        // 3a-bis (3.2.0 A2/B2): 受控裸声母旁路（仅在精确解析失败、奇数长度且 P2 未覆盖时启用；若存在尾裸声母切分则优先只展开该切分以减少噪音）
        var bareCompletionAdded = false
        if (exactSegs == null && !baseAlreadyCoversBareInitial) {
            val allBareSplits = XiaoheSyllableCodec.segmentSingleBareInitialCandidates(norm, maxSolutions = 3)
            val trailingBareSplit = allBareSplits.firstOrNull { segs -> segs.lastOrNull()?.isBareInitial == true }
            val bareSplits = if (trailingBareSplit != null) listOf(trailingBareSplit) else allBareSplits
            var addedSpellings = 0
            for (bareSegs in bareSplits) {
                if (addedSpellings >= profile.maxSingleEditSpellings) break
                val bareIdx = bareSegs.indexOfFirst { it.isBareInitial }
                if (bareIdx < 0) continue
                val bareKey = bareSegs[bareIdx].token[0]
                val candidateCodes = XiaoheSyllableCodec.codesForBareInitial(bareKey)
                val prefix = bareSegs.subList(0, bareIdx).map { it.token }
                val suffix = bareSegs.subList(bareIdx + 1, bareSegs.size).map { it.token }
                for (code in candidateCodes) {
                    if (addedSpellings >= profile.maxSingleEditSpellings) break
                    val fullTokens = ArrayList<String>(bareSegs.size).apply {
                        addAll(prefix)
                        add(code)
                        addAll(suffix)
                    }
                    val compact = fullTokens.joinToString("")
                    if (!seenSpellings.add(compact)) continue
                    val spaced = fullTokens.joinToString(" ")
                    val entries = lexiconProvider.lookupByXiaoheSpelling(spaced, 2)
                    if (entries.isEmpty()) continue
                    addedSpellings++
                    val op = U5EditOperation(
                        type = U5EditOpType.DELETION,
                        position = bareIdx * 2,
                        fromKeys = bareKey.toString(),
                        toKeys = code,
                        qwertyDistance = 0.0,
                        corroboratedByTouch = (bareIdx == bareSegs.lastIndex),
                    )
                    for (entry in entries) {
                        pool.add(
                            U5ExpandedCandidate(
                                originalInput = original,
                                normalizedInput = norm,
                                candidateSpelling = entry.xiaoheCodes,
                                pinyin = entry.pinyin,
                                candidateText = entry.text,
                                candidateSource = if (entry.isUserWord) U5CandidateSource.U5_USER_LEXICON else U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
                                editOperations = listOf(op),
                                editDistance = 1,
                                phoneticRelationship = U5PhoneticRelation.SINGLE_EDIT_STRUCTURAL,
                                generationReason = "u5_controlled_bare_initial:$spaced",
                                baseRank = baseRankByText[entry.text],
                                rawLexiconLogProb = entry.estimatedLexiconLogProb,
                                sourceTag = if (entry.isUserWord) "RIME_USER_DB" else "U5_BARE_INITIAL",
                                primaryEditTypeRaw = "OMIT_FINAL_KEY",
                            )
                        )
                    }
                }
            }
            bareCompletionAdded = addedSpellings > 0
        }

        val variants = ArrayList<Triple<String, U5EditOperation, Double>>(profile.maxSingleEditSpellings)

        // 3b. Single Substitution (touch-supported first, then nearest QWERTY neighbors)
        if (norm.length % 2 == 0) {
            for (pos in norm.indices) {
                val origCh = norm[pos]
                val touchAlts = touchSignals.perPositionAlts[pos].orEmpty()
                val neighborList = XiaoheSyllableCodec.qwertyNeighbors(origCh, maxDistance = 1.45, maxCount = 5)
                val candidatesAtPos = LinkedHashMap<Char, Pair<Double, Boolean>>()
                for ((ch, llr) in touchAlts) {
                    if (llr > -3.5) {
                        candidatesAtPos[ch] = XiaoheSyllableCodec.qwertyDistance(origCh, ch) to (llr >= -2.15)
                    }
                }
                for ((ch, dist) in neighborList) {
                    candidatesAtPos.putIfAbsent(ch, dist to false)
                }
                for ((altCh, meta) in candidatesAtPos) {
                    val mutated = norm.substring(0, pos) + altCh + norm.substring(pos + 1)
                    if (!seenSpellings.contains(mutated) && XiaoheSyllableCodec.segmentExactSyllables(mutated) != null) {
                        val (qDist, corroborated) = meta
                        variants.add(
                            Triple(
                                mutated,
                                U5EditOperation(
                                    type = U5EditOpType.SUBSTITUTION,
                                    position = pos,
                                    fromKeys = origCh.toString(),
                                    toKeys = altCh.toString(),
                                    qwertyDistance = qDist,
                                    corroboratedByTouch = corroborated,
                                ),
                                qDist + (if (corroborated) -1.0 else 0.0),
                            )
                        )
                    }
                }
            }
        }

        // 3c. Single Insertion (extra duplicate or stray key removal)
        if (norm.length >= 3 && norm.length % 2 == 1) {
            for (pos in norm.indices) {
                val removed = norm.removeRange(pos, pos + 1)
                if (seenSpellings.contains(removed) || XiaoheSyllableCodec.segmentExactSyllables(removed) == null) continue
                val isRepeat = (pos > 0 && norm[pos] == norm[pos - 1]) || (pos + 1 < norm.length && norm[pos] == norm[pos + 1])
                // 尾键已被解释为裸声母补全（Gboard 式）时，不再把它当作多余键删除，否则 1 字候选会压过补全候选；重复键删除保留。
                if (pos == norm.length - 1 && !isRepeat && bareCompletionAdded) continue
                val isNeighborOfAdj = (pos > 0 && XiaoheSyllableCodec.qwertyDistance(norm[pos], norm[pos - 1]) <= 1.45) ||
                    (pos + 1 < norm.length && XiaoheSyllableCodec.qwertyDistance(norm[pos], norm[pos + 1]) <= 1.45)
                if (isRepeat || isNeighborOfAdj) {
                    val corroborated = (isRepeat && touchSignals.hasRapidBounce) || touchSignals.hasOverlapOrFastSwap
                    variants.add(
                        Triple(
                            removed,
                            U5EditOperation(
                                type = U5EditOpType.INSERTION,
                                position = pos,
                                fromKeys = norm[pos].toString(),
                                toKeys = "",
                                qwertyDistance = if (isRepeat) 0.0 else 1.0,
                                corroboratedByTouch = corroborated,
                            ),
                            if (isRepeat) 0.1 else 0.9,
                        )
                    )
                }
            }
        }

        // 3d. Single Deletion (omitted initial or final completion)
        if (norm.length >= 1 && norm.length % 2 == 1) {
            val targetLen = norm.length + 1
            for (pos in 0..norm.length) {
                val allowedKeys = XiaoheSyllableCodec.validInsertionKeysAt(pos, targetLen)
                for (insCh in allowedKeys) {
                    val inserted = norm.substring(0, pos) + insCh + norm.substring(pos)
                    if (seenSpellings.contains(inserted)) continue
                    if (XiaoheSyllableCodec.segmentExactSyllables(inserted) != null) {
                        val isEnd = pos == norm.length
                        variants.add(
                            Triple(
                                inserted,
                                U5EditOperation(
                                    type = U5EditOpType.DELETION,
                                    position = pos,
                                    fromKeys = "",
                                    toKeys = insCh.toString(),
                                    qwertyDistance = 0.0,
                                    corroboratedByTouch = isEnd,
                                ),
                                if (isEnd) 0.3 else 0.7,
                            )
                        )
                    }
                }
            }
        }

        // 3e. Adjacent Transposition
        if (norm.length >= 2 && norm.length % 2 == 0) {
            for (pos in 0 until norm.length - 1) {
                if (norm[pos] == norm[pos + 1]) continue
                val chars = norm.toCharArray()
                val tmp = chars[pos]
                chars[pos] = chars[pos + 1]
                chars[pos + 1] = tmp
                val swapped = String(chars)
                if (!seenSpellings.contains(swapped) && XiaoheSyllableCodec.segmentExactSyllables(swapped) != null) {
                    variants.add(
                        Triple(
                            swapped,
                            U5EditOperation(
                                type = U5EditOpType.TRANSPOSITION,
                                position = pos,
                                fromKeys = "${norm[pos]}${norm[pos + 1]}",
                                toKeys = "${norm[pos + 1]}${norm[pos]}",
                                qwertyDistance = XiaoheSyllableCodec.qwertyDistance(norm[pos], norm[pos + 1]),
                                corroboratedByTouch = touchSignals.hasOverlapOrFastSwap,
                            ),
                            if (touchSignals.hasOverlapOrFastSwap) 0.2 else 1.2,
                        )
                    )
                }
            }
        }

        val sortedVariants = variants.sortedWith(
            compareBy<Triple<String, U5EditOperation, Double>> { it.third }
                .thenBy { it.first }
        ).distinctBy { it.first }.take(profile.maxSingleEditSpellings)

        for ((compactSpelling, op, _) in sortedVariants) {
            val segs = XiaoheSyllableCodec.segmentExactSyllables(compactSpelling) ?: continue
            val spaced = segs.joinToString(" ")
            for (entry in lexiconProvider.lookupByXiaoheSpelling(spaced, 3)) {
                val rel = if (op.type == U5EditOpType.SUBSTITUTION) {
                    U5PhoneticRelation.SINGLE_EDIT_NEIGHBOR
                } else {
                    U5PhoneticRelation.SINGLE_EDIT_STRUCTURAL
                }
                pool.add(
                    U5ExpandedCandidate(
                        originalInput = original,
                        normalizedInput = norm,
                        candidateSpelling = entry.xiaoheCodes,
                        pinyin = entry.pinyin,
                        candidateText = entry.text,
                        candidateSource = if (entry.isUserWord) U5CandidateSource.U5_USER_LEXICON else U5CandidateSource.U5_SINGLE_EDIT_EXPANSION,
                        editOperations = listOf(op),
                        editDistance = 1,
                        phoneticRelationship = rel,
                        generationReason = "u5_single_edit:${op.type.name.lowercase()}:$spaced",
                        baseRank = baseRankByText[entry.text],
                        rawLexiconLogProb = entry.estimatedLexiconLogProb,
                        sourceTag = if (entry.isUserWord) "RIME_USER_DB" else "U5_SINGLE_EDIT",
                        primaryEditTypeRaw = when (op.type) {
                            U5EditOpType.SUBSTITUTION -> "NEIGHBOR_SUBSTITUTION"
                            U5EditOpType.INSERTION -> "DUPLICATE_KEY"
                            U5EditOpType.DELETION -> "OMIT_FINAL_KEY"
                            U5EditOpType.TRANSPOSITION -> "INTRA_SYLLABLE_SWAP"
                            else -> "EXACT_MATCH"
                        },
                    )
                )
            }
        }
    }

    private fun expandBoundedHomophones(
        original: String,
        norm: String,
        lexiconProvider: U5LexiconProvider,
        profile: U5DecisionProfile,
        baseRankByText: Map<String, Int>,
        pool: MutableList<U5ExpandedCandidate>,
    ): Int {
        val existingTexts = HashSet<String>(pool.size + 8)
        pool.forEach { existingTexts.add(it.candidateText) }

        val seedAnchors = pool
            .filter { it.editDistance <= 1 && it.pinyin.isNotBlank() && !it.isIncompleteTail }
            .sortedWith(
                compareBy<U5ExpandedCandidate> { it.editDistance }
                    .thenByDescending { it.rawTotalShadowScore ?: (it.rawLexiconLogProb ?: -99.0) }
            )
            .distinctBy { it.pinyin }
            .take(4)

        var added = 0
        for (anchor in seedAnchors) {
            if (added >= profile.maxHomophoneExpansions) break
            val homophones = lexiconProvider.lookupHomophones(
                pinyin = anchor.pinyin,
                excludeText = anchor.candidateText,
                limit = (profile.maxHomophoneExpansions - added).coerceAtMost(4),
            )
            for (h in homophones) {
                if (added >= profile.maxHomophoneExpansions) break
                if (!existingTexts.add(h.text)) continue
                val anchorLp = anchor.rawLexiconLogProb
                val scaledLp = if (anchorLp != null && anchor.rawTotalShadowScore != null) {
                    maxOf(h.estimatedLexiconLogProb, anchorLp - 3.5)
                } else {
                    h.estimatedLexiconLogProb
                }
                pool.add(
                    U5ExpandedCandidate(
                        originalInput = original,
                        normalizedInput = norm,
                        candidateSpelling = h.xiaoheCodes.ifBlank { anchor.candidateSpelling },
                        pinyin = h.pinyin,
                        candidateText = h.text,
                        candidateSource = U5CandidateSource.U5_HOMOPHONE_EXPANSION,
                        editOperations = anchor.editOperations,
                        editDistance = anchor.editDistance,
                        phoneticRelationship = U5PhoneticRelation.HOMOPHONE,
                        generationReason = "u5_homophone:${anchor.pinyin}:${anchor.candidateText}->${h.text}",
                        baseRank = baseRankByText[h.text],
                        rawLexiconLogProb = scaledLp,
                        rawWordCohesion = anchor.rawWordCohesion,
                        rawEditCost = anchor.rawEditCost,
                        sourceTag = if (h.isUserWord) "RIME_USER_DB" else "U5_HOMOPHONE",
                        primaryEditTypeRaw = anchor.primaryEditTypeRaw,
                    )
                )
                added++
            }
        }
        return added
    }

    private fun chooseBetterDuplicate(a: U5ExpandedCandidate, b: U5ExpandedCandidate): U5ExpandedCandidate {
        val mergedRank = minNullable(a.baseRank, b.baseRank)
        val mergedUser = maxOf(a.userDbCommits, b.userDbCommits)
        val primary = when {
            (a.rawTotalShadowScore != null) != (b.rawTotalShadowScore != null) ->
                if (a.rawTotalShadowScore != null) a else b
            a.editDistance != b.editDistance ->
                if (a.editDistance < b.editDistance) a else b
            (a.rawTotalShadowScore ?: -999.0) != (b.rawTotalShadowScore ?: -999.0) ->
                if ((a.rawTotalShadowScore ?: -999.0) >= (b.rawTotalShadowScore ?: -999.0)) a else b
            a.candidateSource.ordinal != b.candidateSource.ordinal ->
                if (a.candidateSource.ordinal <= b.candidateSource.ordinal) a else b
            else -> a
        }
        return primary.copy(baseRank = mergedRank, userDbCommits = mergedUser)
    }

    private fun minNullable(x: Int?, y: Int?): Int? = when {
        x == null -> y
        y == null -> x
        else -> minOf(x, y)
    }

    private fun classifyRelation(dist: Int, op: U5EditOpType): U5PhoneticRelation = when {
        dist == 0 || op == U5EditOpType.NONE -> U5PhoneticRelation.EXACT
        dist >= 2 || op == U5EditOpType.MULTI_EDIT -> U5PhoneticRelation.MULTI_EDIT_VARIANT
        op == U5EditOpType.SUBSTITUTION -> U5PhoneticRelation.SINGLE_EDIT_NEIGHBOR
        else -> U5PhoneticRelation.SINGLE_EDIT_STRUCTURAL
    }

    private fun computeMinimalOps(
        input: String,
        target: String,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
    ): Pair<Int, List<U5EditOperation>> {
        if (input == target) return 0 to emptyList()
        if (input.length == target.length) {
            val diffs = ArrayList<Int>(4)
            for (i in input.indices) {
                if (input[i] != target[i]) diffs.add(i)
            }
            if (diffs.size == 1) {
                val p = diffs[0]
                val dist = XiaoheSyllableCodec.qwertyDistance(input[p], target[p])
                val corroborated = touchSignals.perPositionAlts[p]?.any { it.first == target[p] && it.second >= -2.15 } == true
                return 1 to listOf(
                    U5EditOperation(
                        type = U5EditOpType.SUBSTITUTION,
                        position = p,
                        fromKeys = input[p].toString(),
                        toKeys = target[p].toString(),
                        qwertyDistance = dist,
                        corroboratedByTouch = corroborated,
                    )
                )
            }
            if (diffs.size == 2 && diffs[1] == diffs[0] + 1 &&
                input[diffs[0]] == target[diffs[1]] && input[diffs[1]] == target[diffs[0]]
            ) {
                val p = diffs[0]
                return 1 to listOf(
                    U5EditOperation(
                        type = U5EditOpType.TRANSPOSITION,
                        position = p,
                        fromKeys = "${input[p]}${input[p + 1]}",
                        toKeys = "${target[p]}${target[p + 1]}",
                        qwertyDistance = XiaoheSyllableCodec.qwertyDistance(input[p], input[p + 1]),
                        corroboratedByTouch = touchSignals.hasOverlapOrFastSwap,
                    )
                )
            }
            return diffs.size to listOf(
                U5EditOperation(U5EditOpType.MULTI_EDIT, diffs.firstOrNull() ?: 0, input, target, 0.0, false)
            )
        }
        if (abs(input.length - target.length) == 1) {
            val longer = if (input.length > target.length) input else target
            val shorter = if (input.length > target.length) target else input
            for (i in longer.indices) {
                if (longer.removeRange(i, i + 1) == shorter) {
                    val isInsertion = input.length > target.length
                    return 1 to listOf(
                        U5EditOperation(
                            type = if (isInsertion) U5EditOpType.INSERTION else U5EditOpType.DELETION,
                            position = i,
                            fromKeys = if (isInsertion) longer[i].toString() else "",
                            toKeys = if (isInsertion) "" else longer[i].toString(),
                            qwertyDistance = 0.0,
                            corroboratedByTouch = isInsertion && touchSignals.hasRapidBounce,
                        )
                    )
                }
            }
        }
        val approxDist = abs(input.length - target.length).coerceAtLeast(2)
        return approxDist to listOf(
            U5EditOperation(U5EditOpType.MULTI_EDIT, 0, input, target, 0.0, false)
        )
    }

    private fun parseShadowEditOperations(
        sc: U5ShadowCandidateInput,
        inputKeys: String,
        touchSignals: XiaoheSyllableCodec.TouchSignals,
    ): List<U5EditOperation> {
        if (!sc.isCorrected || sc.editCount == 0 || sc.primaryEditType == "EXACT_MATCH") {
            return emptyList()
        }
        val parts = sc.editTrace.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) {
            val opType = mapPrimaryEditType(sc.primaryEditType)
            return listOf(U5EditOperation(opType, 0, inputKeys, sc.xiaoheCodes, 0.0, false))
        }
        val ops = ArrayList<U5EditOperation>(parts.size)
        for ((idx, part) in parts.withIndex()) {
            val colon = part.indexOf(':')
            val rawName = if (colon > 0) part.substring(0, colon) else sc.primaryEditType
            val detail = if (colon > 0 && colon + 1 < part.length) part.substring(colon + 1) else ""
            val arrow = detail.indexOf("->")
            val fromKeys = if (arrow >= 0) detail.substring(0, arrow) else detail
            val toKeys = if (arrow >= 0) detail.substring(arrow + 2) else ""
            val opType = mapPrimaryEditType(rawName)
            var qDist = 0.0
            var corroborated = false
            if (opType == U5EditOpType.SUBSTITUTION) {
                for (i in 0 until minOf(fromKeys.length, toKeys.length)) {
                    if (fromKeys[i] != toKeys[i]) {
                        qDist = XiaoheSyllableCodec.qwertyDistance(fromKeys[i], toKeys[i])
                        corroborated = touchSignals.maxAltLlr?.let { it >= -2.15 } == true
                        break
                    }
                }
            } else if (opType == U5EditOpType.TRANSPOSITION) {
                corroborated = touchSignals.hasOverlapOrFastSwap
            } else if (opType == U5EditOpType.INSERTION) {
                corroborated = touchSignals.hasRapidBounce || touchSignals.hasOverlapOrFastSwap
            }
            ops.add(
                U5EditOperation(
                    type = opType,
                    position = idx,
                    fromKeys = fromKeys,
                    toKeys = toKeys,
                    qwertyDistance = qDist,
                    corroboratedByTouch = corroborated,
                )
            )
        }
        return ops
    }

    private fun mapPrimaryEditType(raw: String): U5EditOpType = when (raw) {
        "EXACT_MATCH" -> U5EditOpType.NONE
        "NEIGHBOR_SUBSTITUTION" -> U5EditOpType.SUBSTITUTION
        "DUPLICATE_KEY", "STRAY_KEY" -> U5EditOpType.INSERTION
        "OMIT_INITIAL_KEY", "OMIT_FINAL_KEY" -> U5EditOpType.DELETION
        "INTRA_SYLLABLE_SWAP", "CROSS_SYLLABLE_SWAP" -> U5EditOpType.TRANSPOSITION
        else -> U5EditOpType.MULTI_EDIT
    }
}
