#!/usr/bin/env python3
"""Source and phrase-boundary guards for the immutable release-model builder."""
import importlib.util
from pathlib import Path
import unittest
from unittest.mock import patch

spec = importlib.util.spec_from_file_location('release_model', Path(__file__).with_name('build_xiaohe_release_model.py'))
model = importlib.util.module_from_spec(spec)
spec.loader.exec_module(model)


class ReleaseModelSourcesTest(unittest.TestCase):
    def setUp(self):
        self.words = {'甲乙': 0, '丙丁': 1, '戊己': 2}
        self.trie = model.make_trie(self.words, {word: 100.0 for word in self.words})

    def test_separate_pairs_never_create_a_trigram(self):
        bigrams, trigrams, stats = model.phrase_counts({'甲乙丙丁': 100.0, '丙丁戊己': 200.0}, self.trie)
        self.assertEqual({0: {1: 100.0}, 1: {2: 200.0}}, bigrams)
        self.assertFalse(trigrams)
        self.assertEqual(2, stats['segmented_phrase_entries'])

    def test_trigram_retains_one_contiguous_source_phrase_weight(self):
        bigrams, trigrams, _ = model.phrase_counts({'甲乙丙丁戊己': 125.0}, self.trie)
        self.assertEqual({0: {1: 125.0}, 1: {2: 125.0}}, bigrams)
        self.assertEqual({(0, 1): {2: 125.0}}, trigrams)

    def test_segmentation_skips_unmodeled_characters_and_whole_entry(self):
        self.assertIsNone(model.segment_phrase('甲乙丙', self.trie))
        self.assertIsNone(model.segment_phrase('甲乙', self.trie))
        self.assertEqual([0, 1], model.segment_phrase('甲乙丙丁', self.trie))

    def test_only_exact_pinned_dictionary_members_can_enter_build(self):
        self.assertEqual(('cn_dicts/8105.dict.yaml', 'cn_dicts/base.dict.yaml', 'cn_dicts/ext.dict.yaml'), tuple(model.INPUTS))
        for forbidden in ('association/lccc-base-v1.bin', 'opensubtitles.txt', 'cn_dicts/tencent.dict.yaml', 'app/build/generated/chinese-assets/rime_ice/cn_dicts/base.dict.yaml'):
            contaminated = dict(model.INPUTS)
            contaminated[forbidden] = '0' * 64
            with patch.object(model, 'INPUTS', contaminated), self.assertRaisesRegex(ValueError, 'Unexpected release-model input set'):
                model.archive_bytes(Path('/unread-public-fixture'))

    def test_backoff_keeps_probability_normalized_after_pruning(self):
        lower = [0.25, 0.25, 0.5]
        kept, backoff = model.smooth_row({0: 100.0, 1: 1.0}, lower.__getitem__, 5.0, 80.0)
        explicit = dict(kept)
        total = sum(explicit.get(word, __import__('math').exp(backoff) * lower[word]) for word in range(3))
        self.assertAlmostEqual(1.0, total)


if __name__ == '__main__':
    unittest.main()
