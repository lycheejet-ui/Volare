import com.android.build.gradle.internal.api.BaseVariantOutputImpl
import java.util.Base64
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

apply(from = "build-logic/tasks-native.gradle.kts")
apply(from = "build-logic/tasks-source-patches.gradle.kts")
apply(from = "build-logic/tasks-chinese.gradle.kts")
apply(from = "build-logic/tasks-word-association.gradle.kts")
apply(from = "build-logic/tasks-t9-grammar.gradle.kts")
apply(from = "build-logic/tasks-rime-manifest.gradle.kts")

// 获取 Git 提交哈希
fun getGitHash(): String {
    return try {
        val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
            .directory(rootDir)
            .start()
        process.inputStream.bufferedReader().readText().trim()
    } catch (e: Exception) {
        "unknown"
    }
}

// 获取构建时间已移除：构建时刻会写入 BuildConfig 进而进入 classes.dex，
// 破坏 F-Droid 可复现构建（不同环境构建时间不同导致产物不一致）。

// 加载签名配置
val keystorePropertiesFile = rootProject.file("app/keystore.properties")
val keystoreProperties = Properties()
if (keystorePropertiesFile.exists()) {
    keystoreProperties.load(keystorePropertiesFile.inputStream())
}
val allowDebugSignedRelease = providers.gradleProperty("allowDebugSignedRelease").orNull == "true"
val allowUnsignedRelease = providers.gradleProperty("allowUnsignedRelease").orNull == "true"

