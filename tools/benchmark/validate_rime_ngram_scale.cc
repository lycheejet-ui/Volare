// Standalone technical validation prototype for T9NgramModel & Rime score scale unification.
// Links directly against production app/src/main/jni/librime-t9/src/t9_ngram_model.cc.

#include "t9_ngram_model.h"

#include <cmath>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>

namespace {

constexpr double kRimeKs = 18.420680743952367;  // ln(1e8), from librime dictionary.cc

struct DictStats {
    double total_raw_weight = 0.0;
    size_t entries = 0;
    std::unordered_map<std::string, double> max_raw_weight;
};

DictStats LoadDictWeights(const std::string& path) {
    DictStats ds;
    std::ifstream in(path);
    if (!in.is_open()) return ds;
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
        double w = 10.0;
        if (t2 != std::string::npos) {
            size_t t3 = line.find('\t', t2 + 1);
            std::string ws = (t3 == std::string::npos) ? line.substr(t2 + 1) : line.substr(t2 + 1, t3 - t2 - 1);
            char* endp = nullptr;
            double v = std::strtod(ws.c_str(), &endp);
            if (endp != ws.c_str() && v > 0.0) w = v;
        }
        ds.total_raw_weight += w;
        ds.entries++;
        auto it = ds.max_raw_weight.find(word);
        if (it == ds.max_raw_weight.end() || w > it->second) {
            ds.max_raw_weight[word] = w;
        }
    }
    return ds;
}

double SimulatedUserDbWeight(int commits, int present_tick = 1000, double dee = 1.0, double cred = 0.0) {
    // Matches librime/src/rime/dict/user_dictionary.cc formula_p approximation when d == present_tick
    double p = (static_cast<double>(commits) / static_cast<double>(present_tick)) * (0.5 + 0.5 * dee);
    return std::log(std::max(p, 1e-12)) + cred;
}

