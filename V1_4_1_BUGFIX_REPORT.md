# Volare V1.4.1 补充修复与验收报告

- **日期**：2026-11-29
- **版本升级**：`versionCode 10000 -> 10401`，`versionName "1.0.0" -> "1.4.1"`
- **工作分支**：`volare-v1.4`（只读基线 `CyIME-main` 未改动）
- **应用标识**：`com.volare.ime`（Android `minSdk 28` / `targetSdk 35` / `arm64-v8a`）

---

## 一、两个 Bug 的真实根因与修复方案

### Bug 7：选择符号后没有自动返回字母键盘（一次性符号输入）
- **根因**：
  1. 在 [CommonSymbolKeyboardLayout.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/CommonSymbolKeyboardLayout.kt) 与 [KeyboardView.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/keyboard/KeyboardView.kt) 中，符号提交完成后仅调用文本提交管线（[ImeTextCommit.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeTextCommit.kt) 与 [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt)），没有任何提交确认后的自动切回主键盘策略；同时 `ImeKeyRouter.kt` 处理 `@` 等走计算器直出分支的单字符时通过 `service.commitText(it)` 丢弃了 `TextCommitResult` 返回状态。
  2. 此外，若用户在符号面板内点击 `En`/`中` 切换中英文模式，[KeyboardViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/KeyboardViewModel.kt) 的 `AsciiModeChanged` 分支跳过了对 `_savedKbStateBeforePanel` 的同步更新。
- **修复方案**：
  - 新增统一策略 [SymbolAutoReturnPolicy.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/SymbolAutoReturnPolicy.kt)：依据最终确认提交的文本判定——仅当 `commitAccepted == true`、当前处于符号页（`PanelType.COMMON_SYMBOL` / `OverlayRoute.Symbol` / `KeyboardLayoutState.CommonSymbol`）且提交内容非空、非纯数字（`0–9`/`０–９`）、非纯字母时触发自动返回；连续数字与未确认提交保持在当前页。
  - 在 [ImeTextCommit.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeTextCommit.kt) 新增 `maybeAutoReturnFromSymbolPanel(committedText, accepted)`，挂载于 `literalSubmission` 全部屏幕提交确认分支之后，严格保证先确认提交成功、再切回主键盘。
  - 在 [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt) 对 `CommonSymbol` 路由分支（含 `@` 与数字 `0–9`）检查 `commitTextAndPredict(it, isPaste = false).accepted`，随后走同一 `maybeAutoReturnFromSymbolPanel`。
  - 在 [ImeKeyboardCallbacks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyboardCallbacks.kt) 新增 `symbolOrNumberPanelShown` 抑制符号页编码键劫持；在 [KeyboardViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/KeyboardViewModel.kt) 同步面板态切换语言后的 `_savedKbStateBeforePanel` 返回目标。

### Bug 8：剪贴板“最近截图”导致应用 FC（Force Close）
- **根因**：
  1. 在 [AndroidManifest.xml](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/AndroidManifest.xml) 中，V1.3 安装包精简阶段误移除了 [ImageAccessActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ImageAccessActivity.kt) 的 `<activity>` 注册以及最小必要相册读取权限（`READ_MEDIA_IMAGES`、`READ_MEDIA_VISUAL_USER_SELECTED`、`READ_EXTERNAL_STORAGE` `maxSdkVersion="32"`）和分享 `<queries>`；点击设置页或剪贴板“最近截图/允许”触发 `startActivity(Intent(context, ImageAccessActivity::class.java))` 时直接抛出 `ActivityNotFoundException` 主线程崩溃（实机模拟器复现验证）。
  2. 同时补强图片管线防御：增加 `ImageAccessActivity.launch` 安全启动包装、`ClipboardImages.prepare` 离主线程 `inJustDecodeBounds` 图像边界校验、细分 `SecurityException`/`FileNotFoundException`/`IOException`/`IllegalArgumentException`/`IllegalStateException` 异常处理（禁止记录真实 URI 或图片内容）、`ClipboardManager.clipText` 对跨应用混合 `ClipData` 异常隔离，以及 [ClipboardBoardView.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/menubar/ClipboardBoardView.kt) 缩略图 720px + RGB565 降采样与加载失败占位组件。

---

## 二、剪贴板崩溃前后 Logcat 对比

