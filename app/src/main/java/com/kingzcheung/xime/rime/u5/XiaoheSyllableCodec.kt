package com.kingzcheung.xime.rime.u5

import com.kingzcheung.xime.keyboard.TouchProbabilityModel
import com.kingzcheung.xime.settings.DoublePinyinScheme
import kotlin.math.hypot

/**
 * Pure-Kotlin Xiaohe (FLYPY) syllable validator, encoder/decoder, QWERTY geometry helper,
 * and touch observation analyzer backed strictly by [DoublePinyinScheme.FLYPY] and
 * [DoublePinyinScheme.SYLLABLES].
 */
object XiaoheSyllableCodec {

    private data class KeyCoord(val row: Int, val x: Double, val y: Double)

    private val qwertyCoords: Map<Char, KeyCoord> = buildMap {
        val rows = listOf(
            "qwertyuiop" to 0.0,
            "asdfghjkl" to 0.25,
            "zxcvbnm" to 0.75,
        )
        rows.forEachIndexed { rowIdx, (chars, xOffset) ->
            chars.forEachIndexed { colIdx, ch ->
                put(ch, KeyCoord(row = rowIdx, x = colIdx + xOffset, y = rowIdx.toDouble()))
            }
        }
    }

    private val pinyinToCodeMap: Map<String, String>
    private val codeToPinyinsMap: Map<String, List<String>>
    private val validInitialKeys: Set<Char>
    private val validFinalKeys: Set<Char>
    private val bareInitialKeys: Set<Char>
    private val bareInitialToCodesMap: Map<Char, List<String>>
    private val neighborCache: Map<Char, List<Pair<Char, Double>>>

    /** 3.2.0 受控裸声母切分单元：2 键完整小鹤码或 1 键裸声母（23 键，不含 a/e/o）。 */
    data class BareInitialSegment(
        val token: String,
        val isBareInitial: Boolean,
    )

    init {
        val p2c = LinkedHashMap<String, String>(512)
        val c2p = LinkedHashMap<String, MutableList<String>>(512)
        val initials = LinkedHashSet<Char>(32)
        val finals = LinkedHashSet<Char>(32)
        val scheme = DoublePinyinScheme.FLYPY
        for (syllable in DoublePinyinScheme.SYLLABLES) {
            val code = scheme.code(syllable) ?: continue
            if (code.length != 2) continue
            p2c[syllable] = code
            c2p.getOrPut(code) { ArrayList(3) }.add(syllable)
            initials.add(code[0])
            finals.add(code[1])
        }
        pinyinToCodeMap = p2c
        codeToPinyinsMap = c2p.mapValues { (_, list) -> list.toList() }
        validInitialKeys = initials
        validFinalKeys = finals
        // Gboard 实测 23 个裸声母键（b..z 排除零声母 a/e/o），直接从 FLYPY 映射推导 BY_KEY 规则
        val bareKeys = initials.filterTo(LinkedHashSet(24)) { it != 'a' && it != 'e' && it != 'o' }
        bareInitialKeys = bareKeys
        val bareMap = LinkedHashMap<Char, LinkedHashSet<String>>(24)
        for (k in bareKeys) bareMap[k] = LinkedHashSet()
        for ((syllable, code) in p2c) {
            if (code.length != 2) continue
            val firstCodeKey = code[0]
            val firstPinyinChar = syllable[0]
            if (firstCodeKey in bareKeys) bareMap.getValue(firstCodeKey).add(code)
            if (firstPinyinChar in bareKeys) bareMap.getValue(firstPinyinChar).add(code)
        }
        bareInitialToCodesMap = bareMap.mapValues { (_, set) -> set.toList() }

        neighborCache = ('a'..'z').associateWith { src ->
            ('a'..'z')
                .filter { it != src }
                .map { dst -> dst to qwertyDistance(src, dst) }
                .filter { it.second <= 1.55 }
                .sortedWith(compareBy<Pair<Char, Double>> { it.second }.thenBy { it.first })
        }
    }

    val allValidCodes: Set<String> get() = codeToPinyinsMap.keys

    fun normalizeInput(raw: String): String = raw.trim().lowercase()

    fun isAsciiLettersOnly(s: String): Boolean = s.isNotEmpty() && s.all { it in 'a'..'z' }

    fun isValidSyllableCode(code: String): Boolean =
        code.length == 2 && codeToPinyinsMap.containsKey(code.lowercase())

