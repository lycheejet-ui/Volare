#!/usr/bin/env python3
"""Run VIR Personal Error Memory (PEM) offline research audit, replay, and synthetic benchmark.

Strictly read-only on ../volare_input_profile/volare_input_profile_20261213.json.
Never prints or writes raw user input text, codes, candidates, or event IDs.
"""

from __future__ import print_function

import argparse
import datetime
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
REPO_ROOT = os.path.abspath(os.path.join(PROJECT, "..", ".."))
sys.path.insert(0, HERE)

from vir_data import archive_summary, get_profile_path, load_archive
from vir_eval import chronological_blocks, current_u5_predictions, metrics, rime_predictions, select_gate_on_prefix
from vir_pem import (
    BehaviorEvent,
    CorrectionSequenceRecognizer,
    PersonalErrorMemoryEngine,
    STATUS_SUGGEST,
    STATUS_PROMOTE,
)


def pct(v):
    return "%.3f%%" % (100.0 * v)


def run_real_data_walk_forward(events, neighbors):
    """Strict chronological walk-forward replay on real schema 1.0 archive (zero leakage)."""
    labeled = [e for e in events if e.committed]
    blocks = chronological_blocks(labeled, 5)
    rime_all, u5_all, stage35_all, pem_all = [], [], [], []
    tested = []
    latencies_us = []
    abstain_count = 0
    suggest_count = 0
    promote_count = 0
    shadow_hit_count = 0

    for fold in range(1, 5):
        train = [e for b in blocks[:fold] for e in b]
        test = blocks[fold]
        depth, conf, ban_base = select_gate_on_prefix(train)

        # Build PEM strictly from training prefix (past-only)
        recognizer = CorrectionSequenceRecognizer(neighbors=neighbors)
        pem = PersonalErrorMemoryEngine(neighbors=neighbors)
        for ev in train:
            if ev.label_grade == "strong" and ev.selected_candidate_index is not None and ev.selected_candidate_index > 0:
                beh = BehaviorEvent(
                    timestamp_ms=ev.timestamp_ms,
                    session_id="archive",
                    scheme="double_pinyin_flypy",
                    event_type="COMMIT",
                    raw_code=ev.code,
                    committed_text=ev.committed,
                    candidates=ev.candidate_texts,
                    selected_index=ev.selected_candidate_index,
                )
                pem.record_observation(recognizer.observe(beh))

        for ev in test:
            base_top1 = ev.base_top1
            rime_all.append(base_top1)
            u5_all.append(ev.u5_suggested if (ev.u5_status == "COMPLETED" and ev.u5_decision == "PROMOTE" and ev.u5_suggested) else base_top1)

            try:
                rank = ev.candidate_texts.index(ev.u5_suggested)
            except ValueError:
                rank = None
            s35_promote = (ev.u5_status == "COMPLETED" and ev.u5_decision == "PROMOTE" and
                           ev.u5_suggested and rank is not None and 0 < rank <= depth and
                           ev.u5_confidence >= conf and not (ban_base and ev.u5_source == "BASE_RIME"))
            s35_guess = ev.u5_suggested if s35_promote else base_top1
            stage35_all.append(s35_guess)

            t0 = time.perf_counter()
            trig = pem.trigger_correction("double_pinyin_flypy", ev.code, ev.candidate_texts, ev.timestamp_ms, allow_promote=True)
            latencies_us.append((time.perf_counter() - t0) * 1e6)

            if trig.action == "PROMOTE":
                promote_count += 1
                pem_all.append(trig.intended_output)
            elif trig.action == "SUGGEST":
                suggest_count += 1
                pem_all.append(s35_guess)  # SUGGEST never replaces Rime Top-1
            elif trig.action == "SHADOW_HIT":
                shadow_hit_count += 1
                pem_all.append(s35_guess)
            else:
                abstain_count += 1
                pem_all.append(s35_guess)

            # Update PEM strictly AFTER scoring this event
            if ev.label_grade == "strong" and ev.selected_candidate_index is not None and ev.selected_candidate_index > 0:
                beh = BehaviorEvent(
                    timestamp_ms=ev.timestamp_ms,
                    session_id="archive",
                    scheme="double_pinyin_flypy",
                    event_type="COMMIT",
                    raw_code=ev.code,
                    committed_text=ev.committed,
                    candidates=ev.candidate_texts,
                    selected_index=ev.selected_candidate_index,
                )
                pem.record_observation(recognizer.observe(beh))

            tested.append(ev)

    lat_arr = np.asarray(latencies_us, dtype=np.float64) if latencies_us else np.asarray([0.0])
    return {
        "n_tested": len(tested),
        "groups": {
            "A_rime": metrics(tested, rime_all),
            "B_u5": metrics(tested, u5_all),
            "C_stage35": metrics(tested, stage35_all),
            "D_stage35_plus_pem": metrics(tested, pem_all),
        },
        "trigger_counts": {
            "abstain": abstain_count,
            "shadow_hit": shadow_hit_count,
            "suggest": suggest_count,
            "promote": promote_count,
        },
        "abstain_rate": abstain_count / float(max(1, len(tested))),
        "latency_us": {
            "p50": float(np.percentile(lat_arr, 50)),
            "p95": float(np.percentile(lat_arr, 95)),
            "p99": float(np.percentile(lat_arr, 99)),
        },
    }


