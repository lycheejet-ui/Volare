# Volare Rime 词典接口与 T9NgramModel 技术验证及统一评分设计（Phase 1.5）

> **阶段定位**：本文档为 Phase 2（`Shuangpin Lattice v2` 与 `XiaoheLexicon` 替换）前的技术架构与接口验证说明。Phase 1.5 **不删除**现有 `XiaoheLexicon`，**不更改**生产 Rime 候选上屏接口，**不修改**生产排序权重。

---

## 一、四类存储层区分与真实数据路径（6.1）

工程中不同来源的词条**并非统一进入 `rime::UserDictionary`**，必须严格区分四类存储层：

| 层级 | 数据来源 | 物理文件 / 运行时形式 | 权重公式与源码依据 | 是否自带上下文 / 语法分 |
|---|---|---|---|---|
| **Layer 1：Rime 编译静态词典** | `8105.dict.yaml`、`base.dict.yaml`、`cyime_terms.dict.yaml` 等 | Rime 部署编译生成的 `.table.bin` + `.prism.bin` | `dict_compiler.cc:257` & `dictionary.cc:274`：`weight = ln(raw_weight) - kS`，其中 `kS = ln(1e8) = 18.420680743952367` | 静态词典本身为无上下文先验权重；运行时在 Rime 内可叠加 octagram / translator 语境修正 |
| **Layer 2：`rime::UserDictionary` / `userdb`** | 用户日常输入学习词条、调频与自造词 | LevelDB / tabledb 用户数据库（运行时可读可写，按 `tick` 推进） | `user_dictionary.cc:770`：`ln(formula_p(commits, tick, dee)) + credibility`（随总击键/选词 `tick` 演化） | 包含局部用户近期选词与上下文关联调频 |
| **Layer 3：`cell_google_pinyin.dict.yaml` 及内置细胞词库** | Google 拼音用户词库导入及 `assets/cell_dictionaries/*.dict.yaml` | `CellDictionaryRime.kt:123-174` 将导入词条写入 `cyime_cells/cell_google_pinyin.dict.yaml`，并 patch `{schema}.custom.yaml` 的 `translator/packs/+` | **关键结论：不进入 `userdb`！** 经 Rime 部署编译为静态 **pack** `.table.bin`，由 `Dictionary::packs()` 加载，公式同 Layer 1（`ln(raw_weight) - kS`，但导入词原始 `raw_weight` 常见为经验常数如 `100`~`50000`，非自然语料归一化频次） | 仅静态权重，无自然语言 N-gram 上下文计数 |
| **Layer 4：`T9NgramModel` (`t9_ngram.lm`)** | 外部可选下载的中文词/字级 Kneser-Ney 模型（`CandidateModelCatalog.kt`：104.6 MB / 202.9 MB） | `CYLM` v2 / v3 只读 `mmap` 二进制文件（`librime-t9/src/t9_ngram_model.cc`） | 修改版 Kneser-Ney 平滑对数概率 `ln P(w)`、`ln P(w\|v)`、`ln P(w\|u,v)`；**当前未内置于 APK 资产中** | 原生提供 1/2/3-gram 上下文条件对数概率与 OOV 逐字回退 `Chain` 分数 |

---

## 二、`Dictionary` / `UserDictionary` 查询接口与生命周期设计（6.2）

参考生产侧现有混合解码实现 `app/src/main/jni/cyime_rime/t9_joint_decoder.cc`（重点 268–292、369–442 行）及 JNI 锁边界 `app/src/main/jni/librime_jni/rime_jni.cc`：

### 2.1 六项关键工程问题解答

1. **查询是否必须发生在 active `Translator` 上下文中？**
   - **是，或通过与 `Engine` 会话寿命绑定的组件获取 `Dictionary*` / `UserDictionary*`。** 在 librime 中，`Memory` / `ScriptTranslator`（通过当前生效 `Engine` 的 `schema` 与 `session`）持有对应的 `dict()`（含主 `Dictionary` 及其挂载的 `packs()`）和 `user_dict()`。直接跳过当前激活 Schema 与 `Translator` 去打开裸文件，会与 `{schema}.custom.yaml` 中的 `translator/packs/+`（包括 `cell_google_pinyin`）、简繁/双拼拼写代数和 `userdb` 实例脱节。

