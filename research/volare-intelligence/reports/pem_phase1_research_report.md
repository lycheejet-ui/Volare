# VIR Personal Error Memory (PEM) 第一版算法研究报告

生成日期：2026-12-18。原始个人档案只读；本报告与聚合指标不包含任何原始输入文本、候选词、双拼码或事件标识。

## A. 行为识别

- **如何识别真实输入错误**：通过 `CorrectionSequenceRecognizer` 串联时间窗口内的 `COMMIT -> BACKSPACE(累计删除长度>=原上屏长度, <=15s, 同会话) -> COMMIT(<=20s)` 与 `CODE_EDIT` 序列，区分场景 A（删后改码重打，E3）、场景 B（删后同码改选，E2）、场景 C（组合内改码，E3）与场景 D（稳定个人缩写，单独归类 `PERSONAL_SHORTCUT`）。
- **证据等级**：E0（普通浏览）、E1（非 Top-1 候选选择）、E2（删后重选）、E3（改码修正并保留）、E4（用户显式确认）。
- **无法可靠识别的操作**：普通退格（超 15 秒、跨输入框/会话、或未完整删除刚提交词）直接忽略，不创建记忆。

## B. 学习过程

- **观察事件**：仅在非密码框、非无痕、非内部输入框的合法会话中观察上屏、非组合态退格、组合内改码与候选曝光反馈。
- **记忆升级门槛**：首次出现记为 `SHADOW`（不改变候选栏）；`positive_count >= 2` 且 `confidence >= 0.55` 且无冲突时升级 `SUGGEST`（候选栏轻量提示「个人纠错」，不替代 Rime Top-1）；`positive_count >= 4`、`evidence_level >= E2`、`confidence >= 0.80` 且 `rejection_count == 0` 才可进入 `PROMOTE`。
- **三类记忆隔离**：`CONFIRMED_ERROR`、`PERSONAL_SHORTCUT`、`CANDIDATE_PREFERENCE` 独立建模，互不污染。

## C. 记忆系统

- **存储与查询**：内存 `exact_index[(scheme, input_pattern)]` O(1) 精确查询 + 有界 1 键 QWERTY 邻键相似查询；端侧经现有 `PersonalInputKeystoreVault` AES-256-GCM 独立落盘 `pem_v1.enc`，不触碰 Rime `userdb`。
- **冲突与防污染**：同码出现多个竞争目标时自动标记 `CONTEXT_AMBIGUOUS` 并锁定 `SHADOW`；连续拒绝（曝光感知）自动降级直至 `DISABLED`；用户删除写入 `tombstone`，阻止自动重新学习；时间衰减按 `half_life_days=45` 平滑降低陈旧规则权重。

## D. 触发过程与调用链

- 离线原型：`CorrectionSequenceRecognizer.observe()` -> `PersonalErrorMemoryEngine.record_observation()` -> `PersonalErrorMemoryEngine.trigger_correction()`（精确匹配 -> 1 键邻键相似匹配 -> U5 安全门控）。
- Android 3.9：`ImeSessionController.decorateWithContextPlugins()` -> `PersonalErrorMemoryEngine.suggestForInput()`（零磁盘 I/O）-> 注入 slot 1「个人纠错」候选（保留 Rime rank 0）-> `ImeKeyRouter.deliverCandidateCommit()` / 非组合态退格回传接受或拒绝反馈 -> 后台单线程更新并落盘。

## E. 研究结果（真实数据 vs 历史缺口 vs 受控模拟，严格分开）

### 1. 真实历史档案审计（schema 1.0，5015 事件）

- 强标签：0；**删除/撤销序列事件：0**；**显式候选曝光事件：0**；**触控坐标事件：0**；**上下文窗口事件：0**。
- 因此历史 schema 1.0 档案无法直接训练 E2/E3 删改序列，仅能做基于 E1 强标签的严格时间顺序 Walk-forward 对照（先打分后更新，零泄漏）：

| 实验组（Walk-forward n=4012） | n | Top-1 | Top-3 | MRR | Harm | Help | Net |
|---|---:|---:|---:|---:|---:|---:|---:|
| A · Rime 原始候选 | 4012 | 77.692% | 92.024% | 0.8556 | 0 | 0 | +0 |
| B · Rime + 当前 U5 | 4012 | 73.255% | 91.825% | 0.8313 | 216 | 38 | -178 |
| C · Rime + Stage 3.5 | 4012 | 78.091% | 92.024% | 0.8578 | 15 | 31 | +16 |
| D · C + PEM (E1 only) | 4012 | 78.091% | 92.024% | 0.8578 | 15 | 31 | +16 |

- 触发统计：ABSTAIN=3668（91.43%），SHADOW_HIT=320，SUGGEST=24，PROMOTE=0；单次查询延迟 p50/p95/p99 = 21.2 / 42.2 / 59.4 µs。

### 2. 受控模拟纠错序列验证（仅验证算法逻辑，不代表真实用户增益）

- 普通退格误触发数：0（要求 0）
- 场景 A（删后改码重打 3 次）再次触发命中：通过
- 场景 B（删后同码改选 2 次）再次触发命中：通过
- 一对多冲突自动降级/弃权：通过
- 曝光后连续拒绝自动降级：通过
- 删除 tombstone 阻止自动重新学习：通过

## F. 下一步

- **已可用**：Android 3.9 已修复 VIR 候选曝光采集链路，并落地 PEM 实时闭环（默认 `SHADOW`/`SUGGEST`，绝不自动覆盖 Rime Top-1，支持在 VIR 页面查看/停用/删除记忆）。
- **需继续收集**：积累 30 天以上含真实候选曝光与删改序列的本地数据后，再重新校准 `PROMOTE` 阈值与上下文模型。
- **保留在 Shadow**：多义冲突词条、单次偶然纠错、以及 E1 弱证据规则。