android {
    namespace = "com.kingzcheung.xime"
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/chinese-assets").get().asFile)
    // association/dict-words-v1.gz (tasks-word-association.gradle.kts): what follows a whole word, for the association bar.
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/word-association-assets").get().asFile)
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/rime-manifest").get().asFile)
    compileSdk = libs.versions.androidCompileSdk.get().toInt()

    // JVM 单测中未 mock 的 Android 框架方法（如 android.util.Log）返回默认值而非抛异常，
    // 使服务层状态机（如语音收尾流程）可直接实例化测试
    testOptions {
        unitTests.isReturnDefaultValues = true
        // Robolectric 渲染测试（如候选栏两端按钮对比图）需要真实资源与 assets。
        unitTests.isIncludeAndroidResources = true
    }

    defaultConfig {
        // 安装身份（对外）与源码 namespace（内部）分离：
        // applicationId 固定为 com.volare.ime，namespace 保留 com.kingzcheung.xime，
        // 以便降低跨层 JNI / 包名迁移风险。
        applicationId = "com.volare.ime"
        minSdk = libs.versions.androidMinSdk.get().toInt()
        targetSdk = libs.versions.androidTargetSdk.get().toInt()
        // 基于 CyIME 1.15.107 (20261548) 二次开发
        versionCode = 10614
        versionName = "3.0.0-rc.1"


        // Isolated Compose rendering on a local x86 emulator; ordinary device tests keep the full app.
        testInstrumentationRunner = if (providers.gradleProperty("uiRenderingOnly").orNull == "true")
            "com.kingzcheung.xime.ui.UiRenderingTestRunner" else "androidx.test.runner.AndroidJUnitRunner"

        // NDK 配置：Volare Debug 与 Release 均仅构建 arm64-v8a，显著降低构建耗时与体积
        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        // 构建信息
        buildConfigField("String", "GIT_HASH", "\"${getGitHash()}\"")
        buildConfigField("boolean", "BUNDLED_MODELS", (providers.gradleProperty("bundleModels").orNull == "true").toString())
        // The elder package (elder-pack-spec.md); other bundled-model builds such as the friend package keep normal behaviour.
        buildConfigField("boolean", "ELDER", (providers.gradleProperty("elderEdition").orNull == "true").toString())
        // Developer-only features (handwriting training / capture): only the packager's 装到我的设备 preset (-PdevTools=true)
        // and debug builds show them; public, elder and friend packages never do.
        buildConfigField("boolean", "DEV_TOOLS", (providers.gradleProperty("devTools").orNull == "true").toString())
        // The same preset lets `adb shell simpleperf` sample the app (tools/ime_lab/cpu_profile.py: where the CPU goes,
        // by thread and function). Every other package keeps the platform default: not profileable from the shell.
        manifestPlaceholders["profileableByShell"] = (providers.gradleProperty("devTools").orNull == "true").toString()
    }

    signingConfigs {
        create("release") {
            if (keystorePropertiesFile.exists()) {
                // 优先使用 storeFile（已存在的 keystore 文件）；否则解码 keyBase64。
                // keyBase64 方式用于 CI/F-Droid 从 secrets 注入签名。
                val storeFileProp = keystoreProperties.getProperty("storeFile")?.let { file(it) }
                storeFile = if (storeFileProp != null && storeFileProp.exists()) {
                    storeFileProp
                } else {
                    keystoreProperties.getProperty("keyBase64")?.let { keyBase64 ->
                        val ks = File(layout.buildDirectory.get().asFile, "release-keystore.jks")
                        ks.writeBytes(Base64.getDecoder().decode(keyBase64.replace("\n", "").trim()))
                        ks
                    }
                }
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
            // minSdk 28 时 AGP 默认只签 v2；vivo OriginOS 安装器只认 META-INF 里的 v1（JAR）证书，
            // 缺了就报「安装包缺乏开发者证书」并拒绝安装。同一把密钥补签 v1，不影响已装用户覆盖升级。
            enableV1Signing = true
            enableV2Signing = true
        }
    }

    buildTypes {
        debug {
            // 本地有正式密钥时沿用它，debug/release 都能覆盖原应用，避免卸载丢数据。
            if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // 无 keystore.properties 时默认 fail-closed，禁止静默回退公开 debug 密钥签名；
            // 仅显式传入 -PallowDebugSignedRelease=true 或 -PallowUnsignedRelease=true 时放行。
            signingConfig = when {
                keystorePropertiesFile.exists() -> signingConfigs.getByName("release")
                allowDebugSignedRelease -> signingConfigs.getByName("debug")
                else -> null
            }
        }
        // 离线构建类型：initWith(release)，由 src/offline 的 manifest 叠加层移除 INTERNET 权限。
        // 产物（assembleOffline）供高敏感环境使用：系统层面禁止一切联网，模型/词库下载、
        // 扩展商店、检查更新、在线语音、样本贡献、剪贴板同步在该构建中均不可用，
        // 需配合完整版离线模型内置包。现有 assembleDebug/assembleRelease 任务不受影响。
        create("offline") {
            initWith(getByName("release"))
            // :plugin-core 等 library 模块只有 debug/release，offline 变体回落到 release。
            matchingFallbacks += listOf("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }
    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
            freeCompilerArgs.add("-Xunused")
        }
    }
    buildFeatures {
        compose = true
        buildConfig = true
        aidl = true
    }

    // NDK 构建配置
    externalNativeBuild {
        cmake {
            path = file("src/main/jni/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // 打包配置
    packaging {
        dex {
            useLegacyPackaging = true
        }
        jniLibs {
            useLegacyPackaging = true
            pickFirsts.add("**/libc++_shared.so")
        }
    }
    androidResources.ignoreAssetsPatterns.add("t9_sentence.onnx")
    // Volare 裁剪：排除手写、OCR、多语言、多余输入方案、KaTeX、TextMate 及多余字体/词表资产
    listOf(
        "<dir>ppocr-v5", "<dir>ocr", "<dir>handwriting", "<dir>rime_japanese",
        "<dir>azookey", "<dir>rime_letters", "<dir>plugins", "<dir>katex",
        "<dir>textmate", "<dir>speech-assets"
    ).forEach {
        androidResources.ignoreAssetsPatterns.add(it)
    }
    listOf(
        "hanzi_rare_och.bin", "hanzi_rare_och.json",
        "kana_default_strokes.json", "kana_default_och.bin", "kana_default_och.json",
        "japanese_kanji_strokes.json", "japanese_kanji_och.bin", "japanese_kanji_och.json",
        "pinyin_simp.dict.yaml", "pinyin_simp_ext.dict.yaml", "pinyin_simp.schema.yaml",
        "wubi86.dict.yaml", "wubi86_extra.dict.yaml", "wubi86.schema.yaml",
        "wubi86_pinyin.schema.yaml", "wubi86_trad.schema.yaml", "wubi86_trad_pinyin.schema.yaml", "wubi86_user.dict.yaml",
        "wubi98.dict.yaml", "wubi98.schema.yaml",
        "handwriting.schema.yaml", "t9_pinyin.schema.yaml", "numbers.schema.yaml",
        "squirrel.custom.yaml", "trime.custom.yaml",
        "ChaiPUA-0.2.7-snow.ttf",
        "cyime_k14_english.dict.yaml", "cyime_t9_english.dict.yaml",
        "pinyin_qwjrtk.schema.yaml", "pinyin_cyletix10.schema.yaml", "pinyin_colemak.schema.yaml", "pinyin_typewise.schema.yaml",
        "cyime_pause_14jian.schema.yaml", "cyime_japanese.txt", "cyime_korean.txt", "cyime_cantonese.txt",
        "cn_en_ziguang.txt", "cn_en_jiajia.txt", "cn_en_sogou.txt", "cn_en_abc.txt", "cn_en_mspy.txt", "cn_en_double_pinyin.txt",
        "t9_sentence.vocab", "cyime_zhuyin_tones.lua", "cyime_aux_zrm.dict.yaml", "cyime_tw.dict.yaml",
        "cyime_aux_zrm.schema.yaml", "cyime_cangjie.schema.yaml", "cyime_quick.schema.yaml",
        "cyime_zhuyin.schema.yaml", "stroke.schema.yaml", "stroke_phrase.schema.yaml",
        "double_pinyin_flypy_14jian.schema.yaml", "cyime_k14_english.schema.yaml", "cyime_t9_english.schema.yaml",
        "cyime_digit_edit.schema.yaml", "cyime_digit_tap.schema.yaml",
        "STPhrases.ocd2", "STCharacters.ocd2", "TSCharacters.ocd2", "TSPhrases.ocd2",
        "STPhrases_GeneratedFromRegionalPhrases.ocd2", "CJK_Compatibility_Ideographs.ocd2",
        "HKVariants.ocd2", "HKVariantsPhrases.ocd2", "TWVariants.ocd2", "TWVariantsPhrases.ocd2",
        "CyimeTWPhrases.ocd2", "CyimeSurnames.txt", "CyimeUserKeep.txt",
        "cyime_s2tw.json", "cyime_s2tw_user.json", "cyime_t2s.json",
        "s2hk.json", "s2t.json", "s2tw.json",
        "cyime_rare.txt", "cyime_rare_readings.txt", "cyime_rare_chars.lua",
        "lunar.lua", "lunar.db", "uuid.lua", "calc_translator.lua",
        "radical_pinyin.dict.yaml", "radical_pinyin.schema.yaml",
        "*.command",
    ).forEach { androidResources.ignoreAssetsPatterns.add(it) }
    packaging.jniLibs.excludes.add("**/libopencv_java4.so")
    packaging.jniLibs.excludes.add("**/libCyAzooKey.so")
    packaging.jniLibs.excludes.add("**/libcytranslate.so")
    packaging.jniLibs.excludes.add("**/libonnxruntime*.so")
    packaging.jniLibs.excludes.add("**/libimage_processing_util_jni.so")
    ndkVersion = "29.0.14206865"

    // F-Droid 一致性验证：不在 APK 中写入依赖元数据（Dependency metadata 签名块）。
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    // 测试 classpath 包含 main assets，使 T9Decoder() 无参构造可加载 pinyin_lm.bin
    val correctionBenchOnly = findProperty("correctionBenchOnly")?.toString()?.toBoolean() == true
    sourceSets {
        getByName("test") {
            resources.srcDirs("src/main/assets")
        }
        if (correctionBenchOnly) {
            getByName("androidTest") {
                java.setSrcDirs(listOf("src/correctionBench/java"))
                kotlin.setSrcDirs(listOf("src/correctionBench/java"))
                assets.setSrcDirs(listOf("src/correctionBench/assets"))
            }
        }
    }
    lint {
        checkReleaseBuilds = false
        checkGeneratedSources = false
        abortOnError = false
        checkDependencies = true
    }

    // 统一由 defaultConfig.ndk.abiFilters 限制为 arm64-v8a，无需重复开启 splits.abi
    splits {
        abi {
            isEnable = false
            reset()
            include("arm64-v8a")
            isUniversalApk = false
        }
    }
}

android.applicationVariants.all {
    val appName = "Volare"
    outputs.all {
        val abi = filters.find { it.filterType.toString() == "ABI" }?.identifier ?: "arm64-v8a"
        val buildLabel = if (buildType.name == "debug") "-debug" else ""
        val edition = if (providers.gradleProperty("bundleModels").orNull == "true") "-full" else ""
        (this as BaseVariantOutputImpl).outputFileName = "$appName-$versionName$edition$buildLabel-$abi.apk"
    }
}

// Nightly 构建通过 androidComponents API 覆盖 versionCode/versionName
androidComponents {
    onVariants { variant ->
        val vc = project.findProperty("versionCode")?.toString()?.toIntOrNull()
        val vn = project.findProperty("versionName")?.toString()
        if (vc != null && vn != null) {
            variant.outputs.forEach { output ->
                output.versionCode.set(vc)
                output.versionName.set(vn)
            }
        }
    }
}

tasks.matching { it.name in setOf("packageRelease", "packageOffline") }.configureEach {
    doFirst {
        if (!keystorePropertiesFile.exists() && !allowDebugSignedRelease && !allowUnsignedRelease) {
            throw GradleException(
                "Release signing requires app/keystore.properties. " +
                    "Pass -PallowDebugSignedRelease=true (local debug-signed check) or " +
                    "-PallowUnsignedRelease=true (CI unsigned build before external signing)."
            )
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)

    // Kotlin stdlib - CRITICAL for plugin compatibility
    implementation("org.jetbrains.kotlin:kotlin-stdlib:2.4.20")
    implementation(libs.kotlinx.coroutines.core)

    // Jetpack Compose
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.foundation)
    implementation(libs.androidx.activity.compose)

    // Material Icons（使用按需裁剪的图标子集，彻底移除 57MB material-icons-extended 体积膨胀）
    implementation(libs.androidx.compose.material.icons.core)
    implementation(files("libs/material-icons-subset.jar"))

    // Navigation
    implementation(libs.androidx.navigation.compose)

    // Lifecycle
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)

    // SavedState
    implementation(libs.androidx.savedstate)

    // OkHttp for DeepSeek API
    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    // Apache Commons Compress for tar.bz2 extraction
    implementation("org.apache.commons:commons-compress:1.28.0")

    // Kaml for YAML parsing
    implementation(libs.kaml)

    // Autofill inline suggestions (API 30+)
    implementation(libs.androidx.autofill)

    implementation(libs.kotlinx.serialization.json)

    // Room 3.0 (SQLite)
    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)

    // GMS SMS User Consent API (one-tap OTP extraction without READ_SMS/RECEIVE_SMS)
    implementation("com.google.android.gms:play-services-auth-api-phone:18.1.0")

    // Baseline Profile installer for faster cold start & 26-key Compose hot path AOT
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")

    debugImplementation(libs.androidx.compose.ui.tooling)
    // Compose 仪器测试需要一个独立宿主 Activity，仅加入 debug 变体。
    debugImplementation("androidx.compose.ui:ui-test-manifest")

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    testImplementation("org.mockito:mockito-core:5.23.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:6.3.0")
    // JVM 单测使用真实 org.json 实现（android.jar 内为抛异常的 stub）
    testImplementation("org.json:json:20240303")
    // 在电脑上用真实 Compose 代码渲染界面截图（Robolectric 原生绘制），不用模拟器。
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(libs.androidx.junit)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    androidTestImplementation("androidx.concurrent:concurrent-futures:1.2.0")
}

// Align concurrent-futures version: espresso 3.7.0 requires 1.2.0
dependencies {
    constraints {
        implementation("androidx.concurrent:concurrent-futures:1.2.0") {
            because("test dependencies (espresso 3.7.0) require 1.2.0")
        }
    }
}
