# Volare Phase 2A：`XiaoheWordSource` 统一词典抽象与 `T9NgramModel` 桥接技术设计

> **阶段定位**：本文档记录 Phase 2A 已落地的工程架构、生命周期与锁边界设计、四源词汇分值实测尺度与回归分析，以及向 Phase 2B（`Shuangpin Lattice v2`）交接的接口契约。**Phase 2A 严格只读影子评估，不修改生产候选排序。**

---

## 一、架构总览：`XiaoheWordSource` 抽象与双后端实现

为彻底消除 Phase 1 遗留的 3 文件 YAML 独立内存词库（`XiaoheLexicon` 在真机端占约 **74.8 MB** 堆内存、且脱离 `ext.dict.yaml` / `cell_google_pinyin` / 动态 `UserDB`）问题，Phase 2A 在纯 C++17 与 Android Rime 层之间建立了统一抽象：

| 组件 | 头文件 / 实现 | 依赖边界 | 运行角色 |
|---|---|---|---|
| **抽象基类与纯值投影** | [`xiaohe_word_source.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.h) / [`xiaohe_word_source.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.cc) | 仅 C++17 STL 与 [`xiaohe_lattice_decoder.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.h)，**0 Rime 头文件** | 定义 `XiaoheWordSourceKind`、`WordEntryProjection`、官方小鹤双拼编码器 `EncodeSyllableToFlypy` / `EncodePinyinSequenceToFlypy` 与 `HostWordSource` |
| **Android Live Rime 适配器** | [`android_rime_word_source.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.h) / [`android_rime_word_source.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.cc) | Rime `Dictionary` / `UserDictionary` / `Table` / `Service` | 通过 RAII `SessionBindGuard` 挂载当前 Rime 会话的静态词典、细胞词包与用户词库，配合三层有界 LRU 对外提供纯值投影 |
| **可恢复 N-gram 桥接** | [`t9_ngram_model.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.h) / [`t9_ngram_model.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.cc) | `mmap` 只读二进制 `CYLM` v2/v3 | 状态机（`kUninitialized` / `kReady` / `kUnavailable` / `kFailed`）、`FileIdentity` 复用、零系统调用负缓存及显式通知失效 |
| **只读影子语言模型评估器** | [`xiaohe_ngram_shadow.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_ngram_shadow.h) / [`xiaohe_ngram_shadow.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_ngram_shadow.cc) | `T9NgramModel` 只读实例 | 计算 1/2/3-gram 上下文对数概率与 `context_delta_ln`，通过 `NGSHADOW` 只读行回传，**不写入** `DecodedCandidate::total_score` |

### 1.1 来源枚举与纯值投影（`WordEntryProjection`）

[`xiaohe_word_source.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/xiaohe_word_source.h) 严格禁止持有任何 Rime `DictEntry*`、`Table*`、`Dictionary*` 或 `UserDictionary*` 裸指针；所有查询结果在持锁期内拷贝为值结构体：

- `source` (`XiaoheWordSourceKind`)：
  1. `RIME_STATIC_DICT`：主静态词典（如 `rime_ice` 下 `8105` / `base` / `ext` / `others` / `tencent`）。
  2. `RIME_CELL_PACK`：通过 `translator/packs/+` 挂载的用户或 Google 拼音细胞词包（匹配 `user_*` / `*google_pinyin*` / `*cyime_cells*` 命名）。
  3. `RIME_USER_DB`：活跃 schema 的 LevelDB 用户词库（`commit_count > 0`、`remaining_code_length == 0`）。
  4. `HOST_TEST_LEXICON`：macOS 独立宿主测评与 A/B 基准对比后端 `HostWordSource`。
- **同音词去重与归属合并规则**（[`android_rime_word_source.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.cc#L423-L451)）：
  - `RIME_USER_DB`（活跃已提交用户词）拥有最高所有权优先级（保留高分并标记 `is_user_entry = true`）；
  - 同词同时存在于静表与细胞包时，分高者胜出，分数持平（`<= 1e-6`）优先归因到 `RIME_CELL_PACK`。

---

## 二、生命周期、锁边界与双指纹增量缓存失效

### 2.1 `SessionBindGuard` 栈作用域与零指针滞留

在 [`rime_jni.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime_jni/rime_jni.cc) 中，[`RimeEngine`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/RimeEngine.kt) 的 `locked { ... }` 临界区内通过 `SessionBindGuard` 构造瞬时 `rime::Dictionary` 与 `rime::UserDictionary` 句柄；析构函数在离开 JNI 前调用 `UnbindSession()` 将 `bound_dict_` 与 `bound_user_dict_` 清空为 `nullptr`。

