"""Personal Error Memory (PEM) offline research prototype for Volare Intelligence Research.

Implements:
- Correction behavior taxonomy and evidence levels (E0-E4).
- Chronological correction sequence recognizer (Scenarios A/B/C/D vs ordinary backspace).
- PersonalCorrectionMemory data model, in-memory index, conflict/decay/revoke/tombstone logic.
- Exact match, QWERTY adjacent-key similar match, shortcut match, and U5-style safety gate.

Privacy: operates strictly in memory on normalized events; never prints or writes raw user text.
Compatible with Python 3.7+ and NumPy only.
"""

from __future__ import print_function

import math
from collections import defaultdict
from dataclasses import dataclass, field


# Evidence reliability levels (Spec Section 3.3)
E0_BROWSE = 0
E1_NON_TOP1_SELECT = 1
E2_POST_COMMIT_RESELECT = 2
E3_CODE_REVISION_COMMIT = 3
E4_EXPLICIT_USER_CONFIRM = 4

# Error types (Spec Section 4)
ERR_TOUCH_MISS = "TOUCH_MISS"
ERR_SHUANGPIN_CODE = "SHUANGPIN_CODE_ERROR"
ERR_PERSONAL_SHORTCUT = "PERSONAL_SHORTCUT"
ERR_CANDIDATE_PREF = "CANDIDATE_PREFERENCE"
ERR_CONTEXT_AMBIGUOUS = "CONTEXT_AMBIGUOUS"

# Memory kinds (Spec Section 5.2)
KIND_CONFIRMED_ERROR = "CONFIRMED_ERROR"
KIND_PERSONAL_SHORTCUT = "PERSONAL_SHORTCUT"
KIND_CANDIDATE_PREF = "CANDIDATE_PREFERENCE"

# Memory lifecycle statuses (Spec Section 6.4)
STATUS_SHADOW = "SHADOW"
STATUS_SUGGEST = "SUGGEST"
STATUS_PROMOTE = "PROMOTE"
STATUS_DISABLED = "DISABLED"

# Default QWERTY adjacent-key graph (fallback when caller does not supply one)
QWERTY_ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


def default_qwerty_neighbors():
    coords = {}
    for r, row in enumerate(QWERTY_ROWS):
        x_offset = 0.0 if r == 0 else (0.35 if r == 1 else 0.85)
        for c, ch in enumerate(row):
            coords[ch] = (c + x_offset, float(r))
    neighbors = {}
    for ch, (x1, y1) in coords.items():
        adj = set()
        for other, (x2, y2) in coords.items():
            if other == ch:
                continue
            if math.hypot(x1 - x2, y1 - y2) <= 1.35:
                adj.add(other)
        neighbors[ch] = adj
    return neighbors


def is_single_adjacent_edit(code_a, code_b, neighbors):
    """Return True if code_a and code_b differ by exactly one adjacent-key substitution."""
    if not code_a or not code_b or len(code_a) != len(code_b):
        return False
    diffs = [(a, b) for a, b in zip(code_a, code_b) if a != b]
    if len(diffs) != 1:
        return False
    a, b = diffs[0]
    return b in neighbors.get(a, set())


@dataclass
class BehaviorEvent:
    """Normalized behavior event for both real archive replay and extended sequence benchmarks."""
    timestamp_ms: int
    session_id: str
    scheme: str
    event_type: str  # "COMMIT", "BACKSPACE", "CODE_EDIT", "EXPLICIT_CONFIRM"
    raw_code: str = ""
    edited_from_code: str = ""
    committed_text: str = ""
    candidates: list = field(default_factory=list)
    selected_index: int = -1
    deleted_chars: int = 0
    exposed_ranks: list = field(default_factory=list)
    privacy_blocked: bool = False
    is_shortcut_code: bool = False
    context_tag: str = ""
    pem_memory_id: str = ""


