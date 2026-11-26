# V1_3_APK_SIZE_REPORT.md
# Volare V1.3 编译产物瘦身对比报告

> **对比基线**: V1.0 Debug APK (`168.45 MB`)  
> **优化目标**: 移除已裁剪功能残留依赖、原生库与冗余资产，统一构建单一 `arm64-v8a` Debug 与 Release 产物  
> **最终产物验证时间**: 2026-11-27（含 `SettingsSearch.kt` 锚点清理后的最终重编产物）

---

## 一、APK 体积与校验总览

| 构建产物 | 文件路径 | 精确字节数 | 体积 | 较 168.45 MB 降幅 | SHA-256 |
|---|---|---:|---:|---:|---|
| **V1.0 基线 Debug APK** | `Volare-1.0.0-debug-arm64-v8a.apk`（优化前） | — | `168.45 MB` | — | `2fb47eaf95ee829b22b07791d9476ab4de5ac174f9352c5f43c5738ffc1df72a` |
| **V1.3 Debug APK** | [Volare-1.0.0-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.0.0-debug-arm64-v8a.apk) | `62,906,566 B` | **`59.99 MB`** | **`-64.4%`** | `c9e3a07cdab3f6a17f0fc74f3d2f135ca783d3ce35a7229c6863ea1a6e5f4d6a` |
| **V1.3 Release APK (R8)** | [Volare-1.0.0-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/release/Volare-1.0.0-arm64-v8a.apk) | `35,468,360 B` | **`33.83 MB`** | **`-79.9%`** | `d31cdb32e0985af5690828c6053a5b7f168392b2130b8f92f04c1de2c069c594` |

---

## 二、APK 内部分类构成实测明细

| ZIP 分类 | V1.3 Debug 压缩体积 / 原始体积 | V1.3 Release 压缩体积 / 原始体积 | 说明 |
|---|---:|---:|---|
| **`dex`（代码字节码）** | `27.09 MB` (`28,404,088 B`) / `68.35 MB` | **`5.41 MB`** (`5,672,903 B`) / `10.64 MB` | 移除全量 `material-icons-extended`（约 57 MB DEX 膨胀），改为 `material-icons-subset.jar`（206 类）与核心图标库；Release 开启 R8 代码压缩与优化 |
| **`lib`（`arm64-v8a` SO）** | `3.20 MB` (`3,360,598 B`) / `8.39 MB` | **`2.66 MB`** (`2,788,932 B`) / `7.34 MB` | 仅保留 `librime_jni.so` 与 `libandroidx.graphics.path.so`（均仅 `arm64-v8a`），彻底剥离 `onnxruntime`、`opencv`、`handwriting_jni` 等重型原生库 |
| **`assets`（词库与语言数据）** | `26.18 MB` (`27,451,360 B`) / `60.01 MB` | **`23.20 MB`** (`24,323,479 B`) / `60.03 MB` | 仅保留全拼/小鹤词典、OpenCC、英文二元词表与联想语料，裁剪手写、OCR、多语言与多余拼音派生方案 |
| **`res`（资源与 `resources.arsc`）** | `3.10 MB` (`3,251,952 B`) / `3.61 MB` | **`2.25 MB`** (`2,361,501 B`) / `2.61 MB` | Release 开启 `isShrinkResources = true` 并合并使用仙鹤图标资源 |
| **`other`（清单与元信息）** | `0.14 MB` (`142,572 B`) / `0.37 MB` | **`0.14 MB`** (`143,346 B`) / `0.37 MB` | 已关闭依赖元数据块写入（`includeInApk = false`） |

> 注：以上均已启用 `packaging.dex.useLegacyPackaging = true` 与 `packaging.jniLibs.useLegacyPackaging = true`。

---

## 三、核心瘦身动作清单

### 1. 移除的重型依赖与原生编译目标
- **Gradle / Maven 依赖裁剪**（[build.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build.gradle.kts)）：
  - 移除 `onnxruntime-android`、`opencv`、`androidx.camera:*`（CameraX）、`zxing`、`rosemoe` / `tm4e` 代码编辑器。
  - 移除全量 `material-icons-extended`；从本地 AAR 缓存提取所需图标并构建为仅 **206 个类 + META-INF**（715,955 B）的本地 [material-icons-subset.jar](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/libs/material-icons-subset.jar)。
- **CMake / NDK 裁剪**（[CMakeLists.txt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/CMakeLists.txt)、[CyimeRimeSources.cmake](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/cmake/CyimeRimeSources.cmake)、[tasks-native.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build-logic/tasks-native.gradle.kts)）：
  - 取消 `preBuild` 对 `downloadOnnx` 的依赖；移除 `onnxruntime`、`onnx_env`、`onnx_jni`、`handwriting_jni`、重复 `cylm` 与 `cyime_cpubench` 目标。
  - [t9_sentence_scorer.cc](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_sentence_scorer.cc) 将 ONNX 推理逻辑收纳至 `#ifdef T9_ENABLE_ORT` 条件编译；`cylm.cpp` 改为 `CYLM_LIBRARY` 并保留 n-gram 整句能力。
  - Debug 与 Release 统一锁定单架构 `ndk.abiFilters += listOf("arm64-v8a")`。

### 2. 排除的冗余资产目录与文件
在 [build.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build.gradle.kts) 与 [tasks-rime-manifest.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build-logic/tasks-rime-manifest.gradle.kts) 中排除了与 Volare 三模式目标无关的资产：
- 目录：`ppocr-v5`、`ocr`、`handwriting`、`rime_japanese`、`azookey`、`rime_letters`、`plugins`、`katex`、`textmate`、`speech-assets`。
- 原生库排除：`libopencv_java4.so`、`libCyAzooKey.so`、`libcytranslate.so`、`libonnxruntime*.so`、`libimage_processing_util_jni.so`。
- 多余输入方案/词表：`wubi86*`、`wubi98*`、`pinyin_simp*`、`t9_pinyin.schema.yaml`、`handwriting.schema.yaml`、`numbers.schema.yaml`、`ChaiPUA-0.2.7-snow.ttf`、`t9_sentence.onnx` / `t9_sentence.vocab`、14 键/9 键英文表及多种外部双拼预设布局等。

---

## 四、完整保留的核心能力资产

瘦身过程严格保留了 Volare 核心输入、语言模型与智能化组件：
- **Rime 与原生解码**：`librime_jni.so`（含 `cyime_rime` 与 `xiaohe_lattice_decoder`）、`cn_dicts/base.dict.yaml`（15.01 MB）、`tencent.dict.yaml`（12.63 MB）、`ext.dict.yaml`（11.03 MB）、`8105.dict.yaml`、`radical_pinyin.dict.yaml`。
- **繁简转换与联想/英文**：`opencc/STPhrases.ocd2` 等完整繁简配置、`association/lccc-base-v1.bin`（2.32 MB）与 `dict-words-v1`（4.70 MB）、`english_bigrams.txt`（4.72 MB）。
- **核心功能链路**：小鹤双拼（含智能纠错与触点自适应）、全拼整句、英文输入与补全、Emoji 离线检索与分类、剪贴板智能识别、个性化学习、`DeepSeek` AI 输入助手与 R8 混淆保护。
