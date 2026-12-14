#include "xiaohe_lattice_v2_shadow.h"

#include <algorithm>
#include <array>
#include <chrono>
#include <cmath>
#include <cstring>
#include <string_view>
#include <unordered_map>
#include <unordered_set>

namespace volare {

const char* ShuangpinEditTypeName(ShuangpinEditType type) {
    switch (type) {
        case ShuangpinEditType::EXACT_MATCH: return "EXACT_MATCH";
        case ShuangpinEditType::FUZZY_PINYIN: return "FUZZY_PINYIN";
        case ShuangpinEditType::OMIT_INITIAL_KEY: return "OMIT_INITIAL_KEY";
        case ShuangpinEditType::OMIT_FINAL_KEY: return "OMIT_FINAL_KEY";
        case ShuangpinEditType::DUPLICATE_KEY: return "DUPLICATE_KEY";
        case ShuangpinEditType::NEIGHBOR_SUBSTITUTION: return "NEIGHBOR_SUBSTITUTION";
        case ShuangpinEditType::INTRA_SYLLABLE_SWAP: return "INTRA_SYLLABLE_SWAP";
        case ShuangpinEditType::CROSS_SYLLABLE_SWAP: return "CROSS_SYLLABLE_SWAP";
        case ShuangpinEditType::MULTI_SYLLABLE_OMISSION: return "MULTI_SYLLABLE_OMISSION";
        case ShuangpinEditType::COMBINED_EDIT_PATH: return "COMBINED_EDIT_PATH";
        default: return "UNKNOWN";
    }
}

namespace {

constexpr double kNegInfV2 = -1e18;
// 48 observed keys plus omissions can decode to more than 24 syllables.
constexpr size_t kMaxInlinePairs = 32;
constexpr size_t kPathKeyWords = (kMaxInlinePairs * 10 + 63) / 64;
constexpr size_t kMaxObservedKeys = 64;
constexpr size_t kMaxInlineSteps = 6;

// Empirical corpus-frequency order from rime_ice (8105 + base.dict.yaml).
constexpr const char* kEmpiricalInitialsOrder = "ydujxhlvbgwmztnqikfrspcaeo";
constexpr const char* kEmpiricalFinalsOrder = "ieuoacdjvmzfkhwsgrlnbxqpty";

inline int CharIdx(char c) {
    if (c >= 'a' && c <= 'z') return c - 'a';
    if (c >= 'A' && c <= 'Z') return c - 'A';
    return -1;
}

inline int64_t MicrosSince(const std::chrono::steady_clock::time_point& t0) {
    return std::chrono::duration_cast<std::chrono::microseconds>(
        std::chrono::steady_clock::now() - t0).count();
}

bool ContainsAsciiAlpha(const std::string& s) {
    for (unsigned char c : s) {
        if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) return true;
    }
    return false;
}

bool ContainsUpperAscii(const std::string& s) {
    for (unsigned char c : s) {
        if (c >= 'A' && c <= 'Z') return true;
    }
    return false;
}

struct CompactPair {
    char first = 0;
    char second = 0;
};

struct CompactEditStep {
    ShuangpinEditType type = ShuangpinEditType::EXACT_MATCH;
    uint16_t input_pos = 0;
    uint8_t from_len = 0;
    uint8_t to_len = 0;
    char from_keys[5] = {};
    char to_code[6] = {};
    double step_cost = 0.0;
};

// Collision-free structural equality across every inline pair, including bit-word boundaries.
struct PathDedupKey {
    std::array<uint64_t, kPathKeyWords> w{};
    uint16_t pos = 0;
    uint8_t num_pairs = 0;
    bool operator==(const PathDedupKey& o) const noexcept {
        return pos == o.pos && num_pairs == o.num_pairs && w == o.w;
    }
};
struct PathDedupKeyHash {
    size_t operator()(const PathDedupKey& k) const noexcept {
        uint64_t h = (static_cast<uint64_t>(k.pos) << 8) | k.num_pairs;
        const size_t used_words = std::min(kPathKeyWords,
            (static_cast<size_t>(k.num_pairs) * 10u + 63u) / 64u);
        for (size_t i = 0; i < used_words; ++i) {
            uint64_t v = k.w[i];
            v = (v ^ (v >> 30)) * 0xbf58476d1ce4e5b9ULL;
            v = (v ^ (v >> 27)) * 0x94d049bb133111ebULL;
            h ^= (v ^ (v >> 31)) + 0x9e3779b97f4a7c15ULL + (h << 6) + (h >> 2);
        }
        return static_cast<size_t>(h);
    }
};

// A decode reuses this storage for each beam bucket. Full key equality keeps
// structural deduplication exact while avoiding one heap node per visited path.
class PathDedupSet {
public:
    void Reset(size_t max_entries) {
        size_t capacity = 16;
        while (capacity < max_entries * 2) capacity *= 2;
        if (slots_.size() < capacity) {
            slots_.assign(capacity, Slot{});
            generation_ = 1;
        } else if (++generation_ == 0) {
            for (auto& slot : slots_) slot.generation = 0;
            generation_ = 1;
        }
    }

    bool Insert(const PathDedupKey& key) {
        const size_t mask = slots_.size() - 1;
        size_t pos = PathDedupKeyHash{}(key) & mask;
        for (;;) {
            auto& slot = slots_[pos];
            if (slot.generation != generation_) {
                slot.key = key;
                slot.generation = generation_;
                return true;
            }
            if (slot.key == key) return false;
            pos = (pos + 1) & mask;
        }
    }

private:
    struct Slot {
        PathDedupKey key;
        uint32_t generation = 0;
    };
    std::vector<Slot> slots_;
    uint32_t generation_ = 0;
};

struct V2PathState {
    CompactPair pairs[kMaxInlinePairs] = {};
    CompactEditStep steps[kMaxInlineSteps] = {};
    PathDedupKey dedup_key;
    uint8_t num_pairs = 0;
    uint8_t num_steps = 0;
    uint8_t edit_count = 0;
    uint8_t omission_count = 0;
    uint8_t consecutive_deletes = 0;
    bool is_incomplete_tail = false;
    double acoustic_score = 0.0;
    double edit_cost = 0.0;
    double exact_bonus = 0.0;
    double lex_prior = 0.0; // Used ONLY to guide beam pruning away from non-word junk pairs

    size_t pos() const noexcept { return dedup_key.pos; }
    void SetPos(size_t p) noexcept { dedup_key.pos = static_cast<uint16_t>(p); }

    double PathPriority() const noexcept {
        return acoustic_score - edit_cost + exact_bonus + lex_prior;
    }

    bool AppendPair(char c1, char c2, double pair_prior) noexcept {
        if (num_pairs >= kMaxInlinePairs) return false;
        const int i1 = c1 - 'a';
        const int i2 = c2 - 'a';
        if (i1 < 0 || i1 >= 26 || i2 < 0 || i2 >= 26) return false;
        const uint32_t code10 = static_cast<uint32_t>(i1) | (static_cast<uint32_t>(i2) << 5);
        const size_t bit = static_cast<size_t>(num_pairs) * 10u;
        const size_t idx = bit >> 6;
        const size_t shift = bit & 63u;
        dedup_key.w[idx] |= (static_cast<uint64_t>(code10) << shift);
        if (shift > 54u && idx + 1u < kPathKeyWords) {
            dedup_key.w[idx + 1u] |= (static_cast<uint64_t>(code10) >> (64u - shift));
        }
        pairs[num_pairs] = {c1, c2};
        num_pairs++;
        dedup_key.num_pairs = num_pairs;
        lex_prior += pair_prior;
        return true;
    }

    void AddStep1(ShuangpinEditType type, uint16_t p, char f0, double cost) noexcept {
        if (num_steps >= kMaxInlineSteps) return;
        CompactEditStep& s = steps[num_steps++];
        s.type = type;
        s.input_pos = p;
        s.from_keys[0] = f0;
        s.from_len = 1;
        s.to_len = 0;
        s.step_cost = cost;
    }

    void AddStep1To2(ShuangpinEditType type, uint16_t p, char f0, char t0, char t1, double cost) noexcept {
        if (num_steps >= kMaxInlineSteps) return;
        CompactEditStep& s = steps[num_steps++];
        s.type = type;
        s.input_pos = p;
        s.from_keys[0] = f0;
        s.from_len = 1;
        s.to_code[0] = t0;
        s.to_code[1] = t1;
        s.to_len = 2;
        s.step_cost = cost;
    }

    void AddStep2To2(ShuangpinEditType type, uint16_t p, char f0, char f1, char t0, char t1, double cost) noexcept {
        if (num_steps >= kMaxInlineSteps) return;
        CompactEditStep& s = steps[num_steps++];
        s.type = type;
        s.input_pos = p;
        s.from_keys[0] = f0;
        s.from_keys[1] = f1;
        s.from_len = 2;
        s.to_code[0] = t0;
        s.to_code[1] = t1;
        s.to_len = 2;
        s.step_cost = cost;
    }

