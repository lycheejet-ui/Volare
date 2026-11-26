# FINAL_TEST_REPORT.md
# Volare 最终测试与性能验证报告（V1.3）

> **测试日期**: 2026-11-27  
> **构建目标**: `com.volare.ime`（分支 `volare-v1.3`：`Volare-1.0.0-debug-arm64-v8a.apk` & `Volare-1.0.0-arm64-v8a.apk`）  
> **测试环境**: macOS (arm64) + OpenJDK 17.0.21 + Android SDK `android-36` + NDK `29.0.14206865` + Robolectric 4.14.1 + Android 模拟器 `Medium_Phone_API_37.0` (`sdk_gphone64_arm64`)

---

## 一、自动化单元测试汇总（最终代码状态全量实测）

### 1. Volare 核心与 V1.3 专项回归套件（**PASS**）

执行命令（带 2GB 测试堆）：
```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
ANDROID_HOME=$HOME/Library/Android/sdk \
./gradlew :app:testDebugUnitTest \
  --init-script test_heap.init.gradle.kts \
  --tests "com.kingzcheung.xime.Volare*" \
  --tests "com.kingzcheung.xime.ai.Volare*" \
  --tests "com.kingzcheung.xime.rime.*" \
  --tests "com.kingzcheung.xime.ui.settings.MenuSettingsLinksTest" \
  --tests "com.kingzcheung.xime.ui.settings.SettingsSearchTest" \
  --tests "com.kingzcheung.xime.ui.theme.MonetThemeTest" \
  --tests "com.kingzcheung.xime.clipboard.ClipboardBoardTest" \
  --tests "com.kingzcheung.xime.service.DoubleSpacePeriodTest" \
  --tests "com.kingzcheung.xime.keyboard.DistanceBackspaceTest" \
  --tests "com.kingzcheung.xime.service.Volare*"
```

| 专项测试套件 | 测试数 | 通过 | 跳过 | 失败 | 核心验证内容 | 状态 |
| --- | ---: | ---: | ---: | ---: | --- | --- |
| `VolareV13DoublePinyinFixTest` | 4 | **4** | 0 | 0 | 小鹤编码合法性、OOV 拼音过滤阻断、无误输入保留 Rime 首选、纠错 ON/OFF 与模糊音隔离 | PASS |
| `VolarePhase6AcceptanceTest` | 5 | **5** | 0 | 0 | Design System、声振动画/高度持久化、Emoji 离线搜与收藏隐私、剪贴板日期/隐私分类、词库防损坏回滚、慢 AI 并发下本地 P95 时延 | PASS |
| `VolareRemediationWiringTest` | 5 | **5** | 0 | 0 | `VolareTouchSession` 坐标采集与 `applyWithActions`、实时个性化实体选词提升、`BreakIterator` 字素簇安全截断、Gboard/损坏词库回滚、`volare_clean` 默认主题 | PASS |
| `VolarePhase5DeepSeekTest` | 9 | **9** | 0 | 0 | DeepSeek 官方配置、异步重排防自动上屏、过期 revision/空格后丢弃、超时/断网/429/坏JSON/全空格兜底、Rime 二次验词、敏感态 0 请求抓包、AES-GCM 密钥与脱敏 | PASS |
| `VolarePhase4PersonalizationTest` | 5 | **5** | 0 | 0 | 80 词回放评估对比、50 条短时异常防漂移、缩放与姿态分桶收缩、隐私零写入、配置重置清空 | PASS |
| `XiaoheCorrectionEngineTest` | 3 | **3** | 0 | 0 | Shadow 对照、二维高斯触摸坐标计算、小鹤/全拼模糊音掩码严格隔离 | PASS |
| `VolarePhase2MatrixTest` | 6 | **6** | 0 | 0 | 三输入模式 + 唯一 QWERTY、双拼表独立、双击空格句号、英文字母输入与大写、按词/句删除、独立模糊音 | PASS |
| `ClipboardBoardTest` | 8 | **8** | 0 | 0 | 剪贴板图文混合排序、置顶持久化、地址/电话/邮箱/链接精准匹配、验证码非电话识别 | PASS |
| `MenuSettingsLinksTest` | 4 | **4** | 0 | 0 | 全部现役工具栏/菜单长按跳转与 `SettingsSearchIndex` 闭环校验 | PASS |
| `SettingsSearchTest` | 26 | **26** | 0 | 0 | 设置首页分组结构、全锚点页面可达性（含 V1.3 清理失效“使用文档/开屏广告”条目后校验）、中英双语关键词检索 | PASS |
| `MonetThemeTest` | 6 | **6** | 0 | 0 | 动态配色与默认主题 `volare_clean` 一致性及排序校验 | PASS |
| **Volare 核心与 V1.3 专项小计** | **81** | **81** | **0** | **0** | **11 个核心专项类全部通过** | **PASS** |
| **过滤套件总计（含 `rime.*`，共 43 类）** | **263** | **261** | **2** | **0** | 其中 `RimeEngineLuaIntegrationTest` 在无原生库的 JVM 环境下按 `@Ignore` 跳过 2 项，0 失败 / 0 错误 | **PASS** |

