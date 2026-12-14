#include "xiaohe_score_calibrator.h"

#include <algorithm>
#include <cmath>
#include <vector>

namespace volare {
namespace {

double ClampDouble(double v, double lo, double hi) {
    if (!std::isfinite(v)) return lo;
    return std::max(lo, std::min(hi, v));
}

uint32_t DecodeUtf8Cp(const std::string& s, size_t& pos) {
    const unsigned char c0 = static_cast<unsigned char>(s[pos]);
    if (c0 < 0x80) {
        pos += 1;
        return c0;
    }
    if ((c0 & 0xE0) == 0xC0 && pos + 1 < s.size()) {
        uint32_t cp = ((c0 & 0x1Fu) << 6) | (static_cast<unsigned char>(s[pos + 1]) & 0x3Fu);
        pos += 2;
        return cp;
    }
    if ((c0 & 0xF0) == 0xE0 && pos + 2 < s.size()) {
        uint32_t cp = ((c0 & 0x0Fu) << 12) |
                      ((static_cast<unsigned char>(s[pos + 1]) & 0x3Fu) << 6) |
                      (static_cast<unsigned char>(s[pos + 2]) & 0x3Fu);
        pos += 3;
        return cp;
    }
    if ((c0 & 0xF8) == 0xF0 && pos + 3 < s.size()) {
        uint32_t cp = ((c0 & 0x07u) << 18) |
                      ((static_cast<unsigned char>(s[pos + 1]) & 0x3Fu) << 12) |
                      ((static_cast<unsigned char>(s[pos + 2]) & 0x3Fu) << 6) |
                      (static_cast<unsigned char>(s[pos + 3]) & 0x3Fu);
        pos += 4;
        return cp;
    }
    pos += 1;
    return 0xFFFDu;
}

bool IsHanCp(uint32_t cp) {
    return (cp >= 0x4E00u && cp <= 0x9FFFu) ||
           (cp >= 0x3400u && cp <= 0x4DBFu) ||
           (cp >= 0x20000u && cp <= 0x2CEAFu);
}

bool IsSentenceEndCp(uint32_t cp) {
    return cp == '.' || cp == '!' || cp == '?' ||
           cp == 0x3002u /* 。 */ || cp == 0xFF01u /* ！ */ || cp == 0xFF1Fu /* ？ */;
}

}  // namespace

const char* CalibrationStatusName(CalibrationStatus status) {
    switch (status) {
        case CalibrationStatus::kCorpusExact:
            return "CORPUS_EXACT";
        case CalibrationStatus::kCalibrationFitted:
            return "CALIBRATION_FITTED";
        case CalibrationStatus::kUncalibratedConservative:
        default:
            return "UNCALIBRATED";
    }
}

const ScoreCalibrationConfig& DefaultScoreCalibrationConfig() {
    static const ScoreCalibrationConfig kCfg;
    return kCfg;
}

CalibrationStatus XiaoheScoreCalibrator::DefaultStatusForSource(XiaoheWordSourceKind source) {
    switch (source) {
        case XiaoheWordSourceKind::kRimeStaticDict:
        case XiaoheWordSourceKind::kHostTestLexicon:
            return CalibrationStatus::kCorpusExact;
        case XiaoheWordSourceKind::kRimeCellPack:
            return CalibrationStatus::kCalibrationFitted;
        case XiaoheWordSourceKind::kRimeUserDb:
        case XiaoheWordSourceKind::kOovFallback:
        case XiaoheWordSourceKind::kUnknown:
        default:
            return CalibrationStatus::kUncalibratedConservative;
    }
}

double XiaoheScoreCalibrator::CalibrateLexiconScore(
    XiaoheWordSourceKind source,
    double raw_rime_weight,
    int32_t commit_count,
    size_t syllable_count,
    const ScoreCalibrationConfig& cfg
) {
    switch (source) {
        case XiaoheWordSourceKind::kRimeStaticDict: {
            // Compiled Table stores ln(raw_weight), or ln(DBL_EPSILON) ~= -36.04 when raw_weight <= 0.
            if (!std::isfinite(raw_rime_weight) || raw_rime_weight <= -30.0) {
                return cfg.weightless_entry_lp;
            }
            return ClampDouble(
                raw_rime_weight - cfg.rime_static_log_z,
                cfg.rime_static_min_lp,
                cfg.rime_static_max_lp
            );
        }
        case XiaoheWordSourceKind::kRimeCellPack: {
            if (!std::isfinite(raw_rime_weight) || raw_rime_weight <= -30.0) {
                return cfg.cell_pack_min_lp;
            }
            const double w = ClampDouble(raw_rime_weight, 0.0, 12.0);
            return ClampDouble(
                cfg.cell_pack_intercept + cfg.cell_pack_slope * w,
                cfg.cell_pack_min_lp,
                cfg.cell_pack_max_lp
            );
        }
        case XiaoheWordSourceKind::kRimeUserDb: {
            // Rime formula_p already contains commit_count and decay evidence. Keep that
            // single calibrated personal prior. Adding log(commit_count) here would count
            // the same commits twice, even when the word source UserBonus is zero.
            (void)commit_count;
            const double base = ClampDouble(
                raw_rime_weight + cfg.userdb_base_shift,
                cfg.userdb_base_min_lp,
                cfg.userdb_base_max_lp
            );
            return ClampDouble(base, cfg.userdb_final_min_lp, cfg.userdb_final_max_lp);
        }
        case XiaoheWordSourceKind::kHostTestLexicon: {
            return ClampDouble(raw_rime_weight, -22.5, cfg.rime_static_max_lp);
        }
        case XiaoheWordSourceKind::kOovFallback:
        case XiaoheWordSourceKind::kUnknown:
        default: {
            const size_t n = std::max<size_t>(1, syllable_count);
            return cfg.oov_per_syllable_lp * static_cast<double>(n);
        }
    }
}

void XiaoheScoreCalibrator::CalibrateProjection(
    WordEntryProjection& projection,
    const ScoreCalibrationConfig& cfg
) {
    size_t syls = 1;
    if (!projection.pinyin.empty()) {
        syls = 1;
        for (char c : projection.pinyin) {
            if (c == ' ') syls++;
        }
    }
    projection.decoder_log_prob = CalibrateLexiconScore(
        projection.source,
        projection.raw_weight,
        projection.commit_count,
        syls,
        cfg
    );
}

void XiaoheScoreCalibrator::ExtractHistory(
    const T9NgramModel& model,
    const std::string& left_context,
    int32_t* out_h2,
    int32_t* out_h1,
    bool* out_sentence_start
) {
    if (out_h2) *out_h2 = T9NgramModel::kUnseen;
    if (out_h1) *out_h1 = T9NgramModel::kUnseen;
    if (out_sentence_start) *out_sentence_start = false;

    if (left_context.empty()) {
        if (out_sentence_start) *out_sentence_start = true;
        return;
    }

    struct SpanCp {
        size_t start;
        size_t end;
        uint32_t cp;
    };
    std::vector<SpanCp> cps;
    size_t pos = 0;
    while (pos < left_context.size()) {
        const size_t st = pos;
        const uint32_t cp = DecodeUtf8Cp(left_context, pos);
        cps.push_back({st, pos, cp});
    }
    size_t last = cps.size();
    while (last > 0 && (cps[last - 1].cp == ' ' || cps[last - 1].cp == '\t' || cps[last - 1].cp == '\n')) {
        --last;
    }
    if (last == 0 || IsSentenceEndCp(cps[last - 1].cp)) {
        if (out_sentence_start) *out_sentence_start = true;
        return;
    }

    size_t han_start = last;
    while (han_start > 0 && IsHanCp(cps[han_start - 1].cp)) {
        --han_start;
    }
    if (han_start >= last) {
        return;
    }

    const std::string han_suffix = left_context.substr(
        cps[han_start].start,
        cps[last - 1].end - cps[han_start].start
    );
    std::vector<int32_t> ctx_parts;
    model.Decompose(han_suffix, &ctx_parts);
    if (ctx_parts.empty()) return;
    if (out_h1) *out_h1 = ctx_parts.back();
    if (out_h2 && ctx_parts.size() >= 2) {
        *out_h2 = ctx_parts[ctx_parts.size() - 2];
    }
}

void XiaoheScoreCalibrator::EvaluateWordNgram(
    const std::shared_ptr<const T9NgramModel>& model,
    T9NgramModel::LoadState model_state,
    int32_t h2,
    int32_t h1,
    bool sentence_start,
    const std::string& word,
    WordScoreComponents* out_components,
    int32_t* out_next_h2,
    int32_t* out_next_h1
) {
    if (out_next_h2) *out_next_h2 = h1;
    if (out_next_h1) *out_next_h1 = T9NgramModel::kUnseen;
    if (!out_components) return;

    out_components->ngram_model_ready = (model != nullptr && model_state == T9NgramModel::LoadState::kReady);
    out_components->ngram_features_evaluated = out_components->ngram_model_ready && !word.empty();
    out_components->ngram_in_vocab = false;
    out_components->ngram_bigram_hit = false;
    out_components->ngram_trigram_hit = false;
    out_components->ngram_unigram_score = 0.0;
    out_components->ngram_bigram_score = 0.0;
    out_components->ngram_trigram_score = 0.0;

    if (!out_components->ngram_model_ready || word.empty()) {
        return;
    }

    const int32_t wid = model->Id(word);
    out_components->ngram_in_vocab = (wid != T9NgramModel::kUnseen);

    std::vector<int32_t> parts;
    if (wid != T9NgramModel::kUnseen) {
        parts.push_back(wid);
    } else {
        model->Decompose(word, &parts);
    }
    if (parts.empty()) return;

    int32_t next2 = T9NgramModel::kUnseen;
    int32_t next1 = T9NgramModel::kUnseen;
    const double uni = model->Chain(
        T9NgramModel::kUnseen,
        T9NgramModel::kUnseen,
        /*first=*/true,
        /*sentence_start=*/false,
        parts,
        &next2,
        &next1
    );
    out_components->ngram_unigram_score = uni;

    double bi_chain = uni;
    if (h1 != T9NgramModel::kUnseen) {
        bi_chain = model->Chain(
            T9NgramModel::kUnseen,
            h1,
            /*first=*/false,
            /*sentence_start=*/false,
            parts,
            &next2,
            &next1
        );
        out_components->ngram_bigram_score = bi_chain - uni;
        out_components->ngram_bigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasBigram(h1, parts[0]);
    } else if (sentence_start) {
        bi_chain = model->Chain(
            T9NgramModel::kUnseen,
            T9NgramModel::kUnseen,
            /*first=*/true,
            /*sentence_start=*/true,
            parts,
            &next2,
            &next1
        );
        out_components->ngram_bigram_score = bi_chain - uni;
        out_components->ngram_bigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasBigram(model->Bos(), parts[0]);
    }

    if (h2 != T9NgramModel::kUnseen && h1 != T9NgramModel::kUnseen) {
        const double tri_chain = model->Chain(
            h2,
            h1,
            /*first=*/false,
            /*sentence_start=*/false,
            parts,
            &next2,
            &next1
        );
        out_components->ngram_trigram_score = tri_chain - bi_chain;
        out_components->ngram_trigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasTrigram(h2, h1, parts[0]);
    }

    if (out_next_h2) *out_next_h2 = next2;
    if (out_next_h1) *out_next_h1 = next1;
}

bool XiaoheScoreCalibrator::EnsureProjectionNgramIds(
    const T9NgramModel& model,
    const WordEntryProjection& projection
) {
    const uint64_t inst = model.InstanceId();
    if (inst != 0 && projection.ngram_model_instance_id == inst) {
        return projection.ngram_parts_count > 0 &&
               projection.ngram_parts_count <= WordEntryProjection::kMaxInlineNgramParts;
    }
    if (projection.text.empty()) {
        projection.ngram_model_instance_id = inst;
        projection.ngram_parts_count = 0;
        projection.ngram_in_vocab = false;
        return false;
    }

    const int32_t wid = model.Id(projection.text);
    if (wid != T9NgramModel::kUnseen) {
        projection.ngram_in_vocab = true;
        projection.ngram_parts[0] = wid;
        projection.ngram_parts_count = 1;
        projection.ngram_model_instance_id = inst;
        return true;
    }

    std::vector<int32_t> parts;
    model.Decompose(projection.text, &parts);
    projection.ngram_in_vocab = false;
    projection.ngram_model_instance_id = inst;
    if (parts.empty()) {
        projection.ngram_parts_count = 0;
        return false;
    }
    if (parts.size() > WordEntryProjection::kMaxInlineNgramParts) {
        projection.ngram_parts_count = WordEntryProjection::kDecomposeOverflowSentinel;
        return false;
    }
    projection.ngram_parts_count = static_cast<uint8_t>(parts.size());
    for (size_t i = 0; i < parts.size(); ++i) {
        projection.ngram_parts[i] = parts[i];
    }
    return true;
}

void XiaoheScoreCalibrator::EvaluateProjectionNgram(
    const std::shared_ptr<const T9NgramModel>& model,
    T9NgramModel::LoadState model_state,
    int32_t h2,
    int32_t h1,
    bool sentence_start,
    const WordEntryProjection& projection,
    WordScoreComponents* out_components,
    int32_t* out_next_h2,
    int32_t* out_next_h1
) {
    if (out_next_h2) *out_next_h2 = h1;
    if (out_next_h1) *out_next_h1 = T9NgramModel::kUnseen;
    if (!out_components) return;

    const bool ready = (model != nullptr && model_state == T9NgramModel::LoadState::kReady);
    out_components->ngram_features_evaluated = ready && !projection.text.empty();
    if (!ready || projection.text.empty()) {
        out_components->ngram_model_ready = ready;
        out_components->ngram_in_vocab = false;
        out_components->ngram_bigram_hit = false;
        out_components->ngram_trigram_hit = false;
        out_components->ngram_unigram_score = 0.0;
        out_components->ngram_bigram_score = 0.0;
        out_components->ngram_trigram_score = 0.0;
        return;
    }

    if (!EnsureProjectionNgramIds(*model, projection)) {
        if (projection.ngram_parts_count == WordEntryProjection::kDecomposeOverflowSentinel) {
            EvaluateWordNgram(model, model_state, h2, h1, sentence_start,
                              projection.text, out_components, out_next_h2, out_next_h1);
            return;
        }
        out_components->ngram_model_ready = true;
        out_components->ngram_in_vocab = false;
        out_components->ngram_bigram_hit = false;
        out_components->ngram_trigram_hit = false;
        out_components->ngram_unigram_score = 0.0;
        out_components->ngram_bigram_score = 0.0;
        out_components->ngram_trigram_score = 0.0;
        return;
    }

    const int32_t* parts = projection.ngram_parts;
    const size_t count = projection.ngram_parts_count;

    out_components->ngram_model_ready = true;
    out_components->ngram_in_vocab = projection.ngram_in_vocab;
    out_components->ngram_bigram_hit = false;
    out_components->ngram_trigram_hit = false;
    out_components->ngram_unigram_score = 0.0;
    out_components->ngram_bigram_score = 0.0;
    out_components->ngram_trigram_score = 0.0;

    int32_t next2 = T9NgramModel::kUnseen;
    int32_t next1 = T9NgramModel::kUnseen;
    const double uni = model->ChainSpan(
        T9NgramModel::kUnseen,
        T9NgramModel::kUnseen,
        /*first=*/true,
        /*sentence_start=*/false,
        parts,
        count,
        &next2,
        &next1
    );
    out_components->ngram_unigram_score = uni;

    double bi_chain = uni;
    if (h1 != T9NgramModel::kUnseen) {
        bi_chain = model->ChainSpan(
            T9NgramModel::kUnseen,
            h1,
            /*first=*/false,
            /*sentence_start=*/false,
            parts,
            count,
            &next2,
            &next1
        );
        out_components->ngram_bigram_score = bi_chain - uni;
        out_components->ngram_bigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasBigram(h1, parts[0]);
    } else if (sentence_start) {
        bi_chain = model->ChainSpan(
            T9NgramModel::kUnseen,
            T9NgramModel::kUnseen,
            /*first=*/true,
            /*sentence_start=*/true,
            parts,
            count,
            &next2,
            &next1
        );
        out_components->ngram_bigram_score = bi_chain - uni;
        out_components->ngram_bigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasBigram(model->Bos(), parts[0]);
    }

    if (h2 != T9NgramModel::kUnseen && h1 != T9NgramModel::kUnseen) {
        const double tri_chain = model->ChainSpan(
            h2,
            h1,
            /*first=*/false,
            /*sentence_start=*/false,
            parts,
            count,
            &next2,
            &next1
        );
        out_components->ngram_trigram_score = tri_chain - bi_chain;
        out_components->ngram_trigram_hit = (parts[0] != T9NgramModel::kUnseen) && model->HasTrigram(h2, h1, parts[0]);
    }

    if (out_next_h2) *out_next_h2 = next2;
    if (out_next_h1) *out_next_h1 = next1;
}

bool XiaoheScoreCalibrator::HasNgramRankingContribution(const ScoreCalibrationConfig& cfg) {
    return ClampDouble(cfg.ngram_unigram_alpha, 0.0, 0.5) > 0.0 ||
           cfg.ngram_bigram_weight != 0.0 || cfg.ngram_trigram_weight != 0.0;
}

double XiaoheScoreCalibrator::CombineWordLmScore(
    const WordScoreComponents& c,
    const ScoreCalibrationConfig& cfg
) {
    if (!HasNgramRankingContribution(cfg)) {
        return c.calibrated_lexicon_score + c.word_cohesion_bonus;
    }
    // Non-double-counting convex combination of static lexicon frequency and N-gram unigram prior.
    double prior = c.calibrated_lexicon_score;
    if (c.ngram_model_ready &&
        c.ngram_in_vocab &&
        (c.source == XiaoheWordSourceKind::kRimeStaticDict || c.source == XiaoheWordSourceKind::kHostTestLexicon)) {
        const double a = ClampDouble(cfg.ngram_unigram_alpha, 0.0, 0.5);
        prior = (1.0 - a) * c.calibrated_lexicon_score + a * c.ngram_unigram_score;
    }

    if (!c.ngram_model_ready) {
        return prior + c.word_cohesion_bonus;
    }

    const double bi_gain = ClampDouble(c.ngram_bigram_score, cfg.ngram_delta_min, cfg.ngram_delta_max);
    const double tri_gain = ClampDouble(c.ngram_trigram_score, cfg.ngram_tri_delta_min, cfg.ngram_delta_max);
    return prior +
           cfg.ngram_bigram_weight * bi_gain +
           cfg.ngram_trigram_weight * tri_gain +
           c.word_cohesion_bonus;
}

}  // namespace volare
