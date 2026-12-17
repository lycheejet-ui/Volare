# Volare 3.7.6 交付与验证报告

## 1. 版本与 APK

| 项目 | 结果 |
|---|---|
| 版本 | 3.7.6，versionCode 10637 |
| 分支 | `feat/volare-2.0.0-personal-input-learning` |
| 代码提交 | `d95bf50` `release(volare): land 3.6.0-3.7.6 changes and ship 3.7.6` |
| 发布标签 | `v3.7.6`（附注标签，指向包含本文档的发布提交） |
| APK | `app/build/outputs/apk/release/Volare-3.7.6-arm64-v8a.apk` |
| APK 归档 | `../apk-backups/v3.7.6/Volare-3.7.6-arm64-v8a.apk` |
| 大小 | 32,076,457 bytes（约 30.6 MiB） |
| SHA-256 | `299ba91186b75409d37ed18048cbd94305b780efcf02441ff3848ac1ca6383da` |
| 包名与 ABI | `com.volare.ime`，`arm64-v8a` |
| 构建标识 | `BuildConfig.GIT_HASH = d95bf50`（由代码提交构建） |
| 签名 | `apksigner verify` 通过（v1/v2）；本机 Android Debug 证书 SHA-256 `d14756d93580a4c2156e23473087f610ecb02aac41fb4d1ca08af3c621325a9d` |

本机没有生产签名 keystore，Release 通过 `-PallowDebugSignedRelease=true` 使用 Android Debug 证书签名；该 APK 可用于本机/模拟器覆盖安装验证，不作为正式分发签名包。

## 2. 3.7.6 变更摘要

- **默认输入法启动引导**：新增 `DefaultImeGuideScreen`，启动 Volare 时用 `isCyimeSelected` 检测是否已为系统默认输入法；未设置时只显示「启用输入法」「选择输入法」，成为默认后自动进入设置首页；已是默认输入法时不显示任何引导。设置首页移除「配置选择」入口及头部/条件提示卡，收敛为输入 / 外观 / 智能 / 系统四组。
- **移除空格上屏联想候选与联想模式设置**：删除 `space_commit_association`、`association_single_mode` 偏好与 `DeviceDefaults` 写入；`ImeKeyRouter` 空格恢复普通空格/双击句号；联想点选固定为单次联想（`allowPrediction=false`），并清理失效的连续联想链路（`chained`、`continuesAssociationChain`、`ASSOCIATION_CHAIN_MIN_SCORE`、`suppressNextPredictionOnce` 等）。
- **移除无痕模式（手动无痕）**：删除设置页开关、键盘工具栏/菜单 `ToolbarButton.INCOGNITO` 与确认弹窗、`QuickToggleStates.incognito`、`MenuSettingsLinks`、`incognito_mode` 偏好与版本迁移、`IncognitoState.manual`、`InputPrivacy.loadManual/setManual`、剪贴板手动无痕提示与监听、`DevLearningReceiver` 的 `op=incognito`、相关文案与翻译条目；保留 `IncognitoState.active = sensitiveEditor || clipboardSearch` 对密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING` 和剪贴板搜索的保护。原「无痕」分组改名「学习与词序」。
- **智能标点预测加强**：`ContextualPunctuationPredictor` 只预测问号（？/?）与感叹号（！/!），不再预测逗号、句号、波浪号及英文 `.`/`,`；补全「啊、吗、嘛、呢、去哪儿、怎么办、卧槽」等语气词与常见疑问/感叹表达，新增反问感叹结构与非疑问固定说法剔除（哪怕/没什么/天哪/什么都行/不怎么/多少有点等）；组合态标点锚点候选由前 2 个扩展到前 5 个（非首候选要求 ≥2 字）。
- **符号输入保持状态**：`SymbolAutoReturnPolicy` 对 `.`、`:`、`-`、`/`（含全角 `．` `：` `－` `／`）返回不自动返回；`SymbolKeyboardLayout` 开启「选完符号自动返回」时也不立即返回，便于连续输入 `1.5`、`18:30`、`1-6`、`3/4` 等数字内容；其他符号与数字键逻辑不变。
- **快打上沿抖动修复**：`ExclusiveKeyGesture` 在手指从键上沿向上抖进上一排、但仍在本键列上方时不再把手势交给上一排按键，恢复 `FastRepeatedTapTest` 覆盖的原有出字行为。
- **测试修复**：更新 3.7.2–3.7.5 删除功能遗留的过期断言（`FeedbackManagerTest`、`SettingsSearchTest` 等），修正移除 `chained` 参数后 8 个测试类的 `commitTextAndPredict` Mockito 桩。

## 3. 构建与测试

| 检查 | 结果 |
|---|---|
| 定向 JVM 单测 | `ContextualPunctuationPredictorTest` 9 项、`VolareV160FixesTest` 5 项、`SymbolSelectionFeedbackTest` 3 项、`FeedbackManagerTest`、`FastRepeatedTapTest`、`SettingsSearchTest` 等通过 |
| 全量 JVM 回归 | 2,714 项通过、0 失败、10 跳过（`-I /tmp/volare-test-heap.init.gradle`，3 GB 测试堆） |
| Kotlin 编译 | `:app:compileDebugKotlin`、`:app:compileDebugUnitTestKotlin`、`:app:compileDebugAndroidTestKotlin` 通过 |
| Release 与 R8 | `./gradlew :app:assembleRelease -PallowDebugSignedRelease=true --offline --console=plain` 成功 |
| APK 校验 | `aapt2 dump badging`：`com.volare.ime` / 3.7.6 / 10637 / `arm64-v8a`；`apksigner verify --print-certs` 通过；`BuildConfig.GIT_HASH=d95bf50` |
| 性能基准 | 未执行 |
| 设备验收 | 未在模拟器或真机安装，`PENDING` |

## 4. Git 仓库与版本管理

- 代码提交 `d95bf50`：427 个文件，包含 3.6.0–3.7.5 累积在工作区的改动与 3.7.6 修改（源码、资源、测试、构建脚本、JNI 源码、字体等）；不含受保护子模块与文档。
- 研究提交：`research/volare-intelligence/` 离线研究工程。
- 文档提交：`CHANGELOG.md`、`AGENT_HANDOFF.md`、`AGENTS.md`、`README*.md`、`VOLARE_USER_GUIDE.md`、`docs/DEVELOPMENT_GIT_WORKFLOW.md`、基准与截图、`VOLARE_3_3_2_RELEASE_REPORT.md`、`VOLARE_3_6_0_RELEASE_REPORT.md` 与本报告。
- 发布标签：`v3.7.6`（附注标签），与 `../apk-backups/v3.7.6/` 备份一一对应。
- 受保护子模块（`app/src/main/assets/rime`、`app/src/main/jni/librime`、`librime-lua-deps`、`librime-octagram`）保持构建补丁产生的 `m` 状态，未暂存、未提交。
- `origin` push 保持 `DISABLED`，未执行任何推送；工作区除上述子模块 `m` 标记外干净。

## 5. 数据安全与遗留事项

- 未修改受保护子模块内容，未提交任何个人档案、密钥、APK 或构建产物（均位于 `.gitignore` 覆盖范围）。
- 全量 JVM 回归全绿，但本轮未在模拟器/真机执行 UI 与输入回归；vivo Android 16 真机验收（P-01/P-02/P-03）仍为 `PENDING`。
- 生产签名 Keystore 仍未找到；如需正式分发签名包，需配置 `app/keystore.properties` 后重新构建并重新归档。
