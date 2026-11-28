package com.kingzcheung.xime

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.clipboard.ClipPart
import com.kingzcheung.xime.clipboard.ClipboardImageAspect
import com.kingzcheung.xime.clipboard.ClipboardManager
import com.kingzcheung.xime.clipboard.CopiedImageSource
import com.kingzcheung.xime.clipboard.ImageAccessActivity
import com.kingzcheung.xime.clipboard.copiedImageSources
import com.kingzcheung.xime.keyboard.KeyboardPage
import com.kingzcheung.xime.keyboard.MainType
import com.kingzcheung.xime.keyboard.OverlayRoute
import com.kingzcheung.xime.keyboard.PanelType
import com.kingzcheung.xime.keyboard.SymbolAutoReturnPolicy
import com.kingzcheung.xime.ui.keyboard.KeyboardDispatchAction
import com.kingzcheung.xime.ui.keyboard.KeyboardLayoutState
import com.kingzcheung.xime.viewmodel.KeyboardViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

/**
 * Volare V1.4.1 回归测试：
 * 1. Bug 7：符号/扩展符号页提交符号后自动返回字母 QWERTY；数字连按、空串或提交失败时保持当前页；
 *    切换中英文态后返回对应主键盘布局。
 * 2. Bug 8：ImageAccessActivity 与相册权限在 Manifest 中完整注册，无效/越权 URI 与异常 ClipData
 *    读取不抛出未捕获异常。
 * 3. 版本号升级为 1.4.1 (10401)。
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolareV141BugfixTest {

    @Test
    fun `symbol auto return triggers for accepted symbols only`() {
        val symbolPage = KeyboardPage.Panel(PanelType.COMMON_SYMBOL, MainType.FULL)
        val numberPage = KeyboardPage.Panel(PanelType.NUMBER, MainType.FULL)
        val mainPage = KeyboardPage.Main(MainType.FULL)
        val overlaySymbol = KeyboardPage.Overlay(OverlayRoute.Symbol, emptyList(), mainPage)

        // Page 2 & Page 3 symbols -> return
        for (sym in listOf("@", "#", "+", ",", ".", "￥", "（", "\\", "|", "~", "^", "_", "{", "}", "…", "()", "“”")) {
            assertTrue(
                "Symbol '$sym' should trigger auto-return on COMMON_SYMBOL",
                SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, sym, commitAccepted = true),
            )
            assertTrue(
                "Symbol '$sym' should trigger auto-return on OverlayRoute.Symbol",
                SymbolAutoReturnPolicy.shouldAutoReturn(overlaySymbol, KeyboardLayoutState.Chinese, sym, commitAccepted = true),
            )
        }

        // Digits (ASCII & full-width) -> stay on symbol page for multi-digit entry
        for (digit in listOf("0", "1", "5", "9", "０", "８", "123")) {
            assertFalse(
                "Digit '$digit' must NOT auto-return from symbol panel",
                SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, digit, commitAccepted = true),
            )
        }

        // Space, blank, commit failure, or non-symbol pages -> do not auto-return
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, " ", commitAccepted = true))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "", commitAccepted = true))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(symbolPage, KeyboardLayoutState.CommonSymbol, "@", commitAccepted = false))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(numberPage, KeyboardLayoutState.Number, "+", commitAccepted = true))
        assertFalse(SymbolAutoReturnPolicy.shouldAutoReturn(mainPage, KeyboardLayoutState.Chinese, ",", commitAccepted = true))
    }

    @Test
    fun `toggling ascii mode on symbol panel preserves return target`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = KeyboardViewModel(app)
        vm.dispatch(KeyboardDispatchAction.InputSessionStarted(isAsciiMode = false, schemaId = "rime_ice"))
        vm.enterPanel(PanelType.COMMON_SYMBOL)

        vm.dispatch(KeyboardDispatchAction.AsciiModeChanged(isAsciiMode = true, schemaId = "rime_ice"))
        assertEquals(KeyboardPage.Panel(PanelType.COMMON_SYMBOL, MainType.FULL), vm.page.value)

        vm.returnToTextKeyboard()
        assertEquals(KeyboardPage.Main(MainType.FULL), vm.page.value)
        assertEquals(KeyboardLayoutState.English, vm.keyboardState.value)
    }

    @Test
    fun `manifest declares ImageAccessActivity and least-privilege media permissions`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pm = app.packageManager
        val pkg = pm.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val perms = pkg.requestedPermissions.orEmpty().toSet()

        assertTrue(perms.contains(android.Manifest.permission.READ_MEDIA_IMAGES))
        assertTrue(perms.contains(android.Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED))

        val resolved = pm.resolveActivity(Intent(app, ImageAccessActivity::class.java), 0)
        assertNotNull("ImageAccessActivity must be registered in AndroidManifest", resolved)
        assertEquals(10401L, BuildConfig.VERSION_CODE.toLong())
        assertEquals("1.4.1", BuildConfig.VERSION_NAME)
    }

    @Test
    @Config(application = Application::class, sdk = [32])
    fun `manifest declares legacy storage permission up to sdk 32`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val pkg = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        val perms = pkg.requestedPermissions.orEmpty().toSet()
        assertTrue(perms.contains(android.Manifest.permission.READ_EXTERNAL_STORAGE))
    }

    @Test
    fun `clipboard mixed items and unreadable uris fail safely without throwing`() {
        // SecurityException / IOException in coerce on invalid URI item must not crash clipText
        val badCoerce = ClipPart(text = null, uri = null, intentUri = null) {
            throw SecurityException("revoked temporary grant")
        }
        val ioCoerce = ClipPart(text = null, uri = null, intentUri = null) {
            throw IOException("stale stream")
        }
        assertNull(ClipboardManager.clipText(listOf(badCoerce, ioCoerce)))

        val mixed = listOf(
            badCoerce,
            ClipPart(text = "hello", uri = null, intentUri = null) { "hello" },
        )
        assertEquals("hello", ClipboardManager.clipText(mixed))

        // Non-image content URIs are filtered cleanly unless image/* applies
        val filtered = copiedImageSources(
            items = listOf(
                CopiedImageSource("file:///sdcard/bad.png", "image/png"),
                CopiedImageSource("content://media/external/file/99", "text/plain"),
                CopiedImageSource("content://media/external/images/media/42", "image/png"),
            ),
            advertisedMime = "*/*",
        )
        assertEquals(1, filtered.size)
        assertEquals("content://media/external/images/media/42", filtered.single().uri)

        // Unreadable/SecurityException content URI header check returns null cleanly
        val app = ApplicationProvider.getApplicationContext<Application>()
        val badUri = android.net.Uri.parse("content://com.invalid.provider/missing/1")
        org.robolectric.Shadows.shadowOf(app.contentResolver).registerInputStream(
            badUri,
            object : java.io.InputStream() {
                override fun read(): Int = throw SecurityException("revoked uri permission")
            },
        )
        assertNull(ClipboardImageAspect.read(app, badUri.toString()))
    }
}