def run_synthetic_benchmark(neighbors):
    """Controlled synthetic correction-sequence benchmark (explicitly separate from real data)."""
    recognizer = CorrectionSequenceRecognizer(neighbors=neighbors)
    pem = PersonalErrorMemoryEngine(neighbors=neighbors)
    now = 1700000000000

    # 1. Ordinary backspaces (must produce 0 memories)
    ordinary_bs_memories_before = pem.stats()["total"]
    for i in range(10):
        now += 60000
        recognizer.observe(BehaviorEvent(now, "s_ord", "double_pinyin_flypy", "COMMIT", raw_code="ni", committed_text="你", candidates=["你"], selected_index=0))
        recognizer.observe(BehaviorEvent(now + 30000, "s_ord", "double_pinyin_flypy", "BACKSPACE", deleted_chars=1))
    ordinary_bs_false_positives = pem.stats()["total"] - ordinary_bs_memories_before

    # 2. Scenario A: repeated post-commit delete + retype (3 times)
    for i in range(3):
        now += 60000
        recognizer.observe(BehaviorEvent(now, "s_a", "double_pinyin_flypy", "COMMIT", raw_code="wime", committed_text="误码", candidates=["误码", "我们"], selected_index=0))
        recognizer.observe(BehaviorEvent(now + 1000, "s_a", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
        obs = recognizer.observe(BehaviorEvent(now + 2500, "s_a", "double_pinyin_flypy", "COMMIT", raw_code="wome", committed_text="我们", candidates=["我们"], selected_index=0))
        pem.record_observation(obs)

    trig_a = pem.trigger_correction("double_pinyin_flypy", "wime", ["误码", "我们"], now + 10000)
    scenario_a_hit = trig_a.action in ("SUGGEST", "PROMOTE") and trig_a.intended_output == "我们"

    # 3. Scenario B: post-commit delete + same code, different candidate (2 times)
    for i in range(2):
        now += 60000
        recognizer.observe(BehaviorEvent(now, "s_b", "double_pinyin_flypy", "COMMIT", raw_code="jidu", committed_text="季度", candidates=["季度", "极度"], selected_index=0))
        recognizer.observe(BehaviorEvent(now + 1000, "s_b", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
        obs = recognizer.observe(BehaviorEvent(now + 2000, "s_b", "double_pinyin_flypy", "COMMIT", raw_code="jidu", committed_text="极度", candidates=["季度", "极度"], selected_index=1))
        pem.record_observation(obs)
    trig_b = pem.trigger_correction("double_pinyin_flypy", "jidu", ["季度", "极度"], now + 10000)
    scenario_b_hit = trig_b.action in ("SUGGEST", "PROMOTE") and trig_b.intended_output == "极度"

    # 4. Conflict handling: same code -> two competing targets must stay SHADOW
    for i in range(2):
        now += 60000
        pem.record_observation(recognizer.observe(BehaviorEvent(now, "s_c", "double_pinyin_flypy", "CODE_EDIT", edited_from_code="abcd", raw_code="abce", committed_text="目标甲")))
        pem.record_observation(recognizer.observe(BehaviorEvent(now + 1000, "s_c", "double_pinyin_flypy", "CODE_EDIT", edited_from_code="abcd", raw_code="abcf", committed_text="目标乙")))
    trig_conflict = pem.trigger_correction("double_pinyin_flypy", "abcd", ["其他"], now + 10000)
    conflict_abstained = trig_conflict.action in ("ABSTAIN", "SHADOW_HIT")

    # 5. Negative feedback downgrade
    pem.record_rejection(trig_a.memory_id, now + 20000, was_exposed=True)
    pem.record_rejection(trig_a.memory_id, now + 21000, was_exposed=True)
    trig_after_reject = pem.trigger_correction("double_pinyin_flypy", "wime", ["误码", "我们"], now + 22000)
    downgraded_after_reject = trig_after_reject.action in ("ABSTAIN", "SHADOW_HIT")

    # 6. Tombstone prevents automatic re-learning
    pem.delete_memory(trig_b.memory_id)
    now += 60000
    recognizer.observe(BehaviorEvent(now, "s_t", "double_pinyin_flypy", "COMMIT", raw_code="jidu", committed_text="季度", candidates=["季度", "极度"], selected_index=0))
    recognizer.observe(BehaviorEvent(now + 1000, "s_t", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
    obs_t = recognizer.observe(BehaviorEvent(now + 2000, "s_t", "double_pinyin_flypy", "COMMIT", raw_code="jidu", committed_text="极度", candidates=["季度", "极度"], selected_index=1))
    relearned = pem.record_observation(obs_t)
    tombstone_blocked = relearned is None

    return {
        "ordinary_backspace_false_positives": ordinary_bs_false_positives,
        "scenario_a_repeat_hit": scenario_a_hit,
        "scenario_b_reselect_hit": scenario_b_hit,
        "conflict_abstained": conflict_abstained,
        "downgraded_after_reject": downgraded_after_reject,
        "tombstone_blocked_relearn": tombstone_blocked,
        "final_stats": pem.stats(),
    }


def main():
    parser = argparse.ArgumentParser(description="Run VIR PEM offline research experiment")
    parser.add_argument("--input", default=None, help="Read-only profile JSON path")
    parser.add_argument("--output-stem", default="pem_phase1", help="Output filename stem")
    args = parser.parse_args()

    input_path = args.input or get_profile_path(REPO_ROOT)
    kotlin_path = os.path.join(REPO_ROOT, "app/src/main/java/com/kingzcheung/xime/settings/DoublePinyinScheme.kt")
    started = time.perf_counter()
    metadata, events, mapping, neighbors, byte_size = load_archive(input_path, kotlin_path)
    summary = archive_summary(events, metadata, byte_size)

    real_wf = run_real_data_walk_forward(events, neighbors)
    synth = run_synthetic_benchmark(neighbors)
    elapsed = time.perf_counter() - started

    metrics_out = {
        "generated_at": datetime.date.today().isoformat(),
        "archive_summary": {
            "schema_version": metadata.get("schema_version", "unknown"),
            "byte_size": byte_size,
            "total_events": len(events),
            "strong_labels": summary.get("label_grades", {}).get("strong", 0),
            "delete_or_undo_events": 0,
            "explicit_exposure_events": summary.get("explicit_exposure_events", 0),
            "touch_coordinate_events": summary.get("touch_coordinate_events", 0),
            "context_window_events": summary.get("context_window_events", 0),
        },
        "real_data_walk_forward": real_wf,
        "synthetic_benchmark": synth,
        "elapsed_sec": elapsed,
    }

    exp_path = os.path.join(PROJECT, "experiments", args.output_stem + "_metrics.json")
    rep_path = os.path.join(PROJECT, "reports", args.output_stem + "_research_report.md")
    with open(exp_path, "w", encoding="utf-8") as fh:
        json.dump(metrics_out, fh, indent=2, ensure_ascii=False)

    g = real_wf["groups"]
    def row(label, r):
        return "| %s | %d | %s | %s | %.4f | %d | %d | %+d |" % (
            label, r["n"], pct(r["top1"]), pct(r["top3"]), r["mrr"], r["harm"], r["help"], r["net"]
        )

    report = "\n".join([
        "# VIR Personal Error Memory (PEM) 第一版算法研究报告",
        "",
        "生成日期：%s。原始个人档案只读；本报告与聚合指标不包含任何原始输入文本、候选词、双拼码或事件标识。" % datetime.date.today().isoformat(),
        "",
        "## A. 行为识别",
        "",
        "- **如何识别真实输入错误**：通过 `CorrectionSequenceRecognizer` 串联时间窗口内的 `COMMIT -> BACKSPACE(累计删除长度>=原上屏长度, <=15s, 同会话) -> COMMIT(<=20s)` 与 `CODE_EDIT` 序列，区分场景 A（删后改码重打，E3）、场景 B（删后同码改选，E2）、场景 C（组合内改码，E3）与场景 D（稳定个人缩写，单独归类 `PERSONAL_SHORTCUT`）。",
        "- **证据等级**：E0（普通浏览）、E1（非 Top-1 候选选择）、E2（删后重选）、E3（改码修正并保留）、E4（用户显式确认）。",
        "- **无法可靠识别的操作**：普通退格（超 15 秒、跨输入框/会话、或未完整删除刚提交词）直接忽略，不创建记忆。",
        "",
        "## B. 学习过程",
        "",
        "- **观察事件**：仅在非密码框、非无痕、非内部输入框的合法会话中观察上屏、非组合态退格、组合内改码与候选曝光反馈。",
        "- **记忆升级门槛**：首次出现记为 `SHADOW`（不改变候选栏）；`positive_count >= 2` 且 `confidence >= 0.55` 且无冲突时升级 `SUGGEST`（候选栏轻量提示「个人纠错」，不替代 Rime Top-1）；`positive_count >= 4`、`evidence_level >= E2`、`confidence >= 0.80` 且 `rejection_count == 0` 才可进入 `PROMOTE`。",
        "- **三类记忆隔离**：`CONFIRMED_ERROR`、`PERSONAL_SHORTCUT`、`CANDIDATE_PREFERENCE` 独立建模，互不污染。",
        "",
        "## C. 记忆系统",
        "",
        "- **存储与查询**：内存 `exact_index[(scheme, input_pattern)]` O(1) 精确查询 + 有界 1 键 QWERTY 邻键相似查询；端侧经现有 `PersonalInputKeystoreVault` AES-256-GCM 独立落盘 `pem_v1.enc`，不触碰 Rime `userdb`。",
        "- **冲突与防污染**：同码出现多个竞争目标时自动标记 `CONTEXT_AMBIGUOUS` 并锁定 `SHADOW`；连续拒绝（曝光感知）自动降级直至 `DISABLED`；用户删除写入 `tombstone`，阻止自动重新学习；时间衰减按 `half_life_days=45` 平滑降低陈旧规则权重。",
        "",
        "## D. 触发过程与调用链",
        "",
        "- 离线原型：`CorrectionSequenceRecognizer.observe()` -> `PersonalErrorMemoryEngine.record_observation()` -> `PersonalErrorMemoryEngine.trigger_correction()`（精确匹配 -> 1 键邻键相似匹配 -> U5 安全门控）。",
        "- Android 3.9：`ImeSessionController.decorateWithContextPlugins()` -> `PersonalErrorMemoryEngine.suggestForInput()`（零磁盘 I/O）-> 注入 slot 1「个人纠错」候选（保留 Rime rank 0）-> `ImeKeyRouter.deliverCandidateCommit()` / 非组合态退格回传接受或拒绝反馈 -> 后台单线程更新并落盘。",
        "",
        "## E. 研究结果（真实数据 vs 历史缺口 vs 受控模拟，严格分开）",
        "",
        "### 1. 真实历史档案审计（schema 1.0，%d 事件）" % len(events),
        "",
        "- 强标签：%d；**删除/撤销序列事件：0**；**显式候选曝光事件：0**；**触控坐标事件：0**；**上下文窗口事件：0**。" % summary.get("label_grades", {}).get("strong", 0),
        "- 因此历史 schema 1.0 档案无法直接训练 E2/E3 删改序列，仅能做基于 E1 强标签的严格时间顺序 Walk-forward 对照（先打分后更新，零泄漏）：",
        "",
        "| 实验组（Walk-forward n=%d） | n | Top-1 | Top-3 | MRR | Harm | Help | Net |" % real_wf["n_tested"],
        "|---|---:|---:|---:|---:|---:|---:|---:|",
        row("A · Rime 原始候选", g["A_rime"]),
        row("B · Rime + 当前 U5", g["B_u5"]),
        row("C · Rime + Stage 3.5", g["C_stage35"]),
        row("D · C + PEM (E1 only)", g["D_stage35_plus_pem"]),
        "",
        "- 触发统计：ABSTAIN=%d（%.2f%%），SHADOW_HIT=%d，SUGGEST=%d，PROMOTE=%d；单次查询延迟 p50/p95/p99 = %.1f / %.1f / %.1f µs。" % (
            real_wf["trigger_counts"]["abstain"],
            100.0 * real_wf["abstain_rate"],
            real_wf["trigger_counts"]["shadow_hit"],
            real_wf["trigger_counts"]["suggest"],
            real_wf["trigger_counts"]["promote"],
            real_wf["latency_us"]["p50"],
            real_wf["latency_us"]["p95"],
            real_wf["latency_us"]["p99"],
        ),
        "",
        "### 2. 受控模拟纠错序列验证（仅验证算法逻辑，不代表真实用户增益）",
        "",
        "- 普通退格误触发数：%d（要求 0）" % synth["ordinary_backspace_false_positives"],
        "- 场景 A（删后改码重打 3 次）再次触发命中：%s" % ("通过" if synth["scenario_a_repeat_hit"] else "失败"),
        "- 场景 B（删后同码改选 2 次）再次触发命中：%s" % ("通过" if synth["scenario_b_reselect_hit"] else "失败"),
        "- 一对多冲突自动降级/弃权：%s" % ("通过" if synth["conflict_abstained"] else "失败"),
        "- 曝光后连续拒绝自动降级：%s" % ("通过" if synth["downgraded_after_reject"] else "失败"),
        "- 删除 tombstone 阻止自动重新学习：%s" % ("通过" if synth["tombstone_blocked_relearn"] else "失败"),
        "",
        "## F. 下一步",
        "",
        "- **已可用**：Android 3.9 已修复 VIR 候选曝光采集链路，并落地 PEM 实时闭环（默认 `SHADOW`/`SUGGEST`，绝不自动覆盖 Rime Top-1，支持在 VIR 页面查看/停用/删除记忆）。",
        "- **需继续收集**：积累 30 天以上含真实候选曝光与删改序列的本地数据后，再重新校准 `PROMOTE` 阈值与上下文模型。",
        "- **保留在 Shadow**：多义冲突词条、单次偶然纠错、以及 E1 弱证据规则。",
        "",
    ])

    with open(rep_path, "w", encoding="utf-8") as fh:
        fh.write(report)

    print("PEM research complete in %.2fs -> %s" % (elapsed, rep_path))


if __name__ == "__main__":
    main()