    void AddStep3To2(ShuangpinEditType type, uint16_t p, char f0, char f1, char f2, char t0, char t1, double cost) noexcept {
        if (num_steps >= kMaxInlineSteps) return;
        CompactEditStep& s = steps[num_steps++];
        s.type = type;
        s.input_pos = p;
        s.from_keys[0] = f0;
        s.from_keys[1] = f1;
        s.from_keys[2] = f2;
        s.from_len = 3;
        s.to_code[0] = t0;
        s.to_code[1] = t1;
        s.to_len = 2;
        s.step_cost = cost;
    }

    void AddStepCrossSwap(uint16_t p, char f0, char f1, char f2, char f3,
                          char t0, char t1, char t2, char t3, double cost) noexcept {
        if (num_steps >= kMaxInlineSteps) return;
        CompactEditStep& s = steps[num_steps++];
        s.type = ShuangpinEditType::CROSS_SYLLABLE_SWAP;
        s.input_pos = p;
        s.from_keys[0] = f0;
        s.from_keys[1] = f1;
        s.from_keys[2] = f2;
        s.from_keys[3] = f3;
        s.from_len = 4;
        s.to_code[0] = t0;
        s.to_code[1] = t1;
        s.to_code[2] = ' ';
        s.to_code[3] = t2;
        s.to_code[4] = t3;
        s.to_len = 5;
        s.step_cost = cost;
    }
};

std::vector<std::pair<char, double>> ComputeEffectiveKeyProbs(
    const XiaoheLatticeDecoder& helper,
    const TouchKeyObs& obs
) {
    if (!obs.key_log_probs.empty()) {
        // JNI diagnostics are external input. Keep one finite, non-positive score
        // per lowercase key so NaN/Inf and duplicate keys cannot poison beam order.
        std::vector<std::pair<char, double>> clean;
        for (const auto& kv : obs.key_log_probs) {
            if (CharIdx(kv.first) < 0 || !std::isfinite(kv.second)) continue;
            const char key = static_cast<char>('a' + CharIdx(kv.first));
            const double score = std::min(0.0, kv.second);
            auto it = std::find_if(clean.begin(), clean.end(), [&](const auto& row) {
                return row.first == key;
            });
            if (it == clean.end()) clean.push_back({key, score});
            else it->second = std::max(it->second, score);
        }
        if (!clean.empty()) {
            std::sort(clean.begin(), clean.end(), [](const auto& a, const auto& b) {
                return a.second != b.second ? a.second > b.second : a.first < b.first;
            });
            return clean;
        }
    }
    std::vector<std::pair<char, double>> out;
    if (CharIdx(obs.typed) < 0) return out;
    out.push_back({obs.typed, 0.0});
    constexpr double kInvTwoSigmaSq = 1.0 / (2.0 * 0.65 * 0.65);
    for (char c = 'a'; c <= 'z'; ++c) {
        if (c == obs.typed) continue;
        double d = helper.KeyDistance(obs.typed, c);
        if (d <= 1.35) {
            out.push_back({c, -d * d * kInvTwoSigmaSq});
        }
    }
    std::sort(out.begin() + 1, out.end(), [](const auto& a, const auto& b) {
        return a.second > b.second;
    });
    if (out.size() > 5) out.resize(5);
    return out;
}

bool FuzzyInitialMatch(char a, char b, uint32_t flags) {
    if (a == b || flags == kFuzzyNone) return false;
    auto eq = [&](char x, char y) { return (a == x && b == y) || (a == y && b == x); };
    return ((flags & kFuzzyZZh) && eq('z', 'v')) ||
           ((flags & kFuzzyCCh) && eq('c', 'i')) ||
           ((flags & kFuzzySSh) && eq('s', 'u')) ||
           ((flags & kFuzzyNL) && eq('n', 'l')) ||
           ((flags & kFuzzyFH) && eq('f', 'h')) ||
           ((flags & kFuzzyRL) && eq('r', 'l'));
}

bool FuzzyFinalMatch(char a, char b, uint32_t flags) {
    if (a == b || flags == kFuzzyNone) return false;
    auto eq = [&](char x, char y) { return (a == x && b == y) || (a == y && b == x); };
    return ((flags & kFuzzyInIng) && eq('b', 'k')) ||
           ((flags & kFuzzyEnEng) && eq('f', 'g')) ||
           ((flags & kFuzzyAnAng) && eq('j', 'h')) ||
           ((flags & kFuzzyIanIang) && eq('m', 'l')) ||
           ((flags & kFuzzyUanUang) && eq('r', 'l'));
}

ShuangpinEditType ClassifyPrimaryEditType(const V2PathState& st) {
    if (st.num_steps == 0) return ShuangpinEditType::EXACT_MATCH;
    int real_edits = 0;
    int omissions = 0;
    ShuangpinEditType last_real = ShuangpinEditType::EXACT_MATCH;
    for (uint8_t i = 0; i < st.num_steps; ++i) {
        const ShuangpinEditType tp = st.steps[i].type;
        if (tp == ShuangpinEditType::OMIT_INITIAL_KEY || tp == ShuangpinEditType::OMIT_FINAL_KEY) {
            omissions++;
        }
        if (tp != ShuangpinEditType::EXACT_MATCH) {
            real_edits++;
            last_real = tp;
        }
    }
    if (real_edits == 0) return ShuangpinEditType::EXACT_MATCH;
    if (real_edits == 1) return last_real;
    if (omissions >= 2 && omissions == real_edits) {
        return ShuangpinEditType::MULTI_SYLLABLE_OMISSION;
    }
    return ShuangpinEditType::COMBINED_EDIT_PATH;
}

std::vector<ShadowEditStep> MaterializeEditSteps(const V2PathState& st) {
    std::vector<ShadowEditStep> out;
    out.reserve(st.num_steps);
    for (uint8_t i = 0; i < st.num_steps; ++i) {
        const auto& cs = st.steps[i];
        ShadowEditStep step;
        step.type = cs.type;
        step.input_pos = cs.input_pos;
        step.from_keys.assign(cs.from_keys, cs.from_len);
        step.to_code.assign(cs.to_code, cs.to_len);
        step.step_cost = cs.step_cost;
        out.push_back(std::move(step));
    }
    return out;
}

std::string FormatEditTrace(const V2PathState& st) {
    if (st.num_steps == 0) return "exact";
    std::string out;
    out.reserve(st.num_steps * 28);
    for (uint8_t i = 0; i < st.num_steps; ++i) {
        if (i > 0) out.push_back(',');
        const auto& cs = st.steps[i];
        out += ShuangpinEditTypeName(cs.type);
        out.push_back(':');
        out.append(cs.from_keys, cs.from_len);
        out += "->";
        out.append(cs.to_code, cs.to_len);
    }
    return out;
}

struct DPSegmentState {
    double lm_score = kNegInfV2;
    std::string text;
    std::string pinyin;
    int word_count = 0;
    int single_chars = 0;
    int32_t last_h2 = T9NgramModel::kUnseen;
    int32_t last_h1 = T9NgramModel::kUnseen;
    WordScoreComponents agg_score;
};

}  // namespace

class XiaoheIncrementalCache {
public:
    uint64_t word_source_version = 0;
    uint64_t model_instance = 0;
    uint32_t fuzzy_flags = 0;
    std::string left_context;
    LatticeV2Config config;
    ScoreCalibrationConfig score_config;
    std::vector<TouchKeyObs> observations;
    std::vector<CompactPair> pairs;
    std::vector<std::vector<DPSegmentState>> dp;
};

