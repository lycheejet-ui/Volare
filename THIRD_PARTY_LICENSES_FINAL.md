# THIRD_PARTY_LICENSES_FINAL.md
# Volare 第三方开源许可与知识产权合规清单

> 本项目仅作为个人自用输入法（`com.volare.ime`），完整保留所有上游及第三方开源许可证与版权归属声明。  
> 键盘交互与简洁主题（`VolareDesignSystem`）为 Volare 团队参照公开产品交互规律从零原创编写，**未复制**任何专有输入法闭源源码、商标品牌图标或受版权保护的资源资产。

| 组件 / 数据名称 | 原作者 / 维护组织 | 在 Volare 中的用途 | 许可证 | 项目地址 |
| --- | --- | --- | --- | --- |
| **CyIME** | Cyletix | 上游开源输入法基础框架（已保留 `NOTICE` 与 `LICENSE`） | **GPL-3.0** | https://github.com/Cyletix/CyIME |
| **Xime** | ximeiorg | CyIME 原始衍生起点 | **GPL-3.0** | https://github.com/ximeiorg/Xime |
| **librime** | 佛振 (lotem) & Rime 社区 | 核心拼音/双拼输入引擎与整句解码内核 | **BSD-3-Clause** | https://github.com/rime/librime |
| **雾凇拼音 (rime-ice)** | iDvel | 普通全拼词库与小鹤双拼挂载词典基础 | **GPL-3.0** | https://github.com/iDvel/rime-ice |
| **OpenCC** | BYVoid | 中文简繁字符转换 | **Apache-2.0** | https://github.com/BYVoid/OpenCC |
| **Unicode CLDR Emoji Short Names** | Unicode Consortium | Volare `EmojiSearchIndex` 离线中英文关键词索引参考数据源 | **Unicode License v3** | https://cldr.unicode.org/ |
| **ECDICT / CC-CEDICT** | skywind3000 / MDBG | 候选词英汉释义辅助展示 | **MIT / CC BY-SA 4.0** | https://github.com/skywind3000/ECDICT |
| **OkHttp / Okio** | Square | DeepSeek 官方 HTTPS API 后台客户端 | **Apache-2.0** | https://github.com/square/okhttp |
| **Jetpack Compose / AndroidX / Room 3 / Material 3** | Google AOSP | 键盘界面、设置导航与本机剪贴板数据库 | **Apache-2.0** | https://developer.android.com/jetpack |
| **Kotlin & Kotlinx Coroutines / Serialization** | JetBrains | 异步队列、协程调度与 JSON/YAML 数据模型 | **Apache-2.0** | https://kotlinlang.org/ |
| **Boost C++ Libraries** | Boost Community | `librime` C++ 编译期依赖 | **BSL-1.0** | https://www.boost.org/ |
| **LevelDB & Snappy** | Google | Rime 用户词库存储后端 | **BSD-3-Clause** | https://github.com/google/leveldb |
| **yaml-cpp & marisa-trie & openfst** | 各自开源作者 | Rime 配置解析与 Trie 词库索引结构 | **MIT / BSD-2-Clause / Apache-2.0** | 见上游子模块 `LICENSE` 文件 |
| **Sora Editor (Rosemoe)** | Rosemoe | 高级配置浏览/编辑辅助视图 | **LGPL-2.1** | https://github.com/Rosemoe/sora-editor |
| **Coil** | Coil Contributors | 图标及图片异步渲染 | **Apache-2.0** | https://github.com/coil-kt/coil |

> 注：以上列出之 GPL-3.0 / LGPL / Apache-2.0 / BSD / MIT / Unicode 许可证原文均保留于源码根目录及对应子模块目录中；已裁剪移除的模块（`sherpa-onnx`、PP-OCR、Firefox 离线翻译、日语词典等）对应资源与原生库已在构建配置中被排除。
