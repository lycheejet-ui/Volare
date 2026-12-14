#!/usr/bin/env python3
"""Build Volare's pinned offline Xiaohe model from selected Rime-ice dictionaries.

Only the verified public archive and three explicitly listed dictionary members are
read. Higher-order counts are accumulated independently inside individual base
dictionary phrases after deterministic segmentation into modeled multi-character
words. Phrase weights are evidence weights, not sentence-level corpus counts.
"""
from __future__ import annotations

import argparse
import collections
import hashlib
import json
import math
from pathlib import Path
import struct
from typing import Callable
import zipfile

ROOT = Path(__file__).resolve().parents[3]
ASSET = Path('app/src/main/assets/language_models')
NAME = 'volare-xiaohe-350-v1'
ARCHIVE = '.gradle/chinese-data/9e66b0729083b37d217312294f6d516c8d7234be.zip'
ARCHIVE_SHA256 = '85c66668255de755b51d3513ecdc612eada0e0b8d4ea27716a046257f17464e0'
ARCHIVE_ROOT = 'rime-ice-9e66b0729083b37d217312294f6d516c8d7234be/'
LICENSE_SHA256 = '3972dc9744f6499f0f9b2dbf76696f2ae7ad8af9b23dde66d6af86c9dfb36986'
INPUTS = {
    'cn_dicts/8105.dict.yaml': '1f9a42b91dea6982baee2551981780271aeffd78876662b9c9f324e56b37b120',
    'cn_dicts/base.dict.yaml': '19f6f96f5dfe553545f36c979001a12e3f3c0316f4e23f4382960a13e93e7550',
    'cn_dicts/ext.dict.yaml': 'f3843fecd2ec69ab823360383e8a07b4a69f4189133a87186f1702b350c1db2e',
}
ALLOWED_INPUTS = ('cn_dicts/8105.dict.yaml', 'cn_dicts/base.dict.yaml', 'cn_dicts/ext.dict.yaml')
FORBIDDEN_SOURCE_MARKERS = ('opensubtitles', 'subtitle', 'opus', 'lccc', 'association')
HEADER = struct.Struct('<8sIIIIQQQffII10Q')
MASK64 = (1 << 64) - 1
KEY_MASK = MASK64 ^ 0xFFFFFF
MAX_VOCABULARY = 60000
MIN_PHRASE_WEIGHT = 5.0
MIN_NGRAM_COUNT = 5.0
MIN_CONTEXT_TOTAL = 80.0
INTERPOLATION = 0.75


def han(word: str) -> bool:
    return bool(word) and all(
        0x3400 <= ord(c) <= 0x9FFF or 0x20000 <= ord(c) <= 0x2A6DF for c in word
    )


def word_hash(word: str) -> int:
    h = 14695981039346656037
    for b in word.encode('utf-8'):
        h = ((h ^ b) * 1099511628211) & MASK64
    return h or 1


def quantize(value: float) -> int:
    q = value * 1024.0
    result = int(q - 0.5 if q < 0 else q + 0.5)
    if not -32768 < result < 32767:
        raise ValueError('Unexpected log-probability outside compact range')
    return result


def archive_bytes(root: Path) -> tuple[dict[str, bytes], str]:
    if tuple(INPUTS) != ALLOWED_INPUTS:
        raise ValueError('Unexpected release-model input set')
    if any(marker in name.lower() for name in INPUTS for marker in FORBIDDEN_SOURCE_MARKERS):
        raise ValueError('Forbidden source marker found in release-model input set')
    archive_path = root / ARCHIVE
    archive_data = archive_path.read_bytes()
    archive_hash = hashlib.sha256(archive_data).hexdigest()
    if archive_hash != ARCHIVE_SHA256:
        raise ValueError('Pinned Rime-ice archive SHA-256 mismatch')
    with zipfile.ZipFile(archive_path) as archive:
        if hashlib.sha256(archive.read(ARCHIVE_ROOT + 'LICENSE')).hexdigest() != LICENSE_SHA256:
            raise ValueError('Pinned repository license SHA-256 mismatch')
        result = {}
        for name, expected in INPUTS.items():
            data = archive.read(ARCHIVE_ROOT + name)
            if hashlib.sha256(data).hexdigest() != expected:
                raise ValueError(f'Pinned dictionary SHA-256 mismatch: {name}')
            result[name] = data
    return result, archive_hash


