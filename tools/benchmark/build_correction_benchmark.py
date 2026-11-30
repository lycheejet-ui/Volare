#!/usr/bin/env python3
"""
Volare Phase 0: Deterministic Xiaohe Shuangpin Correction Benchmark Generator.

Grounds all Chinese lexicon entries, frequencies, Xiaohe schema encodings,
English/brand terms, and mixed CN-EN terms directly in Volare's built Rime
assets & data files, then applies strict connected-component stratified 70/30
splitting so no >=2-char Chinese word or ASCII stem leaks across splits.
"""

from __future__ import annotations

import json
import math
import random
import re
from collections import defaultdict
from pathlib import Path
from typing import Dict, List, Optional, Set, Tuple

ROOT = Path("/Users/JethroLai/agy-test/vola\u0304re/volare-dev")
GEN_RIME = ROOT / "app/build/generated/chinese-assets/rime_ice"
OUT_JSONL = ROOT / "app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl"
OUT_MANIFEST = ROOT / "docs/benchmarks/correction_benchmark_v1.1_manifest.json"

RNG = random.Random(20261130)

# -------------------- Official Xiaohe Schema (verified against double_pinyin_flypy.schema.yaml) --------------------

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

ALL_SYLLABLES = [
    "a","ai","an","ang","ao","ba","bai","ban","bang","bao","bei","ben","beng","bi","bian","biao","bie","bin","bing","bo","bu",
    "ca","cai","can","cang","cao","ce","cen","ceng","cha","chai","chan","chang","chao","che","chen","cheng","chi","chong","chou","chu","chua","chuai","chuan","chuang","chui","chun","chuo","ci","cong","cou","cu","cuan","cui","cun","cuo",
    "da","dai","dan","dang","dao","de","dei","den","deng","di","dia","dian","diao","die","ding","diu","dong","dou","du","duan","dui","dun","duo",
    "e","ei","en","eng","er",
    "fa","fan","fang","fei","fen","feng","fo","fou","fu",
    "ga","gai","gan","gang","gao","ge","gei","gen","geng","gong","gou","gu","gua","guai","guan","guang","gui","gun","guo",
    "ha","hai","han","hang","hao","he","hei","hen","heng","hong","hou","hu","hua","huai","huan","huang","hui","hun","huo",
    "ji","jia","jian","jiang","jiao","jie","jin","jing","jiong","jiu","ju","juan","jue","jun",
    "ka","kai","kan","kang","kao","ke","kei","ken","keng","kong","kou","ku","kua","kuai","kuan","kuang","kui","kun","kuo",
    "la","lai","lan","lang","lao","le","lei","leng","li","lia","lian","liang","liao","lie","lin","ling","liu","lo","long","lou","lu","luan","lue","lun","luo","lv","lve",
    "ma","mai","man","mang","mao","me","mei","men","meng","mi","mian","miao","mie","min","ming","miu","mo","mou","mu",
    "na","nai","nan","nang","nao","ne","nei","nen","neng","ni","nian","niang","niao","nie","nin","ning","niu","nong","nou","nu","nuan","nue","nun","nuo","nv","nve",
    "o","ou",
    "pa","pai","pan","pang","pao","pei","pen","peng","pi","pian","piao","pie","pin","ping","po","pou","pu",
    "qi","qia","qian","qiang","qiao","qie","qin","qing","qiong","qiu","qu","quan","que","qun",
    "ran","rang","rao","re","ren","reng","ri","rong","rou","ru","rua","ruan","rui","run","ruo",
    "sa","sai","san","sang","sao","se","sen","seng","sha","shai","shan","shang","shao","she","shei","shen","sheng","shi","shou","shu","shua","shuai","shuan","shuang","shui","shun","shuo","si","song","sou","su","suan","sui","sun","suo",
    "ta","tai","tan","tang","tao","te","tei","teng","ti","tian","tiao","tie","ting","tong","tou","tu","tuan","tui","tun","tuo",
    "wa","wai","wan","wang","wei","wen","weng","wo","wu",
    "xi","xia","xian","xiang","xiao","xie","xin","xing","xiong","xiu","xu","xuan","xue","xun",
    "ya","yan","yang","yao","ye","yi","yin","ying","yo","yong","you","yu","yuan","yue","yun",
    "za","zai","zan","zang","zao","ze","zei","zen","zeng","zha","zhai","zhan","zhang","zhao","zhe","zhei","zhen","zheng","zhi","zhong","zhou","zhu","zhua","zhuai","zhuan","zhuang","zhui","zhun","zhuo","zi","zong","zou","zu","zuan","zui","zun","zuo",
]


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


def verify_schema_alignment() -> Set[str]:
    schema_file = GEN_RIME / "double_pinyin_flypy.schema.yaml"
    txt = schema_file.read_text(encoding="utf-8")
    assert "schema_id: double_pinyin_flypy" in txt
    assert "xform/^sh/Ⓤ/" in txt and "xform/^ch/Ⓘ/" in txt and "xform/^zh/Ⓥ/" in txt
    valid_pairs: Set[str] = set()
    for s in ALL_SYLLABLES:
        c = encode_flypy_syllable(s)
        assert c is not None and len(c) == 2, f"Unmapped syllable {s}"
        valid_pairs.add(c)
    for j in "jqxy":
        valid_pairs.add(j + "v")
    return valid_pairs


VALID_PAIRS = verify_schema_alignment()


# -------------------- Physical QWERTY Layout (1080x2400 Portrait Equivalent) --------------------
# Matches Volare's KeyboardLayout 10/9/7 grid (inner keycap width=96, height=132; pitch 108 x 148).
KEY_W = 96.0
KEY_H = 132.0
PITCH_X = 108.0
PITCH_Y = 148.0

ROW_SPECS = [
    ("qwertyuiop", 6.0, 0.0, 0),
    ("asdfghjkl", 60.0, PITCH_Y, 1),
    ("zxcvbnm", 168.0, PITCH_Y * 2.0, 2),
]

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
        if d <= 1.45:
            nbs.append((k2, d))
    nbs.sort(key=lambda t: (t[1], t[0]))
    NEIGHBORS[k1] = nbs[:6]


def same_row_or_near_center(ch: str, rel_dx: float = 0.0, rel_dy: float = 0.0) -> Tuple[float, float]:
    # Empirically thumbs land slightly lower on top row and slightly higher on bottom row.
    row = KEY_RECTS[ch][4]
    row_bias_y = {0: 0.05, 1: 0.015, 2: -0.04}[row]
    return rel_dx, rel_dy + row_bias_y


def make_clean_trace(keys: str, rng: random.Random) -> List[dict]:
    trace = []
    for i, ch in enumerate(keys):
        row = KEY_RECTS[ch][4]
        dx = max(-0.26, min(0.26, rng.gauss(0.0, 0.09)))
        dy = max(-0.26, min(0.26, rng.gauss(0.0, 0.09) + {0: 0.04, 1: 0.01, 2: -0.03}[row]))
        dt = -1 if i == 0 else rng.randint(95, 230)
        trace.append({
            "key": ch,
            "rel_dx": round(dx, 4),
            "rel_dy": round(dy, 4),
            "row": row,
            "dt_ms": dt,
            "drift_dx_px": round(rng.gauss(0.0, 2.2), 2),
            "drift_dy_px": round(rng.gauss(0.0, 2.2), 2),
            "overlapped": False,
        })
    return trace


