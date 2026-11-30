// Volare Phase 3: Xiaohe Double-Pinyin Confusion Lattice + Beam Search Decoder.
// Pure C++17 (no Android-only headers) so it compiles into librime/rime-static
// AND runs directly as a native host benchmark on macOS/Linux.
#ifndef VOLARE_XIAOHE_LATTICE_DECODER_H_
#define VOLARE_XIAOHE_LATTICE_DECODER_H_

#include <cstdint>
#include <string>
#include <unordered_map>
#include <utility>
#include <vector>

namespace volare {

class XiaoheWordSource;

// Independent Xiaohe fuzzy pinyin flags (decoupled from full-pinyin settings).
enum XiaoheFuzzyFlags : uint32_t {
    kFuzzyNone     = 0,
    kFuzzyInIng    = 1u << 0,  // b <-> k
    kFuzzyEnEng    = 1u << 1,  // f <-> g
    kFuzzyAnAng    = 1u << 2,  // j <-> h
    kFuzzyIanIang  = 1u << 3,  // m <-> l
    kFuzzyUanUang  = 1u << 4,  // r <-> l
    kFuzzyZZh      = 1u << 5,  // z <-> v
    kFuzzyCCh      = 1u << 6,  // c <-> i
    kFuzzySSh      = 1u << 7,  // s <-> u
    kFuzzyNL       = 1u << 8,  // n <-> l
    kFuzzyFH       = 1u << 9,  // f <-> h
    kFuzzyRL       = 1u << 10, // r <-> l
};

// Measured physical keycap rectangle for QWERTY geometry.
struct KeyRect {
    float x = 0.0f;
    float y = 0.0f;
    float width = 1.0f;
    float height = 1.0f;
};

// Per-keystroke physical touch observation: typed key + top-K Gaussian log-likelihoods + kinematics.
struct TouchKeyObs {
    char typed = 0;
    // Pairs of (candidate_key, log_likelihood <= 0.0).
    std::vector<std::pair<char, double>> key_log_probs;
    int32_t iki_ms = -1;
    bool overlapped = false;
    double drift_norm = 0.0;
};

// Configurable weights and pruning thresholds (never hard-coded in scoring).
struct XiaoheDecoderConfig {
    int beam_width = 96;
    int max_edits = 2;
    int max_edits_long = 3;         // Allowed for inputs >= 10 keys.
    int max_path_candidates = 220;  // Top syllable paths forwarded to sentence DP.
    int max_results = 8;

    // Acoustic / edit scoring weights.
    double touch_weight = 1.0;
    double exact_pair_bonus = 1.15;
    double sub_initial_cost = 2.65;
    double sub_final_cost = 2.65;
    double fuzzy_cost = 1.10;
    double swap_intra_cost = 2.40;
    double swap_cross_cost = 2.85;
    double extra_repeat_cost = 2.25;
    double extra_neighbor_cost = 3.10;
    double omit_key_cost = 3.85;
    double incomplete_tail_cost = 0.65;

    // Phase 1 kinematic priors (bounded edit discounts).
    double overlap_swap_discount = 0.85;
    double rapid_iki_swap_discount = 0.45;
    double rapid_bounce_extra_discount = 0.55;
    double high_drift_sub_discount = 0.30;
    int32_t rapid_iki_threshold_ms = 85;
    int32_t bounce_iki_threshold_ms = 65;

    // Language / context / preference weights.
    double lm_weight = 1.0;
    double word_boundary_penalty = 1.55; // Encourages cohesive multi-char words.
    double unknown_syllable_penalty = 12.0;
    double context_weight = 1.4;
    double user_pref_weight = 1.2;

    // Anti-false-correction gate: when an exact valid path yields a real phrase/sentence,
    // a corrected candidate must beat it by at least base + per_edit * (edits - 1) to take Top-1.
    double exact_override_base_margin = 3.8;
    double exact_override_per_edit_margin = 2.4;
    // Lower threshold when exact path has weak single-char fragmentation.
    double fragmented_exact_override_margin = 1.6;
};

struct LexiconEntry {
    std::string text;
    double log_prob = -10.0; // ln(freq / total)
};

// Lightweight lexicon interface: backed by Rime Dictionary on Android,
// or loaded from rime_ice cn_dicts/*.dict.yaml in host C++ benchmark.
class XiaoheLexicon {
public:
    void Clear();
    // Loads standard Rime .dict.yaml (word \t space_separated_pinyin \t weight).
    bool LoadRimeDictYaml(const std::string& path, int max_entries = 0);
    // Adds a single entry programmatically (also used for unit tests or Rime callback).
    void AddWord(const std::string& space_pinyin, const std::string& text, double weight);
    // Adds a context bigram (left_word, target_word) -> bonus (ln units).
    void AddContextBigram(const std::string& left_suffix, const std::string& word, double bonus);
    // Adds a user preference word -> bonus (ln units).
    void AddUserPreference(const std::string& word, double bonus);

