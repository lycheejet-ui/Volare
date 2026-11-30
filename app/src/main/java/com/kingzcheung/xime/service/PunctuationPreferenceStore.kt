package com.kingzcheung.xime.service

import android.content.Context
import com.kingzcheung.xime.settings.IncognitoState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

enum class ClauseMood {
    INTERROGATIVE,
    EXCLAMATORY,
    PAUSE,
    DECLARATIVE,
    SOFT_WAVE,
}

/**
 * 轻量本地标点偏好统计：仅记录 `(句型语气 -> 标点符号 -> 计数)`，绝不保存原始文本，
 * 且仅在接近平局时做微弱加权（<= [MAX_TIE_BREAK_BONUS]），不会推翻强语法规则。
 */
object PunctuationPreferenceStore {
    private const val PREF_NAME = "volare_punctuation_prefs"
    private const val MAX_TIE_BREAK_BONUS = 0.12f

    private val counts = ConcurrentHashMap<String, Int>()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var loaded = false

    fun warm(context: Context) {
        if (loaded) return
        loaded = true
        ioExecutor.execute {
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                prefs.all.forEach { (k, v) ->
                    val n = (v as? Int) ?: return@forEach
                    if (n > 0) counts[k] = n
                }
            }
        }
    }

    fun recordUsed(context: Context?, mood: ClauseMood, punct: String) {
        if (punct.isEmpty() || IncognitoState.active) return
        val key = "${mood.name}:$punct"
        val next = (counts[key] ?: 0) + 1
        counts[key] = next
        if (context != null) {
            val appCtx = context.applicationContext
            ioExecutor.execute {
                runCatching {
                    appCtx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putInt(key, next)
                        .apply()
                }
            }
        }
    }

    fun tieBreakBonus(mood: ClauseMood, punct: String): Float {
        val c = counts["${mood.name}:$punct"] ?: 0
        if (c <= 0) return 0f
        return (c * 0.02f).coerceAtMost(MAX_TIE_BREAK_BONUS)
    }

    internal fun resetForTests() {
        counts.clear()
        loaded = true
    }
}
