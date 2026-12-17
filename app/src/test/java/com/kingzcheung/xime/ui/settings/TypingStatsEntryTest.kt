package com.kingzcheung.xime.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 统计关闭后仍可从个人数据智能中心或搜索进入，重新打开记录开关。 */
class TypingStatsEntryTest {
    private fun source(name: String) =
        File("src/main/java/com/kingzcheung/xime/ui/settings/$name.kt").readText()

    @Test fun personalDataHubAlwaysKeepsTheStatsEntry() {
        val smart = source("SettingsMainScreen").substringAfter("searchKey = \"智能\"")
            .substringBefore("R.string.section_system")
        assertTrue("首页智能组应能进入个人数据智能",
            smart.contains("onNavigateToRoute(SettingsRoutes.PersonalAssetsHub)"))
        val hub = source("PersonalAssetsHubScreen")
        val statsEntry = hub.substringAfter("title = \"输入统计\"").substringBefore("HubDivider()")
        assertTrue("中心页应能进入统计页",
            statsEntry.contains("onNavigateToRoute(SettingsRoutes.TypingStats)"))
        assertFalse("中心入口不能依赖统计开关", hub.contains("TypingStats.isEnabled"))
    }

    @Test fun statsRecordingSwitchRemainsOutsideTheOptionalDetailCards() {
        val screen = source("TypingStatsScreen").substringBefore("private fun")
        val settings = screen.substringAfter("SettingsSection(title = \"设置\"")
        assertTrue(settings.contains("SettingsToggleItem"))
        assertTrue(settings.contains("记录打字统计"))
        assertTrue(settings.contains("TypingStats.setEnabled(context, it)"))
        assertFalse("关着也必须显示设置，不能提前 return", screen.contains("return"))
        assertFalse("记录开关不能随统计开关隐藏", screen.contains("if (enabled)"))
    }

    @Test fun statisticsSearchOpensTheSamePageDirectly() {
        val entry = SettingsSearchIndex.single { it.title == "输入统计" }
        assertEquals(SettingsRoutes.TypingStats, entry.target)
        assertTrue(entry.path.contains("个人数据智能"))
        assertTrue(searchSettings("打字统计").any { it.target == SettingsRoutes.TypingStats })
    }
}
