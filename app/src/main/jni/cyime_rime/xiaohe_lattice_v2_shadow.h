#ifndef VOLARE_XIAOHE_LATTICE_V2_SHADOW_H_
#define VOLARE_XIAOHE_LATTICE_V2_SHADOW_H_

#include <atomic>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "t9_ngram_model.h"
#include "xiaohe_lattice_decoder.h"
#include "xiaohe_score_calibrator.h"
#include "xiaohe_word_source.h"

namespace volare {

enum class ShuangpinEditType : uint8_t {
    EXACT_MATCH = 0,
    FUZZY_PINYIN = 1,
    OMIT_INITIAL_KEY = 2,
    OMIT_FINAL_KEY = 3,
    DUPLICATE_KEY = 4,
    NEIGHBOR_SUBSTITUTION = 5,
    INTRA_SYLLABLE_SWAP = 6,
    CROSS_SYLLABLE_SWAP = 7,
    MULTI_SYLLABLE_OMISSION = 8,
    COMBINED_EDIT_PATH = 9,
};

const char* ShuangpinEditTypeName(ShuangpinEditType type);

enum StructuralEditFlags : uint32_t {
    kStructuralNone = 0u,
    kEditOmitInitial = 1u << 0,
    kEditOmitFinal = 1u << 1,
    kEditDuplicateKey = 1u << 2,
    kEditIntraSwap = 1u << 3,
    kEditCrossSwap = 1u << 4,
    kEditMultiOmission = 1u << 5,
    kEditCombinedPath = 1u << 6,
    kAllStructuralEdits = 0x7Fu,
};

class XiaoheIncrementalCache;

struct LatticeV2Config {
    int beam_width = 96;
    int max_path_candidates = 240;
    int max_results = 8;
    int max_edits = 2;
    int max_edits_long = 3;          // Allowed for inputs >= 8 keys
    int max_omissions = 2;           // Explicit cap preventing unbounded omission chains
    int max_consecutive_deletes = 1; // Explicit cap preventing consecutive key drops
    int word_candidates_per_span = 3; // Explicit recall/latency ablation control.
    int max_word_span_syllables = 6; // Covers up to 6-syllable cell/UserDB phrases

    // Real-time Shadow latency budget (microseconds). 0 = unlimited (offline analysis).
    int64_t budget_micros = 12000;

    // Commit C: enable all 8 verified structural & combination edit transitions by default.
    uint32_t enabled_structural_mask = kAllStructuralEdits;

    // Spatial / edit / phrase weights (calibrated only on calibration split).
    double touch_weight = 1.0;
    double exact_pair_bonus = 1.15;
    double sub_initial_cost = 2.65;
    double sub_final_cost = 2.65;
    double fuzzy_cost = 1.10;
    double swap_intra_cost = 2.25;
    double swap_cross_cost = 2.55;
    double duplicate_key_cost = 2.15;
    double stray_extra_key_cost = 2.95;
    double omit_initial_cost = 3.25;
    double omit_final_cost = 3.15;
    double incomplete_tail_cost = 0.65;

    // Kinematic discounts (Phase 1 signals)
    double overlap_swap_discount = 0.85;
    double rapid_iki_swap_discount = 0.45;
    double rapid_bounce_extra_discount = 0.55;
    double high_drift_sub_discount = 0.30;
    int32_t rapid_iki_threshold_ms = 85;
    int32_t bounce_iki_threshold_ms = 65;

    // Word cohesion / sentence DP structure weights
    double lm_weight = 1.0;
    double word_boundary_penalty = 1.55;
    double multi_char_cohesion_bonus = 0.45;
    double unknown_syllable_penalty = 22.5;

