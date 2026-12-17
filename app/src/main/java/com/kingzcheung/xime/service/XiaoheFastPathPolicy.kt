package com.kingzcheung.xime.service

import com.kingzcheung.xime.keyboard.VolareTouchSession
import kotlin.math.abs

/**
 * 3.1.0 小鹤 U4 快速通道判定：
 * - 模糊音开启时永不跳过；
 * - 全音节匹配（preedit 字母数 >= input 字母数）且无明显触点偏移（|relDx| < 0.22 && |relDy| < 0.25）时跳过同步二次解码；
 * - 无触点样本（外接键盘/脚本/无障碍）时，仅在全音节匹配时跳过，若 Rime 未能完整解析音节仍进入 U4 纠错。
 */
internal fun shouldSkipXiaoheFastPath(
    fuzzyOff: Boolean,
    rawSamples: List<VolareTouchSession.RawTouchSample>,
    preeditText: String,
    inputText: String,
): Boolean {
    if (!fuzzyOff) return false
    val fullSyllableMatched = preeditText.count { it.isLetter() } >= inputText.count { it.isLetter() }
    if (!fullSyllableMatched) return false
    return rawSamples.isEmpty() ||
        rawSamples.all { abs(it.relDx) < 0.22 && abs(it.relDy) < 0.25 }
}