    fun decodeSyllableCode(code: String): List<String> =
        codeToPinyinsMap[code.lowercase()].orEmpty()

    fun encodePinyinSyllable(pinyin: String): String? {
        val norm = pinyin.trim().lowercase().replace('ü', 'v')
        return pinyinToCodeMap[norm]
    }

    fun encodePinyinPhrase(pinyinPhrase: String): String? {
        val tokens = pinyinPhrase.trim().split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val encoded = ArrayList<String>(tokens.size)
        for (tok in tokens) {
            encoded.add(encodePinyinSyllable(tok) ?: return null)
        }
        return encoded.joinToString(" ")
    }

    fun segmentExactSyllables(keys: String): List<String>? {
        val norm = normalizeInput(keys)
        if (norm.length < 2 || norm.length > 24 || norm.length % 2 != 0 || !isAsciiLettersOnly(norm)) {
            return null
        }
        val out = ArrayList<String>(norm.length / 2)
        var i = 0
        while (i < norm.length) {
            val pair = norm.substring(i, i + 2)
            if (!isValidSyllableCode(pair)) return null
            out.add(pair)
            i += 2
        }
        return out
    }

    /** 23 个合法裸声母键（不含零声母 a/e/o）。 */
    val supportedBareInitialKeys: Set<Char> get() = bareInitialKeys

    /** 按 BY_KEY 规则返回裸声母键对应的全部合法 2 键小鹤码（由 FLYPY 与 SYLLABLES 推导）。 */
    fun codesForBareInitial(key: Char): List<String> =
        bareInitialToCodesMap[key.lowercaseChar()].orEmpty()

    /**
     * 3.2.0 受控裸声母旁路（A2）：
     * 仅在以下条件全部满足时返回唯一单裸声母切分（最大完整双拼音节优先），否则立即返回 null：
     * 1. `segmentExactSyllables(keys)` 为 null；
     * 2. 输入长度为奇数且 <= 10 个 ASCII 小写字母；
     * 3. 恰好包含 1 个裸声母键（23 键，不含 a/e/o），其余全为合法 2 键小鹤码；
     * 4. 在单裸声母层级内切分边界唯一（存在 ≥2 种单裸声母切分立即返回 null）。
     */
    fun segmentWithOptionalBareInitials(keys: String): List<BareInitialSegment>? =
        segmentSingleBareInitialCandidates(keys, maxSolutions = 2).singleOrNull()

    /**
     * 返回最多 [maxSolutions] 种恰好包含 1 个裸声母的合法切分（优先完整 2 键前缀 + 尾裸声母）。
     * 正常偶数合法输入与超长输入始终返回空列表，确保 0 误伤。
     */
    fun segmentSingleBareInitialCandidates(
        keys: String,
        maxSolutions: Int = 3,
    ): List<List<BareInitialSegment>> {
        val norm = normalizeInput(keys)
        if (maxSolutions <= 0 || norm.isEmpty() || norm.length > 10 || norm.length % 2 == 0 || !isAsciiLettersOnly(norm)) {
            return emptyList()
        }
        if (segmentExactSyllables(norm) != null) return emptyList()

        val solutions = ArrayList<List<BareInitialSegment>>(maxSolutions)
        val current = ArrayList<BareInitialSegment>(norm.length)

        fun dfs(pos: Int, bareUsed: Int) {
            if (solutions.size >= maxSolutions) return
            if (pos == norm.length) {
                solutions.add(current.toList())
                return
            }
            // 优先尝试 2 键完整码，使尾部裸声母切分（如 [vs]+(g)）排在最前
            if (pos + 2 <= norm.length) {
                val pair = norm.substring(pos, pos + 2)
                if (isValidSyllableCode(pair)) {
                    current.add(BareInitialSegment(pair, isBareInitial = false))
                    dfs(pos + 2, bareUsed)
                    current.removeAt(current.lastIndex)
                }
            }
            if (solutions.size >= maxSolutions || bareUsed >= 1) return
            val ch = norm[pos]
            if (ch in bareInitialKeys) {
                current.add(BareInitialSegment(ch.toString(), isBareInitial = true))
                dfs(pos + 1, bareUsed + 1)
                current.removeAt(current.lastIndex)
            }
        }

        dfs(0, 0)
        return solutions
    }

    fun validateSpellingSequence(codes: List<String>): Boolean =
        codes.isNotEmpty() && codes.all { isValidSyllableCode(it) }

