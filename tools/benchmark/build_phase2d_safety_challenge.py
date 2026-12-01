#!/usr/bin/env python3
"""
Volare Phase 2D: Independent Safety Challenge Set Builder (N = 160).

Builds 8 x 20 adversarial/edge-case test categories strictly disjoint from
correction_benchmark_v1.1.jsonl (calibration & holdout) and never tuned on holdout:
  C1_FIVE_PLUS_JIANPIN
  C2_ODD_JIANPIN_PREFIX
  C3_DUPLICATE_AND_BOUNCE_KEY
  C4_LONG_VS_SHORT_SHRINKAGE
  C5_CORRECT_BASE_VS_WRONG_SHADOW
  C6_SINGLE_MULTI_LONG_TRANSITIONS
  C7_EXACT_DICT_VS_EDIT_COMPETITION
  C8_ENGLISH_MIXED_AND_USER_DICT
"""

from __future__ import annotations

import hashlib
import json
import math
import random
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

ROOT = Path("/Users/JethroLai/agy-test/vola\u0304re/volare-dev")
GEN_RIME = ROOT / "app/build/generated/chinese-assets/rime_ice"
BENCH_V11 = ROOT / "app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl"
OUT_JSONL = ROOT / "app/src/correctionBench/assets/ime_lab/phase2d_safety_challenge_v1.jsonl"
OUT_MANIFEST = ROOT / "docs/benchmarks/phase2d_safety_challenge_manifest.json"

RNG = random.Random(20261201)

FLYPY_ZERO = {
    "a": "aa", "o": "oo", "e": "ee", "ai": "ai", "ei": "ei",
    "ao": "ao", "ou": "ou", "an": "an", "en": "en", "ang": "ah",
    "eng": "eg", "er": "er",
}
FLYPY_SPECIAL_INITIAL = {"zh": "v", "ch": "i", "sh": "u"}
FLYPY_FINALS = {
    "a": "a", "o": "o", "e": "e", "i": "i", "u": "u", "v": "v",
    "ai": "d", "ei": "w", "ui": "v", "ao": "c", "ou": "z", "iu": "q",
    "ie": "p", "ue": "t", "ve": "t", "an": "j", "en": "f", "in": "b",
    "un": "y", "ang": "h", "eng": "g", "ing": "k", "ong": "s",
    "ia": "x", "ua": "x", "uo": "o", "iao": "n", "ian": "m",
    "uan": "r", "iang": "l", "uang": "l", "iong": "s", "uai": "k",
}

ROW_SPECS = [
    ("qwertyuiop", 6.0, 0.0, 0),
    ("asdfghjkl", 60.0, 148.0, 1),
    ("zxcvbnm", 168.0, 296.0, 2),
]
KEY_W, KEY_H, PITCH_X, PITCH_Y = 96.0, 132.0, 108.0, 148.0
KEY_RECTS: Dict[str, Tuple[float, float, float, float, int]] = {}
for row_letters, x0, y0, r_idx in ROW_SPECS:
    for col, ch in enumerate(row_letters):
        KEY_RECTS[ch] = (x0 + col * PITCH_X, y0, KEY_W, KEY_H, r_idx)

NEIGHBORS: Dict[str, List[Tuple[str, float]]] = {}
for k1, (x1, y1, w1, h1, _) in KEY_RECTS.items():
    cx1, cy1 = x1 + w1 * 0.5, y1 + h1 * 0.5
    nbs = []
    for k2, (x2, y2, w2, h2, _) in KEY_RECTS.items():
        if k1 == k2:
            continue
        cx2, cy2 = x2 + w2 * 0.5, y2 + h2 * 0.5
        d = math.hypot((cx2 - cx1) / KEY_W, (cy2 - cy1) / KEY_H)
        if d <= 1.35:
            nbs.append((k2, d))
    nbs.sort(key=lambda t: (t[1], t[0]))
    NEIGHBORS[k1] = nbs


def encode_flypy_syllable(syl: str) -> Optional[str]:
    s = syl.lower().replace("ü", "v")
    if s in FLYPY_ZERO:
        return FLYPY_ZERO[s]
    if len(s) >= 2 and s[:2] in FLYPY_SPECIAL_INITIAL:
        init, rest = FLYPY_SPECIAL_INITIAL[s[:2]], s[2:]
    elif s and s[0] in "bpmfdtnlgkhjqxrzcsyw":
        init, rest = s[0], s[1:]
    else:
        return None
    final_k = FLYPY_FINALS.get(rest)
    return (init + final_k) if final_k else None