### 2.2 关键避坑：`UserDictionary::Load()` 与静默 `tick` 刷新

Phase 2A 开发中核实源码 [`user_dictionary.cc:176`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime/src/rime/dict/user_dictionary.cc#L176) 发现：`UserDictionary::Load()` 会直接触发全局 `T9InvalidateUserDictionary()`。若每次 `SessionBindGuard` 构造都调用 `Load()`，会误杀并清空全局缓存。

Phase 2A 的实现策略为：
1. 仅当 `!handles_->user_dict->loaded()` 时调用 `Load()`；
2. 已加载时调用 `Attach(primary_table, prism)`，再执行零输出探针 `LookupWords(&probe, "\x02", false, 0)` 从 `Db::MetaFetch("/tick")` 同步最新 `tick_`，全程不触发全局缓存失效；
3. 查找用户词时使用精确前缀键 `pinyin_key + " \t"` 避免 `predictive` 扫描污染或全表扫描。

### 2.3 双指纹失效与三层有界 LRU 预算

- **`StaticSignature`**：`(schema_id, primary_name, prism_checksum, primary_table_checksum, pack_checksums)`；任一校验和或激活方案变更立即清空 `static_pack_lru_` 与 `merged_lru_` 并递增 `static_invalidations`。
- **`UserSignature`**：`(user_dict_name, user_dict->tick(), T9UserDictionaryRevision())`；任何 `learn` / `unlearn` / `Forget` / 选词上屏递增 `tick` 或全局 `T9UserDictionaryRevision()` 时，仅刷新 `user_db_lru_` 与 `merged_lru_`，免除静态表重建。
- **有界 LRU 配额**（[`android_rime_word_source.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.h#L207-L209)）：
  - `static_pack_lru_`：`2048` 项 / `384 KB`
  - `user_db_lru_`：`512` 项 / `96 KB`
  - `merged_lru_`：`2048` 项 / `384 KB`
  - 实测全量 `2,030` 样本解码结束后，`AndroidRimeWordSource` 常驻估算内存仅为 **`922,522 B`（~0.88 MB）**，对比 `HostWordSource` **`74,829,708 B`（~71.36 MB）** 降低 **98.77%**（约 **81.1x** 缩减；`500` 次热点轮询场景仅 **`141,547 B`**，约 **528.6x** 缩减）。

---

## 三、`T9NgramModel` 可恢复缓存状态机与跨层失效通知

针对 Phase 1.5 暴露的 `OpenModels()` 缺失路径永久负缓存缺陷（导致热下载 `t9_ngram.lm` 后同进程无法加载），Phase 2A 在 [`t9_ngram_model.h`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.h) 与 [`t9_ngram_model.cc`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/librime-t9/src/t9_ngram_model.cc) 落地了以下机制：

1. **四态生命周期**：`kUninitialized(0)`、`kReady(1)`、`kUnavailable(2)`、`kFailed(3)`。
2. **热路径零系统调用**：负缓存条目（`kUnavailable` / `kFailed`）仍保留在 `OpenModels()`，按键热路径直接命中内存表，**不执行 `stat`/`open` 系统调用**。
3. **文件指纹复用与防串读**：`FileIdentity` 核对 `(dev, ino, size, mtime_sec, mtime_nsec)`；`Open` 失效重载后若底层文件未变则直接复用映射；为 `T9NgramModel` 实例分配单调递增 `instance_id_`，使 `LogProb3` 线程局部 `PairMemo` 在模型实例替换后自动失效。
4. **纯 JVM 解耦通知链**：新增 [`T9ModelCacheBridge.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/T9ModelCacheBridge.kt)，使 [`ModelManager.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/model/ModelManager.kt) 与 [`CandidateModelAssets.kt`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/model/CandidateModelAssets.kt) 在安装、移除或替换模型时同步通知 JNI 执行 `T9NgramModel::Invalidate(path)` 与 `rime::T9InvalidateScriptResolvedResources()`，同时确保纯 JVM 单测不触发 `System.loadLibrary("rime_jni")`。

---

## 四、Calibration 分割集（`N=1,421`）分值尺度观测与 Phase 2B 重要校准发现

数据源自实机运行产出的 [`phase2a_t9_ngram_calibration.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_t9_ngram_calibration.json)（严格仅使用 `calibration` 分割集，`holdout_leakage_count = 0`，测试模型为基于无泄漏语料构建的 `phase2a_test_ngram.lm`，`1,674,878 B`、`60,002` 词）：

| 观测分布（`calibration`, `N=1,421`） | 样本量 | P10 | P50 | P90 | Mean | 工程意义 |
|---|---:|---:|---:|---:|---:|---|
| **`T9Ngram` `unigram_ln` / `no_context_ln`** | 1,421 | `-15.1377` | `-11.3389` | `-9.46582` | `-15.9391` | 无上下文基线尺度；`251` 条 OOV（`17.66%`）经 `Decompose()` 切分，长尾部低至 `-134.284` |
| **`T9Ngram` `context_ln`** | 1,421 | `-11.3125` | `-8.1582` | `-8.02734` | `-13.4707` | 结合左前文后整体上移；Context A `"我今天准备去" -> "机场"` 达 `-0.05176`，Context B `"这件事情需要" -> "解决"` 达 `-0.05176` |
| **`T9Ngram` `context_delta_ln`** | 1,421 | `+0.9570` | `+2.2100` | `+4.1338` | `+2.4684` | 前文条件增益稳定集中在 `+1 ~ +4.1 ln` 区间 |
| **`T9Ngram` 单条评估延迟 (`us`)** | 1,421 | `0` | `0` | `3` | `0.494` | 实机热点查询微秒级开销（max `14 us`） |
| **`StaticDict` `decoder_log_prob`** | 70（全量探针） | `-2.50` | `-2.50` | `-2.50` | `-2.541` | **重要发现：见下文 4.1 节** |

### 4.1 Phase 2B 前置重要发现：静态词表权重饱和现象解释

在 [`phase2a_android_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_android_benchmark.json) 的 2,030 样本基准中，在**未修改** Phase 1 `XiaoheLatticeDecoder` 评分公式与超参数（strict Phase 2A constraint）的前提下，观察到：
- `Opt-In HostWordSource`（3 个 `.dict.yaml` 直接解析 `ln(raw_count) - ln(Z_host)`）：Top-1 `70.34%`、Top-3 `86.06%`。
- `Opt-In AndroidRimeWordSource`（直连 Rime 已编译 `.table.bin`）：Top-1 **`55.67%`**、Top-3 **`80.74%`**，但 `S5_USER_DICT` Top-3 从 `85.83%` 提升至 **`90.00%`**。

结合 [`phase2a_t9_ngram_calibration.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_t9_ngram_calibration.json) 中实测的 `static_dict_decoder_lp`（`min = -3.94102`, `p10/p50/p90/max = -2.50`）与 [`phase2a_word_source_benchmark.json`](file:///Users/JethroLai/agy-test/volāre/volare-dev/docs/benchmarks/phase2a_word_source_benchmark.json) 中的同音词列表（例如 `"shi jian"` 返回 `世间, 事件, 十件, 失检, 始建, 实践`），可直接定位两点成因：
1. **Rime 编译表 `.table.bin` 的权重标度差异导致上限截断**：[`android_rime_word_source.cc:22,57-61`](file:///Users/JethroLai/agy-test/volāre/volare-dev/app/src/main/jni/cyime_rime/android_rime_word_source.cc#L22-L61) 假设 `Table` 条目权重为 `ln(raw) - ln(1e8)` 语义并加上 `-3.941016` 后截断至 `[-18.0, -2.5]`；但实测 Rime 编译后 `.table.bin` 的非负权重字段使得几乎全部常用字词都超过上限并被饱和截断到 `-2.5`，丢失了高频词（如 `"我们"`/`"时间"`）与中低频同音词（如 `"世间"`/`"始建"`）之间的先验概率差。
2. **全量词表候选密度扩大**：`AndroidRimeWordSource` 覆盖完整 `rime_ice`（包含 `ext` 等扩展字词），同音候选项显着增多，在 `decoder_log_prob` 顶部被 `-2.5` 抹平的情况下，更多同音词直接依赖字符串字典序而非词频排序进入 Top-1。

**Phase 2B 修复方向（已明确归属 Phase 2B，Phase 2A 不篡改评分）**：在 Phase 2B 重写 `MapStaticRimeWeightToDecoderLogProb` 的对数归一化映射（避免正权重饱和截断，并保持与 `HostWordSource` 和 `T9NgramModel` 对齐的负对数尺度）同时引入 `T9NgramModel` 条件概率重排，即可在保持 `~0.9 MB` 内存与全词库覆盖优势的前提下大幅拉高 Top-1 准确率。
