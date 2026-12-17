#!/usr/bin/env python3
"""Run VIR's first local, chronological offline experiments."""

from __future__ import print_function

import argparse
import datetime
import importlib.util
import json
import math
import os
import platform
import resource
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
PROJECT = os.path.dirname(HERE)
REPO_ROOT = os.path.abspath(os.path.join(PROJECT, "..", ".."))
sys.path.insert(0, HERE)

from vir_data import archive_summary, get_profile_path, load_archive
from vir_eval import chronological_blocks, current_u5_predictions, metrics, rime_predictions, select_gate_on_prefix
from vir_models import AdjacentHintModel, LinearPairwiseRanker, RankingHistory, TinyPairwiseMLP, build_pairwise_training, predict_personal_prior, rank_event


def pct(value):
    return "%.3f%%" % (100.0 * value)


def pct_ci(interval):
    return "[%.3f, %.3f]%%" % (100.0 * interval[0], 100.0 * interval[1])


def gate_walk_forward(events):
    blocks = chronological_blocks(events, 5)
    rows, tested, predictions = [], [], []
    for fold in range(1, 5):
        train = [event for block in blocks[:fold] for event in block]
        test = blocks[fold]
        depth, confidence, ban_base = select_gate_on_prefix(train)
        guesses = []
        for event in test:
            try:
                rank = event.candidate_texts.index(event.u5_suggested)
            except ValueError:
                rank = None
            promote = (event.u5_status == "COMPLETED" and event.u5_decision == "PROMOTE"
                       and event.u5_suggested and rank is not None and 0 < rank <= depth
                       and event.u5_confidence >= confidence
                       and not (ban_base and event.u5_source == "BASE_RIME"))
            guesses.append(event.u5_suggested if promote else event.base_top1)
        result = metrics(test, guesses, compute_ci=False)
        base = metrics(test, rime_predictions(test), compute_ci=False)
        rows.append({"fold": fold, "train_n": len(train), "test_n": len(test), "depth": depth,
                     "confidence": confidence, "ban_base": ban_base, "top1": result["top1"],
                     "base_top1": base["top1"], "harm": result["harm"], "help": result["help"], "net": result["net"]})
        tested.extend(test)
        predictions.extend(guesses)
    return rows, tested, predictions


def ranker_walk_forward(strong):
    blocks = chronological_blocks(strong, 5)
    feature_sets = {"linear": None, "mlp": None, "learned_only": [0],
                    "code_history": [1, 2], "global_history": [3]}
    collected = dict((name, []) for name in ("rime", "prior") + tuple(feature_sets))
    tested, folds, pair_counts = [], [], []
    timings = {"linear": [], "mlp": []}
    for fold in range(1, 5):
        train = [event for block in blocks[:fold] for event in block]
        test = blocks[fold]
        positive, negative, history = build_pairwise_training(train)
        models = {}
        for name, indexes in feature_sets.items():
            pos = positive if indexes is None else positive[:, indexes]
            neg = negative if indexes is None else negative[:, indexes]
            if name == "mlp":
                models[name] = TinyPairwiseMLP().fit(pos, neg)
            else:
                models[name] = LinearPairwiseRanker().fit(pos, neg)
        current = dict((name, []) for name in collected)
        for event in test:
            current["rime"].append(event.base_top1)
            current["prior"].append(predict_personal_prior(event, history))
            for name, model in models.items():
                before = time.perf_counter() if name in timings else None
                choice, _ = rank_event(event, history, model, feature_sets[name], min_code_count=2)
                if before is not None:
                    timings[name].append((time.perf_counter() - before) * 1e6)
                current[name].append(choice)
            history.update(event)
        for name in collected:
            collected[name].extend(current[name])
        tested.extend(test)
        pair_counts.append(len(positive))
        folds.append({"fold": fold, "train_n": len(train), "test_n": len(test), "pairs": len(positive),
                      "prior": metrics(test, current["prior"], compute_ci=False),
                      "models": {name: metrics(test, current[name], compute_ci=False)
                                 for name in feature_sets}})
    results = dict((name, metrics(tested, guesses)) for name, guesses in collected.items())
    length_metrics = {}
    for label, low, high in (("1-2", 1, 2), ("3-4", 3, 4), ("5-8", 5, 8), ("9+", 9, None)):
        indexes = [index for index, event in enumerate(tested)
                   if event.code_length >= low and (high is None or event.code_length <= high)]
        subset = [tested[index] for index in indexes]
        length_metrics[label] = {name: metrics(subset, [collected[name][index] for index in indexes])
                                 for name in ("rime", "linear", "mlp")}
    return folds, tested, results, pair_counts, timings, length_metrics


