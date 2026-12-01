# Volare Phase 3 Architecture Readiness Review

> **评审性质**：本评审依据 Phase 2E 闭环数据与生命周期整改结果撰写，仅作为 Phase 3 架构准入设计输入。**Phase 2E 未实现任何生产候选重排，未开启任何生产开关；本评审亦不得被解释为立即批准全量开启生产纠错。**

---

## 逐项回答 Section 9 核心架构评审问题

### 1. Shadow 是否具备足够证据支持生产重排？

**结论：有条件具备（仅限单键邻近/连击/漏键等受控场景进入 Phase 3 设计评审，正式上线须附带 Android 16 真机签收）。**

- **定量收益**：在 `correction_benchmark_v1.1`（N = 2,030）`general_lm_budget8ms` 下，Rime Base Top-1 仅为 **`43.99%`**，Shadow 实测真实重排将整体 Top-1 提升至 **`82.36%`**（Cal **`82.83%`** / Hold **`81.28%`**），Top-3 达到 **`95.71%`**；1,200 条真错字 Top-1 纠错命中 **`71.00%`**（Hold `69.17%`）。
- **安全性收敛**：在 Phase 2E 加入显式三态门控与 A1–A5 保守拒绝后：
  - `Correct-Base Displacement`：Calibration/Holdout（`0/893`）与 Safety Challenge（`0/111`）均为 **`0.00%`**；
  - `Clean Top-1 FCR`：v1.1（`0/830`）与 Challenge（`0/140`，从 Phase 2D 的 `24/140 = 17.14%` 降下）均为 **`0.00%`**；
  - Challenge `Wrong Candidate Promoted` 从 `26/160 (16.25%)` 降至 **`2/160 (1.25%)`**，且剩余 2 例已证明为无上文同音碰撞（`naage` / `deeui`）。
- **缺失证据与阻塞项**：Android 16 arm64 物理真机上 11 场景热/调度/锁等待验证仍为 **`NOT TESTED`**；在物理真机签收前，生产重排只能保持关闭。

---

### 2. 哪些输入类型允许未来生产纠错？

仅当**同时满足**以下边界条件的输入，才允许在 Phase 3 进入受限生产纠错（`PROMOTE`）：
1. **单编辑高信心空间滑偏**：`editCount == 1` 的 `NEIGHBOR_SUBSTITUTION` / `EXCHANGE` 且具备真实触点似然证据（`maxAltNeighborLlr >= -2.15` 或 `overlapped` / `ikiMs in 0..85`）与可靠词汇支撑（`perCharLexLp >= -7.20`）。
2. **高频词内连击与漏键**：`DUPLICATE_KEY`（伴随硬件快速回弹特征 `ikiMs <= 65ms` 且无 4+ 连续重复串）、`OMIT_FINAL_KEY` / `OMIT_INITIAL_KEY` 产出高粘合度整词（非单字/碎片）。
3. **音节内/跨音节快速交换**：`INTRA_SYLLABLE_SWAP` / `CROSS_SYLLABLE_SWAP` 且存在时间交叠或快速连击佐证（`overlapped || ikiMs in 0..85`）。
4. **用户个人词典词条匹配**：来自 `RIME_USER_DB` 或已启用 Cell Pack 的已知高可信词条且通过 Base 完整度守卫。

---

### 3. 哪些输入类型必须保持 Base 排序（`PRESERVE_BASE`）？

1. **英文守卫与显式混合保护**：触发 `englishGuardTriggered`、含大写字母、Base 首选含 ASCII 字符或精确英文字母保护规则。
2. **Rime 自身完整合法路径与高粘合整词**：Shadow Top-1 未编辑（`!isCorrected`）、Shadow Top-1 与 Base Top-1 一致（含用户词库及如 `"K歌"` 类 `cn_en` 条目）、单音节精确拼音（`len <= 2`）、精准中心点击的合法双拼序列（`PRESERVE_CLEAN_CENTER_TAP_EXACT`）、多字完整 Base 短语对抗单字缩短（`PRESERVE_MULTI_CHAR_BASE_AGAINST_SINGLE_CHAR`）、合理简拼长短语（`PRESERVE_JIANPIN_LONG_PHRASE_BASE`）与高粘合奇偶前缀长词（`PRESERVE_COHESIVE_LONG_BASE_AGAINST_SHRINKAGE` / `PRESERVE_COHESIVE_ODD_PREFIX_PHRASE`）。
3. **版本陈旧或异步超时状态**：任何 `compositionRevision` / `candidateRevision` 不一致（`PRESERVE_STALE_OR_MISSING_SHADOW`）或 8ms Shadow 预算提前终止且无纯汉字结果（`PRESERVE_BUDGET_EMPTY_SHADOW`）。

---

