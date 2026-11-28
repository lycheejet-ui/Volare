# Volare V1.4 修复与真机/模拟器验收报告

- **日期**：2026-11-28
- **工作分支**：`volare-v1.4`（基于 `volare-v1.3`）
- **基线仓库**：`/Users/JethroLai/Downloads/volāre/CyIME-main`（只读基线，未作任何修改）
- **应用标识**：`com.volare.ime`（Android `minSdk 28` / `arm64-v8a` / QWERTY + 全拼 + 小鹤双拼 + 英文）

---

## 一、六项核心问题根因与修复总结

| 编号 | 优先级 | 问题描述 | 根因定位 | 修复方案 |
| :--- | :--- | :--- | :--- | :--- |
| **Bug 1 & Bug 3** | P0 | 应用内出现 CyIME 非官方安装包弹窗及后台 Toast 警告 | `MainActivity.kt` 启动时调用 `InstallIntegrityWarning()` 弹出“非官方安装包”对话框；`XimeInputMethodService.kt` 后台协程调用 `InstallIntegrity.check(...)` 并弹出 Toast `"CyIME 不是官方安装包..."`；相关文案残留于 `assets/i18n/en.tsv` | 移除 `MainActivity.kt` 中 `InstallIntegrityWarning()` 调用及 `XimeInputMethodService.kt` 中 `InstallIntegrity` Toast 协程；将 `InstallIntegrity.check()` 收敛为返回 `Result.SKIPPED`（保留纯函数 `classify()` 兼容现有单元测试）、`InstallIntegrityWarning()` 改为 no-op，并清理 `en.tsv` 中 3 条非官方安装包提示；保留 `AppUpdater` 与系统自带 IME 安全提示 |
| **Bug 2** | P0 | 未设为默认输入法或引导启用时仍提示“CyIME” | `KeyboardSettingsScaffold.kt`、`SettingsMainScreen.kt`、`DocumentOcrActivity.kt`、`SetupWizardScreen.kt` 等多处 UI 文案及英文翻译仍硬编码 `"选择 CyIME"` / `"启用 CyIME"` / `"CyIME"` | 全面统一用户可见品牌为 `Volare`：更新按钮与导航提示为 `"启用 Volare"` / `"选择 Volare"`，在 `SettingsMainScreen.kt` 增加显著的 Volare 启用引导卡片（含“打开输入法设置”和“选择输入法”快捷按钮），同步清理活动 UI/日志中的残留 `CyIME` 字样并补充 `en.tsv` 对应译文；包名、JNI 符号与内部包路径保持不变 |
| **Bug 5** | P1 | 拼音预编辑栏偶发显示 `extra_mid:n` 等异常字符串 | C++ 层 `xiaohe_lattice_decoder.cc:863` 为内部编辑操作生成诊断标签（如 `"extra_mid:" + k1`）并写入 `editTags`；`XiaoheCorrectionEngine.kt:270` 将 `c.editTags` 直接赋值给 `RimeCandidate.correction`；`ImeSessionController.kt:342,555` 将其收集进 `LocalPreeditLineCorrections`，`CandidateBar.kt:1331` (`preeditLineLabel`) 调用 `CorrectionMarks.doublePinyinFull` 时将不含 `=` 的 token 当成 `Keep` 原样拼接渲染在预编辑栏 | **数据层根本修复**：在 `XiaoheCorrectionEngine.kt` 保持小鹤格点候选 `RimeCandidate.correction = ""`（`c.editTags` 仅保留在 `AppliedCandidates.correctedTags` 内部遥测）；同时在 `CorrectionMarks.kt` 新增严格语法校验 `isValidMarks(marks)`（匹配 `^[a-zA-Z'üÜ]+(=[a-zA-Z'üÜ]+)?$`），对 `ImeSessionController.kt` 与 `CandidateBar.kt` 全链路加以兜底保护 |
| **Bug 4** | P1 | 候选栏最右侧为取消输入 `X` 按钮而非展开箭头 | `SettingsPreferences.kt` `candidateRightKey()` / `isCandidateCloseOnRight()` 与 `CandidateBar.kt` 右侧保留了 `Icons.Default.Close` 关闭按钮逻辑 | `SettingsPreferences.kt` 固定右侧为展开能力（`isCandidateCloseOnRight()` 恒返回 `false`，`candidateRightKey()` 恒返回 `EXPAND`）；`CandidateBar.kt` 移除右侧关闭按钮分支，在中文候选、联想候选与展开面板右上角统一渲染 `CandidateExpansionButton`（`▼` 展开全部候选页，`▲` 原位收起而不误提交或清空已输入序列） |
| **Bug 6** | P1 | QWERTY 逗号左侧存在重复符号/数字切换键 | `KeyboardLayout.kt` 底部左侧通过双按钮循环并排放置 `!@#` 与 `123` 两个模式切换键，且数字页与符号页切换位置不统一 | 将 `KeyboardLayout.kt` 底部左侧合并为单一 `?123` 切换键（释放 `0.9f` 宽度归还空格键，同步更新 `SplitKeyboardGeometry.spaceSplit`），并重构 `CommonSymbolKeyboardLayout.kt` 横竖屏布局为统一 **Page 2（数字 + 常用符号，`=\<` 切换）** 与 **Page 3（扩展符号 `\ | < > [ ] { } ^ _ ~` 等，`ABC` 返回）**，三页切换键始终固定在左下角同一物理键位 |

