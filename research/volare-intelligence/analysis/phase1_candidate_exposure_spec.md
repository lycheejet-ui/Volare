# Phase 1: candidate exposure data specification

Status: research design only. No Android collection behavior or defaults have been changed.

## Why this is needed

The available schema 1.0 export has 5,015 events over 5.78 days. It contains candidate snapshots and accepted selections, but it does not record which candidate rows were actually visible. A candidate present in a saved snapshot may have been below the fold or on a later page. Treating every unselected snapshot item as a negative would therefore create false training examples and preserve position bias.

The label audit also found that all 166 previously unmatched full candidate commits had a valid selected index pointing to the chosen candidate. The committed text contained one trailing whitespace character. The research reader now verifies the index-to-candidate binding and normalizes this whitespace-only difference. It does not infer a positive label from text similarity when the selected index points elsewhere.

## Minimal exposure record

Attach exposure metadata to the accepted selection event for the same immutable candidate snapshot:

- snapshot_id, candidate_revision, and composition/session identity;
- each candidate rank that was actually rendered in the candidate bar or within the expanded-page viewport;
- page or surface identifier, first-visible monotonic time, and number of distinct visible intervals;
- selected candidate rank and selection trigger, already recorded by the current commit event;
- a completeness flag for truncated candidate lists or interrupted tracking.

Store candidate ranks and snapshot references, not a second copy of candidate text. Keep the exposure accumulator in memory during composition and persist it through the existing encrypted background writer when the accepted commit event is written. Do not perform file I/O from Compose rendering or the input hot path.

## Capture rules

1. Count exposure only after the candidate has a non-empty laid-out viewport and is attached to the visible candidate surface. Lazy-list precomposition, cached rows, offscreen pages, and candidates merely present in the engine snapshot do not count.
2. Bind every exposure interval to one candidate revision and snapshot. Clear the accumulator when the composition or snapshot identity changes; never attach old exposure to refreshed candidates.
3. Capture only when the existing Personal Input recording state is active and the existing schema, secret-editor, ASCII, internal-target, and private-candidate gates allow the event.
4. Preserve historical compatibility: absent exposure metadata means unknown; it must not be interpreted as “not shown.”
5. A selected candidate is a positive behavior label. A candidate visible in the same snapshot but not selected is at most a weak, position-biased negative. A candidate never exposed is not a negative. Keep these categories separate in analysis.
6. Keep per-event exposure capped to recorded candidate ranks and existing candidate-count limits. Do not collect screenshots, editor text, or context as part of this change.

## Analysis use and limits

Use the first collection release to measure exposure coverage, rank and page effects, snapshot-to-selection binding, and mismatch rates. Re-run chronological baselines on a later time block. Report strong selection labels separately from weak exposure-derived evidence. Do not enable ranking changes or run randomized ordering from this dataset alone; exposure logging does not remove all position or attention bias.

Require at least 30 days of post-instrumentation data before assessing long-term personalization. Before treating the export as suitable for ranking experiments, verify that selected ranks resolve against the referenced snapshot, that no exposure references a different revision, that privacy-gated events have no exposure record, and that export remains free of editor context.

## APK decision

The corrected research results do not support shipping a candidate-ranking model. The prior-only ranker changed 1.55% of the forward-test cases and had net +13, while its paired 95% confidence interval for Top-1 change crossed zero. Logistic and MLP models abstained on every forward-test case. Stage 3.5 remains a promising offline candidate, but one short single-user archive is insufficient for runtime deployment.

An APK change for exposure capture could be considered as a separate data-instrumentation release after the privacy and schema design is reviewed against the existing recorder path. It must not change ranking behavior or silently broaden recording. This document alone does not call for compiling such a build.