def make_neighbor_slip_step(intended: str, neighbor: str, boundary_mode: bool, prev_ch: Optional[str], rng: random.Random) -> dict:
    """
    Constructs a physically grounded touch inside (or on edge of) `neighbor` when aiming for `intended`.
    `rel_dx, rel_dy` are stored relative to `neighbor`'s inner keycap center so the coordinate frame
    matches `VolareTouchSession.RawTouchSample`!
    """
    ix, iy, iw, ih, _ = KEY_RECTS[intended]
    nx, ny, nw, nh, nrow = KEY_RECTS[neighbor]
    icx, icy = ix + iw * 0.5, iy + ih * 0.5
    ncx, ncy = nx + nw * 0.5, ny + nh * 0.5
    vx, vy = icx - ncx, icy - ncy  # Vector from neighbor center TOWARD intended center
    vlen = max(1e-3, math.hypot(vx, vy))
    ux, uy = vx / vlen, vy / vlen

    if boundary_mode:
        # Land near the border of neighbor facing intended (distance ~0.40..0.52 of pitch from neighbor center toward intended)
        pull = rng.uniform(0.40, 0.52)
        px = ncx + ux * nw * pull + rng.gauss(0.0, nw * 0.05)
        py = ncy + uy * nh * pull + rng.gauss(0.0, nh * 0.05)
    else:
        # Deeper slip inside neighbor keycap (distance ~0.12..0.34 from neighbor center toward intended)
        pull = rng.uniform(0.12, 0.34)
        px = ncx + ux * nw * pull + rng.gauss(0.0, nw * 0.06)
        py = ncy + uy * nh * pull + rng.gauss(0.0, nh * 0.06)

    rel_dx = max(-0.62, min(0.62, (px - ncx) / nw))
    rel_dy = max(-0.62, min(0.62, (py - ncy) / nh))
    dt = -1 if prev_ch is None else rng.randint(85, 195)
    return {
        "key": neighbor,
        "rel_dx": round(rel_dx, 4),
        "rel_dy": round(rel_dy, 4),
        "row": nrow,
        "dt_ms": dt,
        "drift_dx_px": round(ux * rng.uniform(2.0, 8.0), 2),
        "drift_dy_px": round(uy * rng.uniform(2.0, 8.0), 2),
        "overlapped": False,
    }


def make_structural_trace(
    typed_keys: str,
    op_type: str,
    op_index: int,
    rng: random.Random,
) -> List[dict]:
    trace = make_clean_trace(typed_keys, rng)
    if op_type in ("swap_intra", "swap_cross"):
        # Fast two-finger roll or overlap on op_index and op_index+1
        if op_index + 1 < len(trace):
            is_overlap = rng.random() < 0.65
            trace[op_index]["overlapped"] = is_overlap
            trace[op_index + 1]["overlapped"] = is_overlap
            trace[op_index + 1]["dt_ms"] = rng.randint(18, 48)
    elif op_type == "extra_repeat":
        if 0 < op_index < len(trace):
            trace[op_index]["dt_ms"] = rng.randint(28, 65)
            trace[op_index]["rel_dx"] = round(max(-0.3, min(0.3, trace[op_index - 1]["rel_dx"] + rng.gauss(0.0, 0.04))), 4)
            trace[op_index]["rel_dy"] = round(max(-0.3, min(0.3, trace[op_index - 1]["rel_dy"] + rng.gauss(0.0, 0.04))), 4)
    elif op_type == "extra_neighbor":
        if 0 < op_index < len(trace):
            keep_ch = trace[op_index - 1]["key"]
            extra_ch = trace[op_index]["key"]
            if any(nb == keep_ch for nb, _ in NEIGHBORS[extra_ch]):
                step = make_neighbor_slip_step(keep_ch, extra_ch, True, keep_ch, rng)
                step["dt_ms"] = rng.randint(15, 42)
                step["overlapped"] = True
                trace[op_index] = step
    return trace


# -------------------- Load Volare Dictionaries --------------------

