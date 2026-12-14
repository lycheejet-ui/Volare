#!/usr/bin/env python3
"""Reproduce frozen synthetic Xiaohe host comparisons without Android or private data."""
import argparse
import concurrent.futures
import hashlib
import json
from pathlib import Path
import platform
import subprocess
import sys

REPO = Path(__file__).resolve().parents[2]
SOURCES = ["cyime_rime/xiaohe_word_source.cc", "cyime_rime/xiaohe_lattice_decoder.cc",
           "cyime_rime/xiaohe_lattice_v2_shadow.cc", "librime-t9/src/t9_ngram_model.cc",
           "cyime_rime/xiaohe_score_calibrator.cc"]

def build(root, test, binary, current=True, sanitize=False):
    jni = root / "app/src/main/jni"
    cmd = (["/usr/bin/arch", "-arm64"] if sys.platform == "darwin" else []) + ["clang++", "-std=c++17", "-O1" if sanitize else "-O2"]
    if current:
        cmd.append("-DVOLARE350_INCREMENTAL_HAVE_API")
    if sanitize:
        cmd += ["-g", "-fsanitize=address,undefined", "-fno-omit-frame-pointer"]
    cmd += ["-I", str(jni / "cyime_rime"), "-I", str(jni / "librime-t9/src")]
    cmd += [str(jni / item) for item in SOURCES]
    cmd += [str(REPO / "tools/benchmark" / test), "-o", str(binary)]
    subprocess.run(cmd, cwd=REPO, check=True)
    return cmd

def source_hashes(root):
    jni = root / "app/src/main/jni"
    paths = [jni / item for item in SOURCES]
    paths += sorted((jni / "cyime_rime").glob("xiaohe*.h"))
    paths += sorted((jni / "librime-t9/src").glob("t9_ngram*.h"))
    return {str(path.relative_to(root)): hashlib.sha256(path.read_bytes()).hexdigest()
            for path in paths}

def main():
    p = argparse.ArgumentParser()
    p.add_argument("--baseline-root", type=Path, required=True)
    p.add_argument("--output", type=Path, required=True)
    p.add_argument("--model", type=Path, default=REPO / "app/src/main/assets/language_models/volare-xiaohe-350-v1.lm")
    p.add_argument("--budget", type=int, default=12000,
                   help="decoder budget in microseconds; explicitly pass 0 for unbudgeted diagnostics")
    args = p.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    current = args.output / "host-current"
    baseline = args.output / "host-baseline"
    tests = ["test_lattice_v2_foundation.cc", "test_lattice_v2_edits.cc",
             "test_phase2d_ngram_preindex.cc", "test_volare350_incremental.cc",
             "test_xiaohe_release_model.cc"]
    tasks = [(REPO, "volare350_long_sentence.cc", current, True, False),
             (args.baseline_root, "volare350_long_sentence.cc", baseline, False, False)]
    tasks += [(REPO, test, args.output / test[:-3], True,
               test == "test_volare350_incremental.cc") for test in tests]
    with concurrent.futures.ThreadPoolExecutor(max_workers=3) as pool:
        commands = [future.result() for future in [pool.submit(build, *task) for task in tasks]]
    manifest = {"baseline_root": str(args.baseline_root.resolve()),
                "baseline_source_sha256": source_hashes(args.baseline_root),
                "current_source_sha256": source_hashes(REPO),
                "fixture_sha256": hashlib.sha256((REPO / "tools/benchmark/volare350_long_sentence.cc").read_bytes()).hexdigest(),
                "harness_sha256": hashlib.sha256(Path(__file__).read_bytes()).hexdigest(),
                "model_path": str(args.model.resolve()),
                "model_sha256": hashlib.sha256(args.model.read_bytes()).hexdigest(),
                "model_bytes": args.model.stat().st_size, "budget_micros": args.budget,
                "system": platform.platform(), "machine": platform.machine(),
                "compiler": subprocess.run((["/usr/bin/arch", "-arm64"] if sys.platform == "darwin" else []) + ["clang++", "--version"], text=True, capture_output=True, check=True).stdout,
                "build_commands": commands}
    snapshot = args.baseline_root.parent
    for name in ("head", "branch"):
        if (snapshot / name).is_file():
            manifest["baseline_snapshot_" + name] = (snapshot / name).read_text().strip()
    if (snapshot / "manifest.json").is_file():
        manifest["baseline_snapshot_manifest_sha256"] = hashlib.sha256((snapshot / "manifest.json").read_bytes()).hexdigest()
    (args.output / "run-manifest.json").write_text(json.dumps(manifest, ensure_ascii=False, indent=2))
    (REPO / "build_host").mkdir(exist_ok=True)
    checks = {}
    for test in tests:
        command = [str(args.output / test[:-3])]
        if test == "test_xiaohe_release_model.cc":
            command.append(str(args.model))
        result = subprocess.run(command, cwd=REPO,
                                text=True, capture_output=True)
        checks[test] = {"returncode": result.returncode, "stdout": result.stdout, "stderr": result.stderr}
    (args.output / "unit-results.json").write_text(json.dumps(checks, ensure_ascii=False, indent=2))
    if any(result["returncode"] != 0 for result in checks.values()):
        raise SystemExit("native test failed; see unit-results.json")
    # Sequential evaluations avoid contention contaminating the latency measurements.
    runs = [("baseline-off", baseline, "off", 3, 1.15, 3.8),
            ("after-off", current, "off", 3, 1.15, 3.8),
            ("after-mmap-default", current, "mmap", 3, 1.15, 3.8),
            ("after-uni", current, "uni", 3, 1.15, 3.8),
            ("after-bi", current, "bi", 3, 1.15, 3.8),
            ("after-tri", current, "tri", 3, 1.15, 3.8),
            ("after-topk8", current, "off", 8, 1.15, 3.8),
            ("after-exactbonus0", current, "off", 3, 0, 3.8),
            ("after-margin0", current, "off", 3, 1.15, 0)]
    for name, binary, mode, topk, bonus, margin in runs:
        print("running", name, flush=True)
        cmd = [str(binary), str(args.budget), mode, str(args.model), str(topk), str(bonus), str(margin),
               str(args.output / (name + ".tsv"))]
        result = subprocess.run(cmd, cwd=REPO, check=True, text=True, capture_output=True)
        report = json.loads(result.stdout)
        report["binary_sha256"] = hashlib.sha256(binary.read_bytes()).hexdigest()
        report["model_sha256"] = hashlib.sha256(args.model.read_bytes()).hexdigest() if mode != "off" else None
        (args.output / (name + ".json")).write_text(json.dumps(report, ensure_ascii=False, indent=2))
    if hashlib.sha256(args.model.read_bytes()).hexdigest() != manifest["model_sha256"]:
        raise SystemExit("model changed during evaluation; results are invalid")
    print("completed", str(args.output), flush=True)

if __name__ == "__main__":
    main()
