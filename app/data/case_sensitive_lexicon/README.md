# Volare Case-Sensitive English Lexicon

面向 Volare Android 输入法的英语专有名称、品牌、技术术语与特殊大小写词库（第一版，非全量）。
本目录是独立数据资产：结构化 JSON 为主数据，CSV/aliases/sources/报告与构建用 TSV 均由同步脚本生成。

## 文件说明

| 文件 | 说明 |
|---|---|
| `case_sensitive_terms.json` | 主数据（328 条 canonical 词条） |
| `case_sensitive_terms.csv` | 便于人工检查/编辑的扁平表 |
| `aliases.json` | 归一化输入别名 → 标准拼写映射（346 个别名） |
| `sources.md` | 已验证官方来源与待复核说明 |
| `validation_report.md` | 统计、重复/冲突检查与未核实条目 |
| `integration_plan.md` | 与 Volare 现有词库/排序/学习机制的集成方案 |
| `app/data/volare_eng_brands.tsv` | 由 `embed_in_ime=true` 词条生成的构建输入 |

## 字段含义

- `id`：唯一 ID（类别前缀 + 序号）
- `canonical`：官方/规范标准拼写
- `aliases`：小写归一化输入别名（含编码、去标点形式等）
- `category` / `domain`：分类与专业领域
- `source_name` / `source_url`：来源名称与可追溯链接
- `verification_status`：`verified`（已核对官方来源）/ `unverified`（待核实）
- `confidence`：`high` / `medium` / `low`
- `notes`：拼写说明、歧义或待办说明
- `input_code`：构建用 Rime 输入码（仅字母数字）
- `weight`：词典权重（仅对嵌入词条生效）
- `embed_in_ime`：是否写入 `volare_eng_brands.tsv`（默认不嵌入高风险歧义词与数字/短缩写）
- `ambiguous`：是否与普通英文词或短缩写存在歧义

## 分类体系

communication, software_os, ai_llm, programming, company_brand, hardware_electronics, network_standard, product_service, science_math_medicine, special_casing

## 匹配与输出约定

1. 匹配忽略大小写；输出严格保留 `canonical`。
2. 构建时对 `input_code` 自动派生全小写编码（如 `github` → `GitHub`、`nodejs` → `Node.js`）。
3. 含空格、连字符、点号的官方名称通过去掉标点的 `input_code` 输入（如 `HuggingFace` → `Hugging Face`、`RISCV` → `RISC-V`）。
4. `ambiguous=true` 的高风险词默认不写入构建词库，避免覆盖普通英文词；候选式集成见 `integration_plan.md`。
5. `unverified` 词条不代表官方拼写已被证实，后续需逐条补来源。

## 更新方法

1. 编辑 `app/data/case_sensitive_lexicon/case_sensitive_terms.json`（新增词条需填全部字段；保持 ID、canonical、别名唯一）。
2. 运行校验与同步：
   `python3 tools/lexicon/sync_case_sensitive_lexicon.py`
   （仅校验不写入：`python3 tools/lexicon/sync_case_sensitive_lexicon.py --check`）
3. 同步脚本会重写 CSV、aliases.json、sources.md、README.md、validation_report.md、integration_plan.md 与 `app/data/volare_eng_brands.tsv`。
4. 运行相关单测与构建：
   `./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.settings.CaseSensitiveLexiconTest" --tests "com.kingzcheung.xime.VolareV160FixesTest" --offline --console=plain`

## 当前统计

- canonical 词条：328
- 已嵌入构建词库：312
- 已验证官方来源：53
- 未核实：275
- 歧义词条：18