### 修复前（V1.4 APK 在 `Medium_Phone_API_37.0` 模拟器点击「Clipboard → Recent screenshots」实测崩溃栈）
```text
--------- beginning of crash
11-29 00:01:07.118 11186 11186 E AndroidRuntime: FATAL EXCEPTION: main
11-29 00:01:07.118 11186 11186 E AndroidRuntime: Process: com.volare.ime, PID: 11186
11-29 00:01:07.118 11186 11186 E AndroidRuntime: android.content.ActivityNotFoundException: Unable to find explicit activity class {com.volare.ime/com.kingzcheung.xime.clipboard.ImageAccessActivity}; have you declared this activity in your AndroidManifest.xml, or does your intent not match its declared <intent-filter>?
11-29 00:01:07.118 11186 11186 E AndroidRuntime: 	at android.app.Instrumentation.checkStartActivityResult(Instrumentation.java:2452)
11-29 00:01:07.118 11186 11186 E AndroidRuntime: 	at android.app.Instrumentation.execStartActivity(Instrumentation.java:2022)
...
11-29 00:01:07.118 11186 11186 E AndroidRuntime: 	at com.kingzcheung.xime.ui.settings.ClipboardPanelSettingsScreenKt.ClipboardPanelDisplaySettings$lambda$18$6$0(ClipboardPanelSettingsScreen.kt:219)
```

### 修复后（V1.4.1 Debug APK 在同台 `Medium_Phone_API_37.0` 模拟器全流程操作）
```text
adb logcat -d -s AndroidRuntime:E *:S
No AndroidRuntime fatal exceptions.
```
- 撤销相册权限点击「Recent screenshots」正常弹出系统授权对话框（`"Allow Volare to access photos and videos on this device?"` → `"Allow all"`）。
- 剪贴板面板 `"全部"` / `"图片"` 标签页正常加载并降采样显示普通截图（`1080x2400`）与高分辨率截图（`2160x4800`）缩略图；在不支持 `commitContent` 图片的输入框点击截图卡片稳定弹出 `"未能粘贴图片 · 系统粘贴 · 分享图片"` 提示并保持进程存活，反复开关剪贴板 5 次无崩溃。

---

## 三、修改与新增文件清单（共 14 个文件）

1. [build.gradle.kts](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build.gradle.kts)（`versionCode = 10401`，`versionName = "1.4.1"`）
2. [AndroidManifest.xml](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/AndroidManifest.xml)（恢复 `ImageAccessActivity`、相册权限及分享 `<queries>`）
3. 新增：[SymbolAutoReturnPolicy.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/SymbolAutoReturnPolicy.kt)
4. [KeyboardViewModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/viewmodel/KeyboardViewModel.kt)
5. [ImeTextCommit.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeTextCommit.kt)
6. [ImeKeyRouter.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt)
7. [ImeKeyboardCallbacks.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyboardCallbacks.kt)
8. [ImageAccessActivity.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ImageAccessActivity.kt)
9. [ClipboardPanelSettingsScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/ClipboardPanelSettingsScreen.kt)
10. [ClipboardImageAspect.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardImageAspect.kt)
11. [ClipboardImages.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardImages.kt)
12. [ClipboardManager.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/clipboard/ClipboardManager.kt)
13. [ClipboardBoardView.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/menubar/ClipboardBoardView.kt)
14. 新增测试：[VolareV141BugfixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/VolareV141BugfixTest.kt)

---

## 四、Debug APK 产物与单元测试摘要

- **Debug APK 路径**：[Volare-1.4.1-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.4.1-debug-arm64-v8a.apk)
- **文件大小**：`62,919,978 B`（**60.01 MB**）
- **SHA-256**：`79d62b78f7a353bcceee1a8c1b3b829a985a0a4666775826491b599541d1eb1c`
- **单元测试（筛选 12 个核心回归套）**：**`88` 项通过 / `0` 失败 / `0` 跳过**（含 `VolareV141BugfixTest`、`VolareV14FixesTest`、`VolarePhase6AcceptanceTest`、`VolareRemediationWiringTest`、`ClipboardBoardTest`、`InstallIntegrityTest`、`VolareV13DoublePinyinFixTest` 等）。

---

## 五、测试矩阵

### 5.1 符号自动返回测试（Section 4.1 & 2.5）