namespace {

bool SameConfig(const LatticeV2Config& a, const LatticeV2Config& b) {
    return a.beam_width == b.beam_width &&
           a.max_path_candidates == b.max_path_candidates &&
           a.max_results == b.max_results &&
           a.max_edits == b.max_edits &&
           a.max_edits_long == b.max_edits_long &&
           a.max_omissions == b.max_omissions &&
           a.max_consecutive_deletes == b.max_consecutive_deletes &&
           a.word_candidates_per_span == b.word_candidates_per_span &&
           a.max_word_span_syllables == b.max_word_span_syllables &&
           a.budget_micros == b.budget_micros &&
           a.enabled_structural_mask == b.enabled_structural_mask &&
           a.touch_weight == b.touch_weight &&
           a.exact_pair_bonus == b.exact_pair_bonus &&
           a.sub_initial_cost == b.sub_initial_cost &&
           a.sub_final_cost == b.sub_final_cost &&
           a.fuzzy_cost == b.fuzzy_cost &&
           a.swap_intra_cost == b.swap_intra_cost &&
           a.swap_cross_cost == b.swap_cross_cost &&
           a.duplicate_key_cost == b.duplicate_key_cost &&
           a.stray_extra_key_cost == b.stray_extra_key_cost &&
           a.omit_initial_cost == b.omit_initial_cost &&
           a.omit_final_cost == b.omit_final_cost &&
           a.incomplete_tail_cost == b.incomplete_tail_cost &&
           a.overlap_swap_discount == b.overlap_swap_discount &&
           a.rapid_iki_swap_discount == b.rapid_iki_swap_discount &&
           a.rapid_bounce_extra_discount == b.rapid_bounce_extra_discount &&
           a.high_drift_sub_discount == b.high_drift_sub_discount &&
           a.rapid_iki_threshold_ms == b.rapid_iki_threshold_ms &&
           a.bounce_iki_threshold_ms == b.bounce_iki_threshold_ms &&
           a.lm_weight == b.lm_weight &&
           a.word_boundary_penalty == b.word_boundary_penalty &&
           a.multi_char_cohesion_bonus == b.multi_char_cohesion_bonus &&
           a.unknown_syllable_penalty == b.unknown_syllable_penalty &&
           a.exact_override_base_margin == b.exact_override_base_margin &&
           a.exact_override_per_edit_margin == b.exact_override_per_edit_margin &&
           a.fragmented_exact_override_margin == b.fragmented_exact_override_margin;
}

bool SameConfig(const ScoreCalibrationConfig& a, const ScoreCalibrationConfig& b) {
    return a.rime_static_log_z == b.rime_static_log_z &&
           a.rime_static_min_lp == b.rime_static_min_lp &&
           a.rime_static_max_lp == b.rime_static_max_lp &&
           a.weightless_entry_lp == b.weightless_entry_lp &&
           a.cell_pack_intercept == b.cell_pack_intercept &&
           a.cell_pack_slope == b.cell_pack_slope &&
           a.cell_pack_min_lp == b.cell_pack_min_lp &&
           a.cell_pack_max_lp == b.cell_pack_max_lp &&
           a.userdb_base_shift == b.userdb_base_shift &&
           a.userdb_base_min_lp == b.userdb_base_min_lp &&
           a.userdb_base_max_lp == b.userdb_base_max_lp &&
           a.userdb_log_commit_scale == b.userdb_log_commit_scale &&
           a.userdb_commit_cap == b.userdb_commit_cap &&
           a.userdb_final_min_lp == b.userdb_final_min_lp &&
           a.userdb_final_max_lp == b.userdb_final_max_lp &&
           a.oov_per_syllable_lp == b.oov_per_syllable_lp &&
           a.ngram_unigram_alpha == b.ngram_unigram_alpha &&
           a.ngram_bigram_weight == b.ngram_bigram_weight &&
           a.ngram_trigram_weight == b.ngram_trigram_weight &&
           a.ngram_delta_min == b.ngram_delta_min &&
           a.ngram_delta_max == b.ngram_delta_max &&
           a.ngram_tri_delta_min == b.ngram_tri_delta_min;
}
bool SameObservation(const TouchKeyObs& a, const TouchKeyObs& b) {
    return a.typed == b.typed && a.key_log_probs == b.key_log_probs &&
           a.iki_ms == b.iki_ms && a.overlapped == b.overlapped && a.drift_norm == b.drift_norm;
}

struct DPPathOutcome {
    DPSegmentState best;
    bool valid = false;
};

struct ProjectionSpanCache {
    std::unordered_map<std::string, const std::vector<WordEntryProjection>*> ptrs;
    std::unordered_map<std::string, std::vector<WordEntryProjection>> owned;

    const std::vector<WordEntryProjection>* Lookup(
        const XiaoheWordSource& word_source,
        const std::string& py_span,
        int64_t& lookup_us,
        int& lookup_count
    ) {
        auto it = ptrs.find(py_span);
        if (it != ptrs.end()) return it->second;
        const auto lu_t0 = std::chrono::steady_clock::now();
        const std::vector<WordEntryProjection>* ref = word_source.LookupProjectedRef(py_span);
        if (ref != nullptr) {
            lookup_us += MicrosSince(lu_t0);
            lookup_count++;
            ptrs.emplace(py_span, ref);
            return ref;
        }
        auto rows = word_source.LookupProjected(py_span, 6);
        lookup_us += MicrosSince(lu_t0);
        lookup_count++;
        auto& stored = owned.emplace(py_span, std::move(rows)).first->second;
        ptrs.emplace(py_span, &stored);
        return &stored;
    }
};

struct NgramMemoVal {
    bool ngram_model_ready = false;
    bool ngram_features_evaluated = false;
    bool ngram_in_vocab = false;
    bool ngram_bigram_hit = false;
    bool ngram_trigram_hit = false;
    double unigram = 0.0;
    double bigram = 0.0;
    double trigram = 0.0;
    int32_t next_h2 = T9NgramModel::kUnseen;
    int32_t next_h1 = T9NgramModel::kUnseen;
};

// Bounded flat open-addressed integer-keyed transition cache (zero heap node allocations,
// zero std::string_view hashing). Lives strictly for a single DecodeShadow() invocation.
struct NgramTransitionCache {
    static constexpr size_t kCap = 2048;
    static constexpr size_t kMask = kCap - 1;
    struct Slot {
        uint64_t hi = 0;
        uint64_t lo = 0;
        bool used = false;
        NgramMemoVal val;
    };
    std::vector<Slot> slots;

    explicit NgramTransitionCache(bool enabled) : slots(enabled ? kCap : 0) {}

    static inline uint64_t Mix(uint64_t x) noexcept {
        x = (x ^ (x >> 30)) * 0xbf58476d1ce4e5b9ULL;
        x = (x ^ (x >> 27)) * 0x94d049bb133111ebULL;
        return x ^ (x >> 31);
    }

    static bool MakeKey(
        int32_t h2,
        int32_t h1,
        bool bos,
        const WordEntryProjection& proj,
        uint64_t* out_hi,
        uint64_t* out_lo
    ) noexcept {
        if (proj.ngram_parts_count == 0 || proj.ngram_parts_count > 2) return false;
        const int32_t p0 = proj.ngram_parts[0];
        const int32_t p1 = (proj.ngram_parts_count == 2) ? proj.ngram_parts[1] : T9NgramModel::kUnseen;
        if (p0 < -1 || p0 >= (1 << 24) || p1 < -1 || p1 >= (1 << 24)) return false;
        *out_hi = (static_cast<uint64_t>(static_cast<uint32_t>(h2)) << 32) |
                  static_cast<uint64_t>(static_cast<uint32_t>(h1));
        *out_lo = (proj.ngram_in_vocab ? 1ULL : 0ULL) |
                  ((bos ? 1ULL : 0ULL) << 1) |
                  (static_cast<uint64_t>(proj.ngram_parts_count) << 2) |
                  (static_cast<uint64_t>(static_cast<uint32_t>(p0 + 1)) << 6) |
                  (static_cast<uint64_t>(static_cast<uint32_t>(p1 + 1)) << 32);
        return true;
    }

    const NgramMemoVal* Find(uint64_t hi, uint64_t lo) const noexcept {
        size_t idx = static_cast<size_t>(Mix(hi ^ Mix(lo))) & kMask;
        for (size_t probe = 0; probe < 16; ++probe) {
            const Slot& s = slots[idx];
            if (!s.used) return nullptr;
            if (s.hi == hi && s.lo == lo) return &s.val;
            idx = (idx + 1) & kMask;
        }
        return nullptr;
    }

