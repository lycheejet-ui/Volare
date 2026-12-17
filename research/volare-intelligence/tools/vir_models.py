"""Small deterministic, NumPy-only ranking and adjacent-key prototypes."""

from __future__ import print_function

import math
import os
from collections import Counter, defaultdict

import numpy as np


FEATURE_VERSION = "candidate-v2"
# Rime rank is kept as the deterministic fallback order. It is excluded from
# learned utility because selected-vs-top1 pairs alone otherwise teach a
# spurious global preference for later list positions.
FEATURE_NAMES = ("is_learned", "same_code_log_count",
                 "same_code_share", "global_text_log_count")


class RankingHistory(object):
    """Past-only selection counts. Text and code values stay in process memory."""
    def __init__(self):
        self.by_code = defaultdict(Counter)
        self.global_text = Counter()

    def update(self, event):
        if event.label_grade != "strong" or not event.committed:
            return
        self.by_code[event.code][event.committed] += 1
        self.global_text[event.committed] += 1

    def features(self, event, candidate_index):
        candidate = event.candidates[candidate_index]
        count = self.by_code[event.code][candidate.text]
        total = sum(self.by_code[event.code].values())
        global_count = self.global_text[candidate.text]
        return np.asarray([
            1.0 if candidate.learned else 0.0,
            math.log1p(count) / 4.0,
            float(count) / total if total else 0.0,
            math.log1p(global_count) / 6.0,
        ], dtype=np.float64)


def build_pairwise_training(events):
    """Build selected-vs-Rime-top1 proxy pairs from strong labels only.

    Candidate exposure is not recorded. Rime top-1 is the sole weak-negative
    proxy used here; other unselected candidates are deliberately excluded.
    """
    history = RankingHistory()
    positive = []
    negative = []
    for event in events:
        target_rank = event.target_rank
        if event.label_grade == "strong" and target_rank is not None and target_rank > 0:
            positive.append(history.features(event, target_rank))
            negative.append(history.features(event, 0))
        history.update(event)
    if not positive:
        empty = np.zeros((0, len(FEATURE_NAMES)), dtype=np.float64)
        return empty, empty.copy(), history
    return np.vstack(positive), np.vstack(negative), history


def stable_sigmoid(values):
    values = np.clip(values, -30.0, 30.0)
    return 1.0 / (1.0 + np.exp(-values))


class LinearPairwiseRanker(object):
    def __init__(self, weights=None, l2=0.1):
        self.weights = np.zeros(len(FEATURE_NAMES), dtype=np.float64) if weights is None else np.asarray(weights, dtype=np.float64)
        self.l2 = float(l2)

    def fit(self, positive, negative, iterations=80):
        if len(positive) == 0:
            return self
        differences = positive - negative
        if self.weights.size != differences.shape[1]:
            self.weights = np.zeros(differences.shape[1], dtype=np.float64)
        weights = self.weights.copy()
        identity = np.eye(differences.shape[1], dtype=np.float64) * self.l2
        for _ in range(iterations):
            margins = differences.dot(weights)
            probabilities = stable_sigmoid(margins)
            gradient = differences.T.dot(probabilities - 1.0) / len(differences) + self.l2 * weights
            curvature = probabilities * (1.0 - probabilities)
            hessian = differences.T.dot(differences * curvature[:, None]) / len(differences) + identity
            try:
                step = np.linalg.solve(hessian, gradient)
            except np.linalg.LinAlgError:
                step = gradient * 0.05
            weights -= step
            if float(np.linalg.norm(step)) < 1e-8:
                break
        self.weights = weights
        return self

    def score(self, features):
        return np.asarray(features).dot(self.weights)

    @property
    def parameter_count(self):
        return int(self.weights.size)

    def save(self, path):
        parent = os.path.dirname(path)
        if parent and not os.path.isdir(parent):
            os.makedirs(parent)
        np.savez_compressed(path, weights=self.weights,
                            feature_version=np.asarray(FEATURE_VERSION),
                            feature_names=np.asarray(FEATURE_NAMES))
        return os.path.getsize(path)

    @classmethod
    def load(cls, path):
        data = np.load(path, allow_pickle=False)
        if str(data["feature_version"].item()) != FEATURE_VERSION:
            raise ValueError("Unsupported linear-ranker feature version")
        return cls(weights=data["weights"])


