import java.security.MessageDigest

val manifestOutput = layout.buildDirectory.dir("generated/rime-manifest")
val roots = listOf(
    "rime_ice" to layout.buildDirectory.dir("generated/chinese-assets/rime_ice").get().asFile,
    "rime_chinese" to file("src/main/assets/rime_chinese"),
)
val prepareRimeManifest by tasks.registering {
    dependsOn("prepareChineseDictionaries")
    inputs.files(roots.map { it.second })
    outputs.dir(manifestOutput)
    doLast {
        val entries = sortedMapOf<String, String>()
        // 与 app/build.gradle.kts androidResources.ignoreAssetsPatterns 保持完全一致（按 basename 与相对路径双重过滤）
        val ignoredBasenames = setOf(
            "t9_sentence.onnx",
            "t9_sentence.vocab",
            "t9_pinyin.schema.yaml",
            "handwriting.schema.yaml",
            "numbers.schema.yaml",
            "pinyin_simp.dict.yaml",
            "pinyin_simp_ext.dict.yaml",
            "pinyin_simp.schema.yaml",
            "wubi86.dict.yaml",
            "wubi86_extra.dict.yaml",
            "wubi86.schema.yaml",
            "wubi86_pinyin.schema.yaml",
            "wubi86_trad.schema.yaml",
            "wubi86_trad_pinyin.schema.yaml",
            "wubi86_user.dict.yaml",
            "wubi98.dict.yaml",
            "wubi98.schema.yaml",
            "cyime_k14_english.dict.yaml",
            "cyime_t9_english.dict.yaml",
            "pinyin_qwjrtk.schema.yaml",
            "pinyin_cyletix10.schema.yaml",
            "pinyin_colemak.schema.yaml",
            "pinyin_typewise.schema.yaml",
            "cyime_pause_14jian.schema.yaml",
            "cyime_japanese.txt",
            "cyime_korean.txt",
            "cyime_cantonese.txt",
            "cn_en_ziguang.txt",
            "cn_en_jiajia.txt",
            "cn_en_sogou.txt",
            "cn_en_abc.txt",
            "cn_en_mspy.txt",
            "cn_en_double_pinyin.txt",
            "cyime_zhuyin_tones.lua",
            "cyime_aux_zrm.dict.yaml",
            "cyime_tw.dict.yaml",
            "cyime_aux_zrm.schema.yaml",
            "cyime_cangjie.schema.yaml",
            "cyime_quick.schema.yaml",
            "cyime_zhuyin.schema.yaml",
            "stroke.schema.yaml",
            "stroke_phrase.schema.yaml",
            "double_pinyin_flypy_14jian.schema.yaml",
            "cyime_k14_english.schema.yaml",
            "cyime_t9_english.schema.yaml",
            "cyime_digit_edit.schema.yaml",
            "cyime_digit_tap.schema.yaml",
            "STPhrases.ocd2",
            "STCharacters.ocd2",
            "TSCharacters.ocd2",
            "TSPhrases.ocd2",
            "STPhrases_GeneratedFromRegionalPhrases.ocd2",
            "CJK_Compatibility_Ideographs.ocd2",
            "HKVariants.ocd2",
            "HKVariantsPhrases.ocd2",
            "TWVariants.ocd2",
            "TWVariantsPhrases.ocd2",
            "CyimeTWPhrases.ocd2",
            "CyimeSurnames.txt",
            "CyimeUserKeep.txt",
            "cyime_s2tw.json",
            "cyime_s2tw_user.json",
            "cyime_t2s.json",
            "s2hk.json",
            "s2t.json",
            "s2tw.json",
            "cyime_rare.txt",
            "cyime_rare_readings.txt",
            "cyime_rare_chars.lua",
            "lunar.lua",
            "lunar.db",
            "uuid.lua",
            "calc_translator.lua",
            "radical_pinyin.dict.yaml",
            "radical_pinyin.schema.yaml",
        )
        for ((assetRoot, root) in roots) root.walkTopDown().filter { it.isFile }.forEach { source ->
            val relative = source.relativeTo(root).invariantSeparatorsPath
            val name = source.name
            if (relative.endsWith(".md") || relative.startsWith("LICENSE") || relative.endsWith(".custom.yaml")) return@forEach
            if (name in ignoredBasenames) return@forEach
            val target = relative
            val digest = MessageDigest.getInstance("SHA-256")
            source.inputStream().use { input ->
                val buffer = ByteArray(65536)
                while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it) }
            entries[target] = "$hash\t${source.length()}\t$assetRoot/$relative\t$target"
        }
        val output = manifestOutput.get().asFile.apply { mkdirs() }
        File(output, "rime-bundled-manifest.tsv").writeText(entries.values.joinToString("\n", postfix = "\n"))
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(prepareRimeManifest) }