    // Anti-false-correction protection margins
    double exact_override_base_margin = 3.8;
    double exact_override_per_edit_margin = 2.4;
    double fragmented_exact_override_margin = 1.6;
};

struct ShadowEditStep {
    ShuangpinEditType type = ShuangpinEditType::EXACT_MATCH;
    uint16_t input_pos = 0;
    std::string from_keys;
    std::string to_code;
    double step_cost = 0.0;
};

struct ShadowPerfBreakdown {
    int64_t word_source_lookup_us = 0;
    int64_t lattice_expansion_us = 0;
    int64_t dictionary_scoring_us = 0;
    int64_t ngram_scoring_us = 0;
    int64_t beam_pruning_us = 0;
    int64_t candidate_dedup_us = 0;
    int64_t snapshot_construction_us = 0;
    int64_t total_us = 0;
};

struct ShadowCandidateV2 {
    std::string text;
    std::string pinyin;
    std::string xiaohe_codes;
    ShuangpinEditType primary_edit_type = ShuangpinEditType::EXACT_MATCH;
    std::vector<ShadowEditStep> edit_steps;
    std::string edit_trace;
    WordScoreComponents score;
    int edit_count = 0;
    bool is_corrected = false;
    bool is_incomplete_tail = false;
};

struct ShadowDecodeOutputV2 {
    std::string raw_keys;
    std::vector<ShadowCandidateV2> candidates;
    ShadowPerfBreakdown perf;
    int beam_expansions = 0;
    int pruned_paths = 0;
    int dedup_dropped_paths = 0;
    int dedup_dropped_candidates = 0;
    int word_source_lookups = 0;
    bool exact_path_valid = false;
    bool top1_is_correction = false;
    bool english_guard_triggered = false;
    bool budget_exceeded = false;
    bool preempted = false;
    int incremental_reused_positions = 0;
    int incremental_recomputed_positions = 0;
    std::string incremental_invalidation_reason = "fresh";
};

class ShuangpinLatticeV2ShadowDecoder {
public:
    ShuangpinLatticeV2ShadowDecoder() = default;

    void SetConfig(const LatticeV2Config& cfg) { config_ = cfg; }
    const LatticeV2Config& Config() const { return config_; }

    void SetScoreCalibrationConfig(const ScoreCalibrationConfig& cfg) { score_cfg_ = cfg; }
    const ScoreCalibrationConfig& ScoreConfig() const { return score_cfg_; }

    // Strictly read-only shadow decoder built atop XiaoheLatticeDecoder geometry/table
    // and Phase 2A XiaoheWordSource + calibrated T9NgramModel.
    // Never mutates Rime Context or production candidate rankings.
    ShadowDecodeOutputV2 DecodeShadow(
        const XiaoheLatticeDecoder& helper,
        const std::vector<TouchKeyObs>& observations,
        const XiaoheWordSource& word_source,
        const std::shared_ptr<const T9NgramModel>& ngram_model,
        T9NgramModel::LoadState ngram_state,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = "",
        const std::string& raw_typed_with_case = "",
        const std::string& rime_top1_text = "",
        const std::atomic<uint64_t>* preempt_seq = nullptr,
        uint64_t expected_preempt_seq = 0,
        const std::shared_ptr<const XiaoheIncrementalCache>& previous = nullptr,
        std::shared_ptr<const XiaoheIncrementalCache>* next = nullptr
    ) const;

    ShadowDecodeOutputV2 DecodeShadowKeys(
        const XiaoheLatticeDecoder& helper,
        const std::string& raw_keys,
        const XiaoheWordSource& word_source,
        const std::shared_ptr<const T9NgramModel>& ngram_model,
        T9NgramModel::LoadState ngram_state,
        uint32_t fuzzy_flags = kFuzzyNone,
        const std::string& left_context = "",
        const std::string& rime_top1_text = "",
        const std::shared_ptr<const XiaoheIncrementalCache>& previous = nullptr,
        std::shared_ptr<const XiaoheIncrementalCache>* next = nullptr
    ) const;

private:
    LatticeV2Config config_;
    ScoreCalibrationConfig score_cfg_;
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_LATTICE_V2_SHADOW_H_