    void Insert(uint64_t hi, uint64_t lo, const NgramMemoVal& v) noexcept {
        size_t idx = static_cast<size_t>(Mix(hi ^ Mix(lo))) & kMask;
        for (size_t probe = 0; probe < 16; ++probe) {
            Slot& s = slots[idx];
            if (!s.used || (s.hi == hi && s.lo == lo)) {
                s.hi = hi;
                s.lo = lo;
                s.used = true;
                s.val = v;
                return;
            }
            idx = (idx + 1) & kMask;
        }
    }
};

DPPathOutcome ScorePathV2(
    const V2PathState& path,
    const XiaoheLatticeDecoder& helper,
    const XiaoheWordSource& word_source,
    ProjectionSpanCache& span_cache,
    NgramTransitionCache& ngram_cache,
    const std::shared_ptr<const T9NgramModel>& ngram_model,
    T9NgramModel::LoadState ngram_state,
    int32_t init_h2,
    int32_t init_h1,
    bool init_sentence_start,
    const LatticeV2Config& cfg,
    const ScoreCalibrationConfig& score_cfg,
    ShadowPerfBreakdown& perf,
    int& word_source_lookups,
    const XiaoheIncrementalCache* previous,
    XiaoheIncrementalCache* next,
    size_t unchanged_keys,
    ShadowDecodeOutputV2& output,
    const std::chrono::steady_clock::time_point& decode_start,
    const std::atomic<uint64_t>* preempt_seq,
    uint64_t expected_preempt_seq
) {
    DPPathOutcome outcome;
    const size_t n = path.num_pairs;
    if (n == 0 || n > kMaxInlinePairs) return outcome;

    const std::vector<std::string>* readings[kMaxInlinePairs] = {};
    for (size_t i = 0; i < n; ++i) {
        const auto& r = helper.SyllablesForPair(path.pairs[i].first, path.pairs[i].second);
        if (r.empty()) return outcome;
        readings[i] = &r;
    }

    std::vector<std::vector<DPSegmentState>> dp(n + 1);
    DPSegmentState start_st;
    start_st.lm_score = 0.0;
    start_st.last_h2 = init_h2;
    start_st.last_h1 = init_h1;
    start_st.agg_score.ngram_model_ready = (ngram_model != nullptr && ngram_state == T9NgramModel::LoadState::kReady);
    dp[0].push_back(std::move(start_st));

    size_t retained = 0;
    if (previous && !previous->dp.empty()) {
        const size_t limit = std::min({n, previous->pairs.size(), unchanged_keys / 2});
        while (retained < limit && path.pairs[retained].first == previous->pairs[retained].first &&
               path.pairs[retained].second == previous->pairs[retained].second) ++retained;
        retained = std::min(retained, previous->dp.size() - 1);
        for (size_t i = 0; i <= retained; ++i) dp[i] = previous->dp[i];
    }
    output.incremental_reused_positions = std::max(output.incremental_reused_positions, static_cast<int>(retained));

    std::string enum_buf;
    enum_buf.reserve(48);
    auto enumerate_span = [&](size_t start, size_t end, auto&& cb) {
        enum_buf.clear();
        auto rec = [&](auto&& self, size_t idx) -> void {
            if (idx == end) {
                cb(enum_buf);
                return;
            }
            const size_t prev_len = enum_buf.size();
            for (const auto& r : *readings[idx]) {
                if (idx > start) enum_buf.push_back(' ');
                enum_buf.append(r);
                self(self, idx + 1);
                enum_buf.resize(prev_len);
            }
        };
        rec(rec, start);
    };

    const auto score_t0 = std::chrono::steady_clock::now();
    const int64_t ws_us_before = perf.word_source_lookup_us;
    int64_t ng_us_path = 0;

    const bool ng_ready = (ngram_model != nullptr && ngram_state == T9NgramModel::LoadState::kReady);
    const bool ng_scoring = ng_ready && XiaoheScoreCalibrator::HasNgramRankingContribution(score_cfg);
    const size_t max_span = static_cast<size_t>(std::max(1, cfg.max_word_span_syllables));
    // Revisit outgoing spans crossing the retained boundary. Prefix DP states themselves
    // remain final, but an old word start may extend into newly typed syllables.
    const size_t restart = retained >= max_span ? retained - max_span + 1 : 0;
    for (size_t i = restart; i < n; ++i) {
        if ((preempt_seq && preempt_seq->load(std::memory_order_relaxed) != expected_preempt_seq) ||
            (cfg.budget_micros > 0 && MicrosSince(decode_start) >= cfg.budget_micros)) {
            output.preempted = preempt_seq && preempt_seq->load(std::memory_order_relaxed) != expected_preempt_seq;
            output.budget_exceeded = true;
            return outcome;
        }
        if (dp[i].empty()) continue;
        if (next) output.incremental_recomputed_positions++;

        const size_t span_lim = std::min<size_t>(max_span, n - i);
        for (size_t len = 1; len <= span_lim; ++len) {
            if (i + len <= retained) continue;
            enumerate_span(i, i + len, [&](const std::string& py_span) {
                const auto* proj_ptr = span_cache.Lookup(
                    word_source, py_span, perf.word_source_lookup_us, word_source_lookups);
                if (!proj_ptr || proj_ptr->empty()) return;
                const auto& projections = *proj_ptr;

                const size_t top_k = std::min<size_t>(static_cast<size_t>(std::max(1, cfg.word_candidates_per_span)), projections.size());
                auto& dst = dp[i + len];
                const bool seg_bos = (i == 0) && init_sentence_start;
                const double boundary = (i == 0) ? 0.0 : -cfg.word_boundary_penalty;
                const double cohesion = (len >= 2)
                    ? (cfg.multi_char_cohesion_bonus * static_cast<double>(len - 1))
                    : 0.0;

                for (const auto& prev_st : dp[i]) {
                    for (size_t k = 0; k < top_k; ++k) {
                        const auto& proj = projections[k];

                        WordScoreComponents wsc;
                        wsc.source = proj.source;
                        wsc.calibration_status = XiaoheScoreCalibrator::DefaultStatusForSource(proj.source);
                        wsc.raw_rime_weight = proj.raw_weight;
                        wsc.calibrated_lexicon_score = proj.decoder_log_prob;
                        wsc.userdb_commit_count = proj.commit_count;
                        wsc.word_cohesion_bonus = cohesion;

                        int32_t next_h2 = prev_st.last_h1;
                        int32_t next_h1 = T9NgramModel::kUnseen;
                        if (ng_scoring) {
                            XiaoheScoreCalibrator::EnsureProjectionNgramIds(*ngram_model, proj);
                            uint64_t n_hi = 0, n_lo = 0;
                            const bool cacheable = NgramTransitionCache::MakeKey(
                                prev_st.last_h2, prev_st.last_h1, seg_bos, proj, &n_hi, &n_lo);
                            const NgramMemoVal* cached = cacheable ? ngram_cache.Find(n_hi, n_lo) : nullptr;
                            if (cached == nullptr) {
                                const auto ng_t0 = std::chrono::steady_clock::now();
                                XiaoheScoreCalibrator::EvaluateProjectionNgram(
                                    ngram_model,
                                    ngram_state,
                                    prev_st.last_h2,
                                    prev_st.last_h1,
                                    seg_bos,
                                    proj,
                                    &wsc,
                                    &next_h2,
                                    &next_h1
                                );
                                ng_us_path += MicrosSince(ng_t0);
                                if (cacheable) {
                                    NgramMemoVal val;
                                    val.ngram_model_ready = wsc.ngram_model_ready;
                                    val.ngram_features_evaluated = wsc.ngram_features_evaluated;
                                    val.ngram_in_vocab = wsc.ngram_in_vocab;
                                    val.ngram_bigram_hit = wsc.ngram_bigram_hit;
                                    val.ngram_trigram_hit = wsc.ngram_trigram_hit;
                                    val.unigram = wsc.ngram_unigram_score;
                                    val.bigram = wsc.ngram_bigram_score;
                                    val.trigram = wsc.ngram_trigram_score;
                                    val.next_h2 = next_h2;
                                    val.next_h1 = next_h1;
                                    ngram_cache.Insert(n_hi, n_lo, val);
                                }
                            } else {
                                wsc.ngram_model_ready = cached->ngram_model_ready;
                                wsc.ngram_features_evaluated = cached->ngram_features_evaluated;
                                wsc.ngram_in_vocab = cached->ngram_in_vocab;
                                wsc.ngram_bigram_hit = cached->ngram_bigram_hit;
                                wsc.ngram_trigram_hit = cached->ngram_trigram_hit;
                                wsc.ngram_unigram_score = cached->unigram;
                                wsc.ngram_bigram_score = cached->bigram;
                                wsc.ngram_trigram_score = cached->trigram;
                                next_h2 = cached->next_h2;
                                next_h1 = cached->next_h1;
                            }
                        } else {
                            // Availability drives the suggestion safety gate. Neutral
                            // weights leave query-only diagnostics explicitly unset.
                            wsc.ngram_model_ready = ng_ready;
                        }

                        const double step_lm = cfg.lm_weight * XiaoheScoreCalibrator::CombineWordLmScore(wsc, score_cfg) + boundary;
                        const double cand_score = prev_st.lm_score + step_lm;

                        // Fast zero-allocation match & lower-bound prune against top-2 slots
                        const size_t cand_text_len = prev_st.text.size() + proj.text.size();
                        int match_idx = -1;
                        for (size_t di = 0; di < dst.size(); ++di) {
                            const auto& ex_t = dst[di].text;
                            if (ex_t.size() == cand_text_len &&
                                ex_t.compare(0, prev_st.text.size(), prev_st.text) == 0 &&
                                ex_t.compare(prev_st.text.size(), proj.text.size(), proj.text) == 0) {
                                match_idx = static_cast<int>(di);
                                break;
                            }
                        }
                        if (match_idx >= 0) {
                            if (cand_score <= dst[match_idx].lm_score) continue;
                        } else if (dst.size() >= 2 && cand_score <= dst[1].lm_score) {
                            continue;
                        }

                        DPSegmentState next_st;
                        next_st.lm_score = cand_score;
                        next_st.text.reserve(cand_text_len);
                        next_st.text.append(prev_st.text);
                        next_st.text.append(proj.text);
                        if (prev_st.pinyin.empty()) {
                            next_st.pinyin = py_span;
                        } else {
                            next_st.pinyin.reserve(prev_st.pinyin.size() + 1 + py_span.size());
                            next_st.pinyin.append(prev_st.pinyin);
                            next_st.pinyin.push_back(' ');
                            next_st.pinyin.append(py_span);
                        }
                        next_st.word_count = prev_st.word_count + 1;
                        next_st.single_chars = prev_st.single_chars + (len == 1 ? 1 : 0);
                        next_st.last_h2 = next_h2;
                        next_st.last_h1 = next_h1;

                        next_st.agg_score = prev_st.agg_score;
                        if (prev_st.word_count == 0 ||
                            proj.source == XiaoheWordSourceKind::kRimeUserDb ||
                            proj.source == XiaoheWordSourceKind::kRimeCellPack) {
                            next_st.agg_score.source = wsc.source;
                            next_st.agg_score.calibration_status = wsc.calibration_status;
                            next_st.agg_score.raw_rime_weight = wsc.raw_rime_weight;
                            next_st.agg_score.userdb_commit_count = std::max(
                                prev_st.agg_score.userdb_commit_count, wsc.userdb_commit_count);
                        }
                        next_st.agg_score.calibrated_lexicon_score =
                            (prev_st.word_count == 0 ? 0.0 : prev_st.agg_score.calibrated_lexicon_score) +
                            wsc.calibrated_lexicon_score;
                        next_st.agg_score.ngram_model_ready = wsc.ngram_model_ready;
                        next_st.agg_score.ngram_features_evaluated = wsc.ngram_features_evaluated;
                        next_st.agg_score.ngram_in_vocab =
                            (prev_st.word_count == 0) ? wsc.ngram_in_vocab : (prev_st.agg_score.ngram_in_vocab && wsc.ngram_in_vocab);
                        next_st.agg_score.ngram_bigram_hit = prev_st.agg_score.ngram_bigram_hit || wsc.ngram_bigram_hit;
                        next_st.agg_score.ngram_trigram_hit = prev_st.agg_score.ngram_trigram_hit || wsc.ngram_trigram_hit;
                        next_st.agg_score.ngram_unigram_score += wsc.ngram_unigram_score;
                        next_st.agg_score.ngram_bigram_score += wsc.ngram_bigram_score;
                        next_st.agg_score.ngram_trigram_score += wsc.ngram_trigram_score;
                        next_st.agg_score.word_cohesion_bonus += wsc.word_cohesion_bonus;

                        if (match_idx >= 0) {
                            dst[match_idx] = std::move(next_st);
                            if (match_idx == 1 && dst[1].lm_score > dst[0].lm_score) {
                                std::swap(dst[0], dst[1]);
                            }
                        } else if (dst.size() < 2) {
                            dst.push_back(std::move(next_st));
                            if (dst.size() == 2 && dst[1].lm_score > dst[0].lm_score) {
                                std::swap(dst[0], dst[1]);
                            }
                        } else {
                            dst[1] = std::move(next_st);
                            if (dst[1].lm_score > dst[0].lm_score) {
                                std::swap(dst[0], dst[1]);
                            }
                        }
                    }
                }
            });
        }
    }

    const int64_t score_total_us = MicrosSince(score_t0);
    const int64_t ws_us_delta = perf.word_source_lookup_us - ws_us_before;
    perf.ngram_scoring_us += ng_us_path;
    perf.dictionary_scoring_us += std::max<int64_t>(0, score_total_us - ws_us_delta - ng_us_path);

    if (!dp[n].empty() && !dp[n][0].text.empty() && dp[n][0].lm_score > kNegInfV2 * 0.5) {
        if (next) {
            next->pairs.assign(path.pairs, path.pairs + path.num_pairs);
            next->dp = dp;
        }
        outcome.best = std::move(dp[n][0]);
        outcome.valid = true;
    }
    return outcome;
}

bool ShouldTriggerEnglishGuard(
    size_t /*key_len*/, const std::string& raw_typed_with_case,
    const std::string& rime_top1_text, bool exact_valid, bool has_chinese_decode
) {
    if (rime_top1_text.empty() || !ContainsAsciiAlpha(rime_top1_text)) return false;
    bool non_ascii = false;
    for (unsigned char c : rime_top1_text) non_ascii |= c >= 0x80;
    if (non_ascii) return true; // Preserve an explicit mixed-language Rime candidate.
    // Lowercase English-looking code can still be valid or repairable Xiaohe.
    // Brand case is protected only when there is no Chinese decoding evidence.
    (void)raw_typed_with_case;
    return !exact_valid && !has_chinese_decode;
}

}  // namespace

