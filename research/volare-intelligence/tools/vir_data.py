"""Privacy-conscious reader for Volare exported personal-input profiles.

The 60+ MiB source document is parsed one event at a time. Raw event dictionaries
are discarded immediately; normalized records remain in memory only for the
duration of an analysis run and are never written by this module.
"""

from __future__ import print_function

import json
import os
import re
from collections import Counter
from dataclasses import dataclass, field


SCHEMA_VERSION = "1.0"
CHUNK_SIZE = 64 * 1024


class StreamJsonReader(object):
    def __init__(self, handle):
        self.handle = handle
        self.decoder = json.JSONDecoder()
        self.buffer = ""
        self.pos = 0
        self.eof = False

    def _fill(self):
        if self.pos:
            self.buffer = self.buffer[self.pos:]
            self.pos = 0
        part = self.handle.read(CHUNK_SIZE)
        if not part:
            self.eof = True
            return
        self.buffer += part

    def _ensure(self):
        while self.pos >= len(self.buffer) and not self.eof:
            self._fill()

    def whitespace(self):
        while True:
            self._ensure()
            while self.pos < len(self.buffer) and self.buffer[self.pos].isspace():
                self.pos += 1
            if self.pos < len(self.buffer) or self.eof:
                return
            self._fill()

    def expect(self, character):
        self.whitespace()
        if self.pos >= len(self.buffer) or self.buffer[self.pos] != character:
            raise ValueError("Malformed JSON structure in profile export")
        self.pos += 1

    def value(self):
        self.whitespace()
        while True:
            try:
                result, end = self.decoder.raw_decode(self.buffer, self.pos)
                self.pos = end
                return result
            except ValueError:
                if self.eof:
                    raise
                old_size = len(self.buffer)
                self._fill()
                if self.eof and len(self.buffer) == old_size:
                    raise


def _iter_top_level_array(reader, wanted_key, metadata):
    reader.expect("{")
    first = True
    while True:
        reader.whitespace()
        if reader.pos < len(reader.buffer) and reader.buffer[reader.pos] == "}":
            reader.pos += 1
            raise ValueError("Profile has no top-level %s array" % wanted_key)
        if not first:
            reader.expect(",")
        key = reader.value()
        if not isinstance(key, str):
            raise ValueError("Malformed object key in profile export")
        reader.expect(":")
        if key == wanted_key:
            reader.expect("[")
            is_first = True
            while True:
                reader.whitespace()
                if reader.pos < len(reader.buffer) and reader.buffer[reader.pos] == "]":
                    reader.pos += 1
                    return
                if not is_first:
                    reader.expect(",")
                yield reader.value()
                is_first = False
        value = reader.value()
        if key in ("schema_version", "exported_at", "app", "profile_summary",
                   "evaluation_summary", "recording_session", "total_parts"):
            metadata[key] = value
        first = False


class ArchiveStream(object):
    """One-pass archive iterator. Metadata is available before the first event."""
    def __init__(self, path):
        self.path = path
        self.metadata = {}
        self.byte_size = os.path.getsize(path)

    def __iter__(self):
        with open(self.path, "r", encoding="utf-8") as handle:
            reader = StreamJsonReader(handle)
            for raw in _iter_top_level_array(reader, "events", self.metadata):
                yield raw


@dataclass
class Candidate:
    rank: int
    text: str
    learned: bool
    origin: str
    hint: str


@dataclass
class Event:
    index: int
    timestamp_ms: int
    code: str
    code_length: int
    layout: str
    candidates: list
    committed: str
    commit_type: str
    commit_success: bool
    input_state_type: str
    u5_status: str
    u5_decision: str
    u5_suggested: str
    u5_confidence: float
    u5_source: str
    truncated: bool
    total_candidates: int
    label_grade: str
    selected_candidate_index: int = None
    label_alignment: str = "not_candidate_selection"
    hint_transitions: list = field(default_factory=list)
    hint_stats: dict = field(default_factory=dict)
    has_touch_coordinates: bool = False
    has_explicit_exposure: bool = False
    has_context_window: bool = False

    @property
    def candidate_texts(self):
        return [candidate.text for candidate in self.candidates]

    @property
    def base_top1(self):
        return self.candidates[0].text if self.candidates else ""

    @property
    def target_rank(self):
        if self.selected_candidate_index is not None:
            for position, candidate in enumerate(self.candidates):
                if candidate.rank == self.selected_candidate_index and candidate.text == self.committed:
                    return position
            return None
        try:
            return self.candidate_texts.index(self.committed)
        except ValueError:
            return None


