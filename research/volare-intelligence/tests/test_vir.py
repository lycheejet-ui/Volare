from __future__ import print_function

import json
import os
import sys
import tempfile
import unittest

import numpy as np

TOOLS = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "tools"))
sys.path.insert(0, TOOLS)

from vir_data import ArchiveStream, Event, archive_summary, load_flypy_mapping, normalize_event, qwerty_neighbors
from vir_eval import chronological_blocks, metrics, wilson_interval
from vir_models import AdjacentHintModel, LinearPairwiseRanker, RankingHistory, TinyPairwiseMLP, TouchPosteriorPrototype, build_pairwise_training, rank_event


def make_event(index, code, candidates, committed, grade="strong"):
    return Event(index=index, timestamp_ms=index, code=code, code_length=len(code), layout="double_pinyin_flypy",
                 candidates=candidates, committed=committed, commit_type="CANDIDATE_SELECTION", commit_success=True,
                 input_state_type="FULL_COMMIT", u5_status="NOT_AVAILABLE", u5_decision="", u5_suggested="",
                 u5_confidence=0.0, u5_source="", truncated=False, total_candidates=len(candidates),
                 label_grade=grade)


def candidate(text, rank, learned=False):
    from vir_data import Candidate
    return Candidate(rank=rank, text=text, learned=learned, origin="RIME", hint="")


class StreamingReaderTest(unittest.TestCase):
    def test_reads_events_incrementally_and_keeps_metadata(self):
        document = {"schema_version": "1.0", "exported_at": "private-time",
                    "profile_summary": {"total": 2}, "events": [{"index": 0}, {"index": 1}], "tail": True}
        handle, path = tempfile.mkstemp(suffix=".json")
        os.close(handle)
        try:
            with open(path, "w", encoding="utf-8") as output:
                json.dump(document, output, ensure_ascii=False)
            stream = ArchiveStream(path)
            rows = list(stream)
            self.assertEqual([0, 1], [row["index"] for row in rows])
            self.assertEqual("1.0", stream.metadata["schema_version"])
            self.assertEqual(2, stream.metadata["profile_summary"]["total"])
        finally:
            os.unlink(path)

    def test_rejects_non_object_events(self):
        handle, path = tempfile.mkstemp(suffix=".json")
        os.close(handle)
        try:
            with open(path, "w", encoding="utf-8") as output:
                json.dump({"schema_version": "1.0", "events": ["bad"]}, output)
            rows = list(ArchiveStream(path))
            self.assertIsInstance(rows[0], str)
        finally:
            os.unlink(path)