def load_dicts():
    words_2plus: Dict[str, Tuple[str, int]] = {}  # code -> (best_word, weight) ... wait track top candidates by code
    code_to_entries: Dict[str, List[Tuple[str, str, int]]] = defaultdict(list)  # flypy -> [(word, py, w)]
    word_to_best: Dict[str, Tuple[str, str, int]] = {}  # word -> (py, flypy, weight)
    han_re = re.compile(r"^[\u4e00-\u9fff]+$")

    for fname in ["cn_dicts/base.dict.yaml", "cyime_terms.dict.yaml"]:
        path = GEN_RIME / fname
        in_body = False
        with path.open("r", encoding="utf-8") as f:
            for line in f:
                line = line.rstrip("\r\n")
                if not in_body:
                    if line == "...":
                        in_body = True
                    continue
                if not line or line.startswith("#"):
                    continue
                parts = line.split("\t")
                if len(parts) < 2:
                    continue
                word, py = parts[0], parts[1].strip()
                w = int(float(parts[2])) if len(parts) >= 3 and parts[2] else 10
                if not (2 <= len(word) <= 4) or not han_re.match(word):
                    continue
                syls = py.split()
                if len(syls) != len(word):
                    continue
                codes = [encode_flypy_syllable(s) for s in syls]
                if any(c is None for c in codes):
                    continue
                flypy = "".join(codes)  # type: ignore[arg-type]
                code_to_entries[flypy].append((word, py, w))
                prev = word_to_best.get(word)
                if prev is None or w > prev[2]:
                    word_to_best[word] = (py, flypy, w)

    for k in code_to_entries:
        code_to_entries[k].sort(key=lambda t: (-t[2], t[0]))

    # Spoken phrases (verified entries)
    spoken: List[Tuple[str, str, str, int]] = []
    spoken_path = ROOT / "app/data/cyime_spoken_phrases.tsv"
    with spoken_path.open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            word, py = parts[0], parts[1].strip()
            w = int(parts[2]) if len(parts) >= 3 else 500
            if not (2 <= len(word) <= 4) or not han_re.match(word):
                continue
            syls = py.split()
            codes = [encode_flypy_syllable(s) for s in syls]
            if len(syls) != len(word) or any(c is None for c in codes):
                continue
            spoken.append((word, py, "".join(codes), w))  # type: ignore[arg-type]

    # Single-char weights from 8105
    char_top: Dict[str, Tuple[str, int]] = {}
    in_body = False
    with (GEN_RIME / "cn_dicts/8105.dict.yaml").open("r", encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\r\n")
            if not in_body:
                if line == "...":
                    in_body = True
                continue
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) < 2:
                continue
            ch, py = parts[0], parts[1].strip()
            w = int(float(parts[2])) if len(parts) >= 3 and parts[2] else 10
            c = encode_flypy_syllable(py)
            if c and len(ch) == 1:
                cur = char_top.get(c)
                if cur is None or w > cur[1]:
                    char_top[c] = (ch, w)

    # Curated unambiguous top-1 words (dominating weight >= 3x runner-up on same Xiaohe code)
    dominant_words: List[Tuple[str, str, str, int]] = []
    hard_negative_words: List[Tuple[str, str, str, int, str]] = []  # (word, py, flypy, w, rival_word)
    for flypy, lst in code_to_entries.items():
        top_w, top_py, top_score = lst[0]
        second_score = lst[1][2] if len(lst) > 1 else 0
        if top_score >= 3000 and (len(lst) == 1 or top_score >= second_score * 3.0):
            dominant_words.append((top_w, top_py, flypy, top_score))
            # Check if a 1-key neighbor of `flypy` has an even higher-weight word (hard negative!)
            if top_score < 200000:
                best_rival = None
                best_rival_score = top_score * 4
                for idx, ch in enumerate(flypy):
                    for nb, dist in NEIGHBORS[ch]:
                        if dist > 1.25:
                            continue
                        alt = flypy[:idx] + nb + flypy[idx + 1:]
                        alt_list = code_to_entries.get(alt)
                        if alt_list and alt_list[0][2] > best_rival_score:
                            best_rival_score = alt_list[0][2]
                            best_rival = alt_list[0][0]
                if best_rival:
                    hard_negative_words.append((top_w, top_py, flypy, top_score, best_rival))

    dominant_words.sort(key=lambda t: (-t[3], t[0]))
    hard_negative_words.sort(key=lambda t: (-t[3], t[0]))

    # Brands & English words from volare_eng.dict.yaml & en.dict.yaml
    eng_brands: List[Tuple[str, str, int]] = []
    in_body = False
    with (GEN_RIME / "en_dicts/volare_eng.dict.yaml").open("r", encoding="utf-8") as f:
        seen_b = set()
        for line in f:
            line = line.rstrip("\r\n")
            if not in_body:
                if line == "...":
                    in_body = True
                continue
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 2:
                word, code = parts[0], parts[1].lower()
                if code.isalpha() and len(code) >= 3 and (word, code) not in seen_b:
                    seen_b.add((word, code))
                    w = int(parts[2]) if len(parts) >= 3 else 5000
                    eng_brands.append((word, code, w))

    eng_common: List[Tuple[str, str]] = []
    in_body = False
    with (GEN_RIME / "en_dicts/en.dict.yaml").open("r", encoding="utf-8") as f:
        for line in f:
            line = line.rstrip("\r\n")
            if not in_body:
                if line == "...":
                    in_body = True
                continue
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 2:
                word, code = parts[0], parts[1].lower()
                if code.isalpha() and 4 <= len(code) <= 10 and word.islower() and word not in {b[1] for b in eng_brands}:
                    eng_common.append((word, code))
            if len(eng_common) >= 80:
                break

    # Mixed CN-EN from cn_en_flypy.txt
    mixed_cn_en: List[Tuple[str, str]] = []
    seen_m = set()
    with (GEN_RIME / "en_dicts/cn_en_flypy.txt").open("r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            parts = line.split("\t")
            if len(parts) >= 2:
                word, code = parts[0], parts[1]
                if code.isalpha() and code.islower() and (4 <= len(code) <= 12 or code == "bvj") and word not in seen_m:
                    seen_m.add(word)
                    mixed_cn_en.append((word, code))

    return {
        "dominant": dominant_words,
        "hard_neg": hard_negative_words,
        "code_to_entries": code_to_entries,
        "word_to_best": word_to_best,
        "char_top": char_top,
        "spoken": spoken,
        "eng_brands": eng_brands,
        "eng_common": eng_common,
        "mixed_cn_en": mixed_cn_en,
    }


def make_clause_pool(data: dict) -> List[Tuple[str, str, str, str]]:
    """
    Build multi-word Chinese clauses (4-8 syllables) strictly from high-frequency
    unambiguous lexical words, returning [(text, pinyin, flypy, left_context), ...].
    """
    wmap = data["word_to_best"]
    templates = [
        ("我们", "今天", "去吃饭"), ("我今天", "有点", "不舒服"), ("你们", "现在", "在哪里"),
        ("请问", "这个", "怎么用"), ("大家", "晚上", "一起去"), ("已经", "收到", "你的消息"),
        ("马上", "准备", "开始工作"), ("应该", "没有", "什么问题"), ("如果", "方便", "请回复"),
        ("昨天", "刚刚", "看完电影"), ("明天", "上午", "开会讨论"), ("不要", "忘记", "带钥匙"),
        ("最近", "天气", "比较冷"), ("真的", "非常", "感谢你"), ("可以", "直接", "发给我"),
        ("这个", "方案", "很有意思"), ("我们需要", "仔细", "检查一下"), ("软件", "开发", "效率很高"),
        ("手机", "输入法", "越来越好"), ("系统", "运行", "非常流畅"), ("测试", "结果", "已经出来"),
        ("他们", "打算", "周末旅游"), ("早上", "起来", "喝杯咖啡"), ("时间", "差不多", "可以出发"),
        ("这里", "风景", "特别漂亮"), ("学习", "基础", "技术架构"), ("确保", "数据", "安全可靠"),
        ("问题", "终于", "顺利解决"), ("谢谢", "大家", "一直支持"), ("希望", "一切", "都很顺利"),
        ("今天", "工作", "特别忙"), ("公司", "最近", "业务增长"), ("电话", "里面", "说不清楚"),
        ("文件", "已经", "上传完成"), ("算法", "性能", "提升明显"), ("版本", "更新", "修复漏洞"),
        ("注意", "休息", "保重身体"), ("朋友", "推荐", "这家餐厅"), ("完全", "同意", "你的看法"),
        ("稍微", "等我", "几分钟"), ("必须", "保证", "代码质量"), ("电脑", "屏幕", "亮度太高"),
        ("需要", "重新", "启动应用"), ("选择", "合适", "工具处理"), ("每天", "坚持", "认真练习"),
        ("尽量", "减少", "不必要的错误"), ("市场", "需求", "变化很快"), ("计划", "下周", "正式发布"),
        ("其实", "这个", "并不复杂"), ("重要", "信息", "提前备份"),
        # v1.1 Curated natural clauses (replacing synthetic Cartesian product templates)
        ("今天", "晚上", "早点休息"), ("周末", "一起", "吃顿火锅"), ("麻烦", "帮我", "看一下"),
        ("请问", "明天", "几点开会"), ("我先", "确认", "一下时间"), ("大家", "觉得", "怎么样"),
        ("功能", "表现", "越来越稳定"), ("键盘", "手感", "特别跟手"), ("系统", "响应", "非常迅速"),
        ("这个", "版本", "已经修复"), ("刚刚", "已经", "发给你了"), ("记得", "保存", "修改内容"),
        ("下午", "还要", "继续测试"), ("目前", "进度", "比较理想"), ("先别", "着急", "慢慢来"),
        ("天气", "预报", "说明天有雨"), ("出门", "记得", "带把雨伞"), ("路上", "开车", "注意安全"),
        ("刚才", "电话", "一直占线"), ("有空", "时候", "回个消息"), ("不用", "客气", "随时联系"),
        ("方案", "细节", "还要确认"), ("文档", "内容", "比较清楚"), ("代码", "逻辑", "比较严谨"),
        ("内存", "占用", "明显降低"), ("电池", "续航", "提升不少"), ("界面", "设计", "简单大方"),
        ("用户", "反馈", "非常积极"), ("需求", "已经", "全部实现"), ("测试", "环境", "准备好了"),
        ("今天", "咖啡", "味道不错"), ("中午", "准备", "点什么菜"), ("下午", "一起", "喝杯奶茶"),
        ("房间", "空调", "温度太低"), ("晚上", "公园", "散散步吧"), ("电影", "评价", "相当不错"),
        ("音乐", "节奏", "特别舒服"), ("地铁", "早高峰", "特别拥挤"), ("高铁", "车票", "已经买好"),
        ("酒店", "位置", "交通方便"), ("行李", "已经", "整理完毕"), ("护照", "千万", "别忘记带"),
        ("老师", "解释", "非常清楚"), ("学生", "作业", "按时提交"), ("医生", "建议", "多喝热水"),
        ("医院", "挂号", "非常方便"), ("运动", "之后", "记得拉伸"), ("跑步", "锻炼", "增强体质"),
        ("睡眠", "质量", "非常重要"), ("早睡", "早起", "精神更好"), ("手机", "电量", "已经充满"),
        ("网络", "信号", "有点不稳定"), ("网页", "加载", "稍微有点慢"), ("视频", "画质", "非常清晰"),
        ("照片", "色彩", "特别自然"), ("耳机", "音质", "确实不错"), ("快递", "今天", "应该能到"),
        ("订单", "已经", "确认发货"), ("发票", "抬头", "请核对一下"), ("合同", "条款", "仔细看看"),
        ("会议", "纪要", "已经整理"), ("项目", "按时", "顺利交付"), ("团队", "配合", "非常默契"),
        ("问题", "原因", "已经定位"), ("补丁", "已经", "合入主干"), ("分支", "代码", "保持干净"),
        ("性能", "指标", "达到预期"), ("延迟", "基本", "没有增加"), ("词库", "大小", "显著减小"),
        ("拼音", "输入", "更加准确"), ("双拼", "打字", "非常省力"), ("候选", "顺序", "比较稳定"),
        ("苹果", "价格", "最近涨了"), ("超市", "蔬菜", "特别新鲜"), ("厨房", "食材", "准备齐全"),
    ]

    clauses: List[Tuple[str, str, str, str]] = []
    seen_texts = set()

    def build_seq(parts: List[str], left_ctx: str = "") -> Optional[Tuple[str, str, str, str]]:
        pys, fls = [], []
        for p in parts:
            if p in wmap:
                pys.append(wmap[p][0])
                fls.append(wmap[p][1])
            else:
                return None
        txt = "".join(parts)
        if txt in seen_texts:
            return None
        seen_texts.add(txt)
        return txt, " ".join(pys), "".join(fls), left_ctx

    for a, b, c in templates:
        # Both full 3-word clause and 2-word with left_context!
        item = build_seq([a, b, c], "")
        if item:
            clauses.append(item)
        item2 = build_seq([b, c], a)
        if item2:
            clauses.append(item2)

    # Also include natural multi-word spoken phrases verified from cyime_spoken_phrases.tsv (4-5 chars)
    for word, py, flypy, w in data["spoken"]:
        if len(clauses) >= 340:
            break
        if len(word) >= 4 and word not in seen_texts:
            seen_texts.add(word)
            clauses.append((word, py, flypy, ""))
    return clauses


# Synthetic User Dictionary terms (S5) - absent or low-weight in base dict, unique to S5
USER_DICT_TERMS = [
    ("伏拉雷输入法", "fu la lei shu ru fa", 80000),
    ("星辰大海号", "xing chen da hai hao", 75000),
    ("张若昀工作室", "zhang ruo yun gong zuo shi", 70000),
    ("墨韵键盘主题", "mo yun jian pan zhu ti", 65000),
    ("松烟配色方案", "song yan pei se fang an", 65000),
    ("天青色主题", "tian qing se zhu ti", 65000),
    ("云雾蓝渐变", "yun wu lan jian bian", 60000),
    ("极光青主题", "ji guang qing zhu ti", 60000),
    ("小鹤双拼模式", "xiao he shuang pin mo shi", 75000),
    ("混淆格解码器", "hun xiao ge jie ma qi", 65000),
    ("空间概率模型", "kong jian gai lv mo xing", 65000),
    ("端侧神经网络", "duan ce shen jing wang luo", 65000),
    ("词库同步工具", "ci ku tong bu gong ju", 65000),
    ("候选词重排", "hou xuan ci chong pai", 65000),
    ("触摸运动学", "chu mo yun dong xue", 65000),
    ("边缘误触修复", "bian yuan wu chu xiu fu", 65000),
    ("李明哲博士", "li ming zhe bo shi", 70000),
    ("陈思远经理", "chen si yuan jing li", 70000),
    ("林若溪设计师", "lin ruo xi she ji shi", 70000),
    ("苏景行教授", "su jing xing jiao shou", 70000),
    ("陆知行工程师", "lu zhi xing gong cheng shi", 70000),
    ("周子轩主任", "zhou zi xuan zhu ren", 70000),
    ("韩清晏研究员", "han qing yan yan jiu yuan", 70000),
    ("沈墨白总监", "shen mo bai zong jian", 70000),
    ("顾长风架构师", "gu chang feng jia gou shi", 70000),
    ("谢云舒顾问", "xie yun shu gu wen", 70000),
    ("白露科技园", "bai lu ke ji yuan", 68000),
    ("青禾实验室", "qing he shi yan shi", 68000),
    ("知微研究院", "zhi wei yan jiu yuan", 68000),
    ("远山软件园", "yuan shan ruan jian yuan", 68000),
    ("明月软件公司", "ming yue ruan jian gong si", 68000),
    ("玄石云计算", "xuan shi yun ji suan", 68000),
    ("鸿蒙生态圈", "hong meng sheng tai quan", 68000),
    ("灵犀智能体", "ling xi zhi neng ti", 68000),
    ("苍穹大模型", "cang qiong da mo xing", 68000),
    ("沧海数据库", "cang hai shu ju ku", 68000),
    ("云杉工作台", "yun shan gong zuo tai", 68000),
    ("松风茶室", "song feng cha shi", 68000),
    ("竹影书院", "zhu ying shu yuan", 68000),
    ("南山创新港", "nan shan chuang xin gang", 68000),
    ("北辰孵化器", "bei chen fu hua qi", 68000),
    ("东篱咖啡馆", "dong li ka fei guan", 68000),
    ("西溪数据中心", "xi xi shu ju zhong xin", 68000),
    ("江南半导体", "jiang nan ban dao ti", 68000),
    ("华东超算中心", "hua dong chao suan zhong xin", 68000),
    ("华南物联网", "hua nan wu lian wang", 68000),
    ("天枢调度器", "tian shu diao du qi", 68000),
    ("天权编译器", "tian quan bian yi qi", 68000),
    ("玉衡分析仪", "yu heng fen xi yi", 68000),
    ("开阳评测集", "kai yang ping ce ji", 68000),
    ("瑶光渲染器", "yao guang xuan ran qi", 68000),
    ("北斗定位模块", "bei dou ding wei mo kuai", 68000),
    ("量子纠错码", "liang zi jiu cuo ma", 68000),
    ("声学置信度", "sheng xue zhi xin du", 68000),
    ("双拼混淆矩阵", "shuang pin hun xiao ju zhen", 68000),
    ("动态阈值门控", "dong tai yu zhi men kong", 68000),
    ("高德导航接口", "gao de dao hang jie kou", 68000),
    ("美团外卖订单", "mei tuan wai mai ding dan", 68000),
    ("小爱音箱控制", "xiao ai yin xiang kong zhi", 68000),
    ("微信读书笔记", "wei xin du shu bi ji", 68000),
]


def sample_valid_clean(data: dict, count: int) -> List[dict]:
    samples = []
    used_keys = set()

    # 1. Explicit curated realistic low/mid-frequency hard negatives near high-frequency neighbors
    curated_hard_neg = [
        ("跟手", "gen shou", "gfuz", "分手"),
        ("增大", "zeng da", "zgda", "更大"),
    ]
    for word, py, flypy, rival in curated_hard_neg:
        if flypy in used_keys:
            continue
        used_keys.add(flypy)
        samples.append({
            "stratum": "S1_CLEAN_XIAOHE",
            "error_type": "hard_negative_clean",
            "left_context": "",
            "input_keys": flypy,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(flypy, RNG),
            "intended_output": word,
            "intended_pinyin": py,
            "acceptable_top1": [word],
            "rival_word": rival,
            "should_correct": False,
            "must_preserve_original": True,
        })

    # Additional real hard negatives (~163 valid lower-frequency words near higher-frequency neighbors)
    for word, py, flypy, _w, rival in data["hard_neg"]:
        if len(samples) >= 165:
            break
        if flypy in used_keys:
            continue
        used_keys.add(flypy)
        samples.append({
            "stratum": "S1_CLEAN_XIAOHE",
            "error_type": "hard_negative_clean",
            "left_context": "",
            "input_keys": flypy,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(flypy, RNG),
            "intended_output": word,
            "intended_pinyin": py,
            "acceptable_top1": [word],
            "rival_word": rival,
            "should_correct": False,
            "must_preserve_original": True,
        })

    # 2. Dominant single-word items (2-4 chars) + spoken phrases + multi-word clauses
    clauses = make_clause_pool(data)
    RNG.shuffle(clauses)
    for txt, py, flypy, left_ctx in clauses[:160]:
        if flypy in used_keys:
            continue
        used_keys.add(flypy)
        samples.append({
            "stratum": "S1_CLEAN_XIAOHE",
            "error_type": "clean_clause",
            "left_context": left_ctx,
            "input_keys": flypy,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(flypy, RNG),
            "intended_output": txt,
            "intended_pinyin": py,
            "acceptable_top1": [txt],
            "should_correct": False,
            "must_preserve_original": True,
        })

    for word, py, flypy, _w in data["dominant"]:
        if len(samples) >= count:
            break
        if flypy in used_keys or len(word) < 2:
            continue
        used_keys.add(flypy)
        samples.append({
            "stratum": "S1_CLEAN_XIAOHE",
            "error_type": "clean_word",
            "left_context": "",
            "input_keys": flypy,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(flypy, RNG),
            "intended_output": word,
            "intended_pinyin": py,
            "acceptable_top1": [word],
            "should_correct": False,
            "must_preserve_original": True,
        })
    return samples[:count]


def sample_spatial_sub(data: dict, count: int) -> List[dict]:
    """
    620 single-key spatial substitution cases (equal split between initial & final,
    and equal split between boundary grazes and deep neighbor hits).
    """
    pool = [(w, p, f, "") for w, p, f, _ in data["dominant"][120:950]] + make_clause_pool(data)[80:]
    RNG.shuffle(pool)
    samples = []
    idx = 0
    while len(samples) < count and idx < len(pool) * 3:
        text, py, flypy, left_ctx = pool[idx % len(pool)]
        idx += 1
        if len(flypy) < 4:
            continue
        is_init = (len(samples) % 2 == 0)
        boundary_mode = ((len(samples) // 2) % 2 == 0)
        pos_choices = [p for p in range(0, len(flypy) - 1, 2)] if is_init else [p for p in range(1, len(flypy), 2)]
        pos = RNG.choice(pos_choices)
        orig_ch = flypy[pos]
        # Prefer close neighbors (d <= 1.25)
        close_nbs = [nb for nb, d in NEIGHBORS[orig_ch] if d <= 1.25] or [nb for nb, _ in NEIGHBORS[orig_ch]]
        if not close_nbs:
            continue
        nb = RNG.choice(close_nbs[:4])
        corrupted = flypy[:pos] + nb + flypy[pos + 1:]
        if corrupted == flypy:
            continue
        trace = make_clean_trace(corrupted, RNG)
        prev_ch = corrupted[pos - 1] if pos > 0 else None
        trace[pos] = make_neighbor_slip_step(orig_ch, nb, boundary_mode, prev_ch, RNG)
        err_kind = ("sub_init_" if is_init else "sub_final_") + ("boundary" if boundary_mode else "deep")
        samples.append({
            "stratum": "S2_SPATIAL_SUB",
            "error_type": err_kind,
            "left_context": left_ctx,
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": trace,
            "intended_output": text,
            "intended_pinyin": py,
            "acceptable_top1": [text],
            "should_correct": True,
            "must_preserve_original": False,
        })
    return samples[:count]


def sample_structural_edits(data: dict) -> List[dict]:
    """
    270 structural errors: 90 omission, 90 extra (45 repeat + 45 neighbor), 90 transposition (45 intra + 45 cross).
    """
    pool = [(w, p, f, "") for w, p, f, _ in data["dominant"][50:800]] + make_clause_pool(data)
    RNG.shuffle(pool)
    samples = []
    used = set()

    def next_candidate(min_len: int):
        while pool:
            item = pool.pop()
            if len(item[2]) >= min_len and item[0] not in used:
                used.add(item[0])
                return item
        return None

    # 1. Omissions (90)
    for k in range(90):
        item = next_candidate(4)
        if not item:
            break
        text, py, flypy, left_ctx = item
        omit_init = (k % 2 == 0)
        choices = [i for i in range(0, len(flypy), 2)] if omit_init else [i for i in range(1, len(flypy), 2)]
        pos = RNG.choice(choices)
        corrupted = flypy[:pos] + flypy[pos + 1:]
        samples.append({
            "stratum": "S3_STRUCTURAL_EDITS",
            "error_type": "omit_init" if omit_init else "omit_final",
            "left_context": left_ctx,
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(corrupted, RNG),
            "intended_output": text,
            "intended_pinyin": py,
            "acceptable_top1": [text],
            "should_correct": True,
            "must_preserve_original": False,
        })

    # 2. Extra keys: 45 repeat + 45 neighbor brush
    for k in range(90):
        item = next_candidate(4)
        if not item:
            break
        text, py, flypy, left_ctx = item
        is_rep = (k % 2 == 0)
        pos = RNG.randint(1, len(flypy) - 1)
        anchor = flypy[pos - 1]
        if is_rep:
            extra_ch = anchor
            err_type = "extra_repeat"
        else:
            close_nbs = [nb for nb, d in NEIGHBORS[anchor] if d <= 1.15]
            extra_ch = RNG.choice(close_nbs) if close_nbs else anchor
            err_type = "extra_neighbor" if extra_ch != anchor else "extra_repeat"
        corrupted = flypy[:pos] + extra_ch + flypy[pos:]
        samples.append({
            "stratum": "S3_STRUCTURAL_EDITS",
            "error_type": err_type,
            "left_context": left_ctx,
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": make_structural_trace(corrupted, err_type, pos, RNG),
            "intended_output": text,
            "intended_pinyin": py,
            "acceptable_top1": [text],
            "should_correct": True,
            "must_preserve_original": False,
        })

    # 3. Transpositions: 45 intra-syllable + 45 cross-syllable
    attempt = 0
    intra_cnt = cross_cnt = 0
    while (intra_cnt < 45 or cross_cnt < 45) and attempt < 2000:
        attempt += 1
        want_intra = intra_cnt < 45
        item = next_candidate(4)
        if not item:
            break
        text, py, flypy, left_ctx = item
        if want_intra:
            cands = [i for i in range(0, len(flypy) - 1, 2) if flypy[i] != flypy[i + 1]]
            if not cands:
                continue
            pos = RNG.choice(cands)
            err_type = "swap_intra"
            intra_cnt += 1
        else:
            cands = [i for i in range(1, len(flypy) - 2, 2) if flypy[i] != flypy[i + 1]]
            if not cands:
                continue
            pos = RNG.choice(cands)
            err_type = "swap_cross"
            cross_cnt += 1
        corrupted = flypy[:pos] + flypy[pos + 1] + flypy[pos] + flypy[pos + 2:]
        samples.append({
            "stratum": "S3_STRUCTURAL_EDITS",
            "error_type": err_type,
            "left_context": left_ctx,
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": make_structural_trace(corrupted, err_type, pos, RNG),
            "intended_output": text,
            "intended_pinyin": py,
            "acceptable_top1": [text],
            "should_correct": True,
            "must_preserve_original": False,
        })

    return samples


def sample_multi_error(data: dict, count: int) -> List[dict]:
    pool = make_clause_pool(data) + [(w, p, f, "") for w, p, f, _ in data["dominant"] if len(w) >= 4]
    RNG.shuffle(pool)
    samples = []
    idx = 0
    while len(samples) < count and idx < len(pool) * 3:
        text, py, flypy, left_ctx = pool[idx % len(pool)]
        idx += 1
        if len(flypy) < 8:
            continue
        mode = len(samples) % 3
        p1 = RNG.choice([0, 1, 2, 3])
        p2 = RNG.choice([len(flypy) - 4, len(flypy) - 3, len(flypy) - 2])
        if p2 <= p1 + 1:
            continue
        arr = list(flypy)
        nb1 = RNG.choice([n for n, d in NEIGHBORS[arr[p1]] if d <= 1.25] or [n for n, _ in NEIGHBORS[arr[p1]]])
        arr[p1] = nb1

        if mode == 0:
            # 2 spatial neighbor substitutions
            nb2 = RNG.choice([n for n, d in NEIGHBORS[arr[p2]] if d <= 1.25] or [n for n, _ in NEIGHBORS[arr[p2]]])
            orig2 = arr[p2]
            arr[p2] = nb2
            corrupted = "".join(arr)
            trace = make_clean_trace(corrupted, RNG)
            trace[p1] = make_neighbor_slip_step(flypy[p1], nb1, RNG.random() < 0.5, corrupted[p1 - 1] if p1 > 0 else None, RNG)
            trace[p2] = make_neighbor_slip_step(orig2, nb2, RNG.random() < 0.5, corrupted[p2 - 1] if p2 > 0 else None, RNG)
            err_type = "multi_sub"
        elif mode == 1:
            # 1 spatial sub + 1 swap
            sw_pos = len(arr) - 2 if arr[-1] != arr[-2] else len(arr) - 3
            if sw_pos <= p1 + 1 or arr[sw_pos] == arr[sw_pos + 1]:
                continue
            arr[sw_pos], arr[sw_pos + 1] = arr[sw_pos + 1], arr[sw_pos]
            corrupted = "".join(arr)
            trace = make_structural_trace(corrupted, "swap_intra", sw_pos, RNG)
            trace[p1] = make_neighbor_slip_step(flypy[p1], nb1, True, corrupted[p1 - 1] if p1 > 0 else None, RNG)
            err_type = "multi_sub_swap"
        else:
            # 1 spatial sub + 1 extra bounce or omit
            if len(samples) % 2 == 0:
                ins_ch = arr[p2 - 1]
                corrupted = "".join(arr[:p2]) + ins_ch + "".join(arr[p2:])
                trace = make_structural_trace(corrupted, "extra_repeat", p2, RNG)
                trace[p1] = make_neighbor_slip_step(flypy[p1], nb1, True, corrupted[p1 - 1] if p1 > 0 else None, RNG)
                err_type = "multi_sub_extra"
            else:
                corrupted = "".join(arr[:p2]) + "".join(arr[p2 + 1:])
                trace = make_clean_trace(corrupted, RNG)
                trace[p1] = make_neighbor_slip_step(flypy[p1], nb1, True, corrupted[p1 - 1] if p1 > 0 else None, RNG)
                err_type = "multi_sub_omit"

        samples.append({
            "stratum": "S4_MULTI_ERROR",
            "error_type": err_type,
            "left_context": left_ctx,
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": trace,
            "intended_output": text,
            "intended_pinyin": py,
            "acceptable_top1": [text],
            "should_correct": True,
            "must_preserve_original": False,
        })
    return samples[:count]


def sample_user_dict() -> List[dict]:
    """
    120 samples over 60 synthetic user-dictionary entries:
    each term gets 1 clean preservation sample + 1 noisy spatial-slip sample.
    (Because both share the exact phrase, connected-component grouping guarantees they land in the SAME split!)
    """
    samples = []
    for word, py, weight in USER_DICT_TERMS:
        syls = py.split()
        codes = [encode_flypy_syllable(s) for s in syls]
        assert len(codes) == len(word) and all(c is not None for c in codes), f"Bad user entry {word} {py}"
        flypy = "".join(codes)  # type: ignore[arg-type]
        entry_meta = {"word": word, "pinyin": py, "weight": weight}

        samples.append({
            "stratum": "S5_USER_DICT",
            "error_type": "user_clean",
            "left_context": "",
            "input_keys": flypy,
            "intended_keys": flypy,
            "touch_trace": make_clean_trace(flypy, RNG),
            "intended_output": word,
            "intended_pinyin": py,
            "acceptable_top1": [word],
            "user_dict_entry": entry_meta,
            "should_correct": False,
            "must_preserve_original": True,
        })

        pos = RNG.randint(0, len(flypy) - 1)
        orig_ch = flypy[pos]
        nb = RNG.choice([n for n, d in NEIGHBORS[orig_ch] if d <= 1.25] or [n for n, _ in NEIGHBORS[orig_ch]])
        corrupted = flypy[:pos] + nb + flypy[pos + 1:]
        trace = make_clean_trace(corrupted, RNG)
        trace[pos] = make_neighbor_slip_step(orig_ch, nb, True, corrupted[pos - 1] if pos > 0 else None, RNG)
        samples.append({
            "stratum": "S5_USER_DICT",
            "error_type": "user_sub",
            "left_context": "",
            "input_keys": corrupted,
            "intended_keys": flypy,
            "touch_trace": trace,
            "intended_output": word,
            "intended_pinyin": py,
            "acceptable_top1": [word],
            "user_dict_entry": entry_meta,
            "should_correct": True,
            "must_preserve_original": False,
        })
    return samples


def sample_en_mixed(data: dict, count: int) -> List[dict]:
    samples = []
    used = set()

    # 1. Brands from volare_eng.dict.yaml (require >= 4 chars or uppercase brand like DIY)
    for word, code, _w in data["eng_brands"]:
        if code in used:
            continue
        if len(code) < 3 or (len(code) == 3 and not any(c.isupper() for c in word)):
            continue
        used.add(code)
        acc = [word]
        if word.lower() != word:
            acc.append(word.lower())
        samples.append({
            "stratum": "S6_EN_MIXED",
            "error_type": "english_brand",
            "left_context": "",
            "input_keys": code,
            "intended_keys": code,
            "touch_trace": make_clean_trace(code, RNG),
            "intended_output": word,
            "intended_pinyin": "",
            "acceptable_top1": acc,
            "should_correct": False,
            "must_preserve_original": True,
        })

    # 2. Mixed CN-EN terms from cn_en_flypy.txt (using genuine Flypy codes!)
    for word, code in data["mixed_cn_en"]:
        if len(samples) >= count - 35:
            break
        if code in used:
            continue
        used.add(code)
        samples.append({
            "stratum": "S6_EN_MIXED",
            "error_type": "mixed_cn_en",
            "left_context": "",
            "input_keys": code,
            "intended_keys": code,
            "touch_trace": make_clean_trace(code, RNG),
            "intended_output": word,
            "intended_pinyin": "",
            "acceptable_top1": [word],
            "should_correct": False,
            "must_preserve_original": True,
        })

    # 3. Common lowercase English words >= 4 chars from en.dict.yaml
    for word, code in data["eng_common"]:
        if len(samples) >= count:
            break
        if code in used:
            continue
        used.add(code)
        samples.append({
            "stratum": "S6_EN_MIXED",
            "error_type": "english_common",
            "left_context": "",
            "input_keys": code,
            "intended_keys": code,
            "touch_trace": make_clean_trace(code, RNG),
            "intended_output": word,
            "intended_pinyin": "",
            "acceptable_top1": [word],
            "should_correct": False,
            "must_preserve_original": True,
        })
    return samples[:count]


# -------------------- Connected-Component Anti-Leakage 70/30 Split --------------------

def extract_tokens(sample: dict, known_words: Set[str]) -> Set[str]:
    """
    Extract canonical target text + all >=2-char Chinese constituent words + ASCII stems
    so any samples sharing any >=2-char lexical unit are locked into the same split.
    """
    tokens: Set[str] = set()
    out = sample["intended_output"]
    tokens.add("OUT:" + out)
    tokens.add("KEY:" + sample["intended_keys"])

    # ASCII lowercase stems (>=3 chars)
    for m in re.findall(r"[A-Za-z]{3,}", out):
        tokens.add("ASC:" + m.lower())

    # Maximal substring match against known >=2-char Chinese words (2..4 chars)
    han = "".join(re.findall(r"[\u4e00-\u9fff]+", out))
    for i in range(len(han)):
        for l in (4, 3, 2):
            if i + l <= len(han):
                sub = han[i:i + l]
                if sub in known_words:
                    tokens.add("ZH:" + sub)
    # Fallback 2-char bigrams when phrase wasn't segmented
    if len(han) >= 2 and not any(t.startswith("ZH:") for t in tokens):
        for i in range(len(han) - 1):
            tokens.add("BG:" + han[i:i + 2])
    return tokens


def assign_splits(samples: List[dict], known_words: Set[str]) -> Tuple[List[dict], dict]:
    n = len(samples)
    parent = list(range(n))

    def find(x: int) -> int:
        while parent[x] != x:
            parent[x] = parent[parent[x]]
            x = parent[x]
        return x

    def union(a: int, b: int):
        ra, rb = find(a), find(b)
        if ra != rb:
            parent[rb] = ra

    token_owner: Dict[str, int] = {}
    sample_tokens: List[Set[str]] = []
    for idx, s in enumerate(samples):
        toks = extract_tokens(s, known_words)
        sample_tokens.append(toks)
        for tok in toks:
            if tok in token_owner:
                union(idx, token_owner[tok])
            else:
                token_owner[tok] = idx

    comps: Dict[int, List[int]] = defaultdict(list)
    for idx in range(n):
        comps[find(idx)].append(idx)

    comp_list = list(comps.values())
    RNG.shuffle(comp_list)
    # Assign largest components first to maintain ~70/30 balance per stratum
    comp_list.sort(key=lambda c: -len(c))

    cal_counts: Dict[str, int] = defaultdict(int)
    hold_counts: Dict[str, int] = defaultdict(int)
    target_ratio = 0.70

    for g_idx, members in enumerate(comp_list):
        # Measure how assigning this component to calibration vs holdout affects per-stratum 70/30 ratio
        stratum_delta: Dict[str, int] = defaultdict(int)
        for m in members:
            stratum_delta[samples[m]["stratum"]] += 1

        # Greedy balance error
        err_cal = err_hold = 0.0
        for st, cnt in stratum_delta.items():
            tot = cal_counts[st] + hold_counts[st] + cnt
            err_cal += abs((cal_counts[st] + cnt) / max(1, tot) - target_ratio)
            err_hold += abs(cal_counts[st] / max(1, tot) - target_ratio)

        # Also check overall ratio
        tot_all = sum(cal_counts.values()) + sum(hold_counts.values()) + len(members)
        err_cal += 2.0 * abs((sum(cal_counts.values()) + len(members)) / max(1, tot_all) - target_ratio)
        err_hold += 2.0 * abs(sum(cal_counts.values()) / max(1, tot_all) - target_ratio)

        split = "calibration" if err_cal <= err_hold else "holdout"
        gid = f"grp_{g_idx:04d}"
        for m in members:
            samples[m]["split"] = split
            samples[m]["group_id"] = gid
            if split == "calibration":
                cal_counts[samples[m]["stratum"]] += 1
            else:
                hold_counts[samples[m]["stratum"]] += 1

    # Zero-leakage hard verification
    cal_tokens: Set[str] = set()
    hold_tokens: Set[str] = set()
    for idx, s in enumerate(samples):
        if s["split"] == "calibration":
            cal_tokens |= sample_tokens[idx]
        else:
            hold_tokens |= sample_tokens[idx]
    overlap = cal_tokens & hold_tokens
    assert len(overlap) == 0, f"Leakage detected across splits: {list(overlap)[:10]}"

    group_sizes = [len(c) for c in comp_list]
    largest_idx = 0 if not group_sizes else max(range(len(comp_list)), key=lambda i: len(comp_list[i]))
    largest_cnt = len(comp_list[largest_idx]) if comp_list else 0
    group_hist = {
        "size_1": sum(1 for g in group_sizes if g == 1),
        "size_2_3": sum(1 for g in group_sizes if 2 <= g <= 3),
        "size_4_6": sum(1 for g in group_sizes if 4 <= g <= 6),
        "size_7_10": sum(1 for g in group_sizes if 7 <= g <= 10),
        "size_11_plus": sum(1 for g in group_sizes if g >= 11),
    }

    def pct_val(vals: List[int], p: float) -> float:
        if not vals:
            return 0.0
        sv = sorted(vals)
        i = int(round((len(sv) - 1) * p))
        return float(sv[min(max(i, 0), len(sv) - 1)])

    def length_stats(subset: List[dict]) -> dict:
        lens = [len(x["input_keys"]) for x in subset]
        if not lens:
            return {}
        return {
            "count": len(lens),
            "min": min(lens),
            "p50": pct_val(lens, 0.50),
            "mean": round(sum(lens) / len(lens), 2),
            "p95": pct_val(lens, 0.95),
            "max": max(lens),
            "buckets": {
                "len_2_4": sum(1 for v in lens if 2 <= v <= 4),
                "len_5_8": sum(1 for v in lens if 5 <= v <= 8),
                "len_9_12": sum(1 for v in lens if 9 <= v <= 12),
                "len_13_plus": sum(1 for v in lens if v >= 13),
            },
        }

    def output_granularity(subset: List[dict]) -> dict:
        words = short_phrases = long_sentences = 0
        for x in subset:
            out = x["intended_output"]
            han_len = len(re.findall(r"[\u4e00-\u9fff]", out))
            if han_len == 0:
                words += 1  # ASCII/English brand or word
            elif han_len <= 3:
                words += 1
            elif han_len <= 5:
                short_phrases += 1
            else:
                long_sentences += 1
        return {
            "word_le3": words,
            "short_phrase_4_5": short_phrases,
            "long_sentence_ge6": long_sentences,
        }

    err_dist = {}
    for et in sorted({s["error_type"] for s in samples}):
        sub_et = [s for s in samples if s["error_type"] == et]
        err_dist[et] = {
            "calibration": sum(1 for x in sub_et if x["split"] == "calibration"),
            "holdout": sum(1 for x in sub_et if x["split"] == "holdout"),
            "total": len(sub_et),
        }

    stats = {
        "total": n,
        "connected_components": len(comp_list),
        "cross_split_token_overlap": len(overlap),
        "calibration_total": sum(cal_counts.values()),
        "holdout_total": sum(hold_counts.values()),
        "largest_group": {
            "group_id": f"grp_{largest_idx:04d}" if comp_list else "",
            "sample_count": largest_cnt,
            "pct_of_dataset": round(100.0 * largest_cnt / max(1, n), 2),
        },
        "group_size_histogram": group_hist,
        "per_stratum": {
            st: {
                "calibration": cal_counts[st],
                "holdout": hold_counts[st],
                "total": cal_counts[st] + hold_counts[st],
                "input_length": length_stats([s for s in samples if s["stratum"] == st]),
            }
            for st in sorted({s["stratum"] for s in samples})
        },
        "error_type_distribution": err_dist,
        "granularity_by_split": {
            "calibration": output_granularity([s for s in samples if s["split"] == "calibration"]),
            "holdout": output_granularity([s for s in samples if s["split"] == "holdout"]),
            "overall": output_granularity(samples),
        },
    }
    return samples, stats


def main():
    data = load_dicts()
    known_words = set(data["word_to_best"].keys()) | {w for w, _, _ in USER_DICT_TERMS}

    all_samples: List[dict] = []
    all_samples.extend(sample_valid_clean(data, 620))
    all_samples.extend(sample_spatial_sub(data, 620))
    all_samples.extend(sample_structural_edits(data))
    all_samples.extend(sample_multi_error(data, 250))
    all_samples.extend(sample_user_dict())
    all_samples.extend(sample_en_mixed(data, 150))

    assert len(all_samples) >= 1900, f"Too few samples: {len(all_samples)}"

    all_samples, split_stats = assign_splits(all_samples, known_words)

    # Sort deterministically by stratum then index and stamp canonical IDs
    prefixes = {
        "S1_CLEAN_XIAOHE": "s1",
        "S2_SPATIAL_SUB": "s2",
        "S3_STRUCTURAL_EDITS": "s3",
        "S4_MULTI_ERROR": "s4",
        "S5_USER_DICT": "s5",
        "S6_EN_MIXED": "s6",
    }
    counters: Dict[str, int] = defaultdict(int)
    for s in all_samples:
        st = s["stratum"]
        counters[st] += 1
        s["id"] = f"{prefixes[st]}_{counters[st]:04d}"
        s["schema_id"] = "double_pinyin_flypy"

    OUT_JSONL.parent.mkdir(parents=True, exist_ok=True)
    with OUT_JSONL.open("w", encoding="utf-8") as f:
        for s in all_samples:
            f.write(json.dumps(s, ensure_ascii=False) + "\n")

    review_shortlist = []
    for s in all_samples:
        if s["stratum"] == "S1_CLEAN_XIAOHE" and s["error_type"] == "hard_negative_clean":
            if s["intended_output"] in ("跟手", "增大") or len(review_shortlist) < 12:
                review_shortlist.append({
                    "id": s["id"],
                    "stratum": s["stratum"],
                    "error_type": s["error_type"],
                    "input_keys": s["input_keys"],
                    "intended_output": s["intended_output"],
                    "rival_word": s.get("rival_word", ""),
                    "split": s["split"],
                    "reason": "hard_negative_low_freq_vs_high_freq_neighbor",
                })
        elif s["stratum"] == "S5_USER_DICT" and s["error_type"] == "user_clean" and sum(1 for r in review_shortlist if r["stratum"] == "S5_USER_DICT") < 6:
            review_shortlist.append({
                "id": s["id"],
                "stratum": s["stratum"],
                "error_type": s["error_type"],
                "input_keys": s["input_keys"],
                "intended_output": s["intended_output"],
                "split": s["split"],
                "reason": "synthetic_user_dict_domain_term",
            })
        elif s["stratum"] == "S6_EN_MIXED" and s["error_type"] == "mixed_cn_en" and sum(1 for r in review_shortlist if r["stratum"] == "S6_EN_MIXED") < 6:
            review_shortlist.append({
                "id": s["id"],
                "stratum": s["stratum"],
                "error_type": s["error_type"],
                "input_keys": s["input_keys"],
                "intended_output": s["intended_output"],
                "split": s["split"],
                "reason": "cn_en_mixed_short_code_preservation",
            })

    s6_items = [s for s in all_samples if s["stratum"] == "S6_EN_MIXED"]
    s6_coverage = {
        "english_brand": sum(1 for x in s6_items if x["error_type"] == "english_brand"),
        "english_common": sum(1 for x in s6_items if x["error_type"] == "english_common"),
        "mixed_cn_en": sum(1 for x in s6_items if x["error_type"] == "mixed_cn_en"),
        "sample_brands": [x["intended_output"] for x in s6_items if x["error_type"] == "english_brand"][:12],
        "sample_mixed": [x["intended_output"] for x in s6_items if x["error_type"] == "mixed_cn_en"][:12],
    }

    OUT_MANIFEST.parent.mkdir(parents=True, exist_ok=True)
    manifest = {
        "version": "1.1",
        "seed": 20261130,
        "schema_id": "double_pinyin_flypy",
        "valid_flypy_pairs": len(VALID_PAIRS),
        "qwerty_geometry": {"key_w": KEY_W, "key_h": KEY_H, "pitch_x": PITCH_X, "pitch_y": PITCH_Y},
        "user_dict_entries": [
            {"word": w, "pinyin": p, "flypy": "".join(encode_flypy_syllable(s) or "" for s in p.split()), "weight": wt}
            for w, p, wt in USER_DICT_TERMS
        ],
        "s6_coverage": s6_coverage,
        "human_review_shortlist": review_shortlist,
        "split_stats": split_stats,
    }
    OUT_MANIFEST.write_text(json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(split_stats, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
