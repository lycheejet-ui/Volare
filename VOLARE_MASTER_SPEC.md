# VOLARE_MASTER_SPEC.md
# Volare 输入法 — 主规格文档（长期权威版本）

> **版本**: 2.2.0 (`versionCode = 10611` — 2026-12-05)
> **状态**: Phase 0–3 及 2.x 个人智能系统（个人输入学习 / 个人触点模型 / 个人语言档案）已开发并完成 JVM 回归与 APK 构建；vivo Android 16 真机实测待连接设备后补齐。
> 本文档是 Volare 项目的最高权威。2.x 三大个人智能系统详见 [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](file:///Users/JethroLai/agy-test/vol%C4%81re/volare-dev/VOLARE_PERSONAL_INTELLIGENCE_SPEC.md)。

---

## 一、产品身份

| 字段 | 值 |
|---|---|
| 产品展示名 | Volare |
| Application ID | `com.volare.ime` |
| 内部 Kotlin package | 保留 `com.kingzcheung.xime`（降低迁移风险） |
| 内部 JNI 符号 | 保留 CyIME 原命名 |
| APK 文件名 | `volare-<version>-debug.apk` |
| 版本起点 | 基于 CyIME 1.15.107 |
| 目标平台 | Android 16, API 36, arm64-v8a |
| minSdk | 28 (Android 9) |
| 开发环境 | macOS + Google Antigravity + Gemini |
| 测试设备 | vivo, Android 16 |

---

## 二、冻结决策（不得重新讨论）

1. **品牌与包名**：展示名 `Volare`；`applicationId = com.volare.ime`；内部 Kotlin package 和 JNI 符号暂时保留 CyIME 原命名。
2. **用途**：纯个人自用；不公开发布、不上架任何应用商店、不商业分发。
3. **基础项目**：在 CyIME-main 基础上二次开发；不从零重写。
4. **开发环境**：Antigravity 在 Mac 上直接编译、Debug、运行测试、使用模拟器/ADB/Android 16 真机。
5. **minSdk**: 28；Debug 仅构建 `arm64-v8a`。
6. **输入模式**：只有小鹤双拼、全拼、英文三种，共用 QWERTY 布局。
7. **不开发 Dvorak 和其他键盘布局**。
8. **DeepSeek 自动纠错**：默认 `deepseek-flash`，Base URL `https://api.deepseek.com`；默认关闭；用户填写 API Key 并明确授权后启用。
9. **云端自动纠错数据限制**：只发送当前 composing + 当前本地候选 + 光标前最多 32 个上下文字符（硬上限）。
10. **纠错行为**：只改变候选词顺序；绝不自动上屏。

---

## 三、功能清单（完整）

### 3.1 核心输入

| 功能 | CyIME 状态 | Volare 目标 |
|---|---|---|
| 小鹤双拼 | ✅ 已实现（FLYPY 映射正确） | 保留并优化 |
| 全拼 | ✅ 已实现 | 保留 |
| 英文输入 | ✅ 已实现 | 保留 |
| QWERTY 布局 | ✅ 已实现 | 唯一布局 |
| 双击空格输入句号 | ❌ 未实现 | **Phase 1 实现** |
| 整句输入 | ✅（max_sentences=16 全拼；=4 双拼） | 双拼提升到 16 |
| 多候选/词频/预测 | ✅ 已实现 | 保留 |
| 中英混输 | ✅ 已实现 | 保留 |
| 中文标点 / 英文标点切换 | ✅ 已实现 | 保留 |
| 简拼扩展 | ✅（Rime 支持） | 保留 |
| 词库导入导出 | ✅ 已实现 | 保留 |
| 个人词频学习 | ✅ 已实现 | 保留 |
| 自定义短语 | ✅ 已实现 | 保留 |

### 3.2 纠错与智能

| 功能 | CyIME 状态 | Volare 目标 |
|---|---|---|
| 双拼物理邻键纠错 | ⚠️ 默认 OFF；ON 时有限 | **Phase 1：增强，默认 ON** |
| 声韵误触纠错 | ⚠️ 部分实现 | Phase 1 增强 |
| 多音节错误（漏/多/错序） | ⚠️ 部分 | Phase 1 增强 |
| in/ing、en/eng 模糊音 | ✅（SpellingPatches，默认 OFF） | 保留，改善 UI |
| DeepSeek 云端纠错 | ❌ 未集成 | **Phase 2 实现** |
| 语法检查/润色 | ❌ | Phase 3+ |
| 个性化误触学习 | ⚠️ TouchStats 收集但不参与解码 | Phase 2 接入解码 |
| 高斯触点概率模型 | ❌ | Phase 2 |
| 上下文/搭配/场景纠错 | ⚠️ NgramFusionEngine 局部实现 | Phase 2 |

### 3.3 交互

| 功能 | CyIME 状态 | Volare 目标 |
|---|---|---|
| Gboard 风格交互体验 | ⚠️ 接近但未完全还原 | Phase 1 视觉还原 |
| 空格滑动光标 | ✅ 已实现 | 保留 |
| 删除键滑动删除字符 | ✅（按字素，非按词） | Phase 1：支持按词删除 |
| 长按连续删除 | ✅ 已实现 | 保留 |
| 声音/震动/动画 | ✅ 已实现（独立开关） | 保留 |
| 键盘高度调节 | ✅ 已实现 | 保留 |
| Emoji 键盘 | ✅（无搜索功能） | Phase 1：增加搜索 |
| 剪贴板历史 | ✅ 已实现 | 保留 |
| URL/Email/电话智能识别 | ✅（VerificationCodeSmsReceiver） | 保留 |
| 英文词库/补全/大小写 | ✅ 已实现 | 保留 |

### 3.4 被移除的功能

| 功能 | 原因 |
|---|---|
| 手写输入 | 超出个人用途范围，增加 APK 体积 |
| 语音输入 | 同上 |
| OCR 剪贴板图像识别 | 同上 |
| Lua 插件系统 / 插件商店 | 安全风险，维护成本高 |
| 离线翻译 | 大体积模型，不在需求内 |
| 多语言（日语/越南语/韩语等） | 超出使用场景 |
| 14键/九宫格中文 | 仅保留 QWERTY |
| 笔画输入 | 超出使用场景 |
| Dvorak 键盘 | 明确决策不实现 |
| 注音输入 | 超出使用场景 |
| 电话字幕 (CallCaptionService) | 需要 AccessibilityService，风险高 |

---

## 四、架构原则

1. **解码器接受按键概率序列**，不仅是确定字符串（为触点自适应预留接口）。
2. **触点模型与语言模型解耦**。
3. **云端 AI 纠错异步执行**，不阻塞本地解码流。
4. **数据最小化**：云端请求最多 32 字符上下文，不发送历史或全文。
5. **用户授权前置**：云端功能必须用户主动开启。
6. **隐私模式**：Incognito 状态下禁用所有学习和云端功能。
7. **GPL-3.0 合规**：保留所有 LICENSE、NOTICE、attribution 文件。

---

## 五、阶段计划

### Phase 0（已完成）：审计与环境建立
- [x] CyIME-main 完整代码审计
- [x] 创建工作副本 `volare-dev`
- [x] 子模块恢复（`rime`、`librime`、`librime-lua-deps`、`librime-octagram` 等，配合 `:app:applyCyimeSourcePatches` 构建补丁）
- [x] 基线编译验证
- [x] JVM 单元测试运行
- [x] 本规格文档创建

### Phase 1（已完成）：基线可用 MVP
目标：能够在 vivo Android 16 上安装并正常进行小鹤双拼输入。

- [x] Application ID 重命名 → `com.volare.ime`
- [x] 移除非目标默认模块并精简 APK 体积
- [x] 移除敏感权限（RECEIVE_SMS、READ_CONTACTS、REQUEST_INSTALL_PACKAGES、AccessibilityService）
- [x] 实现双击空格输入句号
- [x] 增强双拼邻键纠错（U5 引擎与小鹤词典加载）
- [x] 应用图标替换（Volare 鹤图标）与 Gboard / HHKB 视觉样式
- [x] 删除键按词/按句滑动与 Emoji 搜索

### Phase 2（已完成）：智能增强与 2.x 个人智能
- [x] DeepSeek 云端自动纠错与 AI 助手集成
- [x] U4/U5 并发安全与小鹤双拼 Shadow 纠错
- [x] 个人输入学习（2.0.0：`com.kingzcheung.xime.learning`）
- [x] 个人触点模型与自适应隐形热区（2.1.0：`com.kingzcheung.xime.touch`）
- [x] 个人语言档案与 AI 导出/口令加密备份（2.2.0：`com.kingzcheung.xime.archive`）

### Phase 3（已完成代码与 JVM 回归；真机待测）：精细打磨
- [x] 语法检查 / 润色 / 智能续写（AI 助手面板）
- [x] 个人智能独立设置页面与完整搜索/备份排除规则
- [x] 完整 JVM 单元测试套件回归验证（`3,859` 项）
- [ ] vivo Android 16 物理真机实测（`P-01` 纯净模式拦截、`P-02` 后台保活、`P-03` 物理马达触感）

---

## 六、DeepSeek 集成规格（详细）

- **模型 ID**: `deepseek-flash`（上线前核对官方文档最新 ID）
- **Base URL**: `https://api.deepseek.com`
- **API 兼容性**: OpenAI Chat Completions 兼容格式
- **触发时机**: 本地 Rime 解码完成后异步触发（不阻塞 UI）
- **发送内容**:
  - `composing`: 当前正在输入的拼音序列
  - `local_candidates`: 当前本地候选词列表（前 5 个）
  - `left_context`: 光标左侧最多 32 个字符（硬上限，不可配置更大）
- **响应处理**: 仅重排候选词顺序，绝不自动上屏
- **默认状态**: 关闭
- **启用条件**: 用户填写 API Key + 阅读数据发送说明 + 明确点击授权
- **API Key 存储**: Android Keystore (`AES/GCM/NoPadding`, `DeepSeekKeyVault`) 加密保存，不明文写入日志或云备份

---

## 七、验收标准

### Phase 0 验收
1. 所有子模块已恢复（记录每个 HEAD commit）
2. 基线编译结果已记录（成功或失败含完整错误日志）
3. JVM 单元测试结果已记录（通过/失败数量）
4. 本规格文档及配套文档已创建
5. 开发环境（JDK 17、NDK 29、CMake 3.22）已配置

### Phase 1 / 2 / 3 验收（模拟器与 JVM 已闭合，vivo 真机待测）
1. [ ] 安装到 vivo Android 16，验证 `P-01` 纯净模式拦截、`P-02` 后台保活与 `P-03` 马达触感（待连接真机实测）
2. [x] 小鹤双拼输入汉字，候选与 U5 纠错正确
3. [x] 全拼 / 英文 / 中英混输与 Shift 组词正常
4. [x] 双击空格产生句号
5. [x] 应用显示名为 `Volare`，包名为 `com.volare.ime`
6. [x] 敏感权限不出现在权限列表，三大个人智能系统数据受 Keystore AES-256-GCM 与备份排除保护

---

*本文档由 Antigravity (Gemini) 自动生成并维护。如需修改，请通过 Antigravity 执行，不要手动编辑。*
