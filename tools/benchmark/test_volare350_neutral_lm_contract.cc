#include "xiaohe_lattice_v2_shadow.h"
#include <cassert>
#include <iostream>
using namespace volare;
int main(int argc, char** argv) {
    assert(argc == 2);
    auto model = T9NgramModel::Open(argv[1]);
    assert(model);
    ScoreCalibrationConfig score;
    assert(!XiaoheScoreCalibrator::HasNgramRankingContribution(score));
    XiaoheLexicon lex;
    lex.AddWord("wo men", "我们", 7000000);
    lex.AddWord("jin tian", "今天", 3000000);
    lex.AddWord("wan shang", "晚上", 3000000);
    lex.AddWord("yi qi", "一起", 3000000);
    lex.AddWord("xue xi", "学习", 3000000);
    lex.AddWord("ce shi", "测试", 3000000);
    lex.Finalize();
    HostWordSource source(lex);
    XiaoheLatticeDecoder helper;
    ShuangpinLatticeV2ShadowDecoder decoder;
    auto cfg = decoder.Config(); cfg.budget_micros = 0; decoder.SetConfig(cfg);
    const std::string raw = "womfjbtmwjuhyiqixtxiceui";
    std::shared_ptr<const XiaoheIncrementalCache> cache, next;
    for (const std::string& keys : {raw, raw.substr(0, raw.size()-1), raw + raw}) {
        auto off = decoder.DecodeShadowKeys(helper, keys, source, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "今天");
        auto mapped = decoder.DecodeShadowKeys(helper, keys, source, model, T9NgramModel::LoadState::kReady, kFuzzyNone, "今天", "", cache, &next);
        assert(!mapped.candidates.empty());
        assert(mapped.candidates.size() == off.candidates.size());
        assert(mapped.perf.ngram_scoring_us == 0);
        for (size_t i = 0; i < off.candidates.size(); ++i) {
            const auto& a = off.candidates[i]; const auto& b = mapped.candidates[i];
            assert(a.text == b.text && a.pinyin == b.pinyin);
            assert(a.score.total_shadow_score == b.score.total_shadow_score);
            assert(b.score.ngram_model_ready && !b.score.ngram_features_evaluated);
            assert(!b.score.ngram_in_vocab && !b.score.ngram_bigram_hit && !b.score.ngram_trigram_hit);
            assert(b.score.ngram_unigram_score == 0 && b.score.ngram_bigram_score == 0 && b.score.ngram_trigram_score == 0);
        }
        cache = next;
    }
    score.ngram_unigram_alpha = 0.12;
    assert(XiaoheScoreCalibrator::HasNgramRankingContribution(score));
    decoder.SetScoreCalibrationConfig(score);
    auto weighted = decoder.DecodeShadowKeys(helper, raw, source, model, T9NgramModel::LoadState::kReady, kFuzzyNone, "今天", "", cache, &next);
    assert(!weighted.candidates.empty() && weighted.incremental_reused_positions == 0);
    for (const auto& c : weighted.candidates) assert(c.score.ngram_model_ready && c.score.ngram_features_evaluated);
    WordScoreComponents direct;
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady, T9NgramModel::kUnseen, model->Id("今天"), false, "晚上", &direct);
    assert(direct.ngram_model_ready && direct.ngram_features_evaluated && direct.ngram_bigram_hit);
    std::cout << "neutral_lm_contract_pass model_ready=true features_evaluated=false exact_scores=true weighted_queries=true\n";
}
