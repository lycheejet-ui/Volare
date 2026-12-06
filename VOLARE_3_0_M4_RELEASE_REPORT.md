# Volare 3.0 — M4 Release Candidate & Device Verification Report

> **最终验收结论：`VOLARE 3.0 BLOCKED`**
>
> **阻塞原因（严格依据 M4 §14 标准）**：
> 1. **正式 Release 签名缺失（P0）**：本机无 `app/keystore.properties`，当前 RC APK 经由 `-PallowDebugSignedRelease=true` 使用 Android Debug 密钥签名（与归档 `Volare-2.2.2-debug-arm64-v8a.apk` 证书一致，可直接覆盖测试，但**不是**正式发布密钥，且未开启 v1 JAR 签名）。
> 2. **vivo Android 16 真机验证未执行（P0）**：当前 `adb devices` 仅连接模拟器 `emulator-5554`，未连接物理 vivo Android 16 设备，所有真机输入手感与真机延迟指标均为 `UNKNOWN / BLOCKED`。

---

## A. Release Summary

| 项目 | 实测值 |
|---|---|
| 最终版本 (`versionName`) | `3.0.0-rc.1` |
| Version Code (`versionCode`) | `10614`（严格单调递增，高于 `2.2.2` 的 `10613`） |
| Application ID | `com.volare.ime` |
| Git Branch | `feat/volare-2.0.0-personal-input-learning` |
| 基线 HEAD（M4 提交前） | `f4a20c1`（M1 `baf220d` → M2 `21ef458` → M3-A `bd8aedd` → M3-B `f4a20c1`） |
| RC APK 路径 | `app/build/outputs/apk/release/Volare-3.0.0-rc.1-arm64-v8a.apk` |
| APK 大小 | `31,169,544` bytes（`29.73 MiB` / `30 MB`），`1` 个 DEX，`librime_jni.so` `7,895,592` bytes |
| Baseline Profile | 已打包 `assets/dexopt/baseline.prof`（`13,176` B）+ `baseline.profm`（`1,552` B） |
| SHA-256 | `b9308d1af8363c0ea66d2cd2df0aae5a0ae2f386a2032efd4d73bad30eb4e683` |
| 签名状态 | **Debug-signed internal RC**（`CN=Android Debug`，SHA-256 `d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d`，v2=`true`，v1=`false`；与归档 `v2.2.2` Debug APK 证书完全一致，可用于 `adb install -r` 覆盖升级；若在 vivo OriginOS 文件管理器直接点击安装可能需正式 v1+v2 keystore） |

---

## B. Feature Regression Matrix

| 模块 | 测试环境 | 测试方法 | 预期结果 | 实际结果 | 状态 |
|---|---|---|---|---|---|
| 小鹤双拼 / 全拼 / 英文核心输入 & U4/U5 & Candidate Commit Protocol | JVM (`testDebugUnitTest`) | Batch A (`CandidateCommitProtocolTest`, `rime.u5.*`, `rime.Xiaohe*`) | 0 失败，无过期候选污染或错误上屏 | 全部通过（exit 0） | **PASS (JVM)** / **BLOCKED (真机)** |
| 主题目录与无刻主题（雾青 / HHKB 静雪 / 灰樱 / 无刻 + 保留 2 套扁平主题） | JVM (`testDebugUnitTest`) | Batch B (`VolareM2ThemeAndPunctuationTest`, `VolarePhase6AcceptanceTest`) | 扁平主题无毛玻璃残留；`blank_keycaps` `isBlankLegend=true` 且仅隐藏主 26 键刻字、保留符号页与无障碍描述 | 全部通过（exit 0） | **PASS (JVM)** / **BLOCKED (真机)** |
| 标点位置与光学居中（空格左纯逗号 `，`，`：；！？` 居中） | JVM (`testDebugUnitTest`) | Batch B (`VolareM2ThemeAndPunctuationTest`, `QwertyRowOptionsTest`, `KeyboardInputPreferencesTest`) | `alternate == ""`、`qwerty_period_key_v3` 默认 `false`、`OpticalPunctuationCentering` 生效 | 全部通过（exit 0） | **PASS (JVM)** / **BLOCKED (真机)** |
| 通讯录 (`READ_CONTACTS`) | R8 APK + Manifest | `aapt2 dump badging` 校验权限 | 保留 `android.permission.READ_CONTACTS` | 确认保留 | **PARTIAL (构建)** / **BLOCKED (真机)** |
| Google Play 短信验证码 (`play-services-auth-api-phone`) | R8 APK + Gradle | `app/build.gradle.kts` 依赖与 `:app:assembleRelease` | 保留依赖且 R8 编译通过 | 确认保留且编译通过 | **PARTIAL (构建)** / **BLOCKED (真机)** |
| 本地 SAF 方案导入 | 代码与 R8 构建 | `SchemaManager.kt` 保留，无在线市场入口 | 本地导入保留、市场已移除 | 确认保留且市场已移除 | **PARTIAL (构建)** / **BLOCKED (真机)** |
| 普通文本剪贴板（无图片剪贴板） | R8 APK + Manifest | `aapt2 dump badging` 校验权限 | `READ_MEDIA_IMAGES` 已移除，文本剪贴板保留 | 确认 `READ_MEDIA_IMAGES` 不存在 | **PARTIAL (构建)** / **BLOCKED (真机)** |
| 基础 Emoji（无颜文字与复杂搜索） | R8 APK + 构建 | M1 清理与 M3-B Release 编译 | 基础分类网格保留，无颜文字/复杂索引 | 编译与运行正常 | **PARTIAL (构建)** / **BLOCKED (真机)** |
| Personal Input Learning & Language Archive 默认开启与 V3 迁移 | JVM (`testDebugUnitTest`) | Batch C (`personalization.*` 含 `VolareM3PersonalizationMigrationTest`, `PersonalInputCaptureAndCorrelationJvmTest`, `archive.*`) | 全新安装默认持续开启；旧 `ACTIVE`/`EXPIRED`/重启暂停迁为持续开启；显式 `STOPPED`/手动 `PAUSED` 保留 | 24/24 全部通过（exit 0） | **PASS (JVM)** / **BLOCKED (真机)** |
| Rime 构建期裁剪（无修改受保护子模块） | APK 产物 + `git status` | `unzip -l` 检查 APK 与 4 个受保护子模块 | 无 `lunar.db` / `radical_pinyin` / `cyime_rare`，4 个子模块零改动 | 全部符合预期 | **PASS** |