class TinyPairwiseMLP(object):
    """5-input, 8-hidden-unit tanh scorer trained on pairwise comparisons."""
    def __init__(self, hidden=8, seed=20261215):
        rng = np.random.RandomState(seed)
        fan_in = len(FEATURE_NAMES)
        self.w1 = rng.normal(0.0, math.sqrt(2.0 / (fan_in + hidden)), (fan_in, hidden))
        self.b1 = np.zeros(hidden, dtype=np.float64)
        self.w2 = rng.normal(0.0, math.sqrt(2.0 / (hidden + 1)), (hidden, 1))
        self.b2 = np.zeros(1, dtype=np.float64)
        self.hidden = hidden

    def _hidden(self, values):
        return np.tanh(np.asarray(values).dot(self.w1) + self.b1)

    def score(self, features):
        hidden = self._hidden(features)
        return (hidden.dot(self.w2) + self.b2).reshape(-1)

    def fit(self, positive, negative, epochs=100, batch_size=64, learning_rate=0.01, l2=0.001, seed=20261215):
        if len(positive) == 0:
            return self
        rng = np.random.RandomState(seed)
        params = [self.w1, self.b1, self.w2, self.b2]
        first_moment = [np.zeros_like(value) for value in params]
        second_moment = [np.zeros_like(value) for value in params]
        step = 0
        for _ in range(epochs):
            order = rng.permutation(len(positive))
            for offset in range(0, len(order), batch_size):
                indexes = order[offset:offset + batch_size]
                pos = positive[indexes]
                neg = negative[indexes]
                hp = self._hidden(pos)
                hn = self._hidden(neg)
                sp = hp.dot(self.w2) + self.b2
                sn = hn.dot(self.w2) + self.b2
                probability = stable_sigmoid((sp - sn).reshape(-1))
                scale = 1.0 / max(1, len(indexes))
                dscore_pos = (probability - 1.0).reshape(-1, 1) * scale
                dscore_neg = (1.0 - probability).reshape(-1, 1) * scale
                grad_w2 = hp.T.dot(dscore_pos) + hn.T.dot(dscore_neg) + l2 * self.w2
                grad_b2 = np.asarray([float(np.sum(dscore_pos + dscore_neg))])
                dhp = dscore_pos.dot(self.w2.T) * (1.0 - hp * hp)
                dhn = dscore_neg.dot(self.w2.T) * (1.0 - hn * hn)
                grad_w1 = pos.T.dot(dhp) + neg.T.dot(dhn) + l2 * self.w1
                grad_b1 = np.sum(dhp + dhn, axis=0)
                gradients = [grad_w1, grad_b1, grad_w2, grad_b2]
                step += 1
                for index, (parameter, gradient) in enumerate(zip(params, gradients)):
                    first_moment[index] = 0.9 * first_moment[index] + 0.1 * gradient
                    second_moment[index] = 0.999 * second_moment[index] + 0.001 * gradient * gradient
                    corrected_m = first_moment[index] / (1.0 - 0.9 ** step)
                    corrected_v = second_moment[index] / (1.0 - 0.999 ** step)
                    parameter -= learning_rate * corrected_m / (np.sqrt(corrected_v) + 1e-8)
        return self

    @property
    def parameter_count(self):
        return int(self.w1.size + self.b1.size + self.w2.size + self.b2.size)

    def save(self, path):
        parent = os.path.dirname(path)
        if parent and not os.path.isdir(parent):
            os.makedirs(parent)
        np.savez_compressed(path, w1=self.w1, b1=self.b1, w2=self.w2, b2=self.b2,
                            feature_version=np.asarray(FEATURE_VERSION),
                            feature_names=np.asarray(FEATURE_NAMES))
        return os.path.getsize(path)

    @classmethod
    def load(cls, path):
        data = np.load(path, allow_pickle=False)
        if str(data["feature_version"].item()) != FEATURE_VERSION:
            raise ValueError("Unsupported MLP feature version")
        model = cls(hidden=int(data["b1"].size))
        model.w1 = data["w1"]
        model.b1 = data["b1"]
        model.w2 = data["w2"]
        model.b2 = data["b2"]
        return model