@dataclass
class CorrectionObservation:
    """Recognized correction evidence extracted from a user behavior sequence."""
    timestamp_ms: int
    input_scheme: str
    input_pattern: str
    corrected_pattern: str
    intended_output: str
    error_type: str
    memory_kind: str
    evidence_level: int
    context_tag: str = ""
    scenario: str = ""


@dataclass
class PersonalCorrectionMemory:
    """Persistent personal correction memory entry (Spec Section 5)."""
    id: str
    input_pattern: str
    input_scheme: str
    corrected_pattern: str
    intended_output: str
    error_type: str
    memory_kind: str
    evidence_level: int
    positive_count: int = 1
    rejection_count: int = 0
    successful_correction_count: int = 0
    last_seen_ms: int = 0
    last_confirmed_ms: int = 0
    confidence: float = 0.0
    context_features: list = field(default_factory=list)
    status: str = STATUS_SHADOW
    model_version: int = 1


@dataclass
class PemTriggerResult:
    """Output of the PEM trigger + U5-style safety gate."""
    action: str  # "ABSTAIN", "SHADOW_HIT", "SUGGEST", "PROMOTE"
    memory_id: str = ""
    intended_output: str = ""
    memory_kind: str = ""
    match_type: str = ""  # "EXACT", "SIMILAR_ADJACENT", "SHORTCUT"
    confidence: float = 0.0
    reason: str = ""


