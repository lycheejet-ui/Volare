// Standalone host C++ test verifying XiaoheNgramShadowEvaluator:
// - Context A ("我今天准备去") vs Context B ("这件事情需要") discriminative scoring
// - Empty context and sentence-ending punctuation boundary ("。") handling
// - OOV word fallback & decomposition, mixed English tokens, user words
// - Graceful fallback on absent (kUnavailable) and corrupt (kFailed) .lm files

#include "xiaohe_ngram_shadow.h"
#include "t9_ngram_model.h"
#include "tools/ime_lab/ngram/ngram_write.h"

#include <cassert>
#include <chrono>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>
#include <vector>

namespace {

// Vocabulary:
// 0: 我, 1: 今天, 2: 准备, 3: 去, 4: 机场, 5: 商场
// 6: 这, 7: 件, 8: 事情, 9: 需要, 10: 解决, 11: 处理
// 12: 自造词, 13: </s>, 14: <s>
std::string BuildContextTestModel(const std::filesystem::path& path) {
    cyime_t9_ngram::ModelTables m;
    m.eos = 13;
    m.bos = 14;
    m.unseen_lower = -12.0f;
    m.unseen_ml = -13.0f;

    const char* words[] = {
        "我", "今天", "准备", "去", "机场", "商场",
        "这", "件", "事情", "需要", "解决", "处理",
        "自造词"
    };
    for (const char* w : words) {
        m.keys.push_back(cyime_t9_ngram::Hash(w, std::char_traits<char>::length(w)));
    }
    m.keys.push_back(0); // </s>
    m.keys.push_back(0); // <s>

    // 15 words total (0..14)
    m.entries = {
        {-2.0f, -2.1f, -0.2f, 0}, // 0 我
        {-2.5f, -2.6f, -0.2f, 0}, // 1 今天
        {-2.8f, -2.9f, -0.2f, 0}, // 2 准备
        {-2.4f, -2.5f, -0.3f, 0}, // 3 去
        {-4.2f, -4.4f, -0.4f, 0}, // 4 机场
        {-3.9f, -4.1f, -0.4f, 0}, // 5 商场
        {-2.2f, -2.3f, -0.2f, 0}, // 6 这
        {-3.1f, -3.2f, -0.2f, 0}, // 7 件
        {-3.0f, -3.1f, -0.2f, 0}, // 8 事情
        {-2.7f, -2.8f, -0.3f, 0}, // 9 需要
        {-4.0f, -4.2f, -0.4f, 0}, // 10 解决
        {-3.7f, -3.9f, -0.4f, 0}, // 11 处理
        {-6.0f, -6.5f, -0.5f, 0}, // 12 自造词
        {-5.0f, -6.0f,  0.0f, 0}, // 13 </s>
        {-7.0f, -8.0f, -0.1f, 0}, // 14 <s>
    };

    // Bigrams (ascending next within each history):
    // h=2 (准备): 3 (去) [bidx=0]
    // h=3 (去):   4 (机场) [bidx=1], 5 (商场) [bidx=2]
    // h=8 (事情): 9 (需要) [bidx=3]
    // h=9 (需要): 10 (解决) [bidx=4], 11 (处理) [bidx=5]
    // h=14 (<s>): 0 (我) [bidx=6], 4 (机场) [bidx=7], 10 (解决) [bidx=8]
    m.begin = {
        0, 0, 0,       // 0, 1 -> empty; 2 starts at 0
        1,             // 3 starts at 1
        3,             // 4 starts at 3
        3, 3, 3, 3,    // 5..8 -> empty; 8 starts at 3
        4,             // 9 starts at 4
        6,             // 10 starts at 6
        6, 6, 6, 6,    // 11..14 -> empty; 14 starts at 6
        9              // total 9 bigrams
    };
    m.next = {
        3,       // 0: 准备 -> 去
        4, 5,    // 1: 去 -> 机场, 2: 去 -> 商场
        9,       // 3: 事情 -> 需要
        10, 11,  // 4: 需要 -> 解决, 5: 需要 -> 处理
        0, 4, 10 // 6: <s> -> 我, 7: <s> -> 机场, 8: <s> -> 解决
    };
    m.logp = {
        -0.4f,
        -0.6f, -1.8f,
        -0.4f,
        -0.5f, -1.9f,
        -0.9f, -3.5f, -3.6f
    };
    m.bigram_backoff = {
        -0.1f, // bidx=0 (准备, 去)
        0.0f, 0.0f,
        -0.1f, // bidx=3 (事情, 需要)
        0.0f, 0.0f,
        0.0f, 0.0f, 0.0f
    };

    // Trigrams:
    // bidx=0 (准备, 去) -> 4 (机场): -0.15, 5 (商场): -2.2
    // bidx=3 (事情, 需要) -> 10 (解决): -0.2, 11 (处理): -2.4
    m.tri_begin = {
        0,    // bidx=0 start
        2,    // bidx=1 start
        2, 2, // bidx=2,3
        4,    // bidx=4 start
        4, 4, 4, 4, 4
    };
    m.tri_next = {4, 5, 10, 11};
    m.tri_logp = {-0.15f, -2.2f, -0.2f, -2.4f};

    cyime_t9_ngram::WriteStats stats;
    const bool ok = cyime_t9_ngram::WriteModel(path.string(), m, cyime_t9_ngram::kVersion3, &stats);
    assert(ok);
    return path.string();
}

}  // namespace

