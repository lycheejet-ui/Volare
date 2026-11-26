# PERSONALIZATION_DESIGN.md
# Volare Phase 4：个性化触点自适应与上下文候选排序设计及回放评估报告

## 1. 架构概览

Phase 4 在与语言模型解耦的独立触点层以及本地上下文重排层实现以下核心模块：

1. **[TouchAdaptationModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationModel.kt)**：按输入姿态（`PORTRAIT_TWO_HAND`、`PORTRAIT_ONE_HAND_LEFT`、`PORTRAIT_ONE_HAND_RIGHT`、`LANDSCAPE`、`GLOBAL`）独立维护 26 键归一化偏移均值/方差、按键混淆计数、惯常漏键、多按与相邻交换统计。
2. **[TouchProbabilityModel.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchProbabilityModel.kt)**：新增 `scoreTouchAdapted(...)`，保持原 `scoreTouch(...)` 完全兼容，按当前 QWERTY 渲染键帽矩形 `(width, height)` 等比例应用个人偏移与混淆先验，并同步更新 Shadow 对照统计。
3. **[TouchAdaptationStore.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/keyboard/TouchAdaptationStore.kt)**：脱敏聚合数据的原子化落盘存储（`filesDir/volare_touch_adaptation.json`）。
4. **[ContextualCandidateReranker.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/ContextualCandidateReranker.kt)**：包含 `EditorSceneClassifier`（仅读取宿主 `EditorInfo` 元数据，绝不抓取屏幕内容）、`PersonalEntityStore`（人名/公司/缩写/专业词/近期选词/被拒绝候选惩罚的本机脱敏库）以及 `ContextualCandidateReranker`（多因子候选重排 + 保守防误纠护栏 + Shadow Mode）。
5. **[PersonalizationGuard.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/rime/PersonalizationGuard.kt)**：统一学习隐私闸门。

---

## 2. 数学模型与防漂移机制

### 2.1 层次贝叶斯收缩（Hierarchical Shrinkage）

对于目标姿态 $p$ 与按键 $k \in \{a..z\}$，当该姿态样本数 $n_p$ 不足时，平滑退回全局桶 $g = \text{GLOBAL}$，全局样本数 $n_g$ 不足时进一步收缩回中性先验 $(0, 0, \sigma_0^2)$（$\sigma_0 = 0.65$）：

$$w_g = \frac{n_g}{n_g + \tau_g} \quad (\tau_g = 15.0), \qquad w_p = \frac{n_p}{n_p + \tau_p} \quad (\tau_p = 12.0)$$

$$\hat{\mu}_k^{(p)} = \text{clamp}\!\left(w_p \cdot \mu_k^{(p)} + (1 - w_p) \cdot \left(w_g \cdot \mu_k^{(g)}\right),\ [-0.35,\ +0.35]\right)$$

有效方差 $\hat{\sigma}_k^{(p)}$ 同样按 $(w_p, w_g)$ 向 $\sigma_0^2 = 0.4225$ 收缩并限制在 $\sigma \in [0.45, 0.95]$。由于 $\mu_k$ 与 $\sigma_k$ 均以键帽渲染宽/高归一化，调整键盘高度、宽度或旋转屏幕后均自动按真实坐标等比例生效。

### 2.2 低学习率 EMA 与按键混淆对数先验

仅允许在**显式反馈**时更新（选择纠错候选 `recordCorrectionPicked`、删除后重打 `recordDeleteAndRetype`、恢复漏键/多键/错序、以及撤销/回删回调 `recordCandidateUndone`）：

- 低学习率 EMA：$\alpha = 0.04$（前 5 个样本 $0.05$），偏移均值硬截断在 $\pm 0.35$ 键宽/键高以内。
- 混淆先验加分（`typed -> intended`）：

$$\text{confusionLogPrior}(p, t, c) = \text{clamp}\!\left(w_p \ln(1 + C_p(t \to c)) + (1 - w_p)\cdot \frac{N_g}{N_g + 16}\ln(1 + C_g(t \to c)),\ 0,\ 1.6\right)$$

- 用户回删或撤销纠错候选时，`recordCandidateUndone` 将对应混淆权重乘以 `0.7` 进行衰减。

### 2.3 突发异常限流（Burst Rate Limiter）

内存内维护 `60,000ms` 滑动时间窗（不落盘）：
- 同一 `(posture, eventKey)` 60 秒内最多接纳 `MAX_UPDATES_PER_WINDOW = 3` 次更新；
- 全局所有按键 60 秒内最多接纳 `MAX_TOTAL_UPDATES_PER_WINDOW = 15` 次更新；
- 个人实体高频词同词 60 秒内最多提升 `MAX_BOOSTS_PER_WINDOW = 3` 次。

超出限额的短时异常输入爆发会被直接丢弃，确保短期噪音不会漂移或污染长期模型。

### 2.4 多因子上下文重排与干净输入防误纠

$$\text{finalScore} = \text{baseScore} + 0.85 \cdot \log P_{\text{touch}} + 0.45 \cdot S_{\text{lex}} + S_{\text{personal}} + S_{\text{recency}} + S_{\text{context}} + S_{\text{scene}} + S_{\text{legality}} - P_{\text{reject}}$$

- **干净输入保护**：若基线首项为精确未纠错匹配（`isExactMatch && !isCorrected`），任何纠错候选（`isCorrected == true`）必须超出保守阈值 `EXACT_OVERRIDE_MARGIN = 1.25` 才能反超，防止日常正常输入被误纠。
- **严禁自动上屏**：重排器仅调整候选列表顺序，绝不调用 `commitText`，也不修改已上屏正文。

