# Volare 3.5.0 JVM 基线对照

当前 3.5.0 完整 JVM 运行记录为 2961 个测试、43 个失败、10 个跳过，失败分布在 17 个测试类。记录来自 `/private/tmp/volare350-jvm-baseline-comparison.json` 和 `/private/tmp/volare350-jvm-full-failures.json`，XML 明细保存在 `/private/tmp/volare350-jvm-full-results`。当前快照提交和本地 `HEAD` 均为 `38155210a1d247e487cda1e1bdebcae49dde2e5f`，工作区包含未提交改动。

3.3.2 基线快照位于 `/var/folders/9z/r26lfktj363f83j254pthxsr0000gn/T/volare-350-1a16u0p8/files`，版本号为 10628，3.5.0 版本号为 10629。基线全套 JVM 测试没有执行。JSON 中的 `baseline_execution` 标记为 `BLOCKED_BY_AUTO_REVIEW`，保留的日志没有给出自动审核拒绝的具体原因。未再次尝试该构建。

我对照快照和当前源码，按三个失败测试本身的源文件扫描逻辑进行了只读复核。以下 3 个失败可确认在 3.3.2 快照中也会触发相同断言。此结论来自对断言输入的静态复算，不代表已运行 3.3.2 基线测试。

| 失败测试 | 快照中的复核结果 |
| --- | --- |
| `SettingsJumpsTest.everyListedJumpResolves` | 两棵树都扫描到 11 个指路标签，唯一未被说明文字用「」引用的标签都是 `触点模型`。基线搜索索引含有该标题。失败落在测试的源码引用检查。 |
| `SettingsSearchTest.everyAnchorExistsOnItsPage` | 对索引锚点和分组名执行测试相同的源码查找后，基线和当前树均缺少同一组 26 个带引号标题。清单与完整运行错误一致。 |
| `TypingStatsEntryTest.smartSectionAlwaysShowsTheTypingStatsSwitch` | 基线 `SettingsMainScreen.kt` 的「智能」区块没有 `TypingStatsSmartRow`，与当前文件内容相同。测试在第一项源码断言处失败。 |

第二项的 26 个标题为「上滑取消」「也显示相册照片」「分体键盘」「动态背景」「右半边也放 G 键」「合并键均匀排布」「图标设置」「图片占用上限」「图片高度」「填满留空处」「按键动效」「显示几张图片」「最近截图」「材质效果」「浅色遮罩」「液态玻璃」「液态玻璃强度」「深色遮罩」「用自己的图片」「背景图片」「轮播图片」「透明度与模糊」「配色方案」「键内炫光」「键缝动效」「长音键」。

其余 40 个失败没有基线运行结果，也没有完成能复现测试行为的逐项源码评估，目前均标为不确定。特别是 Compose、Robolectric 和界面状态相关失败，现有证据不能说明它们在 3.3.2 基线是否同样发生。失败名称和异常文本应以完整运行 JSON 与 XML 为准。

## 失败项聚焦复核

2026-12-15 对 `PersonalInputProfileAndIsolationJvmTest` 的导航失败做了进一步核对。测试源码在 3.3.2 快照中已存在相同的导航断言。它从 `SettingsMainContent` 直接查找「个人输入学习」，但当前和基线的 `SettingsMainScreen.kt` 都只提供一级「个人数据智能」入口，实际二级入口位于 `PersonalAssetsHubScreen.kt`。这两个生产文件在快照与当前树中逐字节相同。由此可确认测试假设与两版页面结构不符，但基线没有运行，不能把这一项记为已实测的基线失败。

为恢复有意义的 UI 覆盖，已将该测试改为沿「设置主页 → 个人数据智能 → 个人输入学习」实际路径导航；测试仍保留 JSON 导出对话框检查，以及原始输入、提交文本和候选文本不出现在语义树中的隐私断言。Hub 是普通 `verticalScroll` 列表，因此测试滚动具体的「个人输入学习」入口。测试还将旧的「采集统计」标题更新为当前「统计与关联采集管理」，并检查持久化状态行仍可见。修订后的个人设置和架构专项共 16 项通过。

当前 43 项中，除前述 3 项源断言可静态确认同样触发，以及这 1 项可静态确认路径错误外，其余 39 项仍缺少基线运行证据。已失败清单没有包含 `LongSentenceSettingsTest`、`LongSentenceSettingsRenderTest`、`LongSentenceSuggestionSafetyTest` 或 `ModelInstallerTest` 的失败记录。这个事实只描述失败清单，不能单独证明 3.5.0 新功能整体无回归。定向输入 Android 测试另有 1 项 `yes` 前二候选断言失败，纠错开关前后 `yes` 均未进入前 40 个返回候选，前 8 项相同。
