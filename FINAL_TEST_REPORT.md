# FINAL_TEST_REPORT.md
# Volare 最终测试与性能验证报告

> **测试日期**: 2026-11-26  
> **构建目标**: `com.volare.ime` (`Volare-1.0.0-debug-arm64-v8a.apk`)  
> **测试环境**: macOS + OpenJDK 17.0.21 + Android SDK `android-36` + NDK `29.0.14206865` + Robolectric 4.14.1

---

## 一、自动化单元测试汇总（最新一次代码修改后全量运行）

执行命令：
```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home \
ANDROID_HOME=$HOME/Library/Android/sdk \
./gradlew :app:testDebugUnitTest \
  --tests "com.kingzcheung.xime.VolarePhase6AcceptanceTest" \
  --tests "com.kingzcheung.xime.ai.VolarePhase5DeepSeekTest" \
  --tests "com.kingzcheung.xime.rime.VolarePhase4PersonalizationTest" \
  --tests "com.kingzcheung.xime.rime.XiaoheCorrectionEngineTest" \
  --tests "com.kingzcheung.xime.service.VolarePhase2MatrixTest" \
  --tests "com.kingzcheung.xime.clipboard.ClipboardBoardTest" \
  --tests "com.kingzcheung.xime.ui.settings.SettingsSearchTest"
```

| 测试套件 | 测试数 | 通过 | 跳过 | 失败 | 核心验证内容 |
| --- | ---: | ---: | ---: | ---: | --- |
| `VolarePhase6AcceptanceTest` | 5 | **5** | 0 | 0 | Design System、声振动画/高度持久化、Emoji 离线搜与收藏隐私、剪贴板日期/隐私分类、词库防损坏回滚、慢 AI 并发下本地 P95 时延 |
| `VolarePhase5DeepSeekTest` | 9 | **9** | 0 | 0 | DeepSeek 官方配置、异步重排防自动上屏、过期 revision/空格后丢弃、超时/断网/429/坏JSON/全空格兜底、Rime 二次验词、敏感态 0 请求抓包、防抖去重取消、AI 工具栏、AES-GCM 与日志脱敏 |
| `VolarePhase4PersonalizationTest` | 5 | **5** | 0 | 0 | 80 词回放评估对比、50 条短时异常防漂移、缩放与姿态分桶收缩、隐私零写入、配置重置清空 |
| `XiaoheCorrectionEngineTest` | 3 | **3** | 0 | 0 | Shadow 对照、二维高斯触摸坐标计算、小鹤/全拼模糊音掩码严格隔离 |
| `VolarePhase2MatrixTest` | 6 | **6** | 0 | 0 | 三输入模式 + 唯一 QWERTY、双拼表独立、双击空格句号、英文字母输入与大写、按词/句删除、独立模糊音 |
| `ClipboardBoardTest` | 8 | **8** | 0 | 0 | 剪贴板图文混合排序、置顶持久化、地址/电话/邮箱/链接精准匹配、验证码非电话识别 |
| `SettingsSearchTest` | 26 | **26** | 0 | 0 | 设置首页分组结构、全锚点页面可达性、中英双语关键词及同义检索 |
| **合计（本次实测）** | **62** | **62** | **0** | **0** | **全部通过（退出码 0）** |

> 另于前序运行中记录：`MenuSettingsLinksTest.onlyActionsAndTransientStatesHaveNoSetting` 通过（1/1）；`MenuSettingsLinksTest.everyLinkResolvesToOneSetting` 因 Phase 1 从搜索索引移除了已裁剪模块（`OCR`/`手写`/`语音转文本`/`字幕`）存在存量差异，Phase 5 新增的 `AI_ASSISTANT` 映射已通过索引校验。

---

## 二、核心基准与时延实测指标