2. **是否必须持有 `rimeLock`？**
   - **必须。** `rime::Dictionary`、`rime::UserDictionary`、`DictEntryIterator`、`UserDictEntryCollector` 与 `Engine` 均非线程安全。`switchSchema()`、细胞词库重新部署、`userdb` 清理或正常输入会话都会销毁或变更底层对象。所有读取 `Dictionary` / `UserDictionary` 的 C++ 原生调用必须在 `RimeEngine` 的 `rimeLock` 临界区内执行。

3. **是否可以缓存 `Dictionary*`、`UserDictionary*` 或 `DictEntry` 指针？**
   - **严禁跨调用缓存上述裸指针。** 当 Rime 执行重新部署、切换方案或词库维护时，`Engine` / `Translator` / `Dictionary` 实例会被销毁重建，`DictEntryIterator` 产出的 `DictEntry` 引用/生命周期亦依附于当次查询上下文与 `rimeLock`。所有待跨按键复用的词汇数据必须在持锁期间拷贝为**纯值结构体**（C++ POD / `std::string` + `double weight` + `uint8_t source`）并在出锁前释放迭代器。

4. **建议的 Phase 2 查询接口设计**
   - 在 C++ 层建立轻量级、与 JNI 会话隔离的只读投影适配器（如 `RimeLexiconSnapshot` / 增量同步缓存）：
     - 在 `rimeLock` 内读取激活 `Translator` 的 `Dictionary::LookupWords(...)`、`packs()`（自动涵盖 `cell_google_pinyin.dict.yaml`）以及 `UserDictionary::Lookup(...)`。
     - 将双拼编码与汉字词条投影为紧凑的“音节串 → 词条条目（文本、来源枚举、`raw_weight` / `userdb_commits`、时间片）”值表。
     - `XiaoheLatticeDecoder` 仅读取这一值拷贝投影与独立只读 `T9NgramModel`，完全不触碰 Rime 裸指针。

5. **用户词典与细胞词库更新后的缓存失效机制**
   - 参考 `t9_joint_decoder.cc` 校验模式，采用**双指纹校验**：
     - **静态词典 + 细胞包（Layer 1 & 3）**：记录 `(schema_id, prism->dict_file_checksum(), packs checksum list)`。只要用户导入 Google 拼音词库并触发部署或切换方案，checksum 变化立即触发全量重投影。
     - **动态用户词典（Layer 2）**：记录 `user_dict->tick()`（及变更窗口标记）。日常选词上屏会推进 `tick`，解码前在 `rimeLock` 内 $O(1)$ 比对 `tick`：若变化则增量补充最近提交词或刷新受影响音节桶，无需全量重建静态 `531k+` 词库。

6. **是否会出现死锁或 Rime 状态不一致？**
   - 若遵循单一锁序与无副作用原则，可避免死锁与状态污染：
     - **禁止递归回调**：C++ 在持有 `rimeLock` 执行词典/纠错查询时，禁止通过 JNI 回调 Kotlin 再申请 `rimeLock` 或读取 UI `InputConnection`。
     - **影子/纠错查询禁止修改 `Context`**：在 `setInput()` 主状态机之外，不得在纠错分支内部私自篡改 `RimeContext` 的 `input` / `composition` 状态，避免 `engineRevision` 漂移。
     - **先检查 `candRev` 再持锁同步词典快照**：严格保持单锁入口（`RimeEngine.mutateLocked` / `tryLocked`）。

---

## 三、`T9NgramModel` 技术原型实测结果（6.3）

通过独立 C++ 原型 `tools/benchmark/validate_rime_ngram_scale.cc` 直接链接生产源码 `app/src/main/jni/librime-t9/src/t9_ngram_model.cc`，并利用 `tools/ime_lab/ngram/ngram_build` 对真实词表（`base.dict.yaml` + `8105.dict.yaml` + `cyime_terms.dict.yaml`，词表总去重 `535,032` 词，`--max-words 60000`）与 `v1.1` 语料（`1,933` 行、`2,508` tokens）生成真实 `CYLM` Format v2（`3,359,284 B`）与 Format v3（`1,684,614 B`）文件进行测试。结果见 `docs/benchmarks/t9_ngram_validation.json`：

