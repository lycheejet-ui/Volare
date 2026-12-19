<h1 align="center">Volare</h1>

<p align="center">
  <a href="README.md">简体中文</a> · <a href="README.zh-TW.md">繁體中文</a>
</p>

**Volare** is a personal Android input method built on the [Rime](https://rime.im/) (librime) engine. It is a fork of [CyIME](https://github.com/Cyletix/CyIME), which itself is based on [Xime](https://github.com/ximeiorg/Xime).

It narrows the scope to three everyday input modes — **Xiaohe Shuangpin, Full Pinyin and English** — all sharing one standard QWERTY 26-key layout. Around them it focuses on **on-device personal learning**: input learning, touch adaptation, language assets and personal error memory all stay on the phone, with no network access and no uploads.

> Current source version: `3.9.6` (versionCode `10645`) · App ID: `com.volare.ime` · ABI: `arm64-v8a` · Minimum: Android 9.0 (API 28)

## Highlights

- **Xiaohe Shuangpin first**: standard Xiaohe mapping with a full correction and ranking pipeline — physical neighbor keys, missing keys (including bare-initial omissions), extra keys and transposed keys — combined with a touch probability model and left-context bigram scoring. Correction candidates never replace Rime's first choice and are never auto-committed.
- **Full Pinyin and English are first-class too**: Full Pinyin uses the rime-ice dictionary with sentence-level decoding; English offers word completion, automatic capitalization at sentence start, auto spacing, email suffixes and mixed Chinese/English typing, plus a case-sensitive lexicon (`workbuddy` → `WorkBuddy`, `nodejs` → `Node.js`, `wifi` → `Wi-Fi`).
- **On-device personal learning**: personal input learning, touch model (invisible hit areas), personal language archive, personal language assets (vocabulary / phrase prefixes), correction case library and Personal Error Memory (PEM) all run locally and are stored with AES-256-GCM encryption.
- **Privacy first**: no accounts, no cloud; typed content never leaves the device. Learning pauses automatically in password fields, with `IME_FLAG_NO_PERSONALIZED_LEARNING`, and during clipboard search. Learning data can be paused, exported or cleared at any time.
- **Restrained look and feel**: eight themes (Quiet Snow, Gray Yolk, Coral Deepsea, Wafu Teal, Pine Paper, Mono, Ice Bean, Rouge Violet), glass effects, key sounds and haptic feedback.

## Screenshots

<table align="center">
  <tr>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-hhkb-snow.png" width="220"><br>Quiet Snow (default)</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-coral-deepsea-dark.png" width="220"><br>Coral Deepsea (dark)</td>
    <td align="center"><img src="docs/theme-screenshots/3.0.9/keyboard-pine-paper.png" width="220"><br>Pine Paper</td>
  </tr>
</table>

## Features

**Input modes and languages**

- **Xiaohe Shuangpin**: standard Xiaohe scheme on a 26-key QWERTY layout, with Shuangpin correction (neighbor, missing, extra and transposed keys) and word-by-word selection in long sentences.
- **Full Pinyin**: rime-ice dictionary and sentence decoding, candidate expansion, Pinyin correction and fuzzy Pinyin.
- **English**: word completion, automatic sentence-start capitalization, auto spacing, email suffixes; a case-sensitive lexicon covers common brands, technical terms and standards (`GitHub`, `macOS`, `eSIM`, `RISC-V`, `LaTeX`, …).
- **Mixed Chinese/English input** without switching languages back and forth.
- Only Xiaohe Shuangpin, Full Pinyin and English are built in; external Rime scheme packages can still be imported.

**Smart features and local learning**

- **Smart association**: single-shot next-word association and smart punctuation (suggests `?` or `!` from sentence-final particles and context).
- **Personal input learning**: records continuously on-device by default (can be paused or stopped), with learning switches, capture controls and record management.
- **Personal language archive**: tallies and archives personal vocabulary and habits from local input history.
- **Personal language assets**: personal vocabulary, phrase prefixes, language-habit suggestions, plus local asset import/export.
- **Correction case library**: records and reviews delete-then-retype correction sequences.
- **Personal Error Memory (PEM)**: remembers repeated personal typing errors, evaluates in shadow mode first, then surfaces them as a lightweight "personal correction" candidate — never replacing Rime's first choice and never auto-committed.
- **Touch model**: adapts invisible hit areas from real touch points, with a touch-distribution visualization and one-tap reset to defaults.
- **VIR research capture**: local capture of candidate exposures and personal input learning events (on by default, capped at 5,000 events), with one-tap ZIP export to local storage that does not delete local records.
- **Typing statistics**: typing trends, personal learning statistics and language archive statistics.

**Keyboard and interaction**

- Standard QWERTY 26-key layout shared by all three input modes.
- Double-tap Space for `。` (Chinese) / `. ` (English); swipe left/right on Space to move the cursor; swipe left on Backspace to delete by character / word / sentence; long-press Backspace to delete continuously; pull up to expand candidates across pages.
- Adjustable keyboard height, size and position, bottom padding calibration, number pad, symbol pages, preedit display, candidate styles and candidate bar buttons, key hints and popups, keyboard top/bottom styles.
- On first launch, if Volare is not the system default IME, a guide walks through "Enable keyboard → Choose keyboard".

**Appearance and feedback**

- Eight themes: Quiet Snow (default), Gray Yolk, Coral Deepsea, Wafu Teal, Pine Paper, Mono, Ice Bean, Rouge Violet; light/dark can follow the system, stay light or stay dark.
- Glass effects, visual styles, key font size and legend hints, key sounds and haptic feedback.

**Clipboard and data management**

- Clipboard panel: history, pinning, search, groups, and automatic SMS verification-code extraction in the candidate bar; nothing is recorded in password fields or during clipboard search.
- Local backup and restore, Google Pinyin dictionary import, data version and migration status.
- Other settings: performance and power saving, input efficiency guide, UI language.

## Download and install

This repository does **not** publish prebuilt APKs; build from source (see "Build" below). Outputs:

```
app/build/outputs/apk/debug/Volare-<version>-debug-arm64-v8a.apk
app/build/outputs/apk/release/Volare-<version>-arm64-v8a.apk
```

After installing:

1. Enable **Volare** in system settings (`Settings › Languages & input › Manage keyboards`).
2. Open any text field and switch to Volare; if it is not the default IME yet, the in-app guide will appear.
3. Later versions can be installed over the existing one; learning data stays on-device.

> Upgrades require a matching signature. By default, Release builds without `app/keystore.properties` are signed with the local Android Debug certificate; configure your own signing for distribution.

## Build

Requires JDK 17, the Android SDK and NDK `29.0.14206865`.

```bash
# Clone with submodules
git clone --recursive https://github.com/lycheejet-ui/Volare.git
cd Volare

# Or initialise submodules in an existing clone
git submodule update --init --recursive

# Debug / Release (arm64-v8a only)
./gradlew :app:assembleDebug
./gradlew :app:assembleRelease -PallowDebugSignedRelease=true
```

Tests:

```bash
# Targeted unit tests
./gradlew :app:testDebugUnitTest --tests "com.kingzcheung.xime.*" --offline --console=plain

# Full JVM regression (needs a 3 GB test heap on this machine)
./gradlew :app:testDebugUnitTest --offline -I /tmp/volare-test-heap.init.gradle
```

You can also use `run_tests.sh` at the repository root (`VOLARE_OFFLINE=1 ./run_tests.sh unit`).

Tech stack: Kotlin · Jetpack Compose · Material 3 · librime (JNI / C++) · OpenCC · Room · kotlinx.serialization

> The source namespace and internal package remain `com.kingzcheung.xime` for historical reasons; the public identity is `com.volare.ime` / Volare.

## Privacy

- Volare has no cloud account or network sync; typed content, learning records and language archives stay on-device.
- Learning and recording stop automatically in password fields, with `IME_FLAG_NO_PERSONALIZED_LEARNING`, and during clipboard search.
- Learning data is stored with AES-256-GCM encryption and can be paused, exported, cleared or reset in "Personal Data Intelligence".

## More

- [CHANGELOG.md](CHANGELOG.md): user-visible changes and verification notes per version.
- [AGENT_HANDOFF.md](AGENT_HANDOFF.md): engineering state, verification evidence and handoff notes (for developers).
- [VOLARE_PERSONAL_INTELLIGENCE_SPEC.md](VOLARE_PERSONAL_INTELLIGENCE_SPEC.md): personal intelligence architecture and privacy boundaries.
- [CONTRIBUTING.md](CONTRIBUTING.md): how to contribute.
- [SECURITY.md](SECURITY.md): how to report security issues.

## Credits

Volare builds on the work of others:

| Project | Author | Role | License |
| --- | --- | --- | --- |
| [Xime](https://github.com/ximeiorg/Xime) | Kingz Cheung | Base IME project | GPL-3.0 |
| [CyIME](https://github.com/Cyletix/CyIME) | Cyletix | Direct upstream of Volare | GPL-3.0 |
| [librime](https://github.com/rime/librime) | 佛振 (lotem) and the Rime community | Rime input engine | BSD-3-Clause |
| [rime-ice](https://github.com/iDvel/rime-ice) | iDvel (Dvel) | Full Pinyin / Xiaohe Shuangpin dictionaries and schemes | GPL-3.0 |
| [OpenCC](https://github.com/BYVoid/OpenCC) | BYVoid (Carbo Kuo) | Simplified/Traditional conversion | Apache-2.0 |
| [ChaiPUA font](https://github.com/tansongchen/input) | 谭淞宸 (tansongchen) | Extended CJK glyph display | Unspecified |

The complete list of third-party components, dictionaries and data sources is in [`app/src/main/assets/NOTICE.txt`](app/src/main/assets/NOTICE.txt) and [`THIRD_PARTY_LICENSES_FINAL.md`](THIRD_PARTY_LICENSES_FINAL.md), and in-app under "Settings › About › Credits" and "Open-source licenses".

## License

[GPLv3](LICENSE). Volare is developed from [CyIME](https://github.com/Cyletix/CyIME) and [Xime](https://github.com/ximeiorg/Xime) (GPL-3.0); original copyright notices in source files are retained. Third-party components, dictionaries and data are distributed under their respective licenses — see Credits above and `app/src/main/assets/NOTICE.txt`.
