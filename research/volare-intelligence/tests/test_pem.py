"""Unit tests for VIR Personal Error Memory (PEM) offline prototype."""

import os
import sys
import unittest

TOOLS_DIR = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "tools"))
if TOOLS_DIR not in sys.path:
    sys.path.insert(0, TOOLS_DIR)

from vir_pem import (
    BehaviorEvent,
    CorrectionSequenceRecognizer,
    PersonalErrorMemoryEngine,
    E2_POST_COMMIT_RESELECT,
    E3_CODE_REVISION_COMMIT,
    E4_EXPLICIT_USER_CONFIRM,
    ERR_PERSONAL_SHORTCUT,
    ERR_TOUCH_MISS,
    KIND_PERSONAL_SHORTCUT,
    STATUS_DISABLED,
    STATUS_PROMOTE,
    STATUS_SHADOW,
    STATUS_SUGGEST,
)


class TestPemPrototype(unittest.TestCase):
    def test_ordinary_backspace_never_creates_memory(self):
        rec = CorrectionSequenceRecognizer()
        pem = PersonalErrorMemoryEngine()
        t = 1000000
        # Commit then backspace after timeout (>15s)
        rec.observe(BehaviorEvent(t, "s1", "double_pinyin_flypy", "COMMIT", raw_code="ni", committed_text="你好", candidates=["你好"], selected_index=0))
        rec.observe(BehaviorEvent(t + 20000, "s1", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
        obs = rec.observe(BehaviorEvent(t + 21000, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wo", committed_text="我们", candidates=["我们"], selected_index=0))
        pem.record_observation(obs)
        self.assertEqual(pem.stats()["total"], 0)

        # Partial delete (1 char of 2-char word) does not trigger correction
        rec.observe(BehaviorEvent(t + 30000, "s1", "double_pinyin_flypy", "COMMIT", raw_code="ni", committed_text="你好", candidates=["你好"], selected_index=0))
        rec.observe(BehaviorEvent(t + 31000, "s1", "double_pinyin_flypy", "BACKSPACE", deleted_chars=1))
        obs2 = rec.observe(BehaviorEvent(t + 32000, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wo", committed_text="我们", candidates=["我们"], selected_index=0))
        pem.record_observation(obs2)
        self.assertEqual(pem.stats()["total"], 0)

    def test_single_occurrence_stays_shadow_and_repeated_upgrades(self):
        rec = CorrectionSequenceRecognizer()
        pem = PersonalErrorMemoryEngine()
        t = 1000000

        # 1st correction -> SHADOW
        rec.observe(BehaviorEvent(t, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wime", committed_text="误码", candidates=["误码"], selected_index=0))
        rec.observe(BehaviorEvent(t + 500, "s1", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
        obs1 = rec.observe(BehaviorEvent(t + 1500, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wome", committed_text="我们", candidates=["我们"], selected_index=0))
        self.assertIsNotNone(obs1)
        self.assertEqual(obs1.evidence_level, E3_CODE_REVISION_COMMIT)
        self.assertEqual(obs1.error_type, ERR_TOUCH_MISS)
        mem1 = pem.record_observation(obs1)
        self.assertEqual(mem1.status, STATUS_SHADOW)
        trig1 = pem.trigger_correction("double_pinyin_flypy", "wime", ["误码", "我们"], t + 2000)
        self.assertEqual(trig1.action, "SHADOW_HIT")

        # 2nd correction -> SUGGEST
        t += 10000
        rec.observe(BehaviorEvent(t, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wime", committed_text="误码", candidates=["误码"], selected_index=0))
        rec.observe(BehaviorEvent(t + 500, "s1", "double_pinyin_flypy", "BACKSPACE", deleted_chars=2))
        obs2 = rec.observe(BehaviorEvent(t + 1500, "s1", "double_pinyin_flypy", "COMMIT", raw_code="wome", committed_text="我们", candidates=["我们"], selected_index=0))
        mem2 = pem.record_observation(obs2)
        self.assertEqual(mem2.status, STATUS_SUGGEST)
        trig2 = pem.trigger_correction("double_pinyin_flypy", "wime", ["误码", "我们"], t + 2000)
        self.assertEqual(trig2.action, "SUGGEST")
        self.assertEqual(trig2.intended_output, "我们")

    def test_conflict_downgrade_and_tombstone(self):
        rec = CorrectionSequenceRecognizer()
        pem = PersonalErrorMemoryEngine()
        t = 1000000

        # Build two competing memories for same code -> conflict locks SHADOW
        for _ in range(2):
            pem.record_observation(rec.observe(BehaviorEvent(t, "s1", "double_pinyin_flypy", "CODE_EDIT", edited_from_code="abcd", raw_code="abce", committed_text="甲词")))
            pem.record_observation(rec.observe(BehaviorEvent(t + 100, "s1", "double_pinyin_flypy", "CODE_EDIT", edited_from_code="abcd", raw_code="abcf", committed_text="乙词")))
            t += 5000
        trig = pem.trigger_correction("double_pinyin_flypy", "abcd", ["其他"], t + 1000)
        self.assertIn(trig.action, ("ABSTAIN", "SHADOW_HIT"))

        # Explicit E4 confirm -> SUGGEST, then rejections -> DISABLED
        mem_e4 = pem.record_observation(rec.observe(BehaviorEvent(t, "s1", "double_pinyin_flypy", "EXPLICIT_CONFIRM", raw_code="xyz", committed_text="专有名词")))
        self.assertEqual(mem_e4.evidence_level, E4_EXPLICIT_USER_CONFIRM)
        self.assertEqual(mem_e4.status, STATUS_SUGGEST)
        pem.record_rejection(mem_e4.id, t + 1000, was_exposed=False)  # unexposed ignored
        self.assertEqual(mem_e4.rejection_count, 0)
        pem.record_rejection(mem_e4.id, t + 2000, was_exposed=True)
        pem.record_rejection(mem_e4.id, t + 3000, was_exposed=True)
        self.assertEqual(mem_e4.status, STATUS_SHADOW)
        pem.record_rejection(mem_e4.id, t + 4000, was_exposed=True)
        self.assertEqual(mem_e4.status, STATUS_DISABLED)

        # Tombstone blocks automatic re-learning
        self.assertTrue(pem.delete_memory(mem_e4.id))
        re_obs = rec.observe(BehaviorEvent(t + 5000, "s1", "double_pinyin_flypy", "CODE_EDIT", edited_from_code="xyz", raw_code="xya", committed_text="专有名词"))
        self.assertIsNone(pem.record_observation(re_obs))

    def test_personal_shortcut_is_not_mislabeled_as_error(self):
        rec = CorrectionSequenceRecognizer()
        obs = rec.observe(BehaviorEvent(1000, "s1", "double_pinyin_flypy", "COMMIT", raw_code="vlr", committed_text="Volare", is_shortcut_code=True))
        self.assertIsNotNone(obs)
        self.assertEqual(obs.error_type, ERR_PERSONAL_SHORTCUT)
        self.assertEqual(obs.memory_kind, KIND_PERSONAL_SHORTCUT)


if __name__ == "__main__":
    unittest.main()
