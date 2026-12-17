package com.kingzcheung.xime.ui.keyboard

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 0 键拖动选词：离按下点超过键盘区宽或高的一半才算拖动，之内都是键自己的滑动（用户 10-25）。 */
class CandidateDragThresholdTest {
    private val keyboard = Size(1080f, 700f)

    @Test fun shortAndLongLeftSwipesStayOnTheKey() {
        assertFalse(isCandidateDrag(Offset(-150f, 0f), keyboard))
        assertFalse(isCandidateDrag(Offset(-540f, -20f), keyboard))
    }

    @Test fun pastHalfWidthOrHalfHeightIsADrag() {
        assertTrue(isCandidateDrag(Offset(-541f, 0f), keyboard))
        assertTrue(isCandidateDrag(Offset(-100f, -351f), keyboard))
    }

    // 用户 10-31：距离可调，按键盘区宽或高的比例算；设置存成 20–80%，每档 10%。
    @Test fun configuredFractionMovesTheThreshold() {
        assertFalse(isCandidateDrag(Offset(-300f, 0f), keyboard, 0.3f))
        assertTrue(isCandidateDrag(Offset(-325f, 0f), keyboard, 0.3f))
        assertFalse(isCandidateDrag(Offset(-600f, -500f), keyboard, 0.8f))
        assertTrue(isCandidateDrag(Offset(0f, -561f), keyboard, 0.8f))
        assertEquals(50f, normalizeCandidateDragPercent(Float.NaN))
        assertEquals(20f, normalizeCandidateDragPercent(5f))
        assertEquals(80f, normalizeCandidateDragPercent(100f))
        assertEquals(40f, normalizeCandidateDragPercent(37f))
    }

    @Test fun unknownKeyboardAreaNeverDrags() {
        assertFalse(isCandidateDrag(Offset(-2000f, -2000f), Size.Zero))
    }

    /**
     * 九键（T9KeyboardLayout.kt）已下线：拖动选词只在那个布局里接线，现在没有调用点。
     * 阈值计算（isCandidateDrag / normalizeCandidateDragPercent）仍被键位手势用，见上面几条。
     */
    @Test fun nineKeyDragIsRetired() {
        val dir = File("src/main/java/com/kingzcheung/xime/ui/keyboard")
        assertFalse("T9KeyboardLayout.kt 应已删除", File(dir, "T9KeyboardLayout.kt").exists())
        val callSites = dir.listFiles { f -> f.extension == "kt" }.orEmpty()
            .filterNot { it.name == "DragToCandidateModifier.kt" }
            .flatMap { it.readLines() }
            .count { it.contains(".dragToCandidate(") }
        assertEquals("拖动选词已无调用点", 0, callSites)
    }
}
