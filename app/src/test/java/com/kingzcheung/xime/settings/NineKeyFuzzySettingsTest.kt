package com.kingzcheung.xime.settings

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class NineKeyFuzzySettingsTest {
    @Test fun everySwitchOffersBothDirectionsUsingTheCurrentKeyMap() {
        val examples = mapOf(
            SpellingPatches.Fuzzy.Z to ("zi" to "zhi"), SpellingPatches.Fuzzy.C to ("ci" to "chi"),
            SpellingPatches.Fuzzy.S to ("si" to "shi"), SpellingPatches.Fuzzy.NL to ("nan" to "lan"),
            SpellingPatches.Fuzzy.FH to ("fu" to "hu"), SpellingPatches.Fuzzy.RL to ("ruo" to "luo"),
            SpellingPatches.Fuzzy.AN to ("fan" to "fang"), SpellingPatches.Fuzzy.EN to ("chen" to "cheng"),
            SpellingPatches.Fuzzy.IN to ("xin" to "xing"), SpellingPatches.Fuzzy.IAN to ("xian" to "xiang"),
            SpellingPatches.Fuzzy.UAN to ("zhuan" to "zhuang"))
        for (scheme in listOf(null, DoublePinyinScheme.FLYPY)) {
            for ((group, pair) in examples) {
                val index = NineKeyFuzzyReadings(scheme, setOf(group))
                for ((typed, wanted) in listOf(pair, pair.second to pair.first)) {
                    val spelling = scheme?.code(typed) ?: typed
                    val keys = spelling.map { "22233344455566677778889999"[it - 'a'] }.joinToString("")
                    assertTrue("${scheme?.id} $keys: $typed → $wanted",
                        index.options(keys).any { it.pinyin == wanted && it.digits == keys.length &&
                            it.spelling == (scheme?.code(wanted) ?: wanted) })
                }
            }
        }
    }

    @Test fun spellingPatchesSkipRetiredNineKeySchemasWhileUpdatingTwentySixKeyFullPinyin() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val dir = File(app.cacheDir, "fuzzy-rime-cleanup").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val nine = File(dir, "t9_pinyin.schema.yaml")
        File("src/main/assets/rime/t9_pinyin.schema.yaml").copyTo(nine, overwrite = true)
        val doubleNine = DoublePinyinScheme.t9Id(DoublePinyinScheme.FLYPY.id)
        File(dir, "$doubleNine.schema.yaml").writeText(DoublePinyinScheme.FLYPY.t9Schema())
        File("src/main/assets/rime/t9_pinyin.schema.yaml").copyTo(File(dir, "rime_ice.schema.yaml"), overwrite = true)

        for (group in listOf(SpellingPatches.Fuzzy.S, SpellingPatches.Fuzzy.IN)) {
            SpellingPatches.setFuzzy(app, group, true)
        }
        SpellingPatches.sync(app, dir)
        val qwerty = File(dir, "rime_ice.custom.yaml")
        assertTrue(qwerty.isFile && qwerty.readText().contains("fuzz/^sh/s/"))
        assertFalse(File(dir, "t9_pinyin.custom.yaml").exists())
        assertFalse(File(dir, "$doubleNine.custom.yaml").exists())
        for (group in listOf(SpellingPatches.Fuzzy.S, SpellingPatches.Fuzzy.IN)) {
            SpellingPatches.setFuzzy(app, group, false)
        }
        SpellingPatches.sync(app, dir)
    }
}