def parse_dictionary(data: bytes) -> list[tuple[str, float]]:
    rows = []
    body = False
    for line in data.decode('utf-8').splitlines():
        if not body:
            body = line == '...'
            continue
        if not line or line.startswith('#'):
            continue
        cols = line.split('\t')
        if len(cols) < 3 or not han(cols[0]) or len(cols[0]) > 8:
            continue
        try:
            weight = float(cols[2])
        except ValueError:
            continue
        if math.isfinite(weight) and weight > 0:
            rows.append((cols[0], weight))
    return rows


def make_trie(ids: dict[str, int], weights: dict[str, float]) -> dict:
    root: dict = {}
    for word, word_id in ids.items():
        if len(word) < 2:
            continue
        node = root
        for char in word:
            node = node.setdefault(char, {})
        node[''] = (word, word_id, weights[word])
    return root


def segment_phrase(phrase: str, trie: dict) -> list[int] | None:
    # Prefer fewer, longer dictionary terms, then higher-frequency terms, then a
    # stable lexical tie-break. Single-character fallback is deliberately absent.
    dp: list[tuple[list[int], float, tuple[bytes, ...]] | None] = [None] * (len(phrase) + 1)
    dp[0] = ([], 0.0, ())
    for start in range(len(phrase)):
        previous = dp[start]
        if previous is None:
            continue
        node = trie
        for end in range(start, min(len(phrase), start + 8)):
            node = node.get(phrase[end])
            if node is None:
                break
            terminal = node.get('')
            if terminal is None:
                continue
            word, word_id, weight = terminal
            next_index = end + 1
            if start == 0 and next_index == len(phrase):
                continue
            ids, score, lexical = previous
            candidate = (ids + [word_id], score + math.log1p(weight), lexical + (word.encode('utf-8'),))
            old = dp[next_index]
            if old is None or (len(candidate[0]), -candidate[1], candidate[2]) < (len(old[0]), -old[1], old[2]):
                dp[next_index] = candidate
    result = dp[-1]
    return result[0] if result and len(result[0]) >= 2 else None


def smooth_row(counts: dict[int, float], lower: Callable[[int], float], minimum: float, context_minimum: float) -> tuple[list[tuple[int, float]], float]:
    total = math.fsum(counts.values())
    if total < context_minimum:
        return [], 0.0
    kept = [(word, count) for word, count in sorted(counts.items()) if count >= minimum]
    if not kept:
        return [], 0.0
    probs = [INTERPOLATION * count / total + (1.0 - INTERPOLATION) * lower(word) for word, count in kept]
    kept_mass = math.fsum(probs)
    lower_mass = math.fsum(lower(word) for word, _ in kept)
    backoff = math.log(max(1e-12, 1.0 - kept_mass) / max(1e-12, 1.0 - lower_mass))
    return [(word, prob) for (word, _), prob in zip(kept, probs)], backoff


def phrase_counts(phrases: dict[str, float], trie: dict) -> tuple[dict, dict, dict]:
    bigrams: dict[int, dict[int, float]] = collections.defaultdict(lambda: collections.defaultdict(float))
    trigrams: dict[tuple[int, int], dict[int, float]] = collections.defaultdict(lambda: collections.defaultdict(float))
    segmented, skipped, mass = 0, 0, 0.0
    for phrase, weight in sorted(phrases.items(), key=lambda item: item[0].encode('utf-8')):
        if len(phrase) < 2 or weight < MIN_PHRASE_WEIGHT:
            continue
        sequence = segment_phrase(phrase, trie)
        if sequence is None:
            skipped += 1
            continue
        segmented += 1
        mass += weight
        for index in range(len(sequence) - 1):
            first, second = sequence[index], sequence[index + 1]
            bigrams[first][second] += weight
            if index + 2 < len(sequence):
                trigrams[(first, second)][sequence[index + 2]] += weight
    return bigrams, trigrams, {
        'segmented_phrase_entries': segmented, 'skipped_phrase_entries': skipped,
        'segmented_phrase_weight_sum': int(mass),
    }