    fun validateSpaceSeparatedSpelling(spelling: String): Boolean {
        val tokens = spelling.trim().split(' ').filter { it.isNotEmpty() }
        return validateSpellingSequence(tokens)
    }

    fun hasImpossibleEvenZeroInitialPair(keys: String): Boolean {
        val norm = normalizeInput(keys)
        var i = 0
        while (i + 1 < norm.length) {
            val c0 = norm[i]
            val c1 = norm[i + 1]
            if ((c0 == 'a' && c1 !in "aionh") ||
                (c0 == 'e' && c1 !in "einrg") ||
                (c0 == 'o' && c1 !in "ou")
            ) {
                return true
            }
            i += 2
        }
        return false
    }

    fun maxConsecutiveSameChar(keys: String): Int {
        if (keys.isEmpty()) return 0
        var best = 1
        var cur = 1
        for (i in 1 until keys.length) {
            if (keys[i].lowercaseChar() == keys[i - 1].lowercaseChar()) {
                cur++
                if (cur > best) best = cur
            } else {
                cur = 1
            }
        }
        return best
    }

    fun hasCoreZeroOrOpenVowel(keys: String): Boolean =
        keys.any { c -> val lc = c.lowercaseChar(); lc == 'a' || lc == 'e' || lc == 'o' }

    fun qwertyDistance(a: Char, b: Char): Double {
        val ca = qwertyCoords[a.lowercaseChar()] ?: return 9.0
        val cb = qwertyCoords[b.lowercaseChar()] ?: return 9.0
        return hypot(ca.x - cb.x, ca.y - cb.y)
    }

    fun qwertyNeighbors(ch: Char, maxDistance: Double = 1.45, maxCount: Int = 6): List<Pair<Char, Double>> =
        neighborCache[ch.lowercaseChar()].orEmpty()
            .filter { it.second <= maxDistance }
            .take(maxCount)

    fun validInsertionKeysAt(index: Int, evenTargetLength: Int): Set<Char> =
        if (index % 2 == 0) validInitialKeys else validFinalKeys

    data class TouchSignals(
        val maxAltLlr: Double?,
        val perPositionAlts: Map<Int, List<Pair<Char, Double>>>,
        val hasOverlapOrFastSwap: Boolean,
        val hasRapidBounce: Boolean,
    )

    fun extractTouchSignals(
        inputKeys: String,
        observations: List<TouchProbabilityModel.TouchObservation>,
    ): TouchSignals {
        if (observations.isEmpty()) {
            return TouchSignals(
                maxAltLlr = null,
                perPositionAlts = emptyMap(),
                hasOverlapOrFastSwap = false,
                hasRapidBounce = false,
            )
        }
        val perPos = LinkedHashMap<Int, List<Pair<Char, Double>>>(observations.size)
        var maxAlt = Double.NEGATIVE_INFINITY
        var anyAlt = false
        var overlapOrFast = false
        for (i in observations.indices) {
            val obs = observations[i]
            val alts = obs.candidates
                .filter { it.key != obs.typedKey }
                .sortedByDescending { it.logLikelihood }
                .map { it.key to it.logLikelihood }
            if (alts.isNotEmpty()) {
                perPos[i] = alts
                if (alts[0].second > maxAlt) {
                    maxAlt = alts[0].second
                }
                anyAlt = true
            }
            if (obs.overlapped || (obs.ikiMs in 0L..85L)) {
                overlapOrFast = true
            }
        }
        val hasAdjacentRepeat = (1 until inputKeys.length).any { idx ->
            inputKeys[idx].lowercaseChar() == inputKeys[idx - 1].lowercaseChar()
        }
        val rapidBounce = hasAdjacentRepeat && observations.any { it.ikiMs in 0L..65L }
        return TouchSignals(
            maxAltLlr = if (anyAlt) maxAlt else null,
            perPositionAlts = perPos,
            hasOverlapOrFastSwap = overlapOrFast,
            hasRapidBounce = rapidBounce,
        )
    }

    fun isPureHanziText(text: String): Boolean {
        if (text.isEmpty()) return false
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val isHan = (cp in 0x4E00..0x9FFF) ||
                (cp in 0x3400..0x4DBF) ||
                (cp in 0x20000..0x2A6DF)
            if (!isHan) return false
            i += Character.charCount(cp)
        }
        return true
    }

    fun codePointLength(text: String): Int =
        if (text.isEmpty()) 0 else text.codePointCount(0, text.length)
}
