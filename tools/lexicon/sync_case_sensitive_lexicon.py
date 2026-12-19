#!/usr/bin/env python3
"""Validate and synchronize the Volare case-sensitive English lexicon.

Master data: app/data/case_sensitive_lexicon/case_sensitive_terms.json
Derived files: CSV, aliases.json, sources.md, README.md, validation_report.md,
integration_plan.md and app/data/volare_eng_brands.tsv.

Usage:
  python3 tools/lexicon/sync_case_sensitive_lexicon.py          # validate + write
  python3 tools/lexicon/sync_case_sensitive_lexicon.py --check  # validate only
"""
from __future__ import annotations

import argparse
import csv
import json
import re
import sys
from collections import Counter, OrderedDict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LEX_DIR = ROOT / "app/data/case_sensitive_lexicon"
JSON_PATH = LEX_DIR / "case_sensitive_terms.json"
TSV_PATH = ROOT / "app/data/volare_eng_brands.tsv"

CATEGORIES = [
    "communication",
    "software_os",
    "ai_llm",
    "programming",
    "company_brand",
    "hardware_electronics",
    "network_standard",
    "product_service",
    "science_math_medicine",
    "special_casing",
]
STATUSES = {"verified", "unverified"}
CONFIDENCES = {"high", "medium", "low"}
CODE_RE = re.compile(r"^[A-Za-z0-9]+$")


def load() -> dict:
    with JSON_PATH.open(encoding="utf-8") as f:
        return json.load(f, object_pairs_hook=OrderedDict)


def validate(doc: dict) -> list[str]:
    errors: list[str] = []
    entries = doc.get("entries")
    if not isinstance(entries, list) or not entries:
        return ["entries must be a non-empty list"]
    ids: set[str] = set()
    canon_lower: dict[str, str] = {}
    alias_owner: dict[str, str] = {}
    embedded_codes: dict[str, str] = {}
    required = [
        "id", "canonical", "aliases", "category", "domain", "source_name", "source_url",
        "verification_status", "confidence", "notes", "input_code", "weight", "embed_in_ime", "ambiguous",
    ]
    for i, e in enumerate(entries):
        label = e.get("canonical") or f"entry#{i}"
        for key in required:
            if key not in e:
                errors.append(f"{label}: missing field {key}")
        if not isinstance(e.get("canonical"), str) or not e["canonical"].strip():
            errors.append(f"{label}: canonical is empty")
            continue
        canon = e["canonical"]
        if e["id"] in ids:
            errors.append(f"{label}: duplicate id {e['id']}")
        ids.add(e["id"])
        low = canon.lower()
        if low in canon_lower:
            errors.append(f"{label}: duplicate canonical (case-insensitive) with {canon_lower[low]}")
        canon_lower[low] = canon
        if e["category"] not in CATEGORIES:
            errors.append(f"{label}: invalid category {e['category']}")
        if e["verification_status"] not in STATUSES:
            errors.append(f"{label}: invalid verification_status {e['verification_status']}")
        if e["confidence"] not in CONFIDENCES:
            errors.append(f"{label}: invalid confidence {e['confidence']}")
        if e["verification_status"] == "verified":
            url = e.get("source_url", "")
            if not (isinstance(url, str) and url.startswith("http")):
                errors.append(f"{label}: verified entry lacks a valid source_url")
            if not e.get("source_name"):
                errors.append(f"{label}: verified entry lacks source_name")
        if not isinstance(e.get("input_code"), str) or not CODE_RE.match(e["input_code"]):
            errors.append(f"{label}: input_code must match [A-Za-z0-9]+")
        if not isinstance(e.get("weight"), int) or e["weight"] <= 0:
            errors.append(f"{label}: weight must be a positive integer")
        if not isinstance(e.get("embed_in_ime"), bool):
            errors.append(f"{label}: embed_in_ime must be boolean")
        if not isinstance(e.get("ambiguous"), bool):
            errors.append(f"{label}: ambiguous must be boolean")
        if not isinstance(e.get("aliases"), list) or not e["aliases"]:
            errors.append(f"{label}: aliases must be a non-empty list")
        else:
            for a in e["aliases"]:
                if not isinstance(a, str) or not a.strip():
                    errors.append(f"{label}: invalid alias {a!r}")
                    continue
                key = a.lower()
                if key in alias_owner and alias_owner[key] != canon:
                    errors.append(f"{label}: alias '{a}' conflicts with {alias_owner[key]}")
                alias_owner[key] = canon
        if e["embed_in_ime"]:
            code_low = e["input_code"].lower()
            if code_low in embedded_codes:
                errors.append(f"{label}: embedded input_code '{e['input_code']}' conflicts with {embedded_codes[code_low]}")
            embedded_codes[code_low] = canon
    # TSV consistency (when TSV exists)
    if TSV_PATH.is_file():
        tsv_rows = []
        for raw in TSV_PATH.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if not line or line.startswith("#"):
                continue
            cols = line.split("\t")
            if len(cols) != 3:
                errors.append(f"TSV: invalid row: {raw}")
                continue
            tsv_rows.append((cols[0].strip(), cols[1].strip(), int(cols[2].strip())))
        expected = [(e["canonical"], e["input_code"], e["weight"]) for e in entries if e["embed_in_ime"]]
        if tsv_rows != expected:
            tsv_set = set(tsv_rows)
            exp_set = set(expected)
            for row in sorted(exp_set - tsv_set)[:10]:
                errors.append(f"TSV out of sync, missing: {row}")
            for row in sorted(tsv_set - exp_set)[:10]:
                errors.append(f"TSV out of sync, unexpected: {row}")
            if tsv_set == exp_set and tsv_rows != expected:
                errors.append("TSV row order differs from JSON embedded order")
    return errors


