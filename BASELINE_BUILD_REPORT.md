# Volare Baseline Build Report (Phase 0 -> Final Verified Environment)

本文档记录 Volare 在工作副本 `/Users/JethroLai/Downloads/volāre/volare-dev` 上建立的可复现构建与原生编译基线。

## 1. 构建工具链环境

- **宿主机**：macOS (Apple Silicon `arm64`)
- **JDK**：`/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home`（OpenJDK 17）
- **Android SDK**：`$HOME/Library/Android/sdk`
- **minSdk / targetSdk / ABI**：`minSdk = 28`、`arm64-v8a`（Debug 单架构自用产物）
- **Android NDK / CMake**：NDK 29 / CMake 3.22.1（通过 `./gradlew :app:assembleDebug` 编译 `cyime_rime` 与 `librime` 原生库）
- **原生宿主机评测环境**：`arch -arm64 clang++` + `/opt/homebrew/bin/python3`（用于 Phase 3 `tools/ime_lab/run_xiaohe_bench.py` C++ 独立评测）

## 2. 产物配置摘要

- **`applicationId`**：`com.volare.ime`
- **展示名**：`Volare`
- **默认主题**：`volare_clean`（Volare Design System 低干扰简洁模式，默认关闭玻璃、发光与霓虹）
- **保留输入方式**：小鹤双拼（`double_pinyin_flypy`）、全拼（`rime_ice`）、英文，统一共用标准 QWERTY 全键盘。

## 3. 安全与隐私构建边界

- **Release / Signed 密钥**：工作区内严禁提交正式签名密钥或 DeepSeek API Key；Debug 自用构建仅启用 `debuggable`（不公开发布）。
- **`allowBackup`**：显式配置 `android:allowBackup="false"`。
- **DeepSeek Key 持久化**：仅保存在设备端 Android Keystore（AES-256-GCM），严禁写入 Gradle、BuildConfig、assets 或源代码。

## 4. 基线验证命令

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
ANDROID_HOME=$HOME/Library/Android/sdk \
./gradlew :app:testDebugUnitTest :app:assembleDebug
```