std::string EscapeJson(const std::string& s) {
    std::string out;
    for (char c : s) {
        if (c == '"' || c == '\\') out.push_back('\\');
        out.push_back(c);
    }
    return out;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 7) {
        std::cerr << "Usage: validate_rime_ngram_scale <v2.lm> <v3.lm> <missing_tmp.lm> <base.dict.yaml> <8105.dict.yaml> <cyime_terms.dict.yaml> <out.json>\n";
        return 2;
    }
    const std::string v2_path = argv[1];
    const std::string v3_path = argv[2];
    const std::string missing_path = argv[3];
    const std::string base_dict = argv[4];
    const std::string dict_8105 = argv[5];
    const std::string cyime_dict = argv[6];
    const std::string out_json = (argc >= 8) ? argv[7] : "";

    auto m2a = T9NgramModel::Open(v2_path);
    auto m2b = T9NgramModel::Open(v2_path);
    auto m3 = T9NgramModel::Open(v3_path);
    auto m_missing_1 = T9NgramModel::Open(missing_path);

    if (!m2a || !m3) {
        std::cerr << "Failed to Open v2 or v3 model\n";
        return 1;
    }

    const bool repeated_open_same_ptr = (m2a.get() == m2b.get());
    // Demonstrate negative cache behavior: create missing_path AFTER first Open(missing_path)
    {
        std::ifstream src(v3_path, std::ios::binary);
        std::ofstream dst(missing_path, std::ios::binary);
        dst << src.rdbuf();
    }
    auto m_missing_after_create = T9NgramModel::Open(missing_path);
    const bool negative_cache_persists = (m_missing_1 == nullptr && m_missing_after_create == nullptr);

    // Concurrent multi-thread read test before and after ReleaseResidentPages()
    std::vector<std::thread> threads;
    double ref_chain = 0.0;
    {
        std::vector<int32_t> parts;
        m3->Decompose("我们今天去吃饭", &parts);
        int32_t l2 = T9NgramModel::kUnseen, l1 = T9NgramModel::kUnseen;
        ref_chain = m3->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, true, parts, &l2, &l1);
    }
    bool threads_ok = true;
    std::vector<double> thread_scores(4, 0.0);
    for (int t = 0; t < 4; ++t) {
        threads.emplace_back([&, t]() {
            std::vector<int32_t> parts;
            m3->Decompose("我们今天去吃饭", &parts);
            int32_t l2 = T9NgramModel::kUnseen, l1 = T9NgramModel::kUnseen;
            thread_scores[t] = m3->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, true, parts, &l2, &l1);
        });
    }
    for (auto& th : threads) th.join();
    for (double s : thread_scores) {
        if (std::abs(s - ref_chain) > 1e-6) threads_ok = false;
    }

    T9NgramModel::ReleaseResidentPages();
    double after_release_chain = 0.0;
    {
        std::vector<int32_t> parts;
        m3->Decompose("我们今天去吃饭", &parts);
        int32_t l2 = T9NgramModel::kUnseen, l1 = T9NgramModel::kUnseen;
        after_release_chain = m3->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, true, parts, &l2, &l1);
    }
    const bool survives_release = std::abs(after_release_chain - ref_chain) < 1e-6;

    // Context present vs absent test
    int32_t id_jintian = m3->Id("今天");
    int32_t id_wanshang = m3->Id("晚上");
    int32_t id_women = m3->Id("我们");
    double lp_no_ctx = m3->Start(id_wanshang, false);
    double lp_bos_ctx = m3->Start(id_wanshang, true);
    double lp_bigram_ctx = m3->LogProb(id_jintian, id_wanshang);
    double lp_trigram_ctx = m3->LogProb3(id_women, id_jintian, id_wanshang);
    int32_t id_oov = m3->Id("伏拉雷输入法");
    std::vector<int32_t> oov_parts;
    m3->Decompose("伏拉雷输入法", &oov_parts);
    int32_t oov_l2 = T9NgramModel::kUnseen, oov_l1 = T9NgramModel::kUnseen;
    double lp_oov_chain = m3->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, false, oov_parts, &oov_l2, &oov_l1);

    DictStats base_ds = LoadDictWeights(base_dict);
    DictStats single_ds = LoadDictWeights(dict_8105);
    DictStats cyime_ds = LoadDictWeights(cyime_dict);

    struct Probe {
        const char* category;
        const char* text;
        bool is_cell_gp;
        double sim_raw_weight;
        int sim_user_commits;
    };
    const Probe probes[] = {
        {"1_char_high", "的", false, 0.0, 0},
        {"1_char_mid", "把", false, 0.0, 0},
        {"2_char_high", "我们", false, 0.0, 0},
        {"2_char_mid", "问题", false, 0.0, 0},
        {"2_char_low", "跟手", false, 0.0, 0},
        {"3_4_char_phrase", "越来越好", false, 0.0, 0},
        {"3_4_char_phrase", "输入法", false, 0.0, 0},
        {"oov_user_entry", "伏拉雷输入法", false, 0.0, 1},
        {"google_pinyin_cell", "云计算集群", true, 50000.0, 0},
        {"google_pinyin_cell", "自定义热词", true, 120.0, 0},
    };

    std::ostringstream js;
    js << "{\n";
    js << "  \"model_metadata\": {\n";
    js << "    \"v2_version\": " << m2a->Version() << ", \"v2_words\": " << m2a->Words() << ",\n";
    js << "    \"v3_version\": " << m3->Version() << ", \"v3_words\": " << m3->Words() << ",\n";
    js << "    \"repeated_open_same_ptr\": " << (repeated_open_same_ptr ? "true" : "false") << ",\n";
    js << "    \"negative_cache_persists_after_file_created\": " << (negative_cache_persists ? "true" : "false") << ",\n";
    js << "    \"concurrent_threads_consistent\": " << (threads_ok ? "true" : "false") << ",\n";
    js << "    \"survives_release_resident_pages\": " << (survives_release ? "true" : "false") << ",\n";
    js << "    \"production_t9_ngram_bundled_in_apk\": false\n";
    js << "  },\n";
    js << "  \"context_and_oov_behavior\": {\n";
    js << "    \"word_wanshang_id\": " << id_wanshang << ",\n";
    js << "    \"start_no_bos\": " << lp_no_ctx << ",\n";
    js << "    \"start_with_bos\": " << lp_bos_ctx << ",\n";
    js << "    \"bigram_jintian_wanshang\": " << lp_bigram_ctx << ",\n";
    js << "    \"trigram_women_jintian_wanshang\": " << lp_trigram_ctx << ",\n";
    js << "    \"oov_phrase_id\": " << id_oov << ",\n";
    js << "    \"oov_decomposed_parts\": " << oov_parts.size() << ",\n";
    js << "    \"oov_chain_score\": " << lp_oov_chain << ",\n";
    js << "    \"sentence_chain_v2\": " << [&]() {
            std::vector<int32_t> p; m2a->Decompose("我们今天去吃饭", &p);
            int32_t a, b; return m2a->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, true, p, &a, &b);
        }() << ",\n";
    js << "    \"sentence_chain_v3\": " << ref_chain << "\n";
    js << "  },\n";
    js << "  \"dictionary_totals\": {\n";
    js << "    \"base_entries\": " << base_ds.entries << ", \"base_total_raw_weight\": " << base_ds.total_raw_weight
       << ", \"base_lnZ_minus_ln1e8\": " << (std::log(std::max(1.0, base_ds.total_raw_weight)) - kRimeKs) << ",\n";
    js << "    \"single_8105_entries\": " << single_ds.entries << ", \"single_8105_total_raw_weight\": " << single_ds.total_raw_weight << ",\n";
    js << "    \"cyime_terms_entries\": " << cyime_ds.entries << ", \"cyime_terms_total_raw_weight\": " << cyime_ds.total_raw_weight << "\n";
    js << "  },\n";
    js << "  \"scale_comparison_samples\": [\n";
    for (size_t i = 0; i < sizeof(probes) / sizeof(probes[0]); ++i) {
        const auto& pr = probes[i];
        double raw_w = pr.sim_raw_weight;
        if (!pr.is_cell_gp) {
            if (base_ds.max_raw_weight.count(pr.text)) raw_w = std::max(raw_w, base_ds.max_raw_weight[pr.text]);
            if (single_ds.max_raw_weight.count(pr.text)) raw_w = std::max(raw_w, single_ds.max_raw_weight[pr.text]);
            if (cyime_ds.max_raw_weight.count(pr.text)) raw_w = std::max(raw_w, cyime_ds.max_raw_weight[pr.text]);
        }
        double rime_dict_weight = (raw_w > 0.0) ? (std::log(raw_w) - kRimeKs) : -99.0;
        double normalized_unigram_prob = (raw_w > 0.0 && base_ds.total_raw_weight > 0.0)
            ? std::log(raw_w / base_ds.total_raw_weight) : -99.0;
        int32_t nid = m3->Id(pr.text);
        double ngram_start = -99.0;
        if (nid != T9NgramModel::kUnseen) {
            ngram_start = m3->Start(nid, false);
        } else {
            std::vector<int32_t> ps;
            m3->Decompose(pr.text, &ps);
            int32_t a = T9NgramModel::kUnseen, b = T9NgramModel::kUnseen;
            ngram_start = m3->Chain(T9NgramModel::kUnseen, T9NgramModel::kUnseen, true, false, ps, &a, &b);
        }
        double userdb_w = pr.sim_user_commits > 0 ? SimulatedUserDbWeight(pr.sim_user_commits) : -99.0;

        js << "    {\"category\": \"" << pr.category << "\", \"text\": \"" << EscapeJson(pr.text) << "\", "
           << "\"raw_weight\": " << raw_w << ", "
           << "\"rime_dict_weight_ln_minus_kS\": " << rime_dict_weight << ", "
           << "\"normalized_base_unigram_ln\": " << normalized_unigram_prob << ", "
           << "\"ngram_id\": " << nid << ", "
           << "\"t9_ngram_start_or_chain_ln\": " << ngram_start << ", "
           << "\"userdb_sim_weight_ln\": " << userdb_w << "}";
        if (i + 1 < sizeof(probes) / sizeof(probes[0])) js << ",";
        js << "\n";
    }
    js << "  ]\n";
    js << "}\n";

    std::string payload = js.str();
    if (!out_json.empty()) {
        std::ofstream of(out_json);
        of << payload;
    }
    std::cout << payload;
    return 0;
}
