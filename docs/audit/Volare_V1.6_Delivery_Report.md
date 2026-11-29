# Volare V1.6 最终交付与验收报告 (`Volare_V1.6_Delivery_Report.md`)

> **版本信息**：`Volare 1.6.0`（`versionCode = 10600`，`applicationId = "com.volare.ime"`，`minSdk = 28`，`arm64-v8a`）。  
> **工作分支**：`volare-v1.6`（基于基线 `volare-v1.4` @ `c5e3de1`；原始备份 `CyIME-main` 与旧版 APK 备份 `/Users/JethroLai/Downloads/volāre/apk-backups/v1.4.1/` 均未改动）。  
> **实事求是声明**：本报告所有结论、体积、哈希、单测与性能指标均严格来自真实工具输出。无物理 Android 16 真机连接，物理真机专项全面标注 `NOT TESTED` / `NOT MEASURED`；第 15 项端到端回归在本地 `Medium_Phone_API_37.0`（Android 17 / API 37）模拟器执行。

---

## 1. 更新后的功能目录

详见 [Volare_Feature_Inventory.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/docs/audit/Volare_Feature_Inventory.md)。已在文首新增 `V1.6.0 执行后状态总览`：
- 已删除 **23 项**用户批准项（Batch 1–4），保留全部未授权删除的核心/已有特性（`F042` 液态玻璃、`F045` 打字统计、`F048` 自定义布局编辑器、`F069` TouchStats、`radical_pinyin.*`、`ModelStorage`、`KeyboardPhysicalMetrics.kt`、唯一 `IconOriginal` 桌面入口、合规许可与本地剪贴板）。
- 修复并保留 `F051`（零短信权限 SMS User Consent OTP）与 `F053`（严格 opt-in 本地通讯录人名建议，含全拼/首字母/T9/小鹤双拼）。

---

## 2. 删除完成清单

23 项删除台账及对应 Commit 详见 [Volare_V1.6_Approved_Deletion.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/docs/audit/Volare_V1.6_Approved_Deletion.md)，已全部标为 `DONE`：
- **Batch 1 (`41d2321`)**：`F057`, `F058`, `F060`, `F061`, `F064`, `F065`, `F066`, `F068`, `F071`
- **Batch 2 (`3ca378e`)**：`F043`, `F044`, `F046`, `F047`
- **Batch 3 (`1064b6a`)**：`F037`, `F050`, `F055`, `F056`, `F059`
- **Batch 4 (`74206e5`)**：`F062`, `F063`, `F067`, `F072`, `F073`

---

## 3. 共享依赖拆分记录

| 原归属功能 | 共享依赖模块 / 类型 | 处理方式与最终去向 |
|---|---|---|
| `F055` 手写 / `F046` 声调 | `HanziPinyin`、`hanzi_pinyin.tsv`、`hanzi_frequency.tsv` | 从 `handwriting/` 拆出，数据迁至 `app/src/main/assets/pinyin/hanzi_{pinyin,frequency}.tsv`，无 UI 读音表迁至 `app/src/main/java/com/kingzcheung/xime/rime/HanziPinyin.kt` 供 `DeletionRecovery` 与 `F053` `ContactSuggestions` 使用后删除 `handwriting/`（`1064b6a`）。 |
| `F037` 滑行 / `F056` ASR | `WordNgram`、`EnglishBigrams` | 确认 `F037` 与 `F056` 无其他生产消费者后一并删除 `WordNgram`；将通用英文二元组 `EnglishBigrams.kt` 迁至 `app/src/main/java/com/kingzcheung/xime/association/EnglishBigrams.kt`（`1064b6a`）。 |
| `F059` 插件系统 / `F050` 同步 | `:plugin-core`、`PluginIcon`、`PluginResultItem` | 将工具栏/Emoji 实际使用的最小 UI 类型迁回 `keyboard/`；随后彻底拆除 `plugin/`、`:plugin-core` 子模块、`clipboard/sync/` 与对应 `consumer-rules.pro` 过宽 R8 规则（`1064b6a`）。 |
| `F068` 模型安装器 / `F044` 释义 | `ModelStorage` | 保留公共 `ModelStorage`、`DownloadMirrors`、`CandidateModelAssets`，仅删除后台自动下载调度器与 Glossary 查询（`41d2321`, `3ca378e`）。 |
| `F073` 旧资产 / `F062` 多余方案 | `radical_pinyin.*` | 核实 `rime_ice` 与 `double_pinyin_flypy` 直接依赖 `radical_pinyin.*` 部件拆字表，予以严格保留；从 `default.custom.yaml` 等处移除 `t9_pinyin` / `pinyin_14jian`（`74206e5`）。 |

