#!/usr/bin/env python3
"""Builds and runs the C++ Xiaohe lattice decoder benchmark against real rime_ice dictionaries."""
from __future__ import annotations

import json
import math
import subprocess
import sys
from collections import defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
LAB = Path(__file__).resolve().parent
CORPUS_PATH = LAB / "xiaohe_typo_corpus.json"
BENCH_CC = LAB / "xiaohe_bench.cc"
DECODER_CC = ROOT / "app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc"
DECODER_INC = ROOT / "app/src/main/jni/cyime_rime"
BIN_PATH = Path("/tmp/xiaohe_bench")
TSV_PATH = Path("/tmp/xiaohe_cases.tsv")

DICT_CANDIDATES = [
    ROOT / "app/build/generated/chinese-assets/rime_ice/cn_dicts/8105.dict.yaml",
    ROOT / "app/build/generated/chinese-assets/rime_ice/cn_dicts/base.dict.yaml",
    ROOT / "app/build/generated/chinese-assets/rime_ice/cyime_terms.dict.yaml",
]


def percentile(values: list[float], p: float) -> float:
    if not values:
        return 0.0
    s = sorted(values)
    idx = min(len(s) - 1, max(0, int(math.ceil(len(s) * p)) - 1))
    return s[idx]


def main() -> int:
    dicts = [str(p) for p in DICT_CANDIDATES if p.is_file()]
    if not dicts:
        print("ERROR: No rime_ice dictionaries found under app/build/generated/chinese-assets", file=sys.stderr)
        return 1

    corpus = json.loads(CORPUS_PATH.read_text(encoding="utf-8"))
    lines = []
    for c in corpus["cases"]:
        seq = c.get("touch_seq") or c["input"]
        lines.append("\t".join([
            c["id"],
            c["category"],
            seq,
            c["expected"],
            c.get("fuzzy", ""),
            c.get("left_context", ""),
        ]))
    TSV_PATH.write_text("\n".join(lines) + "\n", encoding="utf-8")

    cmd_compile = [
        "arch", "-arm64", "clang++", "-O2", "-std=c++17",
        f"-I{DECODER_INC}",
        str(BENCH_CC),
        str(DECODER_CC),
        "-o", str(BIN_PATH),
    ]
    subprocess.run(cmd_compile, check=True)

    proc = subprocess.run(
        [str(BIN_PATH), ",".join(dicts), str(TSV_PATH)],
        capture_output=True, text=True, check=True,
    )
    if proc.stderr:
        print(proc.stderr.strip(), file=sys.stderr)

    rows = []
    for raw in proc.stdout.splitlines():
        if not raw.strip():
            continue
        cols = raw.split("\t")
        while len(cols) < 14:
            cols.append("")
        rows.append({
            "id": cols[0],
            "category": cols[1],
            "raw_keys": cols[2],
            "expected": cols[3],
            "base_rank": int(cols[4]),
            "new_rank": int(cols[5]),
            "base_corr": int(cols[6]) == 1,
            "new_corr": int(cols[7]) == 1,
            "base_us": int(cols[8]),
            "new_us": int(cols[9]),
            "states": int(cols[10]),
            "base_top1": cols[11],
            "new_top1": cols[12],
            "new_tags": cols[13],
        })

    by_cat = defaultdict(list)
    for r in rows:
        by_cat[r["category"]].append(r)

    def summarize(subset: list[dict]):
        n = len(subset)
        b_top1 = sum(1 for r in subset if r["base_rank"] == 1)
        n_top1 = sum(1 for r in subset if r["new_rank"] == 1)
        b_top3 = sum(1 for r in subset if 1 <= r["base_rank"] <= 3)
        n_top3 = sum(1 for r in subset if 1 <= r["new_rank"] <= 3)
        # Avg selections: 1 if top1, 2 if top2-3, 4 if missed (fallback)
        b_kspc = sum((1 if r["base_rank"] == 1 else (r["base_rank"] if 1 <= r["base_rank"] <= 3 else 4)) for r in subset) / max(1, n)
        n_kspc = sum((1 if r["new_rank"] == 1 else (r["new_rank"] if 1 <= r["new_rank"] <= 3 else 4)) for r in subset) / max(1, n)
        return n, b_top1 / n * 100, b_top3 / n * 100, n_top1 / n * 100, n_top3 / n * 100, b_kspc, n_kspc

    print(f"Total cases evaluated: {len(rows)}")
    print(f"{'Category':<24} {'N':>4} | {'Base T1':>8} {'Base T3':>8} | {'New T1':>8} {'New T3':>8} | {'BaseSel':>7} {'NewSel':>7}")
    print("-" * 92)
    for cat in sorted(by_cat.keys()):
        n, bt1, bt3, nt1, nt3, bk, nk = summarize(by_cat[cat])
        print(f"{cat:<24} {n:>4} | {bt1:>7.1f}% {bt3:>7.1f}% | {nt1:>7.1f}% {nt3:>7.1f}% | {bk:>7.2f} {nk:>7.2f}")

    clean = by_cat.get("normal_clean", [])
    typos = [r for r in rows if r["category"] != "normal_clean"]

    false_corr = [r for r in clean if r["new_corr"] and r["new_rank"] != 1]
    false_corr_rate = (len(false_corr) / len(clean) * 100.0) if clean else 0.0

    _, b_rec1, b_rec3, n_rec1, n_rec3, bk, nk = summarize(typos)
    lat_ms = [r["new_us"] / 1000.0 for r in rows]
    base_ms = [r["base_us"] / 1000.0 for r in rows]

    print("\n=== Overall Summary ===")
    print(f"Normal Clean Cases       : {len(clean)}")
    print(f"Normal Clean Top-1       : {sum(1 for r in clean if r['new_rank'] == 1)}/{len(clean)} ({(sum(1 for r in clean if r['new_rank'] == 1)/max(1,len(clean))*100):.2f}%)")
    print(f"Normal False-Corr Rate   : {len(false_corr)}/{len(clean)} ({false_corr_rate:.2f}%)  [Target < 1.00%]")
    print(f"Typo Cases               : {len(typos)}")
    print(f"Baseline Typo Recovery   : Top-1 {b_rec1:.2f}%, Top-3 {b_rec3:.2f}% (Avg Sel={bk:.2f})")
    print(f"Volare Typo Recovery     : Top-1 {n_rec1:.2f}%, Top-3 {n_rec3:.2f}% (Avg Sel={nk:.2f})")
    print(f"Baseline Latency (ms)    : P50={percentile(base_ms, 0.50):.3f}ms, P95={percentile(base_ms, 0.95):.3f}ms")
    print(f"Volare Latency (ms)      : P50={percentile(lat_ms, 0.50):.3f}ms, P95={percentile(lat_ms, 0.95):.3f}ms, P99={percentile(lat_ms, 0.99):.3f}ms, Max={max(lat_ms):.3f}ms [Target P95 <= 100ms]")

    if false_corr:
        print("\nFalse corrections on normal_clean:")
        for r in false_corr[:15]:
            print(f"  {r['id']} input={r['raw_keys']} expected={r['expected']} got={r['new_top1']} tags={r['new_tags']}")

    missed_typos = [r for r in typos if not (1 <= r["new_rank"] <= 3)]
    if missed_typos:
        print(f"\nSample missed typos ({len(missed_typos)} total, showing up to 15):")
        for r in missed_typos[:15]:
            print(f"  [{r['category']}] {r['id']} input={r['raw_keys']} expected={r['expected']} got={r['new_top1']} tags={r['new_tags']}")

    return 0


if __name__ == "__main__":
    raise SystemExit(main())
