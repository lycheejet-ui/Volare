// Phase 2B-1 host test & calibration analyzer for XiaoheScoreCalibrator + T9NgramModel.
// Strictly uses ONLY calibration-split rows when invoked with --calibration-report.

#include "xiaohe_score_calibrator.h"
#include "xiaohe_word_source.h"
#include "t9_ngram_model.h"
#include "tools/ime_lab/ngram/ngram_write.h"

#include <algorithm>
#include <cassert>
#include <chrono>
#include <cmath>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <limits>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

std::string BuildSyntheticLm(const std::filesystem::path& path) {
    cyime_t9_ngram::ModelTables m;
    m.eos = 6;
    m.bos = 7;
    m.unseen_lower = -12.0f;
    m.unseen_ml = -13.0f;
    const char* words[] = {"我", "准备", "去", "机场", "商场", "解决"};
    for (const char* w : words) {
        m.keys.push_back(cyime_t9_ngram::Hash(w, std::char_traits<char>::length(w)));
    }
    m.keys.push_back(0);
    m.keys.push_back(0);
    m.entries = {
        {-2.0f, -2.1f, -0.2f, 0}, // 0 我
        {-2.8f, -2.9f, -0.2f, 0}, // 1 准备
        {-2.4f, -2.5f, -0.3f, 0}, // 2 去
        {-4.2f, -4.4f, -0.4f, 0}, // 3 机场
        {-3.9f, -4.1f, -0.4f, 0}, // 4 商场
        {-4.0f, -4.2f, -0.4f, 0}, // 5 解决
        {-5.0f, -6.0f,  0.0f, 0}, // 6 </s>
        {-7.0f, -8.0f, -0.1f, 0}, // 7 <s>
    };
    // Bigrams: 1(准备)->2(去) [0], 2(去)->3(机场)[1],4(商场)[2], 7(<s>)->0(我)[3]
    m.begin = {0, 0, 1, 3, 3, 3, 3, 3, 4};
    m.next = {2, 3, 4, 0};
    m.logp = {-0.4f, -0.6f, -1.8f, -0.9f};
    m.bigram_backoff = {-0.1f, 0.0f, 0.0f, 0.0f};
    // Trigrams: (1,2) -> 3(机场):-0.15, 4(商场):-2.2
    m.tri_begin = {0, 2, 2, 2, 2};
    m.tri_next = {3, 4};
    m.tri_logp = {-0.15f, -2.2f};
    cyime_t9_ngram::WriteStats ws;
    assert(cyime_t9_ngram::WriteModel(path.string(), m, cyime_t9_ngram::kVersion3, &ws));
    return path.string();
}