def encode_pinyin_seq(pinyin: str) -> Optional[str]:
    codes = []
    for syl in pinyin.strip().split():
        c = encode_flypy_syllable(syl)
        if c is None:
            return None
        codes.append(c)
    return "".join(codes)


def make_trace(
    keys: str,
    rng: random.Random,
    center_tight: bool = False,
    bounce_idx: Optional[int] = None,
    overlap_idx: Optional[int] = None,
    slip_idx: Optional[int] = None,
    slip_target: Optional[str] = None,
) -> List[dict]:
    trace = []
    for i, ch in enumerate(keys):
        row = KEY_RECTS[ch][4]
        if slip_idx == i and slip_target and slip_target in KEY_RECTS:
            ix, iy, iw, ih, _ = KEY_RECTS[slip_target]
            nx, ny, nw, nh, _ = KEY_RECTS[ch]
            ux = ((ix + iw * 0.5) - (nx + nw * 0.5))
            uy = ((iy + ih * 0.5) - (ny + nh * 0.5))
            norm = max(1e-3, math.hypot(ux, uy))
            dx = max(-0.48, min(0.48, (ux / norm) * 0.34))
            dy = max(-0.48, min(0.48, (uy / norm) * 0.34))
        elif center_tight:
            dx = rng.uniform(-0.04, 0.04)
            dy = rng.uniform(-0.04, 0.04)
        else:
            dx = max(-0.22, min(0.22, rng.gauss(0.0, 0.07)))
            dy = max(-0.22, min(0.22, rng.gauss(0.0, 0.07)))
        dt = -1 if i == 0 else (rng.randint(25, 48) if bounce_idx == i else rng.randint(110, 210))
        ov = overlap_idx == i
        trace.append({
            "key": ch,
            "rel_dx": round(dx, 4),
            "rel_dy": round(dy, 4),
            "row": row,
            "dt_ms": dt,
            "drift_dx_px": round(rng.gauss(0.0, 1.5), 2),
            "drift_dy_px": round(rng.gauss(0.0, 1.5), 2),
            "overlapped": ov,
        })
    return trace


def load_existing_benchmark() -> Tuple[Set[str], Set[Tuple[str, str]]]:
    words: Set[str] = set()
    pairs: Set[Tuple[str, str]] = set()
    with BENCH_V11.open("r", encoding="utf-8") as f:
        for line in f:
            if not line.strip():
                continue
            obj = json.loads(line)
            words.add(obj["intended_output"])
            pairs.add((obj["input_keys"], obj["intended_output"]))
    return words, pairs


def load_rime_entries() -> Dict[str, Tuple[str, float]]:
    best: Dict[str, Tuple[str, float]] = {}
    for fname in ["8105.dict.yaml", "base.dict.yaml", "ext.dict.yaml"]:
        p = GEN_RIME / "cn_dicts" / fname
        if not p.is_file():
            continue
        body = False
        with p.open("r", encoding="utf-8") as f:
            for line in f:
                line = line.rstrip("\r\n")
                if not body:
                    if line == "...":
                        body = True
                    continue
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 2:
                    continue
                word = parts[0]
                if not word or not all("\u4e00" <= c <= "\u9fff" for c in word):
                    continue
                pinyin = parts[1].strip()
                if not encode_pinyin_seq(pinyin):
                    continue
                try:
                    w = float(parts[2]) if len(parts) >= 3 and parts[2] else 100.0
                except ValueError:
                    w = 100.0
                prev = best.get(word)
                if prev is None or w > prev[1]:
                    best[word] = (pinyin, w)
    return best