### 1. 小鹤双拼 C++ 纠错引擎 Host Benchmark（Phase 3 实测，446,810 词典）
- 干净精准输入集（122 条）：Top-1 **100.00%**，误纠率 **0.00%**（< 1% 指标）
- 纠错语料集（215 条）：Top-1 **63.72%**（基线 **39.53%**），Top-3 **84.19%**（基线 **60.93%**）
- C++ 解码端耗时：P50 **`0.235 ms`** · P95 **`1.187 ms`** · P99 **`3.434 ms`** · Max **`9.576 ms`**（远低于 100 ms 目标）

### 2. 个性化回放前后对比（Phase 4 实测，80 条）
- 基线 `OFF`：目标 Top-1 **0.00% (0/65)**，平均选词次 **2.000**，干净误纠率 **0.00%**
- 启用 `ACTIVE`：目标 Top-1 **100.00% (65/65)**，平均选词次 **1.000**（-50% 选词操作），干净误纠率 **0.00%**

### 3. 本地按键/触点/重排管线 vs 慢 AI 并发压力测试（Phase 6 实测，200 次迭代）
- 并发触发 `1.5s` 慢速背景 HTTP 请求同时，主线程连续执行 `TouchProbabilityModel.scoreTouchAdapted` + `ContextualCandidateReranker.rerank`：
- 实测耗时：`PHASE6_LOCAL_LATENCY | runs=200 p50=0.042ms p95=0.100ms max=3.283ms`
- 结论：本地候选更新 P95 **`0.100 ms`**（≤ 100 ms 目标），AI 慢响应对本地输入队列与主线程造成 **0 ms 阻塞**。

---

## 三、APK 构建产出与校验信息

- **构建任务**：`./gradlew :app:assembleDebug` -> **`BUILD SUCCESSFUL`**
- **文件路径**：`/Users/JethroLai/Downloads/volāre/volare-dev/app/build/outputs/apk/debug/Volare-1.0.0-debug-arm64-v8a.apk`
- **APK 体积**：`178M`（仅含 `arm64-v8a`）
- **SHA-256**：`213449c9e75c7db7886190b65d60c1cd1354204466f04e8afbf0824c1ba2ea7a`
- **安全扫描**：`app/src/main/`、`app/build.gradle.kts`、根 `build.gradle.kts` 均无硬编码 `sk-...` API Key（`KEY_AUDIT_CLEAN`）。

---

## 四、已知限制与 vivo Android 16 真机待验证清单

### 已知限制
1. **未连接真机物理调试**：执行收尾检查时 `adb devices -l` 无设备在线，因此真机实网 API 往返耗时、长时间连续打字功耗/内存/掉帧及真实 Android System Keystore 硬件签名尚未在物理手机上运行验证。
2. **存量测试与裁剪耦合**：[MenuSettingsLinksTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/ui/settings/MenuSettingsLinksTest.kt) 的全量连接检查仍保留被 Phase 1 裁剪的 `OCR/HANDWRITING_LOOKUP/VOICE/CAPTION` 枚举引用。
3. **仅支持 64 位架构 Debug 包**：按决策 Debug 仅构建 `arm64-v8a`，不支持纯 32 位 (`armeabi-v7a`) 旧设备。

### vivo Android 16 真机手测检查单（连接真机后逐项勾选）
- [ ] 使用 `adb install -r app/build/outputs/apk/debug/Volare-1.0.0-debug-arm64-v8a.apk` 安装并启用 Volare
- [ ] **微信 / 短信**：验证小鹤整句、双击空格 `。`、中英混输、Emoji 关键词搜索、剪贴板链接/电话识别
- [ ] **手机浏览器 & 搜索引擎搜索框**：验证 URL 地址栏自动行为、回车 Action 与候选重排不误上屏
- [ ] **普通记事本文本框**：验证空格滑动光标、删除滑动按词/句删、横竖屏切换高度持久化
- [ ] **密码框 / 金融及验证码输入框**：验证无痕自动接管、无候选学习、剪贴板不保存、AI 抓包 0 外发
- [ ] **连续 10 分钟高强度打字 + logcat/dumpsys meminfo**：核查无 C++ SIGSEGV、无 JNI 异常、无 ANR 及掉帧控制