def rank_event(event, history, model, feature_indices=None, min_code_count=0, min_score_margin=0.0):
    if not event.candidates:
        return "", 0.0
    features = np.vstack([history.features(event, index) for index in range(len(event.candidates))])
    if feature_indices is not None:
        features = features[:, feature_indices]
    scores = model.score(features)
    best = max(range(len(scores)), key=lambda index: (float(scores[index]), -index))
    if best > 0:
        candidate = event.candidates[best]
        if history.by_code[event.code][candidate.text] < min_code_count:
            return event.base_top1, float(scores[0])
        if float(scores[best] - scores[0]) < min_score_margin:
            return event.base_top1, float(scores[0])
    return event.candidates[best].text, float(scores[best])


def predict_personal_prior(event, history, min_count=2):
    if not event.candidates:
        return ""
    counts = history.by_code[event.code]
    best_index = 0
    best_count = min_count - 1
    for index, candidate in enumerate(event.candidates):
        count = counts[candidate.text]
        if count > best_count:
            best_count = count
            best_index = index
    return event.candidates[best_index].text


class AdjacentHintModel(object):
    """Predicts engine hint key-transition direction, not intended user keys."""
    def __init__(self, neighbors, alpha=1.0):
        self.neighbors = neighbors
        self.alpha = float(alpha)
        self.counts = defaultdict(Counter)

    def observe_event(self, event):
        for typed_key, recode_key in event.hint_transitions:
            self.counts[typed_key][recode_key] += 1

    def probability(self, typed_key, recode_key):
        choices = self.neighbors.get(typed_key, set())
        if recode_key not in choices or not choices:
            return 0.0
        counts = self.counts[typed_key]
        total = sum(counts[key] for key in choices)
        return (counts[recode_key] + self.alpha) / (total + self.alpha * len(choices))

    def uniform_neighbor_probability(self, typed_key, recode_key):
        choices = self.neighbors.get(typed_key, set())
        return 1.0 / len(choices) if recode_key in choices and choices else 0.0


class TouchPosteriorPrototype(object):
    """Small geometry-bucketed Gaussian touch posterior for synthetic checks only.

    Each key maps to (mean_x, mean_y, sigma_x, sigma_y). The profile fingerprint
    must match at inference so samples from distinct keyboard geometries cannot mix.
    This prototype does not claim the archived profile contains touch labels.
    """
    def __init__(self, geometry_fingerprint, key_distributions):
        self.geometry_fingerprint = str(geometry_fingerprint)
        self.key_distributions = dict(key_distributions)
        if not self.geometry_fingerprint or not self.key_distributions:
            raise ValueError("A geometry fingerprint and at least one key are required")

    def posterior(self, x, y, geometry_fingerprint):
        if str(geometry_fingerprint) != self.geometry_fingerprint:
            raise ValueError("Touch geometry fingerprint mismatch")
        log_scores = {}
        for key, (mean_x, mean_y, sigma_x, sigma_y) in self.key_distributions.items():
            sx, sy = max(float(sigma_x), 1e-6), max(float(sigma_y), 1e-6)
            dx, dy = (float(x) - mean_x) / sx, (float(y) - mean_y) / sy
            log_scores[key] = -0.5 * (dx * dx + dy * dy) - math.log(sx * sy)
        maximum = max(log_scores.values())
        weights = {key: math.exp(value - maximum) for key, value in log_scores.items()}
        total = sum(weights.values())
        return dict((key, value / total) for key, value in weights.items())