---

## 3. 脱敏存储 Schema（Desensitized Persistence）

所有学习产物**默认严格仅存本机**，绝不上传至 DeepSeek 或外部服务端。

### 3.1 `volare_touch_adaptation.json`
```json
{
  "schemaVersion": 1,
  "postures": {
    "PORTRAIT_TWO_HAND": {
      "events": 24,
      "keyOffsets": {
        "w": { "n": 8, "mx": 0.1421, "my": 0.0089, "vx": 0.3412, "vy": 0.3105 }
      },
      "confusions": { "e>w": 8.0, "u>h": 8.0 },
      "omissions": { "g": 3.0 },
      "extras": {},
      "transpositions": {}
    },
    "GLOBAL": { "...": "..." }
  }
}
```
> 零原始文本、零完整拼音串、零毫秒级击键时间线。

### 3.2 `volare_personal_entities.json`
```json
{
  "schemaVersion": 1,
  "entries": [
    {
      "t": "架构评审",
      "c": "DOMAIN_TERM",
      "n": 8.0,
      "day": 19676,
      "rej": 0.0,
      "scenes": { "EMAIL_DOC": 8.0 },
      "ctx": { "下午": 8.0 }
    }
  ]
}
```
> 时间戳量化为天粒度 `day = epochMs / 86400000`；前驱上下文 `ctx` 仅截断为最多最后 2 个字符（如 `"下午"`），绝不保存完整句子或跨句聊天内容。

---

## 4. 隐私隔离与用户可控 UI

1. **零学习强制场景**（`PersonalizationGuard.canLearn`）：
   - `IncognitoState.manual == true`（手动无痕）
   - `IncognitoState.sensitiveEditor == true`（密码框 / `IME_FLAG_NO_PERSONALIZED_LEARNING`）
   - `EditorInfoClassifier.isSecretEditor`（含终端 `TYPE_NULL` 与各类密码变体）
   - OTP/验证码输入框（匹配 `hintText` / `label` / `privateImeOptions` 中的 `otp`、`verification`、`验证码`、`口令`、`cvv`、`pin`）
   - 锁定词序 `SettingsPreferences.isLockWordOrder` 或用户开启 `暂停个性化学习`
2. **设置页用户控制**（[SmartPredictionSettingsScreen.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/main/java/com/kingzcheung/xime/ui/settings/SmartPredictionSettingsScreen.kt) › 「个性化触点与候选排序」）：
   - **暂停个性化学习**开关
   - 模式三选一：**仅对照评估（Shadow，默认）** / **启用个性化自适应** / **关闭个性化自适应**
   - 实时显示触点反馈次数、个人实体数及 Shadow 一致率摘要
   - **重置触点模型为默认**按钮与**清空全部学习数据**按钮（同步清空触点模型、个人实体、UserNgramCache 与最近使用记录）

---

## 5. 回放对比基准与回归验证结果

所有测试均于 `2026-11-26` 在 Robolectric JVM 环境下实测执行（[VolarePhase4PersonalizationTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/rime/VolarePhase4PersonalizationTest.kt)）：

### 5.1 同语料个性化前后回放对比（80 条：65 条习惯误触/实体/场景/回删重选 + 15 条干净正例）

| 指标 | 基线（关闭个性化 `OFF`） | 对照评估（`SHADOW_ONLY`） | 启用个性化（`ACTIVE`） | 变化 |
| --- | --- | --- | --- | --- |
| 目标集合 Top-1 命中率 | **0.00% (0/65)** | 0.00% (0/65，保持原序) | **100.00% (65/65)** | **+100.00 pp** |
| 目标集合 Top-3 覆盖率 | 100.00% | 100.00% | **100.00%** | 持平 (100%) |
| 平均选词次数（次/词） | **2.000** | 2.000 | **1.000** | **-50.0%（直接首选）** |
| 干净控制样本误纠率（15 条） | **0.00%** | **0.00%** | **0.00%** | 零误纠（< 1% 目标） |

### 5.2 抗漂移、几何尺寸与隐私隔离回归

- **防短期异常漂移**（`shortTermNoiseBurstDoesNotDriftModel`）：10 秒内注入 50 次极端 `a -> z (dx=+0.90)` 噪音，限流器拦截绝大多数写入（`<= 3` 次进入窗口），`z` 偏移均值保持 `<= 0.10`，正常 `a` 键中心点击仍稳定识别为 `'a'`。
- **键盘尺寸/姿态分桶适配**（`geometryResizeAndPostureBucketsWorkCorrectly`）：`PORTRAIT_ONE_HAND_RIGHT` 训练后在 `LANDSCAPE` 姿态下平滑回退（`postureWeight == 0.0`），将 QWERTY 键高放大 `1.4x`、键宽缩放 `0.85x` 后偏移中心等比例适配仍准确命中 `'e'`。
- **隐私隔离与脱敏清空**（`privacyIsolationAndDesensitizedSchema`、`settingsPreferencesAndResetControls`）：无痕、敏感框、密码、`NO_PERSONALIZED_LEARNING`、OTP 验证码框与暂停状态下均 0 写入；JSON 无明文句段或毫秒时间戳；重置/清空即刻删除磁盘文件与内存计数。

> **诚实边界说明**：以上回放对比、防漂移与几何/隐私验证均来自 Mac 上 JVM + Robolectric 确定性单元测试，尚未在 vivo Android 16 真机实测真实物理触控时延与交互手感。