def load_flypy_mapping(kotlin_path):
    """Extract the authoritative built-in FLYPY mapping from Kotlin source.

    This deliberately refuses archive-induced mappings: the source DoublePinyinScheme
    remains the single authority for legal syllable-to-key encodings.
    """
    with open(kotlin_path, "r", encoding="utf-8") as handle:
        source = handle.read()
    start = source.index("val FLYPY = DoublePinyinScheme")
    end = source.index("/** 首道双拼", start)
    block = source[start:end]
    maps = re.findall(r"mapOf\((.*?)\)", block, re.S)
    if len(maps) < 3:
        raise ValueError("Could not parse FLYPY maps from DoublePinyinScheme.kt")
    initials = dict((key, value) for key, value in re.findall(r'"([^"]+)"\s+to\s+.(.).', maps[0]))
    finals = dict((key, value) for key, value in re.findall(r'"([^"]+)"\s+to\s+.(.).', maps[1]))
    zero = dict((key, value) for key, value in re.findall(r'"([^"]+)"\s+to\s+"([a-z]{2})"', maps[2]))
    plain_match = re.search(r'PLAIN_INITIALS\s*=\s*"([a-z]+)"', source)
    if not initials or not finals or not zero or not plain_match:
        raise ValueError("FLYPY mapping extraction returned incomplete source data")
    return {"initials": initials, "finals": finals, "zero": zero,
            "plain_initials": set(plain_match.group(1)), "special": ("zh", "ch", "sh")}


def flypy_code(syllable, mapping):
    if syllable in mapping["zero"]:
        return mapping["zero"][syllable]
    initial = next((part for part in mapping["special"] if syllable.startswith(part)), None)
    if initial is None and syllable and syllable[0] in mapping["plain_initials"]:
        initial = syllable[0]
    if initial is None:
        return None
    final_key = mapping["finals"].get(syllable[len(initial):])
    if final_key is None:
        return None
    first_key = mapping["initials"].get(initial) if len(initial) == 2 else initial[0]
    return first_key + final_key if first_key else None


QWERTY_ROWS = ("qwertyuiop", "asdfghjkl", "zxcvbnm")


def qwerty_neighbors():
    neighbors = dict((character, set()) for character in "abcdefghijklmnopqrstuvwxyz")
    for row_index, row in enumerate(QWERTY_ROWS):
        for column_index, character in enumerate(row):
            for row_delta in (-1, 0, 1):
                for column_delta in (-1, 0, 1):
                    if not (row_delta or column_delta):
                        continue
                    other_row = row_index + row_delta
                    other_column = column_index + column_delta
                    if 0 <= other_row < len(QWERTY_ROWS):
                        target = QWERTY_ROWS[other_row]
                        if 0 <= other_column < len(target):
                            neighbors[character].add(target[other_column])
    return neighbors


def _hint_transition(hint, mapping, neighbors):
    """Return engine-recode transition stats, never user-error labels."""
    result = set()
    stats = Counter()
    for token in (hint or "").split():
        if "=" not in token:
            continue
        stats["equals_tokens"] += 1
        typed, syllable = token.split("=", 1)
        canonical = flypy_code(syllable, mapping)
        if not typed or canonical is None:
            stats["unknown_syllable"] += 1
            continue
        if typed == canonical:
            stats["typed_equals_canonical"] += 1
            continue
        stats["genuine_deviation"] += 1
        if len(typed) != len(canonical):
            stats["length_change"] += 1
            continue
        differences = [(left, right) for left, right in zip(typed, canonical) if left != right]
        if len(differences) == 1:
            stats["single_substitution"] += 1
            typed_key, canonical_key = differences[0]
            if canonical_key in neighbors.get(typed_key, set()):
                stats["adjacent_substitution"] += 1
                result.add((typed_key, canonical_key))
            else:
                stats["nonadjacent_substitution"] += 1
        else:
            stats["multiple_substitution"] += 1
    return result, stats


