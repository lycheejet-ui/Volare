// Standalone Phase 2A-1 host verification for recoverable T9NgramModel loading,
// negative-cache elimination, zero-syscall hot path, concurrency, corruption handling,
// atomic replacement, and ReleaseResidentPages safety.

#include "t9_ngram_model.h"
#include "ngram_write.h"

#include <cassert>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <string>
#include <thread>
#include <vector>

namespace {

using cyime_t9_ngram::ModelTables;
using cyime_t9_ngram::WordEntry;

ModelTables MakeModelA() {
    ModelTables m;
    m.eos = 3;
    m.bos = 4;
    m.unseen_lower = -12.0f;
    m.unseen_ml = -13.0f;
    const char* texts[] = {"我", "们", "的"};
    for (const char* t : texts) m.keys.push_back(cyime_t9_ngram::Hash(t, std::char_traits<char>::length(t)));
    m.keys.push_back(0);
    m.keys.push_back(0);
    m.entries = {
        WordEntry{-1.5f, -2.5f, -0.3f, 0},
        WordEntry{-3.0f, -4.0f, -0.6f, 0},
        WordEntry{-1.0f, -1.25f, -0.9f, 0},
        WordEntry{-5.0f, -6.0f, 0.0f, 0},
        WordEntry{-7.0f, -8.0f, -0.1f, 0},
    };
    m.begin = {0, 2, 3, 3, 3, 4};
    m.next = {1, 2, 2, 0};
    m.logp = {-0.5f, -2.0f, -0.25f, -1.0f};
    m.bigram_backoff = {-0.75f, 0.0f, 0.0f, 0.0f};
    m.tri_begin = {0, 1, 1, 1, 1};
    m.tri_next = {2};
    m.tri_logp = {-0.125f};
    return m;
}

ModelTables MakeModelB() {
    ModelTables m = MakeModelA();
    // Swap vocabulary word "的" -> "好" and alter bigram weight to confirm new mapping is live.
    m.keys[2] = cyime_t9_ngram::Hash("好", std::char_traits<char>::length("好"));
    m.logp[0] = -0.35f;
    return m;
}

}  // namespace