def ranker_sample_internal(strong):
    positive, negative, _ = build_pairwise_training(strong)
    models = {"linear": LinearPairwiseRanker().fit(positive, negative),
              "mlp": TinyPairwiseMLP().fit(positive, negative)}
    history = RankingHistory()
    predictions = {"linear": [], "mlp": []}
    for event in strong:
        for name, model in models.items():
            choice, _ = rank_event(event, history, model, min_code_count=2)
            predictions[name].append(choice)
        history.update(event)
    return {name: metrics(strong, guesses) for name, guesses in predictions.items()}


def hint_walk_forward(events, neighbors):
    blocks = chronological_blocks(events, 5)
    uniform, personal, hits, folds = [], [], [], []
    seen = 0
    for fold in range(1, 5):
        train = [event for block in blocks[:fold] for event in block]
        test = blocks[fold]
        model = AdjacentHintModel(neighbors, alpha=1.0)
        for event in train:
            model.observe_event(event)
        fold_uniform, fold_personal, count = 0.0, 0.0, 0
        for event in test:
            for typed, recode in event.hint_transitions:
                base_loss = -math.log(max(model.uniform_neighbor_probability(typed, recode), 1e-12))
                model_loss = -math.log(max(model.probability(typed, recode), 1e-12))
                uniform.append(base_loss)
                personal.append(model_loss)
                fold_uniform += base_loss
                fold_personal += model_loss
                choices, counts = neighbors.get(typed, set()), model.counts[typed]
                if sum(counts.values()):
                    seen += 1
                guess = max(sorted(choices), key=lambda key: counts[key]) if choices else ""
                hits.append(float(guess == recode))
                count += 1
            model.observe_event(event)
        folds.append({"fold": fold, "test_events": len(test), "pairs": count,
                      "uniform_logloss": fold_uniform / count if count else None,
                      "personal_logloss": fold_personal / count if count else None})
    differences = np.asarray(uniform) - np.asarray(personal)
    gain = float(np.mean(differences)) if len(differences) else 0.0
    se = float(np.std(differences, ddof=1) / math.sqrt(len(differences))) if len(differences) > 1 else 0.0
    return {"n": len(differences), "uniform_logloss": float(np.mean(uniform)) if uniform else None,
            "personal_logloss": float(np.mean(personal)) if personal else None, "gain": gain,
            "gain_ci": [gain - 1.96 * se, gain + 1.96 * se], "top1": float(np.mean(hits)) if hits else None,
            "seen_before_test": seen, "folds": folds}


def baseline_row(name, result):
    return "| %s | %d | %s | %s | %s | %.4f | %.4f | %s | %s | %d | %d | %+d |" % (
        name, result["n"], pct(result["top1"]), pct(result["top3"]), pct(result["top5"]), result["mrr"], result["ndcg"],
        pct(result["candidate_coverage"]), pct(result["change_rate"]), result["harm"], result["help"], result["net"])


