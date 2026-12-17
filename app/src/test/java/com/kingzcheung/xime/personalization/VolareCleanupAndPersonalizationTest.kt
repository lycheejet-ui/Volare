package com.kingzcheung.xime.personalization

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.kingzcheung.xime.association.AssociationManager
import com.kingzcheung.xime.association.PersonalLearningData
import com.kingzcheung.xime.data.RecentUsageStore
import com.kingzcheung.xime.keyboard.InputPosture
import com.kingzcheung.xime.keyboard.KeyboardInputPage
import com.kingzcheung.xime.keyboard.LetterKeyRect
import com.kingzcheung.xime.keyboard.VolareTouchSession
import com.kingzcheung.xime.keyboard.modeSlotOrder
import com.kingzcheung.xime.keyboard.modeSlotTarget
import com.kingzcheung.xime.rime.EditorScene
import com.kingzcheung.xime.rime.EntityCategory
import com.kingzcheung.xime.rime.PersonalEntityStore
import com.kingzcheung.xime.rime.PersonalizationMode
import com.kingzcheung.xime.settings.CyimeInputDefaults
import com.kingzcheung.xime.settings.DoublePinyinScheme
import com.kingzcheung.xime.settings.DoublePinyinSchemes
import com.kingzcheung.xime.settings.IncognitoState
import com.kingzcheung.xime.settings.InputLanguage
import com.kingzcheung.xime.settings.SchemaInfo
import com.kingzcheung.xime.settings.SettingsPreferences
import com.kingzcheung.xime.settings.SpellingPatches
import com.kingzcheung.xime.touch.PersonalTouchRecorder
import com.kingzcheung.xime.touch.TouchModelStore
import com.kingzcheung.xime.touch.TouchOrientationClass
import com.kingzcheung.xime.touch.TouchRecordingState
import com.kingzcheung.xime.ui.keyboard.KeyboardInputPreferences
import com.kingzcheung.xime.ui.settings.LayoutInputCategory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VolareCleanupAndPersonalizationTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        IncognitoState.sensitiveEditor = false
        IncognitoState.passwordField = false
        IncognitoState.clipboardSearch = false
        SettingsPreferences.setPersonalizationMode(context, PersonalizationMode.PREF_SHADOW)
        SettingsPreferences.setPersonalizationPaused(context, false)
        TouchModelStore.cipherOverrideForTest = TouchModelStore.createInMemoryAesGcmCipherForTest()
        PersonalTouchRecorder.resetForTest(context)
        PersonalEntityStore.defaultInstance.clear(context)
        RecentUsageStore.clear(context)
        VolareTouchSession.clear()
    }

    @After
    fun tearDown() {
        PersonalTouchRecorder.resetForTest(context)
        TouchModelStore.cipherOverrideForTest = null
        PersonalEntityStore.defaultInstance.clear(context)
        RecentUsageStore.clear(context)
        VolareTouchSession.clear()
    }

    @Test
    fun onlyTheTwoCoreSchemasRemainVisible() {
        assertEquals(listOf(DoublePinyinScheme.FLYPY), DoublePinyinScheme.BUILTINS)
        assertEquals(listOf(DoublePinyinScheme.FLYPY), DoublePinyinScheme.ALL_BUILTINS)
        assertEquals(listOf(DoublePinyinScheme.FLYPY), DoublePinyinSchemes.all(context))

        val schemas = listOf(
            SchemaInfo("double_pinyin_flypy", "小鹤双拼", "1.0", "", ""),
            SchemaInfo("rime_ice", "雾凇拼音", "1.0", "", ""),
            SchemaInfo("easy_en", "英文", "1.0", "", ""),
            SchemaInfo("t9_pinyin", "九键拼音", "1.0", "", ""),
            SchemaInfo("cyime_cangjie", "仓颉", "1.0", "", ""),
            SchemaInfo("double_pinyin", "自然码双拼", "1.0", "", ""),
            SchemaInfo("custom_user_flypy_mod", "用户方案", "1.0", "", ""),
        )
        val available = schemas.map { it.schemaId }.toSet()
        val filtered = schemas.filter { CyimeInputDefaults.visibleSchema(it.schemaId, available) }
        assertEquals(
            listOf("double_pinyin_flypy", "rime_ice"),
            filtered.map { it.schemaId },
        )
        assertEquals(listOf(LayoutInputCategory.Qwerty), LayoutInputCategory.entries)
        assertFalse(CyimeInputDefaults.visibleSchema("custom_user_flypy_mod", emptySet()))
        assertFalse(com.kingzcheung.xime.settings.LanguagePreferences.japaneseOn(context))
        assertTrue(InputLanguage.CHINESE in InputLanguage.supported && InputLanguage.ENGLISH in InputLanguage.supported)
    }

    @Test
    fun modeSlotOrderIsFixedAndLegacyRemovedPrefsDoNotResetOtherSettings() {
        assertEquals(listOf(1, 2), modeSlotOrder())
        assertEquals("!@#", modeSlotTarget(KeyboardInputPage.TEXT, 1, "中").label)
        assertEquals("123", modeSlotTarget(KeyboardInputPage.TEXT, 2, "中").label)

        val prefs = SettingsPreferences.getPrefsPublic(context)
        prefs.edit()
            .putBoolean("swap_mode_keys", true)
            .putBoolean("traditional_output", true)
            .putBoolean("rare_characters", true)
            .putBoolean("double_pinyin_semicolon_on_shift", true)
            .putBoolean("qwerty_comma_key", false)
            .putBoolean("neighbor_correction", false)
            .commit()

        val loaded = KeyboardInputPreferences.read(context)
        assertFalse(loaded.neighborCorrection)
        assertEquals(listOf(1, 2), modeSlotOrder())

        VolareTouchSession.recordKeyTap(
            typedKey = 'w',
            localX = 50f,
            localY = 60f,
            keyWidthPx = 100f,
            keyHeightPx = 120f,
            posture = InputPosture.PORTRAIT_TWO_HAND,
        )
        assertEquals(1, VolareTouchSession.snapshotSamples().size)
        assertEquals(1, VolareTouchSession.snapshotObservations("w").size)
    }

    @Test
    fun unifiedPersonalizationControllerDrivesTouchAndCandidateModesPreservingActiveUpgrade() = runBlocking {
        // 模拟老用户升级前已开启 active
        SettingsPreferences.setPersonalizationMode(context, "active")
        SettingsPreferences.setPersonalizationPaused(context, false)

        val initial = PersonalizationController.initialize(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(PersonalizationController.RunMode.ACTIVE, initial.runMode)
        assertEquals(PersonalizationController.LearningState.ENABLED, initial.learningState)
        assertEquals(TouchRecordingState.RECORDING, PersonalTouchRecorder.recordingState)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)

        // 切为 Shadow：触点仅 Shadow 记录不下发，候选仅 Shadow
        PersonalizationController.setRunMode(context, PersonalizationController.RunMode.SHADOW)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals("shadow", SettingsPreferences.getPersonalizationMode(context))
        assertEquals(TouchRecordingState.RECORDING, PersonalTouchRecorder.recordingState)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)

        // 暂停学习：保留已有模式但暂停触点记录
        PersonalizationController.setLearningPaused(context, true)
        PersonalTouchRecorder.awaitIdleForTest()
        assertTrue(SettingsPreferences.isPersonalizationPaused(context))
        assertEquals(TouchRecordingState.PAUSED, PersonalTouchRecorder.recordingState)
        assertTrue(PersonalTouchRecorder.shadowComparisonEnabled)

        // 关闭：两者均停用
        PersonalizationController.setRunMode(context, PersonalizationController.RunMode.DISABLED)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals("off", SettingsPreferences.getPersonalizationMode(context))
        assertFalse(PersonalTouchRecorder.shadowComparisonEnabled)
        assertFalse(PersonalTouchRecorder.adaptiveHitboxEnabled)

        // 恢复 Active 并采集一个触点样本 + 个人实体词，验证「重置触点模型」与「清空全部学习数据」职责分离
        PersonalizationController.setLearningPaused(context, false)
        PersonalizationController.setRunMode(context, PersonalizationController.RunMode.ACTIVE)
        val rects = ('a'..'z').mapIndexed { idx, ch ->
            ch to LetterKeyRect((idx % 10) * 100f, (idx / 10) * 140f, 100f, 140f)
        }.toMap()
        PersonalTouchRecorder.updateGeometry(rects, "qwerty", TouchOrientationClass.PORTRAIT_STANDARD)
        PersonalTouchRecorder.handleEligibleTap('a', 55f, 70f, 100f, 140f, pointerId = 1L)
        PersonalTouchRecorder.onCompositionCommitted()
        PersonalTouchRecorder.flushAsync()
        PersonalTouchRecorder.awaitIdleForTest()
        assertTrue(PersonalTouchRecorder.uiSummary.value.shadowProfile.totalTrustedSamples >= 1)

        PersonalEntityStore.defaultInstance.recordSelection(
            term = "Volare测试词",
            category = EntityCategory.DOMAIN_TERM,
            scene = EditorScene.GENERAL,
            leftContext = "",
            canLearn = true,
        )
        RecentUsageStore.record(context, RecentUsageStore.KEY_RECENT_SYMBOLS, "Volare最近词")
        assertEquals(1, PersonalEntityStore.defaultInstance.size())
        assertTrue(RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_SYMBOLS).isNotEmpty())

        // 重置触点模型：只清空触点样本，不删除实体词/最近用词，且保持 Active 控制态不变
        PersonalizationController.resetTouchModelToDefault(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalTouchRecorder.uiSummary.value.shadowProfile.totalTrustedSamples)
        assertEquals(TouchRecordingState.RECORDING, PersonalTouchRecorder.recordingState)
        assertTrue(PersonalTouchRecorder.adaptiveHitboxEnabled)
        assertEquals(1, PersonalEntityStore.defaultInstance.size())
        assertTrue(RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_SYMBOLS).isNotEmpty())

        // 清空全部学习数据：触点、实体词、最近用词、联想数据全部清空
        PersonalizationController.clearAllPersonalizationData(context)
        PersonalTouchRecorder.awaitIdleForTest()
        assertEquals(0, PersonalEntityStore.defaultInstance.size())
        assertTrue(RecentUsageStore.get(context, RecentUsageStore.KEY_RECENT_SYMBOLS).isEmpty())
        assertEquals(0, AssociationManager.learningData(context).uniqueSequences)
    }

    @Test
    fun bundledRimeManifestExcludesAllIgnoredRimeAndOpenccAssets() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { java.io.File(it, "app/build.gradle.kts").isFile }
            ?: error("Cannot locate repo root from user.dir=${System.getProperty("user.dir")}")
        val buildGradle = java.io.File(repoRoot, "app/build.gradle.kts").readText()
        val manifestTask = java.io.File(repoRoot, "app/build-logic/tasks-rime-manifest.gradle.kts").readText()

        val expectedExcluded = setOf(
            "cyime_cangjie.schema.yaml", "cyime_quick.schema.yaml",
            "cyime_zhuyin.schema.yaml", "stroke.schema.yaml", "stroke_phrase.schema.yaml",
            "double_pinyin_flypy_14jian.schema.yaml", "cyime_k14_english.schema.yaml",
            "cyime_t9_english.schema.yaml", "cyime_digit_edit.schema.yaml", "cyime_digit_tap.schema.yaml",
            "STPhrases.ocd2", "STCharacters.ocd2", "TSCharacters.ocd2", "TSPhrases.ocd2",
            "STPhrases_GeneratedFromRegionalPhrases.ocd2", "CJK_Compatibility_Ideographs.ocd2",
            "HKVariants.ocd2", "HKVariantsPhrases.ocd2", "TWVariants.ocd2", "TWVariantsPhrases.ocd2",
            "CyimeTWPhrases.ocd2", "CyimeSurnames.txt", "CyimeUserKeep.txt",
            "cyime_s2tw.json", "cyime_s2tw_user.json", "cyime_t2s.json",
            "s2hk.json", "s2t.json", "s2tw.json",
            "cyime_greek_letters.lua",
        )
        val excludedInGradle = Regex("\"([^\"]+\\.(?:yaml|txt|ocd2|json|lua|vocab))\"")
            .findAll(buildGradle)
            .map { it.groupValues[1] }
            .filter { it in expectedExcluded }
            .toSet()
        assertEquals(expectedExcluded, excludedInGradle)
        for (name in excludedInGradle) {
            assertTrue(
                "Missing $name in tasks-rime-manifest.gradle.kts ignoredBasenames",
                manifestTask.contains("\"$name\""),
            )
        }
        val generatedRime = java.io.File(repoRoot, "app/build/generated/chinese-assets/rime_ice")
        if (generatedRime.isDirectory) {
            assertFalse(
                "Incremental dictionary builds must remove the retired Greek filter output",
                java.io.File(generatedRime, "lua/cyime_greek_letters.lua").exists(),
            )
        }
        val generatedManifest = java.io.File(repoRoot, "app/build/generated/rime-manifest/rime-bundled-manifest.tsv")
        if (generatedManifest.isFile) {
            val manifestLines = generatedManifest.readLines()
            for (name in excludedInGradle) {
                assertFalse(
                    "Generated rime-bundled-manifest.tsv must not contain excluded asset $name",
                    manifestLines.any { line -> line.substringAfterLast('\t').substringAfterLast('/') == name },
                )
            }
        }
    }
}
