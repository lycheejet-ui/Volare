package com.kingzcheung.xime.settings

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 3.1.0 离线动态日期与农历变量展开器（纯 Kotlin，零网络、零磁盘 I/O）。
 *
 * 支持占位符：
 * - `{date}`：当前本地日期 `yyyy-MM-dd`
 * - `{date:<pattern>}`：自定义安全日期格式（如 `{date:yyyy年M月d日}`、`{date:MM/dd}`）
 * - `{time}`：当前本地时间 `HH:mm`
 * - `{weekday}`：当前星期（如 `星期日`）
 * - `{lunar}`：当前离线农历日期（如 `丙午年冬月初四` / `乙巳年闰六月初一`，覆盖 1900–2100）
 *
 * 存储层保留原始模板字符串；仅在候选上屏或剪贴板粘贴时按当前本地时间与时区动态求值。
 * 不含 `{` 的普通短语直接原样返回，不改变任何原有匹配与上屏行为。
 */
object DynamicPhraseVariables {

    private val PLACEHOLDER_REGEX = Regex("""\{(date(?::[^{}]+)?|time|weekday|lunar)\}""")
    private val SAFE_DATE_PATTERN_REGEX = Regex("""^[yMdHhmsS\-/.,: 年月日时分秒E]+$""")

    fun containsVariable(text: String): Boolean =
        text.indexOf('{') >= 0 && PLACEHOLDER_REGEX.containsMatchIn(text)

    fun expand(
        text: String,
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        if (text.indexOf('{') < 0) return text
        return PLACEHOLDER_REGEX.replace(text) { match ->
            val token = match.groupValues[1]
            when {
                token == "date" -> formatDate("yyyy-MM-dd", nowMillis, timeZone)
                token.startsWith("date:") -> {
                    val pattern = token.substring(5).trim()
                    if (pattern.isNotEmpty() && SAFE_DATE_PATTERN_REGEX.matches(pattern)) {
                        runCatching { formatDate(pattern, nowMillis, timeZone) }
                            .getOrElse { formatDate("yyyy-MM-dd", nowMillis, timeZone) }
                    } else {
                        match.value
                    }
                }
                token == "time" -> formatDate("HH:mm", nowMillis, timeZone)
                token == "weekday" -> formatWeekday(nowMillis, timeZone)
                token == "lunar" -> formatLunarDate(nowMillis, timeZone)
                else -> match.value
            }
        }
    }

    private fun formatDate(pattern: String, nowMillis: Long, timeZone: TimeZone): String {
        val sdf = SimpleDateFormat(pattern, Locale.CHINA)
        sdf.timeZone = timeZone
        return sdf.format(Date(nowMillis))
    }