---

## 二、修改文件清单（`volare-v1.4`）

### 新增与修改源码 / 测试文件（共 22 个）
1. [MainActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/MainActivity.kt)
2. [XimeInputMethodService.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt)
3. [InstallIntegrity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/security/InstallIntegrity.kt)
4. [InstallIntegrityWarning.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/security/InstallIntegrityWarning.kt)
5. [en.tsv](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/assets/i18n/en.tsv)
6. [KeyboardSettingsScaffold.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/KeyboardSettingsScaffold.kt)
7. [SettingsMainScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SettingsMainScreen.kt)
8. [DocumentOcrActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ocr/DocumentOcrActivity.kt)
9. [SetupWizardScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SetupWizardScreen.kt)
10. [ReleaseNotesScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/ReleaseNotesScreen.kt)
11. [VerificationCodeSettings.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/VerificationCodeSettings.kt)
12. [TypingStatsShare.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/TypingStatsShare.kt)
13. [ThemePreviewSheet.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/ThemePreviewSheet.kt)
14. [SettingsComponents.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SettingsComponents.kt)
15. [XiaoheCorrectionEngine.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt)
16. [CorrectionMarks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/CorrectionMarks.kt)
17. [ImeSessionController.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeSessionController.kt)
18. [SettingsPreferences.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/settings/SettingsPreferences.kt)
19. [CandidateBar.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CandidateBar.kt)
20. [KeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardLayout.kt)
21. [CommonSymbolKeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CommonSymbolKeyboardLayout.kt)
22. 新增测试：[VolareV14FixesTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/VolareV14FixesTest.kt)

---

## 三、APK 构建产物与校验信息

| 构建变体 | 文件路径 | 文件大小 | SHA-256 |
| :--- | :--- | :--- | :--- |
| **Debug (`arm64-v8a`)** | [Volare-1.0.0-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.0.0-debug-arm64-v8a.apk) | `63,915,535 B` (**60.95 MB**) | `784d5c858c03d8703137644d7517e3393ee786c33b60bbe23b121ad1ec3b480c` |
| **Release (`arm64-v8a`)** | [Volare-1.0.0-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/release/Volare-1.0.0-arm64-v8a.apk) | `35,470,180 B` (**33.83 MB**) | `792b84aa44b66bb985b10e054848ebe78cbba26704366c48af1fa052baf35afe` |

---

## 四、自动化单元测试结果

最后一次代码修改后执行回归测试套件（`45` 个测试类筛选运行）：
- **总计**：`272` 项 — **`270` 通过、`0` 失败、`2` 跳过**（`RimeEngineLuaIntegrationTest`，因宿主 JVM 无原生 `.so` 跳过）。
- 重点覆盖测试套：
  - `VolareV14FixesTest`：`4/4 PASS`
  - `VolareV13DoublePinyinFixTest`：`4/4 PASS`
  - `VolarePhase6AcceptanceTest`：`5/5 PASS`
  - `VolareRemediationWiringTest`：`5/5 PASS`
  - `VolarePhase5DeepSeekTest`：`9/9 PASS`
  - `VolarePhase4PersonalizationTest`：`5/5 PASS`
  - `XiaoheCorrectionEngineTest`：`3/3 PASS`
  - `VolarePhase2MatrixTest`：`6/6 PASS`
  - `InstallIntegrityTest`：`5/5 PASS`
  - `ClipboardBoardTest`：`8/8 PASS`
  - `MenuSettingsLinksTest`：`4/4 PASS`
  - `SettingsSearchTest`：`26/26 PASS`
  - `MonetThemeTest`：`6/6 PASS`

---

## 五、功能验收清单（Section 5.3）

> 验证环境：`Medium_Phone_API_37.0`（Android 模拟器 `emulator-5554`，安装 `Volare-1.0.0-debug-arm64-v8a.apk` 及冷启动测试 Release APK，屏幕 `1080x2400`）。真机硬件相关项目严格标为 `NOT TESTED`。

