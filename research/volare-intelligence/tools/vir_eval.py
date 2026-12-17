"""Shared metrics, chronological splits and baseline policies."""

from __future__ import print_function

import math

import numpy as np


def wilson_interval(successes, count, z=1.959963984540054):
    if not count:
        return (0.0, 0.0)
    proportion = float(successes) / count
    denominator = 1.0 + z * z / count
    center = (proportion + z * z / (2.0 * count)) / denominator
    radius = z * math.sqrt((proportion * (1.0 - proportion) + z * z / (4.0 * count)) / count) / denominator
    return (max(0.0, center - radius), min(1.0, center + radius))


def paired_bootstrap_interval(differences, seed=20261215, replicates=10000):
    """Paired event bootstrap for a mean difference, using a compact multinomial."""
    values = np.asarray(differences, dtype=np.int8)
    if len(values) == 0:
        return (0.0, 0.0)
    categories = np.asarray([np.sum(values == -1), np.sum(values == 0), np.sum(values == 1)], dtype=np.float64)
    probabilities = categories / float(len(values))
    rng = np.random.RandomState(seed)
    draws = rng.multinomial(len(values), probabilities, size=replicates)
    deltas = (draws[:, 2] - draws[:, 0]) / float(len(values))
    low, high = np.percentile(deltas, [2.5, 97.5])
    return float(low), float(high)


def metrics(events, predictions, compute_ci=True):
    if len(events) != len(predictions):
        raise ValueError("One prediction is required for every event")
    n = len(events)
    top = [0, 0, 0]
    reciprocal = 0.0
    ndcg = 0.0
    covered = 0
    changed = help_count = harm = absent_predictions = no_change = 0
    base_right = 0
    differences = []
    for event, prediction in zip(events, predictions):
        target = event.committed
        base = event.base_top1
        base_ok = bool(target) and base == target
        predicted_ok = bool(target) and prediction == target
        if target:
            base_right += 1 if base_ok else 0
            differences.append((1 if predicted_ok else 0) - (1 if base_ok else 0))
            if predicted_ok:
                top[0] += 1
            texts = event.candidate_texts
            if target in texts:
                covered += 1
            ordered = list(texts)
            if prediction:
                if prediction in ordered:
                    ordered.remove(prediction)
                ordered.insert(0, prediction)
            try:
                target_rank = ordered.index(target)
            except ValueError:
                target_rank = None
            if target_rank is not None:
                if target_rank < 3:
                    top[1] += 1
                if target_rank < 5:
                    top[2] += 1
                reciprocal += 1.0 / (target_rank + 1)
                ndcg += 1.0 / math.log(target_rank + 2, 2)
        if prediction == base:
            no_change += 1
        else:
            changed += 1
            if base_ok:
                harm += 1
            elif target and predicted_ok:
                help_count += 1
        if prediction and prediction not in event.candidate_texts:
            absent_predictions += 1
    top1 = float(top[0]) / n if n else 0.0
    delta_ci = paired_bootstrap_interval(differences) if compute_ci else (0.0, 0.0)
    return {
        "n": n, "top1": top1, "top1_ci": wilson_interval(top[0], n),
        "top3": float(top[1]) / n if n else 0.0,
        "top5": float(top[2]) / n if n else 0.0,
        "mrr": reciprocal / n if n else 0.0,
        "ndcg": ndcg / n if n else 0.0,
        "candidate_coverage": float(covered) / n if n else 0.0,
        "changed": changed, "change_rate": float(changed) / n if n else 0.0,
        "harm": harm, "help": help_count, "net": help_count - harm,
        "base_right": base_right,
        "harm_rate_of_base_right": float(harm) / base_right if base_right else 0.0,
        "absent_predictions": absent_predictions, "abstain_as_preserve": no_change,
        "top1_delta_vs_rime": top1 - (float(base_right) / n if n else 0.0),
        "top1_delta_ci_vs_rime": delta_ci,
        "net_delta_ci": paired_bootstrap_interval([
            (1 if event.committed and prediction == event.committed and prediction != event.base_top1 else 0)
            - (1 if event.committed and event.base_top1 == event.committed and prediction != event.base_top1 else 0)
            for event, prediction in zip(events, predictions)]) if compute_ci else (0.0, 0.0),
    }


def rime_predictions(events):
    return [event.base_top1 for event in events]


def current_u5_predictions(events):
    return [event.u5_suggested if event.u5_status == "COMPLETED" and event.u5_decision == "PROMOTE"
            and event.u5_suggested else event.base_top1 for event in events]


def gate_decision(event, max_depth=2, min_confidence=0.20, ban_base_rime=True):
    if event.u5_status != "COMPLETED" or event.u5_decision != "PROMOTE" or not event.u5_suggested:
        return False
    try:
        depth = event.candidate_texts.index(event.u5_suggested)
    except ValueError:
        return False
    if depth == 0 or depth > max_depth:
        return False
    if event.u5_confidence < min_confidence:
        return False
    if ban_base_rime and event.u5_source == "BASE_RIME":
        return False
    return True


def gated_u5_predictions(events, config=(2, 0.20, True)):
    depth, confidence, ban_rime = config
    return [event.u5_suggested if gate_decision(event, depth, confidence, ban_rime)
            else event.base_top1 for event in events]


def chronological_blocks(events, count=5):
    if count < 2:
        raise ValueError("At least two chronological blocks are required")
    size = len(events) // count
    blocks = []
    for index in range(count):
        lo = index * size
        hi = len(events) if index == count - 1 else (index + 1) * size
        blocks.append(events[lo:hi])
    return blocks


def select_gate_on_prefix(events):
    grid = [(depth, confidence, ban_rime)
            for depth in (1, 2, 3)
            for confidence in (0.0, 0.10, 0.20, 0.30, 0.44)
            for ban_rime in (False, True)]
    scored = []
    for config in grid:
        result = metrics(events, gated_u5_predictions(events, config), compute_ci=False)
        scored.append((result["net"], config[0], config[1], config[2], config))
    return max(scored)[4]

