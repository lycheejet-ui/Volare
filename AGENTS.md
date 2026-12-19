# Volare — Agent Guide

- **Product**: `Volare` (`applicationId = com.volare.ime`, internal Kotlin package `com.kingzcheung.xime`), personal-use Android 9+ (`minSdk = 28`, ABI `arm64-v8a`) IME for Xiaohe Shuangpin, Full Pinyin, and English on QWERTY.
- **Current development target**: `3.9.6` (`versionCode = 10645`), based on the local 3.9.5 research build (3.9.0 / 3.9.1 / 3.9.5 APKs in `../apk-backups/v3.9.0/`, `../apk-backups/v3.9.1/`, `../apk-backups/v3.9.5/`) and stable baseline `v3.7.6` (`versionCode = 10637`), branch `feat/volare-2.0.0-personal-input-learning`. Local debug-signed validation APKs are archived under `../apk-backups/v3.8.0/` … `../apk-backups/v3.9.6/`; the research builds are not tagged stable releases.
- **Single handoff doc**: [AGENT_HANDOFF.md](AGENT_HANDOFF.md) — read its header + section 0 before changing code; update it after every substantive change.

## Repository Map
- IME service & key routing: `app/src/main/java/com/kingzcheung/xime/service/` (`XimeInputMethodService.kt`, `ImeKeyRouter.kt`, `ImeSessionController.kt`, `PredictionManager.kt`, `ContextualPunctuationPredictor.kt`, `CandidateCommitProtocol.kt`)
- Rime JNI bridge & U5 decoder: `app/src/main/java/com/kingzcheung/xime/rime/` (`rime/u5/`), native sources in `app/src/main/jni/`
- Keyboard & settings UI (Compose): `app/src/main/java/com/kingzcheung/xime/ui/` (`keyboard/`, `settings/`, `menubar/`, `theme/`)
- Personal Intelligence (local, AES-256-GCM, continuous local recording with user opt-out preserved):
  - `learning/` (Input Learning), `touch/` (Touch Model), `archive/` (Language Archive), `assets/` (Personal Language Assets), `feedback/` (Correction Case Library)
- Stats / clipboard / contacts / updates: `stats/`, `clipboard/`, `contacts/`, `update/`
- Research workspace (offline, not part of APK): `research/volare-intelligence/`
- Case-sensitive English lexicon asset: `app/data/case_sensitive_lexicon/` (master JSON + CSV/aliases/sources/report/integration plan; sync & validate with `python3 tools/lexicon/sync_case_sensitive_lexicon.py [--check]`); build input `app/data/volare_eng_brands.tsv` is generated from it.
- Architecture & privacy invariant guards: `app/src/test/java/com/kingzcheung/xime/VolareArchitectureInvariantsTest.kt`, `PlatformApiGuardTest.kt`

## Non-Enforceable Constraints (Critical)
1. **Protected submodules**: `app/src/main/assets/rime`, `app/src/main/jni/librime`, `librime-lua-deps`, `librime-octagram` show `m` from `:app:applyCyimeSourcePatches`. Never revert, modify, or stage them. (`librime-lua`, `librime-predict`, `snappy` are also submodules — never stage them either.)
2. **Git safety**: Never run `git add .`, `git reset --hard`, `git clean -fd`, or `git push` (origin push is DISABLED). Stage explicit paths only; never commit submodule pointers. Stable releases get an annotated `vX.Y.Z` tag after build + tests pass and the APK is archived to `../apk-backups/vX.Y.Z/`.
3. **Privacy & hot-path**: Never auto-enable AI/cloud features or send input data anywhere; password fields, `IME_FLAG_NO_PERSONALIZED_LEARNING`, clipboard search and manual pause/stop must block learning; never block the typing/touch hot path with disk I/O or network calls. Manual 「无痕模式」 toggle was removed in 3.7.6 — automatic privacy guards in `settings/IncognitoState.kt` (`active = sensitiveEditor || clipboardSearch`) must stay.
4. **Retired features (do not resurrect)**: AI/DeepSeek selection action (`ai/` removed), 空格上屏联想候选, 连续/单次联想 setting (behavior fixed to single association), 无痕模式 manual toggle, 逗号/句号 contextual punctuation prediction, 性能与省电 page, 词库 page, legacy glide/aux-code/extra schemas (see CHANGELOG 3.6.0–3.7.6).
5. **Hardware verification gap**: vivo Android 16 physical-device checks require a real device; never claim hardware verification from JVM/emulator runs.

