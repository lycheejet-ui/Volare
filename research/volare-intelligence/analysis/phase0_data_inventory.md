# Phase 0 data and implementation inventory

## Archive and labels

The local export is schema 1.0, 61,078,281 bytes (58.25 MiB), with 5,015 timestamped events across about 5.78 days, one user, and the Flypy layout. It has 121,116 recorded candidate items and 10 truncated candidate lists. Events contain raw code, preedit, candidate text/rank/origin/type/comment, learned status, rime_correction_hint, U5/personalized-shadow judgment, commit result, and continuation/composition metadata.

There are 4,605 events with successful FULL_COMMIT + CANDIDATE_SELECTION metadata. In 166 of those, the selected index is within the stored list but committed_text does not match any candidate item's text, so the requested strict label rule excludes them. The VIR training set therefore has 4,439 strong rows, 318 medium rows (partial or expanded selections), and 258 weak/unusable rows. The historical report states 4,605 strong events; this direct field-level reconciliation preserves its baseline denominator and does not silently treat the 166 unmatched targets as candidate labels.

The strict strong rule is FULL_COMMIT + CANDIDATE_SELECTION + successful commit + committed text present in recorded candidates. Candidate exposure is absent, so a recorded but unselected item is not treated as a negative. The pairwise prototype uses only the selected item against Rime rank 0 as a weak proxy. Results describe agreement with observed user choices, not semantic correctness.

The profile contains no touch coordinates, explicit candidate-bar exposure/page visibility, previous committed words, or bounded sentence context. It cannot support real PTI or PCM training, user-efficiency measures such as page turns/reversals, or a GRU. The archive does preserve Rime's reading-adjustment hints. They describe engine recoding, not a user-confirmed typo. VIR derives syllable codes only from the authoritative Kotlin DoublePinyinScheme.FLYPY mapping.

The earlier Phase 0 taxonomy reported 16,836/17,108 (98.4%) adjacent substitutions using 258 syllable codes induced from non-equals archive hints at a 90% agreement threshold. Recomputing with the authoritative Kotlin Flypy map yields 21,867/22,700 (96.33%). The accepted maps and denominators differ; neither statistic establishes that the user physically mistyped or slipped on a key. The VIR report preserves both methods instead of treating them as the same metric.

## Existing Android implementation

- PersonalInputRecorder records only while its user-controlled recording state is active, and filters supported Flypy input plus secret, OTP/sensitive, ASCII, and internal targets. It captures candidate snapshots and commit/U5 correlation; a recorded candidate list is bounded to 32. It does not store preceding committed text, touch samples, or per-page visibility in the profile schema.
- PersonalInputCryptoAndStore persists input events in framed AES-256-GCM records backed by Android Keystore, with CRC integrity checks and recovery states. App-side recording uses queued/background persistence. The VIR CLI reads the user's exported profile only; it does not open Android private storage.
- PersonalTouchRecorder has a separate opt-in local queue/worker. TouchSample stores the dispatched letter, per-key and keyboard-surface normalized coordinates, key rectangle, layout ID and geometry fingerprint, orientation, pointer count/ID, event kind, sequence/time, and quality. It has no pressure field or device-unique identifier. TouchModelStore keeps geometry-fingerprint buckets encrypted with AES-GCM.
- PersonalTouchProfile tracks per-key centers, medians, spread, variance/covariance, confidence, and a target center. TouchProbabilityModel computes candidate-key likelihoods and posterior probabilities with a row-aware 2D Gaussian. It is already a spatial probability model; VIR has no archived coordinates or intended-key labels to evaluate it. The CORRECTION_RELATED sample is a prior tap followed quickly by backspace and a nearby retap, not proof of which key the user intended.
- PersonalLanguageAssetsStore stores local lexicon/phrase and usage summaries in its own versioned state file, supports managed Rime dictionary synchronization through its RimeBridge, and can import/export bundles. The supplied input-event archive does not include its full asset state or per-candidate vocabulary features.
- XiaoheU5CorrectionEngine accepts left context, touch observations, base/shadow candidates, revision tokens, and has abstain/promotion gates. U5Models records decision, confidence, source and edit diagnostics. XiaoheCorrectionEngine.mode defaults to SHADOW_ONLY; any U5 replay in this report is an offline counterfactual over recorded judgments, not a live candidate change.
- XiaoheCorrectionEngine also exposes shadow N-gram context scores. ImeSessionController publishes candidate snapshots and connects eligible events to the recorder; ImeKeyRouter captures a selection and records only after accepted commit. Current archive fields do not preserve the runtime context or page exposure needed to reconstruct those decisions.
- RimeEngine.kt provides the Kotlin/JNI bridge for user dictionary export, restore, and managed-entry sync. VIR does not call Rime or JNI.

## Research-only collection design

1. Candidate exposure: record visible candidate ranks and page plus candidate revision at display time, then bind the selected rank to that same snapshot. Record page navigation and immediate reversal so an item never shown is not a negative.
2. Touch: if local touch learning is enabled, bind dispatched key, normalized coordinate, and geometry fingerprint. Keep layout/orientation buckets separate. Treat backspace and adjacent retap as a suspected correction; only create intended-key labels from an explicitly defined, conservative confirmation rule.
3. Context: keep a short previous-token window in memory by default. Exclude incognito, password, OTP, and protected editors. If durable context training is later approved, store bounded token features in the existing encrypted local event store with explicit retention, deletion, and retraining behavior. Do not log or upload context text.

This collection design is a research proposal and has not changed Android code or defaults.