ShadowDecodeOutputV2 ShuangpinLatticeV2ShadowDecoder::DecodeShadowKeys(
    const XiaoheLatticeDecoder& helper,
    const std::string& raw_keys,
    const XiaoheWordSource& word_source,
    const std::shared_ptr<const T9NgramModel>& ngram_model,
    T9NgramModel::LoadState ngram_state,
    uint32_t fuzzy_flags,
    const std::string& left_context,
    const std::string& rime_top1_text,
    const std::shared_ptr<const XiaoheIncrementalCache>& previous,
    std::shared_ptr<const XiaoheIncrementalCache>* next
) const {
    std::vector<TouchKeyObs> obs;
    obs.reserve(raw_keys.size());
    for (char raw : raw_keys) {
        char lc = (raw >= 'A' && raw <= 'Z') ? static_cast<char>(raw - 'A' + 'a') : raw;
        if (lc >= 'a' && lc <= 'z') {
            TouchKeyObs t;
            t.typed = lc;
            obs.push_back(std::move(t));
        } else if ((raw != '\'' && raw != ' ') || obs.empty() || obs.size() % 2 != 0) {
            ShadowDecodeOutputV2 unsupported;
            unsupported.raw_keys = raw_keys;
            unsupported.incremental_invalidation_reason = "unsupported_input_boundary";
            if (next) next->reset();
            return unsupported;
        }
    }
    return DecodeShadow(
        helper, obs, word_source, ngram_model, ngram_state, fuzzy_flags, left_context, raw_keys, rime_top1_text, nullptr, 0, previous, next);
}