---

## 4. 删除（与变更）的 Gradle 依赖

依据 `git diff 2433e91..HEAD -- gradle/libs.versions.toml app/build.gradle.kts settings.gradle.kts` 实测结果：
- **删除的模块**：`settings.gradle.kts` 与 `app/build.gradle.kts` 移除 `:plugin-core`。
- **删除的构建脚本**：`app/build-logic/tasks-builtin-sync.gradle.kts`（引用及文件）及 7 个未启用 `tasks-{bundled-models,cangjie,japanese,offline-translate,plugin-dev,speech,stroke}.gradle.kts` 与 `prepareReleaseNotes` 任务。
- **删除的三方库依赖**：
  - `net.objecthunter:exp4j` (`exp4j = "0.4.8"`)
  - `com.microsoft.onnxruntime:onnxruntime-android` (`onnxruntimeAndroid = "1.27.0"`)
  - `com.squareup.okhttp3:okhttp-sse:5.4.0`
- **新增的三方库依赖（仅用于 F051 合规替代短信权限）**：
  - `com.google.android.gms:play-services-auth-api-phone:18.1.0`

---

## 5. 删除的 Native 库和资产

- **Native 源码与预编译库**：
  - 删除 `app/src/main/jni/cyime_azookey/`（`CMakeLists.txt`、`azookey_translator.cc`），并在 `jni/cmake/Rime.cmake` 与 `jni/librime_jni/rime_jni.cc` 解耦移除。
  - 删除 6 个未参与构建/废弃 JNI 源码：`jni/onnx_env.{cc,h}`、`jni/onnx_jni.cc`、`jni/handwriting_jni.cc`、`jni/cylm/cylm_jni.cpp`（保留 `cylm.cpp`/`cylm.h`）。
  - 清理 `jniLibs/*/libonnxruntime.so`（未进入打包产物，Debug 与 Release APK 内 `.so` 列表实测零 `libonnxruntime.so`；注：本地 `.gitignore` 忽略目录 `app/src/main/jni/onnxruntime/` 仍在磁盘上，但未参与 `CMakeLists.txt` 构建亦未打入 APK）。
  - 删除后 `librime_jni.so` 体积微降：Debug `8,786,512 B -> 8,770,880 B`，Release `7,686,792 B -> 7,671,368 B`。
- **删除的资产与资源**：
  - `app/src/main/assets/ocr/`（含 `ppocr-v5/ch_PP-OCRv5_{det,rec}_mobile.onnx`）与 `assets/licenses/{ocr,camerax}/`。
  - `app/src/main/assets/rime_japanese/`（`japanese*.schema.yaml`、`jaroomaji.schema.yaml`、`cyime_japanese_romaji.lua` 等）。
  - `app/src/main/assets/rime_chinese/t9_pinyin.schema.yaml`、`pinyin_14jian.schema.yaml`。
  - `app/src/main/assets/glide_pinyin*.txt`、`english_glide_words.txt`、`assets/handwriting/`（OCR/笔划模型 `.bin`/`.json`，仅保留并迁移 `hanzi_pinyin.tsv` 与 `hanzi_frequency.tsv` 至 `assets/pinyin/`）。
  - 已删模块许可：`ASRInput-MIT.txt`、`KaTeX-MIT.txt`、`sherpa-onnx-Apache-2.0.txt`、`silero-vad-MIT.txt`（严格保留 `CyIME-GPL-3.0.txt`、`assets/NOTICE.txt`、`LICENSE`）。
  - `app/build.gradle.kts` `ignoreAssetsPatterns` 增加 `"*.command"` 过滤 `macOS-双击复制文件内容.command` 而不改动子模块树。

