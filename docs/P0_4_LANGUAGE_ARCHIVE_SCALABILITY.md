# Volare v2.2.1 — Personal Language Archive Scalability & Incremental Processing (P0-4)

## Overview

Version `2.2.1` (`versionCode = 10612`) completes **P0-4** alongside the previously landed **P0-1**, **P0-2**, and **P0-3** personal-intelligence milestones:

- **P0-1 (`90254083`)**: Non-destructive recovery and key-invalidation protection for Personal Input Learning (`events_v1.elog` / `profile_v1.enc`).
- **P0-2 (`fe77e565`)**: Incremental profile updates (`IncrementalPersonalProfileBuilder`), 16-op event-log batching, 64-op/30s profile checkpoints, bounded-queue overflow observability, and atomic `uiStateVersion` updates.
- **P0-3 (`6b0990e5`)**: Downstream `PersonalizationEvaluationConsumer` comparing Base U5, Personalized Shadow, and correlated weak implicit user selections in `PersonalInputLearningScreen` (strictly `SHADOW_ONLY`).
- **P0-4 (v2.2.1)**: Personal Language Archive streaming reads, encrypted startup checkpoints, incremental session assembly, bounded-memory export, and UI pagination without any automatic retention/deletion.

## P0-4 Key Changes

1. **Bounded-Memory Streaming Reads (`LanguageArchiveStore`)**
   - Added `readPage(context, cursor, limit)`, `iterateEvents(context, pageSize, startByteOffset, onPage)`, `readEventsAfter`, `readEventsInRange`, and `readEventsForSession`.
   - Added non-destructive `inspectKeyStatusForDecrypt()` so `KEY_INVALIDATED` / `KEY_UNAVAILABLE` preserves `archive_log_v1.enc` and `archive_checkpoint_v1.enc` untouched.

2. **Encrypted Archive Checkpoint (`archive_checkpoint_v1.enc`)**
   - `LanguageArchiveCheckpoint` persists `lastDurableSequence`, verified `logByteOffset`, `stats`, `availableDates`, `activeSessionRecords`, and lightweight `sessionIndex` metadata.
   - Cold startup validates `logByteOffset` via `isLogFrameBoundaryValid(...)` and replays only post-checkpoint tail records when needed.

3. **Incremental Session Assembly (`IncrementalLanguageSessionAssembler`)**
   - Processes persisted records sequentially in O(1) per commit without sorting the full historical archive.
   - Handles duplicate `eventId` / `sequence` idempotently and detects out-of-order sequences for coalesced streaming reindexing.

4. **Bounded-Memory Streaming Export (`LanguageArchiveExporter`)**
   - Added `exportStreamingFromStore` for `JSONL`, `MARKDOWN`, `ZIP_JSONL`, and `ZIP_MARKDOWN` using `iterateEvents` without calling `loadAll()`.
   - Added `previewExportFromIndex` for O(sessions) export estimation.

5. **UI Pagination & Status (`PersonalLanguageArchiveScreen`)**
   - Displays indexing/integrity status (`索引与存储状态`) and paginates session cards (`20` per page with `加载更多会话`).
