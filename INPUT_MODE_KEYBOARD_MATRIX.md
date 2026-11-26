# INPUT_MODE_KEYBOARD_MATRIX.md
# Volare Phase 2 输入模式与键盘布局矩阵

> **完成时间**: 2026-11-26  
> **状态**: Phase 2 实现与回归测试已通过（未进入纠错引擎开发）。

---

## 一、输入模式 × 键盘布局矩阵

| 输入模式 | Rime / 引擎方案 ID | 唯一物理布局 | 整句输入 | 中英混输 | 标点适配 | 模糊音配置域 |
|---|---|---|---|---|---|---|
| **小鹤双拼** | `double_pinyin_flypy` | **QWERTY** | ✅ | ✅ | 中文标点（双击空格→`。`） | 独立配置 (`fuzzy_pinyin_double_set`) |
| **普通全拼** | `rime_ice` | **QWERTY** | ✅ | ✅ | 中文标点（双击空格→`。`） | 独立配置 (`fuzzy_pinyin_full`) |
| **英文** | `english` / `EnglishLiteralInput` | **QWERTY** | 单词/预测 | ✅ | 英文标点（双击空格→`.`） | 不适用 |

> **收敛说明**:
> - `SchemaPicking.offered()` 已过滤，仅保留上述三种模式；五笔、仓颉、注音、笔画、九键、14 键、其他双拼及外语方案均不再向用户展示。
> - 键盘布局仅保留标准 **QWERTY**，不开发、不展示 Dvorak，且已在设置页隐藏九键/14 键及备用自定义布局入口。
> - 切换三种输入模式不改变 QWERTY 字母键的显示和物理键位；小鹤双拼编码表（`DoublePinyinScheme.FLYPY`）完全独立于键盘 UI。

---

## 二、基础交互与边界行为核验

| 交互能力 | 实现位置 | 关键规则与边界 |
|---|---|---|
| **双击空格输入句号** | `DoubleSpacePeriod.kt` + `ImeKeyRouter.kt` | - 中文 composing 提交候选或提交联想候选**不计入**第一次空格。<br>- 窗口 350ms；中文替换 `" "` → `"。"`，英文替换 `" "` → `"."`。<br>- 排除网址、邮箱、小数、连续空格、行首、已有标点、光标不在末尾、密码/URI/Email/数字/非文本字段。 |
| **英文输入与大小写** | `EnglishLiteralInput.kt` | - 英文词库、补全、Shift 大小写、句首自动大写、中英连续混输。 |
| **空格滑动光标** | `SpaceKeyButton.kt` | - 保留长按空格拖动光标，移动后防误触空格保护。 |
| **删除键滑动与长按** | `DistanceBackspace.kt` + `ImeDistanceBackspace.kt` | - 长按连续删除保留。<br>- 滑动删除扩展支持 `CHARACTER`（按字）、`WORD`（按词边界）、`SENTENCE`（按句边界）。 |
| **键盘高度与反馈** | `KeyboardHeightProfiles.kt` + `KeyEffectPreferences.kt` | - 键盘高度持久化；声音、震动、动画独立开关。 |
| **模糊音独立控制** | `SpellingPatches.kt` + `LayoutInputSettingsScreen.kt` | - 全拼与小鹤双拼各自独立存储并生成 Rime 补丁，可分别独立开关 `in/ing`、`en/eng` 等音组。 |

---

## 三、验收测试清单

- 新增回归测试：[VolarePhase2MatrixTest.kt](file:///Users/JethroLai/Downloads/volāre/volare-dev/app/src/test/java/com/kingzcheung/xime/service/VolarePhase2MatrixTest.kt)
- 覆盖：三模式与 QWERTY 收敛、小鹤编码映射、英文大小写与句首大写、双击空格全边界、按字/词/句滑动删除边界、全拼与小鹤模糊音独立控制。