### 4. 哪些输入类型必须 `ABSTAIN`？

命中 Gate A1–A5 任一高风险条件时，必须显式返回 `ABSTAIN` 并严格原样透传 Base 候选：
1. **A1 — 长重复连敲串**：`maxConsecutiveSameChar >= 4`，或无快速硬件回弹证据的 3 连相同键（`hhhhh`、`wwwww`）。
2. **A2 — 小写英文与次选混合槽位风险**：Base 次选槽位存在 `ASCII` / 混合词（如 `"B站"`、`"K歌"`）或离线前缀树 `TrieAssociationEngine.containsExactWord` 命中的 4+ 字母英文词在中心精准敲击下无正确双拼路径。
3. **A3 — 5+ 键无核心元音简拼（C1）**：5 键及以上纯声母串在无触点滑偏下仅靠多编辑/低字均分/低粘合度拼凑的中文词（C1 17/20 直接 `ABSTAIN`，其余 3/20 原词匹配进入 `PRESERVE_BASE`）。
4. **A4 — 无证据支持的交换与不可达零声母英文结构（C8）**：中心缓慢点击下试图进行的声韵交换（如 `uipj`），或非合法双拼中出现不可能的零声母字符对（如 `shader` 中的 `ad`）。
5. **A5 — 低证据空间替换或低分脆弱多编辑**：无滑偏证据的 `NEIGHBOR_SUBSTITUTION`（`maxAltNeighborLlr < -2.15`）或 `perCharLexLp < -7.20` / 碎片低边际多编辑路径。

---

### 5. 是否需要用户显式 Opt-In？

**必须采用默认关闭（Default-OFF）+ 用户显式 Opt-In（并列可一键关闭开关）。**
- Phase 3 初期灰度阶段，生产双拼纠错（`doublePinyinCorrection` 与重排生效模式）默认值仍维持 `false` / `SHADOW_ONLY`。
- 只有在用户主动在输入法设置中开启“双拼智能纠错（实验性）”或在明确版本灰度开关开启后才启用受控重排；且任何时候用户在候选栏或设置页一键关闭后，应立即切回纯 `SHADOW_ONLY` / 原 Rime Base 排序，无需重启引擎。

---

### 6. 如何设计小比例灰度？

采用**四阶渐进熔断式灰度（Canary）**：
1. **Stage 0（Dogfood / 内测 100% Shadow）**：仅收集脱敏聚合计数器与延迟直方图，生产 UI 100% 为 Base（当前阶段）。
2. **Stage 1（1% Opt-In Canary）**：仅对已显式开启实验开关的用户按稳定设备哈希分桶启用 **Tier-1 仅单编辑高置信纠错**（暂不放开 `COMBINED_EDIT_PATH` 2 编辑，先将多编辑保留为 Shadow 观测）。
3. **Stage 2（5% -> 20% 受控扩展）**：监控窗口连续 14 天零触发回滚条件后放开至 5% / 20%，并评估是否允许高凝聚高边际 `COMBINED_EDIT_PATH`（`perCharLexLp >= -5.60` 且 `runnerUpMargin >= 0.40`）。
4. **Stage 3（全量 Opt-In / 评估默认开启）**：仅当全量物理机种 P99 前台等待、FCR、退格修正率均稳定优于基线时方进入默认开关评审。

---

### 7. 如何定义回滚条件？

建立**本地端实时硬熔断 + 远端配置秒级 Kill-Switch 双重回滚**：
- **本地自动即时降级条件（任一触发即自动退回 `SHADOW_ONLY`）**：
  1. 连续输入会话内发生引擎锁等待异常（前台键入等待 `rimeLock` 单次 `> 50ms` 或 P99 `> 10ms`）；
  2. 连续检测到高频率“促选 Top-1 上屏后立即按退格删除（Immediate Backspace After Promoted Commit）”异常升高；
  3. 捕获到 `RimeEngine` 异常崩溃保护信号、native 信号处理器触发或 Shadow 工作线程看门狗超时。
- **灰度发布全局回滚条件（Kill-Switch 归零）**：
  1. 生产估算 `Correct-Base Displacement` proxy（即促选发生后用户主动点选原 Base Top-1 的比例，**Base Top-1 Re-Selection Rate**）`> 0.5%`；
  2. 促选后即时退格率（Promoted Commit Immediate Backspace Rate）相对对照组劣化 `> +1.0 pp`；
  3. 灰度桶 ANR / Native Crash / OOM 率较基线升高超过 `0.05%`。

---

### 8. 如何监控错误促选、Correct-Base Displacement 和前台延迟？