---

## 6. F051 实现说明（零短信权限 SMS User Consent）

- **彻底清除短信权限**：删除 `VerificationCodeSmsReceiver.kt`，Debug 与 Release 合并 Manifest 实测 **零 `READ_SMS` / `RECEIVE_SMS`**。
- **按需唤醒与隐私边界**：
  - [OtpEditorDetector.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/OtpEditorDetector.kt)：仅当聚焦输入框为 `TYPE_CLASS_NUMBER | TYPE_NUMBER_VARIATION_PASSWORD` 或 `extras`/`privateImeOptions`/`hintText`/`label` 含 OTP 关键词时返回 `true`；普通数字框和常规文本密码框不误触发。
  - [SmsOtpConsentManager.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/SmsOtpConsentManager.kt) 与 [SmsConsentActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/SmsConsentActivity.kt)：用户手动开启开关后按需调用 Google Play services `SmsRetriever.getClient(app).startSmsUserConsent(null)`，收到授权 Intent 后以透明 Activity 弹出系统一次性授权弹窗；Play Services 不可用/超时/拒绝时安全 disarm 降级。
  - [TransientOtpStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/TransientOtpStore.kt)：提取出的 4–8 位数字验证码仅存内存 `StateFlow`，**TTL 为 `120_000 ms`（120 秒）**；不写 Room DB、不写系统剪贴板、不写日志/词库/AI；上屏、消除或关闭开关立即清除。
  - [VerificationCodeSettings.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/VerificationCodeSettings.kt)：开关名为「新短信验证码自动提取」，直接切换偏好持久化，不再弹窗索要 `RECEIVE_SMS`。

---

## 7. F053 实现说明（本地通讯录人名建议）

- **权限与零号码约束**：
  - `AndroidManifest.xml` 声明 `READ_CONTACTS`，默认关闭（`KEY_CONTACTS_SUGGESTION_ENABLED = false`）。
  - [ContactSuggestions.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/contacts/ContactSuggestions.kt)：**完全移除 `CommonDataKinds.Phone` 查询**，固定 `phones = false`，只读取 `ContactsContract.Contacts.DISPLAY_NAME_PRIMARY` 与 `StructuredName.PHONETIC_{FAMILY,MIDDLE,GIVEN}_NAME`，并支持 `ActivityResultContracts.PickContact()` 免全量权限导入单条联系人姓名。
- **索引、小鹤双拼适配与 UI 修复**：
  - [ContactIndex.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/contacts/ContactIndex.kt) 与 [CandidateTransformCoordinator.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/CandidateTransformCoordinator.kt)：建立内存索引（全拼、三字以上首字母、T9 数字，及 Batch 6b 复用 [FlypyReading.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/FlypyReading.kt) 的 `flypySyllable` 生成小鹤双拼键表 `byFlypy`）。联系人候选始终插在引擎首选之后，不替换首选词。
  - [ContactsSuggestionSettings.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/ContactsSuggestionSettings.kt)：挂载于「智能联想」页；Batch 6a 修复已在外部授予权限时点击开关未刷新本地 `hasPermission` 状态的问题。

---

## 8. 修改文件清单（概要）

基于 `git diff --stat 2433e91..HEAD`：
- **总计变更**：**926 个文件**（统计分布：`710 D` 删除、`201 M` 修改、`10 A` 新增、`5 R` 重命名/迁移），**`+2,162 / -202,210` 行**（注：含批量删除 `:plugin-core`、死类、旧文档及资产）。
- 关键新增/保留变更文件：
  - `app/src/main/java/com/kingzcheung/xime/clipboard/{OtpEditorDetector,TransientOtpStore,SmsOtpConsentManager,SmsConsentActivity}.kt`
  - `app/src/main/java/com/kingzcheung/xime/contacts/{ContactIndex,ContactSuggestions}.kt`、`app/src/main/java/com/kingzcheung/xime/ui/settings/ContactsSuggestionSettings.kt`
  - `app/src/main/java/com/kingzcheung/xime/rime/HanziPinyin.kt`、`app/src/main/java/com/kingzcheung/xime/association/EnglishBigrams.kt`
  - `app/src/main/java/com/kingzcheung/xime/service/{XimeInputMethodService,ImeKeyRouter,ImeSessionController,CandidateTransformCoordinator}.kt`
  - `app/src/main/assets/pinyin/hanzi_{pinyin,frequency}.tsv`