| 测试项 | 状态 | 实测结果与说明 |
| :--- | :--- | :--- |
| 点击第二页 `@` | **PASS** | 实测提交 `@` 后自动返回小鹤双拼 QWERTY 主键盘（`01_symbol_after_at_returned.png`） |
| 点击第二页 `#`、`+` | **PASS** | 实测连续触发 `?123 → #` 与 `?123 → +` 均提交并自动返回 QWERTY（`EditText == "@#+"`） |
| 点击第三页扩展符号（`\|`、`}`） | **PASS** | 实测 `?123 → =\< → \|` 提交并自动返回 QWERTY（`02_extended_symbol_returned.png`）；`}` 同理 |
| 连续输入多个数字（`1`、`2`、`3`、`0`） | **PASS** | 实测连续点击 `1 2 3 0` 输出 `@#+|1230` 且停留在第二页未误返回（`03_digits_stay_on_panel.png`） |
| 符号提交失败时行为 | **PASS** | `VolareV141BugfixTest` 校验 `commitAccepted = false` 返回 `false`，不切回主键盘 |
| 符号返回后继续中文双拼打字 | **PASS** | 清空后键入 `vsgo` 正常上屏 `中国`；候选态下点 `+` 得 `vs+`，续打 `go` 选词得 `vs+过` |
| 中英文模式下输入符号 | **PASS** | 中文模式输出后回中文主键盘；切英文模式 `?123 → @` 后回英文主键盘，续打得 `@hi` |
| 删除符号（退格键） | **PASS** | `@#+|1230}` 退格正常变为 `@#+|1230` |
| 切换键盘页面（`?123`/`=\<`/`ABC`）与长按/辅助符号 | **PASS** | 页面切换与 `SymbolAutoReturnPolicy` 对常见/成对/扩展符号单测通过；长按滑选实机未逐键操作（走同一 `literalSubmission` 后置钩子） |
| 键盘高度变化 | **NOT TESTED** | 本轮模拟器未在符号页实时拖动调整键盘高度 |

### 5.2 剪贴板截图测试（Section 4.2）

| 测试项 | 状态 | 实测结果与说明 |
| :--- | :--- | :--- |
| 点击设置/剪贴板「最近截图」申请权限不崩溃 | **PASS** | 修复前 `ActivityNotFoundException` FC；修复后正常弹出系统授权弹窗并完成授权，0 Crash |
| 单张截图与大分辨率截图（`1080x2400` & `2160x4800`） | **PASS** | 剪贴板 `"全部"` 与 `"图片"` 标签页正常降采样显示两张截图缩略图（`04_clipboard_recent_screenshots.png`） |
| 无法读取的 URI / 授权失效 / 非图片 URI | **PASS** | `VolareV141BugfixTest` 验证 `SecurityException` 与无效 URI 返回 `null`、`copiedImageSources` 过滤非图片 URI，UI 卡片内置 `"图片不可用"` 占位降级 |
| 混合剪贴板数据 / 多 Item `ClipData` | **PASS** | `VolareV141BugfixTest` 验证 `ClipboardManager.clipText` 跳过抛出 `SecurityException`/`IOException` 的异常 Item 并读取有效文本 |
| 退出及反复打开关闭剪贴板 | **PASS** | 连续打开/关闭剪贴板 5 次无崩溃、Logcat 无 `AndroidRuntime:E` |
| 空剪贴板 / 纯文本剪贴板 | **PASS** | [ClipboardBoardTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/clipboard/ClipboardBoardTest.kt) 覆盖空与纯文本分类；真机多张图片/相册动态增删已测试 2 张同步截图 |
| 图片点击兼容降级（搜索框不支持 `commitContent`） | **PASS** | 点击截图后稳定弹出 `"未能粘贴图片 · 系统粘贴 · 分享图片"` 提示条，未崩溃（`05_clipboard_image_paste_or_fallback.png`） |
| 支持图片 `commitContent` 的第三方聊天应用内直接粘贴 | **NOT TESTED** | 模拟器上仅在设置搜索框完成点击测试与失败回退分支验证，未在支持接收图片 IME 内容的第三方应用中实测直接上屏 |
| 真实 Android 16 物理手机实机验证 | **NOT TESTED** | 本轮全链路在 `Medium_Phone_API_37.0` 模拟器完成验证，未连接物理手机 |

---

## 六、实际运行截图目录

- [01_symbol_after_at_returned.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4_1/01_symbol_after_at_returned.png) — 点击 `@` 提交后自动返回 QWERTY 字母键盘
- [02_extended_symbol_returned.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4_1/02_extended_symbol_returned.png) — 点击第三页扩展符号 `|` 提交后自动返回 QWERTY 字母键盘
- [03_digits_stay_on_panel.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4_1/03_digits_stay_on_panel.png) — 连续点击数字 `1 2 3 0` 保留在数字/符号页
- [04_clipboard_recent_screenshots.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4_1/04_clipboard_recent_screenshots.png) — 剪贴板 `"图片"` 标签页正常显示普通与高分辨率最近截图缩略图
- [05_clipboard_image_paste_or_fallback.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots_v1_4_1/05_clipboard_image_paste_or_fallback.png) — 点击截图后安全提示/降级且进程无崩溃