    void Finalize();

    // Looks up top-K words for a space-separated full-pinyin key (e.g., "wo men").
    const std::vector<LexiconEntry>* Lookup(const std::string& pinyin_key) const;
    double ContextBonus(const std::string& left_context, const std::string& candidate_word) const;
    double UserBonus(const std::string& word) const;
    bool IsHighFreqWord(const std::string& pinyin_key, const std::string& text) const;
    size_t Size() const { return entries_.size(); }
    size_t EstimatedMemoryBytes() const;

private:
    std::unordered_map<std::string, std::vector<LexiconEntry>> entries_;
    std::unordered_map<std::string, std::unordered_map<std::string, double>> context_bigrams_;
    std::unordered_map<std::string, double> user_prefs_;
    double total_weight_ = 1.0;
    bool finalized_ = false;
};

struct DecodedCandidate {
    std::string text;
    std::string pinyin;          // Space-separated full pinyin syllables.
    std::string xiaohe_codes;    // Space-separated 2-char Xiaohe codes.
    std::string edit_tags;       // e.g., "exact", "sub_init:q->w", "swap_cross", "omit", "fuzzy:in/ing".
    double total_score = 0.0;
    double acoustic_score = 0.0;
    double lm_score = 0.0;
    int edit_count = 0;
    bool is_corrected = false;
    bool is_incomplete_tail = false;
};

struct DecodeOutput {
    std::string raw_keys;
    std::vector<DecodedCandidate> candidates;
    int64_t latency_micros = 0;
    int lattice_states_expanded = 0;
    bool exact_path_valid = false;
    bool top1_is_correction = false;
};

class XiaoheLatticeDecoder {
public:
    XiaoheLatticeDecoder();

    void SetConfig(const XiaoheDecoderConfig& config) { config_ = config; }
    const XiaoheDecoderConfig& Config() const { return config_; }

    // Updates normalized QWERTY physical distance matrix from real rendered rects.
    void UpdateGeometry(const std::unordered_map<char, KeyRect>& rects);
    // Parses encoded geometry "a:x,y,w,h;b:..."
    void UpdateGeometryFromEncoded(const std::string& encoded);

    // Core decode entry point using unified XiaoheWordSource abstraction.
    // Must only be invoked under serialized queue / rimeLock.
    DecodeOutput Decode(
        const std::vector<TouchKeyObs>& observations,
        const XiaoheWordSource& word_source,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = ""
    ) const;

    // Convenience overload when only raw key string is provided.
    DecodeOutput DecodeKeys(
        const std::string& raw_keys,
        const XiaoheWordSource& word_source,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = ""
    ) const;

    // Legacy overloads retained for host tests and backward compatibility (wraps HostWordSource).
    DecodeOutput Decode(
        const std::vector<TouchKeyObs>& observations,
        const XiaoheLexicon& lexicon,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = ""
    ) const;

    // Convenience overload when only raw key string is provided (uses physical QWERTY Gaussian fallback).
    DecodeOutput DecodeKeys(
        const std::string& raw_keys,
        const XiaoheLexicon& lexicon,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = ""
    ) const;

    // Parses serialized touch sequence from Kotlin: "q:q=0.0,w=-0.8,a=-1.9|o:o=0.0,i=-1.1"
    static std::vector<TouchKeyObs> ParseTouchSequence(const std::string& encoded);

    // Returns official Flypy syllables for a 2-key pair (empty if invalid).
    const std::vector<std::string>& SyllablesForPair(char c1, char c2) const;
    bool IsValidPair(char c1, char c2) const;
    // Returns normalized distance between two keys a..z on current QWERTY geometry.
    double KeyDistance(char a, char b) const;

private:
    void BuildOfficialFlypyTable();
    void BuildDefaultQwertyGeometry();
    void RecomputeDistanceMatrix();

    std::vector<std::pair<char, double>> EffectiveKeyProbs(const TouchKeyObs& obs) const;
    bool IsFuzzyInitialSwap(char a, char b, uint32_t flags) const;
    bool IsFuzzyFinalSwap(char a, char b, uint32_t flags) const;

    XiaoheDecoderConfig config_;
    // Official Flypy mapping table: [initial_idx][final_idx] -> list of valid full-pinyin syllables.
    std::vector<std::string> pair_table_[26][26];
    std::vector<char> valid_finals_for_initial_[26];
    std::vector<char> valid_initials_for_final_[26];

    KeyRect key_rects_[26];
    double key_dist_[26][26];
    std::vector<std::pair<char, double>> sorted_neighbors_[26];
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_LATTICE_DECODER_H_
