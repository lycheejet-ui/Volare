// Phase 2D C++ Host Equivalence & Lifecycle Tests for Pre-Indexed N-gram WordIDs.
#include "t9_ngram_model.h"
#include "xiaohe_lattice_decoder.h"
#include "xiaohe_lattice_v2_shadow.h"
#include "xiaohe_score_calibrator.h"
#include "xiaohe_word_source.h"

#include <cassert>
#include <cmath>
#include <cstdio>
#include <iostream>
#include <memory>
#include <string>
#include <vector>

namespace {

bool AlmostEq(double a, double b) {
    return std::fabs(a - b) <= 1e-12;
}

void AssertScoreEq(
    const volare::WordScoreComponents& a,
    const volare::WordScoreComponents& b,
    int32_t a_h2, int32_t a_h1,
    int32_t b_h2, int32_t b_h1,
    const std::string& label
) {
    if (a.ngram_model_ready != b.ngram_model_ready ||
        a.ngram_in_vocab != b.ngram_in_vocab ||
        a.ngram_bigram_hit != b.ngram_bigram_hit ||
        a.ngram_trigram_hit != b.ngram_trigram_hit ||
        !AlmostEq(a.ngram_unigram_score, b.ngram_unigram_score) ||
        !AlmostEq(a.ngram_bigram_score, b.ngram_bigram_score) ||
        !AlmostEq(a.ngram_trigram_score, b.ngram_trigram_score) ||
        a_h2 != b_h2 || a_h1 != b_h1) {
        std::cerr << "MISMATCH [" << label << "] uni=" << a.ngram_unigram_score
                  << " vs " << b.ngram_unigram_score
                  << " bi=" << a.ngram_bigram_score << " vs " << b.ngram_bigram_score
                  << " tri=" << a.ngram_trigram_score << " vs " << b.ngram_trigram_score
                  << " h=(" << a_h2 << "," << a_h1 << ") vs (" << b_h2 << "," << b_h1 << ")\n";
        std::abort();
    }
}

}  // namespace