## Build & Verification
- Targeted unit tests:
  `./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.service.ContextualPunctuationPredictorTest" --offline --console=plain`
- Full JVM suite (this machine needs the 3 GB test heap init script `/tmp/volare-test-heap.init.gradle`):
  `./gradlew :app:testDebugUnitTest --offline --console=plain -I /tmp/volare-test-heap.init.gradle`
- Reproducible wrapper for local/CI runs: set `VOLARE_OFFLINE=1` and optionally
  `VOLARE_TEST_INIT_SCRIPT=/tmp/volare-test-heap.init.gradle`, then run `./run_tests.sh unit`.
- Compile all Kotlin targets:
  `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin --offline --console=plain`
- Debug APK (`arm64-v8a`): `./gradlew :app:assembleDebug --offline --console=plain`
- Release APK (`arm64-v8a`, local debug signing allowed):
  `./gradlew :app:assembleRelease -PallowDebugSignedRelease=true --offline --console=plain`
  → `app/build/outputs/apk/release/Volare-3.9.6-arm64-v8a.apk`; verify with `apksigner verify --print-certs`, `aapt2 dump badging`, `shasum -a 256`, then copy to `../apk-backups/v3.9.6/` only after the 3.9.6 validation gates pass.
- APK notes: package `com.volare.ime`, ABI `arm64-v8a`; when `app/keystore.properties` is absent the release build is signed with the local Android Debug certificate (not a Play upload certificate). `BuildConfig.GIT_HASH` comes from `git rev-parse --short HEAD`.

## Agent & Handoff Docs
- [AGENT_HANDOFF.md](AGENT_HANDOFF.md): single source of truth for current state, release history, verification evidence, git state.
- [CHANGELOG.md](CHANGELOG.md): user-visible changes per version (Keep a Changelog).
- [VOLARE_3_7_6_RELEASE_REPORT.md](VOLARE_3_7_6_RELEASE_REPORT.md): current release report (version, APK hash, tests, git).
- [docs/DEVELOPMENT_GIT_WORKFLOW.md](docs/DEVELOPMENT_GIT_WORKFLOW.md): local branch/commit/tag/APK backup workflow.
- [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md): Personal Intelligence architecture & privacy boundaries.
- [VOLARE_USER_GUIDE.md](VOLARE_USER_GUIDE.md): user-facing feature guide.

## Definition of Done
- Relevant unit tests + `VolareArchitectureInvariantsTest` pass.
- `:app:assembleDebug` (or `assembleRelease` for releases) succeeds when code/resources change.
- CHANGELOG + AGENT_HANDOFF updated; changes staged explicitly with zero submodule or unrelated file pollution; release tagged `vX.Y.Z` only after build + tests + APK archive.

## Volare 3.0 Personalization State Policy (M3-A)
- Personal Input Learning and Personal Language Archive default to continuous local recording (`ACTIVE` / `RECORDING`), with no 7-day auto-expiry and no process-restart auto-pause.
- `PersonalizationController.initialize()` runs a one-time `KEY_PERSONALIZATION_V3_MIGRATION_VERSION = 1` migration: fresh installs and legacy `ACTIVE`/`EXPIRED`/process-restart-`PAUSED` states migrate to continuous `ACTIVE`/`RECORDING`, while explicit user `STOPPED` or manual `PAUSED` opt-outs are strictly preserved.