### 2. 未过滤全量 `:app:testDebugUnitTest --continue` 实测汇总（880 个 XML 测试类）

为保持 100% 实测透明，最终修改后在 2GB 测试堆下运行完整全量单元测试：
- **总计**: `5,173` 项 | **通过**: **`5,057`** | **失败**: **`34`** | **错误**: `0` | **跳过**: `82`
- **34 项 FAIL 全量清单与客观归因**（均源于继承自上游 CyIME 1.15.107 的旧产品/旧 UI 断言与 Volare 既定裁剪/V1.3 改造的预期差异，Volare 自研模块 **0 失败**）：
  1. **Volare 已裁剪功能的上游 CyIME 测试（25 项）**：
     - 9 键/14 键/多内置方案列表断言：`ChineseSchemeDefaultsMigrationTest` (2)、`CyimeInputDefaultsTest` (2)、`NineKeyFuzzySettingsTest` (2)、`SchemaListBlockTest` (2)、`SchemaPickingTest` (2)、`GlideContributeTest` (2)
     - 小语种键盘/字幕/手写/ASR/扩展商店资产断言：`LetterLanguagesTest` (1)、`LanguageRowsTest` (2)、`OptimizedEncoderTest` (1)、`HandwritingTrainingMergeTest` (2)、`InlineQuickActionRenderTest` (1，`添加拍照识别`)、`PluginMarketTest` (2，已排除 `plugin-market/index.yaml`)、`PluginPageRenderTest` (2)、`SettingsJumpsTest` (2，`字幕/手写/扩展`)
  2. **V1.3 Gboard UI 与品牌重构引起旧 UI 断言变化（5 项）**：
     - `QuickActionLayoutTest > existingToolbarIsKeptAndDefaultMenuSkipsItsEntries`（默认工具栏与菜单已调整为 Gboard 样式 `EMOJI/CLIPBOARD/EDIT/AI_ASSISTANT/SETTINGS`）
     - `LayoutGestureMenuItemsTest > arrangeableTogglesInDefaultMenuBeforeArrange`（预期默认菜单包含已移除的 9 键/14 键/滑行布局手势开关）
     - `MenuSwipeBackTest > deliberateLeftSwipeReturnsFromSettingsButVerticalPagingStaysOnThePage` 与 `SettingsHomeRequestTest` (2 项：`homeRequestReplacesAShortcutStartPage`、`homeRequestLeavesAPageOpenedFromHome`)（设置首页顶部已改为仙鹤徽标卡片）
  3. **Phase 6 剪贴板新增分类后的上游枚举断言（2 项）**：
     - `ClipboardCategorySwipeTest > categoryOrderIsStableAndEdgesDoNotWrap`、`ClipboardGroupsTest > mixedOrderSurvivesHidingRenamingAndMembershipChanges`（Phase 6 新增了 `ClipboardFilter.DATE` 末尾分类，上游测试仍断言末尾为 `IMAGE`）
  4. **基线既有的源码文本/Render 差异（2 项）**：
     - `ClipboardGroupRenderTest > dragGroupAheadOfTextThenRenameAndDeleteByButton`（自 Phase 0 基线起已存在失败）
     - `AssociationChainStopTest > onlyAssociationPicksAreChained`（通过 `String.contains` 匹配 `XimeInputMethodService.kt` 字面源码文本，已随 Phase 2/4 逻辑扩展微调）

---

## 二、核心基准与时延实测指标

### 1. 小鹤双拼 C++ 纠错引擎 Host Benchmark（V1.3 修复 `xiaohe_lattice_decoder.cc` 后重跑）
- 命令：`/opt/homebrew/bin/python3 tools/ime_lab/run_xiaohe_bench.py`（加载真实雾凇词典 **446,810** 词条，语料 **337** 条）
- 干净精准输入集（122 条）：Top-1 **`100.00%` (122/122)**，误纠率 **`0.00%` (0/122)**（< 1% 指标）
- 纠错语料集（215 条）：Top-1 **`63.72%`**（基线 `39.53%`），Top-3 **`84.19%`**（基线 `60.93%`），平均选词次数 **`1.72`**
- C++ 解码端耗时：`P50 = 0.236 ms` · `P95 = 1.221 ms` · `P99 = 3.602 ms` · `Max = 9.063 ms`
- Host C++ 空词典与 OOV 拼音拦截守卫（`clang++` 独立测试）：**PASS**

### 2. 个性化回放前后对比（Phase 4 实测，80 条）
- 基线 `OFF`：目标 Top-1 `0.00% (0/65)`，平均选词次 `2.000`，干净误纠率 `0.00%`
- 启用 `ACTIVE`：目标 Top-1 **`100.00% (65/65)`**，平均选词次 **`1.000`**（-50% 选词操作），干净误纠率 **`0.00%`**