class CorrectionSequenceRecognizer(object):
    """Distinguishes true user correction sequences from ordinary backspaces."""

    def __init__(self, neighbors=None, delete_window_ms=15000, retype_window_ms=20000):
        self.neighbors = neighbors or default_qwerty_neighbors()
        self.delete_window_ms = delete_window_ms
        self.retype_window_ms = retype_window_ms
        self._last_commit = None
        self._deleted_since_commit = 0
        self._pending_correction = None

    def reset_session(self):
        self._last_commit = None
        self._deleted_since_commit = 0
        self._pending_correction = None

    def observe(self, event):
        """Consume one chronological BehaviorEvent; return CorrectionObservation or None."""
        if event.privacy_blocked:
            self.reset_session()
            return None

        if event.event_type == "EXPLICIT_CONFIRM":
            if not event.raw_code or not event.committed_text:
                return None
            return CorrectionObservation(
                timestamp_ms=event.timestamp_ms,
                input_scheme=event.scheme,
                input_pattern=event.raw_code.lower(),
                corrected_pattern=event.raw_code.lower(),
                intended_output=event.committed_text,
                error_type=ERR_SHUANGPIN_CODE,
                memory_kind=KIND_CONFIRMED_ERROR,
                evidence_level=E4_EXPLICIT_USER_CONFIRM,
                context_tag=event.context_tag,
                scenario="EXPLICIT_E4",
            )

        if event.event_type == "BACKSPACE":
            last = self._last_commit
            if last is None or last.session_id != event.session_id:
                return None
            if event.timestamp_ms - last.timestamp_ms > self.delete_window_ms:
                self._last_commit = None
                self._deleted_since_commit = 0
                return None
            self._deleted_since_commit += max(1, int(event.deleted_chars))
            if self._deleted_since_commit >= max(1, len(last.committed_text)):
                self._pending_correction = last
                self._last_commit = None
                self._deleted_since_commit = 0
            return None

        if event.event_type == "CODE_EDIT":
            if (event.edited_from_code and event.raw_code and
                    event.edited_from_code.lower() != event.raw_code.lower() and
                    event.committed_text):
                old_code = event.edited_from_code.lower()
                new_code = event.raw_code.lower()
                err_type = (ERR_TOUCH_MISS if is_single_adjacent_edit(old_code, new_code, self.neighbors)
                            else ERR_SHUANGPIN_CODE)
                self._last_commit = event
                self._deleted_since_commit = 0
                self._pending_correction = None
                return CorrectionObservation(
                    timestamp_ms=event.timestamp_ms,
                    input_scheme=event.scheme,
                    input_pattern=old_code,
                    corrected_pattern=new_code,
                    intended_output=event.committed_text,
                    error_type=err_type,
                    memory_kind=KIND_CONFIRMED_ERROR,
                    evidence_level=E3_CODE_REVISION_COMMIT,
                    context_tag=event.context_tag,
                    scenario="SCENARIO_C_CODE_EDIT",
                )
            return None

        if event.event_type == "COMMIT":
            pending = self._pending_correction
            self._pending_correction = None
            obs = None
            if (pending is not None and
                    pending.session_id == event.session_id and
                    event.timestamp_ms - pending.timestamp_ms <= self.retype_window_ms and
                    event.committed_text and
                    event.committed_text != pending.committed_text):
                old_code = pending.raw_code.lower()
                new_code = event.raw_code.lower()
                if old_code == new_code and old_code:
                    obs = CorrectionObservation(
                        timestamp_ms=event.timestamp_ms,
                        input_scheme=event.scheme,
                        input_pattern=old_code,
                        corrected_pattern=new_code,
                        intended_output=event.committed_text,
                        error_type=ERR_CANDIDATE_PREF,
                        memory_kind=KIND_CANDIDATE_PREF,
                        evidence_level=E2_POST_COMMIT_RESELECT,
                        context_tag=event.context_tag,
                        scenario="SCENARIO_B_RESELECT",
                    )
                elif old_code and new_code:
                    err_type = (ERR_TOUCH_MISS if is_single_adjacent_edit(old_code, new_code, self.neighbors)
                                else ERR_SHUANGPIN_CODE)
                    obs = CorrectionObservation(
                        timestamp_ms=event.timestamp_ms,
                        input_scheme=event.scheme,
                        input_pattern=old_code,
                        corrected_pattern=new_code,
                        intended_output=event.committed_text,
                        error_type=err_type,
                        memory_kind=KIND_CONFIRMED_ERROR,
                        evidence_level=E3_CODE_REVISION_COMMIT,
                        context_tag=event.context_tag,
                        scenario="SCENARIO_A_DELETE_RETYPE",
                    )
            elif event.is_shortcut_code and event.raw_code and event.committed_text:
                obs = CorrectionObservation(
                    timestamp_ms=event.timestamp_ms,
                    input_scheme=event.scheme,
                    input_pattern=event.raw_code.lower(),
                    corrected_pattern=event.raw_code.lower(),
                    intended_output=event.committed_text,
                    error_type=ERR_PERSONAL_SHORTCUT,
                    memory_kind=KIND_PERSONAL_SHORTCUT,
                    evidence_level=E2_POST_COMMIT_RESELECT,
                    context_tag=event.context_tag,
                    scenario="SCENARIO_D_SHORTCUT",
                )
            elif event.selected_index > 0 and event.raw_code and event.committed_text:
                obs = CorrectionObservation(
                    timestamp_ms=event.timestamp_ms,
                    input_scheme=event.scheme,
                    input_pattern=event.raw_code.lower(),
                    corrected_pattern=event.raw_code.lower(),
                    intended_output=event.committed_text,
                    error_type=ERR_CANDIDATE_PREF,
                    memory_kind=KIND_CANDIDATE_PREF,
                    evidence_level=E1_NON_TOP1_SELECT,
                    context_tag=event.context_tag,
                    scenario="E1_NON_TOP1",
                )

            self._last_commit = event
            self._deleted_since_commit = 0
            return obs

        return None


