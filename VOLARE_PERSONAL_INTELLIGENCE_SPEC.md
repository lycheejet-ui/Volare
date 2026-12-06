# VOLARE_PERSONAL_INTELLIGENCE_SPEC.md
# Volare 2.x 个人智能系统架构规格（Personal Intelligence）

> **适用版本**: Volare `2.2.0` (`versionCode = 10611`, `applicationId = com.volare.ime`)  
> **更新日期**: 2026-12-05  
> **关联文档**: [AGENTS.md](AGENTS.md) · [CHANGELOG.md](CHANGELOG.md)

---

## 一、总体架构与三系统独立边界

Volare 2.x 在单一主应用（`com.volare.ime`、单一系统输入法入口）内部构建了三套**概念正交、存储隔离、开关独立、互不耦合**的本地个人智能系统：

| 子系统 | 引入版本 / Commit | 源码包 | 本地加密目录与 Keystore Alias | 核心目标 | 设置入口 |
|---|---|---|---|---|---|
| **Personal Input Learning**<br>（纠错智能 / 候选偏好） | `2.0.0` (`a2060f2`)<br>`2.0.2` (`11cff5f`) | `com.kingzcheung.xime.learning` | `filesDir/personal_input_learning/`<br>`volare_personal_input_learning_v1` | 记录小鹤双拼编码、Rime 候选、U5 决策与实际选词，进行本机偏好建模与 Shadow 评估 | 设置 → 智能 → **个人输入学习** |
| **Personal Touch Model**<br>（触控智能 / 自适应热区） | `2.1.0` (`2aa6bd9`) | `com.kingzcheung.xime.touch` | `filesDir/personal_touch_model/touch_model_v1.enc`<br>`volare_personal_touch_model_v1` | 学习 26 键单字母真实落点分布，在不改动任何视觉键帽的前提下微调隐形点击命中中心（`±10%` 硬限幅、禁跨行） | 设置 → 智能 → **个人触点模型** |
| **Personal Language Archive**<br>（语言智能 / 写作历史档案） | `2.2.0` (`cbc6024`) | `com.kingzcheung.xime.archive` | `filesDir/personal_language_archive/`<br>`volare_personal_language_archive_v1` | 加密留存经 Volare 授权提交的个人写作文本，支持跨签名口令备份恢复及 JSONL / Markdown / 分片 ZIP AI 导出 | 设置 → 智能 → **个人语言档案** |

---

## 二、共性安全与工程硬约束

1. **默认全关与显式授权**：三大系统的采集、自适应热区、Shadow 对照及 AI 辅助功能出厂均默认关闭，必须由用户主动开启，且支持随时暂停、停止、重置与彻底清空。
2. **统一隐私门控**：全部接入 `IncognitoState`（手动无痕、密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、剪贴板搜索）与 `EditorInfoClassifier.isSecretEditor()`；进入敏感上下文立即阻断写入，且绝不回读宿主应用已有文本。
3. **静态加密与备份隔离**：均采用 `AndroidKeyStore` 256-bit `AES/GCM/NoPadding`（并发互斥 `@Synchronized getOrCreateKey()` + 独立 AAD），密钥不可用时 fail-closed 绝不回退明文；均已在 [data_extraction_rules.xml](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/res/xml/data_extraction_rules.xml) 与 [backup_rules.xml](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/app/src/main/res/xml/backup_rules.xml) 排除系统云备份与设备迁移。
4. **主输入热路径零阻塞**：主输入/触控线程仅构造轻量不可变事件入有界队列，序列化、AES-GCM 加密、统计重建与磁盘同步全部由各自后台单线程异步执行。
5. **与核心解码器解耦**：三套系统均不破坏 Rime 原生候选排序/选词事务、小鹤映射表及既有的引擎先验逻辑。

---

## 三、各子系统关键设计摘要

