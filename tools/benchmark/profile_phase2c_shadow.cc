// Phase 2C Host C++ Profiler for ShuangpinLatticeV2ShadowDecoder & T9NgramModel.
// Measures baseline and per-commit Top-1/Top-3, Recall, Clean FCR, 7-stage P50/P95/P99 latency,
// beam expansions, dedup dropped paths, WordSource lookup counts, and resident memory.

#include "xiaohe_lattice_v2_shadow.h"
#include "xiaohe_lattice_decoder.h"
#include "xiaohe_word_source.h"
#include "t9_ngram_model.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#if defined(__APPLE__)
#include <mach/mach.h>
#endif

namespace {

struct BenchSample {
    std::string id;
    std::string split;
    std::string stratum;
    std::string error_type;
    std::string left_context;
    std::string input_keys;
    std::string intended_output;
    bool should_correct = false;
    std::vector<std::string> acceptable;
    std::vector<volare::TouchKeyObs> touch_obs;
};

size_t ReadCurrentRssKb() {
#if defined(__APPLE__)
    mach_task_basic_info info{};
    mach_msg_type_number_t count = MACH_TASK_BASIC_INFO_COUNT;
    if (task_info(mach_task_self(), MACH_TASK_BASIC_INFO,
                  reinterpret_cast<task_info_t>(&info), &count) == KERN_SUCCESS) {
        return static_cast<size_t>(info.resident_size / 1024ULL);
    }
    return 0;
#else
    std::ifstream in("/proc/self/status");
    std::string line;
    while (std::getline(in, line)) {
        if (line.rfind("VmRSS:", 0) == 0) {
            size_t kb = 0;
            for (char c : line) {
                if (c >= '0' && c <= '9') kb = kb * 10 + static_cast<size_t>(c - '0');
            }
            return kb;
        }
    }
    return 0;
#endif
}

std::string ReadJsonStringAt(const std::string& s, size_t start, size_t* end_pos) {
    std::string out;
    size_t i = start + 1;
    while (i < s.size()) {
        char c = s[i++];
        if (c == '"') {
            if (end_pos) *end_pos = i;
            return out;
        }
        if (c == '\\' && i < s.size()) {
            char e = s[i++];
            switch (e) {
                case '"': out.push_back('"'); break;
                case '\\': out.push_back('\\'); break;
                case '/': out.push_back('/'); break;
                case 'b': out.push_back('\b'); break;
                case 'f': out.push_back('\f'); break;
                case 'n': out.push_back('\n'); break;
                case 'r': out.push_back('\r'); break;
                case 't': out.push_back('\t'); break;
                case 'u': {
                    if (i + 4 <= s.size()) {
                        uint32_t cp = std::stoul(s.substr(i, 4), nullptr, 16);
                        i += 4;
                        if (cp < 0x80) {
                            out.push_back(static_cast<char>(cp));
                        } else if (cp < 0x800) {
                            out.push_back(static_cast<char>(0xC0 | (cp >> 6)));
                            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
                        } else {
                            out.push_back(static_cast<char>(0xE0 | (cp >> 12)));
                            out.push_back(static_cast<char>(0x80 | ((cp >> 6) & 0x3F)));
                            out.push_back(static_cast<char>(0x80 | (cp & 0x3F)));
                        }
                    }
                    break;
                }
                default: out.push_back(e); break;
            }
        } else {
            out.push_back(c);
        }
    }
    if (end_pos) *end_pos = i;
    return out;
}

std::string ExtractStringField(const std::string& line, const std::string& key) {
    const std::string pat1 = "\"" + key + "\": \"";
    const std::string pat2 = "\"" + key + "\":\"";
    size_t pos = line.find(pat1);
    size_t val_start = 0;
    if (pos != std::string::npos) {
        val_start = pos + pat1.size() - 1;
    } else {
        pos = line.find(pat2);
        if (pos == std::string::npos) return "";
        val_start = pos + pat2.size() - 1;
    }
    return ReadJsonStringAt(line, val_start, nullptr);
}

bool ExtractBoolField(const std::string& line, const std::string& key, bool def_val = false) {
    const std::string pat1 = "\"" + key + "\": ";
    const std::string pat2 = "\"" + key + "\":";
    size_t pos = line.find(pat1);
    size_t off = 0;
    if (pos != std::string::npos) {
        off = pos + pat1.size();
    } else {
        pos = line.find(pat2);
        if (pos == std::string::npos) return def_val;
        off = pos + pat2.size();
    }
    if (line.compare(off, 4, "true") == 0) return true;
    if (line.compare(off, 5, "false") == 0) return false;
    return def_val;
}

std::vector<std::string> ExtractStringArray(const std::string& line, const std::string& key) {
    std::vector<std::string> out;
    size_t pos = line.find("\"" + key + "\"");
    if (pos == std::string::npos) return out;
    size_t lb = line.find('[', pos);
    if (lb == std::string::npos) return out;
    size_t i = lb + 1;
    while (i < line.size()) {
        while (i < line.size() && (line[i] == ' ' || line[i] == ',' || line[i] == '\t')) ++i;
        if (i >= line.size() || line[i] == ']') break;
        if (line[i] == '"') {
            size_t end_p = i;
            out.push_back(ReadJsonStringAt(line, i, &end_p));
            i = end_p;
        } else {
            ++i;
        }
    }
    return out;
}

double PctMs(std::vector<int64_t> v, double p) {
    if (v.empty()) return 0.0;
    std::sort(v.begin(), v.end());
    size_t idx = static_cast<size_t>(std::llround((v.size() - 1) * p));
    if (idx >= v.size()) idx = v.size() - 1;
    return static_cast<double>(v[idx]) / 1000.0;
}

double MeanDouble(const std::vector<int64_t>& v) {
    if (v.empty()) return 0.0;
    double sum = 0.0;
    for (auto x : v) sum += static_cast<double>(x);
    return sum / static_cast<double>(v.size());
}

}  // namespace

