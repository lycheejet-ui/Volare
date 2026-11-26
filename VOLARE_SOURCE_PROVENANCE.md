# Volare Source Provenance

本文档记录 Volare 的上游源码来源、基线版本、子模块与第三方许可证归属边界。

## 1. 上游基线信息

- **上游项目**：`Cyletix/CyIME`
- **基线版本标签**：`1.15.107`
- **基线提交**：`70b7bc8`
- **开发工作副本**：`/Users/JethroLai/Downloads/volāre/volare-dev`
- **只读上游目录**：`/Users/JethroLai/Downloads/volāre/CyIME-main`（严格只读参考，禁止任何修改或写入）

## 2. 品牌与包标识决策

- **应用展示名**：`Volare`
- **Android `applicationId`**：`com.volare.ime`（个人自用，不公开发布，不上传任何商店/远程仓库）
- **内部 Kotlin package / namespace / JNI 符号**：按 Phase 0 冻结策略暂保留 CyIME 原命名（`com.kingzcheung.xime` 及现有 `libcyime*.so` JNI 符号），以降低跨层迁移与 C++ 原生符号风险。

## 3. 子模块与核心三方组件

| 子模块 / 路径 | 用途 | 许可证 |
| :--- | :--- | :--- |
| `app/src/main/jni/librime` | Rime 输入法核心引擎 | BSD-3-Clause |
| `app/src/main/jni/librime-lua-deps` | Rime Lua 依赖组件（编译链关联） | BSD / MIT / LGPL 等原仓库声明 |
| `app/src/main/jni/librime-octagram` | Rime N-gram / Octagram 整句模型 | GPL-3.0 |
| `app/src/main/assets/rime` | 默认雾凇词库与小鹤/全拼方案配置 | MIT / GPL / 原方案声明 |
| `THIRD_PARTY_LICENSES_FINAL.md` | 完整三方依赖、Emoji 数据及 DeepSeek API 协议归属 | 多许可证（已完整保留） |

## 4. 数据与词库来源

- **小鹤双拼与全拼词库**：源自 `rime-ice` / 上游 CyIME `assets/rime` 数据。
- **离线 Emoji 与关键词数据**：源自 Unicode CLDR 语义索引裁剪后的离线映射（详见 [THIRD_PARTY_LICENSES_FINAL.md](file:///Users/JethroLai/Downloads/vol%C4%81re/volare-dev/THIRD_PARTY_LICENSES_FINAL.md)）。
- **云端推理接口**：可选集成 DeepSeek 官方 OpenAI 兼容 Chat Completions API（`https://api.deepseek.com` / `deepseek-flash`，默认关闭）。
