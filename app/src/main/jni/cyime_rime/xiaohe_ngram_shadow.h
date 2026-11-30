#ifndef VOLARE_XIAOHE_NGRAM_SHADOW_H_
#define VOLARE_XIAOHE_NGRAM_SHADOW_H_

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

#include "t9_ngram_model.h"

namespace volare {

// Strictly read-only Shadow Evaluation score record from T9NgramModel.
// NEVER injected into DecodedCandidate::total_score or production Top-1 in Phase 2A.
struct ShadowNgramScore {
    std::string text;
    T9NgramModel::LoadState model_state = T9NgramModel::LoadState::kUninitialized;
    bool model_ready = false;
    int32_t word_id = T9NgramModel::kUnseen;
    int32_t parts_count = 0;
    double unigram_ln = 0.0;       // Start(id, false) or chain without context
    double bos_ln = 0.0;           // Start(id, true) or chain from <s>
    double no_context_ln = 0.0;    // Chain with kUnseen histories, sentence_start=false
    double context_ln = 0.0;       // Chain conditioned on left_context
    double context_delta_ln = 0.0; // context_ln - no_context_ln
    int64_t latency_us = 0;
};

class XiaoheNgramShadowEvaluator {
public:
    // Evaluates candidates using T9NgramModel::Open(model_path).
    // Uses zero syscalls on hot path; gracefully degrades when model is absent or failed.
    static std::vector<ShadowNgramScore> Evaluate(
        const std::string& model_path,
        const std::string& left_context,
        const std::vector<std::string>& candidate_texts
    );

    static ShadowNgramScore EvaluateOne(
        const std::shared_ptr<const T9NgramModel>& model,
        T9NgramModel::LoadState state,
        const std::string& left_context,
        const std::string& text
    );
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_NGRAM_SHADOW_H_