class SchemaAndLabelTest(unittest.TestCase):
    def setUp(self):
        self.mapping = {"initials": {"zh": "v", "ch": "i", "sh": "u"},
                        "finals": {"i": "i", "ong": "s"},
                        "zero": {"a": "aa"}, "plain_initials": set("abcdefghijklmnopqrstuvwxyz"),
                        "special": ("zh", "ch", "sh")}

    def raw_event(self, state, commit_type, selected, success=True):
        return {"recorded_at_ms": 3, "input": {"raw_code": "ii", "code_length": 2, "layout": "double_pinyin_flypy"},
                "input_state": {"type": state},
                "commit": {"commit_type": commit_type, "committed_text": selected, "commit_success": success},
                "original_candidates": {"items": [{"text": "shi", "rank": 0, "rime_correction_hint": "ii=shi"},
                                                     {"text": "different", "rank": 1}], "total_count": 2},
                "u5": {"status": "COMPLETED", "decision": "PROMOTE", "confidence": 0.3}}

    def test_label_grades_and_event_level_hint_deduplication(self):
        strong = normalize_event(self.raw_event("FULL_COMMIT", "CANDIDATE_SELECTION", "shi"), 0,
                                 self.mapping, qwerty_neighbors())
        self.assertEqual("strong", strong.label_grade)
        self.assertEqual([("i", "u")], strong.hint_transitions)
        self.assertEqual(1, strong.hint_stats["adjacent_substitution"])
        medium = normalize_event(self.raw_event("PARTIAL_COMMIT", "PARTIAL_CANDIDATE_SELECTION", "shi"), 1,
                                 self.mapping, qwerty_neighbors())
        self.assertEqual("medium", medium.label_grade)
        weak = normalize_event(self.raw_event("FULL_COMMIT", "RAW_CODE_ENTER", "outside"), 2,
                               self.mapping, qwerty_neighbors())
        self.assertEqual("weak", weak.label_grade)

    def test_selected_index_recovers_commit_with_trailing_auto_space(self):
        raw = self.raw_event("FULL_COMMIT", "CANDIDATE_SELECTION", "shi ")
        raw["commit"]["selected_candidate_index"] = 0
        event = normalize_event(raw, 3, self.mapping, qwerty_neighbors())
        self.assertEqual("strong", event.label_grade)
        self.assertEqual("shi", event.committed)
        self.assertEqual("selected_index_trailing_whitespace_only", event.label_alignment)
        self.assertEqual(0, event.target_rank)

    def test_selected_index_prevents_matching_a_different_candidate(self):
        raw = self.raw_event("FULL_COMMIT", "CANDIDATE_SELECTION", "shi")
        raw["commit"]["selected_candidate_index"] = 1
        event = normalize_event(raw, 4, self.mapping, qwerty_neighbors())
        self.assertEqual("weak", event.label_grade)
        self.assertEqual("selected_index_text_mismatch", event.label_alignment)
        self.assertIsNone(event.target_rank)

    def test_extracts_authoritative_flypy_mapping_from_kotlin(self):
        root = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", ".."))
        path = os.path.join(root, "app/src/main/java/com/kingzcheung/xime/settings/DoublePinyinScheme.kt")
        mapping = load_flypy_mapping(path)
        from vir_data import flypy_code
        self.assertEqual("ui", flypy_code("shi", mapping))
        self.assertEqual("vs", flypy_code("zhong", mapping))

    def test_sensitive_capability_flags_are_schema_driven(self):
        raw = self.raw_event("FULL_COMMIT", "CANDIDATE_SELECTION", "shi")
        raw["touch"] = {"normalized_x": 0.4, "normalized_y": 0.5}
        raw["candidate_exposure"] = {"visible_candidate_ranks": [0]}
        raw["context_window"] = ["token-a"]
        event = normalize_event(raw, 0, self.mapping, qwerty_neighbors())
        self.assertTrue(event.has_touch_coordinates)
        self.assertTrue(event.has_explicit_exposure)
        self.assertTrue(event.has_context_window)


class SplitAndMetricTest(unittest.TestCase):
    def setUp(self):
        self.events = [make_event(0, "aa", [candidate("x", 0), candidate("y", 1)], "y"),
                       make_event(1, "bb", [candidate("m", 0), candidate("n", 1)], "m")]

    def test_chronological_split_keeps_event_groups_in_one_block(self):
        events = list(range(15))
        blocks = chronological_blocks(events, 5)
        self.assertEqual([[0, 1, 2], [3, 4, 5], [6, 7, 8], [9, 10, 11], [12, 13, 14]], blocks)
        self.assertEqual(events, [item for block in blocks for item in block])

    def test_metrics_count_help_harm_and_candidate_coverage(self):
        result = metrics(self.events, ["y", "n"], compute_ci=False)
        self.assertEqual(1, result["help"])
        self.assertEqual(1, result["harm"])
        self.assertEqual(0, result["net"])
        self.assertEqual(1.0, result["candidate_coverage"])
        self.assertEqual(0.5, result["top1"])
        self.assertEqual(1.0, result["top3"])

    def test_wilson_interval_is_bounded(self):
        low, high = wilson_interval(8, 10)
        self.assertGreaterEqual(low, 0.0)
        self.assertLessEqual(high, 1.0)
        self.assertLess(low, 0.8)
        self.assertGreater(high, 0.8)