class PersonalErrorMemoryEngine(object):
    """In-memory PEM store, index, lifecycle manager, and U5-gated trigger."""

    MS_PER_DAY = 86400000.0

    def __init__(self, neighbors=None, half_life_days=45.0):
        self.neighbors = neighbors or default_qwerty_neighbors()
        self.half_life_days = float(half_life_days)
        self.memories_by_id = {}
        self.exact_index = defaultdict(list)  # (scheme, input_pattern) -> [memory_id]
        self.tombstones = set()  # (scheme, input_pattern, intended_output)
        self._seq = 0

    def _next_id(self):
        self._seq += 1
        return "pem-%06d" % self._seq

    def _time_decay(self, last_seen_ms, now_ms, positive_count):
        if last_seen_ms <= 0 or now_ms <= last_seen_ms:
            return 1.0
        elapsed_days = (now_ms - last_seen_ms) / self.MS_PER_DAY
        effective_half_life = self.half_life_days * (1.0 + 0.25 * min(positive_count, 8))
        return math.pow(0.5, elapsed_days / effective_half_life)

    def _compute_confidence(self, mem, now_ms):
        evidence_bonus = {
            E0_BROWSE: 0.0,
            E1_NON_TOP1_SELECT: 0.25,
            E2_POST_COMMIT_RESELECT: 0.58,
            E3_CODE_REVISION_COMMIT: 0.72,
            E4_EXPLICIT_USER_CONFIRM: 0.92,
        }.get(mem.evidence_level, 0.20)
        pos = float(mem.positive_count)
        rej = float(mem.rejection_count)
        smoothed_rate = (pos + 0.5) / (pos + rej + 1.5)
        count_factor = min(1.0, pos / 3.0)
        raw = (0.55 * smoothed_rate + 0.45 * evidence_bonus) * (0.55 + 0.45 * count_factor)
        decayed = raw * self._time_decay(mem.last_seen_ms, now_ms, mem.positive_count)
        return max(0.0, min(1.0, decayed))

    def _has_unresolved_conflict(self, scheme, input_pattern, mem_id):
        siblings = [self.memories_by_id[mid] for mid in self.exact_index.get((scheme, input_pattern), [])
                    if mid in self.memories_by_id and self.memories_by_id[mid].status != STATUS_DISABLED]
        if len(siblings) <= 1:
            return False
        target = self.memories_by_id[mem_id]
        competitors = [s for s in siblings if s.id != mem_id and s.positive_count >= 2]
        if not competitors:
            return False
        max_comp = max(c.positive_count for c in competitors)
        return target.positive_count < max_comp * 2

    def _refresh_status(self, mem, now_ms):
        if mem.status == STATUS_DISABLED:
            return
        mem.confidence = self._compute_confidence(mem, now_ms)
        if self._has_unresolved_conflict(mem.input_scheme, mem.input_pattern, mem.id):
            mem.error_type = ERR_CONTEXT_AMBIGUOUS
            mem.status = STATUS_SHADOW
            return
        if mem.rejection_count >= 3 and mem.rejection_count >= mem.positive_count:
            mem.status = STATUS_DISABLED
            return
        if mem.rejection_count >= 2 and mem.status in (STATUS_SUGGEST, STATUS_PROMOTE):
            mem.status = STATUS_SHADOW
            return
        if (mem.positive_count >= 4 and mem.evidence_level >= E2_POST_COMMIT_RESELECT and
                mem.confidence >= 0.80 and mem.rejection_count == 0):
            mem.status = STATUS_PROMOTE
        elif ((mem.positive_count >= 2 and mem.confidence >= 0.55 and mem.rejection_count * 2 <= mem.positive_count) or
              (mem.evidence_level >= E4_EXPLICIT_USER_CONFIRM and mem.rejection_count == 0)):
            mem.status = STATUS_SUGGEST
        else:
            mem.status = STATUS_SHADOW

    def record_observation(self, obs):
        """Update or create a PersonalCorrectionMemory from a CorrectionObservation."""
        if obs is None or not obs.input_pattern or not obs.intended_output:
            return None
        key = (obs.input_scheme, obs.input_pattern)
        tomb_key = (obs.input_scheme, obs.input_pattern, obs.intended_output)
        if tomb_key in self.tombstones and obs.evidence_level < E4_EXPLICIT_USER_CONFIRM:
            return None
        if tomb_key in self.tombstones and obs.evidence_level >= E4_EXPLICIT_USER_CONFIRM:
            self.tombstones.discard(tomb_key)

        existing = None
        for mid in self.exact_index.get(key, []):
            candidate = self.memories_by_id.get(mid)
            if candidate and candidate.intended_output == obs.intended_output:
                existing = candidate
                break

        if existing is not None:
            if existing.status == STATUS_DISABLED and obs.evidence_level < E4_EXPLICIT_USER_CONFIRM:
                return existing
            if existing.status == STATUS_DISABLED and obs.evidence_level >= E4_EXPLICIT_USER_CONFIRM:
                existing.status = STATUS_SHADOW
            existing.positive_count += 1
            existing.evidence_level = max(existing.evidence_level, obs.evidence_level)
            if obs.corrected_pattern:
                existing.corrected_pattern = obs.corrected_pattern
            existing.last_seen_ms = obs.timestamp_ms
            if obs.evidence_level >= E2_POST_COMMIT_RESELECT:
                existing.last_confirmed_ms = obs.timestamp_ms
            if obs.context_tag and obs.context_tag not in existing.context_features:
                existing.context_features.append(obs.context_tag)
            self._refresh_status(existing, obs.timestamp_ms)
            for mid in self.exact_index.get(key, []):
                if mid != existing.id and mid in self.memories_by_id:
                    self._refresh_status(self.memories_by_id[mid], obs.timestamp_ms)
            return existing

        mem = PersonalCorrectionMemory(
            id=self._next_id(),
            input_pattern=obs.input_pattern,
            input_scheme=obs.input_scheme,
            corrected_pattern=obs.corrected_pattern,
            intended_output=obs.intended_output,
            error_type=obs.error_type,
            memory_kind=obs.memory_kind,
            evidence_level=obs.evidence_level,
            positive_count=1,
            rejection_count=0,
            successful_correction_count=0,
            last_seen_ms=obs.timestamp_ms,
            last_confirmed_ms=obs.timestamp_ms if obs.evidence_level >= E2_POST_COMMIT_RESELECT else 0,
            context_features=[obs.context_tag] if obs.context_tag else [],
            status=STATUS_SHADOW,
        )
        self.memories_by_id[mem.id] = mem
        self.exact_index[key].append(mem.id)
        self._refresh_status(mem, obs.timestamp_ms)
        for mid in self.exact_index.get(key, []):
            if mid != mem.id and mid in self.memories_by_id:
                self._refresh_status(self.memories_by_id[mid], obs.timestamp_ms)
        return mem

    def record_acceptance(self, memory_id, now_ms):
        mem = self.memories_by_id.get(memory_id)
        if mem is None or mem.status == STATUS_DISABLED:
            return None
        mem.positive_count += 1
        mem.successful_correction_count += 1
        mem.last_seen_ms = now_ms
        mem.last_confirmed_ms = now_ms
        self._refresh_status(mem, now_ms)
        return mem

    def record_rejection(self, memory_id, now_ms, was_exposed=True):
        """Record negative feedback only when the candidate was actually exposed or explicitly undone."""
        if not was_exposed:
            return None
        mem = self.memories_by_id.get(memory_id)
        if mem is None:
            return None
        mem.rejection_count += 1
        mem.last_seen_ms = now_ms
        self._refresh_status(mem, now_ms)
        return mem

    def disable_memory(self, memory_id):
        mem = self.memories_by_id.get(memory_id)
        if mem is not None:
            mem.status = STATUS_DISABLED

    def delete_memory(self, memory_id):
        mem = self.memories_by_id.pop(memory_id, None)
        if mem is None:
            return False
        key = (mem.input_scheme, mem.input_pattern)
        if key in self.exact_index and memory_id in self.exact_index[key]:
            self.exact_index[key].remove(memory_id)
        self.tombstones.add((mem.input_scheme, mem.input_pattern, mem.intended_output))
        return True

    def query_exact(self, scheme, raw_code, now_ms):
        key = (scheme, raw_code.lower())
        matches = []
        for mid in self.exact_index.get(key, []):
            mem = self.memories_by_id.get(mid)
            if mem is not None and mem.status != STATUS_DISABLED:
                self._refresh_status(mem, now_ms)
                if mem.status != STATUS_DISABLED:
                    matches.append(mem)
        matches.sort(key=lambda m: (m.confidence, m.positive_count), reverse=True)
        return matches

    def query_similar(self, scheme, raw_code, now_ms):
        """Bounded 1-key QWERTY neighbor lookup."""
        code = raw_code.lower()
        if len(code) < 2 or len(code) > 12:
            return []
        found = []
        seen_ids = set()
        for idx, ch in enumerate(code):
            for nb in sorted(self.neighbors.get(ch, set())):
                variant = code[:idx] + nb + code[idx + 1:]
                for mem in self.query_exact(scheme, variant, now_ms):
                    if mem.id not in seen_ids and mem.memory_kind == KIND_CONFIRMED_ERROR:
                        seen_ids.add(mem.id)
                        found.append(mem)
        found.sort(key=lambda m: (m.confidence, m.positive_count), reverse=True)
        return found

    def trigger_correction(self, scheme, raw_code, base_candidates, now_ms, allow_promote=True):
        """Run exact -> similar match + U5-style safety gate."""
        if not raw_code or len(raw_code) < 2:
            return PemTriggerResult(action="ABSTAIN", reason="SHORT_CODE")
        base_top1 = base_candidates[0] if base_candidates else ""

        exact = self.query_exact(scheme, raw_code, now_ms)
        if exact:
            best = exact[0]
            if best.intended_output == base_top1:
                return PemTriggerResult(action="ABSTAIN", memory_id=best.id, reason="ALREADY_TOP1")
            match_type = "SHORTCUT" if best.memory_kind == KIND_PERSONAL_SHORTCUT else "EXACT"
            if best.status == STATUS_SHADOW:
                return PemTriggerResult(
                    action="SHADOW_HIT",
                    memory_id=best.id,
                    intended_output=best.intended_output,
                    memory_kind=best.memory_kind,
                    match_type=match_type,
                    confidence=best.confidence,
                    reason="SHADOW_ONLY",
                )
            if best.status == STATUS_PROMOTE and allow_promote and best.intended_output in base_candidates:
                return PemTriggerResult(
                    action="PROMOTE",
                    memory_id=best.id,
                    intended_output=best.intended_output,
                    memory_kind=best.memory_kind,
                    match_type=match_type,
                    confidence=best.confidence,
                    reason="PROMOTE_SAFE",
                )
            if best.status in (STATUS_SUGGEST, STATUS_PROMOTE):
                return PemTriggerResult(
                    action="SUGGEST",
                    memory_id=best.id,
                    intended_output=best.intended_output,
                    memory_kind=best.memory_kind,
                    match_type=match_type,
                    confidence=best.confidence,
                    reason="SUGGEST_SAFE",
                )

        similar = self.query_similar(scheme, raw_code, now_ms)
        if similar:
            best = similar[0]
            if best.intended_output == base_top1:
                return PemTriggerResult(action="ABSTAIN", memory_id=best.id, reason="ALREADY_TOP1")
            if best.status in (STATUS_SUGGEST, STATUS_PROMOTE):
                return PemTriggerResult(
                    action="SUGGEST",
                    memory_id=best.id,
                    intended_output=best.intended_output,
                    memory_kind=best.memory_kind,
                    match_type="SIMILAR_ADJACENT",
                    confidence=best.confidence * 0.9,
                    reason="SIMILAR_SUGGEST_SAFE",
                )

        return PemTriggerResult(action="ABSTAIN", reason="NO_MATCH")

    def stats(self):
        counts = defaultdict(int)
        for mem in self.memories_by_id.values():
            counts[mem.status] += 1
        return {
            "total": len(self.memories_by_id),
            "shadow": counts[STATUS_SHADOW],
            "suggest": counts[STATUS_SUGGEST],
            "promote": counts[STATUS_PROMOTE],
            "disabled": counts[STATUS_DISABLED],
            "tombstones": len(self.tombstones),
        }