在严守**绝不上传任何用户原文、拼音原文或联系人词汇**（zero raw-text telemetry）的前提下，仅在端侧统计脱敏结构化事件计数器与分桶直方图：
1. **错误促选（Wrong Promotion）在线代理指标**：
   - **Promoted Top-1 Immediate Backspace Rate**：若 Shadow 将候选 C 置首并经空格/点选上屏，而在后续 1,500ms 内发生连续退格清除该词，计数 `promoted_commit_reverted`；
   - **Sibling Candidate Pick Rate**：Shadow 将原 Base Top-1 保存在 slot #1；若用户未选 slot #0 而显式点选 slot #1（原 Base Top-1），计数 `promoted_overridden_by_base_top1`。
2. **Correct-Base Displacement 在线代理指标**：
   - 将 `promoted_overridden_by_base_top1 / total_promotions` 作为端侧近似置换上界；同时抽样本地**只读双路 shadow diff** 计分，不落盘原文，只记门控命中原因频次分布（`ABSTAIN_REPEATED_KEY_RUN`、`ABSTAIN_ENGLISH_OR_MIXED_RISK` 等枚举计数）。
3. **前台延迟与帧率隔离指标**：
   - 复用 `CandidateLatencyTracker` 记录前台 E2E（P50/P95/P99）与 `rimeLock` 等待微秒分桶，分别按 `ShadowIdle` vs `ShadowActive` 打标输出聚合直方图，确保 `ShadowActive - ShadowIdle` P95 增量 `< 0.5ms`。

---

### 9. 如何保证生产候选与 Space 上屏使用同一 `CandidateRevision`？

**严格原子修订绑定协议（Atomic Snapshot-Commit Binding）**：
1. **单一真源递增**：前台每次按键/选词/退格/切方案操作在 `InputCommandQueue` 串行且持有 `rimeLock` 期间，同步在 Kotlin `RimeEngine` 递增单调原子计数器 `candidateRevision`（与 `compositionRevision` 配对），Shadow 绝对禁止递增或修改任何引擎侧版本号。
2. **非侵入式合成槽位规则**：Phase 3 若将 Shadow 产物注入 UI 候选栏，**必须**：
   - Shadow 结果到达主线程 UI 状态机时，原子比对 `decision.compositionRevision == currentUi.compositionRevision && decision.candidateRevision == currentUi.candidateRevision && decision.decisionType == PROMOTE`；任何滞后或已被新按键抢占的决策直接静默丢弃。
   - **绝不反向修改 librime session 内的候选数组下标**：原 Base 候选依然维持其各自的 `engineIndex`，而被 `PROMOTE` 到 slot #0 的 Shadow 候选必须携带完整的 `UnifiedCandidate(origin = SHADOW_CORRECTION, commitText = ..., requiredCandidateRevision = candRev)`。
3. **空格上屏（Spacebar Commit）锁内原子校验**：用户按下空格或数字选词键时，提交器依据当前快照 `activeSnapshot` 的 **`candidateRevision` 与主选候选（slot #0）**：
   - 若因 Shadow 异步到达尚未发生（`slot #0` 仍为 Base Top-1），空格直接提交 Base Top-1（**不等待 Shadow 队列**）；
   - 若 Shadow 已在同一 `candidateRevision` 下完成安全升格并已展示给用户（且在 UI 状态切换原子事务中锁定为同一 `candidateRevision`），空格提交时携带期望 `candidateRevision` 进入 `InputCommandQueue`：若期间又有新键入导致 `candidateRevision` 已前进，则丢弃旧确认并重算，彻底消除“用户看见词 A 但按空格上屏词 B”的视觉-提交撕裂竞态。

---

### 10. Android 16 真机验证完成前，哪些功能必须保持关闭？

在连接真实 **Android 16 arm64 物理真机** 运行 [`tools/benchmark/run_phase2e_device_validation.sh`](file:///Users/JethroLai/agy-test/volāre/volare-dev/tools/benchmark/run_phase2e_device_validation.sh) `--require-android16-physical` 且全数满足签收门槛前，**以下功能必须继续保持严格关闭**：
1. **生产级双拼主动纠错重排**（`XiaoheCorrectionEngine.mode` 必须保持 **`SHADOW_ONLY`**，严禁切为任何生产生效模式）。
2. **`doublePinyinCorrection` 默认开关**（必须保持 **`false`**）。
3. **个性化 Touch/LM 在线重排生效**（`PersonalizationMode` 必须保持 **`SHADOW_ONLY`**，严禁切为影响前台排序的生效模式）。
4. **默认生产进程后台 Shadow 诊断追踪**（`XiaoheShadowCoordinator.shadowObserverEnabledForDiagnostics` 必须保持 **`false`**）。
5. **任何跨词典/多编辑自主直接提交（Auto-Commit）能力**（即使开启 Opt-In 候选，也只限于候选项展示而非跳过用户确认直接修改宿主文本）。
