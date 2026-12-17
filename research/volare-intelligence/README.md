# Volare Intelligence Research

VIR is an offline research workspace for studying personal candidate ranking, touch behavior, adjacent-key substitutions, and context models. It is separate from the Android build. Its scripts read the existing profile export and never change it.

## Layout

- tools: streaming profile reader, label rules, ranking models, metrics, and experiment entry point.
- data: source-data location and privacy boundaries. Raw profile files do not belong here or in Git.
- analysis: source audits and data-gap notes.
- experiments: aggregate machine-readable results.
- models: model format notes. Locally trained personal parameters are ignored by Git.
- benchmarks: host timing notes and future device benchmark protocol.
- reports: generated, redacted study reports.
- tests: Python standard-library regression checks.

## Run

The current environment uses Python 3.7.3 and NumPy 1.21.6. No model library installation is required. From the Volare repository root, run:

    python3 research/volare-intelligence/tools/run_research.py

The input defaults to the existing sibling file ../volare_input_profile/volare_input_profile_20261213.json. Override it with --input /absolute/path/to/profile.json. Use --no-export-models to skip local parameter files. The command writes a redacted report, aggregate metrics, and optional weights under the ignored models/personal/ directory.

Run regression checks with:

    python3 -m unittest discover -s research/volare-intelligence/tests -v

The scripts have no network client and do not invoke cloud APIs. The profile reader parses the top-level events array incrementally, discards raw event dictionaries after normalization, and does not print event content. Text and codes stay in process memory for past-only feature construction.

## Labels and evaluation

Strong labels require FULL_COMMIT, CANDIDATE_SELECTION, successful commit, and a selected candidate that resolves against the recorded candidate list. When selected_candidate_index is present, it must point to the selected candidate. If committed_text differs from that candidate only by trailing whitespace, the reader normalizes the target to the indexed candidate text. It does not use fuzzy matching. Partial and expanded selections are medium reliability and are not used to train rankers. Raw-code commits, selections outside the recorded list, and ambiguous feedback are weak or unusable.

The profile does not record which candidates were actually visible. Pairwise ranker experiments therefore use only the selected candidate versus Rime rank 0 as a weak exposure proxy. Other unselected candidates are not treated as negatives. A learned promotion also requires at least two earlier selections of the same candidate for the same code; otherwise the ranker abstains and preserves Rime rank 0. Results measure agreement with user behavior, not semantic correctness. Splits are chronological; all candidates for an event stay together. Rolling user history updates only after an event is scored.

The first strict audit found 4,439 exact selected-text matches among 4,605 successful full candidate commits. A follow-up audit confirmed that the remaining 166 all had a valid selected index and differed only by one trailing whitespace character. With index-bound whitespace normalization, all 4,605 are strong selection labels. The 5,015-event Rime/U5/Stage 3.5 baseline denominator is unchanged; whitespace normalization raises measured agreement because it removes commit-formatting noise.

Rime, current U5, and Stage 3.5 use the full set of accepted commits to reproduce the archive denominator. Those values are descriptive replays. Stage 3.5 also gets a four-fold forward test: gate settings are selected only on each training prefix. Candidate ranker comparisons use strong labels and four forward test folds after an initial training block.

For the corrected Phase 1 report, run python3 research/volare-intelligence/tools/run_research.py --no-export-models --output-stem phase1. The candidate exposure instrumentation proposal is in analysis/phase1_candidate_exposure_spec.md; the proposal has not changed Android behavior or collection defaults.

Phase completion and the current APK decision are summarized in analysis/phase1_status.md. The generated corrected results are in reports/phase1_research_report.md and experiments/phase1_metrics.json.

## Safety boundaries

Research assets do not enter Gradle. This project does not change Rime/JNI, the live correction path, candidate commit behavior, personal-data schemas, app version, or collection defaults. Original exports and user-specific model weights stay local and out of Git. These offline results do not authorize production use.