    private fun formatWeekday(nowMillis: Long, timeZone: TimeZone): String {
        val cal = Calendar.getInstance(timeZone, Locale.CHINA).apply { timeInMillis = nowMillis }
        return when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> "星期一"
            Calendar.TUESDAY -> "星期二"
            Calendar.WEDNESDAY -> "星期三"
            Calendar.THURSDAY -> "星期四"
            Calendar.FRIDAY -> "星期五"
            Calendar.SATURDAY -> "星期六"
            else -> "星期日"
        }
    }

    // ---------- 离线中国农历算法（1900–2100，含闰月） ----------

    data class LunarDate(
        val year: Int,
        val month: Int,
        val day: Int,
        val isLeapMonth: Boolean,
    ) {
        fun formatChinese(): String {
            val ganzhi = STEMS[(year - 4).mod(10)] + BRANCHES[(year - 4).mod(12)]
            val monthStr = (if (isLeapMonth) "闰" else "") + LUNAR_MONTHS[month - 1]
            val dayStr = LUNAR_DAYS[day - 1]
            return "${ganzhi}年${monthStr}月${dayStr}"
        }
    }

    fun formatLunarDate(
        nowMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault(),
    ): String {
        val cal = Calendar.getInstance(timeZone, Locale.CHINA).apply { timeInMillis = nowMillis }
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return solarToLunar(y, m, d)?.formatChinese() ?: formatDate("yyyy-MM-dd", nowMillis, timeZone)
    }

    /** 将公历 (year, month 1..12, day 1..31) 转为农历；超出 1900-01-31..2100-12-31 返回 null。 */
    fun solarToLunar(year: Int, month: Int, day: Int): LunarDate? {
        if (year < 1900 || year > 2100) return null
        val baseUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(1900, Calendar.JANUARY, 31, 0, 0, 0)
        }.timeInMillis
        val targetUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(year, month - 1, day, 0, 0, 0)
        }.timeInMillis
        var offset = ((targetUtc - baseUtc) / 86_400_000L).toInt()
        if (offset < 0) return null

        var lunarYear = 1900
        while (lunarYear <= 2100) {
            val daysInYear = lunarYearDays(lunarYear)
            if (offset < daysInYear) break
            offset -= daysInYear
            lunarYear++
        }
        if (lunarYear > 2100) return null

        val leapMonth = leapMonthOf(lunarYear)
        var isLeap = false
        var lunarMonth = 1
        while (lunarMonth <= 12) {
            val daysInMonth = if (isLeap) leapMonthDays(lunarYear) else lunarMonthDays(lunarYear, lunarMonth)
            if (offset < daysInMonth) break
            offset -= daysInMonth
            if (leapMonth > 0 && lunarMonth == leapMonth && !isLeap) {
                isLeap = true
            } else {
                if (isLeap) isLeap = false
                lunarMonth++
            }
        }
        val lunarDay = offset + 1
        return LunarDate(lunarYear, lunarMonth, lunarDay, isLeap)
    }

    private fun lunarYearDays(year: Int): Int {
        val info = LUNAR_INFO[year - 1900]
        var sum = 348
        var mask = 0x8000
        while (mask > 0x8) {
            if ((info and mask) != 0) sum += 1
            mask = mask shr 1
        }
        return sum + leapMonthDays(year)
    }

    private fun leapMonthOf(year: Int): Int = LUNAR_INFO[year - 1900] and 0xf

    private fun leapMonthDays(year: Int): Int =
        if (leapMonthOf(year) != 0) {
            if ((LUNAR_INFO[year - 1900] and 0x10000) != 0) 30 else 29
        } else 0

    private fun lunarMonthDays(year: Int, month: Int): Int =
        if ((LUNAR_INFO[year - 1900] and (0x10000 shr month)) != 0) 30 else 29

    private val STEMS = arrayOf("甲", "乙", "丙", "丁", "戊", "己", "庚", "辛", "壬", "癸")
    private val BRANCHES = arrayOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
    private val LUNAR_MONTHS = arrayOf("正", "二", "三", "四", "五", "六", "七", "八", "九", "十", "冬", "腊")
    private val LUNAR_DAYS = arrayOf(
        "初一", "初二", "初三", "初四", "初五", "初六", "初七", "初八", "初九", "初十",
        "十一", "十二", "十三", "十四", "十五", "十六", "十七", "十八", "十九", "二十",
        "廿一", "廿二", "廿三", "廿四", "廿五", "廿六", "廿七", "廿八", "廿九", "三十",
    )

    // 1900–2100 农历编码表（低 4 位为闰月月份，bit 4..15 为 12..1 月大小月，bit 16 为闰月大小）
    private val LUNAR_INFO = intArrayOf(
        0x04bd8, 0x04ae0, 0x0a570, 0x054d5, 0x0d260, 0x0d950, 0x16554, 0x056a0, 0x09ad0, 0x055d2,
        0x04ae0, 0x0a5b6, 0x0a4d0, 0x0d250, 0x1d255, 0x0b540, 0x0d6a0, 0x0ada2, 0x095b0, 0x14977,
        0x04970, 0x0a4b0, 0x0b4b5, 0x06a50, 0x06d40, 0x1ab54, 0x02b60, 0x09570, 0x052f2, 0x04970,
        0x06566, 0x0d4a0, 0x0ea50, 0x06e95, 0x05ad0, 0x02b60, 0x186e3, 0x092e0, 0x1c8d7, 0x0c950,
        0x0d4a0, 0x1d8a6, 0x0b550, 0x056a0, 0x1a5b4, 0x025d0, 0x092d0, 0x0d2b2, 0x0a950, 0x0b557,
        0x06ca0, 0x0b550, 0x15355, 0x04da0, 0x0a5b0, 0x14573, 0x052b0, 0x0a9a8, 0x0e950, 0x06aa0,
        0x0aea6, 0x0ab50, 0x04b60, 0x0aae4, 0x0a570, 0x05260, 0x0f263, 0x0d950, 0x05b57, 0x056a0,
        0x096d0, 0x04dd5, 0x04ad0, 0x0a4d0, 0x0d4d4, 0x0d250, 0x0d558, 0x0b540, 0x0b6a0, 0x195a6,
        0x095b0, 0x049b0, 0x0a974, 0x0a4b0, 0x0b27a, 0x06a50, 0x06d40, 0x0af46, 0x0ab60, 0x09570,
        0x04af5, 0x04970, 0x064b0, 0x074a3, 0x0ea50, 0x06b58, 0x055c0, 0x0ab60, 0x096d5, 0x092e0,
        0x0c960, 0x0d954, 0x0d4a0, 0x0da50, 0x07552, 0x056a0, 0x0abb7, 0x025d0, 0x092d0, 0x0cab5,
        0x0a950, 0x0b4a0, 0x0baa4, 0x0ad50, 0x055d9, 0x04ba0, 0x0a5b0, 0x15176, 0x052b0, 0x0a930,
        0x07954, 0x06aa0, 0x0ad50, 0x05b52, 0x04b60, 0x0a6e6, 0x0a4e0, 0x0d260, 0x0ea65, 0x0d530,
        0x05aa0, 0x076a3, 0x096d0, 0x04afb, 0x04ad0, 0x0a4d0, 0x1d0b6, 0x0d250, 0x0d520, 0x0dd45,
        0x0b5a0, 0x056d0, 0x055b2, 0x049b0, 0x0a577, 0x0a4b0, 0x0aa50, 0x1b255, 0x06d20, 0x0ada0,
        0x14b63, 0x09370, 0x049f8, 0x04970, 0x064b0, 0x168a6, 0x0ea50, 0x06b20, 0x1a6c4, 0x0aae0,
        0x0a2e0, 0x0d2e3, 0x0c960, 0x0d557, 0x0d4a0, 0x0da50, 0x05d55, 0x056a0, 0x0a6d0, 0x055d4,
        0x052d0, 0x0a9b8, 0x0a950, 0x0b4a0, 0x0b6a6, 0x0ad50, 0x055a0, 0x0aba4, 0x0a5b0, 0x052b0,
        0x0b273, 0x06930, 0x07337, 0x06aa0, 0x0ad50, 0x14b55, 0x04b60, 0x0a570, 0x054e4, 0x0d160,
        0x0e968, 0x0d520, 0x0daa0, 0x16aa6, 0x056d0, 0x04ae0, 0x0a9d4, 0x0a2d0, 0x0d150, 0x0f252,
        0x0d520,
    )
}