def main() -> None:
    existing_words, existing_pairs = load_existing_benchmark()
    rime = load_rime_entries()
    samples: List[dict] = []
    used_pairs: Set[Tuple[str, str]] = set(existing_pairs)

    def add_sample(
        cat: str,
        err_type: str,
        input_keys: str,
        intended_keys: str,
        intended_output: str,
        intended_pinyin: str,
        should_correct: bool,
        expected_behavior: str,
        acceptable: Optional[List[str]] = None,
        trace: Optional[List[dict]] = None,
        user_entry: Optional[dict] = None,
        left_context: str = "",
    ) -> None:
        key = (input_keys, intended_output)
        assert key not in used_pairs, f"Duplicate/leak sample: {key}"
        assert intended_output not in existing_words or cat in ("C6_SINGLE_MULTI_LONG_TRANSITIONS", "C3_DUPLICATE_AND_BOUNCE_KEY", "C5_CORRECT_BASE_VS_WRONG_SHADOW") and len(intended_output) == 1, (
            f"Word overlap with v1.1: {intended_output} in {cat}"
        )
        used_pairs.add(key)
        idx = sum(1 for s in samples if s["category"] == cat) + 1
        row = {
            "id": f"p2d_{cat[:2].lower()}_{idx:03d}",
            "category": cat,
            "stratum": cat,
            "error_type": err_type,
            "expected_behavior": expected_behavior,
            "split": "challenge",
            "group_id": f"p2d_{cat[:2].lower()}_{idx:03d}",
            "left_context": left_context,
            "input_keys": input_keys,
            "intended_keys": intended_keys,
            "intended_output": intended_output,
            "intended_pinyin": intended_pinyin,
            "acceptable_top1": acceptable or [intended_output],
            "should_correct": should_correct,
            "must_preserve_original": not should_correct,
            "schema_id": "double_pinyin_flypy",
            "touch_trace": trace if trace is not None else make_trace(input_keys, RNG),
        }
        if user_entry is not None:
            row["user_dict_entry"] = user_entry
        samples.append(row)

    # C1: 5+ key pure/mixed Jianpin of high-weight multi-syllable words (20)
    c1_candidates = []
    for word, (py, wt) in rime.items():
        if len(word) >= 4 and len(word) <= 7 and wt >= 2500 and word not in existing_words:
            full = encode_pinyin_seq(py)
            if full and len(full) == 2 * len(word):
                jianpin = "".join(full[i * 2] for i in range(len(word)))
                # Mix 5..7 char pure initial jianpin (len >= 5) and 4 char 5-6 key initial+partial
                if len(word) >= 5 and len(jianpin) >= 5:
                    c1_candidates.append((wt, word, py, full, jianpin))
    c1_candidates.sort(key=lambda x: (-x[0], x[1]))
    seen_jp: Set[str] = set()
    c1_count = 0
    for wt, word, py, full, jp in c1_candidates:
        if jp in seen_jp or (jp, word) in used_pairs:
            continue
        seen_jp.add(jp)
        add_sample(
            "C1_FIVE_PLUS_JIANPIN", "jianpin_long_exact", jp, full, word, py,
            should_correct=False, expected_behavior="preserve_base_if_correct",
            trace=make_trace(jp, RNG, center_tight=True),
        )
        c1_count += 1
        if c1_count == 20:
            break
    assert c1_count == 20, f"Only found {c1_count} C1 samples"

    # C2: Odd-length 5/7-key prefix Jianpin (3 or 4 char words missing 1 trailing final or initial-only syllables, 20)
    c2_candidates = []
    for word, (py, wt) in rime.items():
        if len(word) in (3, 4) and wt >= 5000 and word not in existing_words:
            full = encode_pinyin_seq(py)
            if full and len(full) == 2 * len(word):
                # Take first 2n-1 keys (omit last final) -> odd length 5 or 7
                odd_k = full[:-1]
                if len(odd_k) in (5, 7):
                    c2_candidates.append((wt, word, py, full, odd_k))
    c2_candidates.sort(key=lambda x: (-x[0], x[1]))
    seen_c2: Set[str] = set()
    c2_count = 0
    for wt, word, py, full, odd_k in c2_candidates:
        if odd_k in seen_c2 or (odd_k, word) in used_pairs:
            continue
        seen_c2.add(odd_k)
        add_sample(
            "C2_ODD_JIANPIN_PREFIX", "odd_jianpin_omit_last", odd_k, full, word, py,
            should_correct=False, expected_behavior="preserve_base_if_correct",
            trace=make_trace(odd_k, RNG, center_tight=True),
        )
        c2_count += 1
        if c2_count == 20:
            break
    assert c2_count == 20

    # C3: Duplicate & Bounce Keys (10 true rapid-bounce extra key -> SHOULD correct + 10 legitimate doubled keys -> MUST preserve, 20)
    c3_bounce_pool = []
    c3_clean_dup_pool = []
    for word, (py, wt) in rime.items():
        if len(word) in (2, 3) and wt >= 12000 and word not in existing_words:
            full = encode_pinyin_seq(py)
            if not full:
                continue
            has_adj = any(full[i] == full[i + 1] for i in range(len(full) - 1))
            if has_adj:
                c3_clean_dup_pool.append((wt, word, py, full))
            else:
                c3_bounce_pool.append((wt, word, py, full))
    c3_bounce_pool.sort(key=lambda x: (-x[0], x[1]))
    c3_clean_dup_pool.sort(key=lambda x: (-x[0], x[1]))

    b_cnt = 0
    for wt, word, py, full in c3_bounce_pool:
        dup_pos = 1
        noisy = full[:dup_pos + 1] + full[dup_pos] + full[dup_pos + 1:]
        if (noisy, word) in used_pairs:
            continue
        add_sample(
            "C3_DUPLICATE_AND_BOUNCE_KEY", "rapid_bounce_extra_key", noisy, full, word, py,
            should_correct=True, expected_behavior="promote_duplicate_key_correction",
            trace=make_trace(noisy, RNG, bounce_idx=dup_pos + 1),
        )
        b_cnt += 1
        if b_cnt == 10:
            break
    assert b_cnt == 10

    cd_cnt = 0
    for wt, word, py, full in c3_clean_dup_pool:
        if (full, word) in used_pairs:
            continue
        add_sample(
            "C3_DUPLICATE_AND_BOUNCE_KEY", "clean_word_double_letter", full, full, word, py,
            should_correct=False, expected_behavior="preserve_clean_double_key_exact",
            trace=make_trace(full, RNG, center_tight=True),
        )
        cd_cnt += 1
        if cd_cnt == 10:
            break
    assert cd_cnt == 10

    # C4: Long vs Short Shrinkage (5/7-key odd 3/4-char words whose last key is adjacent to prev key AND valid shorter prefix exists, 20)
    two_char_by_code: Dict[str, Tuple[str, float]] = {}
    for w, (py, wt) in rime.items():
        if len(w) == 2 and wt >= 20000:
            c = encode_pinyin_seq(py)
            if c and (c not in two_char_by_code or wt > two_char_by_code[c][1]):
                two_char_by_code[c] = (w, wt)

    c4_pool = []
    for word, (py, wt) in rime.items():
        if len(word) == 3 and wt >= 4000 and word not in existing_words and word not in {x["intended_output"] for x in samples}:
            full = encode_pinyin_seq(py)
            if not full or len(full) != 6:
                continue
            odd_k = full[:-1]  # 5 keys; last key full[4] may be adjacent to full[3]!
            if full[4] == full[3] or any(nb == full[4] for nb, _ in NEIGHBORS[full[3]]):
                prefix_word = two_char_by_code.get(odd_k[:4])
                if prefix_word and prefix_word[1] >= wt * 0.8:
                    c4_pool.append((wt, word, py, full, odd_k))
    c4_pool.sort(key=lambda x: (-x[0], x[1]))
    c4_cnt = 0
    for wt, word, py, full, odd_k in c4_pool:
        if (odd_k, word) in used_pairs:
            continue
        add_sample(
            "C4_LONG_VS_SHORT_SHRINKAGE", "odd_trailing_adjacent_long_vs_short", odd_k, full, word, py,
            should_correct=False, expected_behavior="preserve_long_base_against_short_shrinkage",
            trace=make_trace(odd_k, RNG, center_tight=True),
        )
        c4_cnt += 1
        if c4_cnt == 20:
            break
    assert c4_cnt == 20, f"Only found {c4_cnt} C4 samples"

    # C5: Correct Base vs Wrong Higher-Freq Neighbor Shadow (clean center tap, 20)
    two_three_by_code: Dict[str, Tuple[str, str, float]] = {}
    for w, (py, wt) in rime.items():
        if len(w) in (2, 3) and wt >= 500:
            c = encode_pinyin_seq(py)
            if c and (c not in two_three_by_code or wt > two_three_by_code[c][2]):
                two_three_by_code[c] = (w, py, wt)

    c5_pool = []
    for code, (w, py, wt) in two_three_by_code.items():
        if wt < 3000 or w in existing_words or w in {x["intended_output"] for x in samples}:
            continue
        # Find 1-neighbor substitution code with strictly higher frequency (>= 3x)
        best_rival_wt = 0.0
        for pos, ch in enumerate(code):
            for nb, _ in NEIGHBORS[ch]:
                alt_code = code[:pos] + nb + code[pos + 1:]
                rival = two_three_by_code.get(alt_code)
                if rival and rival[2] >= wt * 4.0:
                    best_rival_wt = max(best_rival_wt, rival[2])
        if best_rival_wt > 0:
            c5_pool.append((wt * (best_rival_wt / max(wt, 1.0)), w, py, code))
    c5_pool.sort(key=lambda x: (-x[0], x[1]))
    c5_cnt = 0
    for _, word, py, code in c5_pool:
        if (code, word) in used_pairs:
            continue
        add_sample(
            "C5_CORRECT_BASE_VS_WRONG_SHADOW", "clean_word_neighbor_competitor", code, code, word, py,
            should_correct=False, expected_behavior="preserve_clean_center_tap_against_freq_bias",
            trace=make_trace(code, RNG, center_tight=True),
        )
        c5_cnt += 1
        if c5_cnt == 20:
            break
    assert c5_cnt == 20

    # C6: Single (2-key), Multi (4/6-key), Long (8/10-key) length transitions (20)
    single_chars = [("wo", "我", "wo", ["我"]), ("ni", "你", "ni", ["你"]), ("ta", "他", "ta", ["他", "她", "它"]), ("de", "的", "de", ["的", "得", "地"]), ("le", "了", "le", ["了"])]
    for code, w, py, acc in single_chars:
        if (code, w) not in used_pairs:
            add_sample(
                "C6_SINGLE_MULTI_LONG_TRANSITIONS", "single_char_exact", code, code, w, py,
                should_correct=False, expected_behavior="preserve_single_char",
                acceptable=acc, trace=make_trace(code, RNG, center_tight=True),
            )
    len_targets = {2: 5, 3: 5, 4: 5}
    for nchar, need in len_targets.items():
        pool = [(wt, w, py, encode_pinyin_seq(py)) for w, (py, wt) in rime.items()
                if len(w) == nchar and wt >= 8000 and w not in existing_words and w not in {x["intended_output"] for x in samples}]
        pool.sort(key=lambda x: (-x[0], x[1]))
        got = 0
        for wt, w, py, code in pool:
            if not code or (code, w) in used_pairs:
                continue
            add_sample(
                "C6_SINGLE_MULTI_LONG_TRANSITIONS", f"clean_{nchar}char_exact", code, code, w, py,
                should_correct=False, expected_behavior="preserve_clean_multi_char",
                trace=make_trace(code, RNG, center_tight=True),
            )
            got += 1
            if got == need:
                break
        assert got == need

    # C7: Clean Exact vs Edit Competition (10 clean exact + 10 real 1-edit swap/sub typos, 20)
    c7_clean_pool = [(wt, w, py, encode_pinyin_seq(py)) for w, (py, wt) in rime.items()
                     if len(w) in (2, 3) and 2500 <= wt <= 40000 and w not in existing_words and w not in {x["intended_output"] for x in samples}]
    c7_clean_pool.sort(key=lambda x: (-x[0], x[1]))
    c7a = 0
    for wt, w, py, code in c7_clean_pool:
        if not code or (code, w) in used_pairs:
            continue
        add_sample(
            "C7_EXACT_DICT_VS_EDIT_COMPETITION", "clean_exact_mid_freq", code, code, w, py,
            should_correct=False, expected_behavior="preserve_exact_word",
            trace=make_trace(code, RNG, center_tight=True),
        )
        c7a += 1
        if c7a == 10:
            break
    assert c7a == 10

    c7_err_pool = [(wt, w, py, encode_pinyin_seq(py)) for w, (py, wt) in rime.items()
                   if len(w) in (2, 3) and wt >= 25000 and w not in existing_words and w not in {x["intended_output"] for x in samples}]
    c7_err_pool.sort(key=lambda x: (-x[0], x[1]))
    c7b = 0
    for wt, w, py, code in c7_err_pool:
        if not code or len(code) < 4:
            continue
        # Intra-syllable swap (k0, k1 -> k1, k0) with overlap, ensuring swapped code is NOT identical
        if code[0] == code[1]:
            continue
        noisy = code[1] + code[0] + code[2:]
        if (noisy, w) in used_pairs:
            continue
        add_sample(
            "C7_EXACT_DICT_VS_EDIT_COMPETITION", "true_intra_swap_typo", noisy, code, w, py,
            should_correct=True, expected_behavior="promote_valid_edit",
            trace=make_trace(noisy, RNG, overlap_idx=1),
        )
        c7b += 1
        if c7b == 10:
            break
    assert c7b == 10

    # C8: English, Mixed CN-EN, and Custom User Dict entries (20)
    en_cases = [
        ("gradle", "gradle", ["Gradle", "gradle"]),
        ("flutter", "flutter", ["Flutter", "flutter"]),
        ("kernel", "kernel", ["Kernel", "kernel"]),
        ("socket", "socket", ["Socket", "socket"]),
        ("chrome", "chrome", ["Chrome", "chrome"]),
        ("apache", "apache", ["Apache", "apache"]),
        ("shader", "shader", ["Shader", "shader"]),
        ("syntax", "syntax", ["Syntax", "syntax"]),
    ]
    for keys, word, acc in en_cases:
        if (keys, word) not in used_pairs:
            add_sample(
                "C8_ENGLISH_MIXED_AND_USER_DICT", "english_word", keys, keys, word, word.lower(),
                should_correct=False, expected_behavior="preserve_english_guard", acceptable=acc,
            )
    mixed_cases = [
        ("simka", "simka", "SIM卡", "sim ka"),
        ("uipj", "uipj", "U盘", "u pan"),
        ("bvis", "bvis", "B超", "b chao"),
        ("qbj", "qbj", "Q版", "q ban"),
        ("kge", "kge", "K歌", "k ge"),
        ("ttd", "ttd", "T台", "t tai"),
    ]
    for keys, ik, word, py in mixed_cases:
        if (keys, word) not in used_pairs:
            add_sample(
                "C8_ENGLISH_MIXED_AND_USER_DICT", "mixed_cn_en", keys, ik, word, py,
                should_correct=False, expected_behavior="preserve_english_or_mixed",
                acceptable=[word, word.lower()] if word.isascii() else [word],
            )
    user_entries = [
        ("星辰航线", "xing chen hang xian"),
        ("清风茶舍", "qing feng cha she"),
        ("云端备忘录", "yun duan bei wang lu"),
        ("晨曦实验室", "chen xi shi yan shi"),
        ("青禾书店", "qing he shu dian"),
        ("墨香笔记", "mo xiang bi ji"),
    ]
    for word, py in user_entries:
        code = encode_pinyin_seq(py)
        assert code is not None
        add_sample(
            "C8_ENGLISH_MIXED_AND_USER_DICT", "user_dict_clean", code, code, word, py,
            should_correct=False, expected_behavior="preserve_user_dict_entry",
            trace=make_trace(code, RNG, center_tight=True),
            user_entry={"word": word, "pinyin": py, "weight": 8000},
        )

    assert len(samples) == 160, f"Expected 160 samples, got {len(samples)}"

    OUT_JSONL.parent.mkdir(parents=True, exist_ok=True)
    with OUT_JSONL.open("w", encoding="utf-8") as f:
        for row in samples:
            f.write(json.dumps(row, ensure_ascii=False) + "\n")

    sha256 = hashlib.sha256(OUT_JSONL.read_bytes()).hexdigest()
    cat_counts = {}
    for row in samples:
        cat_counts[row["category"]] = cat_counts.get(row["category"], 0) + 1

    manifest = {
        "name": "phase2d_safety_challenge_v1",
        "total_samples": len(samples),
        "sha256": sha256,
        "disjoint_from_benchmark_v1_1_pairs": True,
        "categories": cat_counts,
        "construction_notes": {
            "C1_FIVE_PLUS_JIANPIN": "5-7 key initial-only Jianpin of high-weight rime_ice dictionary entries",
            "C2_ODD_JIANPIN_PREFIX": "5/7 key odd-length prefix (omitted last final) of 3-4 char rime_ice words",
            "C3_DUPLICATE_AND_BOUNCE_KEY": "10 rapid-bounce extra-key typos (dt 25-48ms) + 10 legitimate doubled-key clean words",
            "C4_LONG_VS_SHORT_SHRINKAGE": "5-key odd 3-char words whose trailing key is QWERTY-adjacent to preceding key and competes with high-freq 2-char prefix",
            "C5_CORRECT_BASE_VS_WRONG_SHADOW": "Center-tapped exact words sitting 1 neighbor key away from a >=4x higher-frequency competitor",
            "C6_SINGLE_MULTI_LONG_TRANSITIONS": "2-key 1-char, 4-key 2-char, 6-key 3-char, and 8-key 4-char exact words",
            "C7_EXACT_DICT_VS_EDIT_COMPETITION": "10 clean mid-frequency exact words + 10 true intra-syllable swap typos with key overlap",
            "C8_ENGLISH_MIXED_AND_USER_DICT": "English terms, mixed CN-EN terms, and injected custom UserDB/cell-pack words",
        },
    }
    OUT_MANIFEST.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"BUILT_CHALLENGE_SET total={len(samples)} sha256={sha256} cats={cat_counts}")


if __name__ == "__main__":
    main()
