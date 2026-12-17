package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.unit.sp
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 左栏读音字号：放得下就用基准字号，放不下等比缩，缩到下限为止。
 *
 * 背景（12-09）：左栏只有约 40dp，13sp 的 neng/chen 越过可用宽度后会折行，而 `maxLines = 1` 把折到第二行的
 * 末尾字母整字丢掉，屏幕上只剩 nen / che。修法是不折行 + 缩字号，这里守住缩放规则。
 */
class RailFittedFontSizeTest {

    @Test fun `放得下就用基准字号`() {
        assertEquals(13f, fittedRailFontSize(13.sp, widestPx = 80f, availablePx = 100f).value, 0.001f)
    }

    @Test fun `放不下按比例缩到刚好放得下`() {
        // 宽 110px 的字放进 88px：缩到 0.8 倍
        assertEquals(10.4f, fittedRailFontSize(13.sp, widestPx = 110f, availablePx = 88f).value, 0.001f)
    }

    @Test fun `缩到下限就不再缩`() {
        // 0.2 倍会让字小到看不清，停在下限
        assertEquals(13f * RAIL_FIT_MIN_RATIO,
            fittedRailFontSize(13.sp, widestPx = 500f, availablePx = 10f).value, 0.001f)
    }

    @Test fun `量不到宽度时退回基准字号`() {
        assertEquals(13f, fittedRailFontSize(13.sp, widestPx = 0f, availablePx = 100f).value, 0.001f)
        assertEquals(13f, fittedRailFontSize(13.sp, widestPx = 100f, availablePx = 0f).value, 0.001f)
    }

    @Test fun `四字母读音在 40dp 栏里能整条放下`() {
        // 13sp 的 neng 实测约 28dp；栏内可用 32dp（40dp 减左右各 4dp）→ 不缩、也不折行
        val available = 32f
        val widest = 28f
        val size = fittedRailFontSize(13.sp, widestPx = widest, availablePx = available)
        assertEquals(13f, size.value, 0.001f)
    }
}
