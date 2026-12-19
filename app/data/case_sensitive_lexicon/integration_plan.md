# Integration Plan — Volare Case-Sensitive English Lexicon

本方案只描述现有架构下的集成方式与后续建议；除数据文件外，不引入云端 API、不修改个人学习与隐私门控。

## 1. 现有词库与加载机制

- 构建任务 `:app:prepareChineseDictionaries`（`app/build-logic/tasks-chinese.gradle.kts`）读取 `app/data/volare_eng_brands.tsv`。
- 生成 `en_dicts/volare_eng.dict.yaml`（当前 312 个嵌入词条），由 `melt_eng.dict.yaml` 在 `en_ext` / `en` 之前导入，供中文 26 键混输的英文候选使用。
- 同一 TSV 的 `brandOverrides` 参与 `cyime_english.dict.yaml` 生成（英文单词方案，权重来自 `english.txt` 词频与品牌权重取大）。
- 本次构建脚本修正：`cyimeEnglishWords` 现在使用 TSV 的 `input_code` 小写作为品牌覆盖行编码，因此 `Node.js`、`VS Code`、`React Native`、`Hugging Face` 等带空格/点号的 canonical 也可通过连续字母输入命中。

## 2. 推荐存储格式与运行时查找

- **主数据**：`app/data/case_sensitive_lexicon/case_sensitive_terms.json`（结构化、可校验、可生成别名表）。
- **运行时**：继续使用 Rime 原生 `table_translator` 词典（`volare_eng` / `cyime_english`），无需新增 Kotlin 侧索引或内存常驻结构；离线可用。
- **输入码约束**：Rime `melt_eng` / `cyime_english` 的 speller alphabet 目前只含字母（cyime_english 额外含撇号），因此 `input_code` 仅使用字母数字，带空格/点号/连字符的 canonical 通过去标点别名编码输入；含数字的编码（如 `LPDDR5X`、`IPv4`、`FR1`）已写入词典，但在纯字母组字路径中的可输入性需真机/运行时确认。
- **内存与加载开销**：新增词条为静态文本词典，量级约数百行，相对现有 2 万级英文词库可忽略；不增加启动期 Kotlin 常驻对象。

## 3. 候选排序与歧义处理

- 现有 `volare_eng` 使用正权重排在 `en_ext`/`en`（默认 0 权重）之前，适合专有名词优先展示；但会与普通英文词冲突。
- 本次已把与内置 `english.txt` 冲突的高风险词（`Chrome`、`Cursor`、`Finder`、`Zoom`、`Unity`、`Notion`、`Ruby`、`ARM`、`Outlook`、`Thread`、`Matter`）标记 `ambiguous=true` 且 `embed_in_ime=false`，避免覆盖普通词。
- 后续候选式集成建议（需确认后再改核心逻辑）：
  1. 为 `ambiguous=true` 词条单独生成低权重候选表，导入顺序放在 `en` 之后，使普通英文词保持首选、品牌词仅作为后续候选。
  2. 在 `cyimeEnglishWords` 中跳过歧义词的 `brandOverrides` 拼写覆盖，只追加低权重候选。
  3. 用户主动选择过的拼写继续由 Rime 用户词典（`enable_user_dict` / `cyime_en_memory`）记录并优先，不影响现有个人词频学习。
- 现有既有词条 `Apple`、`Java`、`Python`、`Swift`、`Pixel`、`Windows`、`Rust` 也在 JSON 中标记 `ambiguous=true`，但为保持既有输入体验暂保留嵌入；是否改为候选式需产品确认。

## 4. 个人学习与隐私边界

- 词库只影响候选生成，不读取、不上传任何输入内容；`unverified` 词条不联网校验。
- 不修改密码框、`IME_FLAG_NO_PERSONALIZED_LEARNING`、剪贴板搜索、暂停/停止等隐私门控。
- 用户选词学习仍由既有 Rime 用户词典与英文记忆机制处理，与词库静态权重互不覆盖。

## 5. 离线与更新

- 全部数据随 APK 打包，离线运行；不引入云端 API。
- 更新流程：编辑 `case_sensitive_terms.json` → 运行 `python3 tools/lexicon/sync_case_sensitive_lexicon.py` 校验并同步派生文件与 TSV → 运行 `CaseSensitiveLexiconTest` 与 `VolareV160FixesTest` → 构建验证。
