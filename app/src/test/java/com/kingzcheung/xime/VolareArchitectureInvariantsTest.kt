package com.kingzcheung.xime

import com.kingzcheung.xime.keyboard.ToolbarButton
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Executable enforcement for Volare architectural, privacy, and module-boundary invariants.
 * Replaces prose-only rules previously duplicated across root Markdown specifications.
 */
class VolareArchitectureInvariantsTest {

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir") ?: ".")
        repeat(5) {
            if (File(dir, "app/build.gradle.kts").exists()) return dir
            dir = dir.parentFile ?: return@repeat
        }
        error("Could not locate Volare repository root from ${System.getProperty("user.dir")}")
    }

    internal fun validateManifest(manifestXml: String): List<String> {
        val violations = mutableListOf<String>()
        val forbiddenPermissions = listOf(
            "android.permission.RECEIVE_SMS",
            "android.permission.REQUEST_INSTALL_PACKAGES",
            "android.permission.BIND_ACCESSIBILITY_SERVICE",
            "android.permission.RECORD_AUDIO",
            "android.permission.ACCESS_FINE_LOCATION",
            "android.permission.CAMERA",
            "android.permission.READ_MEDIA_IMAGES",
        )
        for (perm in forbiddenPermissions) {
            if (perm in manifestXml) {
                violations += "Forbidden permission present: $perm"
            }
        }
        if (!manifestXml.contains("android:allowBackup=\"false\"")) {
            violations += "Missing android:allowBackup=\"false\""
        }
        return violations
    }

    internal fun validateBackupExclusions(xmlText: String): List<String> {
        val requiredExclusions = listOf(
            "volare_ai_key_vault.xml",
            "personal_input_learning",
            "personal_touch_model",
            "personal_language_archive",
            "personal_language_assets",
        )
        return requiredExclusions
            .filter { it !in xmlText }
            .map { "Missing backup exclusion: $it" }
    }

    internal fun validatePersonalIntelligenceIsolation(
        packageName: String,
        sourceText: String,
    ): List<String> {
        val isolatedSubsystems = listOf("learning", "touch", "archive", "ai")
        val self = isolatedSubsystems.firstOrNull { packageName == "com.kingzcheung.xime.$it" }
            ?: return emptyList()
        val forbiddenTargets = isolatedSubsystems.filter { it != self }
        val violations = mutableListOf<String>()
        for (line in sourceText.lineSequence()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("import ")) continue
            for (target in forbiddenTargets) {
                if (trimmed.startsWith("import com.kingzcheung.xime.$target.")) {
                    violations += "$packageName must not import $target ($trimmed)"
                }
            }
        }
        return violations
    }

    @Test
    fun `manifest enforces forbidden permissions and allowBackup false`() {
        val manifest = File(repoRoot(), "app/src/main/AndroidManifest.xml").readText()
        val violations = validateManifest(manifest)
        assertTrue("Manifest violations: $violations", violations.isEmpty())
        assertTrue(
            "Contacts permission must remain retained",
            manifest.contains("android.permission.READ_CONTACTS"),
        )
        val appGradle = File(repoRoot(), "app/build.gradle.kts").readText()
        assertTrue(
            "Google Play SMS OTP dependency must remain retained",
            appGradle.contains("play-services-auth-api-phone"),
        )
    }

    @Test
    fun `manifest validator rejects forbidden permission and allowBackup true`() {
        val badManifest = """
            <manifest>
                <uses-permission android:name="android.permission.RECEIVE_SMS" />
                <application android:allowBackup="true" />
            </manifest>
        """.trimIndent()
        val violations = validateManifest(badManifest)
        assertTrue(violations.any { "RECEIVE_SMS" in it })
        assertTrue(violations.any { "allowBackup" in it })
    }

    @Test
    fun `backup and data extraction rules exclude all sensitive local stores`() {
        val root = repoRoot()
        val dataExtraction = File(root, "app/src/main/res/xml/data_extraction_rules.xml").readText()
        val backupRules = File(root, "app/src/main/res/xml/backup_rules.xml").readText()

        assertEquals(emptyList<String>(), validateBackupExclusions(dataExtraction))
        assertEquals(emptyList<String>(), validateBackupExclusions(backupRules))
    }

    @Test
    fun `backup validator catches missing exclusion`() {
        val incomplete = "<full-backup-content><exclude domain=\"file\" path=\"personal_touch_model\" /></full-backup-content>"
        val violations = validateBackupExclusions(incomplete)
        assertTrue(violations.any { "personal_input_learning" in it })
        assertTrue(violations.any { "volare_ai_key_vault.xml" in it })
    }

    @Test
    fun `build config and removed modules stay clean`() {
        val root = repoRoot()
        assertEquals("com.volare.ime", BuildConfig.APPLICATION_ID)

        val settingsGradle = File(root, "settings.gradle.kts").readText()
        assertFalse(settingsGradle.contains(":plugin-core"))

        val appGradle = File(root, "app/build.gradle.kts").readText()
        assertFalse(appGradle.contains("downloadOnnx"))

        val srcRoot = File(root, "app/src/main/java")
        val forbiddenFiles = listOf(
            "CallCaptionService.kt",
            "AsrInferenceService.kt",
            "HandwritingKeyboardLayout.kt",
            "AiAssistantPanel.kt",
            "AiAssistantSettingsScreen.kt",
            "AiSelectionActionPanel.kt",
            "DeepSeekApiClient.kt",
            "DeepSeekConfig.kt",
            "DeepSeekKeyVault.kt",
            "WindowsPairingScanner.kt",
            "TouchAdaptationModel.kt",
            "TouchAdaptationStore.kt",
            "ClipboardImages.kt",
            "ImageAccessActivity.kt",
            "EmojiSearchIndex.kt",
            "KaomojiKeyboard.kt",
            "FloatingKeyboardContainer.kt",
            "SplitKeyboardGeometry.kt",
            "T9KeyboardLayout.kt",
            "StrokeKeyboardLayout.kt",
            "CustomKeyboardLayouts.kt",
            "CustomLayoutManager.kt",
            "MarketHubScreen.kt",
            "ModelDownloader.kt",
            "CellDictionaryManager.kt",
        )
        val existingNames = srcRoot.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        for (name in forbiddenFiles) {
            assertFalse("Removed file must not exist: $name", name in existingNames)
        }
    }

    @Test
    fun `personal intelligence subsystems remain decoupled from each other and AI`() {
        val javaRoot = File(repoRoot(), "app/src/main/java/com/kingzcheung/xime")
        val violations = mutableListOf<String>()
        for (sub in listOf("learning", "touch", "archive")) {
            val dir = File(javaRoot, sub)
            if (!dir.exists()) continue
            dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
                violations += validatePersonalIntelligenceIsolation(
                    packageName = "com.kingzcheung.xime.$sub",
                    sourceText = file.readText(),
                )
            }
        }
        assertTrue("Cross-subsystem coupling detected: $violations", violations.isEmpty())
    }

    @Test
    fun `isolation validator rejects cross-subsystem imports`() {
        val badSource = """
            package com.kingzcheung.xime.touch
            import com.kingzcheung.xime.archive.LanguageArchiveStore
            import com.kingzcheung.xime.ai.DeepSeekApiClient
        """.trimIndent()
        val violations = validatePersonalIntelligenceIsolation("com.kingzcheung.xime.touch", badSource)
        assertEquals(2, violations.size)
    }

    @Test
    fun `DeepSeek AI is completely removed from production code and toolbar`() {
        val javaRoot = File(repoRoot(), "app/src/main/java/com/kingzcheung/xime")
        val aiDir = File(javaRoot, "ai")
        assertFalse("com.kingzcheung.xime.ai package must not exist", aiDir.exists())
        assertTrue(ToolbarButton.entries.none { it.id == "ai_assistant" })
        val offending = mutableListOf<String>()
        javaRoot.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
            if (file.name == "LegacyDeepSeekCleanup.kt") return@forEach
            val text = file.readText()
            if ("api.deepseek.com" in text || "com.kingzcheung.xime.ai." in text || "DeepSeekApiClient" in text) {
                offending += file.relativeTo(javaRoot).path
            }
        }
        assertTrue("Unexpected DeepSeek AI references in production code: $offending", offending.isEmpty())
    }
}