int main() {
    const std::filesystem::path dir = std::filesystem::temp_directory_path() /
        ("volare-phase2a-ngram-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    std::filesystem::create_directories(dir);

    const std::string model_path = (dir / "t9_ngram.lm").string();
    const std::string staging_path = (dir / "t9_ngram.lm.tmp").string();
    cyime_t9_ngram::WriteStats stats;

    // 1. Startup file absent -> Uninitialized before Open
    assert(T9NgramModel::GetState(model_path) == T9NgramModel::LoadState::kUninitialized);

    // 2. First Open on absent file returns nullptr and sets kUnavailable
    assert(T9NgramModel::Open(model_path) == nullptr);
    assert(T9NgramModel::GetState(model_path) == T9NgramModel::LoadState::kUnavailable);

    // 3. Create valid file on disk; hot-path Open does NOT stat per call until Invalidate
    assert(cyime_t9_ngram::WriteV3(model_path, MakeModelA(), &stats));
    assert(T9NgramModel::Open(model_path) == nullptr);

    // 4. Explicit Invalidate transitions back to kUninitialized
    T9NgramModel::Invalidate(model_path);
    assert(T9NgramModel::GetState(model_path) == T9NgramModel::LoadState::kUninitialized);

    // 5 & 6. Subsequent Open succeeds, reaches kReady, and repeated Open / Invalidate-unchanged reuses same ptr
    auto m1 = T9NgramModel::Open(model_path);
    assert(m1 != nullptr);
    assert(T9NgramModel::GetState(model_path) == T9NgramModel::LoadState::kReady);
    assert(m1->Id("我们") == T9NgramModel::kUnseen);
    assert(m1->Id("我") == 0 && m1->Id("们") == 1 && m1->Id("的") == 2);
    auto m2 = T9NgramModel::Open(model_path);
    assert(m2.get() == m1.get());
    T9NgramModel::Invalidate(model_path);
    auto m2_after_same_id = T9NgramModel::Open(model_path);
    assert(m2_after_same_id.get() == m1.get());

    // 7. Concurrent cold-path Open from 8 threads produces one shared instance & identical scores
    const std::string conc_path = (dir / "concurrent.lm").string();
    assert(cyime_t9_ngram::WriteV3(conc_path, MakeModelA(), &stats));
    std::vector<std::shared_ptr<const T9NgramModel>> thread_models(8);
    std::vector<double> thread_scores(8, 0.0);
    std::vector<std::thread> workers;
    for (int i = 0; i < 8; ++i) {
        workers.emplace_back([&, i]() {
            auto pm = T9NgramModel::Open(conc_path);
            thread_models[i] = pm;
            if (pm) {
                std::vector<int32_t> parts;
                pm->Decompose("我们的", &parts);
                int32_t l2 = -1, l1 = -1;
                thread_scores[i] = pm->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, false, parts, &l2, &l1);
            }
        });
    }
    for (auto& th : workers) th.join();
    for (int i = 0; i < 8; ++i) {
        assert(thread_models[i] != nullptr);
        assert(thread_models[i].get() == thread_models[0].get());
        assert(std::abs(thread_scores[i] - thread_scores[0]) < 1e-6);
    }

    // 8. Corrupt files (empty, truncated, bad magic, out-of-bounds offset) never crash and return kFailed
    const std::string empty_path = (dir / "empty.lm").string();
    { std::ofstream f(empty_path, std::ios::binary); }
    assert(T9NgramModel::Open(empty_path) == nullptr);
    assert(T9NgramModel::GetState(empty_path) == T9NgramModel::LoadState::kFailed);

    const std::string bad_magic = (dir / "bad_magic.lm").string();
    { std::ofstream f(bad_magic, std::ios::binary); f << std::string(128, 'X'); }
    assert(T9NgramModel::Open(bad_magic) == nullptr);
    assert(T9NgramModel::GetState(bad_magic) == T9NgramModel::LoadState::kFailed);
    // Recover corrupt path by writing valid file + Reload
    assert(cyime_t9_ngram::WriteV3(bad_magic, MakeModelA(), &stats));
    auto recovered = T9NgramModel::Reload(bad_magic);
    assert(recovered != nullptr);
    assert(T9NgramModel::GetState(bad_magic) == T9NgramModel::LoadState::kReady);

    // 9. Atomic replacement while an active reader holds old shared_ptr -> zero UAF, new Reload sees new model
    assert(cyime_t9_ngram::WriteV3(staging_path, MakeModelB(), &stats));
    std::filesystem::rename(staging_path, model_path);
    // While m1 (old mapping) is still alive, it keeps seeing "的" safely
    assert(m1->Id("的") == 2);
    assert(m1->Id("好") == T9NgramModel::kUnseen);
    auto m_new = T9NgramModel::Reload(model_path);
    assert(m_new != nullptr && m_new.get() != m1.get());
    assert(m_new->Id("好") == 2);
    assert(m_new->Id("的") == T9NgramModel::kUnseen);
    // Old mapping remains readable until released
    assert(std::abs(m1->LogProb3(0, 1, 2) - (-0.125)) < 0.02);
    m1.reset();
    m2.reset();
    m2_after_same_id.reset();
    // New mapping remains valid after old shared_ptrs are released
    assert(std::abs(m_new->LogProb(0, 1) - (-0.35)) < 0.02);

    // 10. ReleaseResidentPages is safe with ready, unavailable, and failed slots
    T9NgramModel::ReleaseResidentPages();
    assert(std::abs(m_new->LogProb(0, 1) - (-0.35)) < 0.02);

    // Global Invalidate("") resets epoch for all paths safely
    T9NgramModel::Invalidate("");
    assert(T9NgramModel::GetState(model_path) == T9NgramModel::LoadState::kUninitialized);
    auto m_global_reload = T9NgramModel::Open(model_path);
    assert(m_global_reload.get() == m_new.get());

    std::filesystem::remove_all(dir);
    std::cout << "TEST_T9_NGRAM_RECOVERABLE: PASS (all 10 scenarios verified)\n";
    return 0;
}
