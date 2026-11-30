# Volare Phase 1.5：Phase 2 前置验收报告

> **重要结论先行**：
> 1. Phase 0 与 Phase 1 中记录的全部 **`Opt-In ON` 旧 Android 基准数据已正式标注为 `INVALIDATED`（失效）**——经本轮核实，旧测试传入硬编码 `requestRevision = 1L`，自第 2 条样本起与持续递增的 `engineRevision` 失配，导致 `XiaoheCorrectionEngine` 在 Kotlin 侧被 stale revision 短路返回 `null`。
> 2. 修复 Revision 追踪、新增实时 JNI 诊断断言、切换至去除了笛卡尔不自然句式的 `correction_benchmark_v1.1`（`2,030` 样本，`0` 跨集合词元泄漏）并在真机/模拟器重新全量运行后，确认 C++ 解码器按预期触发（`actual_jni_invoked_count = 1001 == expected_jni_call_count`、`stale_rejected_count = 0`），`Opt-In ON` 总体 **Top-1 由 `43.99%` 提升至 `70.34%`**、**Top-3 由 `51.63%` 提升至 `86.06%`**，**Clean False Correction Rate 保持 `0.00%`**。
> 3. **综合建议：有条件进入 Phase 2（Conditional GO）**。允许在遵循本文档第 6 节约束的前提下启动 `Shuangpin Lattice v2` 设计与实现；当前工作区严格保持 `PersonalizationMode = SHADOW_ONLY`、`doublePinyinCorrection = false`，**尚未开始 Phase 2 代码修改**。

---

## 一、Git 状态与仓库身份核实

| 检查项 | 实测结果 |
|---|---|
| **`pwd -P`（工程根 / 父目录）** | `/Users/JethroLai/agy-test/volāre` |
| **`git rev-parse --show-toplevel`** | `/Users/JethroLai/agy-test/volāre/volare-dev` |
| **路径符号链接核实** | `/Users/JethroLai/Downloads/volāre` (`ino=122290432`) 是指向 `/Users/JethroLai/agy-test/volāre` 的符号链接；`/Users/JethroLai/Downloads/volāre/volare-dev` 与 `/Users/JethroLai/agy-test/volāre/volare-dev` 共享同一 inode `122833046` 与相同 Git toplevel，确认为**同一个实际仓库**。 |
| **分支拓扑** | 当前分支 `fix/pre-phase2-validation`，由 Phase 1 `HEAD` `ff51d2b`（分支 `feat/gboard-inspired-correction`）派生；基线 tag `v1.8.0` 保持于 `7fd0697`；Phase 0 提交为 `6538c38`。 |
| **Phase 1.5 分阶段提交** | Commit 1：`b87cf09`（安全内存前文路由）；Commit 2：`33be734`（`v1.1` 语料、Revision 诊断修复与空间模型 8 项校验）；Commit 3：本报告及原型/基线文档提交。未执行 `push`、`reset --hard` 或 `clean -fd`，未修改版本号或创建 `v1.9.0` tag。 |
| **四个 dirty submodule** | `app/src/main/assets/rime`、`app/src/main/jni/librime`、`app/src/main/jni/librime-lua-deps`、`app/src/main/jni/librime-octagram` 均原封不动保留 `m` 状态，未做任何清理或重置。 |

---

## 二、Benchmark Revision 缺陷修复与 `v1.1` 实测结果（第 3 节）

### 2.1 失效声明与修复内容

- **旧基线失效清单**：Phase 0（基于旧版 harness 的 `Opt-In ON` 结果）与 Phase 1（[`phase1_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase1_android_benchmark.json) 中的 `Opt-In ON` 数据）**`INVALIDATED`**，不得再作为对比基线。（注：[`v1.8.0_correction_baseline.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/v1.8.0_correction_baseline.json) 对应纠错关闭态的 `v1.8.0` Rime 原生参考基线。）
- **代码修复**：
  - 在 [`RimeEngine.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt) 中新增 `setInputAndGetComposition(input)`，在单次 `mutateLocked` 有序上下文内完成输入与状态读取并返回真实 `engineRevision`；新增 `XiaoheNativeCallDiag` 与 `decodeXiaoheShadowWithDiag(...)` 追踪 `jniInvoked` 与 `normalReturn`。
  - 在 [`XiaoheCorrectionEngine.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/XiaoheCorrectionEngine.kt) 中新增 `EvaluationWithDiag` 与 `evaluateWithEngineDiag(...)`，记录 `compositionRevision`、`candidateRevision`、`requestRevision` 与 `staleRejected`。
  - 在 [`VolareCorrectionBenchmarkTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/java/com/kingzcheung/xime/rime/VolareCorrectionBenchmarkTest.kt) 中改为使用真实 `comp.engineRevision`、注入清洗后的 `leftContext`、强制断言 `staleRejectedCount == 0`、`actualJniInvokedCount == expectedJniCallCount`、`normalReturnCount == expectedJniCallCount` 及 `actualJniInvokedCount > 1000`。样本级诊断 trace **仅记录 `id/stratum/revision/bool/top1_source` 枚举，不记录用户输入明文**。

### 2.2 模拟器真实测试汇总（`sdk_gphone64_arm64` / `arm64-v8a`，数据集 `v1.1`，`N=2030`）

原始结果见 [`phase1_5_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase1_5_android_benchmark.json)。

