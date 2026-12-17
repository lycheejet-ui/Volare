package com.kingzcheung.xime.assets

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Verifies Volare 3.3.0 Navigation & Menu Information Architecture invariants:
 * - Single formal entry per feature
 * - Zero duplicate entries between Level 1 and Level 2
 * - No orphaned screens or dead routes
 */
class Volare330NavigationArchitectureTest {

    private fun uiSettingsDir(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(5) {
            val candidate = File(dir, "app/src/main/java/com/kingzcheung/xime/ui/settings")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not locate ui/settings directory")
    }

    @Test
    fun `level 1 SettingsMainScreen has single PersonalAssetsHub entry and zero duplicates`() {
        val text = File(uiSettingsDir(), "SettingsMainScreen.kt").readText(Charsets.UTF_8)
        assertEquals(1, Regex("SettingsRoutes\\.PersonalAssetsHub").findAll(text).count())
        assertFalse("TypingStats must not be duplicated on Level 1", "SettingsRoutes.TypingStats" in text)
        assertFalse("PersonalInputLearning must not be duplicated on Level 1", "SettingsRoutes.PersonalInputLearning" in text)
        assertFalse("PersonalTouchModel must not be duplicated on Level 1", "SettingsRoutes.PersonalTouchModel" in text)
        assertFalse("PersonalLanguageArchive must not be duplicated on Level 1", "SettingsRoutes.PersonalLanguageArchive" in text)
    }

    @Test
    fun `level 2 PersonalAssetsHubScreen exposes exactly the 5 canonical entries`() {
        val text = File(uiSettingsDir(), "PersonalAssetsHubScreen.kt").readText(Charsets.UTF_8)
        val expected = listOf(
            "SettingsRoutes.TypingStats",
            "SettingsRoutes.PersonalInputLearning",
            "SettingsRoutes.PersonalTouchModel",
            "SettingsRoutes.PersonalLanguageAssets",
            "SettingsRoutes.Backup",
        )
        for (route in expected) {
            assertEquals("Hub must contain $route exactly once", 1, Regex(Regex.escape(route)).findAll(text).count())
        }
        val forbidden = listOf(
            "SettingsRoutes.ClipboardPanel",
            "SettingsRoutes.PersonalLanguageArchive",
            "SettingsRoutes.CorrectionCaseLibrary",
            "SettingsRoutes.EfficiencyGuide",
        )
        for (route in forbidden) {
            assertFalse("Hub must not duplicate $route", route in text)
        }
    }

    @Test
    fun `OtherSettingsScreen removes duplicate Backup and hosts EfficiencyGuide`() {
        val text = File(uiSettingsDir(), "OtherSettingsScreen.kt").readText(Charsets.UTF_8)
        assertFalse("OtherSettings must not duplicate Backup", "SettingsRoutes.Backup" in text)
        assertTrue("OtherSettings must host EfficiencyGuide", "SettingsRoutes.EfficiencyGuide" in text)
    }

    @Test
    fun `PersonalInputLearningScreen removes duplicate stats cards and hosts Archive and CorrectionCaseLibrary`() {
        val text = File(uiSettingsDir(), "PersonalInputLearningScreen.kt").readText(Charsets.UTF_8)
        assertFalse("Duplicate 采集统计 card must be removed", "LearningCard(title = \"采集统计\")" in text)
        assertTrue("PersonalInputLearning must host PersonalLanguageArchive", "SettingsRoutes.PersonalLanguageArchive" in text)
        assertTrue("PersonalInputLearning must host CorrectionCaseLibrary", "SettingsRoutes.CorrectionCaseLibrary" in text)
    }

    @Test
    fun `SmartPredictionSettingsScreen removes duplicate touch visualization and personalization controls`() {
        val text = File(uiSettingsDir(), "SmartPredictionSettingsScreen.kt").readText(Charsets.UTF_8)
        assertFalse("SmartPrediction must not have duplicate clickable touch visualization row", "onClick = onOpenTouchModel" in text)
        assertFalse("SmartPrediction must not duplicate 个人化输入 section", "SettingsSection(title = \"个人化输入\"" in text)
    }

    @Test
    fun `DeepSeek AI entries are completely absent from settings navigation and search`() {
        val dir = uiSettingsDir()
        val files = listOf(
            "SettingsMainScreen.kt",
            "SettingsScreen.kt",
            "SettingsRoutes.kt",
            "SettingsSearch.kt",
            "MenuSettingsLinks.kt",
        )
        for (name in files) {
            val text = File(dir, name).readText(Charsets.UTF_8)
            assertFalse("$name must not reference AiAssistant", "AiAssistant" in text)
            assertFalse("$name must not reference DeepSeek", "DeepSeek" in text)
        }
        assertFalse("AiAssistantSettingsScreen.kt must be deleted", File(dir, "AiAssistantSettingsScreen.kt").exists())
        assertFalse("WindowsPairingScanner.kt must be deleted", File(dir, "WindowsPairingScanner.kt").exists())
    }

    @Test
    fun `SettingsScreen registers all canonical and compatibility routes`() {
        val text = File(uiSettingsDir(), "SettingsScreen.kt").readText(Charsets.UTF_8)
        val requiredRoutes = listOf(
            "SettingsRoutes.PersonalAssetsHub",
            "SettingsRoutes.TypingStats",
            "SettingsRoutes.PersonalInputLearning",
            "SettingsRoutes.PersonalTouchModel",
            "SettingsRoutes.PersonalLanguageAssets",
            "SettingsRoutes.PersonalLanguageArchive",
            "SettingsRoutes.CorrectionCaseLibrary",
            "SettingsRoutes.Backup",
            "SettingsRoutes.EfficiencyGuide",
        )
        for (route in requiredRoutes) {
            assertTrue("SettingsScreen must register $route", "composable($route)" in text)
        }
    }
}