void RunUnitAssertions() {
    using namespace volare;

    // 1. Static dict non-saturation: Table stores ln(raw_weight), e.g. ln(2.2e6)=14.60, ln(9.5e5)=13.76, ln(1.2e4)=9.39
    double lp_shijian = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(2200000.0));
    double lp_shijian2 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(950000.0));
    double lp_shijian3 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(620000.0));
    double lp_shijian_rare = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(12000.0));
    double lp_weightless = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, -36.04365);

    assert(lp_shijian > lp_shijian2);
    assert(lp_shijian2 > lp_shijian3);
    assert(lp_shijian3 > lp_shijian_rare);
    assert(lp_shijian_rare > lp_weightless);
    assert(lp_shijian < -3.2 && lp_shijian > -10.0); // Not saturated at -2.5!
    assert(std::abs(lp_weightless - (-21.5)) < 1e-6);

    // 2. Source-specific channels & explicit calibration status
    assert(XiaoheScoreCalibrator::DefaultStatusForSource(XiaoheWordSourceKind::kRimeStaticDict) == CalibrationStatus::kCorpusExact);
    assert(XiaoheScoreCalibrator::DefaultStatusForSource(XiaoheWordSourceKind::kRimeCellPack) == CalibrationStatus::kCalibrationFitted);
    assert(XiaoheScoreCalibrator::DefaultStatusForSource(XiaoheWordSourceKind::kRimeUserDb) == CalibrationStatus::kUncalibratedConservative);
    assert(XiaoheScoreCalibrator::DefaultStatusForSource(XiaoheWordSourceKind::kOovFallback) == CalibrationStatus::kUncalibratedConservative);
    assert(std::string(CalibrationStatusName(CalibrationStatus::kUncalibratedConservative)) == "UNCALIBRATED");

    double lp_cell_low = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeCellPack, std::log(100.0));
    double lp_cell_high = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeCellPack, std::log(50000.0));
    assert(lp_cell_high > lp_cell_low);
    assert(lp_cell_high < -9.0 && lp_cell_low >= -15.5);

    double lp_user_1 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeUserDb, -6.9, 1);
    double lp_user_10 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeUserDb, -5.0, 10);
    double lp_user_1000 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeUserDb, -2.0, 1000);
    assert(lp_user_10 > lp_user_1);
    assert(lp_user_1000 >= lp_user_10 && lp_user_1000 <= -5.6 + 1e-9); // Capped sublinearly, never exceeds high-freq daily anchors

    double lp_oov2 = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kOovFallback, 0.0, 0, 2);
    assert(std::abs(lp_oov2 - (-45.0)) < 1e-6);

    // 3. T9NgramModel telescoping, HasBigram / HasTrigram, non-double-counting & missing/corrupt fallback
    const auto dir = std::filesystem::temp_directory_path() /
        ("volare-calib-test-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    std::filesystem::create_directories(dir);
    const std::string lm_path = BuildSyntheticLm(dir / "syn.lm");
    const std::string missing_path = (dir / "missing.lm").string();

    auto model = T9NgramModel::Open(lm_path);
    assert(model && T9NgramModel::GetState(lm_path) == T9NgramModel::LoadState::kReady);
    assert(model->HasBigram(model->Id("准备"), model->Id("去")));
    assert(!model->HasBigram(model->Id("我"), model->Id("商场")));
    assert(model->HasTrigram(model->Id("准备"), model->Id("去"), model->Id("机场")));
    assert(!model->HasTrigram(model->Id("准备"), model->Id("我"), model->Id("机场")));

    int32_t h2 = T9NgramModel::kUnseen, h1 = T9NgramModel::kUnseen;
    bool bos = false;
    XiaoheScoreCalibrator::ExtractHistory(*model, "我准备去", &h2, &h1, &bos);
    assert(!bos && h2 == model->Id("准备") && h1 == model->Id("去"));

    WordScoreComponents comp_jc;
    comp_jc.source = XiaoheWordSourceKind::kRimeStaticDict;
    comp_jc.calibration_status = CalibrationStatus::kCorpusExact;
    comp_jc.calibrated_lexicon_score = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(500000.0));
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady, h2, h1, bos, "机场", &comp_jc);

    WordScoreComponents comp_sc = comp_jc;
    comp_sc.calibrated_lexicon_score = XiaoheScoreCalibrator::CalibrateLexiconScore(XiaoheWordSourceKind::kRimeStaticDict, std::log(350000.0));
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady, h2, h1, bos, "商场", &comp_sc);

    assert(comp_jc.ngram_model_ready && comp_jc.ngram_in_vocab);
    assert(comp_jc.ngram_bigram_hit && comp_jc.ngram_trigram_hit);
    // Check telescoping sum == LogProb3(h2, h1, wid)
    const double sum_jc = comp_jc.ngram_unigram_score + comp_jc.ngram_bigram_score + comp_jc.ngram_trigram_score;
    assert(std::abs(sum_jc - model->LogProb3(h2, h1, model->Id("机场"))) < 1e-5);
    assert(comp_jc.ngram_bigram_score > comp_sc.ngram_bigram_score);
    assert(comp_jc.ngram_trigram_score > comp_sc.ngram_trigram_score);
    assert(XiaoheScoreCalibrator::CombineWordLmScore(comp_jc) > XiaoheScoreCalibrator::CombineWordLmScore(comp_sc));

    // Verify convex combination prevents double-counting when static_lp is perturbed
    WordScoreComponents no_ctx_a = comp_jc;
    no_ctx_a.ngram_bigram_score = 0.0;
    no_ctx_a.ngram_trigram_score = 0.0;
    double combined_a = XiaoheScoreCalibrator::CombineWordLmScore(no_ctx_a);
    double expected_a = 0.88 * comp_jc.calibrated_lexicon_score + 0.12 * comp_jc.ngram_unigram_score;
    assert(std::abs(combined_a - expected_a) < 1e-6);

    // Empty / punct / English / OOV / Missing fallback
    int32_t eb2 = -1, eb1 = -1; bool ebos = false;
    XiaoheScoreCalibrator::ExtractHistory(*model, "我准备去。", &eb2, &eb1, &ebos);
    assert(ebos && eb1 == T9NgramModel::kUnseen);

    XiaoheScoreCalibrator::ExtractHistory(*model, "use GitHub ", &eb2, &eb1, &ebos);
    assert(!ebos && eb1 == T9NgramModel::kUnseen && eb2 == T9NgramModel::kUnseen);
    WordScoreComponents comp_en;
    XiaoheScoreCalibrator::EvaluateWordNgram(model, T9NgramModel::LoadState::kReady, eb2, eb1, ebos, "外星词", &comp_en);
    assert(comp_en.ngram_model_ready && !comp_en.ngram_in_vocab && std::isfinite(comp_en.ngram_unigram_score));

    WordScoreComponents comp_miss;
    comp_miss.calibrated_lexicon_score = -8.0;
    auto miss_m = T9NgramModel::Open(missing_path);
    XiaoheScoreCalibrator::EvaluateWordNgram(miss_m, T9NgramModel::GetState(missing_path), h2, h1, bos, "机场", &comp_miss);
    assert(!comp_miss.ngram_model_ready);
    assert(std::abs(XiaoheScoreCalibrator::CombineWordLmScore(comp_miss) - (-8.0)) < 1e-9);

    std::filesystem::remove_all(dir);
    std::cout << "TEST_PHASE2B_SCORE_CALIBRATION: PASS\n";
}

}  // namespace

