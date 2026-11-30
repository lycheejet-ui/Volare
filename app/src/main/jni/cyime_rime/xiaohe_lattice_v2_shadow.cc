#include "xiaohe_lattice_v2_shadow.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <set>
#include <sstream>
#include <unordered_map>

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

inline int CharIdx(char c) {
    if (c >= 'a' && c <= 'z') return c - 'a';
    if (c >= 'A' && c <= 'Z') return c - 'A';
    return -1;
}

inline int64_t MicrosSince(const std::chrono::steady_clock::time_point& t0) {
    return std::chrono::duration_cast<std::chrono::microseconds>(
        std::chrono::steady_clock::now() - t0).count();
}

struct V2PathState {
    size_t pos = 0;
    std::vector<std::pair<char, char>> pairs;
    std::vector<std::string> codes;
    std::vector<ShadowEditStep> steps;
    int edit_count = 0;
    int omission_count = 0;
    int consecutive_deletes = 0;
    double acoustic_score = 0.0;
    double edit_cost = 0.0;
    double exact_bonus = 0.0;
    bool is_incomplete_tail = false;

    double PathPriority() const {
        return acoustic_score - edit_cost + exact_bonus;
    }

    std::string CanonicalKey() const {
        std::string key;
        key.reserve(8 + pairs.size() * 2);
        key = std::to_string(pos);
        key.push_back('|');
        for (const auto& p : pairs) {
            key.push_back(p.first);
            key.push_back(p.second);
        }
        return key;
    }
};