---

## 9. 每批 Git Commit 记录

分支 `volare-v1.6`（尚未且禁止 `git push`）：
1. `2433e91` — `volare v1.6 batch 0: baseline audit and approved deletion plan`
2. `41d2321` — `volare v1.6 batch 1: remove zero-risk dead code and broken CyIME entries`
3. `3ca378e` — `volare v1.6 batch 2: remove calculator, glossary, pinyin tones, and hardware keyboard`
4. `1064b6a` — `volare v1.6 batch 3: remove glide, voice, handwriting, clipboard sync, and plugin system`
5. `74206e5` — `volare v1.6 batch 4: prune schemas, ocr, unused onnx/assets, icons, and apply P0 perf fixes`
6. `370039c` — `volare v1.6 batch 5a: repair F051 SMS OTP via GMS SMS User Consent API`
7. `696ffa8` — `volare v1.6 batch 5b: repair F053 local contacts name suggestions`
8. `25b560d` — `volare v1.6 batch 5c: bump version to 1.6.0 and finalize F051 alignment`
9. `d72d9f0` — `volare v1.6 batch 6a: fix F053 settings toggle state when permission already granted`
10. `d8c8c76` — `volare v1.6 batch 6b: F053 contact names in Xiaohe Shuangpin`
11. Batch 6 收尾文档提交：`volare v1.6 batch 6: emulator verification and final delivery report`

---

## 10–13. APK 产物、SHA-256 与体积对比

### 构建产物与 `.so` 审计
- **10. Debug APK**：[Volare-1.6.0-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.6.0-debug-arm64-v8a.apk)（备份于 `/Users/JethroLai/Downloads/volāre/apk-backups/v1.6.0/Volare-1.6.0-debug-arm64-v8a.apk`）
- **11. Release APK**：[Volare-1.6.0-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/release/Volare-1.6.0-arm64-v8a.apk)（备份于 `/Users/JethroLai/Downloads/volāre/apk-backups/v1.6.0/Volare-1.6.0-arm64-v8a.apk`）
- **合并 Manifest 审计（Debug & Release）**：均为零 `READ_SMS`/`RECEIVE_SMS`、含可选 `READ_CONTACTS`、注册 `SmsConsentActivity`、仅存唯一 `IconOriginal` alias。
- **包内 `.so` 列表（Debug & Release 均仅 2 个）**：
  - `lib/arm64-v8a/libandroidx.graphics.path.so`（`10,096 B`）
  - `lib/arm64-v8a/librime_jni.so`（Debug `8,770,880 B` / Release `7,671,368 B`）

### 12–13. SHA-256 与删除前后 APK 体积对比

| 构建类型 | 基线版本体积 | V1.6.0 实测体积 | 体积变化 | V1.6.0 SHA-256 |
|---|---|---|---|---|
| **Debug (`arm64-v8a`)** | `62,919,978 B`（V1.4.1，`60.01 MiB`） | **`62,934,713 B`**（`60.02 MiB`） | `+14,735 B` (`+0.02%`)* | `bf187789d362269a4c1a96b5e19b940ea5d3d046c7b903546fb4e296f4a05da6` |
| **Release R8 (`arm64-v8a`)** | `35,470,180 B`（V1.0.0，`33.83 MiB`） | **`33,431,005 B`**（`31.88 MiB`） | **`-2,039,175 B` (`-5.75%`)** | `509e1e13288bd79fd1b635912734cb5328dff6ca377c710ceb0f225e383dbea3` |

