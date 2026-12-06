# Volare — Agent Guide

- **Product**: `Volare` (`applicationId = com.volare.ime`, internal Kotlin package `com.kingzcheung.xime`), personal-use Android 9+ (`minSdk = 28`, Debug ABI `arm64-v8a`) IME for Xiaohe Shuangpin, Full Pinyin, and English on QWERTY.

## Repository Map
- IME service & key routing: `app/src/main/java/com/kingzcheung/xime/service/` (`XimeInputMethodService.kt`, `ImeKeyRouter.kt`, `ImeSessionController.kt`)
- Rime JNI bridge & U5 decoder: `app/src/main/java/com/kingzcheung/xime/rime/`
- Keyboard & settings UI (Compose): `app/src/main/java/com/kingzcheung/xime/ui/`
- Personal Intelligence (decoupled, AES-256-GCM, default OFF):
  - `learning/` (Input Learning), `touch/` (Touch Model), `archive/` (Language Archive)
- Contextual AI Selection Action: `app/src/main/java/com/kingzcheung/xime/ai/` (cloud autocorrection is retired)
- Architecture & privacy invariant guards: `app/src/test/java/com/kingzcheung/xime/VolareArchitectureInvariantsTest.kt`, `PlatformApiGuardTest.kt`

## Non-Enforceable Constraints (Critical)
1. **Protected submodules**: `app/src/main/assets/rime`, `app/src/main/jni/librime`, `librime-lua-deps`, and `librime-octagram` show `m` from `:app:applyCyimeSourcePatches`. Never revert, modify, or stage them.
2. **Git safety**: Never run `git add .`, `git reset --hard`, `git clean -fd`, or `git push`. Stage explicit paths only.
3. **Privacy & hot-path**: Never auto-enable Personal Intelligence or AI features, never read host editor text outside user-triggered `AiSelectionManager.captureSelection` (`getSelectedText(0)`), and never block the typing/touch hot path with disk I/O or network calls.
4. **Hardware verification gap**: vivo Android 16 physical-device checks (`P-01` purity mode, `P-02` background keep-alive, `P-03` haptics) require a real device; never claim hardware verification from JVM/emulator runs.

## Build & Verification
- Unit tests (all or targeted):
  `./gradlew :app:testDebugUnitTest`
  `./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.VolareArchitectureInvariantsTest" --tests "com.kingzcheung.xime.ai.*"`
- Debug APK (`arm64-v8a`):
  `./gradlew :app:assembleDebug --console=plain`

## On-Demand Docs (Load Only When Relevant)
- Local Git workflow & APK backups: [docs/DEVELOPMENT_GIT_WORKFLOW.md](docs/DEVELOPMENT_GIT_WORKFLOW.md)
- Personal Intelligence architecture: [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md)
- Language Archive scalability: [docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md](docs/P0_4_LANGUAGE_ARCHIVE_SCALABILITY.md)
- Contextual AI Selection Action: [docs/AI_1_SELECTION_ACTION.md](docs/AI_1_SELECTION_ACTION.md)

## Definition of Done
- Relevant unit tests + `VolareArchitectureInvariantsTest` pass.
- `:app:assembleDebug` succeeds when code/resources change.
- Changes are staged explicitly with zero submodule or unrelated file pollution.

## Volare 3.0 Personalization State Policy (M3-A)
- Personal Input Learning and Personal Language Archive default to continuous local recording (`ACTIVE` / `RECORDING`), with no 7-day auto-expiry and no process-restart auto-pause.
- `PersonalizationController.initialize()` runs a one-time `KEY_PERSONALIZATION_V3_MIGRATION_VERSION = 1` migration: fresh installs and legacy `ACTIVE`/`EXPIRED`/process-restart-`PAUSED` states migrate to continuous `ACTIVE`/`RECORDING`, while explicit user `STOPPED` or manual `PAUSED` opt-outs are strictly preserved.