---

## C. Device Verification

### 1. 模拟器验证（`emulator-5554`）
- **设备信息**：`sdk_gphone64_arm64`，Android `17`（API `37`），`google/sdk_gphone64_arm64/emu64a:17/CE2A.260420.019/15611780:user/release-keys`
- **安装方式**：`adb -s emulator-5554 install -r`（覆盖升级）与 `adb uninstall` + `adb install`（全新安装）
- **结果**：
  - `v2.2.2` → `3.0.0-rc.1` 覆盖安装：`Success`，启动 `IconOriginal` 成功，`logcat -d -s AndroidRuntime:E System.err:W` **0 错误**。
  - 全新安装 `3.0.0-rc.1`：`Success`，启动 `IconOriginal` 成功（`TotalTime: 1366 ms`），`logcat` **0 错误**。
  - IME 注册校验：`ime list -a` 确认 `com.volare.ime/com.kingzcheung.xime.service.XimeInputMethodService` 正常注册（`mShowInInputMethodPicker=true`、`mInlineSuggestionsEnabled=true`）。

### 2. 物理真机验证（vivo Android 16）— `BLOCKED / PENDING`
- **状态**：未连接 ADB（`adb devices` 仅见 `emulator-5554`），**未用模拟器结果冒充真机结果**。
- **用户真机验证清单（请在 vivo Android 16 上执行）**：
  1. 使用 `adb install -r Volare-3.0.0-rc.1-arm64-v8a.apk` 覆盖现有 `v2.2.2`（切勿卸载，避免丢失原数据）。
  2. 首次弹出键盘，确认无崩溃、无明显闪烁。
  3. 小鹤双拼连续输入，重点验证 `pamc → 怕 → mc → 猫` 部分上屏与候选状态。
  4. 中文全拼多音节输入、选词、删除与状态切换。
  5. 英文连续输入、大小写、空格、标点与中英切换。
  6. U5 纠错与快速连打，确认无错误上屏、无异步候选覆盖。
  7. 逐一验证 4 套核心主题（雾青、HHKB 静雪、灰樱、无刻）及键盘高度调节。
  8. 重点验收无刻主题：字母/数字键无刻字，候选栏正常，符号页第 1/2 页正常显示符号。
  9. 检查空格左独立中文逗号 `，` 及 `：；！？` 视觉居中。
  10. 验证普通文本剪贴板复制/粘贴/长文本、基础 Emoji 分类与上屏。
  11. 验证通讯录授权/拒绝不崩溃、Google Play 短信验证码（如环境支持）、本地 SAF 导入。
  12. 验证个人输入学习与个人语言档案默认持续本地记录、密码框/无痕模式不记录、重启后数据不丢失。

---

## D. Performance Comparison

> **统计口径说明**：以下对比数据全部采自 **`emulator-5554`（Android 17 / API 37）**；且 `2.2.2` 归档基线为 **Debug 构建**，`3.0.0-rc.1` 为 **Release（R8 + Baseline Profile）构建**，不可直接等同于同配置真机对比。vivo Android 16 真机全部指标标记为 `UNKNOWN`。

