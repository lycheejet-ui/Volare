# DEPENDENCY_MAP.md
# Volare 依赖地图

> **版本**: 1.0.0 (Phase 0 — 2026-11-25)
> 记录所有 Git 子模块、Gradle 依赖、构建时下载和第三方许可证。

---

## 一、Git 子模块

| 子模块路径 | 仓库 URL | 分支/Tag | Volare 状态 | 许可证 |
|---|---|---|---|---|
| `app/src/main/jni/librime` | `https://github.com/ximeiorg/librime.git` | HEAD | **保留** (核心) | BSD-3-Clause |
| `app/src/main/jni/snappy` | `https://github.com/google/snappy.git` | HEAD | **保留** (librime 依赖) | BSD-3-Clause |
| `app/src/main/jni/librime-octagram` | `https://github.com/lotem/librime-octagram.git` | HEAD | **保留** (N-gram) | LGPL-3.0 |
| `app/src/main/jni/librime-predict` | `https://github.com/rime/librime-predict.git` | HEAD | **保留** (预测) | LGPL-3.0 |
| `app/src/main/jni/librime-lua` | `https://github.com/hchunhui/librime-lua.git` | HEAD | **Phase 1 移除** | MIT |
| `app/src/main/jni/librime-lua-deps` | `https://github.com/hchunhui/librime-lua.git` | thirdparty | **Phase 1 移除** | 多种 |
| `app/src/main/assets/rime` | `https://github.com/kingzcheung/rime-wubi.git` | HEAD | **Phase 1 替换** → 小鹤双拼 | 未知 |

> ⚠️ 子模块当前状态：**全部为空**（从 zip archive 提取）。Phase 0 任务之一是恢复。

---

## 二、Kotlin/JVM Gradle 依赖

> 来源：`gradle/libs.versions.toml`

### 核心框架

| 依赖 | 版本 | 许可证 |
|---|---|---|
| Kotlin | 2.4.20 | Apache-2.0 |
| Android Gradle Plugin | 9.1.0 | Apache-2.0 |
| Jetpack Compose BOM | (via AGP) | Apache-2.0 |
| Compose Runtime | - | Apache-2.0 |
| Compose UI | - | Apache-2.0 |
| Compose Foundation | - | Apache-2.0 |
| Compose Material3 | - | Apache-2.0 |
| AndroidX Core KTX | - | Apache-2.0 |
| AndroidX Lifecycle | - | Apache-2.0 |
| AndroidX Room | - | Apache-2.0 |

### 安全与加密

| 依赖 | 版本 | 许可证 |
|---|---|---|
| AndroidX Security Crypto (EncryptedSharedPreferences) | - | Apache-2.0 |

### 网络（Phase 2 DeepSeek）

| 依赖 | 版本 | 许可证 | 状态 |
|---|---|---|---|
| OkHttp / Ktor (待选) | - | Apache-2.0 | Phase 2 添加 |

---

## 三、构建时外部下载

> 来源：`build-logic/tasks-*.gradle.kts`

| 任务文件 | 下载来源 | 内容 | Volare 状态 |
|---|---|---|---|
| `tasks-native.gradle.kts` | Maven Central | ONNX Runtime AAR (`cylm` 依赖) | **保留** |
| `tasks-chinese.gradle.kts` | GitHub/CDN | 中文词库 (`rime_ice`) | **保留** |
| `tasks-word-association.gradle.kts` | GitHub/CDN | 词组联想字典 | **保留** |
| `tasks-t9-grammar.gradle.kts` | GitHub/CDN | 语法模型 | **保留** |
| `tasks-source-patches.gradle.kts` | 本地 `patches/` | `git apply` 补丁 | **保留** |
| `tasks-rime-manifest.gradle.kts` | 本地生成 | `rime-bundled-manifest.tsv`（已精简为仅中文） | **保留（已精简）** |
| `tasks-offline-translate.gradle.kts` | GitHub/ModelScope | 翻译模型与 `libcytranslate.so` | **Phase 1 已移除** |
| `tasks-japanese.gradle.kts` | GitHub | 日语资源与 `libCyAzooKey.so` | **Phase 1 已移除** |
| `tasks-speech.gradle.kts` | GitHub | `sherpa-onnx` AAR 与 `silero_vad.onnx` | **Phase 1 已移除** |
| `tasks-stroke.gradle.kts` | GitHub | 笔画输入方案 | **Phase 1 已移除** |
| `tasks-cangjie.gradle.kts` | GitHub | 仓颉输入方案 | **Phase 1 已移除** |
| `tasks-plugin-dev.gradle.kts` / `preparePluginMarket` | 本地 `store/plugins` | 插件商店资产 | **Phase 1 已移除** |

> ⚠️ 注意：`tasks-source-patches.gradle.kts` 使用 `git apply`，需要工作目录有 `.git`。
> Phase 0 需初始化 `volare-dev` 的 git 仓库，或绕过此任务。

---

## 四、主许可证

| 组件 | 许可证 |
|---|---|
| CyIME-main 主代码 | GPL-3.0 |
| CyIME 词库/资源 | CC BY-NC-SA 4.0（部分） |
| librime | BSD-3-Clause |
| snappy | BSD-3-Clause |
| librime-octagram | LGPL-3.0 |
| librime-predict | LGPL-3.0 |
| librime-lua | MIT |
| Jetpack Compose / AndroidX | Apache-2.0 |
| Kotlin | Apache-2.0 |

> **合规要求**:
> - 个人自用：GPL-3.0 和 CC BY-NC-SA 4.0 均满足
> - 保留：`LICENSE`、`NOTICE.txt`、`app/src/main/assets/licenses/`
> - 不得删除 attribution 文件
> - 不得公开发布（已在 FD-2 冻结决策中确认）

---

## 五、待确认依赖状态

| 项目 | 待确认内容 |
|---|---|
| 子模块具体 commit | Phase 0 恢复后记录 HEAD commit |
| `rime-wubi` 许可证 | 恢复后检查 LICENSE 文件 |
| 小鹤双拼官方方案许可证 | Phase 1 替换前检查 |
| `tasks-native.gradle.kts` 下载 URL 可访问性 | Phase 0 编译时验证 |

---

*最后更新: 2026-11-25 by Antigravity*