def build(root: Path) -> tuple[bytes, dict]:
    source_data, archive_hash = archive_bytes(root)
    parsed = {name: parse_dictionary(data) for name, data in source_data.items()}
    weights: dict[str, float] = {}
    for name in ALLOWED_INPUTS:
        for word, weight in parsed[name]:
            # Reading variants are one written vocabulary item.
            weights[word] = max(weights.get(word, 0.0), weight)

    # Keep all single-character dictionary entries, then the highest-weight words.
    ranked = sorted(weights, key=lambda w: (len(w) != 1, -weights[w], w.encode('utf-8')))[:MAX_VOCABULARY]
    ranked.sort(key=lambda w: (-weights[w], w.encode('utf-8')))
    capacity = 1
    while capacity < 2 * (len(ranked) + 2):
        capacity *= 2
    slots = [0] * capacity
    words = []
    collisions = 0
    for word in ranked:
        key = word_hash(word)
        high = key & KEY_MASK
        index = key & (capacity - 1)
        while slots[index] and slots[index] & KEY_MASK != high:
            index = (index + 1) & (capacity - 1)
        if slots[index]:
            collisions += 1
            continue
        slots[index] = high | (len(words) + 1)
        words.append(word)
    ids = {word: index for index, word in enumerate(words)}
    eos, bos = len(words), len(words) + 1
    total_mass = math.fsum(weights[word] for word in words) + 2.0
    unigram = [(weights[word] / total_mass) for word in words] + [1.0 / total_mass, 1.0 / total_mass]
    trie = make_trie(ids, weights)

    base_phrase_weights: dict[str, float] = {}
    for phrase, weight in parsed['cn_dicts/base.dict.yaml']:
        base_phrase_weights[phrase] = max(base_phrase_weights.get(phrase, 0.0), weight)
    bigram_counts, trigram_counts, phrase_stats = phrase_counts(base_phrase_weights, trie)

    bigram_rows: dict[int, list[tuple[int, float]]] = {}
    history_backoff: dict[int, float] = {}
    begin, next_ids, bigram_logp, bigram_backoff = [], [], [], []
    for history in range(len(unigram)):
        begin.append(len(next_ids))
        row, backoff = smooth_row(bigram_counts.get(history, {}), unigram.__getitem__, MIN_NGRAM_COUNT, MIN_CONTEXT_TOTAL)
        bigram_rows[history] = row
        history_backoff[history] = backoff
        for next_word, probability in row:
            next_ids.append(next_word)
            bigram_logp.append(quantize(math.log(probability)))
            bigram_backoff.append(0)
    begin.append(len(next_ids))
    bigrams = len(next_ids)

    bigram_probability = {history: dict(row) for history, row in bigram_rows.items()}
    def lower_bigram(history: int, next_word: int) -> float:
        explicit = bigram_probability.get(history, {}).get(next_word)
        return explicit if explicit is not None else math.exp(history_backoff.get(history, 0.0)) * unigram[next_word]

    # A bigram's stored backoff supports trigram lookup after that two-word history.
    trigram_rows: dict[tuple[int, int], list[tuple[int, float]]] = {}
    for history in range(len(unigram)):
        for index in range(begin[history], begin[history + 1]):
            next_word = next_ids[index]
            counts = trigram_counts.get((history, next_word), {})
            row, backoff = smooth_row(counts, lambda word: lower_bigram(next_word, word), MIN_NGRAM_COUNT, MIN_CONTEXT_TOTAL)
            bigram_backoff[index] = quantize(backoff)
            # Save the row in id order for the compact trigram section below.
            trigram_rows[(history, next_word)] = row

    tri_begin, tri_next_ids, tri_logp = [0], [], []
    for history, next_word in (
        ( (history, next_ids[index]) for history in range(len(unigram)) for index in range(begin[history], begin[history + 1]) )
    ):
        for word, probability in trigram_rows.get((history, next_word), ()):
            tri_next_ids.append(word)
            tri_logp.append(quantize(math.log(probability)))
        tri_begin.append(len(tri_next_ids))
    trigrams = len(tri_next_ids)

    pack = lambda fmt, seq: struct.pack('<' + str(len(seq)) + fmt, *seq)
    sections = [
        pack('Q', slots), pack('h', [value for index, p in enumerate(unigram) for value in (quantize(math.log(p)), quantize(math.log(p)), quantize(history_backoff[index]))]),
        pack('I', begin), b''.join(index.to_bytes(3, 'little') for index in next_ids), pack('h', bigram_logp),
        pack('h', bigram_backoff), pack('I', [tri_begin[index << 6] for index in range((bigrams >> 6) + 1)]),
        pack('H', [tri_begin[index] - tri_begin[(index >> 6) << 6] for index in range(bigrams + 1)]),
        b''.join(index.to_bytes(3, 'little') for index in tri_next_ids), pack('h', tri_logp),
    ]
    offsets, cursor = [], HEADER.size
    for section in sections:
        cursor = (cursor + 7) & ~7
        offsets.append(cursor)
        cursor += len(section)
    unseen = math.log(min(unigram) * 0.5)
    output = bytearray(cursor)
    output[:HEADER.size] = HEADER.pack(
        b'CYT9NGR3', 3, len(unigram), eos, bos, bigrams, trigrams, capacity,
        unseen, unseen, 6, 0, *offsets
    )
    for offset, section in zip(offsets, sections):
        output[offset:offset + len(section)] = section

    manifest = {
        'id': NAME, 'model_version': 1, 'format': 'CYT9NGR3', 'format_version': 3,
        'asset': f'language_models/{NAME}.lm', 'bytes': len(output),
        'sha256': hashlib.sha256(output).hexdigest(), 'words': len(unigram),
        'bigrams': bigrams, 'trigrams': trigrams, 'available_orders': [1, 2, 3],
        'higher_order_policy': 'internal phrase counts only; no cross-entry or sentence-boundary counts',
        'bigram_scope': 'adjacent modeled multi-character words segmented within one base dictionary phrase',
        'sources': [{
            'archive': ARCHIVE, 'archive_sha256': archive_hash, 'member': name, 'sha256': digest,
        } for name, digest in INPUTS.items()],
        'repository': 'iDvel/rime-ice',
        'revision': '9e66b0729083b37d217312294f6d516c8d7234be',
        'repository_license': {'member': 'LICENSE', 'sha256': LICENSE_SHA256, 'spdx': 'GPL-3.0'},
        'phrase_source': {
            'member': 'cn_dicts/base.dict.yaml', 'minimum_weight': MIN_PHRASE_WEIGHT,
            **phrase_stats,
            'interpretation': 'dictionary phrase weights are evidence weights and are not sentence-level corpus counts',
        },
        'licenses': ['rime-ice repository GPL-3.0; underlying dictionary-data provenance was not independently audited'],
        'parameters': {
            'max_vocabulary': MAX_VOCABULARY, 'minimum_phrase_weight': MIN_PHRASE_WEIGHT,
            'minimum_count': MIN_NGRAM_COUNT, 'minimum_context_total': MIN_CONTEXT_TOTAL,
            'association_interpolation': INTERPOLATION, 'log_quantization_scale': 1024,
            'segmentation': 'minimum token count, then maximum sum(log1p(dictionary weight)), then UTF-8 lexical order; multi-character tokens only',
        },
        'hash_collisions_dropped': collisions,
        'build': 'python3 tools/ime_lab/ngram/build_xiaohe_release_model.py',
        'builder_sha256': hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
        'private_data_used': False, 'evaluation_data_used': False,
    }
    return bytes(output), manifest


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output-dir', type=Path, default=ROOT / ASSET)
    parser.add_argument('--check', action='store_true', help='Verify release bytes without writing')
    args = parser.parse_args()
    data, manifest = build(ROOT)
    text = json.dumps(manifest, ensure_ascii=False, indent=2) + '\n'
    lm = args.output_dir / f'{NAME}.lm'
    meta = args.output_dir / f'{NAME}.manifest.json'
    if args.check:
        if lm.read_bytes() != data or meta.read_text(encoding='utf-8') != text:
            raise SystemExit('Reproduction differs from the bundled release assets')
    else:
        args.output_dir.mkdir(parents=True, exist_ok=True)
        lm.write_bytes(data)
        meta.write_text(text, encoding='utf-8')
    print(json.dumps({key: manifest[key] for key in ('id', 'words', 'bigrams', 'trigrams', 'bytes', 'sha256')}, ensure_ascii=False))


if __name__ == '__main__':
    main()