| # | 测试项 | 状态 | 验证证据与说明 |
| :--- | :--- | :--- | :--- |
| 1 | 应用首次/冷启动无 CyIME 非官方弹窗 | **PASS** | 冷启动及强杀重启后 UI 与日志无任何“非官方安装包”/CyIME 警告；详见 `01_first_launch.png` |
| 2 | 后台 IME 服务初始化无 CyIME Toast 警告 | **PASS** | `am force-stop com.volare.ime` + 冷启动后 `uiautomator` 文本与 `logcat` 均无 CyIME Toast 告警与崩溃 |
| 3 | 系统“启用输入法”列表品牌显示 | **PASS** | `ime list -a` 返回 `nonLocalizedLabel=Volare`，系统设置“Keyboard apps”显示 `Volare` 鹤图标；旧 `com.volare.ime.ai` 已卸载 |
| 4 | 未设默认输入法时引导选择 Volare | **PASS** | 未激活 Volare 时主设置展示 `"Select Volare"` 与 `"Enable Volare"` 引导卡片（含 `"Open IME Settings"` / `"Select Input Method"`），无 CyIME 字样；见 `02_select_ime_prompt.png` |
| 5 | 全拼中文正常输入与上屏 | **PASS** | 全拼键入 `zhong` 显示候选 `1 中 2 种 ...` 与 `zhong` 气泡；键入 `nihao` 显示 `ni'hao` 与 `1 你好`；点击候选 `中` 成功上屏至 `EditText`；见 `06` / `08` |
| 6 | 小鹤双拼（含双拼邻键纠错开启）汉字输出 | **PASS** | 切换 `Xiaohe Shuangpin` 并开启 `"Shuangpin neighbor-key correction"` 后，键入 `vsgo` 输出 `1 中国` 并成功上屏（`EditText == "中国"`）；见 `09_double_pinyin_normal.png` |
| 7 | 预编辑栏无 `extra_mid:n` 等异常诊断标签 | **PASS** | 正常输入 `zhong`/`nihao`/`vsgo` 及合成触达 C++ `extra_mid:n` 分支的 `nihnc`（上屏 `你教材`，预编辑气泡 `ni'hn'c`）均未向预编辑栏泄漏内部 tag，无崩溃 |
| 8 | 候选栏右端展开 `▼` 与收起 `▲` 交互 | **PASS** | 右端为 `▼` 按钮（无 `X`），点击展开完整 `CandidatePage` 网格与音节侧栏并切换为 `▲`；再次点击 `▲` 平滑收起且不提交或取消当前输入 `zhong`；见 `06` / `07` |
| 9 | 字母键盘底部左下角合并为单一切换键 | **PASS** | QWERTY 逗号左侧仅保留单一 `?123` 切换键，无重复 `!@#`/`123` 双键；见 `03_qwerty_letters.png` |
| 10 | 数字与常用符号统一页（Page 2） | **PASS** | 点击 `?123` 进入 Page 2，顶部含 `1–0`，常规常用符号与底部左下固定 `=\<` 键正常渲染，实测数字 `0` 正常上屏；见 `04_numbers_common_symbols.png` |
| 11 | 扩展符号统一页（Page 3） | **PASS** | 点击 `=\<` 进入 Page 3（`~ \` | ^ _ = × ÷ ± °`、`\\ [ ] { } < > — …` 等），实测连续键入 `0~|^_{}` 与 `123+?\[<>` 准确写入输入框；见 `05_extended_symbols.png` |
| 12 | 从符号页一键返回 QWERTY 字母键盘 | **PASS** | Page 3 左下角同一固定物理位置展示 `ABC` 键，点击即切回中文 QWERTY 主键盘 |
| 13 | 英文输入与基础功能键（空格/双空格句号/退格/回车） | **PASS** | 地球键切换 Volare `英文` 模式，键入 `hello` + 双击空格上屏 `"hello. "`，退格后为 `"hello."`，回车正常工作 |
| 14 | 系统输入法切换（Volare <-> Gboard） | **PASS** | `ime set` 在 `com.google.android.inputmethod.latin/.LatinIME` 与 `com.volare.ime/.service.XimeInputMethodService` 之间往返切换成功 |
| 15 | 模拟器进程冷重启无 CyIME 残留提示 | **PASS** | `am force-stop com.volare.ime` + 冷启动等待 2.5s，`uiautomator dump` 返回 `cyime hits: []` |
| 16 | 真实 Android 16 物理真机安装与设备整机重启验证 | **NOT TESTED** | 本环境仅在 `Medium_Phone_API_37.0` 模拟器完成实机安装与界面/交互验证，未执行物理手机整机重启 |

---

## 六、模拟器验证截图目录

- [01_first_launch.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/01_first_launch.png) — 冷启动首页与引导（无 CyIME 弹窗）
- [02_select_ime_prompt.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/02_select_ime_prompt.png) — 未选中 Volare 时的启用/切换提示卡片
- [03_qwerty_letters.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/03_qwerty_letters.png) — 中文 QWERTY 主键盘（底部单一 `?123` 切换键）
- [04_numbers_common_symbols.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/04_numbers_common_symbols.png) — 统一数字与常用符号页（左下 `=\<`）
- [05_extended_symbols.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/05_extended_symbols.png) — 扩展符号页（左下 `ABC` 返回键）
- [06_candidate_bar_default.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/06_candidate_bar_default.png) — 默认候选栏与右端 `▼` 展开按钮
- [07_candidate_bar_expanded.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/07_candidate_bar_expanded.png) — 候选栏展开态（完整候选网格、音节过滤栏与右端 `▲` 收起按钮）
- [08_preedit_normal.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/08_preedit_normal.png) — 全拼正常预编辑与候选栏（无 `extra_mid:n`）
- [09_double_pinyin_normal.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4/09_double_pinyin_normal.png) — 小鹤双拼开启邻键纠错后正常预编辑 `vs'go` 与 `1 中国` 候选