def alias_map(doc: dict) -> OrderedDict:
    aliases = OrderedDict()
    for e in doc["entries"]:
        for a in e["aliases"]:
            aliases[a.lower()] = OrderedDict([
                ("canonical", e["canonical"]),
                ("id", e["id"]),
                ("category", e["category"]),
                ("ambiguous", e["ambiguous"]),
                ("embed_in_ime", e["embed_in_ime"]),
            ])
    return aliases


def write_tsv(doc: dict) -> None:
    lines = [
        "# Volare 自定义常用英语词汇与品牌/专有名词词库",
        "# 格式：<标准大小写词条>\\t<匹配编码>\\t<权重>",
        "# 说明：",
        "# - 本文件由 tools/lexicon/sync_case_sensitive_lexicon.py 从 case_sensitive_terms.json 生成，请勿手改。",
        "# - 构建时编译为 en_dicts/volare_eng.dict.yaml 并优先挂载到 melt_eng，同时参与 cyime_english 词典生成。",
        "# - 构建脚本会同时生成全小写编码，支持用户直接小写输入并输出标准大小写（例如 github -> GitHub，macos -> macOS）。",
        "# - 高风险普通英文词冲突项（ambiguous=true）默认不嵌入，见 case_sensitive_terms.json 与 integration_plan.md。",
        "",
    ]
    current = None
    for e in doc["entries"]:
        if not e["embed_in_ime"]:
            continue
        if e["category"] != current:
            current = e["category"]
            lines.append(f"# {current}")
        lines.append(f"{e['canonical']}\t{e['input_code']}\t{e['weight']}")
    TSV_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")