int main() {
    const std::string gen_path = "app/src/correctionBench/assets/ime_lab/phase2c_general_ngram.lm";
    const std::string p2a_path = "app/src/correctionBench/assets/ime_lab/phase2a_test_ngram.lm";

    auto m_gen = T9NgramModel::Open(gen_path);
    auto s_gen = T9NgramModel::GetState(gen_path);
    assert(m_gen != nullptr && s_gen == T9NgramModel::LoadState::kReady);
    assert(m_gen->InstanceId() > 0);

    const std::vector<std::string> probe_words = {
        "我", "你", "他", "的", "了", "一个人", "一个", "你好", "我们", "没有",
        "时间", "世界", "人民币", "中华人民共和国", "星辰航线", "清风茶舍", "问题", "当然是",
        "互联网", "人工智能", "不知道", "什么", "今天", "天气", "测试未登录词组合体"
    };
    const std::vector<std::string> left_contexts = {"", "我", "我们一起去", "你好。"};

    std::vector<volare::WordEntryProjection> projs;
    for (const auto& w : probe_words) {
        volare::WordEntryProjection p;
        p.text = w;
        p.source = volare::XiaoheWordSourceKind::kRimeStaticDict;
        projs.push_back(std::move(p));
    }

    // Pass 1 (populate cache) & Pass 2 (cache hit) equivalence vs EvaluateWordNgram
    for (int pass = 0; pass < 2; ++pass) {
        for (const auto& lc : left_contexts) {
            int32_t h2 = T9NgramModel::kUnseen, h1 = T9NgramModel::kUnseen;
            bool bos = false;
            volare::XiaoheScoreCalibrator::ExtractHistory(*m_gen, lc, &h2, &h1, &bos);
            for (const auto& p : projs) {
                volare::WordScoreComponents ref_wsc, opt_wsc;
                int32_t r_h2 = 0, r_h1 = 0, o_h2 = 0, o_h1 = 0;
                volare::XiaoheScoreCalibrator::EvaluateWordNgram(
                    m_gen, s_gen, h2, h1, bos, p.text, &ref_wsc, &r_h2, &r_h1);
                volare::XiaoheScoreCalibrator::EvaluateProjectionNgram(
                    m_gen, s_gen, h2, h1, bos, p, &opt_wsc, &o_h2, &o_h1);
                AssertScoreEq(ref_wsc, opt_wsc, r_h2, r_h1, o_h2, o_h1,
                              p.text + "@" + lc + "#p" + std::to_string(pass));
                assert(p.ngram_model_instance_id == m_gen->InstanceId());
            }
        }
    }

    // Model switch lifecycle test (phase2c_general_ngram -> phase2a_test_ngram): zero stale WordIDs!
    auto m_p2a = T9NgramModel::Open(p2a_path);
    auto s_p2a = T9NgramModel::GetState(p2a_path);
    if (m_p2a != nullptr && s_p2a == T9NgramModel::LoadState::kReady) {
        assert(m_p2a->InstanceId() != m_gen->InstanceId());
        for (const auto& p : projs) {
            volare::WordScoreComponents ref_wsc, opt_wsc;
            int32_t r_h2 = 0, r_h1 = 0, o_h2 = 0, o_h1 = 0;
            volare::XiaoheScoreCalibrator::EvaluateWordNgram(
                m_p2a, s_p2a, T9NgramModel::kUnseen, m_p2a->Id("我"), false, p.text, &ref_wsc, &r_h2, &r_h1);
            volare::XiaoheScoreCalibrator::EvaluateProjectionNgram(
                m_p2a, s_p2a, T9NgramModel::kUnseen, m_p2a->Id("我"), false, p, &opt_wsc, &o_h2, &o_h1);
            AssertScoreEq(ref_wsc, opt_wsc, r_h2, r_h1, o_h2, o_h1, "switch:" + p.text);
            assert(p.ngram_model_instance_id == m_p2a->InstanceId());
        }
    }

    // Unchanged file Reload() preserves exact mapping & InstanceId
    const uint64_t old_gen_id = m_gen->InstanceId();
    auto m_same = T9NgramModel::Reload(gen_path);
    assert(m_same != nullptr && m_same->InstanceId() == old_gen_id);

    // Replacing a .lm file on disk & calling Reload() bumps InstanceId and refreshes cached projections without stale IDs
    const std::string tmp_lm = "build_host/tmp_reload_test.lm";
    {
        std::remove(tmp_lm.c_str());
        FILE* src = std::fopen(p2a_path.c_str(), "rb");
        FILE* dst = std::fopen(tmp_lm.c_str(), "wb");
        assert(src && dst);
        char buf[8192];
        size_t n = 0;
        while ((n = std::fread(buf, 1, sizeof(buf), src)) > 0) std::fwrite(buf, 1, n, dst);
        std::fclose(src);
        std::fclose(dst);
    }
    auto m_tmp1 = T9NgramModel::Open(tmp_lm);
    assert(m_tmp1 != nullptr);
    const uint64_t tmp1_id = m_tmp1->InstanceId();
    for (const auto& p : projs) {
        volare::XiaoheScoreCalibrator::EnsureProjectionNgramIds(*m_tmp1, p);
        assert(p.ngram_model_instance_id == tmp1_id);
    }
    // Overwrite temp .lm with phase2c_general_ngram.lm (distinct ino/size/vocab -> fresh mmap & bumped InstanceId)
    {
        std::remove(tmp_lm.c_str());
        FILE* src = std::fopen(gen_path.c_str(), "rb");
        FILE* dst = std::fopen(tmp_lm.c_str(), "wb");
        assert(src && dst);
        char buf[8192];
        size_t n = 0;
        while ((n = std::fread(buf, 1, sizeof(buf), src)) > 0) std::fwrite(buf, 1, n, dst);
        std::fclose(src);
        std::fclose(dst);
    }
    auto m_reloaded = T9NgramModel::Reload(tmp_lm);
    assert(m_reloaded != nullptr && m_reloaded->InstanceId() > tmp1_id);
    for (const auto& p : projs) {
        volare::WordScoreComponents ref_wsc, opt_wsc;
        int32_t r_h2 = 0, r_h1 = 0, o_h2 = 0, o_h1 = 0;
        volare::XiaoheScoreCalibrator::EvaluateWordNgram(
            m_reloaded, T9NgramModel::LoadState::kReady,
            T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, p.text, &ref_wsc, &r_h2, &r_h1);
        volare::XiaoheScoreCalibrator::EvaluateProjectionNgram(
            m_reloaded, T9NgramModel::LoadState::kReady,
            T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, p, &opt_wsc, &o_h2, &o_h1);
        AssertScoreEq(ref_wsc, opt_wsc, r_h2, r_h1, o_h2, o_h1, "reload:" + p.text);
        assert(p.ngram_model_instance_id == m_reloaded->InstanceId());
    }
    std::remove(tmp_lm.c_str());

    std::cout << "TEST_PHASE2D_NGRAM_PREINDEX: PASS (tested=" << projs.size()
              << ", reloaded_id=" << m_reloaded->InstanceId() << ")\n";
    return 0;
}