int main() {
    const auto dir = std::filesystem::temp_directory_path() /
        ("volare-ngram-shadow-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    std::filesystem::create_directories(dir);

    const std::string model_path = BuildContextTestModel(dir / "test_shadow.lm");
    const std::string missing_path = (dir / "does_not_exist.lm").string();
    const std::string corrupt_path = (dir / "corrupt.lm").string();
    {
        std::ofstream out(corrupt_path, std::ios::binary);
        out << "NOT_A_VALID_CYLM_FILE";
    }

    const std::vector<std::string> cands = {"机场", "商场", "解决", "处理", "外星人科技词", "GitHub"};

    // 1. Context A ("我今天准备去") vs Context B ("这件事情需要")
    const auto res_a = volare::XiaoheNgramShadowEvaluator::Evaluate(model_path, "我今天准备去", cands);
    const auto res_b = volare::XiaoheNgramShadowEvaluator::Evaluate(model_path, "这件事情需要", cands);
    assert(res_a.size() == cands.size());
    assert(res_b.size() == cands.size());

    // Under Context A: "机场" matches trigram (准备, 去, 机场) = -0.15, much higher than "商场" (-2.2) & "解决"
    assert(res_a[0].model_ready);
    assert(res_a[0].model_state == T9NgramModel::LoadState::kReady);
    assert(res_a[0].text == "机场");
    assert(res_a[0].context_ln > res_a[1].context_ln);
    assert(res_a[0].context_ln > res_a[2].context_ln);
    assert(res_a[0].context_delta_ln > 1.0); // strong positive context boost over unconditioned

    // Under Context B: "解决" matches trigram (事情, 需要, 解决) = -0.2, much higher than "处理" & "机场"
    assert(res_b[2].model_ready);
    assert(res_b[2].text == "解决");
    assert(res_b[2].context_ln > res_b[3].context_ln);
    assert(res_b[2].context_ln > res_b[0].context_ln);
    assert(res_b[2].context_delta_ln > 1.0);
    assert(std::abs(res_a[0].context_ln - res_b[0].context_ln) > 1.0);

    // 2. Empty left context and sentence-ending punctuation boundary ("。") should use BOS
    const auto res_empty = volare::XiaoheNgramShadowEvaluator::Evaluate(model_path, "", {"机场", "解决"});
    const auto res_punct = volare::XiaoheNgramShadowEvaluator::Evaluate(model_path, "我今天去过。", {"机场", "解决"});
    assert(res_empty[0].model_ready && res_punct[0].model_ready);
    assert(std::abs(res_empty[0].context_ln - res_empty[0].bos_ln) < 1e-6);
    assert(std::abs(res_punct[0].context_ln - res_punct[0].bos_ln) < 1e-6);
    assert(std::abs(res_empty[1].context_ln - res_punct[1].context_ln) < 1e-6);

    // 3. OOV word decomposition ("外星人科技词" & "GitHub") + English mixed left context ("use GitHub ")
    assert(res_a[4].word_id == T9NgramModel::kUnseen);
    assert(res_a[4].parts_count >= 1);
    assert(std::isfinite(res_a[4].context_ln));
    assert(res_a[5].word_id == T9NgramModel::kUnseen);
    assert(std::isfinite(res_a[5].context_ln));
    const auto res_en_ctx = volare::XiaoheNgramShadowEvaluator::Evaluate(model_path, "use GitHub ", {"自造词"});
    assert(res_en_ctx[0].model_ready);
    assert(std::isfinite(res_en_ctx[0].context_ln));

    // 4. Absent & Corrupt model graceful degradation
    T9NgramModel::Invalidate(missing_path);
    T9NgramModel::Invalidate(corrupt_path);
    const auto res_missing = volare::XiaoheNgramShadowEvaluator::Evaluate(missing_path, "我今天准备去", {"机场"});
    const auto res_corrupt = volare::XiaoheNgramShadowEvaluator::Evaluate(corrupt_path, "我今天准备去", {"机场"});
    assert(res_missing.size() == 1);
    assert(!res_missing[0].model_ready);
    assert(res_missing[0].model_state == T9NgramModel::LoadState::kUnavailable);
    assert(res_corrupt.size() == 1);
    assert(!res_corrupt[0].model_ready);
    assert(res_corrupt[0].model_state == T9NgramModel::LoadState::kFailed);

    std::filesystem::remove_all(dir);
    std::cout << "TEST_NGRAM_SHADOW_CONTEXT: PASS\n";
    return 0;
}
