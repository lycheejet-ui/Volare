#!/usr/bin/env bash
set -euo pipefail

# Volare Phase 2E repeatable device / emulator validation entrypoint.
# Clearly separates ANDROID_16_PHYSICAL_ARM64 from ANDROID_17_EMULATOR_ARM64 and
# exits non-zero (code 2) with NOT_TESTED_NO_ANDROID16_PHYSICAL_DEVICE when
# --require-android16-physical is specified without an attached physical device.

SERIAL=""
OUT_DIR="docs/benchmarks"
SKIP_BUILD=0
REQUIRE_ANDROID16_PHYSICAL=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --serial)
      SERIAL="${2:-}"
      shift 2
      ;;
    --out-dir)
      OUT_DIR="${2:-docs/benchmarks}"
      shift 2
      ;;
    --skip-build)
      SKIP_BUILD=1
      shift
      ;;
    --require-android16-physical)
      REQUIRE_ANDROID16_PHYSICAL=1
      shift
      ;;
    *)
      echo "Unknown option: $1" >&2
      exit 1
      ;;
  esac
done

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/../.." && pwd)"
cd "$REPO_ROOT"

mkdir -p "$OUT_DIR"

if [[ -z "$SERIAL" ]]; then
  SERIAL="$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')"
fi

if [[ -z "$SERIAL" ]]; then
  if [[ "$REQUIRE_ANDROID16_PHYSICAL" -eq 1 ]]; then
    echo "STATUS=NOT_TESTED_NO_ANDROID16_PHYSICAL_DEVICE"
    exit 2
  fi
  echo "ERROR: No online adb device or emulator found." >&2
  exit 1
fi

SDK="$(adb -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')"
RELEASE="$(adb -s "$SERIAL" shell getprop ro.build.version.release | tr -d '\r')"
ABI="$(adb -s "$SERIAL" shell getprop ro.product.cpu.abi | tr -d '\r')"
MODEL="$(adb -s "$SERIAL" shell getprop ro.product.model | tr -d '\r')"
QEMU="$(adb -s "$SERIAL" shell getprop ro.kernel.qemu | tr -d '\r')"
HW="$(adb -s "$SERIAL" shell getprop ro.hardware | tr -d '\r')"

IS_EMU=0
if [[ "$SERIAL" == emulator-* || "$QEMU" == "1" || "$HW" == *"ranchu"* || "$HW" == *"goldfish"* ]]; then
  IS_EMU=1
fi

if [[ "$SDK" == "36" && "$ABI" == "arm64-v8a" && "$IS_EMU" -eq 0 ]]; then
  ENV_SLUG="android16_physical_arm64"
  ENV_LABEL="ANDROID_16_PHYSICAL_ARM64"
elif [[ "$SDK" -ge 37 && "$IS_EMU" -eq 1 ]]; then
  ENV_SLUG="android17_emulator"
  ENV_LABEL="ANDROID_17_EMULATOR_${ABI}"
else
  ENV_SLUG="api${SDK}_${ABI}_$( [[ "$IS_EMU" -eq 1 ]] && echo emulator || echo physical )"
  ENV_LABEL="${ENV_SLUG}"
fi

echo "TARGET_SERIAL=$SERIAL ENV_LABEL=$ENV_LABEL MODEL=$MODEL SDK=$SDK RELEASE=$RELEASE ABI=$ABI IS_EMU=$IS_EMU"

if [[ "$REQUIRE_ANDROID16_PHYSICAL" -eq 1 && "$ENV_LABEL" != "ANDROID_16_PHYSICAL_ARM64" ]]; then
  echo "STATUS=NOT_TESTED_NO_ANDROID16_PHYSICAL_DEVICE (attached=$ENV_LABEL)"
  exit 2
fi

if [[ "$SKIP_BUILD" -eq 0 ]]; then
  echo "[1/4] Building & installing Debug + AndroidTest APKs (-PcorrectionBenchOnly=true)..."
  ./gradlew -PcorrectionBenchOnly=true :app:installDebug :app:installDebugAndroidTest -x lint
fi

# Prevent background IME interference while instrumentation executes
adb -s "$SERIAL" shell ime set com.google.android.inputmethod.latin/com.google.android.inputmethod.latin.LatinIME >/dev/null 2>&1 || true

echo "[2/4] Running Phase2eAbstentionAndReadinessAndroidTest (stage=post_abstention)..."
adb -s "$SERIAL" shell am instrument -w \
  -e phase2e_stage post_abstention \
  -e class com.kingzcheung.xime.rime.Phase2eAbstentionAndReadinessAndroidTest \
  com.volare.ime.test/androidx.test.runner.AndroidJUnitRunner

echo "[3/4] Running Phase2eDeviceValidationAndroidTest (11 Section 7 scenarios)..."
adb -s "$SERIAL" shell am instrument -w \
  -e class com.kingzcheung.xime.rime.Phase2eDeviceValidationAndroidTest \
  com.volare.ime.test/androidx.test.runner.AndroidJUnitRunner

echo "[4/4] Pulling & verifying artifacts..."
adb -s "$SERIAL" exec-out run-as com.volare.ime cat files/phase2e_post_abstention_summary.json \
  > "$OUT_DIR/phase2e_post_abstention_summary_${ENV_SLUG}.json"
adb -s "$SERIAL" exec-out run-as com.volare.ime cat files/phase2e_post_abstention_per_sample.jsonl \
  > "$OUT_DIR/phase2e_post_abstention_per_sample_${ENV_SLUG}.jsonl"
adb -s "$SERIAL" exec-out run-as com.volare.ime cat files/phase2e_device_validation.json \
  > "$OUT_DIR/phase2e_device_validation_${ENV_SLUG}.json"

python3 - "$OUT_DIR/phase2e_device_validation_${ENV_SLUG}.json" "$ENV_LABEL" <<'PYEOF'
import json, sys
path, expected_env = sys.argv[1], sys.argv[2]
with open(path) as f:
    data = json.load(f)
assert data.get("all_11_scenarios_passed") is True, f"Not all 11 scenarios passed in {path}"
assert len(data.get("scenarios_11", {})) == 11, "Expected 11 scenarios"
print(f"VERIFIED {path}: env={data.get('environment_label')} all_11_scenarios_passed={data.get('all_11_scenarios_passed')}")
PYEOF

echo "DONE env=$ENV_LABEL out=$OUT_DIR/phase2e_device_validation_${ENV_SLUG}.json"
