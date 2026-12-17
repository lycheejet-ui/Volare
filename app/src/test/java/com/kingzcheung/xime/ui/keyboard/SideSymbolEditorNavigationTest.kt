package com.kingzcheung.xime.ui.keyboard

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.kingzcheung.xime.MainActivity
import com.kingzcheung.xime.ui.settings.SettingsRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class SideSymbolEditorNavigationTest {
    @Test
    fun leftColumnSymbolEditorOpensItsSettingsRoute() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        openSideSymbolEditor(context, SideSymbolTarget.NUMBER)

        val intent = shadowOf(context as Application).nextStartedActivity
        assertNotNull(intent)
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(
            SettingsRoutes.SideSymbolEditor + "/NUMBER",
            intent.getStringExtra("open_fragment"),
        )
    }
}