int main(int argc, char** argv) {
    RunUnitAssertions();
    if (argc < 5 || std::string(argv[1]) != "--calibration-report") {
        return 0;
    }

    const std::string jsonl_path = argv[2];
    const std::string lm_path = argv[3];
    const std::string out_json = argv[4];

    // Load raw dict weights for common / mid / rare static buckets + calibration target weights
    std::unordered_map<std::string, double> static_raw_w;
    std::vector<double> common_lp, mid_lp, rare_lp;
    const std::vector<std::string> dict_files = {
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/8105.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/base.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/ext.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cyime_terms.dict.yaml",
    };
    for (const auto& df : dict_files) {
        std::ifstream in(df);
        if (!in.is_open()) continue;
        std::string line;
        bool body = false;
        while (std::getline(in, line)) {
            if (!line.empty() && line.back() == '\r') line.pop_back();
            if (!body) {
                if (line == "...") body = true;
                continue;
            }
            if (line.empty() || line[0] == '#') continue;
            size_t t1 = line.find('\t');
            if (t1 == std::string::npos) continue;
            size_t t2 = line.find('\t', t1 + 1);
            std::string word = line.substr(0, t1);
            double w = 0.0;
            if (t2 != std::string::npos) {
                size_t t3 = line.find('\t', t2 + 1);
                std::string ws = (t3 == std::string::npos) ? line.substr(t2 + 1) : line.substr(t2 + 1, t3 - t2 - 1);
                w = std::strtod(ws.c_str(), nullptr);
            }
            double raw_ln = (w > 0.0) ? std::log(w) : -36.04365;
            auto it = static_raw_w.find(word);
            if (it == static_raw_w.end() || raw_ln > it->second) {
                static_raw_w[word] = raw_ln;
            }
            double cal = volare::XiaoheScoreCalibrator::CalibrateLexiconScore(
                volare::XiaoheWordSourceKind::kRimeStaticDict, raw_ln);
            if (w >= 100000.0 && common_lp.size() < 20000) common_lp.push_back(cal);
            else if (w >= 1000.0 && w < 100000.0 && mid_lp.size() < 20000) mid_lp.push_back(cal);
            else if (rare_lp.size() < 20000) rare_lp.push_back(cal);
        }
    }

    auto model = T9NgramModel::Open(lm_path);
    const auto mstate = T9NgramModel::GetState(lm_path);
    assert(model && mstate == T9NgramModel::LoadState::kReady);

    // Scan ONLY split == "calibration" (never holdout)
    std::ifstream jf(jsonl_path);
    assert(jf.is_open());
    std::string line;
    size_t cal_count = 0;
    size_t ng_in_vocab = 0, ng_bi_hits = 0, ng_tri_hits = 0;
    size_t cell_count = 0;
    std::vector<double> cell_cal_lp, userdb_sim_lp;
    std::vector<double> cal_lex_lp, ng_uni, ng_bi, ng_tri, ng_combined;

    auto extract_field = [](const std::string& s, const std::string& key) -> std::string {
        std::string pat = "\"" + key + "\": \"";
        size_t p = s.find(pat);
        if (p == std::string::npos) {
            pat = "\"" + key + "\":\"";
            p = s.find(pat);
        }
        if (p == std::string::npos) return "";
        p += pat.size();
        size_t q = s.find('"', p);
        if (q == std::string::npos) return "";
        return s.substr(p, q - p);
    };

    while (std::getline(jf, line)) {
        if (line.empty()) continue;
        if (extract_field(line, "split") != "calibration") continue;
        cal_count++;
        std::string out_word = extract_field(line, "intended_output");
        std::string left_ctx = extract_field(line, "left_context");
        std::string stratum = extract_field(line, "stratum");

        volare::WordScoreComponents comp;
        if (stratum == "S5_USER_DICT") {
            comp.source = volare::XiaoheWordSourceKind::kRimeCellPack;
            comp.calibration_status = volare::CalibrationStatus::kCalibrationFitted;
            comp.calibrated_lexicon_score = volare::XiaoheScoreCalibrator::CalibrateLexiconScore(
                volare::XiaoheWordSourceKind::kRimeCellPack, std::log(250.0));
            cell_count++;
            cell_cal_lp.push_back(comp.calibrated_lexicon_score);
        } else {
            auto it = static_raw_w.find(out_word);
            double raw_ln = (it != static_raw_w.end()) ? it->second : -1.0;
            comp.source = (it != static_raw_w.end())
                ? volare::XiaoheWordSourceKind::kRimeStaticDict
                : volare::XiaoheWordSourceKind::kOovFallback;
            comp.calibration_status = volare::XiaoheScoreCalibrator::DefaultStatusForSource(comp.source);
            comp.calibrated_lexicon_score = volare::XiaoheScoreCalibrator::CalibrateLexiconScore(
                comp.source, raw_ln, 0, 2);
            if (it != static_raw_w.end()) cal_lex_lp.push_back(comp.calibrated_lexicon_score);
        }

        int32_t h2 = T9NgramModel::kUnseen, h1 = T9NgramModel::kUnseen;
        bool bos = false;
        volare::XiaoheScoreCalibrator::ExtractHistory(*model, left_ctx, &h2, &h1, &bos);
        volare::XiaoheScoreCalibrator::EvaluateWordNgram(model, mstate, h2, h1, bos, out_word, &comp);
        if (comp.ngram_in_vocab) ng_in_vocab++;
        if (comp.ngram_bigram_hit) ng_bi_hits++;
        if (comp.ngram_trigram_hit) ng_tri_hits++;
        ng_uni.push_back(comp.ngram_unigram_score);
        ng_bi.push_back(comp.ngram_bigram_score);
        ng_tri.push_back(comp.ngram_trigram_score);
        ng_combined.push_back(volare::XiaoheScoreCalibrator::CombineWordLmScore(comp));
    }
    for (int commits : {1, 2, 3, 5, 8, 15, 25}) {
        userdb_sim_lp.push_back(volare::XiaoheScoreCalibrator::CalibrateLexiconScore(
            volare::XiaoheWordSourceKind::kRimeUserDb, -6.5, commits));
    }

    auto summarize = [](std::vector<double> v) {
        struct S { size_t n = 0; double min = 0, p10 = 0, p50 = 0, p90 = 0, max = 0, mean = 0; } s;
        if (v.empty()) return s;
        std::sort(v.begin(), v.end());
        s.n = v.size();
        s.min = v.front();
        s.p10 = v[static_cast<size_t>((s.n - 1) * 0.10)];
        s.p50 = v[static_cast<size_t>((s.n - 1) * 0.50)];
        s.p90 = v[static_cast<size_t>((s.n - 1) * 0.90)];
        s.max = v.back();
        double tot = 0.0;
        for (double x : v) tot += x;
        s.mean = tot / s.n;
        return s;
    };

    const auto& cfg = volare::DefaultScoreCalibrationConfig();
    std::ofstream out(out_json);
    assert(out.is_open());
    auto write_stat = [&](const char* name, std::vector<double> v, bool comma) {
        auto s = summarize(std::move(v));
        out << "    \"" << name << "\": {\"count\": " << s.n
            << ", \"min\": " << s.min << ", \"p10\": " << s.p10
            << ", \"p50\": " << s.p50 << ", \"p90\": " << s.p90
            << ", \"max\": " << s.max << ", \"mean\": " << s.mean << "}"
            << (comma ? "," : "") << "\n";
    };

    out << "{\n"
        << "  \"split_used\": \"calibration_only\",\n"
        << "  \"calibration_samples\": " << cal_count << ",\n"
        << "  \"holdout_samples_read\": 0,\n"
        << "  \"source_calibration_status\": {\n"
        << "    \"RIME_STATIC_DICT\": \"CORPUS_EXACT\",\n"
        << "    \"RIME_CELL_PACK\": \"CALIBRATION_FITTED\",\n"
        << "    \"RIME_USER_DB\": \"UNCALIBRATED\",\n"
        << "    \"OOV_FALLBACK\": \"UNCALIBRATED\"\n"
        << "  },\n"
        << "  \"fitted_parameters\": {\n"
        << "    \"rime_static_log_z\": " << cfg.rime_static_log_z << ",\n"
        << "    \"cell_pack_intercept\": " << cfg.cell_pack_intercept << ",\n"
        << "    \"cell_pack_slope\": " << cfg.cell_pack_slope << ",\n"
        << "    \"ngram_unigram_alpha\": " << cfg.ngram_unigram_alpha << ",\n"
        << "    \"ngram_bigram_weight\": " << cfg.ngram_bigram_weight << ",\n"
        << "    \"ngram_trigram_weight\": " << cfg.ngram_trigram_weight << "\n"
        << "  },\n"
        << "  \"ngram_calibration_coverage\": {\n"
        << "    \"in_vocab_count\": " << ng_in_vocab << ",\n"
        << "    \"in_vocab_pct\": " << (100.0 * ng_in_vocab / std::max<size_t>(1, cal_count)) << ",\n"
        << "    \"direct_bigram_hits\": " << ng_bi_hits << ",\n"
        << "    \"direct_bigram_pct\": " << (100.0 * ng_bi_hits / std::max<size_t>(1, cal_count)) << ",\n"
        << "    \"direct_trigram_hits\": " << ng_tri_hits << ",\n"
        << "    \"direct_trigram_pct\": " << (100.0 * ng_tri_hits / std::max<size_t>(1, cal_count)) << "\n"
        << "  },\n"
        << "  \"distributions\": {\n";
    write_stat("static_common_words_lp", std::move(common_lp), true);
    write_stat("static_mid_words_lp", std::move(mid_lp), true);
    write_stat("static_rare_words_lp", std::move(rare_lp), true);
    write_stat("calibration_static_targets_lp", std::move(cal_lex_lp), true);
    write_stat("cell_pack_calibration_s5_lp", std::move(cell_cal_lp), true);
    write_stat("userdb_uncalibrated_conservative_lp", std::move(userdb_sim_lp), true);
    write_stat("ngram_unigram_ln", std::move(ng_uni), true);
    write_stat("ngram_bigram_delta_ln", std::move(ng_bi), true);
    write_stat("ngram_trigram_delta_ln", std::move(ng_tri), true);
    write_stat("combined_non_double_counted_lm", std::move(ng_combined), false);
    out << "  }\n}\n";
    return 0;
}
