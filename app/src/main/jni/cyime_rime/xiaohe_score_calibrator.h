#ifndef VOLARE_XIAOHE_SCORE_CALIBRATOR_H_
#define VOLARE_XIAOHE_SCORE_CALIBRATOR_H_

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>

#include "t9_ngram_model.h"
#include "xiaohe_word_source.h"

namespace volare {

enum class CalibrationStatus : uint8_t {
    kCorpusExact = 0,               // Corpus-exact ln(raw / Z_rime_ice) from static dictionary weights
    kCalibrationFitted = 1,         // Parameters fitted on Phase 2A/2B calibration split only
    kUncalibratedConservative = 2,  // Conservative monotonic fallback (no real longitudinal tick telemetry)
};

const char* CalibrationStatusName(CalibrationStatus status);

// Explainable, per-component shadow score breakdown for every candidate/word step.
struct WordScoreComponents {
    XiaoheWordSourceKind source = XiaoheWordSourceKind::kUnknown;
    CalibrationStatus calibration_status = CalibrationStatus::kUncalibratedConservative;
    double raw_rime_weight = 0.0;
    double calibrated_lexicon_score = -21.5;
    int32_t userdb_commit_count = 0;

    bool ngram_model_ready = false;
    // False when neutral ranking weights bypass model queries. The remaining N-gram
    // fields are then unset, even when the mapped model is available.
    bool ngram_features_evaluated = false;
    bool ngram_in_vocab = false;
    bool ngram_bigram_hit = false;
    bool ngram_trigram_hit = false;
    double ngram_unigram_score = 0.0;   // ln P_uni(w)
    double ngram_bigram_score = 0.0;    // ln P_2(w | h1) - ln P_uni(w) (pure conditional bigram delta)
    double ngram_trigram_score = 0.0;   // ln P_3(w | h2, h1) - ln P_2(w | h1) (pure trigram delta)

    double acoustic_touch_score = 0.0;
    double edit_cost = 0.0;
    double word_cohesion_bonus = 0.0;
    double total_shadow_score = 0.0;
};

struct ScoreCalibrationConfig {
    // Rime compiled static table normalization:
    // Sum of raw weights across 8105 + base + ext + tencent + cyime_terms = 5.2735e9, ln(Z) = 22.3859.
    double rime_static_log_z = 22.3859;
    double rime_static_min_lp = -21.5;
    double rime_static_max_lp = -3.2;
    double weightless_entry_lp = -21.5;

    // Google Pinyin / user Cell Pack channel (empirical weights ~50..50000 -> raw ln ~3.9..10.8):
    // Mapped onto [-15.5, -9.8] so valid cell phrases beat fragmented single chars cleanly
    // without hijacking frequent everyday 2-char words (~-7.3).
    double cell_pack_intercept = -15.20;
    double cell_pack_slope = 0.45;
    double cell_pack_min_lp = -15.5;
    double cell_pack_max_lp = -9.8;

    // Rime UserDB channel (UNCALIBRATED conservative floor; commit_count never treated as probability):
    // raw_rime_weight is ln(formula_p) + credibility (~ -14..-1.5).
    double userdb_base_shift = -5.5;
    double userdb_base_min_lp = -13.5;
    double userdb_base_max_lp = -6.8;
    // Reserved for old diagnostic config readers. Rime formula_p owns commit evidence.
    double userdb_log_commit_scale = 0.0;
    int32_t userdb_commit_cap = 32;
    double userdb_final_min_lp = -13.5;
    double userdb_final_max_lp = -5.6;

    // OOV / fallback per syllable penalty (UNCALIBRATED).
    double oov_per_syllable_lp = -22.5;

    // Non-double-counting N-gram combination:
    // Prior = (1 - ngram_unigram_alpha) * calibrated_lexicon_score + ngram_unigram_alpha * ngram_unigram_score
    // (only blended when source == RIME_STATIC_DICT and word is in T9NgramModel vocab).
    // Conditional transitions add bounded delta_2 and delta_3 gains.
    // Keep model availability visible while neutral weights bypass ranking queries.
    // Direct diagnostic queries remain available for model validation.
    double ngram_unigram_alpha = 0.0;
    double ngram_bigram_weight = 0.0;
    // No trusted production trigram corpus is bundled. Explicit experiments may override.
    double ngram_trigram_weight = 0.0;
    double ngram_delta_min = -4.0;
    double ngram_delta_max = 6.0;
    double ngram_tri_delta_min = -3.0;
};

const ScoreCalibrationConfig& DefaultScoreCalibrationConfig();

class XiaoheScoreCalibrator {
public:
    static CalibrationStatus DefaultStatusForSource(XiaoheWordSourceKind source);

    static double CalibrateLexiconScore(
        XiaoheWordSourceKind source,
        double raw_rime_weight,
        int32_t commit_count = 0,
        size_t syllable_count = 1,
        const ScoreCalibrationConfig& cfg = DefaultScoreCalibrationConfig()
    );

    static void CalibrateProjection(
        WordEntryProjection& projection,
        const ScoreCalibrationConfig& cfg = DefaultScoreCalibrationConfig()
    );

    static void ExtractHistory(
        const T9NgramModel& model,
        const std::string& left_context,
        int32_t* out_h2,
        int32_t* out_h1,
        bool* out_sentence_start
    );

    // Evaluates pure unigram, pure conditional bigram delta, and pure conditional trigram delta
    // without modifying lexicon prior or double-counting word frequency.
    // Advances out_h2 / out_h1 to the trailing word ids of `word`.
    static void EvaluateWordNgram(
        const std::shared_ptr<const T9NgramModel>& model,
        T9NgramModel::LoadState model_state,
        int32_t h2,
        int32_t h1,
        bool sentence_start,
        const std::string& word,
        WordScoreComponents* out_components,
        int32_t* out_next_h2 = nullptr,
        int32_t* out_next_h1 = nullptr
    );

    // Ensures `projection` holds current model->InstanceId() word IDs (computing once
    // per projection & model instance), returning true when inline IDs are usable.
    static bool EnsureProjectionNgramIds(
        const T9NgramModel& model,
        const WordEntryProjection& projection
    );

    // Pre-indexed variant of EvaluateWordNgram avoiding repeated T9NgramModel::Id()
    // hashing and Decompose() allocations while preserving identical scoring semantics.
    static void EvaluateProjectionNgram(
        const std::shared_ptr<const T9NgramModel>& model,
        T9NgramModel::LoadState model_state,
        int32_t h2,
        int32_t h1,
        bool sentence_start,
        const WordEntryProjection& projection,
        WordScoreComponents* out_components,
        int32_t* out_next_h2 = nullptr,
        int32_t* out_next_h1 = nullptr
    );

    // Whether querying model features can affect the combined ranking score.
    static bool HasNgramRankingContribution(
        const ScoreCalibrationConfig& cfg = DefaultScoreCalibrationConfig()
    );

    // Computes non-double-counting combined LM score for a single word entry.
    static double CombineWordLmScore(
        const WordScoreComponents& c,
        const ScoreCalibrationConfig& cfg = DefaultScoreCalibrationConfig()
    );
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_SCORE_CALIBRATOR_H_