| 验证项 | 实测结果 | 工程结论与风险提示 |
|---|---|---|
| **生产 APK 资产状态** | `production_t9_ngram_bundled_in_apk = false` | 真实 `104.6 MB / 202.9 MB` `t9_ngram.lm` 为用户按需下载模型（`CandidateModelCatalog.kt`），Phase 2 **必须允许 `T9NgramModel == nullptr` 降级路径** |
| **v2 / v3 `mmap` 加载与并发** | `v2_words = 60002`, `v3_words = 60002`, `repeated_open_same_ptr = true`, `concurrent_threads_consistent = true` (4 线程 `Chain` 完全一致) | `T9NgramModel::Open(path)` 在进程内以路径为 key 返回只读共享实例，支持多线程并发只读无锁查询 |
| **`ReleaseResidentPages()` 恢复** | `survives_release_resident_pages = true`（释放页前 `sentence_chain_v3 = -10.7393`，释放后相同） | `MADV_DONTNEED` 后 OS 可按需换入只读 `mmap` 页，不影响逻辑正确性，适配低内存回调 |
| **关键陷阱：缺失路径永久负缓存** | `negative_cache_persists_after_file_created = true` | **高风险发现！** 阅读 `t9_ngram_model.cc:40-51` 并经实测证实：首次 `T9NgramModel::Open(path)` 若文件尚不存在，会将 `(path -> nullptr)` 写入全局 `OpenModels()` 缓存且**永不过期**；后续即使用户在线下载完 `t9_ngram.lm`，同进程再次 `Open(path)` 仍返回 `nullptr`！Phase 2 调用 `Open()` 前**必须先做 `stat`/存在性检查**，或为 `OpenModels()` 增加显式淘汰/重加载接口 |
| **已知词 vs OOV 行为** | `word_wanshang_id = 79`, `start_no_bos = -8.78125`, `start_with_bos = -8.49414`, `bigram_jintian_wanshang = -8.97852`; `oov_phrase_id = -1` (`"伏拉雷输入法"` -> `Decompose` 拆为 4 段 -> `oov_chain_score = -18.2783`) | 有前文（如 `BOS`）与无前文会改变条件对数概率；OOV 词由 `Decompose()` 按最长匹配子词/单字切分后再通过 `Chain()` 累计，分值随切分字数线性叠加，绝对值显著更负 |

---

## 四、分数尺度实测对比与重复计权审计（6.4）

### 4.1 四源分值实测对比（摘自 `docs/benchmarks/t9_ngram_validation.json`）

实测统计静态词典原始总权重：
- `base.dict.yaml`：`531,524` 条目，`Z_base = sum(raw_weight) = 3.54827e+09`，`ln(Z_base) - ln(1e8) = +3.56905`
- `8105.dict.yaml`：`8,757` 条目，总原始权重 `1.59732e+09`
- `cyime_terms.dict.yaml`：`1,368` 条目，总原始权重 `1.68406e+06`

代表性样本跨层尺度测量：

| 类别 | 词条 | 原始权重 `w` | Rime 静态词典权重 `ln(w) - kS` | `base` 全局归一化 `ln(w / Z_base)` | `T9NgramModel` `Start` / `Chain` | `UserDB` 模拟 (`commits=1, tick=1000`) |
|---|---|---:|---:|---:|---:|---:|
| 高频单字 | `的` | `7.10628e7` | `-0.3416` | `-3.9107` | `-11.8838` | `N/A` |
| 中频单字 | `把` | `3.70264e6` | `-3.2961` | `-6.8652` | `-11.8838` | `N/A` |
| 高频双字 | `我们` | `3.50017e6` | `-3.3524` | `-6.9214` | `-8.1953` | `N/A` |
| 中频双字 | `问题` | `1.22402e6` | `-4.4030` | `-7.9721` | `-9.1162` | `N/A` |
| 低频双字（硬负例） | `跟手` | `2,509` | `-10.5930` | `-14.1621` | `-11.2822` | `N/A` |
| 三/四字短语 | `输入法` / `越来越好` | `112,517` / `83,989` | `-6.7898` / `-7.0822` | `-10.3589` / `-10.6513` | `-10.5625` / `-10.9062` | `N/A` |
| 用户新词（OOV） | `伏拉雷输入法` | `0`（静态缺失） | `N/A` | `N/A` | `-18.2783` (4-part chain) | `-6.9078` |
| Google 拼音细胞词（高/低） | `云计算集群` / `自定义热词` | `50,000` / `120` | `-7.6009` / `-13.6332` | `-11.1699` / `-17.2022` | `-24.9111` / `-36.7568` | `N/A` |