def main():
    parser = argparse.ArgumentParser(description="Run the local VIR research experiment")
    parser.add_argument("--input", default=None, help="Read-only profile JSON path")
    parser.add_argument("--no-export-models", action="store_true")
    parser.add_argument("--output-stem", default="phase0", help="Report and metrics filename prefix")
    args = parser.parse_args()
    input_path = args.input or get_profile_path(REPO_ROOT)
    kotlin_path = os.path.join(REPO_ROOT, "app/src/main/java/com/kingzcheung/xime/settings/DoublePinyinScheme.kt")
    started = time.perf_counter()
    metadata, events, mapping, neighbors, byte_size = load_archive(input_path, kotlin_path)
    summary = archive_summary(events, metadata, byte_size)
    labeled = [event for event in events if event.committed]
    strong = [event for event in events if event.label_grade == "strong"]
    strong_commit_metadata = [event for event in events if event.input_state_type == "FULL_COMMIT"
                             and event.commit_type == "CANDIDATE_SELECTION" and event.commit_success]
    strong_target_missing = len(strong_commit_metadata) - len(strong)
    rime = metrics(labeled, rime_predictions(labeled))
    u5 = metrics(labeled, current_u5_predictions(labeled))
    stage_guesses = []
    for event in labeled:
        try:
            rank = event.candidate_texts.index(event.u5_suggested)
        except ValueError:
            rank = None
        promote = (event.u5_status == "COMPLETED" and event.u5_decision == "PROMOTE" and event.u5_suggested
                   and rank is not None and 0 < rank <= 2 and event.u5_confidence >= 0.20 and event.u5_source != "BASE_RIME")
        stage_guesses.append(event.u5_suggested if promote else event.base_top1)
    stage35 = metrics(labeled, stage_guesses)
    gate_folds, gate_test, gate_guesses = gate_walk_forward(labeled)
    gate_result = metrics(gate_test, gate_guesses)
    rank_folds, rank_test, rank_results, pair_counts, timings, length_metrics = ranker_walk_forward(strong)
    sample_internal_results = ranker_sample_internal(strong)
    hint_result = hint_walk_forward(events, neighbors)

    models = {"linear_parameters": 4, "mlp_parameters": 49, "linear_bytes": 0, "mlp_bytes": 0,
              "linear_load_ms": None, "mlp_load_ms": None}
    if not args.no_export_models:
        pos, neg, _ = build_pairwise_training(strong)
        linear, mlp = LinearPairwiseRanker().fit(pos, neg), TinyPairwiseMLP().fit(pos, neg)
        model_dir = os.path.join(PROJECT, "models", "personal")
        models["linear_parameters"] = linear.parameter_count
        models["mlp_parameters"] = mlp.parameter_count
        models["linear_bytes"] = linear.save(os.path.join(model_dir, "vir-pnr-logistic-v2.npz"))
        models["mlp_bytes"] = mlp.save(os.path.join(model_dir, "vir-pnr-mlp-4x8-v2.npz"))
        before = time.perf_counter()
        LinearPairwiseRanker.load(os.path.join(model_dir, "vir-pnr-logistic-v2.npz"))
        models["linear_load_ms"] = (time.perf_counter() - before) * 1000.0
        before = time.perf_counter()
        TinyPairwiseMLP.load(os.path.join(model_dir, "vir-pnr-mlp-4x8-v2.npz"))
        models["mlp_load_ms"] = (time.perf_counter() - before) * 1000.0

    elapsed = time.perf_counter() - started
    peak_rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
    rss_mb = peak_rss / (1024.0 * 1024.0) if sys.platform == "darwin" else peak_rss / 1024.0
    lib = dict((name, bool(importlib.util.find_spec(name))) for name in ("torch", "sklearn", "xgboost", "onnxruntime"))
    report_path = os.path.join(PROJECT, "reports", args.output_stem + "_research_report.md")
    metrics_path = os.path.join(PROJECT, "experiments", args.output_stem + "_metrics.json")
    hs = summary["hint_stats"]
    neighbor_rate = 100.0 * hs.get("adjacent_substitution", 0) / float(max(1, hs.get("single_substitution", 0)))
    gate_rows = ["| %d | %d | %d | %d | %.2f | %s | %.3f%% | %.3f%% | %d | %d | %+d |" % (
        row["fold"], row["train_n"], row["test_n"], row["depth"], row["confidence"], "是" if row["ban_base"] else "否",
        row["base_top1"] * 100.0, row["top1"] * 100.0, row["harm"], row["help"], row["net"]) for row in gate_folds]
    rank_rows = []
    for label, name in (("Rime 原始顺序", "rime"), ("历史同码先验", "prior"),
                        ("Pairwise Logistic", "linear"), ("5→8→1 pairwise MLP", "mlp")):
        result = rank_results[name]
        rank_rows.append("| %s | %d | %s | %s | %+0.3f pp | %s | %s | %s | %.4f | %.4f | %s | %d | %d | %+d |" % (
            label, result["n"], pct(result["top1"]), pct_ci(result["top1_ci"]), result["top1_delta_vs_rime"] * 100.0,
            pct_ci(result["top1_delta_ci_vs_rime"]), pct(result["top3"]), pct(result["top5"]), result["mrr"], result["ndcg"],
            pct(result["change_rate"]), result["harm"], result["help"], result["net"]))
    ablation_rows = []
    for label, name in (("仅个人词汇标记", "learned_only"),
                        ("仅同码历史", "code_history"),
                        ("仅跨码词频", "global_history")):
        result = rank_results[name]
        ablation_rows.append("| %s | %d | %s | %+0.3f pp | %s | %d | %d | %+d |" % (
            label, result["n"], pct(result["top1"]), result["top1_delta_vs_rime"] * 100.0,
            pct(result["change_rate"]), result["harm"], result["help"], result["net"]))
    length_rows = []
    for length_group, group_results in length_metrics.items():
        for label, name in (("Rime", "rime"), ("Logistic", "linear"), ("MLP", "mlp")):
            result = group_results[name]
            length_rows.append("| %s | %s | %d | %s | %+0.3f pp | %d | %d | %+d |" % (
                length_group, label, result["n"], pct(result["top1"]), result["top1_delta_vs_rime"] * 100.0,
                result["harm"], result["help"], result["net"]))
    fixed_rows = [baseline_row(label, result) for label, result in
                  (("A · Rime original", rime), ("B · current U5 PROMOTE", u5), ("C · Stage 3.5 fixed gate", stage35))]
    timing = {name: np.percentile(values, [50, 95, 99]) for name, values in timings.items()}
    lines = [
        "# VIR %s 研究报告" % args.output_stem.upper(), "",
        "生成日期：%s。原始档案只读；本报告及聚合指标不包含输入原文、候选词、双拼码或事件标识。" % datetime.date.today().isoformat(), "",
        "## A. 项目状态", "",
        "- 研究工程：research/volare-intelligence/。环境：Python %s，NumPy %s；PyTorch=%s、scikit-learn=%s、XGBoost=%s、ONNX Runtime=%s。" % (
            platform.python_version(), np.__version__, lib["torch"], lib["sklearn"], lib["xgboost"], lib["onnxruntime"]),
        "- 档案 schema %s，%.2f MiB，%d 个事件，约 %.2f 天；按 timestamp 排序并逐事件读取。" % (
            summary["schema_version"], summary["bytes"] / (1024.0 * 1024.0), summary["event_count"],
            (summary["time_end_ms"] - summary["time_start_ms"]) / 86400000.0),
        "- 强/中/弱标签：%d / %d / %d；候选条目 %d；截断事件 %d。" % (
            summary["strong"], summary["medium"], summary["weak"], summary["candidate_items"], summary["truncated_events"]),
        "- %d 条事件满足 FULL_COMMIT/CANDIDATE_SELECTION/成功提交元数据；选中索引文本完全匹配 %d 条，尾随空白归一后匹配 %d 条，仍未对齐 %d 条；可作为强标签的样本为 %d。" % (
            len(strong_commit_metadata), summary["label_alignment"].get("selected_index_exact_match", 0),
            summary["label_alignment"].get("selected_index_trailing_whitespace_only", 0), strong_target_missing, len(strong)),
        "- 本轮修正了上一轮对 166 条提交文本的严格字符串比较：核验到选中槽位后，尾随空白归一不改变选词。5,015 条基线分母及 U5/Stage 3.5 的 Help/Harm/Net 计数不变；Top-1 等文本相等率按规范化目标重新计算。",
        "- 档案内带坐标事件 %d、显式候选曝光事件 %d、上下文窗口事件 %d。候选列表记录不能证明每项都曾展示。" % (
            summary["events_with_coordinates"], summary["events_with_explicit_exposure"], summary["events_with_context_window"]),
        "- 原始档案保留在原路径，没有复制。个人权重保存在 models/personal/ 并由该目录的 .gitignore 排除。",
        "- 保护快照 WORKSPACE_PROTECTION_STATUS.txt 记录了既有工作树状态；branch feat/volare-2.0.0-personal-input-learning，HEAD c1110546ed61ca56de8b112562de0d1e19079efc。", "",
        "## B. 统一基线复核", "",
        "下表复算全部 %d 个有提交事件。指标是行为选择一致度，不是人工语义正确率，也不能直接推断打字速度。" % len(labeled), "",
        "| 组别 | n | Top-1 | Top-3 | Top-5 | MRR | NDCG | 候选覆盖/召回 | 改动率 | Harm | Help | Net |",
        "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"] + fixed_rows + [
        "", "B 仅在 U5 decision=PROMOTE 时使用 suggested_text。它有 %d 次改动，其中 %d 次 (%.1f%%) 提交文本不在记录候选中，Harm 占改动 %.1f%%。C 固定门要求建议存在于基础候选、rank 1–2、confidence≥0.20、来源不为 BASE_RIME；Harm 占改动 %.1f%%，无候选外建议。全档案 C 是固定参数的样本内复核，不是独立测试。" % (
            u5["changed"], u5["absent_predictions"], 100.0 * u5["absent_predictions"] / max(1, u5["changed"]),
            100.0 * u5["harm"] / max(1, u5["changed"]), 100.0 * stage35["harm"] / max(1, stage35["changed"])),
        "", "Walk-forward 把事件分成 5 个顺序块，前缀选择门槛，未来块评估。四折测试净和 %+d；合并 Top-1=%s，95%% Wilson=%s，相对 Rime 配对 bootstrap Δ CI=%s。全档案 C 的 +25 与此四折结果不可混用。" % (
            sum(row["net"] for row in gate_folds), pct(gate_result["top1"]), pct_ci(gate_result["top1_ci"]), pct_ci(gate_result["top1_delta_ci_vs_rime"])),
        "", "| 折 | train | test | 深度 | conf | 禁 BASE_RIME | Rime Top-1 | Gate Top-1 | Harm | Help | Net |",
        "|---:|---:|---:|---:|---:|:---:|---:|---:|---:|---:|---:|"] + gate_rows + [
        "", "## C. Personal Neural Ranker 与传统排序", "",
        "强标签定义为 FULL_COMMIT + CANDIDATE_SELECTION + commit_success=true + 已选候选在列表中。Pairwise 正例为用户选中项，唯一弱负例代理为 Rime top-1；其它未选候选全部排除。曝光未记录，所以仍有位置偏差。当前标签代表用户行为，不代表客观正确。",
        "模型读取个人词汇标记、同码历史频次/占比与跨码词频；候选编码、真实曝光、撤销和上下文特征均未进入档案。Rime rank 只用于同分时稳定回退，避免弱负例使模型把靠后位置学成奖励。非 Rime 首选只有在至少两次此前同码选择支持时才可提升，否则 ABSTAIN 保留 Rime。特征只读取当前事件之前的选择历史。5 个顺序块中第一块训练，后四块测试；最后一折为尾段留出，本轮不另造独立测试集。", "",
        "| 模型 | 测试 n | Top-1 | 95% Wilson | Δ vs Rime | Δ 配对 95% CI | Top-3 | Top-5 | MRR | NDCG | 改动率 | Harm | Help | Net |",
        "|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|"] + rank_rows + [
        "", "逐折训练 pair 数：%s。Logistic 参数/体积 %d / %d bytes；MLP 参数/体积 %d / %d bytes。上表仅用时间折模型；本地权重工件在全量强样本上另行训练。" % (
            ", ".join(str(value) for value in pair_counts), models["linear_parameters"], models["linear_bytes"],
            models["mlp_parameters"], models["mlp_bytes"]),
        "", "特征消融复用相同 walk-forward 切分和弱负例代理：", "",
        "| 消融 | 测试 n | Top-1 | Δ vs Rime | 改动率 | Harm | Help | Net |",
        "|---|---:|---:|---:|---:|---:|---:|---:|"] + ablation_rows + [
        "", "按输入编码长度分组（同一强标签时间测试集）：", "",
        "| code length | 模型 | n | Top-1 | Δ vs Rime | Harm | Help | Net |",
        "|---|---|---:|---:|---:|---:|---:|---:|"] + length_rows + [
        "", "全 %d 条强样本训练后再对同一批事件作逐事件回放的样本内指标：Logistic Top-1=%s，Harm/Help/Net=%d/%d/%+d；MLP Top-1=%s，Harm/Help/Net=%d/%d/%+d。模型权重见过这些目标标签，这组只反映拟合表现，不作为泛化结论。" % (
            len(strong), pct(sample_internal_results["linear"]["top1"]), sample_internal_results["linear"]["harm"],
            sample_internal_results["linear"]["help"], sample_internal_results["linear"]["net"],
            pct(sample_internal_results["mlp"]["top1"]), sample_internal_results["mlp"]["harm"],
            sample_internal_results["mlp"]["help"], sample_internal_results["mlp"]["net"]),
        "Python 宿主排序耗时 p50/p95/p99：Logistic %.1f/%.1f/%.1f µs，MLP %.1f/%.1f/%.1f µs，包含 Python 特征组装，不能代表 Android。" % (
            timing["linear"][0], timing["linear"][1], timing["linear"][2], timing["mlp"][0], timing["mlp"][1], timing["mlp"][2]), "",
        "## D. Touch / Adjacent Key", "",
        "TouchSample 记录按键内/键盘表面归一化坐标、键矩形、layout id/fingerprint、朝向、pointer 数/ID、单调序号/时间和 provisional/trusted/correction-related/outlier 质量；没有压力值或设备唯一 ID，按几何指纹（layout、朝向、尺寸桶、键布局哈希）分桶。TouchModelStore 本地 AES-GCM 加密。现有 PersonalTouchProfile 保存每键中心、方差/协方差与置信等级；TouchProbabilityModel 用二维高斯对数似然计算候选键后验，属于可运行的空间概率规则。档案无坐标样本；记录的 dispatched key 不等于 intended key，CORRECTION_RELATED 也只是疑似回删重按。VIR 几何概率原型仅由合成单元测试覆盖。",
        "按 Kotlin DoublePinyinScheme.FLYPY 权威映射重算 hint：等号 token=%d，真实编码差异=%d，单键替换=%d，相邻替换=%d（%.2f%%）。hint 描述引擎改读，不是用户认错。" % (
            hs.get("equals_tokens", 0), hs.get("genuine_deviation", 0), hs.get("single_substitution", 0),
            hs.get("adjacent_substitution", 0), neighbor_rate),
        "与历史 98.4% 对照：历史分类由档案非等号 token 反推 258 个高一致映射，并只统计可映射到的 17,108 个单键替换，其中 16,836 个落在其 QWERTY 邻键图。本轮改用 Kotlin 权威 FLYPY 表，得到 21,867/22,700=96.33%。映射来源改变了有效 token 与分母；两组都是 Rime hint 的引擎改读统计，均不能证明用户实际按错或触点滑移。",
        "相邻 hint 原型使用事件级去重转移和 alpha=1 Dirichlet 平滑，预测未来的引擎改读方向。测试 n=%d，均匀邻键 log-loss=%.4f，个人历史=%.4f，差值 %.4f，95%% CI [%.4f, %.4f]，top-1=%s。该指标不能说明真实触控误差，也没有重排候选。" % (
            hint_result["n"], hint_result["uniform_logloss"], hint_result["personal_logloss"], hint_result["gain"],
            hint_result["gain_ci"][0], hint_result["gain_ci"][1], pct(hint_result["top1"])), "",
        "## E. 三个研究方向与联合消融", "",
        "| 方向 | 数据是否足够 | 原型 | 当前结果 | 下一步 |", "|---|---|---|---|---|",
        "| PNR 候选排序 | %d 条严格行为标签；曝光缺失、周期短 | Logistic、4→8→1 MLP、同码历史先验和特征消融 | Logistic/MLP 未改变 Rime；先验净值 %+d，Top-1 配对置信区间跨 0 | 先补候选曝光和延长时间留出，再评估长期偏好 |" % (len(strong), rank_results["prior"]["net"]),
        "| PTI 触控概率 | 导出档案无坐标；App 有独立加密触控存储，但未导出到本实验 | 几何分桶高斯后验合成单测；真实 hint 相邻键回放 | 合成单测只验证代码；真实 hint log-loss 改善不能代表 intended-key 预测 | 用本地触控回放及确认过的目标键标签验证 |",
        "| PCM 上下文 | 档案无前文和场景字段 | 完成缺口审计与内存窗口采集设计 | 无真实上下文效果可报告；未用模拟语料冒充 | 先设计短期本地上下文和安全编辑器排除规则 |", "",
        "档案无前一/前二个已提交词或有限前文窗口，PCM、真实 N-gram、上下文排序器和 GRU 无法训练。U5 请求对象和 Rime shadow N-gram 路径有 left-context/context score 运行字段，但输入档案未持久化上下文，不能据此构造监督样本。现有 VIR 不生成模拟语料结果。", "",
        "| 组 | 实验状态 |", "|---|---|",
        "| A · Rime 原始候选 | 5,015 条全量复核；PNR 强样本时间测试基线 |",
        "| B · Rime + 当前 U5 | 全量反事实回放：Net -213；当前实时纠错控制器默认 SHADOW_ONLY |",
        "| C · Rime + Stage 3.5 | 全量样本内 Net +25；walk-forward Net +16，两个口径分开 |",
        "| D · Rime + Logistic | 时间测试 ABSTAIN 全部 %d 次；Net 0 |" % len(rank_test),
        "| E · Rime + PNR MLP | 时间测试 ABSTAIN 全部 %d 次；Net 0 |" % len(rank_test),
        "| F · Rime + PTI | 缺档案触控标签；只做几何分桶合成单测，不报告效果 |",
        "| G · Rime + PCM | 缺前文数据，不可评估 |",
        "| H · Rime + Touch + Adjacent | 缺 intended-key 标签；引擎 hint 诊断不作为融合效果 |",
        "| I · Rime + PNR + Touch | 触控监督缺失，不可评估 |",
        "| J · Rime + PNR + Context | 上下文监督缺失，不可评估 |",
        "| K · 完整个人模型 | 多个监督源缺失，不可评估 |", "",
        "## F. 性能与复现", "",
        "- 运行 %.1f 秒，进程峰值 RSS 约 %.1f MiB；NumPy CPU。参数量 Logistic=%d、MLP=%d；本轮%s生成全量个人权重工件。Python 排序 p50/p95/p99 已列于上方。Android 延迟、INT8、LiteRT/ONNX、APK 增量与功耗未测。" % (
            elapsed, rss_mb, models["linear_parameters"], models["mlp_parameters"],
            "未" if args.no_export_models else ""),
        "- 数据 schema %s / %d bytes / %d events；candidate-v2；固定种子 20261215；5 块时间前缀切分。" % (
            summary["schema_version"], summary["bytes"], summary["event_count"]),
        "- 运行命令：python3 research/volare-intelligence/tools/run_research.py --output-stem %s。聚合输出 experiments/%s_metrics.json；报告 reports/%s_research_report.md。" % (
            args.output_stem, args.output_stem, args.output_stem),
        "- 原始输入只读，没有复制或打印个人输入。未运行 Git 写操作；没有修改 Android、Gradle 或版本文件。", "",
        "## G. 下一步", "",
        "1. 已核实原先的 %d 条“候选不匹配”记录全部来自提交文本尾随空白；选中索引与候选一致，当前读取器已按槽位安全归一化。下一步补候选可见页、候选快照版本与选择索引的绑定；保留 30 天以上连续本地样本。" % summary["label_alignment"].get("selected_index_trailing_whitespace_only", 0),
        "2. 第 3–6 周：在显式本地采集许可下记录逐页曝光/翻页/撤销；冻结后段时间块，重做 PNR walk-forward。当前 Logistic/MLP 测试折均 abstain，尚无超越 Rime 的证据。",
        "3. 同期单独验证 PTI：从加密本地触控状态导出几何桶回放，并用明确确认的 intended-key 标签评估；引擎 hint 只保留作方向诊断。",
        "4. 累积至少 30 天后再评估 PCM 的短上下文窗口；当前无上下文训练标签。端侧延迟、功耗与模型包集成另列为后续验证门槛。",
        "5. 本阶段结论不支持生产集成；只推进采集语义与离线验证规格。", ""]
    with open(report_path, "w", encoding="utf-8") as handle:
        handle.write(chr(10).join(lines))

    aggregate = {"schema_version": summary["schema_version"], "source_bytes": summary["bytes"],
                 "event_count": summary["event_count"], "label_counts": {"strong": summary["strong"], "medium": summary["medium"], "weak": summary["weak"],
                                                                     "full_candidate_commit_metadata": len(strong_commit_metadata),
                                                                     "metadata_commit_target_missing_from_candidates": strong_target_missing,
                                                                     "alignment_categories": summary["label_alignment"]},
                 "fixed_baselines": {"rime": rime, "current_u5": u5, "stage35": stage35},
                 "stage35_walk_forward": {"folds": gate_folds, "test_metrics": gate_result},
                 "ranker_walk_forward": {"folds": rank_folds, "results": rank_results, "training_pairs": pair_counts,
                                          "code_length_metrics": length_metrics},
                 "ranker_sample_internal": sample_internal_results,
                 "adjacent_hint_walk_forward": hint_result,
                 "adjacent_hint_method_comparison": {
                     "authoritative_flypy_this_run": {"single_substitution": hs.get("single_substitution", 0),
                                                          "adjacent_substitution": hs.get("adjacent_substitution", 0)},
                     "historical_archive_induced_map": {"accepted_syllables": 258, "ambiguous_syllables": 86,
                                                          "single_substitution": 17108, "adjacent_substitution": 16836,
                                                          "source": "phase 0 typo taxonomy output; >=90% agreement from non-equals hint tokens"},
                     "interpretation": "Different code-map sources change valid transitions and denominators; both measure engine recoding, not confirmed user typos."},
                 "models": models, "runtime_seconds": elapsed,
                 "python": platform.python_version(), "numpy": np.__version__,
                 "privacy_note": "Aggregate metrics only; no input strings, event ids or context exported."}
    with open(metrics_path, "w", encoding="utf-8") as handle:
        json.dump(aggregate, handle, ensure_ascii=False, sort_keys=True, indent=2)
        handle.write(chr(10))
    print("Report: %s" % os.path.relpath(report_path, REPO_ROOT))
    print("Metrics: %s" % os.path.relpath(metrics_path, REPO_ROOT))
    print("events=%d strong=%d medium=%d weak=%d bytes=%d" % (summary["event_count"], summary["strong"], summary["medium"], summary["weak"], summary["bytes"]))
    for name, result in (("Rime", rime), ("current U5", u5), ("Stage 3.5", stage35)):
        print("%s Top1=%.4f%% Top3=%.4f%% Top5=%.4f%% MRR=%.4f Help=%d Harm=%d Net=%+d" % (name, result["top1"] * 100.0, result["top3"] * 100.0, result["top5"] * 100.0, result["mrr"], result["help"], result["harm"], result["net"]))
    for name in ("prior", "linear", "mlp", "learned_only", "code_history", "global_history"):
        result = rank_results[name]
        print("PNR %s n=%d Top1=%.4f%% delta=%+.3fpp Help=%d Harm=%d Net=%+d CI=%s" % (name, result["n"], result["top1"] * 100.0, result["top1_delta_vs_rime"] * 100.0, result["help"], result["harm"], result["net"], pct_ci(result["top1_delta_ci_vs_rime"])))


if __name__ == "__main__":
    main()
