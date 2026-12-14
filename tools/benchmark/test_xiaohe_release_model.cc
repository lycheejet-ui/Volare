// Production model mmap, corruption fallback, layer ablations and personal evidence guard.
// Reads only the bundled public model. Writes disposable mutations to the host temp directory.
#include "t9_ngram_model.h"
#include "xiaohe_score_calibrator.h"
#include <cassert>
#include <chrono>
#include <cmath>
#include <cstring>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <limits>
#include <vector>

int main(int argc, char** argv) {
    using namespace volare;
    using namespace cyime_t9_ngram;
    const std::string path = argc > 1 ? argv[1] : "app/src/main/assets/language_models/volare-xiaohe-350-v1.lm";
    auto model = T9NgramModel::Reload(path);
    assert(model && T9NgramModel::GetState(path) == T9NgramModel::LoadState::kReady);
    assert(model->Version() == 3 && model->Words() == 60002 && model->Bigrams() == 86752 && model->Trigrams() == 2134);
    assert(model->MappedBytes() == 2445628 && model->InstanceId() > 0);
    const auto today = model->Id("今天"), evening = model->Id("晚上");
    assert(today >= 0 && evening >= 0 && model->HasBigram(today, evening));
    const auto a = model->Id("一一"), b = model->Id("添加"), c_id = model->Id("进去");
    assert(a >= 0 && b >= 0 && c_id >= 0 && model->HasTrigram(a, b, c_id));
    assert(model->Id("this is an absent public diagnostic token") == T9NgramModel::kUnseen);

    WordScoreComponents c;
    c.source = XiaoheWordSourceKind::kRimeStaticDict;
    c.calibrated_lexicon_score = -8.0;
    int32_t h2 = T9NgramModel::kUnseen, h1 = T9NgramModel::kUnseen;
    bool sentence_start = false;
    XiaoheScoreCalibrator::ExtractHistory(*model, "今天", &h2, &h1, &sentence_start);
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady,
        h2, h1, sentence_start, "晚上", &c);
    assert(c.ngram_model_ready && c.ngram_in_vocab && c.ngram_bigram_hit && !c.ngram_trigram_hit);

    WordScoreComponents tri_components;
    tri_components.source = XiaoheWordSourceKind::kRimeStaticDict;
    tri_components.calibrated_lexicon_score = -8.0;
    XiaoheScoreCalibrator::ExtractHistory(*model, "一一添加", &h2, &h1, &sentence_start);
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady,
        h2, h1, sentence_start, "进去", &tri_components);
    assert(tri_components.ngram_model_ready && tri_components.ngram_in_vocab &&
           tri_components.ngram_bigram_hit && tri_components.ngram_trigram_hit);
    ScoreCalibrationConfig off, unigram, bigram, trigram;
    off.ngram_unigram_alpha = off.ngram_bigram_weight = off.ngram_trigram_weight = 0;
    unigram = off; unigram.ngram_unigram_alpha = 0.12;
    bigram = unigram; bigram.ngram_bigram_weight = 0.55;
    trigram = bigram; trigram.ngram_trigram_weight = 0.65;
    const double scores[] = {XiaoheScoreCalibrator::CombineWordLmScore(c, off),
        XiaoheScoreCalibrator::CombineWordLmScore(c, unigram),
        XiaoheScoreCalibrator::CombineWordLmScore(c, bigram),
        XiaoheScoreCalibrator::CombineWordLmScore(tri_components, trigram)};
    assert(std::abs(scores[0] - c.calibrated_lexicon_score) < 1e-9);
    assert(std::abs(scores[1] - (0.88 * c.calibrated_lexicon_score + 0.12 * c.ngram_unigram_score)) < 1e-9);
    assert(std::abs(scores[2] - scores[1]) > 1e-6);
    assert(std::abs(scores[3] - XiaoheScoreCalibrator::CombineWordLmScore(tri_components, bigram)) > 1e-6);
    const auto& defaults = DefaultScoreCalibrationConfig();
    assert(defaults.ngram_unigram_alpha == 0.0);
    assert(defaults.ngram_bigram_weight == 0.0);
    assert(defaults.ngram_trigram_weight == 0.0);
    c.ngram_model_ready = false;
    assert(XiaoheScoreCalibrator::CombineWordLmScore(c, trigram) == c.calibrated_lexicon_score);

    // DoubleCountingGuard. formula_p already owns commits. Metadata must not add them again.
    ScoreCalibrationConfig legacy;
    legacy.userdb_log_commit_scale = 100;
    for (double raw : {-11.0, -7.0, -3.0}) {
        const double once = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeUserDb, raw, 1, 1, legacy);
        for (int count : {0, 2, 32, 1000000}) {
            assert(once == XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeUserDb, raw, count, 1, legacy));
        }
    }
    const auto dir = std::filesystem::temp_directory_path() / ("volare-release-model-" +
        std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    std::filesystem::create_directories(dir);
    const std::string missing = (dir / "missing.lm").string();
    assert(!T9NgramModel::Reload(missing));
    assert(T9NgramModel::GetState(missing) == T9NgramModel::LoadState::kUnavailable);
    std::ifstream input(path, std::ios::binary);
    std::vector<char> bytes((std::istreambuf_iterator<char>(input)), std::istreambuf_iterator<char>());
    auto fails = [&](const char* label, const std::vector<char>& bad) {
        const std::string target = (dir / (std::string(label) + ".lm")).string();
        std::ofstream out(target, std::ios::binary); out.write(bad.data(), bad.size()); out.close();
        assert(!T9NgramModel::Reload(target));
        assert(T9NgramModel::GetState(target) == T9NgramModel::LoadState::kFailed);
    };
    fails("truncated", std::vector<char>(bytes.begin(), bytes.begin() + 32));
    auto bad = bytes; Header3 header; std::memcpy(&header, bad.data(), sizeof(header));
    header.hash_offset = std::numeric_limits<uint64_t>::max() - 7;
    std::memcpy(bad.data(), &header, sizeof(header)); fails("overflow", bad);
    bad = bytes; std::memcpy(&header, bad.data(), sizeof(header)); header.tri_block_shift = 64;
    std::memcpy(bad.data(), &header, sizeof(header)); fails("invalid_shift", bad);
    bad = bytes; std::memcpy(&header, bad.data(), sizeof(header));
    const uint32_t invalid_begin = UINT32_MAX;
    std::memcpy(bad.data() + header.begin_offset + 4, &invalid_begin, 4); fails("invalid_csr", bad);
    bad = bytes; std::memcpy(&header, bad.data(), sizeof(header));
    bad[header.next_offset] = bad[header.next_offset + 1] = bad[header.next_offset + 2] = char(0xff);
    fails("invalid_word_id", bad);
    bad = bytes; std::memcpy(&header, bad.data(), sizeof(header));
    for (uint64_t i = 0; i < header.hash_capacity; ++i) {
        const uint64_t slot = (uint64_t{1} << 40) | 1;
        std::memcpy(bad.data() + header.hash_offset + i * 8, &slot, 8);
    }
    fails("no_empty_hash_slot", bad);
    // Negative cache is explicitly recoverable after initial absence and cache eviction.
    std::filesystem::copy_file(path, missing);
    assert(!T9NgramModel::Open(missing));
    assert(T9NgramModel::Reload(missing));
    const auto previous = model->InstanceId();
    T9NgramModel::ReleaseResidentPages();
    assert(T9NgramModel::Open(path)->InstanceId() == previous);
    assert(model->HasBigram(today, evening));
    std::filesystem::remove_all(dir);
    std::cout << "release_model_pass words=60002 bigrams=86752 trigrams=2134 mapped_bytes=2445628\n";
    std::cout << "bigram_fixture off=" << scores[0] << " unigram=" << scores[1] << " bigram=" << scores[2] << "\n";
    std::cout << "trigram_fixture bigram=" << XiaoheScoreCalibrator::CombineWordLmScore(tri_components, bigram)
              << " trigram=" << scores[3] << "\n";
    std::cout << "DoubleCountingGuard passed; missing/corrupt/reload/cache-release passed\n";
}
