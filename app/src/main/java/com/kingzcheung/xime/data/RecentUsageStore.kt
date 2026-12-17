package com.kingzcheung.xime.data

import android.content.Context
import com.kingzcheung.xime.settings.IncognitoState
import org.json.JSONArray

/**
 * 最近使用记录（LRU）：点击即置顶去重，最久未用的排末尾，超出上限截断。
 * emoji 与符号面板各自独立记录（key 区分），持久化到 SharedPreferences（JSON 数组，
 * 兼容 emoji ZWJ 组合序列与任意符号字符）。
 */
object RecentUsageStore {
    const val MAX_COUNT = 32
    const val MAX_FAVORITES = 48
    private const val PREFS_NAME = "recent_usage"
    const val KEY_RECENT_EMOJIS = "recent_emojis"
    const val KEY_FAVORITE_EMOJIS = "favorite_emojis"
    const val KEY_RECENT_KAOMOJI = "recent_kaomoji"
    const val KEY_RECENT_SYMBOLS = "recent_symbols"

    /**
     * LRU 核心逻辑（纯函数，便于单测）：置顶去重 + 上限截断。
     * 不按点击次数排序——"最近使用"语义是时间序，早期高频项按次数排序会固化霸榜。
     */
    fun record(list: List<String>, value: String, maxCount: Int = MAX_COUNT): List<String> =
        (listOf(value) + list.filter { it != value }).take(maxCount)

    fun get(context: Context, key: String): List<String> {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            List(arr.length()) { arr.getString(it) }
        }.getOrDefault(emptyList())
    }

    /** 记录一次使用并持久化，返回更新后的列表（供 UI 状态直接刷新）；隐私保护生效时（含密码框）不记，原样返回。 */
    fun record(context: Context, key: String, value: String): List<String> {
        if (IncognitoState.active) return get(context, key)
        val updated = record(get(context, key), value)
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(key, arr.toString()).apply()
        return updated
    }

    /** 获取已收藏的 Emoji 列表。 */
    fun getFavorites(context: Context): List<String> = get(context, KEY_FAVORITE_EMOJIS)

    /** 切换 Emoji 收藏状态；隐私保护生效时严禁写入，原样返回当前列表。 */
    fun toggleFavorite(context: Context, emoji: String): List<String> {
        val existing = get(context, KEY_FAVORITE_EMOJIS)
        if (IncognitoState.active || emoji.isBlank()) return existing
        val updated = if (emoji in existing) {
            existing.filterNot { it == emoji }
        } else {
            (listOf(emoji) + existing).take(MAX_FAVORITES)
        }
        val arr = JSONArray()
        updated.forEach { arr.put(it) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_FAVORITE_EMOJIS, arr.toString()).apply()
        return updated
    }

    /** 清空全部最近使用记录（Emoji / 收藏 / 颜文字 / 符号）。 */
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().apply()
    }
}
