# Volare Xiaohe release model

`volare-xiaohe-350-v1.lm` is a read-only `CYT9NGR3` model. Its manifest records exact public input hashes, model counts, build parameters and output SHA-256. Rebuild from the repository root with `python3 tools/ime_lab/ngram/build_xiaohe_release_model.py`. Run it with `--check` to reproduce and compare both bundled release files without writing them.

The builder reads a locally cached archive for `iDvel/rime-ice` at revision `9e66b0729083b37d217312294f6d516c8d7234be`. It verifies the complete archive hash, the repository license hash and each dictionary member hash. The only dictionary members used are `cn_dicts/8105.dict.yaml`, `cn_dicts/base.dict.yaml` and `cn_dicts/ext.dict.yaml`. It reads no generated overlay, association table, corpus file, benchmark, UserDB, personal dictionary or network input. The builder's fixed input list and pinned hashes guard this source boundary.

The model includes up to 60,000 written words plus sentence markers. It combines duplicate readings by keeping the maximum dictionary weight for each written word. Single-character words are retained in the vocabulary, while phrase segmentation uses multi-character modeled words only. The unigram distribution is a normalized dictionary-weight prior.

Bigram and trigram evidence is derived only from individual `base.dict.yaml` phrase entries with weight at least 5. The builder deduplicates identical written phrases by maximum weight, then segments each phrase deterministically into modeled dictionary words. It counts adjacent pairs and triples only within a successfully segmented source phrase. It does not join separate phrase entries, add sentence-boundary counts or synthesize triples from pairs. The segmentation uses the fewest tokens, then the greatest sum of `log1p` dictionary weights, then UTF-8 lexical order. The resulting weights are dictionary phrase evidence, not sentence-level observed co-occurrence counts.

The pinned Rime-ice repository's `LICENSE` is GPL-3.0 and its SHA-256 is recorded in the manifest. The underlying dictionary-data provenance has not been independently audited, so the repository license is not a separate clearance of each upstream data item.

The model is available for diagnostics and explicit experiments. Production unigram, bigram and trigram score weights remain neutral at zero pending measured ablation evidence. The presence of higher-order tables does not establish a long-sentence accuracy improvement.

The model builder does not read personal or evaluation data, and the model contains no raw phrases. Installation verifies the fixed release hash, size and header before atomically replacing the file in the app's private `files/language_models` directory. The native loader validates the index tables before publishing a successful mmap acknowledgement.