> \*注：此前 `jniLibs` 内的 `libonnxruntime.so` 与 OCR/手写超大资产在 V1.4.1 前已被构建脚本或规则排除未打入 APK（故基线 Debug 已为 `62.92 MB`）；V1.6.0 在清除 `:plugin-core`、`okhttp-sse`、`exp4j`、多余 Rime schema 与 `cyime_azookey` 的同时引入 GMS `play-services-auth-api-phone:18.1.0`，因此未开 R8 裁剪的 Debug DEX 体积基本持平（Batch 5c 曾为 `59,649,384 B`，Batch 6a/6b 增量 Dex 编译后为 `62,934,713 B`），而经过 **R8 裁剪后的 Release APK 净减 `2,039,175 B`（约 `1.94 MiB` / `-5.75%`）**。

---

## 14. 性能测试对比（同机同法：`Medium_Phone_API_37.0`，SwiftShader 软件渲染，Debug 包，小鹤双拼 + 邻键纠错开）

| 性能指标 | 物理 Android 16 真机 | V1.4.1 Debug（模拟器基线） | V1.6.0 Debug（同模拟器实测） | 变化与口径说明 |
|---|---|---|---|---|
| 匀速打字 `total_p50_ms` | `NOT MEASURED` | `19 ms`（`n=32`） | `25 ms`（`n=32`） | 基本持平（`+6 ms`） |
| 匀速打字 `total_p95_ms` | `NOT MEASURED` | `1,995 ms`（`queue_p95_ms=1,922 ms`） | **`66 ms`**（`queue_p95_ms=16 ms`） | **-96.7%**（P0-1~P0-6 消除尾部排队雪崩） |
| 匀速打字 `exec_p95_ms` / `engine_p95_ms` | `NOT MEASURED` | `exec_p95=82 ms` / `engine_p50=2 ms` | `exec_p95=64 ms` / `engine_p95=31 ms` | `exec_p95` **-22.0%** |
| 连击 `burst`（40 次点击） | `NOT MEASURED` | `total_p50=987 ms`, `total_p95=2,007 ms`, `exec_p95=334 ms`, `engine_p95=203 ms`（4.32 s 注入） | **`total_p50=49 ms`, `total_p95=182 ms`, `exec_p95=83 ms`, `engine_p95=66 ms`**（1.654 s 注入，0 丢点击） | **p50 -95.0%，p95 -90.9%**；**注意**：V1.6.0 注入速率更高（1.654 s vs 4.32 s，压力更大） |
| UI 帧率 / `gfxinfo` Jank | `NOT MEASURED` | `106 / 117` (`90.60%`)；50th `200ms` / 90th `450ms` / 95th `550ms` / 99th `600ms`；Slow UI `91` | `289 / 375` (**`77.07%`**)；50th `65ms` / 90th `129ms` / 95th `150ms` / 99th `200ms`；Slow UI `227` | 帧窗不同（117 vs 375 帧），但 50th/95th 单帧耗时降约 **67.5%–72.7%** |
| 内存占用（空闲） | `NOT MEASURED` | `115,471 KB` PSS / `231,696 KB` RSS（刚绑定） | Warm Idle `256,413 KB` PSS / `407,628 KB` RSS（键盘弹出且 Rime `ready`）；冷启主页仅 `147,139 KB` | **口接口注**：V1.4.1 为未完整加载双拼词库前的刚绑定值，V1.6.0 Warm Idle 为 Rime 已常驻且键盘可见态 |
| 内存占用（活跃打字） | `NOT MEASURED` | `281,608 KB` PSS / `428,200 KB` RSS（Native `107.9 MB`, Java `26.4 MB`） | Warm Active **`273,823 KB`** PSS / `427,332 KB` RSS（Native `109,912 KB`, Java `41,688 KB`） | 同为稳态活跃期相比 **PSS -7,785 KB (`-2.76%`)**；另首次部署同进程立即测量值为 `367,945 KB`（含首次编译词库峰值，不宜直接横比） |
| 键盘弹出耗时 / 活跃 CPU / GC 频率 | `NOT MEASURED` | `NOT MEASURED` | `NOT MEASURED` | 未单独插桩精确采集 |

