# BRANDING_REPORT.md
# Volare Phase 1 品牌重构报告

> **完成时间**: 2026-11-26  
> **目标**: 统一对外品牌展示为 `Volare`，固定 `applicationId = com.volare.ime`，保留内部包名与 JNI 符号以降低迁移风险，同时保留合法的第三方版权与开源许可证归属。

---

## 一、身份与包名处理策略

| 维度 | 修改前 (CyIME) | 修改后 (Volare) | 说明 |
|---|---|---|---|
| **应用展示名称 (`app_name`)** | `CyIME` | `Volare` | `app/src/main/res/values/strings.xml` 及各语言 `strings.xml` |
| **输入法服务名称 (`android:label`)** | `CyIME` | `Volare` | `AndroidManifest.xml` 中 `XimeInputMethodService` |
| **`applicationId`** | `com.cyletix.cyime` | **`com.volare.ime`** | 固定于 `app/build.gradle.kts` |
| **Gradle `rootProject.name`** | `CyIME` | `Volare` | `settings.gradle.kts` |
| **APK 输出文件名前缀** | `CyIME-<ver>...apk` | `Volare-1.0.0-debug-arm64-v8a.apk` | `app/build.gradle.kts` |
| **DevLearningReceiver Action** | `com.cyletix.cyime.DEV_LEARNING` | `com.volare.ime.DEV_LEARNING` | `AndroidManifest.xml` & `DevLearningReceiver.kt` |
| **`namespace` (内部包名)** | `com.kingzcheung.xime` | **保留** `com.kingzcheung.xime` | 避免跨层包名迁移与 JNI 符号失效风险 |
| **JNI C/C++ 符号** | `Java_com_kingzcheung_xime_*` | **保留** | 与 Kotlin package 保持一致 |

---

## 二、图标与启动器资源

- 采用用户提供的古典鹤意象图标资产（来自 `/Users/JethroLai/Downloads/volāre/volare_icon/`）：
  - `drawable/ic_launcher_background.xml`
  - `drawable/ic_launcher_foreground.xml`
  - `drawable/ic_launcher_monochrome.xml`
  - `mipmap-anydpi-v26/ic_launcher.xml`
  - `mipmap-anydpi-v26/ic_launcher_round.xml`
- `AndroidManifest.xml` 中 `<application>` 与默认主入口 `IconOriginal` 已切换为 `@mipmap/ic_launcher` / `@mipmap/ic_launcher_round`。

---

## 三、UI 文案与关于页更新

1. **资源文件**：更新 `values/strings.xml`、`values-en/strings.xml`、`values-b+zh+Hant/strings.xml`、`values-ja/strings.xml` 中的 `app_name`、`settings_title`、`item_enable_ime_summary`、`item_select_ime_summary`、`item_about_title` 等全部为 `Volare`。
2. **关于页 (`AboutScreen.kt`)**：顶部主卡片标题与简介更新为 **Volare**，说明基于开源项目 CyIME (GNU GPLv3) 二次开发。
3. **设置向导与各页面**：更新 `SetupWizardScreen.kt`、`SettingsMainScreen.kt`、`SettingsSearch.kt`、`CellDictionarySettingsScreen.kt`、`CellDictionaryImportGuide.kt`、`LogViewerViewModel.kt`、`SchemaLocalViewModel.kt` 中的用户可见 `CyIME` 文案为 `Volare`。
4. **版权与许可证保留**：`LICENSE`、`NOTICE.txt`、`app/src/main/assets/licenses/` 以及 `CreditsScreen.kt`、`AboutScreen.kt` 中的 `CyIME (Cyletix)`、`Xime`、`librime` 等合法开源归属均完整保留。