int main(int argc, char** argv) {
    const std::string jsonl_path = (argc >= 2)
        ? argv[1]
        : "app/src/correctionBench/assets/ime_lab/correction_benchmark_v1.1.jsonl";
    const std::string lm_path = (argc >= 3)
        ? argv[2]
        : "app/src/correctionBench/assets/ime_lab/phase2a_test_ngram.lm";

    using namespace volare;

    XiaoheLexicon lexicon;
    const std::vector<std::string> dict_files = {
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/8105.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/base.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/ext.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cyime_terms.dict.yaml",
    };
    size_t loaded_dicts = 0;
    for (const auto& df : dict_files) {
        if (lexicon.LoadRimeDictYaml(df, 0) > 0) loaded_dicts++;
    }
    if (loaded_dicts == 0) {
        std::cerr << "No rime_ice dict files loaded.\n";
        return 1;
    }
    lexicon.Finalize();

    HostWordSource word_source(lexicon);
    XiaoheLatticeDecoder helper;
    ShuangpinLatticeV2ShadowDecoder decoder;

    auto ngram = T9NgramModel::Open(lm_path);
    auto ngram_state = T9NgramModel::GetState(lm_path);

    std::ifstream in(jsonl_path);
    if (!in.is_open()) {
        std::cerr << "Failed to open benchmark JSONL: " << jsonl_path << "\n";
        return 2;
    }

    std::vector<BenchSample> samples;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty()) continue;
        BenchSample s;
        s.id = ExtractStringField(line, "id");
        s.split = ExtractStringField(line, "split");
        s.stratum = ExtractStringField(line, "stratum");
        s.error_type = ExtractStringField(line, "error_type");
        s.left_context = ExtractStringField(line, "left_context");
        s.input_keys = ExtractStringField(line, "input_keys");
        s.intended_output = ExtractStringField(line, "intended_output");
        s.should_correct = ExtractBoolField(line, "should_correct", false);
        s.acceptable = ExtractStringArray(line, "acceptable_top1");
        for (char ch : s.input_keys) {
            char lc = (ch >= 'A' && ch <= 'Z') ? static_cast<char>(ch - 'A' + 'a') : ch;
            if (lc >= 'a' && lc <= 'z') {
                TouchKeyObs o;
                o.typed = lc;
                s.touch_obs.push_back(o);
            }
        }
        samples.push_back(std::move(s));
    }

    struct SplitAgg {
        int total = 0;
        int top1 = 0;
        int top3 = 0;
        int recall = 0;
        int clean_cnt = 0;
        int clean_fcr = 0;
        int dup_cands = 0;
    };
    SplitAgg overall, cal, hold;
    std::vector<int64_t> tot_us, ws_us, lat_us, dict_us, ng_us, prune_us, dedup_us, snap_us;
    std::vector<int64_t> expansions, pruned_paths, dedup_paths, ws_lookups;

    // Warmup 20 samples
    for (size_t i = 0; i < std::min<size_t>(20, samples.size()); ++i) {
        decoder.DecodeShadow(
            helper, samples[i].touch_obs, word_source, ngram, ngram_state,
            kFuzzyNone, samples[i].left_context, samples[i].input_keys, "");
    }

    for (const auto& s : samples) {
        auto out = decoder.DecodeShadow(
            helper, s.touch_obs, word_source, ngram, ngram_state,
            kFuzzyNone, s.left_context, s.input_keys, "");

        auto matches = [&](const std::string& cand) {
            return std::find(s.acceptable.begin(), s.acceptable.end(), cand) != s.acceptable.end();
        };
        const bool t1 = !out.candidates.empty() && matches(out.candidates[0].text);
        bool t3 = false;
        bool rec = false;
        std::unordered_set<std::string> uniq;
        int dup = 0;
        for (size_t i = 0; i < out.candidates.size(); ++i) {
            if (!uniq.insert(out.candidates[i].text).second) dup++;
            if (matches(out.candidates[i].text)) {
                rec = true;
                if (i < 3) t3 = true;
            }
        }
        const bool is_clean = (s.error_type == "clean_word" || s.error_type == "hard_negative_clean");
        const bool fcr = is_clean && out.top1_is_correction && !t1;

        auto accum = [&](SplitAgg& a) {
            a.total++;
            if (t1) a.top1++;
            if (t3) a.top3++;
            if (rec) a.recall++;
            if (is_clean) {
                a.clean_cnt++;
                if (fcr) a.clean_fcr++;
            }
            a.dup_cands += dup;
        };
        accum(overall);
        if (s.split == "calibration") accum(cal);
        else if (s.split == "holdout") accum(hold);

        tot_us.push_back(out.perf.total_us);
        ws_us.push_back(out.perf.word_source_lookup_us);
        lat_us.push_back(out.perf.lattice_expansion_us);
        dict_us.push_back(out.perf.dictionary_scoring_us);
        ng_us.push_back(out.perf.ngram_scoring_us);
        prune_us.push_back(out.perf.beam_pruning_us);
        dedup_us.push_back(out.perf.candidate_dedup_us);
        snap_us.push_back(out.perf.snapshot_construction_us);
        expansions.push_back(out.beam_expansions);
        pruned_paths.push_back(out.pruned_paths);
        dedup_paths.push_back(out.dedup_dropped_paths);
        ws_lookups.push_back(out.word_source_lookups);
    }

    auto print_agg = [](const char* name, const SplitAgg& a) {
        const double denom = std::max(1, a.total);
        const double cdenom = std::max(1, a.clean_cnt);
        std::cout << "    \"" << name << "\": {"
                  << "\"count\": " << a.total
                  << ", \"top1_pct\": " << (100.0 * a.top1 / denom)
                  << ", \"top3_pct\": " << (100.0 * a.top3 / denom)
                  << ", \"candidate_recall_pct\": " << (100.0 * a.recall / denom)
                  << ", \"clean_fcr_pct\": " << (100.0 * a.clean_fcr / cdenom)
                  << ", \"duplicate_candidates\": " << a.dup_cands
                  << "}";
    };
    auto print_lat = [](const char* name, const std::vector<int64_t>& v) {
        std::cout << "    \"" << name << "\": {"
                  << "\"p50_ms\": " << PctMs(v, 0.50)
                  << ", \"p95_ms\": " << PctMs(v, 0.95)
                  << ", \"p99_ms\": " << PctMs(v, 0.99)
                  << "}";
    };

    std::cout << "{\n";
    std::cout << "  \"lexicon_entries\": " << lexicon.Size() << ",\n";
    std::cout << "  \"ngram_ready\": " << ((ngram_state == T9NgramModel::LoadState::kReady) ? "true" : "false") << ",\n";
    std::cout << "  \"rss_kb\": " << ReadCurrentRssKb() << ",\n";
    std::cout << "  \"splits\": {\n";
    print_agg("overall", overall); std::cout << ",\n";
    print_agg("calibration", cal); std::cout << ",\n";
    print_agg("holdout", hold); std::cout << "\n  },\n";
    std::cout << "  \"diagnostics\": {\n";
    std::cout << "    \"mean_beam_expansions\": " << MeanDouble(expansions) << ",\n";
    std::cout << "    \"mean_pruned_paths\": " << MeanDouble(pruned_paths) << ",\n";
    std::cout << "    \"mean_dedup_dropped_paths\": " << MeanDouble(dedup_paths) << ",\n";
    std::cout << "    \"mean_word_source_lookups\": " << MeanDouble(ws_lookups) << "\n";
    std::cout << "  },\n";
    std::cout << "  \"latency\": {\n";
    print_lat("shadow_v2_total", tot_us); std::cout << ",\n";
    print_lat("stage_word_source_lookup", ws_us); std::cout << ",\n";
    print_lat("stage_lattice_expansion", lat_us); std::cout << ",\n";
    print_lat("stage_dictionary_scoring", dict_us); std::cout << ",\n";
    print_lat("stage_ngram_scoring", ng_us); std::cout << ",\n";
    print_lat("stage_beam_pruning", prune_us); std::cout << ",\n";
    print_lat("stage_candidate_dedup", dedup_us); std::cout << ",\n";
    print_lat("stage_snapshot_construction", snap_us); std::cout << "\n  }\n}\n";
    return 0;
}