---

## 15. 回归测试报告（严格标注 `PASS` / `FAIL` / `NOT TESTED`）

> **重要说明**：本地**无物理 Android 16 真机**，因此真机硬件专项全部为 **`NOT TESTED`**；下表所列实测均在 **`Medium_Phone_API_37.0` 模拟器**与 **JVM 单测**完成。  
> **已知编译缺口**：`:app:compileDebugAndroidTestKotlin` 失败——原 `androidTest/.../ToolbarUiTest.kt` 与 `androidTest/.../integration/InputMethodIntegrationTest.kt` 仍引用了 Batch 3 已删的 `VOICE`、`HANDWRITING_LOOKUP`、`ExtensionManager`，本轮未修复该旧仪器测试文件，故 Android 仪器测试套（`connectedAndroidTest`）为 **`NOT TESTED`**。  
> **模拟器环境插曲**：测试期间系统触发过一次模拟器自身 `System UI isn't responding` ANR 弹窗，经确认并非 `com.volare.ime` 异常；全过程 `logcat` 针对 `com.volare.ime` 的 `FATAL EXCEPTION` 为 **0**。

### A. 自动化单元测试（Batch 6b 最终状态）

- 命令：`./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.clipboard.*" --tests "com.kingzcheung.xime.contacts.*" --tests "com.kingzcheung.xime.rime.*" --tests "com.kingzcheung.xime.ai.*" --tests "com.kingzcheung.xime.association.*" --tests "com.kingzcheung.xime.ui.render.VerificationCodePermissionTest" --tests "com.kingzcheung.xime.ui.settings.ClipboardPanelSettingsTest" --tests "com.kingzcheung.xime.VolareV14FixesTest" --tests "com.kingzcheung.xime.VolareRemediationWiringTest" --console=plain`
- XML 汇总：**`PASS`** — `91` 个测试套、`511` 条测试、`0` 失败、`0` 错误、`2` 条跳过。
  - 明确列明跳过的 2 条：`com.kingzcheung.xime.rime.RimeEngineLuaIntegrationTest.isModuleRegistered should return false for non-existent module` 与 `isModuleRegistered guard logic`（原工程既有 `@Ignore` 跳过用例）。
- 其他模块旧单元测试未纳入本轮定向运行，仅保证了 `VolareV14FixesTest`、`VolareRemediationWiringTest`、`rime.*`、`ai.*`、`association.*`、`clipboard.*`、`contacts.*` 及设置页相关测试套全过。

### B. 验收条款逐项结果（Section 8.1 – 8.4）

