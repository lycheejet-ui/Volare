// Standalone host C++ benchmark for XiaoheLatticeDecoder.
// Zero production modifications required; compiles directly on macOS/Linux with C++17.
//
// Usage:
//   clang++ -std=c++17 -O2 -I app/src/main/jni/cyime_rime \
//     app/src/main/jni/cyime_rime/xiaohe_word_source.cc \
//     app/src/main/jni/cyime_rime/xiaohe_lattice_decoder.cc \
//     tools/benchmark/xiaohe_host_bench.cc -o /tmp/xiaohe_host_bench

#include "xiaohe_lattice_decoder.h"

#include <algorithm>
#include <cmath>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <unordered_map>
#include <vector>

namespace {

// Minimal dependency-free line parser for pre-flattened TSV exported from JSONL:
// Format per line: id\tsplit\tstratum\terror_type\tshould_correct\tintended_output\tleft_context\tencoded_obs\taccept_pipe_sep
struct HostSample {
    std::string id;
    std::string split;
    std::string stratum;
    std::string error_type;
    bool should_correct = false;
    std::string intended_output;
    std::string left_context;
    std::string encoded_obs;
    std::vector<std::string> acceptable;
};

std::vector<std::string> Split(const std::string& s, char delim) {
    std::vector<std::string> out;
    std::stringstream ss(s);
    std::string tok;
    while (std::getline(ss, tok, delim)) out.push_back(tok);
    if (!s.empty() && s.back() == delim) out.push_back("");
    return out;
}

double Percentile(std::vector<int64_t> v, double p) {
    if (v.empty()) return 0.0;
    std::sort(v.begin(), v.end());
    size_t idx = static_cast<size_t>(std::round((v.size() - 1) * p));
    if (idx >= v.size()) idx = v.size() - 1;
    return static_cast<double>(v[idx]);
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "Usage: xiaohe_host_bench <samples.tsv> <dict1.yaml> [dict2.yaml...]\n";
        return 2;
    }
    const std::string tsv_path = argv[1];
    volare::XiaoheLexicon lexicon;
    for (int i = 2; i < argc; ++i) {
        lexicon.LoadRimeDictYaml(argv[i], 0);
    }
    lexicon.Finalize();

    volare::XiaoheLatticeDecoder decoder;

    std::ifstream in(tsv_path);
    if (!in.is_open()) {
        std::cerr << "Failed to open " << tsv_path << "\n";
        return 1;
    }

    std::vector<HostSample> samples;
    std::string line;
    while (std::getline(in, line)) {
        if (line.empty()) continue;
        auto cols = Split(line, '\t');
        if (cols.size() < 9) continue;
        HostSample s;
        s.id = cols[0];
        s.split = cols[1];
        s.stratum = cols[2];
        s.error_type = cols[3];
        s.should_correct = (cols[4] == "1");
        s.intended_output = cols[5];
        s.left_context = cols[6];
        s.encoded_obs = cols[7];
        s.acceptable = Split(cols[8], '|');
        samples.push_back(std::move(s));
    }

    int total = 0, top1 = 0, top3 = 0, clean_total = 0, clean_fcr = 0;
    int corr_promoted = 0, corr_accepted = 0;
    std::vector<int64_t> latencies_us;
    std::vector<int64_t> expansions;
    latencies_us.reserve(samples.size());
    expansions.reserve(samples.size());

    for (const auto& s : samples) {
        auto obs = volare::XiaoheLatticeDecoder::ParseTouchSequence(s.encoded_obs);
        auto out = decoder.Decode(obs, lexicon, volare::kFuzzyNone, s.left_context);
        total++;
        latencies_us.push_back(out.latency_micros);
        expansions.push_back(out.lattice_states_expanded);

        auto matches = [&](const std::string& cand) {
            return std::find(s.acceptable.begin(), s.acceptable.end(), cand) != s.acceptable.end();
        };
        if (!out.candidates.empty() && matches(out.candidates[0].text)) top1++;
        bool in3 = false;
        for (size_t i = 0; i < std::min<size_t>(3, out.candidates.size()); ++i) {
            if (matches(out.candidates[i].text)) { in3 = true; break; }
        }
        if (in3) top3++;

        if (!s.should_correct) {
            clean_total++;
            if (out.top1_is_correction) clean_fcr++;
        }
        if (out.top1_is_correction) {
            corr_promoted++;
            if (!out.candidates.empty() && matches(out.candidates[0].text)) corr_accepted++;
        }
    }

    std::cout << "HOST_XIAOHE_SUMMARY"
              << " total=" << total
              << " top1=" << (total ? 100.0 * top1 / total : 0.0)
              << " top3=" << (total ? 100.0 * top3 / total : 0.0)
              << " clean_fcr=" << (clean_total ? 100.0 * clean_fcr / clean_total : 0.0)
              << " promoted_precision=" << (corr_promoted ? 100.0 * corr_accepted / corr_promoted : 0.0)
              << " lat_p50_ms=" << (Percentile(latencies_us, 0.50) / 1000.0)
              << " lat_p95_ms=" << (Percentile(latencies_us, 0.95) / 1000.0)
              << " exp_p50=" << Percentile(expansions, 0.50)
              << " exp_p95=" << Percentile(expansions, 0.95)
              << "\n";
    return 0;
}