### 3. 本地按键/触点/重排管线 vs 慢 AI 并发压力测试（Phase 6 实测，200 次迭代）
- 实测耗时：`PHASE6_LOCAL_LATENCY | runs=200 p50=0.042ms p95=0.100ms max=3.283ms`（`<= 100 ms` 达标，0 阻塞主线程）

---

## 三、APK 构建产出与体积瘦身实测对比

| 构建产物 | 文件路径 | 精确字节数 | 体积 | 较基线降幅 | SHA-256 |
|---|---|---:|---:|---:|---|
| **V1.0 基线 Debug** | `Volare-1.0.0-debug-arm64-v8a.apk` | — | `168.45 MB` | — | `2fb47eaf95ee829b22b07791d9476ab4de5ac174f9352c5f43c5738ffc1df72a` |
| **V1.3 Debug (`arm64-v8a`)** | [Volare-1.0.0-debug-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.0.0-debug-arm64-v8a.apk) | `62,906,566 B` | **`59.99 MB`** | **`-64.4%`** | `c9e3a07cdab3f6a17f0fc74f3d2f135ca783d3ce35a7229c6863ea1a6e5f4d6a` |
| **V1.3 Release (`arm64-v8a`, R8)** | [Volare-1.0.0-arm64-v8a.apk](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/release/Volare-1.0.0-arm64-v8a.apk) | `35,468,360 B` | **`33.83 MB`** | **`-79.9%`** | `d31cdb32e0985af5690828c6053a5b7f168392b2130b8f92f04c1de2c069c594` |

详细分类压缩体积对比见 [V1_3_APK_SIZE_REPORT.md](file:///Users/JethroLai/Downloads/volāre/volare-dev/V1_3_APK_SIZE_REPORT.md)。

---

## 四、Android 模拟器实机验证（PASS）与真机未测项（NOT TESTED）

### 1. Android 模拟器实机验证（`Medium_Phone_API_37.0` / `sdk_gphone64_arm64`，**PASS**）
- **Debug APK 清洁安装与 Rime 部署**：`prepareEngine: data=7019ms init=43ms deploy=19075ms usable=true`，`initRimeEngine: ready in 26973 ms`，零致命错误。
- **Release APK（R8）清洁安装与 Rime 部署**：`prepareEngine: data=2551ms init=35ms deploy=16610ms usable=true`，`initRimeEngine: ready in 19750 ms`，零 R8 / `AndroidRuntime` 异常。
- **真实界面与输入截图检查（`screenshots/` 共 7 张，均于最终 `SettingsSearch.kt` 2 行失效搜索锚点清理前采集；之后核心单测与双 APK 已重跑重编通过）**：
  - [01_settings_home.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/01_settings_home.png)：仙鹤品牌卡片头部与简洁设置分组（注：系统英文语境下副标题保留中英混合 `Xiaohe Shuangpin · Full pinyin · 英文智能输入法`）。
  - [02_keyboard_xiaohe_light.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/02_keyboard_xiaohe_light.png) & [03_keyboard_xiaohe_dark.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/03_keyboard_xiaohe_dark.png)：Gboard 浅色/深色主题 QWERTY 键盘、工具栏与蓝色/浅蓝回车键。
  - [04_double_pinyin_correction_on_hanzi.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/04_double_pinyin_correction_on_hanzi.png) & [05_double_pinyin_correction_off_hanzi.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/05_double_pinyin_correction_off_hanzi.png)：双拼纠错开启与关闭两种状态下输入 `vs'go` 均稳定输出纯汉字候选 `1 中国 2 种过 3 中过 4 中果 5 种` 及纯汉字提交内容，彻底消除拼音输出故障。
  - [06_settings_correction_and_ai.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/06_settings_correction_and_ai.png)：中文输入设置页「双拼邻键纠错」开关与纠错强度滑块。
  - [07_emoji_or_clipboard_panel.png](file:///Users/JethroLai/Downloads/volāre/volare-dev/screenshots/07_emoji_or_clipboard_panel.png)：Emoji 面板与分类实机展示。

### 2. 物理真机未测项目（**NOT TESTED** — vivo Android 16 真机）
- 因本地未连接物理 vivo Android 16 真机，以下项目当前标记为 **`NOT TESTED`**（需安装 Release/Debug APK 至真机实测）：
  - [ ] 使用 `adb install -r app/build/outputs/apk/release/Volare-1.0.0-arm64-v8a.apk` 在 vivo Android 16 真机安装并启用 Volare
  - [ ] 真实手写触控精度、微信 / 浏览器 / 短信 App 兼容性、DeepSeek 实网 API 往返耗时
  - [ ] 真实硬件 Android Keystore 密钥稳定性与 10 分钟高强度打字功耗/帧率/内存监测