ShadowDecodeOutputV2 ShuangpinLatticeV2ShadowDecoder::DecodeShadow(
    const XiaoheLatticeDecoder& helper,
    const std::vector<TouchKeyObs>& observations,
    const XiaoheWordSource& word_source,
    const std::shared_ptr<const T9NgramModel>& ngram_model,
    T9NgramModel::LoadState ngram_state,
    uint32_t fuzzy_flags,
    const std::string& left_context,
    const std::string& raw_typed_with_case,
    const std::string& rime_top1_text,
    const std::atomic<uint64_t>* preempt_seq,
    uint64_t expected_preempt_seq,
    const std::shared_ptr<const XiaoheIncrementalCache>& previous,
    std::shared_ptr<const XiaoheIncrementalCache>* next
) const {
    const auto t_start = std::chrono::steady_clock::now();
    ShadowDecodeOutputV2 out;
    const size_t len = observations.size();
    if (next) next->reset();
    out.raw_keys.reserve(len);
    for (const auto& o : observations) out.raw_keys.push_back(o.typed);
    if (len == 0 || len > kMaxObservedKeys || !word_source.IsReady()) {
        out.perf.total_us = MicrosSince(t_start);
        return out;
    }

    std::shared_ptr<XiaoheIncrementalCache> fresh;
    const XiaoheIncrementalCache* usable = nullptr;
    size_t unchanged_keys = 0;
    if (next) {
        fresh = std::make_shared<XiaoheIncrementalCache>();
        fresh->word_source_version = word_source.VersionToken();
        fresh->model_instance = ngram_model ? ngram_model->InstanceId() : 0;
        fresh->fuzzy_flags = fuzzy_flags;
        fresh->left_context = left_context;
        fresh->config = config_;
        fresh->score_config = score_cfg_;
        fresh->observations = observations;
        if (previous && previous->word_source_version == fresh->word_source_version &&
            previous->model_instance == fresh->model_instance && previous->fuzzy_flags == fuzzy_flags &&
            previous->left_context == left_context && SameConfig(previous->config, config_) &&
            SameConfig(previous->score_config, score_cfg_)) {
            usable = previous.get();
            while (unchanged_keys < std::min(len, previous->observations.size()) &&
                   SameObservation(observations[unchanged_keys], previous->observations[unchanged_keys])) ++unchanged_keys;
            out.incremental_invalidation_reason = unchanged_keys == len ? "prefix_retained" : "input_changed";
        } else if (previous) out.incremental_invalidation_reason = "dependency_changed";
    }

    const int max_edits = (len >= 8) ? config_.max_edits_long : config_.max_edits;
    const uint32_t smask = config_.enabled_structural_mask;
    const bool allow_multi_omit = (smask & kEditMultiOmission) != 0;
    const int omit_cap = allow_multi_omit ? config_.max_omissions : 1;

    std::vector<std::vector<std::pair<char, double>>> key_probs(len);
    for (size_t i = 0; i < len; ++i) {
        key_probs[i] = ComputeEffectiveKeyProbs(helper, observations[i]);
    }

    int32_t init_h2 = T9NgramModel::kUnseen;
    int32_t init_h1 = T9NgramModel::kUnseen;
    bool init_sentence_start = left_context.empty();
    const bool ng_scoring = ngram_model && ngram_state == T9NgramModel::LoadState::kReady &&
        XiaoheScoreCalibrator::HasNgramRankingContribution(score_cfg_);
    if (ng_scoring) {
        XiaoheScoreCalibrator::ExtractHistory(*ngram_model, left_context, &init_h2, &init_h1, &init_sentence_start);
    }

    std::vector<std::vector<V2PathState>> buckets(len + 1);
    buckets[0].push_back(V2PathState{});

    ProjectionSpanCache span_cache;
    span_cache.ptrs.reserve(64);
    NgramTransitionCache ngram_cache(ng_scoring);

    double pair_prior_cache[26][26];
    bool pair_prior_computed[26][26];
    for (int a = 0; a < 26; ++a) {
        for (int b = 0; b < 26; ++b) {
            pair_prior_cache[a][b] = -22.0;
            pair_prior_computed[a][b] = false;
        }
    }
    auto get_pair_prior = [&](char c1, char c2) -> double {
        int i1 = CharIdx(c1);
        int i2 = CharIdx(c2);
        if (i1 < 0 || i2 < 0) return -22.0;
        if (!pair_prior_computed[i1][i2]) {
            double best_lp = -22.0;
            bool found_any = false;
            for (const auto& syl : helper.SyllablesForPair(c1, c2)) {
                const auto* rows = span_cache.Lookup(
                    word_source, syl, out.perf.word_source_lookup_us, out.word_source_lookups);
                if (rows && !rows->empty()) {
                    found_any = true;
                    best_lp = std::max(best_lp, (*rows)[0].decoder_log_prob);
                }
            }
            if (!found_any) best_lp = -18.0;
            pair_prior_cache[i1][i2] = 0.35 * best_lp;
            pair_prior_computed[i1][i2] = true;
        }
        return pair_prior_cache[i1][i2];
    };

    auto push_pair_state = [&](size_t next_pos, V2PathState next, char c1, char c2) {
        if (next_pos <= len && next.AppendPair(c1, c2, get_pair_prior(c1, c2))) {
            next.SetPos(next_pos);
            buckets[next_pos].push_back(next);
        }
    };

    auto push_state_direct = [&](size_t next_pos, V2PathState next) {
        if (next_pos <= len) {
            next.SetPos(next_pos);
            buckets[next_pos].push_back(next);
        }
    };

    // Reusable buffers across bucket pruning steps (zero std::string / std::set tree allocations).
    struct RankedIdx {
        double priority;
        uint32_t idx;
    };
    std::vector<RankedIdx> ranked_scratch;
    ranked_scratch.reserve(4096);
    PathDedupSet seen_keys;
    std::vector<uint32_t> overflow_idx;
    overflow_idx.reserve(1024);

    auto prune_dedup_bucket = [&](const std::vector<V2PathState>& bucket, int total_cap) -> std::vector<V2PathState> {
        ranked_scratch.clear();
        ranked_scratch.reserve(bucket.size());
        for (uint32_t i = 0; i < static_cast<uint32_t>(bucket.size()); ++i) {
            ranked_scratch.push_back({bucket[i].PathPriority(), i});
        }
        std::sort(ranked_scratch.begin(), ranked_scratch.end(), [](const RankedIdx& a, const RankedIdx& b) {
            if (a.priority != b.priority) return a.priority > b.priority;
            return a.idx < b.idx;
        });

        seen_keys.Reset(ranked_scratch.size());
        const int cap = std::max(1, total_cap);
        const int q1 = std::max(1, (cap * 45) / 100);
        const int q2 = std::max(1, (cap * 40) / 100);
        const int q3 = std::max(1, cap - q1 - q2);
        int c1 = 0, c2 = 0, c3 = 0;

        std::vector<V2PathState> kept;
        kept.reserve(std::min<size_t>(bucket.size(), static_cast<size_t>(cap) + 4));
        overflow_idx.clear();

        for (const auto& r : ranked_scratch) {
            const V2PathState& st = bucket[r.idx];
            if (!seen_keys.Insert(st.dedup_key)) {
                out.dedup_dropped_paths++;
                continue;
            }
            const int ec = st.edit_count;
            bool take = false;
            if (ec == 0) take = true;
            else if (ec == 1 && c1 < q1) { c1++; take = true; }
            else if (ec == 2 && c2 < q2) { c2++; take = true; }
            else if (ec >= 3 && c3 < q3) { c3++; take = true; }
            if (take) {
                kept.push_back(st);
            } else {
                overflow_idx.push_back(r.idx);
            }
        }
        for (uint32_t idx : overflow_idx) {
            if (static_cast<int>(kept.size()) < cap) {
                kept.push_back(bucket[idx]);
            } else {
                out.pruned_paths++;
            }
        }
        return kept;
    };

    const auto lat_t0 = std::chrono::steady_clock::now();
    for (size_t pos = 0; pos < len; ++pos) {
        if (preempt_seq != nullptr &&
            preempt_seq->load(std::memory_order_relaxed) != expected_preempt_seq) {
            out.preempted = true;
            out.budget_exceeded = true;
            break;
        }
        if (config_.budget_micros > 0 && MicrosSince(t_start) >= config_.budget_micros) {
            out.budget_exceeded = true;
            break;
        }
        auto& raw_beam = buckets[pos];
        if (raw_beam.empty()) continue;

        const auto prune_t0 = std::chrono::steady_clock::now();
        std::vector<V2PathState> beam = prune_dedup_bucket(raw_beam, config_.beam_width);
        // Release raw bucket memory eagerly as frontier advances
        {
            std::vector<V2PathState>().swap(raw_beam);
        }
        out.perf.beam_pruning_us += MicrosSince(prune_t0);

        const TouchKeyObs& obs0 = observations[pos];
        const char k0 = obs0.typed;
        const auto& probs0 = key_probs[pos];

        for (const auto& st : beam) {
            out.beam_expansions++;
            const bool can_edit = (st.edit_count < max_edits);

            // ---- Trailing single key (pos == len - 1) ----
            if (pos + 1 == len) {
                // A final half pair is ordinary composition prediction. The
                // unobserved final must not consume a structural omission budget.
                int rank_f = 0;
                for (const char* p = kEmpiricalFinalsOrder; *p; ++p) {
                    char fc = *p;
                    if (!helper.IsValidPair(k0, fc)) continue;
                    V2PathState next = st;
                    const double c = config_.incomplete_tail_cost + 0.02 * rank_f;
                    next.edit_cost += c;
                    next.is_incomplete_tail = true;
                    next.AddStep1To2(ShuangpinEditType::EXACT_MATCH,
                        static_cast<uint16_t>(pos), k0, k0, fc, c);
                    next.consecutive_deletes = 0;
                    push_pair_state(len, next, k0, fc);
                    if (++rank_f >= 20) break;
                }

                // Missing initial on final lone key (fixes zsnjilw -> zznjilbw, ufijzsi -> ugijzsvi!)
                if ((smask & kEditOmitInitial) != 0 && can_edit && st.omission_count < omit_cap && len >= 3) {
                    int rank_i = 0;
                    for (const char* p = kEmpiricalInitialsOrder; *p; ++p) {
                        char ic = *p;
                        if (!helper.IsValidPair(ic, k0)) continue;
                        V2PathState next = st;
                        double c = config_.omit_initial_cost + 0.012 * rank_i;
                        next.edit_count += 1;
                        next.omission_count += 1;
                        next.edit_cost += c;
                        next.AddStep1To2(ShuangpinEditType::OMIT_INITIAL_KEY, static_cast<uint16_t>(pos), k0, ic, k0, c);
                        next.consecutive_deletes = 0;
                        push_pair_state(len, next, ic, k0);
                        if (++rank_i >= 22) break;
                    }
                }

                // Trailing duplicate / stray extra key deletion
                if ((smask & kEditDuplicateKey) != 0 && can_edit && len >= 3 &&
                    st.consecutive_deletes < config_.max_consecutive_deletes) {
                    double prev_d = (pos > 0) ? helper.KeyDistance(observations[pos - 1].typed, k0) : 99.0;
                    bool is_dup = (prev_d == 0.0);
                    if (is_dup || prev_d <= 1.35) {
                        V2PathState next = st;
                        next.edit_count += 1;
                        next.consecutive_deletes += 1;
                        double extra_cost = is_dup ? config_.duplicate_key_cost : config_.stray_extra_key_cost;
                        if (is_dup && obs0.iki_ms >= 0 && obs0.iki_ms <= config_.bounce_iki_threshold_ms) {
                            extra_cost = std::max(1.05, extra_cost - config_.rapid_bounce_extra_discount);
                        }
                        next.edit_cost += extra_cost;
                        next.AddStep1(ShuangpinEditType::DUPLICATE_KEY, static_cast<uint16_t>(pos), k0, extra_cost);
                        push_state_direct(len, next);
                    }
                }
                continue;
            }

            // ---- Standard >= 2-key window ----
            const TouchKeyObs& obs1 = observations[pos + 1];
            const char k1 = obs1.typed;
            const auto& probs1 = key_probs[pos + 1];

            // 1. Exact pair match (0 edits)
            if (helper.IsValidPair(k0, k1)) {
                V2PathState next = st;
                next.exact_bonus += config_.exact_pair_bonus;
                next.consecutive_deletes = 0;
                push_pair_state(pos + 2, next, k0, k1);
            }

            // 2. Fuzzy Pinyin swaps
            if (fuzzy_flags != kFuzzyNone && st.edit_count < max_edits + 1) {
                for (char fc = 'a'; fc <= 'z'; ++fc) {
                    if (FuzzyFinalMatch(k1, fc, fuzzy_flags) && helper.IsValidPair(k0, fc)) {
                        V2PathState next = st;
                        next.edit_cost += config_.fuzzy_cost;
                        next.AddStep2To2(ShuangpinEditType::FUZZY_PINYIN, static_cast<uint16_t>(pos), k0, k1, k0, fc, config_.fuzzy_cost);
                        next.consecutive_deletes = 0;
                        push_pair_state(pos + 2, next, k0, fc);
                    }
                }
                for (char ic = 'a'; ic <= 'z'; ++ic) {
                    if (FuzzyInitialMatch(k0, ic, fuzzy_flags) && helper.IsValidPair(ic, k1)) {
                        V2PathState next = st;
                        next.edit_cost += config_.fuzzy_cost;
                        next.AddStep2To2(ShuangpinEditType::FUZZY_PINYIN, static_cast<uint16_t>(pos), k0, k1, ic, k1, config_.fuzzy_cost);
                        next.consecutive_deletes = 0;
                        push_pair_state(pos + 2, next, ic, k1);
                    }
                }
            }

            if (!can_edit) continue;

            // 3. Neighbor substitutions (initial, final, and combined dual)
            const size_t sub_lim0 = std::min<size_t>(5, probs0.size());
            for (size_t pi = 0; pi < sub_lim0; ++pi) {
                const auto& p0 = probs0[pi];
                char c1 = p0.first;
                if (c1 == k0 || !helper.IsValidPair(c1, k1)) continue;
                V2PathState next = st;
                next.edit_count += 1;
                next.acoustic_score += config_.touch_weight * p0.second;
                double icost = config_.sub_initial_cost;
                if (obs0.drift_norm >= 0.35) icost = std::max(1.20, icost - config_.high_drift_sub_discount);
                next.edit_cost += icost;
                next.AddStep2To2(ShuangpinEditType::NEIGHBOR_SUBSTITUTION, static_cast<uint16_t>(pos), k0, k1, c1, k1, icost);
                next.consecutive_deletes = 0;
                push_pair_state(pos + 2, next, c1, k1);
            }
            const size_t sub_lim1 = std::min<size_t>(5, probs1.size());
            for (size_t pi = 0; pi < sub_lim1; ++pi) {
                const auto& p1 = probs1[pi];
                char c2 = p1.first;
                if (c2 == k1 || !helper.IsValidPair(k0, c2)) continue;
                V2PathState next = st;
                next.edit_count += 1;
                next.acoustic_score += config_.touch_weight * p1.second;
                double fcost = config_.sub_final_cost;
                if (obs1.drift_norm >= 0.35) fcost = std::max(1.20, fcost - config_.high_drift_sub_discount);
                next.edit_cost += fcost;
                next.AddStep2To2(ShuangpinEditType::NEIGHBOR_SUBSTITUTION, static_cast<uint16_t>(pos), k0, k1, k0, c2, fcost);
                next.consecutive_deletes = 0;
                push_pair_state(pos + 2, next, k0, c2);
            }
            if ((smask & kEditCombinedPath) != 0 && st.edit_count + 2 <= max_edits && !helper.IsValidPair(k0, k1)) {
                size_t lim0 = std::min<size_t>(3, probs0.size());
                size_t lim1 = std::min<size_t>(3, probs1.size());
                for (size_t a = 1; a < lim0; ++a) {
                    for (size_t b = 1; b < lim1; ++b) {
                        char c1 = probs0[a].first;
                        char c2 = probs1[b].first;
                        if (!helper.IsValidPair(c1, c2)) continue;
                        V2PathState next = st;
                        next.edit_count += 2;
                        next.acoustic_score += config_.touch_weight * (probs0[a].second + probs1[b].second);
                        double step_c = config_.sub_initial_cost + config_.sub_final_cost;
                        next.edit_cost += step_c;
                        next.AddStep2To2(ShuangpinEditType::NEIGHBOR_SUBSTITUTION, static_cast<uint16_t>(pos), k0, k1, c1, c2, step_c);
                        next.consecutive_deletes = 0;
                        push_pair_state(pos + 2, next, c1, c2);
                    }
                }
            }

            // 4. INTRA_SYLLABLE_SWAP: (k0, k1) -> (k1, k0)
            if ((smask & kEditIntraSwap) != 0 && k0 != k1 && helper.IsValidPair(k1, k0)) {
                V2PathState next = st;
                next.edit_count += 1;
                double scost = config_.swap_intra_cost;
                if (obs1.overlapped || obs0.overlapped) {
                    scost = std::max(0.85, scost - config_.overlap_swap_discount);
                } else if (obs1.iki_ms >= 0 && obs1.iki_ms <= config_.rapid_iki_threshold_ms) {
                    scost = std::max(0.85, scost - config_.rapid_iki_swap_discount);
                }
                next.edit_cost += scost;
                next.AddStep2To2(ShuangpinEditType::INTRA_SYLLABLE_SWAP, static_cast<uint16_t>(pos), k0, k1, k1, k0, scost);
                next.consecutive_deletes = 0;
                push_pair_state(pos + 2, next, k1, k0);
            }

            // 5. CROSS_SYLLABLE_SWAP: (k0, k1, k2, k3) -> (k0, k2) + (k1, k3)
            if ((smask & kEditCrossSwap) != 0 && pos + 3 < len) {
                const TouchKeyObs& obs2 = observations[pos + 2];
                char k2 = obs2.typed;
                char k3 = observations[pos + 3].typed;
                if (k1 != k2 && helper.IsValidPair(k0, k2) && helper.IsValidPair(k1, k3)) {
                    V2PathState next = st;
                    next.edit_count += 1;
                    double ccost = config_.swap_cross_cost;
                    if (obs2.overlapped || obs1.overlapped) {
                        ccost = std::max(1.05, ccost - config_.overlap_swap_discount);
                    } else if (obs2.iki_ms >= 0 && obs2.iki_ms <= config_.rapid_iki_threshold_ms) {
                        ccost = std::max(1.05, ccost - config_.rapid_iki_swap_discount);
                    }
                    next.edit_cost += ccost;
                    next.AddStepCrossSwap(static_cast<uint16_t>(pos), k0, k1, k2, k3, k0, k2, k1, k3, ccost);
                    next.consecutive_deletes = 0;
                    if (next.AppendPair(k0, k2, get_pair_prior(k0, k2)) &&
                        next.AppendPair(k1, k3, get_pair_prior(k1, k3))) {
                        push_state_direct(pos + 4, next);
                    }
                }
            }

            // 6. DUPLICATE_KEY & stray extra key deletion
            if ((smask & kEditDuplicateKey) != 0 && len >= 3 &&
                st.consecutive_deletes < config_.max_consecutive_deletes) {
                // 6a. Drop k0 and advance +1
                double d_prev = (pos > 0) ? helper.KeyDistance(observations[pos - 1].typed, k0) : 99.0;
                double d_next = helper.KeyDistance(k0, k1);
                bool is_dup = (d_prev == 0.0 || d_next == 0.0);
                bool is_adj = (d_prev <= 1.35 || d_next <= 1.35);
                if (is_dup || is_adj) {
                    V2PathState next = st;
                    next.edit_count += 1;
                    next.consecutive_deletes += 1;
                    double ecost = is_dup ? config_.duplicate_key_cost : config_.stray_extra_key_cost;
                    if (is_dup && ((d_prev == 0.0 && obs0.iki_ms >= 0 && obs0.iki_ms <= config_.bounce_iki_threshold_ms) ||
                                   (d_next == 0.0 && obs1.iki_ms >= 0 && obs1.iki_ms <= config_.bounce_iki_threshold_ms))) {
                        ecost = std::max(1.05, ecost - config_.rapid_bounce_extra_discount);
                    }
                    next.edit_cost += ecost;
                    next.AddStep1(ShuangpinEditType::DUPLICATE_KEY, static_cast<uint16_t>(pos), k0, ecost);
                    push_state_direct(pos + 1, next);
                }

                // 6b. Drop k1 inside syllable (k0, k1, k2 -> (k0, k2)), advance +3
                if (pos + 2 < len) {
                    const TouchKeyObs& obs2 = observations[pos + 2];
                    char k2 = obs2.typed;
                    if (helper.IsValidPair(k0, k2)) {
                        double dl = helper.KeyDistance(k0, k1);
                        double dr = helper.KeyDistance(k1, k2);
                        bool mid_dup = (dl == 0.0 || dr == 0.0);
                        bool mid_adj = (dl <= 1.35 || dr <= 1.35);
                        if (mid_dup || mid_adj) {
                            V2PathState next = st;
                            next.edit_count += 1;
                            next.consecutive_deletes = 0;
                            double mcost = mid_dup ? config_.duplicate_key_cost : config_.stray_extra_key_cost;
                            if (mid_dup && ((dl == 0.0 && obs1.iki_ms >= 0 && obs1.iki_ms <= config_.bounce_iki_threshold_ms) ||
                                            (dr == 0.0 && obs2.iki_ms >= 0 && obs2.iki_ms <= config_.bounce_iki_threshold_ms))) {
                                mcost = std::max(1.05, mcost - config_.rapid_bounce_extra_discount);
                            }
                            next.edit_cost += mcost;
                            next.AddStep3To2(ShuangpinEditType::DUPLICATE_KEY, static_cast<uint16_t>(pos + 1), k0, k1, k2, k0, k2, mcost);
                            push_pair_state(pos + 3, next, k0, k2);
                        }
                    }
                }
            }

            // 7. OMIT_FINAL_KEY & OMIT_INITIAL_KEY (+ MULTI_SYLLABLE_OMISSION via omission_count <= omit_cap)
            const bool odd_remaining = ((len - pos) % 2 == 1);
            const bool broken_pair = !helper.IsValidPair(k0, k1);
            const bool multi_omit_probe = allow_multi_omit && st.omission_count < omit_cap &&
                st.edit_count == st.omission_count && (pos == 0 || st.omission_count == 1);
            if ((odd_remaining || broken_pair || multi_omit_probe) && st.omission_count < omit_cap) {
                const int lim_f = (odd_remaining || broken_pair) ? 20 : 12;
                const int lim_i = (odd_remaining || broken_pair) ? 22 : 12;
                if ((smask & kEditOmitFinal) != 0) {
                    int rank_f = 0;
                    for (const char* p = kEmpiricalFinalsOrder; *p; ++p) {
                        char fc = *p;
                        if (!helper.IsValidPair(k0, fc)) continue;
                        V2PathState next = st;
                        double c = config_.omit_final_cost + 0.012 * rank_f;
                        next.edit_count += 1;
                        next.omission_count += 1;
                        next.edit_cost += c;
                        next.AddStep1To2(ShuangpinEditType::OMIT_FINAL_KEY, static_cast<uint16_t>(pos), k0, k0, fc, c);
                        next.consecutive_deletes = 0;
                        push_pair_state(pos + 1, next, k0, fc);
                        if (++rank_f >= lim_f) break;
                    }
                }
                if ((smask & kEditOmitInitial) != 0) {
                    int rank_i = 0;
                    for (const char* p = kEmpiricalInitialsOrder; *p; ++p) {
                        char ic = *p;
                        if (!helper.IsValidPair(ic, k0)) continue;
                        V2PathState next = st;
                        double c = config_.omit_initial_cost + 0.012 * rank_i;
                        next.edit_count += 1;
                        next.omission_count += 1;
                        next.edit_cost += c;
                        next.AddStep1To2(ShuangpinEditType::OMIT_INITIAL_KEY, static_cast<uint16_t>(pos), k0, ic, k0, c);
                        next.consecutive_deletes = 0;
                        push_pair_state(pos + 1, next, ic, k0);
                        if (++rank_i >= lim_i) break;
                    }
                }
            }
        }
    }
    out.perf.lattice_expansion_us = std::max<int64_t>(0, MicrosSince(lat_t0) - out.perf.beam_pruning_us);

    auto& completed = buckets[len];
    const auto final_prune_t0 = std::chrono::steady_clock::now();
    std::vector<V2PathState> top_paths = prune_dedup_bucket(completed, config_.max_path_candidates);
    out.perf.beam_pruning_us += MicrosSince(final_prune_t0);

    struct RankedPathEntry {
        double score_val = 0.0;
        DPSegmentState dp_best;
        const V2PathState* state = nullptr;
        bool is_corr = false;
    };
    std::unordered_map<std::string, RankedPathEntry> best_by_text;
    best_by_text.reserve(top_paths.size());
    double best_exact_score = kNegInfV2;
    bool exact_valid = false;
    bool exact_fragmented = false;

    for (const auto& st : top_paths) {
        if (preempt_seq != nullptr &&
            preempt_seq->load(std::memory_order_relaxed) != expected_preempt_seq) {
            out.preempted = true;
            out.budget_exceeded = true;
            break;
        }
        if (config_.budget_micros > 0 && MicrosSince(t_start) >= config_.budget_micros) {
            out.budget_exceeded = true;
            break;
        }
        DPPathOutcome dp = ScorePathV2(
            st, helper, word_source, span_cache, ngram_cache, ngram_model, ngram_state,
            init_h2, init_h1, init_sentence_start, config_, score_cfg_,
            out.perf, out.word_source_lookups,
            st.edit_count == 0 ? usable : nullptr,
            fresh && fresh->dp.empty() && st.edit_count == 0 ? fresh.get() : nullptr,
            unchanged_keys, out, t_start, preempt_seq, expected_preempt_seq
        );
        if (!dp.valid) continue;

        const double acoustic = st.acoustic_score - st.edit_cost + st.exact_bonus;
        const double total = acoustic + dp.best.lm_score;
        const bool is_corr = (st.edit_count > 0);

        if (!is_corr) {
            exact_valid = true;
            if (total > best_exact_score) {
                best_exact_score = total;
                const size_t n_syl = st.num_pairs;
                const double avg_lex = dp.best.agg_score.calibrated_lexicon_score / std::max<size_t>(1, n_syl);
                exact_fragmented = (n_syl >= 2 &&
                    (dp.best.single_chars >= static_cast<int>(n_syl) ||
                     (dp.best.single_chars >= 2 && avg_lex < -5.8)));
            }
        }

        const auto dedup_t0 = std::chrono::steady_clock::now();
        auto it = best_by_text.find(dp.best.text);
        if (it == best_by_text.end()) {
            std::string key = dp.best.text;
            best_by_text.emplace(std::move(key), RankedPathEntry{total, std::move(dp.best), &st, is_corr});
        } else {
            out.dedup_dropped_candidates++;
            if (total > it->second.score_val) {
                it->second = RankedPathEntry{total, std::move(dp.best), &st, is_corr};
            }
        }
        out.perf.candidate_dedup_us += MicrosSince(dedup_t0);
    }

    const auto snap_t0 = std::chrono::steady_clock::now();
    std::vector<const RankedPathEntry*> ranked_ptrs;
    ranked_ptrs.reserve(best_by_text.size());
    for (const auto& kv : best_by_text) ranked_ptrs.push_back(&kv.second);

    auto effective_score = [&](const RankedPathEntry& r) {
        if (!exact_valid || !r.is_corr) return r.score_val;
        double margin = exact_fragmented
            ? config_.fragmented_exact_override_margin
            : (config_.exact_override_base_margin +
               config_.exact_override_per_edit_margin * std::max(0, static_cast<int>(r.state->edit_count) - 1));
        if (r.score_val - best_exact_score <= margin) {
            return std::min(r.score_val, best_exact_score - 0.01);
        }
        return r.score_val;
    };

    std::sort(ranked_ptrs.begin(), ranked_ptrs.end(), [&](const RankedPathEntry* a, const RankedPathEntry* b) {
        double sa = effective_score(*a);
        double sb = effective_score(*b);
        if (sa != sb) return sa > sb;
        if (a->is_corr != b->is_corr) return !a->is_corr;
        return a->score_val > b->score_val;
    });

    const size_t limit = std::min<size_t>(ranked_ptrs.size(), static_cast<size_t>(std::max(0, config_.max_results)));
    std::vector<ShadowCandidateV2> ranked;
    ranked.reserve(limit);
    // Materialize xiaohe_codes / edit_steps / edit_trace strings ONLY for surviving top-K results
    for (size_t i = 0; i < limit; ++i) {
        RankedPathEntry& e = const_cast<RankedPathEntry&>(*ranked_ptrs[i]);
        const V2PathState& st = *e.state;
        ShadowCandidateV2 cand;
        cand.text = std::move(e.dp_best.text);
        cand.pinyin = std::move(e.dp_best.pinyin);
        cand.xiaohe_codes.reserve(st.num_pairs * 3);
        for (uint8_t p = 0; p < st.num_pairs; ++p) {
            if (p > 0) cand.xiaohe_codes.push_back(' ');
            cand.xiaohe_codes.push_back(st.pairs[p].first);
            cand.xiaohe_codes.push_back(st.pairs[p].second);
        }
        cand.edit_steps = MaterializeEditSteps(st);
        cand.primary_edit_type = ClassifyPrimaryEditType(st);
        cand.edit_trace = FormatEditTrace(st);
        cand.edit_count = st.edit_count;
        cand.is_corrected = e.is_corr;
        cand.is_incomplete_tail = st.is_incomplete_tail;
        cand.score = e.dp_best.agg_score;
        cand.score.acoustic_touch_score = st.acoustic_score + st.exact_bonus;
        cand.score.edit_cost = st.edit_cost;
        cand.score.total_shadow_score = e.score_val;
        ranked.push_back(std::move(cand));
    }

    out.exact_path_valid = exact_valid;
    out.english_guard_triggered = ShouldTriggerEnglishGuard(len, raw_typed_with_case, rime_top1_text, exact_valid, !ranked.empty());
    out.top1_is_correction = !out.english_guard_triggered && !ranked.empty() && ranked.front().is_corrected;
    out.candidates = std::move(ranked);
    out.perf.snapshot_construction_us = MicrosSince(snap_t0);
    out.perf.total_us = MicrosSince(t_start);
    if (next && fresh && !fresh->dp.empty() && !out.preempted && !out.budget_exceeded) *next = std::move(fresh);
    return out;
}

}  // namespace volare