| 指标 | 2.2.2 基线 (Debug, 模拟器) | 3.0.0-rc.1 (R8 Release, 模拟器) | 变化 | vivo Android 16 真机 |
|---|---:|---:|---:|---:|
| 冷启动时间 (`am start -W`, N=4 有效样本中位数) | `2004 ms` (`2042/1982/1991/2017`) | `519 ms` (`518/514/520/524`) | `-74.1%` | `UNKNOWN` |
| 热启动时间 (`am start -W`, N=5 中位数) | `58 ms` (`64/48/64/58/46`) | `52 ms` (`238/52/44/27/60`) | `-10.3%` | `UNKNOWN` |
| 内存占用 (`dumpsys meminfo` TOTAL PSS) | `133,677 KB` (`~130.5 MB`) | `60,963 KB` (`~59.5 MB`) | `-54.4%` | `UNKNOWN` |
| APK 大小 (ARM64) | `57 MB` (`20` DEX) | `29.73 MiB` / `30 MB` (`1` DEX) | `-47%` | 同一安装包 |
| 键盘弹出时间 | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` |
| 按键响应 p50 / p95 | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` |
| 候选更新 p95 / 选词上屏 p95 | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` | `UNKNOWN` |

---

## E. Upgrade and Data Integrity

- **模拟器实测**：已完整执行 `Volare-2.2.2-debug-arm64-v8a.apk` → `Volare-3.0.0-rc.1-arm64-v8a.apk` 覆盖升级（`adb install -r`），安装成功、组件启动正常、`logcat` 零崩溃。
- **JVM 迁移单测**：`VolareM3PersonalizationMigrationTest` 验证全新安装默认开启持续本地记录、旧版 `EXPIRED` 与 `paused_by_process_restart=true` 迁为持续 `ACTIVE`、用户显式 `STOPPED` 与手动 `PAUSED` 严格保留。

---

## F. Defect Summary

| 等级 | 问题 | 状态 | 说明 |
|---|---|---|---|
| **P0 (阻断)** | 缺少正式 Release keystore (`app/keystore.properties`) | 未解决 | 当前 RC APK 为 Debug-signed（v2 only，无 v1 JAR 签名）；需提供正式签名配置后重新签名构建正式版 |
| **P0 (阻断)** | vivo Android 16 真机回归与性能实测未执行 | 待用户执行 | 真机未连接 ADB，需用户按 §C 清单实测 |
| **P2 (既有)** | `VolareRemediationWiringTest.kt:165` 断言 `DeepSeekConfig.sendContextEnabled` 默认 `true` 失败 | 未改动（既有用例） | AI-1 已将默认改为 `false`，M4 遵守冻结边界未修改 `DeepSeekConfig` 或弱化测试 |
| **P2 (说明)** | 当前保留 6 套扁平主题（含 `hhkb_classic` 与 `mint_green`） | 按既有设计保留 | 4 套核心主题（雾青、HHKB 静雪、灰樱、无刻）全部完整可用 |

---

## G. Git Summary

- **Branch**：`feat/volare-2.0.0-personal-input-learning`（本地提交，未 push）
- **里程碑提交链**：
  - `baf220d` — `refactor(volare): remove unused input architectures` (M1)
  - `21ef458` — `refactor(volare): simplify keyboard themes and rendering` (M2)
  - `bd8aedd` — `refactor(volare): consolidate personalization state` (M3-A)
  - `f4a20c1` — `perf(volare): optimize 26-key input pipeline` (M3-B)
  - M4 提交：`chore(volare): prepare 3.0.0-rc.1 release candidate and M4 verification report`（仅含 `app/build.gradle.kts`、`VOLARE_3_0_M4_RELEASE_REPORT.md`、`AGENT_HANDOFF.md`）
- **受保护目录**：`app/src/main/assets/rime`、`app/src/main/jni/librime*` 与 `docs/benchmarks/*` 均零修改、零暂存。

---

## H. Remaining Risks & Final Verdict

- **剩余风险**：
  1. 尚未在物理 vivo Android 16 真机上实测按键延迟、Rime 实输选词、无刻主题视觉与通讯录/短信验证码端到端交互。
  2. Debug 签名未开启 v1 JAR 签名，vivo OriginOS 本地文件管理器直接安装可能提示缺少开发者证书（使用 `adb install -r` 或正式 v1+v2 keystore 可避免）。
- **最终结论**：**`VOLARE 3.0 BLOCKED`**（待补齐正式 Release 签名配置并完成 vivo Android 16 真机验收后，即可解除阻塞并封版 `3.0.0`）。