class RankingModelTest(unittest.TestCase):
    def test_personal_features_use_only_prior_events(self):
        event = make_event(1, "same", [candidate("base", 0), candidate("choice", 1)], "choice")
        history = RankingHistory()
        before = history.features(event, 1)
        self.assertEqual(0.0, before[1])
        history.update(event)
        after = history.features(event, 1)
        self.assertGreater(after[1], 0.0)

    def test_ranker_abstains_without_repeated_same_code_evidence(self):
        event = make_event(3, "same", [candidate("base", 0), candidate("choice", 1)], "choice")
        history = RankingHistory()
        positive = np.asarray([[0.0, 1.0, 1.0, 1.0]])
        negative = np.zeros((1, 4))
        model = LinearPairwiseRanker().fit(positive, negative)
        choice, _ = rank_event(event, history, model, min_code_count=2)
        self.assertEqual("base", choice)

    def test_pair_builder_uses_strong_selected_vs_top1_only(self):
        first = make_event(1, "one", [candidate("base", 0), candidate("picked", 1)], "picked")
        weak = make_event(2, "two", [candidate("base2", 0), candidate("picked2", 1)], "picked2", grade="weak")
        positive, negative, _ = build_pairwise_training([first, weak])
        self.assertEqual((1, 4), positive.shape)
        self.assertEqual((1, 4), negative.shape)

    def test_model_round_trip_preserves_scores(self):
        pos = np.asarray([[0.8, 0.0, 0.0, 0.0], [1.0, 0.2, 0.5, 0.1]])
        neg = np.asarray([[0.0, 0.0, 0.0, 0.0], [0.0, 0.0, 0.0, 0.0]])
        features = np.asarray([[0.0, 0.0, 0.0, 0.0], [0.8, 0.0, 0.0, 0.0]])
        with tempfile.TemporaryDirectory() as directory:
            linear_path = os.path.join(directory, "linear.npz")
            linear = LinearPairwiseRanker().fit(pos, neg)
            size = linear.save(linear_path)
            restored = LinearPairwiseRanker.load(linear_path)
            self.assertGreater(size, 0)
            np.testing.assert_allclose(linear.score(features), restored.score(features))
            ablated = LinearPairwiseRanker().fit(pos[:, 1:3], neg[:, 1:3])
            self.assertEqual((2,), ablated.weights.shape)
            mlp_path = os.path.join(directory, "mlp.npz")
            mlp = TinyPairwiseMLP(seed=7).fit(pos, neg, epochs=3)
            mlp.save(mlp_path)
            restored_mlp = TinyPairwiseMLP.load(mlp_path)
            np.testing.assert_allclose(mlp.score(features), restored_mlp.score(features))


class AdjacentHintModelTest(unittest.TestCase):
    def test_neighbor_graph_and_smoothed_probability(self):
        neighbors = qwerty_neighbors()
        self.assertIn("u", neighbors["i"])
        model = AdjacentHintModel(neighbors, alpha=1.0)
        event = make_event(0, "aa", [candidate("x", 0)], "x")
        event.hint_transitions = [("i", "u")]
        model.observe_event(event)
        self.assertGreater(model.probability("i", "u"), model.probability("i", "o"))
        self.assertEqual(0.0, model.probability("i", "q"))


class TouchPosteriorPrototypeTest(unittest.TestCase):
    def test_synthetic_spatial_posterior_respects_geometry_bucket(self):
        model = TouchPosteriorPrototype("flypy-portrait-1", {
            "a": (0.0, 0.0, 0.5, 0.5), "s": (1.0, 0.0, 0.5, 0.5)})
        left = model.posterior(0.4, 0.0, "flypy-portrait-1")
        right = model.posterior(0.6, 0.0, "flypy-portrait-1")
        self.assertGreater(left["a"], left["s"])
        self.assertGreater(right["s"], right["a"])
        self.assertAlmostEqual(1.0, sum(left.values()))
        with self.assertRaises(ValueError):
            model.posterior(0.4, 0.0, "flypy-landscape-1")


if __name__ == "__main__":
    unittest.main()
