# VOLARE_DECISIONS.md
# Volare 项目 — 冻结决策与技术决议日志

> 本文件记录所有已确认的技术和产品决策。
> **冻结决策不得重新讨论。** 如需修改冻结决策，须用户明确指令并标注日期。

---

## 一、冻结决策（FROZEN — 不得重新讨论）

### FD-1：品牌与包名
- **决策**: 展示名 `Volare`；`applicationId = com.volare.ime`
- **内部 Kotlin package**: 保留 `com.kingzcheung.xime`（降低迁移风险）
- **内部 JNI 符号**: 保留 CyIME 原命名
- **理由**: 降低迁移风险；包名纯 ASCII
- **日期**: 2026-11-25

### FD-2：用途声明
- **决策**: 纯个人自用；不公开发布、不上架任何应用商店、不商业分发
- **许可证合规**: GPL-3.0 条款在个人自用下满足
- **日期**: 2026-11-25

### FD-3：基础项目
- **决策**: 在 CyIME-main 基础上二次开发；不从零重写
- **原始仓库**: https://github.com/Cyletix/CyIME
- **使用版本**: CyIME 1.15.107（从 archive 提取，无 git 历史）
- **日期**: 2026-11-25

### FD-4：开发环境
- **决策**: Antigravity 在 Mac 上直接编译、Debug、运行测试、使用模拟器/ADB/Android 16 真机
- **JDK**: OpenJDK 17.0.21（Homebrew `openjdk@17`）
- **Android SDK**: `~/Library/Android/sdk/`，platforms android-36 已安装
- **NDK**: 29.0.14206865（待安装/确认）
- **CMake**: 3.22.1（待安装/确认）
- **日期**: 2026-11-25

### FD-5：minSdk 和 ABI
- **决策**: `minSdk = 28`（Android 9+）；Debug 构建仅 `arm64-v8a`
- **日期**: 2026-11-25

### FD-6：输入模式
- **决策**: 只有小鹤双拼、全拼、英文三种输入模式，共用 QWERTY 布局
- **不实现**: Dvorak 及其他键盘布局
- **日期**: 2026-11-25

### FD-7：DeepSeek 集成规格
- **决策**: DeepSeek 自动异步纠错，默认模型 `deepseek-flash`，Base URL `https://api.deepseek.com`
- **默认状态**: 关闭
- **启用条件**: 用户填写 API Key + 阅读数据说明 + 明确授权
- **数据限制**: 最多 32 字符上下文（硬上限）
- **行为限制**: 只重排候选，绝不自动上屏
- **日期**: 2026-11-25

---

## 二、技术决议日志（ADR — Architecture Decision Records）

### ADR-001：源码版本追踪（Phase 0）

**背景**: CyIME-main 是从 zip archive 提取的，无 `.git` 目录。

**核对结果（已确认）**:
- 与上游 `https://github.com/Cyletix/CyIME.git` 比对，本地 `CyIME-main` 与上游 **`tag: 1.15.107`**（commit `70b7bc8`，`versionCode = 20261548`）源码 **100% 一致**（`diff -rq` 零差异）。
- `SHA256.json` 中记录了 3 个关键文件的 `patched_sha256`，可作为基线校验。

**状态**: ACCEPTED — 2026-11-26

---

### ADR-002：子模块恢复策略（Phase 0）

**背景**: CyIME-main 中 7 个子模块目录均为空（从 archive 提取，子模块未一起打包）。

**恢复结果（已全部检出到精确 commit）**:

| 子模块路径 | URL | 精确 Commit (HEAD) |
|---|---|---|
| `app/src/main/jni/librime` | `https://github.com/ximeiorg/librime.git` | `1141816890b0d675dc1223f79cb0bd328d7b3fdd` |
| `app/src/main/jni/snappy` | `https://github.com/google/snappy.git` | `6281a07b7e08629884ec93a89fea6e05c62e599c` |
| `app/src/main/jni/librime-lua` | `https://github.com/hchunhui/librime-lua.git` | `ec52e48ea18f11af37717a01c337f853215cf70b` |
| `app/src/main/jni/librime-lua-deps` | `https://github.com/hchunhui/librime-lua.git` (thirdparty) | `fa40fadd8af1e5b1fbd55703ccbd54476956d74c` |
| `app/src/main/jni/librime-octagram` | `https://github.com/lotem/librime-octagram.git` | `dfcc15115788c828d9dd7b4bff68067d3ce2ffb8` |
| `app/src/main/jni/librime-predict` | `https://github.com/rime/librime-predict.git` | `920bd41ebf6f9bf6855d14fbe80212e54e749791` |
| `app/src/main/assets/rime` | `https://github.com/kingzcheung/rime-wubi.git` | `a9d394b6abf1c9223c22830f3e5c6b61b57740c1` |

**注**: `librime/deps/` 和 `snappy/third_party/` 下的嵌套子模块（`glog`、`yaml-cpp`、`leveldb`、`marisa-trie`、`opencc`、`googletest`、`benchmark`）也已通过 `--recursive` 完整恢复。`librime-lua` 和 `librime-lua-deps` 将在 Phase 1 移除；`app/src/main/assets/rime` 将在 Phase 1 替换为小鹤双拼官方方案。

**状态**: COMPLETED — 2026-11-26

---

### ADR-003：Rime 方案替换（Phase 1）

**背景**: 子模块 `app/src/main/assets/rime` 指向 `rime-wubi`（五笔输入法方案），与 Volare 目标（小鹤双拼）不符。

**决议**: Phase 1 替换为官方小鹤双拼 Rime 方案：
- 主方案: `rime/double-pinyin-flypy` from https://github.com/rime/rime-double-pinyin
- 配合词库: 朙月拼音词库 `rime/luna-pinyin`
- 验证: DoublePinyinScheme.kt 中 FLYPY 映射已确认正确，Rime 层无需修改映射

**状态**: APPROVED — 待 Phase 1 执行

---

### ADR-004：被移除权限

| 权限 | 原因 |
|---|---|
| `RECEIVE_SMS` | 短信验证码捕获，功能已移除 |
| `READ_CONTACTS` | 联系人建议，功能已移除 |
| `REQUEST_INSTALL_PACKAGES` | 插件安装器，模块已移除 |
| `BIND_ACCESSIBILITY_SERVICE` for CallCaptionService | 电话字幕，模块已移除 |
| `READ_MEDIA_IMAGES` | 剪贴板图像 OCR，模块已移除 |

**状态**: APPROVED — 待 Phase 1 执行

---

## 三、开放问题

| ID | 问题 | 状态 |
|---|---|---|
| Q-001 | CyIME-main 的精确上游 commit 无法从 archive 确认 | 低优先级，不阻塞开发 |
| Q-002 | `volare-dev` 的 assets/rime 子模块需替换小鹤官方方案 | Phase 1 阻塞 |
| Q-003 | NDK 29.0.14206865 和 CMake 3.22.1 是否已安装到本机 | Phase 0 验证中 |
| Q-004 | Gradle 镜像 (Tencent) 是否可访问 | Phase 0 编译时验证 |

---

*最后更新: 2026-11-25 by Antigravity*