std::vector<std::pair<char, double>> ComputeEffectiveKeyProbs(
    const XiaoheLatticeDecoder& helper,
    const TouchKeyObs& obs
) {
    if (!obs.key_log_probs.empty()) {
        return obs.key_log_probs;
    }
    std::vector<std::pair<char, double>> out;
    if (CharIdx(obs.typed) < 0) return out;
    out.push_back({obs.typed, 0.0});
    constexpr double kInvTwoSigmaSq = 1.0 / (2.0 * 0.65 * 0.65);
    for (char c = 'a'; c <= 'z'; ++c) {
        if (c == obs.typed) continue;
        double d = helper.KeyDistance(obs.typed, c);
        if (d <= 1.45) {
            out.push_back({c, -d * d * kInvTwoSigmaSq});
        }
    }
    std::sort(out.begin() + 1, out.end(), [](const auto& a, const auto& b) {
        return a.second > b.second;
    });
    if (out.size() > 7) out.resize(7);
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

ShuangpinEditType ClassifyPrimaryEditType(const std::vector<ShadowEditStep>& steps) {
    if (steps.empty()) return ShuangpinEditType::EXACT_MATCH;
    int real_edits = 0;
    int omissions = 0;
    ShuangpinEditType last_real = ShuangpinEditType::EXACT_MATCH;
    for (const auto& s : steps) {
        if (s.type == ShuangpinEditType::OMIT_INITIAL_KEY || s.type == ShuangpinEditType::OMIT_FINAL_KEY) {
            omissions++;
        }
        if (s.type != ShuangpinEditType::EXACT_MATCH) {
            real_edits++;
            last_real = s.type;
        }
    }
    if (real_edits == 0) return ShuangpinEditType::EXACT_MATCH;
    if (real_edits == 1) return last_real;
    if (omissions >= 2 && omissions == real_edits) {
        return ShuangpinEditType::MULTI_SYLLABLE_OMISSION;
    }
    return ShuangpinEditType::COMBINED_EDIT_PATH;
}

std::string FormatEditTrace(const std::vector<ShadowEditStep>& steps) {
    if (steps.empty()) return "exact";
    std::string out;
    for (size_t i = 0; i < steps.size(); ++i) {
        if (i > 0) out.push_back(',');
        out += ShuangpinEditTypeName(steps[i].type);
        out.push_back(':');
        out += steps[i].from_keys;
        out += "->";
        out += steps[i].to_code;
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

struct DPPathOutcome {
    DPSegmentState best;
    bool valid = false;
};

using ProjectionSpanCache = std::unordered_map<std::string, std::vector<WordEntryProjection>>;

DPPathOutcome ScorePathV2(
    const V2PathState& path,
    const XiaoheLatticeDecoder& helper,
    const XiaoheWordSource& word_source,
    ProjectionSpanCache& span_cache,
    const std::shared_ptr<const T9NgramModel>& ngram_model,
    T9NgramModel::LoadState ngram_state,
    int32_t init_h2,
    int32_t init_h1,
    bool init_sentence_start,
    const LatticeV2Config& cfg,
    const ScoreCalibrationConfig& score_cfg,
    ShadowPerfBreakdown& perf,
    int& word_source_lookups
) {
    DPPathOutcome outcome;
    const size_t n = path.pairs.size();
    if (n == 0) return outcome;

    std::vector<std::vector<std::string>> readings(n);
    for (size_t i = 0; i < n; ++i) {
        readings[i] = helper.SyllablesForPair(path.pairs[i].first, path.pairs[i].second);
        if (readings[i].empty()) return outcome;
    }

    // Keep top-2 DP states at each syllable position to retain diversity for multi-word trigram chains.
    std::vector<std::vector<DPSegmentState>> dp(n + 1);
    DPSegmentState start_st;
    start_st.lm_score = 0.0;
    start_st.last_h2 = init_h2;
    start_st.last_h1 = init_h1;
    start_st.agg_score.ngram_model_ready = (ngram_model != nullptr && ngram_state == T9NgramModel::LoadState::kReady);
    dp[0].push_back(std::move(start_st));

    auto enumerate_span = [&](size_t start, size_t end, auto&& cb) {
        std::string buf;
        auto rec = [&](auto&& self, size_t idx) -> void {
            if (idx == end) {
                cb(buf);
                return;
            }
            const size_t prev_len = buf.size();
            for (const auto& r : readings[idx]) {
                if (idx > start) buf.push_back(' ');
                buf.append(r);
                self(self, idx + 1);
                buf.resize(prev_len);
            }
        };
        rec(rec, start);
    };

    const size_t max_span = static_cast<size_t>(std::max(1, cfg.max_word_span_syllables));
    for (size_t i = 0; i < n; ++i) {
        if (dp[i].empty()) continue;
        const size_t span_lim = std::min<size_t>(max_span, n - i);
        for (size_t len = 1; len <= span_lim; ++len) {
            enumerate_span(i, i + len, [&](const std::string& py_span) {
                auto cache_it = span_cache.find(py_span);
                if (cache_it == span_cache.end()) {
                    const auto lu_t0 = std::chrono::steady_clock::now();
                    auto rows = word_source.LookupProjected(py_span, 6);
                    perf.word_source_lookup_us += MicrosSince(lu_t0);
                    word_source_lookups++;
                    cache_it = span_cache.emplace(py_span, std::move(rows)).first;
                }
                const auto& projections = cache_it->second;
                if (projections.empty()) return;

                const size_t top_k = std::min<size_t>(3, projections.size());
                for (const auto& prev_st : dp[i]) {
                    const bool seg_bos = (i == 0) && init_sentence_start;
                    for (size_t k = 0; k < top_k; ++k) {
                        const auto& proj = projections[k];

                        const auto ds_t0 = std::chrono::steady_clock::now();
                        WordScoreComponents wsc;
                        wsc.source = proj.source;
                        wsc.calibration_status = XiaoheScoreCalibrator::DefaultStatusForSource(proj.source);
                        wsc.raw_rime_weight = proj.raw_weight;
                        wsc.calibrated_lexicon_score = proj.decoder_log_prob;
                        wsc.userdb_commit_count = proj.commit_count;
                        wsc.word_cohesion_bonus = (len >= 2)
                            ? (cfg.multi_char_cohesion_bonus * static_cast<double>(len - 1))
                            : 0.0;
                        perf.dictionary_scoring_us += MicrosSince(ds_t0);

                        const auto ng_t0 = std::chrono::steady_clock::now();
                        int32_t next_h2 = prev_st.last_h1;
                        int32_t next_h1 = T9NgramModel::kUnseen;
                        XiaoheScoreCalibrator::EvaluateWordNgram(
                            ngram_model,
                            ngram_state,
                            prev_st.last_h2,
                            prev_st.last_h1,
                            seg_bos,
                            proj.text,
                            &wsc,
                            &next_h2,
                            &next_h1
                        );
                        perf.ngram_scoring_us += MicrosSince(ng_t0);

                        const double boundary = (i == 0) ? 0.0 : -cfg.word_boundary_penalty;
                        const double step_lm = cfg.lm_weight * XiaoheScoreCalibrator::CombineWordLmScore(wsc, score_cfg) + boundary;
                        const double cand_score = prev_st.lm_score + step_lm;

                        DPSegmentState next_st;
                        next_st.lm_score = cand_score;
                        next_st.text = prev_st.text + proj.text;
                        next_st.pinyin = prev_st.pinyin.empty() ? py_span : (prev_st.pinyin + " " + py_span);
                        next_st.word_count = prev_st.word_count + 1;
                        next_st.single_chars = prev_st.single_chars + (len == 1 ? 1 : 0);
                        next_st.last_h2 = next_h2;
                        next_st.last_h1 = next_h1;

                        // Preserve dominant/attribution source metadata for diagnostics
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
                        next_st.agg_score.ngram_in_vocab =
                            (prev_st.word_count == 0) ? wsc.ngram_in_vocab : (prev_st.agg_score.ngram_in_vocab && wsc.ngram_in_vocab);
                        next_st.agg_score.ngram_bigram_hit = prev_st.agg_score.ngram_bigram_hit || wsc.ngram_bigram_hit;
                        next_st.agg_score.ngram_trigram_hit = prev_st.agg_score.ngram_trigram_hit || wsc.ngram_trigram_hit;
                        next_st.agg_score.ngram_unigram_score += wsc.ngram_unigram_score;
                        next_st.agg_score.ngram_bigram_score += wsc.ngram_bigram_score;
                        next_st.agg_score.ngram_trigram_score += wsc.ngram_trigram_score;
                        next_st.agg_score.word_cohesion_bonus += wsc.word_cohesion_bonus;

                        auto& dst = dp[i + len];
                        bool updated = false;
                        for (auto& ex : dst) {
                            if (ex.text == next_st.text) {
                                if (next_st.lm_score > ex.lm_score) ex = next_st;
                                updated = true;
                                break;
                            }
                        }
                        if (!updated) {
                            dst.push_back(std::move(next_st));
                            std::sort(dst.begin(), dst.end(), [](const DPSegmentState& a, const DPSegmentState& b) {
                                return a.lm_score > b.lm_score;
                            });
                            if (dst.size() > 2) dst.resize(2);
                        }
                    }
                }
            });
        }
    }

    if (!dp[n].empty() && !dp[n][0].text.empty() && dp[n][0].lm_score > kNegInfV2 * 0.5) {
        outcome.best = dp[n][0];
        outcome.valid = true;
    }
    return outcome;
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
    const std::string& rime_top1_text
) const {
    std::vector<TouchKeyObs> obs;
    obs.reserve(raw_keys.size());
    for (char raw : raw_keys) {
        char lc = (raw >= 'A' && raw <= 'Z') ? static_cast<char>(raw - 'A' + 'a') : raw;
        if (lc >= 'a' && lc <= 'z') {
            TouchKeyObs t;
            t.typed = lc;
            obs.push_back(std::move(t));
        }
    }
    return DecodeShadow(
        helper, obs, word_source, ngram_model, ngram_state, fuzzy_flags, left_context, raw_keys, rime_top1_text);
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
    const std::string& rime_top1_text
) const {
    const auto t_start = std::chrono::steady_clock::now();
    ShadowDecodeOutputV2 out;
    const size_t len = observations.size();
    out.raw_keys.reserve(len);
    for (const auto& o : observations) out.raw_keys.push_back(o.typed);
    if (len == 0 || !word_source.IsReady()) {
        out.perf.total_us = MicrosSince(t_start);
        return out;
    }
    (void)raw_typed_with_case;
    (void)rime_top1_text;

    const int max_edits = (len >= 8) ? config_.max_edits_long : config_.max_edits;

    std::vector<std::vector<std::pair<char, double>>> key_probs(len);
    for (size_t i = 0; i < len; ++i) {
        key_probs[i] = ComputeEffectiveKeyProbs(helper, observations[i]);
    }

    int32_t init_h2 = T9NgramModel::kUnseen;
    int32_t init_h1 = T9NgramModel::kUnseen;
    bool init_sentence_start = left_context.empty();
    if (ngram_model && ngram_state == T9NgramModel::LoadState::kReady) {
        XiaoheScoreCalibrator::ExtractHistory(*ngram_model, left_context, &init_h2, &init_h1, &init_sentence_start);
    }

    std::vector<std::vector<V2PathState>> buckets(len + 1);
    buckets[0].push_back(V2PathState{});

    auto push_state = [&](size_t next_pos, V2PathState&& st) {
        if (next_pos <= len) {
            buckets[next_pos].push_back(std::move(st));
        }
    };

    const auto lat_t0 = std::chrono::steady_clock::now();
    for (size_t pos = 0; pos < len; ++pos) {
        if (config_.budget_micros > 0 && MicrosSince(t_start) >= config_.budget_micros) {
            out.budget_exceeded = true;
            break;
        }
        auto& beam = buckets[pos];
        if (beam.empty()) continue;

        const auto prune_t0 = std::chrono::steady_clock::now();
        std::sort(beam.begin(), beam.end(), [](const V2PathState& a, const V2PathState& b) {
            return a.PathPriority() > b.PathPriority();
        });
        std::vector<V2PathState> pruned;
        pruned.reserve(std::min<size_t>(beam.size(), static_cast<size_t>(config_.beam_width)));
        std::set<std::string> seen;
        for (auto& st : beam) {
            if (seen.insert(st.CanonicalKey()).second) {
                if (static_cast<int>(pruned.size()) < config_.beam_width || st.edit_count == 0) {
                    pruned.push_back(std::move(st));
                } else {
                    out.pruned_paths++;
                }
            } else {
                out.dedup_dropped_paths++;
            }
        }
        beam.swap(pruned);
        out.perf.beam_pruning_us += MicrosSince(prune_t0);

        const TouchKeyObs& obs0 = observations[pos];
        const char k0 = obs0.typed;
        const auto& probs0 = key_probs[pos];

        for (const auto& st : beam) {
            out.beam_expansions++;
            const bool can_edit = (st.edit_count < max_edits);

            // Incomplete trailing single key at pos == len - 1
            if (pos + 1 == len) {
                int added = 0;
                for (char fc = 'a'; fc <= 'z'; ++fc) {
                    if (!helper.IsValidPair(k0, fc)) continue;
                    V2PathState next = st;
                    next.pos = len;
                    next.pairs.push_back({k0, fc});
                    next.codes.push_back(std::string(1, k0) + fc);
                    next.steps.push_back({
                        ShuangpinEditType::EXACT_MATCH,
                        static_cast<uint16_t>(pos),
                        std::string(1, k0),
                        std::string(1, k0) + fc,
                        config_.incomplete_tail_cost + 0.02 * added,
                    });
                    next.edit_cost += config_.incomplete_tail_cost + 0.02 * added;
                    next.is_incomplete_tail = true;
                    next.consecutive_deletes = 0;
                    push_state(len, std::move(next));
                    added++;
                }
                continue;
            }

            const TouchKeyObs& obs1 = observations[pos + 1];
            const char k1 = obs1.typed;
            const auto& probs1 = key_probs[pos + 1];

            // 1. Exact pair match (0 edits)
            if (helper.IsValidPair(k0, k1)) {
                V2PathState next = st;
                next.pos = pos + 2;
                next.pairs.push_back({k0, k1});
                next.codes.push_back(std::string(1, k0) + k1);
                next.exact_bonus += config_.exact_pair_bonus;
                next.consecutive_deletes = 0;
                push_state(pos + 2, std::move(next));
            }

            // 2. Fuzzy Pinyin swaps
            if (fuzzy_flags != kFuzzyNone && st.edit_count < max_edits + 1) {
                for (char fc = 'a'; fc <= 'z'; ++fc) {
                    if (FuzzyFinalMatch(k1, fc, fuzzy_flags) && helper.IsValidPair(k0, fc)) {
                        V2PathState next = st;
                        next.pos = pos + 2;
                        next.pairs.push_back({k0, fc});
                        next.codes.push_back(std::string(1, k0) + fc);
                        next.edit_cost += config_.fuzzy_cost;
                        next.steps.push_back({
                            ShuangpinEditType::FUZZY_PINYIN,
                            static_cast<uint16_t>(pos),
                            std::string(1, k0) + k1,
                            std::string(1, k0) + fc,
                            config_.fuzzy_cost,
                        });
                        next.consecutive_deletes = 0;
                        push_state(pos + 2, std::move(next));
                    }
                }
                for (char ic = 'a'; ic <= 'z'; ++ic) {
                    if (FuzzyInitialMatch(k0, ic, fuzzy_flags) && helper.IsValidPair(ic, k1)) {
                        V2PathState next = st;
                        next.pos = pos + 2;
                        next.pairs.push_back({ic, k1});
                        next.codes.push_back(std::string(1, ic) + k1);
                        next.edit_cost += config_.fuzzy_cost;
                        next.steps.push_back({
                            ShuangpinEditType::FUZZY_PINYIN,
                            static_cast<uint16_t>(pos),
                            std::string(1, k0) + k1,
                            std::string(1, ic) + k1,
                            config_.fuzzy_cost,
                        });
                        next.consecutive_deletes = 0;
                        push_state(pos + 2, std::move(next));
                    }
                }
            }

            if (!can_edit) continue;

            // 3. Neighbor substitution (initial & final)
            for (const auto& p0 : probs0) {
                char c1 = p0.first;
                if (c1 == k0 || !helper.IsValidPair(c1, k1)) continue;
                V2PathState next = st;
                next.pos = pos + 2;
                next.pairs.push_back({c1, k1});
                next.codes.push_back(std::string(1, c1) + k1);
                next.edit_count += 1;
                next.acoustic_score += config_.touch_weight * p0.second;
                double icost = config_.sub_initial_cost;
                if (obs0.drift_norm >= 0.35) icost = std::max(1.20, icost - config_.high_drift_sub_discount);
                next.edit_cost += icost;
                next.steps.push_back({
                    ShuangpinEditType::NEIGHBOR_SUBSTITUTION,
                    static_cast<uint16_t>(pos),
                    std::string(1, k0) + k1,
                    std::string(1, c1) + k1,
                    icost,
                });
                next.consecutive_deletes = 0;
                push_state(pos + 2, std::move(next));
            }
            for (const auto& p1 : probs1) {
                char c2 = p1.first;
                if (c2 == k1 || !helper.IsValidPair(k0, c2)) continue;
                V2PathState next = st;
                next.pos = pos + 2;
                next.pairs.push_back({k0, c2});
                next.codes.push_back(std::string(1, k0) + c2);
                next.edit_count += 1;
                next.acoustic_score += config_.touch_weight * p1.second;
                double fcost = config_.sub_final_cost;
                if (obs1.drift_norm >= 0.35) fcost = std::max(1.20, fcost - config_.high_drift_sub_discount);
                next.edit_cost += fcost;
                next.steps.push_back({
                    ShuangpinEditType::NEIGHBOR_SUBSTITUTION,
                    static_cast<uint16_t>(pos),
                    std::string(1, k0) + k1,
                    std::string(1, k0) + c2,
                    fcost,
                });
                next.consecutive_deletes = 0;
                push_state(pos + 2, std::move(next));
            }
            if (st.edit_count + 2 <= max_edits && !helper.IsValidPair(k0, k1)) {
                size_t lim0 = std::min<size_t>(3, probs0.size());
                size_t lim1 = std::min<size_t>(3, probs1.size());
                for (size_t a = 1; a < lim0; ++a) {
                    for (size_t b = 1; b < lim1; ++b) {
                        char c1 = probs0[a].first;
                        char c2 = probs1[b].first;
                        if (!helper.IsValidPair(c1, c2)) continue;
                        V2PathState next = st;
                        next.pos = pos + 2;
                        next.pairs.push_back({c1, c2});
                        next.codes.push_back(std::string(1, c1) + c2);
                        next.edit_count += 2;
                        next.acoustic_score += config_.touch_weight * (probs0[a].second + probs1[b].second);
                        double step_c = config_.sub_initial_cost + config_.sub_final_cost;
                        next.edit_cost += step_c;
                        next.steps.push_back({
                            ShuangpinEditType::NEIGHBOR_SUBSTITUTION,
                            static_cast<uint16_t>(pos),
                            std::string(1, k0) + k1,
                            std::string(1, c1) + c2,
                            step_c,
                        });
                        next.consecutive_deletes = 0;
                        push_state(pos + 2, std::move(next));
                    }
                }
            }
            // Note: structural edits (kEditOmitInitial, kEditOmitFinal, kEditDuplicateKey,
            // kEditIntraSwap, kEditCrossSwap, kEditMultiOmission, kEditCombinedPath) will be
            // added under config_.enabled_structural_mask in Commit C.
            (void)kEditOmitInitial;
        }
    }
    out.perf.lattice_expansion_us = std::max<int64_t>(0, MicrosSince(lat_t0) - out.perf.beam_pruning_us);

    auto& completed = buckets[len];
    const auto final_prune_t0 = std::chrono::steady_clock::now();
    std::sort(completed.begin(), completed.end(), [](const V2PathState& a, const V2PathState& b) {
        return a.PathPriority() > b.PathPriority();
    });
    std::vector<V2PathState> top_paths;
    std::set<std::string> seen_final;
    for (auto& st : completed) {
        if (!seen_final.insert(st.CanonicalKey()).second) {
            out.dedup_dropped_paths++;
            continue;
        }
        if (static_cast<int>(top_paths.size()) < config_.max_path_candidates || st.edit_count == 0) {
            top_paths.push_back(std::move(st));
        } else {
            out.pruned_paths++;
        }
    }
    out.perf.beam_pruning_us += MicrosSince(final_prune_t0);

    ProjectionSpanCache span_cache;
    std::unordered_map<std::string, ShadowCandidateV2> best_by_text;
    double best_exact_score = kNegInfV2;
    bool exact_valid = false;
    bool exact_fragmented = false;

    for (const auto& st : top_paths) {
        if (config_.budget_micros > 0 && MicrosSince(t_start) >= config_.budget_micros) {
            out.budget_exceeded = true;
            break;
        }
        DPPathOutcome dp = ScorePathV2(
            st, helper, word_source, span_cache, ngram_model, ngram_state,
            init_h2, init_h1, init_sentence_start, config_, score_cfg_,
            out.perf, out.word_source_lookups
        );
        if (!dp.valid) continue;

        const double acoustic = st.PathPriority();
        const double total = acoustic + dp.best.lm_score;
        const bool is_corr = (st.edit_count > 0);

        if (!is_corr) {
            exact_valid = true;
            if (total > best_exact_score) {
                best_exact_score = total;
                exact_fragmented = (st.pairs.size() >= 2 && dp.best.single_chars >= static_cast<int>(st.pairs.size()));
            }
        }

        ShadowCandidateV2 cand;
        cand.text = dp.best.text;
        cand.pinyin = dp.best.pinyin;
        for (size_t i = 0; i < st.codes.size(); ++i) {
            if (i > 0) cand.xiaohe_codes.push_back(' ');
            cand.xiaohe_codes += st.codes[i];
        }
        cand.edit_steps = st.steps;
        cand.primary_edit_type = ClassifyPrimaryEditType(st.steps);
        cand.edit_trace = FormatEditTrace(st.steps);
        cand.edit_count = st.edit_count;
        cand.is_corrected = is_corr;
        cand.is_incomplete_tail = st.is_incomplete_tail;
        cand.score = dp.best.agg_score;
        cand.score.acoustic_touch_score = st.acoustic_score + st.exact_bonus;
        cand.score.edit_cost = st.edit_cost;
        cand.score.total_shadow_score = total;

        const auto dedup_t0 = std::chrono::steady_clock::now();
        auto it = best_by_text.find(cand.text);
        if (it == best_by_text.end()) {
            best_by_text.emplace(cand.text, std::move(cand));
        } else {
            out.dedup_dropped_candidates++;
            if (cand.score.total_shadow_score > it->second.score.total_shadow_score) {
                it->second = std::move(cand);
            }
        }
        out.perf.candidate_dedup_us += MicrosSince(dedup_t0);
    }

    const auto snap_t0 = std::chrono::steady_clock::now();
    std::vector<ShadowCandidateV2> ranked;
    ranked.reserve(best_by_text.size());
    for (auto& kv : best_by_text) ranked.push_back(std::move(kv.second));

    std::sort(ranked.begin(), ranked.end(), [&](const ShadowCandidateV2& a, const ShadowCandidateV2& b) {
        auto effective_score = [&](const ShadowCandidateV2& c) {
            if (!exact_valid || !c.is_corrected) return c.score.total_shadow_score;
            double margin = exact_fragmented
                ? config_.fragmented_exact_override_margin
                : (config_.exact_override_base_margin +
                   config_.exact_override_per_edit_margin * std::max(0, c.edit_count - 1));
            if (c.score.total_shadow_score - best_exact_score <= margin) {
                return std::min(c.score.total_shadow_score, best_exact_score - 0.01);
            }
            return c.score.total_shadow_score;
        };
        double sa = effective_score(a);
        double sb = effective_score(b);
        if (sa != sb) return sa > sb;
        if (a.is_corrected != b.is_corrected) return !a.is_corrected;
        return a.score.total_shadow_score > b.score.total_shadow_score;
    });

    if (static_cast<int>(ranked.size()) > config_.max_results) {
        ranked.resize(static_cast<size_t>(config_.max_results));
    }

    out.exact_path_valid = exact_valid;
    out.top1_is_correction = !ranked.empty() && ranked.front().is_corrected;
    out.candidates = std::move(ranked);
    out.perf.snapshot_construction_us = MicrosSince(snap_t0);
    out.perf.total_us = MicrosSince(t_start);
    return out;
}

}  // namespace volare