| 配置 | Calibration (1421) Top-1 / Top-3 | Held-out (609) Top-1 / Top-3 | Overall (2030) Top-1 / Top-3 | Clean FCR | Native P50 / P95 (ms) | E2E Cand P50 / P95 (ms) | JNI 调用 / 正常返回 / Stale |
|---|---:|---:|---:|---:|---:|---:|---:|
| **`Default OFF`** (纯 Rime Native) | `43.84%` / `51.79%` | `44.33%` / `51.23%` | **`43.99%` / `51.63%`** | `0.00%` | `0.374 / 0.820` | `0.544 / 0.938` | `0 / 0 / 0` |
| **`Opt-In ON`** (Rime + 激活 `XiaoheCorrectionEngine`) | `69.81%` / `85.64%` | `71.59%` / `87.03%` | **`70.34%` / `86.06%`** | `0.00%` | `1.019 / 3.908` | `1.303 / 4.454` | **`1001 / 1001 / 0`** |

> **Schema 全量验证结果**：`intended_top3_count = 2030 / 2030`（`mismatches_not_in_top3_count = 0`），`s1_clean_top1_count = 614 / 620`（注：其余 6 条无错多词短语在 Rime 原生位于 Top-2/Top-3，导致 `clean_top1_drop_rate_pct` 在两种配置下同为 `1.20%`；纠错引起的 `clean_false_correction_rate_pct = 0.00%`）。

### 2.3 Top-1 来源显式归因（`Opt-In ON`, `N=2030`）与分层表现

- **`RIME_NATIVE`（原生直接主导）**：`1,087` 条（含 fast-path 跳过的干净/常规命中样本）
- **`XIAOHE_ENGINE_PROMOTED`（由 `XiaoheCorrectionEngine` C++ 纠错主动提权改写 Top-1）**：`653` 条（全集 Offline Correction Acceptance Precision = `76.93%`；Held-out Precision = `80.26%`）
- **`XIAOHE_ENGINE_SHADOW_MATCH`（触发了 C++ JNI 解码，但首选仍与 Rime Native 一致或维持在参考态）**：`290` 条（`1001` 条触发 JNI 的样本中无一因 stale revision 被丢弃，`fast_path_skipped_count = 1029`）

分 Stratum 与关键 Error Type 实测（Overall）：

| Stratum / 细分错误类 | `Default OFF` Top-1 / Top-3 | `Opt-In ON` Top-1 / Top-3 | 主要归因与现状边界 |
|---|---:|---:|---|
| `S1_CLEAN_XIAOHE` (620) | `99.03%` / `100.00%` | **`99.03%` / `100.00%`** | `clean_word` 与 `hard_negative_clean` 均保持 `100%`，零误纠 |
| `S2_SPATIAL_SUB` (620) | `7.10%` / `27.10%` | **`52.10%` / `93.55%`** | **由 `XiaoheCorrectionEngine` 显著拉升**（边界误触 Top-1 `64.5%~67.1%`，深层替换 Top-3 达 `91.0%~93.5%`） |
| `S3_STRUCTURAL_EDITS` (270) | `5.93%` / `7.78%` | **`30.37%` / `32.59%`** | `extra_neighbor` 达 `97.78%`，但 **`omit_init` = `0.0%`**、`omit_final` = `24.44%`、`swap_intra`/`cross` = `20.0%`/`17.78%`、`extra_repeat` = `22.22%`（Phase 1 静态表解码器已知短板，需 Phase 2 Lattice v2 解决） |
| `S4_MULTI_ERROR` (250) | `2.40%` / `5.20%` | **`75.60%` / `83.60%`** | `multi_sub_extra` 达 `100%`、`multi_sub_swap` 达 `97.59%`，但 **`multi_sub_omit` = `0.0%`** |
| `S5_USER_DICT` (120) | `55.83%` / `63.33%` | **`61.67%` / `85.83%`** | `user_clean` 达 `100%`；`user_sub` Top-3 由 `26.67%` 升至 `71.67%`，Top-1 仅 `23.33%`（受限于 `XiaoheLexicon` 与 Rime userdb 分数/词表孤岛，Phase 2 重点解决） |
| `S6_EN_MIXED` (150) | `97.33%` / `100.00%` | **`97.33%` / `98.00%`** | `english_common` `100%`，`english_brand` `98.90%` / `100%`；`mixed_cn_en` `87.50%` / `87.50%`（注：有 3 条 `mixed_cn_en` 在 `Default OFF` 下 Top-3 为 `100%` 而 `Opt-In ON` 下 Top-3 为 `87.50%`，Phase 2 需加固中英混输白名单保留） |