| 分组 | 验收项 | 模拟器/单测状态 | 物理 Android 16 | 实测依据与备注 |
|---|---|---|---|---|
| **8.1 核心输入** | 空白用户数据首次部署 | **`PASS`** | `NOT TESTED` | 卸载重装后 `prepareEngine: data=9095ms init=45ms deploy=19232ms usable=true`，零 `t9_pinyin` 报错、零 `FATAL` |
| 8.1 核心输入 | 小鹤双拼（纠错关 & 纠错开） | **`PASS`** | `NOT TESTED` | `nihc` -> Space 均正确上屏 `你好`（汉字，非原始拼音） |
| 8.1 核心输入 | 普通全拼 | **`PASS`** | `NOT TESTED` | `nihao` -> 候选 `你好 拟好 你...` -> Space 上屏 `你好` |
| 8.1 核心输入 | 英文输入与中英文混合 | **`PASS`** | `NOT TESTED` | 地球键切英文后输入 `ab` 形成 `你好@ab ` |
| 8.1 核心输入 | 中文候选词 / 候选提交 / 连续输入 | **`PASS`** | `NOT TESTED` | 实机模拟器候选栏展示正常，`32` 连击与 `40` 连击稳态/突发零崩溃 |
| 8.1 核心输入 | 中英文标点 & 数字符号页 | **`PASS`** | `NOT TESTED` | `?123` 单一入口进入符号页，点击 `@` 正常提交 |
| 8.1 核心输入 | 符号输入后自动返回字母键盘 | **`PASS`** | `NOT TESTED` | 点击 `@` 提交后自动回到 `QWERTY ABC` 字母页 |
| 8.1 核心输入 | 候选词展开（右侧向下箭头） | **`NOT TESTED`** | `NOT TESTED` | 截图确认右侧显示向下展开箭头，未脚本点击展开全屏面板 |
| 8.1 核心输入 | 删除左滑与空格滑动光标移动 | **`NOT TESTED`** | `NOT TESTED` | 未在模拟器专项注入长按/滑动手势测试 |
| 8.1 核心输入 | 双击空格句号 | **`NOT TESTED`** | `NOT TESTED` | 未在模拟器专项测试双击空格上屏句号 |
| **8.2 F051 验证码** | 零短信权限 & 默认关闭 & 设置切换 | **`PASS`** | `NOT TESTED` | 合并 Manifest 与 `dumpsys package` 零 `READ_SMS`/`RECEIVE_SMS`；开关 ON/OFF 无权限弹窗 |
| 8.2 F051 验证码 | 拒绝权限降级 / 不存正文 / 不上传 | **`PASS`（单测+架构）** | `NOT TESTED` | `OtpEditorDetectorTest`、`TransientOtpStoreTest`（120s 失效）与 `VerificationCodePermissionTest` 通过 |
| 8.2 F051 验证码 | 真实短信 User Consent 弹窗、未识别短信与点击插入确认 | **`NOT TESTED`** | `NOT TESTED` | 模拟器无运营商 SIM / GMS 短信推送，未端到端触发系统弹窗 |
| **8.3 F053 通讯录** | 默认关闭 & 首次不主动弹权限框 | **`PASS`** | `NOT TESTED` | 模拟器确认开关默认 `checked="false"`，`ContactSuggestionsTest` 确认 |
| 8.3 F053 通讯录 | 授权开关 & 全拼/小鹤双拼匹配人名（无电话号码、不占首位） | **`PASS`** | `NOT TESTED` | 注入联系人 `欧阳轩`（`ou yang xuan`, `13912345678`），Batch 6a 修复开关刷新，全拼 `ouyangxuan` 与小鹤 `ouyhxr` 均在第 2 位出现 `欧阳轩`、第 1 位 `欧阳选` 不变、无电话号码 |
| 8.3 通讯录 | 撤销权限后正常继续使用双拼 | **`PASS`** | `NOT TESTED` | `pm revoke READ_CONTACTS` 后重开输入 `nihc` -> `你好`，零 `FATAL` |
| 8.3 通讯录 | 系统弹窗手动点拒绝权限 | **`NOT TESTED`** | `NOT TESTED` | 本轮使用 `adb shell pm grant/revoke`，未测系统弹窗点击「拒绝」按钮分支 |
| 8.3 通讯录 | 大型通讯录性能与联系人变更监听刷新 | **`NOT TESTED`** | `NOT TESTED` | 仅单测覆盖索引逻辑，未在设备端灌入数千条联系人实测耗时与变更刷新 |
| **8.4 剪贴板** | 打开关闭不崩溃、最近截图权限流程与面板无 FC | **`PASS`** | `NOT TESTED` | 反复切换键盘/打开剪贴板/点击最近截图「允许」并授权均零 `FATAL EXCEPTION` |
| 8.4 剪贴板 | 图片剪贴板粘贴与 URI 失效降级 | **`NOT TESTED`** | `NOT TESTED` | 未在模拟器向相册注入测试截图并执行图片粘贴及 URI 失效专项验证 |
| **合规/编译** | 全部 Android 仪器测试（`connectedAndroidTest`） | **`NOT TESTED`** | `NOT TESTED` | `androidTest` 中 `ToolbarUiTest.kt`、`InputMethodIntegrationTest.kt` 残留 Batch 3 失效引用导致编译未通过 |