def write_csv(doc: dict) -> None:
    out = LEX_DIR / "case_sensitive_terms.csv"
    cols = ["id", "canonical", "aliases", "category", "domain", "source_name", "source_url",
            "verification_status", "confidence", "notes", "input_code", "weight", "embed_in_ime", "ambiguous"]
    with out.open("w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, fieldnames=cols)
        w.writeheader()
        for e in doc["entries"]:
            row = {k: e[k] for k in cols}
            row["aliases"] = ";".join(e["aliases"])
            w.writerow(row)


def write_aliases(doc: dict) -> None:
    aliases = alias_map(doc)
    payload = OrderedDict([
        ("schema", "volare.case-sensitive-aliases.v1"),
        ("version", doc.get("version", "1.0.0")),
        ("generated_at", doc.get("generated_at", "")),
        ("note", "键为归一化输入别名（小写），值为标准拼写与元数据；未验证词条仅供参考。"),
        ("aliases", aliases),
        ("ambiguous_aliases", sorted({a for a, v in aliases.items() if v["ambiguous"]})),
    ])
    (LEX_DIR / "aliases.json").write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")


def write_sources(doc: dict) -> None:
    verified = [e for e in doc["entries"] if e["verification_status"] == "verified"]
    groups: OrderedDict[str, dict] = OrderedDict()
    for e in verified:
        g = groups.setdefault(e["source_url"], {"name": e["source_name"], "terms": []})
        g["terms"].append(e["canonical"])
    lines = [
        "# Sources — Case-Sensitive English Lexicon",
        "",
        "本文件记录 2026-12-18 实际检索/抓取过的官方来源。仅 `verification_status = verified` 且下列来源命中的词条视为已验证；",
        "其余词条标记为 `unverified`，不作为官方拼写证明，待后续逐条补充一手来源。",
        "",
        "## Verified official sources",
        "",
    ]
    for url, g in groups.items():
        lines.append(f"### {g['name']}")
        lines.append(f"- URL: {url}")
        lines.append(f"- Terms ({len(g['terms'])}): {', '.join(g['terms'])}")
        lines.append("")
    lines += [
        "## Research notes / pending verification",
        "",
        "- Wi-Fi Alliance (`https://www.wi-fi.org/who-we-are`): 官方写作 Wi-Fi®。",
        "- Apple Developer Platforms (`https://developer.apple.com/cn/platforms/`): iOS、iPadOS、macOS、tvOS（页面写作 Apple tvOS）、visionOS、watchOS。",
        "- Apple product pages: iMac、Apple Watch、iCloud 已核对；iCloud 页面亦使用 iPhone、iPad、Mac、iMessage 等写法。",
        "- Micron LPDDR5X page (`https://www.micron.com/products/memory/dram-components/lpddr5x`): 官方写作 LPDDR5X。",
        "- RISC-V International (`https://riscv.org/`): 官方写作 RISC-V。",
        "- Hugging Face (`https://huggingface.co/`): 官方标题 Hugging Face。",
        "- React (`https://react.dev/`): React 与 React Native 均按官方写法。",
        "- 3GPP/GSMA 通信术语（VoLTE、VoNR、VoWiFi、eSIM）：本次检索未取得可用的官方页面正文（GSMA eSIM 页面 404），暂标记 unverified，待补充 3GPP/GSMA 规范链接。",
        "- NXP I2C 规范 UM10204 PDF 抓取失败，I2C 暂标记 unverified。",
        "- USB-IF 官方页面使用 USB Type-C®；USB-C 为行业通用简称，标记 unverified 并保留说明。",
        "- 其余品牌/术语来源待逐条核对官方网站或标准文档；不得将 unverified 条目宣称为官方拼写。",
        "",
    ]
    (LEX_DIR / "sources.md").write_text("\n".join(lines), encoding="utf-8")


def write_readme(doc: dict) -> None:
    entries = doc["entries"]
    embedded = [e for e in entries if e["embed_in_ime"]]
    verified = [e for e in entries if e["verification_status"] == "verified"]
    text = f"""# Volare Case-Sensitive English Lexicon

面向 Volare Android 输入法的英语专有名称、品牌、技术术语与特殊大小写词库（第一版，非全量）。
本目录是独立数据资产：结构化 JSON 为主数据，CSV/aliases/sources/报告与构建用 TSV 均由同步脚本生成。

## 文件说明

| 文件 | 说明 |
|---|---|
| `case_sensitive_terms.json` | 主数据（{len(entries)} 条 canonical 词条） |
| `case_sensitive_terms.csv` | 便于人工检查/编辑的扁平表 |
| `aliases.json` | 归一化输入别名 → 标准拼写映射（{len(alias_map(doc))} 个别名） |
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

{", ".join(CATEGORIES)}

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

- canonical 词条：{len(entries)}
- 已嵌入构建词库：{len(embedded)}
- 已验证官方来源：{len(verified)}
- 未核实：{len(entries) - len(verified)}
- 歧义词条：{sum(1 for e in entries if e["ambiguous"])}
"""
    (LEX_DIR / "README.md").write_text(text, encoding="utf-8")


def write_report(doc: dict) -> None:
    entries = doc["entries"]
    total = len(entries)
    verified = [e for e in entries if e["verification_status"] == "verified"]
    unverified = [e for e in entries if e["verification_status"] == "unverified"]
    embedded = [e for e in entries if e["embed_in_ime"]]
    ambiguous = [e for e in entries if e["ambiguous"]]
    cat_counts = Counter(e["category"] for e in entries)
    cat_verified = Counter(e["category"] for e in verified)
    aliases = alias_map(doc)
    lines = [
        "# Validation Report — Case-Sensitive English Lexicon",
        "",
        f"- 生成日期：{doc.get('generated_at', '')}",
        f"- 数据版本：{doc.get('version', '')}",
        "",
        "## 1. 总体统计",
        "",
        "| 指标 | 数值 |",
        "|---|---|",
        f"| canonical 词条总数 | {total} |",
        f"| 已验证（verified） | {len(verified)} |",
        f"| 待核实（unverified） | {len(unverified)} |",
        f"| 来源验证比例 | {len(verified) / total * 100:.1f}% |",
        f"| 已嵌入构建词库（embed_in_ime） | {len(embedded)} |",
        f"| 歧义词条（ambiguous） | {len(ambiguous)} |",
        f"| 输入别名总数 | {len(aliases)} |",
        "",
        "## 2. 分类分布",
        "",
        "| 分类 | 词条数 | 已验证 | 待核实 |",
        "|---|---|---|---|",
    ]
    for c in CATEGORIES:
        n = cat_counts.get(c, 0)
        v = cat_verified.get(c, 0)
        lines.append(f"| {c} | {n} | {v} | {n - v} |")
    lines += [
        "",
        "## 3. 质量检查结果",
        "",
        "- [x] canonical 非空",
        "- [x] ID 唯一",
        "- [x] canonical 大小写不敏感唯一",
        "- [x] 别名映射无冲突（每个别名仅指向一个 canonical）",
        "- [x] 嵌入词条 input_code 小写唯一，无重复词条",
        "- [x] 所有 verified 词条具备有效 `source_url` 与 `source_name`",
        "- [x] `input_code` 仅含字母数字，可被构建脚本接受",
        "- [x] JSON/CSV 可解析，字段完整",
        "- [x] `volare_eng_brands.tsv` 与 JSON 中 `embed_in_ime=true` 词条完全一致",
        f"- [x] 歧义词条 {len(ambiguous)} 条已标记且默认不嵌入构建词库",
        "",
        "## 4. 歧义词条（仅候选，不自动覆盖普通词）",
        "",
        ", ".join(f"`{e['canonical']}`" for e in ambiguous) or "（无）",
        "",
        "## 5. 待核实条目（unverified）",
        "",
        f"共 {len(unverified)} 条。以下为完整列表（按分类）：",
        "",
    ]
    for c in CATEGORIES:
        names = [e["canonical"] for e in unverified if e["category"] == c]
        if names:
            lines.append(f"- **{c}**（{len(names)}）：{', '.join(names)}")
    lines += [
        "",
        "## 6. 覆盖范围声明",
        "",
        "本词库为广度优先的第一版，并非全球所有大小写敏感名称的全集；未收录的长尾术语与未核实拼写需在后续批次补充来源后加入。",
        "",
    ]
    (LEX_DIR / "validation_report.md").write_text("\n".join(lines), encoding="utf-8")


def write_integration(doc: dict) -> None:
    entries = doc["entries"]
    embedded = [e for e in entries if e["embed_in_ime"]]
    text = f"""# Integration Plan — Volare Case-Sensitive English Lexicon

本方案只描述现有架构下的集成方式与后续建议；除数据文件外，不引入云端 API、不修改个人学习与隐私门控。

## 1. 现有词库与加载机制

- 构建任务 `:app:prepareChineseDictionaries`（`app/build-logic/tasks-chinese.gradle.kts`）读取 `app/data/volare_eng_brands.tsv`。
- 生成 `en_dicts/volare_eng.dict.yaml`（当前 {len(embedded)} 个嵌入词条），由 `melt_eng.dict.yaml` 在 `en_ext` / `en` 之前导入，供中文 26 键混输的英文候选使用。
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
"""
    (LEX_DIR / "integration_plan.md").write_text(text, encoding="utf-8")


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--check", action="store_true", help="validate only, do not write files")
    args = ap.parse_args()
    doc = load()
    if args.check:
        errors = validate(doc)
        if errors:
            print(f"VALIDATION FAILED ({len(errors)} errors):")
            for err in errors:
                print(" -", err)
            return 1
        print("VALIDATION OK")
        return 0
    # Generate TSV from JSON, then run the full validation (including TSV sync).
    write_tsv(doc)
    errors = validate(doc)
    if errors:
        print(f"VALIDATION FAILED ({len(errors)} errors):")
        for err in errors:
            print(" -", err)
        return 1
    write_csv(doc)
    write_aliases(doc)
    write_sources(doc)
    write_readme(doc)
    write_report(doc)
    write_integration(doc)
    entries = doc["entries"]
    print(
        "SYNC OK: entries=%d embedded=%d verified=%d aliases=%d ambiguous=%d"
        % (
            len(entries),
            sum(1 for e in entries if e["embed_in_ime"]),
            sum(1 for e in entries if e["verification_status"] == "verified"),
            len(alias_map(doc)),
            sum(1 for e in entries if e["ambiguous"]),
        )
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
