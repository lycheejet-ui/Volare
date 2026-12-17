# VIR Phase 1 status

Date: 2026-12-15

## Completion

The offline research platform requirements from the project brief are complete: streaming data read, label grading, feature extraction, chronological splits, Rime/U5/Stage 3.5 replay, and shared evaluation metrics are implemented. The corrected run is recorded in reports/phase1_research_report.md and experiments/phase1_metrics.json.

The Phase 0 label audit was corrected before freezing the Phase 1 baseline. All 166 full candidate commits previously treated as unmatched were verified using the stored selected index. Each selected slot matched its committed text after removing one trailing whitespace character. The research reader now binds the label to that slot and normalizes only that whitespace-only difference. No ambiguous index-to-candidate cases were added as strong labels.

## Research decision

- Do not ship a candidate ranker from this archive. The prior-only model has a small observed gain (+13 net in the forward-test sample), but the paired 95% confidence interval for Top-1 change includes zero. Logistic and MLP do not change Rime's ordering in forward tests.
- Keep Stage 3.5 as an offline candidate for later validation. It has +16 net in four forward folds, but the current archive covers about 5.78 days for one user and has no candidate visibility data.
- Do not treat unexposed candidates as negative examples. The current export cannot establish which items appeared in the viewport or on later pages.

## Next prerequisite

Add candidate exposure capture as a separate research instrumentation change before doing further ranker studies. The design is in analysis/phase1_candidate_exposure_spec.md. It must use the existing recording and privacy gates, bind exposure to an immutable candidate snapshot, and persist only through the encrypted background writer. After that build has been used for at least 30 days, export a new profile and rerun the chronological evaluation.

The current export, volare_input_profile_20261213.json, is schema 1.0 and has no exposure, touch-coordinate, or context-window records. No APK model integration is justified by the evidence in this study.