def _contains_key(value, names):
    if isinstance(value, dict):
        for key, nested in value.items():
            normalized = str(key).lower().replace("-", "_")
            if normalized in names or _contains_key(nested, names):
                return True
    elif isinstance(value, list):
        return any(_contains_key(item, names) for item in value)
    return False


def normalize_event(raw, index, mapping, neighbors):
    input_info = raw.get("input") or {}
    commit = raw.get("commit") or {}
    input_state = raw.get("input_state") or {}
    u5 = raw.get("u5") or {}
    original = raw.get("original_candidates") or {}
    raw_candidates = original.get("items") or []
    candidates = []
    hint_transitions = set()
    hint_stats = Counter()
    for position, item in enumerate(raw_candidates):
        text = item.get("text")
        if not isinstance(text, str):
            continue
        hint = item.get("rime_correction_hint") or ""
        candidates.append(Candidate(
            rank=int(item.get("rank", position)), text=text,
            learned=bool(item.get("is_learned", False)),
            origin=str(item.get("origin") or ""), hint=hint))
        transitions, counts = _hint_transition(hint, mapping, neighbors)
        hint_transitions.update(transitions)
        hint_stats.update(counts)
    candidates.sort(key=lambda item: item.rank)
    committed = commit.get("committed_text") or ""
    commit_type = str(commit.get("commit_type") or "")
    state_type = str(input_state.get("type") or "")
    success = commit.get("commit_success") is True
    raw_selected_index = commit.get("selected_candidate_index")
    selected_index = raw_selected_index if type(raw_selected_index) is int else None
    is_candidate_commit = state_type == "FULL_COMMIT" and commit_type == "CANDIDATE_SELECTION" and success
    label_alignment = "not_candidate_selection"
    selected_item = None
    if is_candidate_commit:
        if selected_index is None:
            exact_matches = [item for item in candidates if item.text == committed]
            if exact_matches:
                label_alignment = "missing_index_exact_text_match"
            else:
                label_alignment = "missing_index_no_text_match"
        elif selected_index < 0 or selected_index >= len(raw_candidates):
            label_alignment = "selected_index_out_of_range"
        else:
            selected_item = raw_candidates[selected_index]
            selected_text = selected_item.get("text")
            if isinstance(selected_text, str) and selected_text == committed:
                label_alignment = "selected_index_exact_match"
            elif isinstance(selected_text, str) and selected_text.rstrip() == committed.rstrip():
                label_alignment = "selected_index_trailing_whitespace_only"
                # Commit paths may append an auto-space. The selected slot is the
                # authoritative label, so normalize to the candidate text used by
                # the ranking and evaluation code.
                committed = selected_text
            else:
                label_alignment = "selected_index_text_mismatch"
    target_present = bool(committed) and any(item.text == committed for item in candidates)
    if selected_index is not None:
        target_present = target_present and selected_item is not None and selected_item.get("text") == committed
    if state_type == "FULL_COMMIT" and commit_type == "CANDIDATE_SELECTION" and success and target_present:
        grade = "strong"
    elif state_type == "PARTIAL_COMMIT" or commit_type == "EXPANDED_CANDIDATE_SELECTION":
        grade = "medium"
    else:
        grade = "weak"
    confidence = u5.get("confidence")
    try:
        confidence = float(confidence) if confidence is not None else 0.0
    except (TypeError, ValueError):
        confidence = 0.0
    return Event(
        index=index,
        timestamp_ms=int(raw.get("recorded_at_ms") or 0),
        code=str(input_info.get("raw_code") or ""),
        code_length=int(input_info.get("code_length") or 0),
        layout=str(input_info.get("layout") or ""),
        candidates=candidates,
        committed=committed,
        commit_type=commit_type,
        commit_success=success,
        input_state_type=state_type,
        u5_status=str(u5.get("status") or ""),
        u5_decision=str(u5.get("decision") or ""),
        u5_suggested=str(u5.get("suggested_text") or ""),
        u5_confidence=confidence,
        u5_source=str(u5.get("candidate_source") or ""),
        truncated=bool(original.get("truncated", False)),
        total_candidates=int(original.get("total_count") or len(candidates)),
        label_grade=grade, selected_candidate_index=selected_index, label_alignment=label_alignment,
        hint_transitions=sorted(hint_transitions), hint_stats=dict(hint_stats),
        has_touch_coordinates=_contains_key(raw, {"touch_x", "touch_y", "normalized_x", "normalized_y",
                                                    "surface_norm_x", "surface_norm_y", "local_x", "local_y"}),
        has_explicit_exposure=_contains_key(raw, {"candidate_exposure", "visible_candidates", "shown_candidates",
                                                   "page_exposure", "visible_candidate_ranks"}),
        has_context_window=_contains_key(raw, {"context_window", "previous_context", "left_context",
                                                "preceding_text", "committed_context"}))