### 4.2 核心结论：`ln(P_model) ≈ rime_weight - 1.65` 不成立

1. **常量偏移失真**：对于 `"的"`，`rime_dict_weight (-0.3416)` 与全局归一化 `ln(w/Z_base) (-3.9107)` 相差 **`-3.5691`**（由 `ln(Z_base) - ln(1e8)` 决定），与 prototype Kneser-Ney `Start (-11.8838)` 相差更大；`-1.65` 仅在早期局部小词表经验拟合中巧合接近某些双字词，**无法泛化**。
2. **细胞词库（Google 拼音）无概率归一化基础**：导入权重 `120`~`50,000` 直接按 `ln(w) - ln(1e8)` 进入 pack，使得 `"自定义热词"` (`raw_weight=120`) 出现 `-13.6332` 的极低值，而未进词表的 OOV 走 `Decompose + Chain` 更是低至 `-24.91`~`-36.76`；若直接相减 `-1.65` 或混合不同源权重，会把用户热词彻底淹没。
3. **`UserDictionary` 动态尺度随 `tick` 漂移**：`commits=1, tick=1000` 时 `userdb` 输出 `-6.9078`，高于静态词 `"越来越好"` (`-7.0822`)；但当 `tick=100,000` 时同一词权重将降到 `-11.51`。

### 4.3 重复计权（Double Counting）检查与标准化建议

- **当前风险点**：Rime 原生 `ScriptTranslator` 在产出候选时**已融合**静态词频 `weight`、`userdb` 个人频次与（若开启）`octagram`/上下文加权；同时 Kotlin 侧还存在 `ContextualCandidateReranker`。若 Phase 2 纠错路径在 Rime 原生分或已有 N-gram 路径分之上再额外加一次未校准的 `rime_dict_weight + T9Ngram_score`，必然导致**高频短词双倍放大利润、OOV 与用户词被双重打压**。
- **建议的 Phase 2 统一评分标准化方案（本阶段不改生产权重）**：
  1. **分离生成式纠错路径与 Rime 原生打分通道**：在 C++ Lattice v2 内部使用单一自洽的生成式对数似然：
     $$S_{\text{path}} = \lambda_{\text{spatial}} \sum_i \text{LLR}_i + \lambda_{\text{edit}} \cdot \text{EditLogPrior} + \text{LexLMScore}(\text{word}, \text{left\_context})$$
  2. **按来源分层校准 $\text{LexLMScore}$**，绝不盲用固定 `-1.65`：
     - **有 `T9NgramModel` 命中 (`Id >= 0`)**：主使用 `T9NgramModel` 条件对数概率（`LogProb3`/`LogProb`/`Start`），静态 Rime 权重仅作平局微调或长尾补充，**避免同一词频计两遍**。
     - **静态 Rime 词典补全（`T9NgramModel` 缺失或 `Id < 0`）**：采用该静态库实际归一化对数先验 $\ln(w / Z_{\text{dict}}) - \alpha \cdot (\text{char\_len} - 2)$ 或经 Calibration 集拟合的分段单字/多字校准映射。
     - **`UserDictionary` 与 `cell_google_pinyin` 保底校准**：对用户自造词/Google 拼音细胞词设置平滑下界（Floor Prior），使其与同长度中等常见词处于同一概率带（例如按音节命中优先级免受 `Decompose` 逐字连乘惩罚），防止用户显式导入词在误触一两个键后被高频词吞没。
  3. **多音节切分对比时必须保持全序列一致**：同一输入键串的所有竞争切分路径均由同一目标函数汇总（含统一的词数/长度正则与空格/词边界成本），并在 Phase 2 经 `correction_benchmark_v1.1` 的 `calibration` 集标定权重后在 `holdout` 集验证。