---

## 三、生产路由 Left Context 安全接入验证（第 4 节）

1. **零同步 Binder IPC 设计**：
   - 新增 [`CorrectionLeftContext.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/CorrectionLeftContext.kt) 仅从内存缓存 `service.predictionManager.lastCommittedText`（在 [`XimeInputMethodService.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/XimeInputMethodService.kt#L2595-L2645) `onStartInput` 时清理，避免跨输入框残留）提取前文，**不在按键纠错热路径调用 `InputConnection.getTextBeforeCursor()`**。（另记录供后续参考：[`ImeKeyRouter.kt:2583`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/service/ImeKeyRouter.kt#L2583) 的“候选点击学习后置路径”中原有 `getTextBeforeCursor(4, 0)`，本次未触及且按键热路径已零 IPC。）
2. **隐私与敏感场景硬拦截**：
   - 接入 `PersonalizationGuard.isOtpOrSensitiveEditor`、`isSecretEditor`、`isInternalEditor`、`IncognitoState` 及 `IME_FLAG_NO_PERSONALIZED_LEARNING` / 密码 / PIN / CVV / OTP 拦截。任一条件命中强制返回 `""`。
3. **Unicode 与中英标点安全截断**：
   - 剔除孤立 UTF-16 代理码元，按码点迭代（避免劈开 CJK Ext-B 如 `"𠮷"` 或 Emoji），遇标点/Emoji 立即截断，保留完整英文单词，中文上文限制为最近 **6 个汉字码点**（总体上限 **16~18 码点**，约 1–2 个有效词语）。
4. **单元测试验证（[`CorrectionLeftContextTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/CorrectionLeftContextTest.kt) 全 5 个 `@Test` 用例覆盖 9 项场景均通过）**：
   - 覆盖：普通中文传递、中英混输不破坏、空上下文、Password、OTP、`IME_FLAG_NO_PERSONALIZED_LEARNING`/Incognito、Internal editor、通过抛出异常的 Mock `InputConnection` 断言 **0 次 Binder IPC**、以及 `clearCommittedText()` 会话切换不残留与 CJK Ext-B/Emoji 边界安全。

---

## 四、Benchmark `v1.1` 数据质量与硬负例审计（第 5 节）

保留原版 [`correction_benchmark_v1.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.jsonl) 与 [`dataset_manifest_v1.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/dataset_manifest_v1.json) 完整不动，在 [`build_correction_benchmark.py`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/build_correction_benchmark.py) 新增自然短语池生成 `v1.1`（[`correction_benchmark_v1.1.jsonl`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl) 与 [`correction_benchmark_v1.1_manifest.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/correction_benchmark_v1.1_manifest.json)）：

- **清除笛卡尔积病句**：全文检索确认 `昨天可以流程`、`昨天理解讨论`、`他们理解分析` 等旧不自然模板命中为 **`0`**；替换一条 `的/得` 歧义句后，所有 `2,030` 条在模拟器实测 **100% 命中 Rime Schema Top-3**。
- **分布与防泄漏核实（来自 `v1.1` Manifest）**：
  - 样本总数：**`2,030`**（`Calibration = 1,421` [70.00%] / `Held-out = 609` [30.00%]）
  - 连通分量：**`1,011`**；跨集合相同词元/英文 stem 重叠 **`cross_split_token_overlap = 0`**
  - 最大连通分量：`grp_0000` 含 **`302` 条（`14.88%`）**；组规模分布：`size_1=727`, `size_2_3=235`, `size_4_6=29`, `size_7_10=7`, `size_11_plus=13`
  - 各层数量与输入长度范围（p50 / p95 / max）：
    - `S1_CLEAN_XIAOHE`: 620（len 4 / 12 / 18）
    - `S2_SPATIAL_SUB`: 620（len 4 / 8 / 16）
    - `S3_STRUCTURAL_EDITS`: 270（len 5 / 12 / 17）
    - `S4_MULTI_ERROR`: 250（len 8 / 9 / 14）
    - `S5_USER_DICT`: 120（len 10 / 12 / 12）
    - `S6_EN_MIXED`: 150（len 6 / 10 / 13；覆盖 `english_brand=91`, `english_common=35`, `mixed_cn_en=24`）
  - 粒度分布（Calibration / Held-out / Overall）：单词 `<=3` 字（865 / 405 / **1270**）、短句 `4-5` 字（473 / 174 / **647**）、长句 `>=6` 字（83 / 30 / **113**）。
- **Hard Negative 专项核查与人工审阅清单**：
  - 已明确纳入 `跟手` (`gfuz`, `base.dict.yaml` weight `2509` vs 竞争词 `分手` `491956`) 与 `增大` (`zgda`, weight `66446` vs `更大` `277988`) 及共 165 条合法低频硬负例、60 条 `USER_DICT_TERMS` 专有名词与领域词。
  - `correction_benchmark_v1.1_manifest.json` 已输出 `human_review_shortlist` 供顾问抽检；**严正声明：本合成语料仅用于回归与误差下界/上限对照，不等价于真实用户手机盲打分布。**

---

## 五、Rime 词典与 `T9NgramModel` 技术原型摘要（第 6 节）

详细架构设计、四存储层源码证明与 `T9NgramModel` 实测表见独立交付件 [`rime_dictionary_access_design.md`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/rime_dictionary_access_design.md) 与 [`t9_ngram_validation.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/t9_ngram_validation.json)。关键核实结论如下：

1. **Google 拼音导入词库存储层实证**：通过 `CellDictionaryRime.kt:123-174` 确认进入 `cyime_cells/cell_google_pinyin.dict.yaml` 与 `{schema}.custom.yaml` 的 **`translator/packs/+`**（编译为静态 pack `.table.bin`），**并非 `UserDictionary`/`userdb`**。
2. **`Dictionary`/`UserDictionary` 访问安全红线**：必须在 `rimeLock` 内通过激活 `Translator` 获取并**只保留值拷贝投影**；使用 `(schema_id, prism->dict_file_checksum(), pack_checksums)` + `user_dict->tick()` 实现快速失效；严禁跨调用缓存 Rime/DictEntry 裸指针，严禁在阴影解码内突变 `Context`。
3. **`T9NgramModel` 关键发现**：未内置在 APK 中（按需下载）；`Open` 在路径缺失时会写入**永久进程级负缓存 `nullptr`**，必须在调用前验真存在性或改造缓存淘汰；`mmap` 多线程并发（4 线程）与 `ReleaseResidentPages()` 均稳定。
4. **分数尺度证伪**：实测 `base.dict.yaml` 归一化偏置 `ln(Z)-ln(1e8) = +3.56905`（且高频词 `"的"` 差 `-11.54`），同时 Google 拼音导入权重与 `UserDB` 随 `tick` 漂移，证明 `ln(P_model) ≈ rime_weight - 1.65` **不能通用**，Phase 2 需采取独立生成式分通道 + 按来源归一化，防止与 Rime 内置频率/语法重复计权。

---

## 六、Phase 1 空间模型 8 项额外校验（第 7 节）

基于 [`SpatialTouchModelPhase1_5ValidationTest.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/keyboard/SpatialTouchModelPhase1_5ValidationTest.kt) 单测实测及代码链路审查，全部保持 **`PersonalizationMode = SHADOW_ONLY`** 与 **`doublePinyinCorrection = false`**：

| # | 校验项 | 校验方式 | 实测结论 / 风险说明 | 状态 |
|---|---|---|---|---|
| **1 & 2** | **Top-K 截断熵 vs 全 26 键熵、是否需要 `residual OTHER`** | JVM 数值实测 (`CALIBRATED_V1`, Top-5) | 中心点击 `H_top5=0.3405 vs H26=0.3212, residual=0.000000`；双键边界 `H_top5=0.9077 vs H26=0.9080, residual=0.000001`；四键交汇 `H_top5=1.2107 vs H26=1.2356, residual=0.003867`；边缘沟槽 outlier `H_top5=0.3886 vs H26=0.3733, residual=0.000034`。四键角截断误差仅 `0.0249 nats` / 尾质量 **`0.39%`**。短期无需强改数据结构，可在 Phase 2 Lattice 加 `OTHER` 垃圾桶兜底异常大幅偏离触点。 | 已验证（代码/数学） |
| **3** | **LLR 与后续空间评分重复计权** | 代码与单测契约检查 | Kotlin `scoreTouch` 输出归一化后 $\text{LLR}_i \le 0$，C++ 解码器仅按单一 `config_.touch_weight` 缩放；Kotlin 回读 `totalScore` 不二次叠加空间分。 | 已验证（无重复计权） |
| **4** | **动态键盘高度下 row classification 稳定性** | 多高度单测 (`keyH ∈ [84, 220] px`) | 基于归一化质心区间 `rel < 1/3, < 2/3` 判定三行及行甜点偏置，在 `84..220 px` 高度缩放下始终稳定命中目标键。 | 已验证（模拟几何） |
| **5** | **`edgeContentPadding` 与真实 Compose 渲染树一致性** | `mapOuterTouchToKeycap` 单测 | 对 `132x140` 外框含左右不等边距 (`24/12`) 严格映射回 `96x140` 键帽内部 `(48, 70)`；Compose 真实手势树真机测量仍为 **`NOT TESTED`**。 | 代码等价已证；真机树 `NOT TESTED` |
| **6** | **`touch sample` 与 `geometry` 生命周期匹配** | `VolareTouchSession` 会话单测 | 按下瞬间即绑定并持久化相对键帽归一化坐标 `relDx, relDy`，后续键盘高度/横竖屏几何变更不会追溯污染历史已采集 sample。 | 已验证 |
| **7** | **`overlapped` 标记竞态检查** | `KeyPressOrder` 单测与源码检查 | 仅在 Android UI 主线程（Compose pointer/touch callback）按序列调用 `begin`/`settleOlderThan`/`end`，测试双指交叉滚压后 `heldCount` 与 `pendingCount` 精准归零；多线程非预期调用仍不推荐（无锁）。物理屏高采样率多指并发 **`NOT TESTED`**。 | 主线程逻辑已证；真机多指驱动 `NOT TESTED` |
| **8** | **不同输入姿态合理性** | `PORTRAIT_TWO_HAND`, `ONE_HAND_LEFT/RIGHT`, `LANDSCAPE` 单测 | 各姿态中心击键首选后验概率均 `> 0.70`。真实用户单手/双手拇指散布分布与曲面屏边缘衰减 **`NOT TESTED`**。 | 合成基准已证；真实人体采样 `NOT TESTED` |

---

## 七、仍存不确定性与是否进入 Phase 2 的建议（第 8 节）

### 7.1 剩余不确定性

1. **物理真机硬件缺失**：本阶段仅完成宿主 C++、JVM/Robolectric 与 `arm64-v8a` Android 模拟器全链路运行；物理手机上的高频真实拇指触点分布、真机 Compose 渲染延迟与发热降频功耗影响 **`NOT TESTED`**。
2. **线上真实 `t9_ngram.lm` 文件未在本地验证**：库内无 `105/203 MB` 下载模型文件；虽通过真实 `ngram_build` 产物验证了 `CYLM v2/v3` 读取与 `mmap` 特性，线上正式词表的具体概率分布还需在实际下载后抽测确认。
3. **Phase 1 解码器的结构错误天花板已明确**：在修完 Revision 缺陷的真实数据下，当前静态 `XiaoheLexicon` 在 `omit_init`（`0%`）和 `multi_sub_omit`（`0%`）以及 `user_sub` Top-1（`23.33%`）与中英混输边界上存在明确局限，**印证了 Phase 2 引入 `Shuangpin Lattice v2` 联合 Rime 词典和真实 N-gram 评分的必要性**。

### 7.2 最终结论：有条件批准进入 Phase 2（Conditional GO）

Phase 1.5 已清除了阻碍 Phase 2 开发的三大盲区（Benchmark `requestRevision` 假阳性测试、热路径 `leftContext=""` 缺失、以及 Rime 四层存储与 `T9NgramModel` 负缓存/分数尺度风险），可信回归基线已经建立。建议**有条件批准开始 Phase 2**，前置约束如下：

1. **必须先于 `XiaoheLexicon` 替换解决 `T9NgramModel::Open()` 缺失文件负缓存缺陷**，并提供无 `t9_ngram.lm` 时的平滑回退。
2. **Phase 2 词典投影严格持 `rimeLock` 读取激活 `Translator`（涵盖 `cell_google_pinyin` pack 与 `userdb`）并做 checksum + `tick` 失效**，绝不缓存 Rime 裸指针。
3. **继续以 `v1.1` Benchmark 的 `Opt-In ON`（`70.34% / 86.06%`, `Clean FCR = 0.00%`）作为真实对比门槛**，重点攻坚 `S3`（缺声/多键/交换）与 `S5`（`user_sub`），并在 `holdout` 集通过后再讨论 `doublePinyinCorrection` 默认开关与真机小规模灰度采集。