def load_archive(path, kotlin_scheme_path):
    mapping = load_flypy_mapping(kotlin_scheme_path)
    neighbors = qwerty_neighbors()
    stream = ArchiveStream(path)
    events = []
    for index, raw in enumerate(stream):
        if not isinstance(raw, dict):
            raise ValueError("An archive event is not an object")
        events.append(normalize_event(raw, index, mapping, neighbors))
    if str(stream.metadata.get("schema_version")) != SCHEMA_VERSION:
        raise ValueError("Expected schema %s; found %r" %
                         (SCHEMA_VERSION, stream.metadata.get("schema_version")))
    events.sort(key=lambda event: (event.timestamp_ms, event.index))
    return stream.metadata, events, mapping, neighbors, stream.byte_size


def archive_summary(events, metadata, byte_size):
    grades = Counter(event.label_grade for event in events)
    commit_types = Counter(event.commit_type for event in events)
    state_types = Counter(event.input_state_type for event in events)
    layout_counts = Counter(event.layout for event in events)
    label_alignment = Counter(event.label_alignment for event in events)
    candidate_count = sum(len(event.candidates) for event in events)
    hint_candidate_count = sum(1 for event in events for candidate in event.candidates if candidate.hint)
    adjacent_pairs = Counter(pair for event in events for pair in event.hint_transitions)
    hint_stats = Counter()
    for event in events:
        hint_stats.update(event.hint_stats)
    timestamps = [event.timestamp_ms for event in events if event.timestamp_ms]
    return {
        "schema_version": metadata.get("schema_version"),
        "exported_at": metadata.get("exported_at"),
        "bytes": byte_size,
        "event_count": len(events),
        "strong": grades["strong"], "medium": grades["medium"], "weak": grades["weak"],
        "label_alignment": dict(label_alignment),
        "commit_types": dict(commit_types), "input_state_types": dict(state_types),
        "layouts": dict(layout_counts), "candidate_items": candidate_count,
        "events_with_hint": sum(1 for event in events if any(c.hint for c in event.candidates)),
        "candidate_items_with_hint": hint_candidate_count,
        "events_with_coordinates": sum(1 for event in events if event.has_touch_coordinates),
        "events_with_explicit_exposure": sum(1 for event in events if event.has_explicit_exposure),
        "events_with_context_window": sum(1 for event in events if event.has_context_window),
        "truncated_events": sum(1 for event in events if event.truncated),
        "hint_adjacent_transitions": sum(adjacent_pairs.values()),
        "hint_transition_directions": len(adjacent_pairs),
        "hint_stats": dict(hint_stats),
        "time_start_ms": min(timestamps) if timestamps else None,
        "time_end_ms": max(timestamps) if timestamps else None,
    }


def get_profile_path(repo_root):
    workspace = os.path.dirname(repo_root.rstrip(os.sep))
    return os.path.join(workspace, "volare_input_profile", "volare_input_profile_20261213.json")