### 3.1 Personal Input Learning（`com.kingzcheung.xime.learning`）
- 记录维度：原始双拼编码、Rime 候选快照、U5 判定结果、最终采纳候选及隐式回删反馈（7 天保留窗口）。
- 导出与隔离：支持人工确认后通过系统 SAF 导出脱敏 JSON，用于外部回放改进通用纠错算法；线上候选列表与无错词序与关闭态保持完全一致。

### 3.2 Personal Touch Model（`com.kingzcheung.xime.touch`）
- **热路径与采样**：在 `KeyButton` / `ExclusiveKeyGesture` 仅采集纯单击抬手结算（`TapKinematics`），严格排除滑动、长按、多指与未结算取消手势。
- **稳健统计与保护边界**：采用中位数 + MAD 离群过滤（`3.5σ`）、贝叶斯先验收缩（`w=20`）及有界平滑步长（`0.35`）；单键中心偏移硬限幅 `±10%`，核心区 `[0.24..0.76] × [0.15..0.85]` 强制保底原键，严禁跨行改判，按几何指纹（布局/方向/单手/分体/分辨率桶）隔离模型。
- **设置面板**：支持查看全键盘/单字母散点、`50%/70%/90%` 真实 2D 协方差置信椭圆、默认/当前/对照三模型图层对比与 Shadow 手动提升。

### 3.3 Personal Language Archive（`com.kingzcheung.xime.archive`）
- **权威捕获边界**：仅在 `XimeInputMethodService.commitTextSilently` 宿主接收（`ACCEPTED_HOST`）或直出/实体键盘/换行确认提交后捕获原文，排除未提交预编辑、未选候选与剪贴板粘贴（`isPaste=true`）。
- **诚实重组**：按 60 秒空闲间隔与会话边界组装 `LanguageSession`；遇到退格与光标移动时不回读宿主正文，而是用 `DELETE_META` / `CURSOR_MOVE_META` 标记为 `EDITED` 或 `INCOMPLETE_RECONSTRUCTION`。
- **AI 导出与跨安装防丢失**：支持 JSONL、Markdown 可读语料与自动分片 ZIP（含 `manifest.json`，阈值 `2MB / 10,000 条`）；内置 PBKDF2-HMAC-SHA256 + AES-256-GCM 口令加密备份包（`.volare-lang.enc`），支持跨 debug/release 签名或换机后按 `event_id` 去重合并恢复。

---

## 四、已知构建依赖与真机待测清单

1. **Rime 子模块构建补丁**：`app/src/main/assets/rime`、`app/src/main/jni/librime`、`librime-lua-deps`、`librime-octagram` 在 `git status` 中显示的修改为 Gradle `:app:applyCyimeSourcePatches` 注入的编译必需补丁，**不得回滚**。
2. **vivo Android 16 物理机待实测清单**（因本地尚未连接物理真机，以下项目仍标注为待实测）：
   - `P-01`：vivo 纯净模式 / 系统安全拦截与覆盖安装兼容（同签名 `keystore.properties` 验证）。
   - `P-02`：vivo 后台进程冻结/保活策略下各异步持久化线程刷盘可靠性验证。
   - `P-03`：物理线性马达按键震动与抬手反馈手感实测。

## Volare 3.0 持续本地记录与 V3 迁移规则（M3-A）
- **个人输入学习（`learning/`）**：移除 7 天自动过期与进程重启自动暂停；全新安装及旧版 `ACTIVE` / `EXPIRED` / 进程重启自动 `PAUSED` 状态在 `PersonalizationController.initialize()` 中通过 `KEY_PERSONALIZATION_V3_MIGRATION_VERSION = 1` 一次性迁移为持续 `ACTIVE`，用户显式 `STOPPED` 或手动 `PAUSED` 严格保留。
- **个人语言档案（`archive/`）**：全新安装或从未显式开启/停止过的默认状态在 V3 迁移中自动开启持续 `RECORDING`；用户显式 `STOPPED`（`recordingStartedAtMs > 0`）或手动 `PAUSED` 严格保留。
- **模块隔离**：`learning/`、`touch/`、`archive/`、`ai/` 保持各自独立的加密存储与隐私门禁，绝不混合数据或向日志打印原文。
