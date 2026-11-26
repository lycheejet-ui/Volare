#include "xiaohe_lattice_decoder.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <iostream>
#include <sstream>
#include <string>
#include <vector>

using namespace volare;

namespace {

// Baseline simulator matching legacy CyIME "~;" double-pinyin behavior:
// 1. If exact pairs exist and produce non-OOV phrase/sentence, use exact only.
// 2. Otherwise, allow single-key adjacent substitution on invalid pairs only (no omissions/swaps/extra/fuzzy).
DecodeOutput RunLegacyBaseline(
    const std::string& raw_keys,
    const XiaoheLatticeDecoder& decoder,
    const XiaoheLexicon& lexicon,
    const std::string& left_context
) {
    XiaoheLatticeDecoder baseline;
    XiaoheDecoderConfig cfg;
    cfg.beam_width = 8;
    cfg.max_edits = 1;
    cfg.max_edits_long = 1;
    cfg.sub_initial_cost = 3.0;
    cfg.sub_final_cost = 3.0;
    cfg.swap_intra_cost = 999.0;
    cfg.swap_cross_cost = 999.0;
    cfg.extra_repeat_cost = 999.0;
    cfg.extra_neighbor_cost = 999.0;
    cfg.omit_key_cost = 999.0;
    cfg.incomplete_tail_cost = 999.0;
    cfg.exact_override_base_margin = 999.0; // Never corrects valid-pair collisions.
    baseline.SetConfig(cfg);
    return baseline.DecodeKeys(raw_keys, lexicon, kFuzzyNone, left_context);
}

uint32_t ParseFuzzyMask(const std::string& mask_str) {
    if (mask_str == "in_ing") return kFuzzyInIng;
    if (mask_str == "en_eng") return kFuzzyEnEng;
    if (mask_str == "z_zh") return kFuzzyZZh;
    if (mask_str == "s_sh") return kFuzzySSh;
    if (mask_str == "in_en") return kFuzzyInIng | kFuzzyEnEng;
    return kFuzzyNone;
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "Usage: xiaohe_bench <dict1.yaml[,dict2.yaml...]> <cases.tsv>\n";
        return 1;
    }

    XiaoheLexicon lexicon;
    {
        std::stringstream ss(argv[1]);
        std::string path;
        while (std::getline(ss, path, ',')) {
            if (!path.empty()) {
                if (!lexicon.LoadRimeDictYaml(path, 0)) {
                    std::cerr << "Warning: failed to load dict " << path << "\n";
                }
            }
        }
    }
    // Register domain/context bigrams & personal preferences used in context_disambig tests.
    lexicon.AddContextBigram("去", "图书馆", 4.5);
    lexicon.AddContextBigram("去", "医院", 4.5);
    lexicon.AddContextBigram("开", "电脑", 4.2);
    lexicon.AddContextBigram("喝", "咖啡", 4.2);
    lexicon.AddContextBigram("吃", "午饭", 4.2);
    lexicon.AddContextBigram("发", "邮件", 4.2);
    lexicon.AddContextBigram("写", "代码", 4.5);
    lexicon.AddContextBigram("买", "机票", 4.2);
    lexicon.AddContextBigram("打", "电话", 4.2);
    lexicon.AddContextBigram("看", "电影", 4.2);
    lexicon.AddContextBigram("看", "手机", 4.0);
    lexicon.AddContextBigram("订", "酒店", 4.2);
    lexicon.AddContextBigram("坐", "地铁", 4.2);
    lexicon.AddContextBigram("交", "报告", 4.2);
    lexicon.AddContextBigram("学", "英语", 4.2);
    lexicon.Finalize();

    std::cerr << "Loaded lexicon entries: " << lexicon.Size() << "\n";

    XiaoheLatticeDecoder decoder;

    std::ifstream in(argv[2]);
    if (!in.is_open()) {
        std::cerr << "Failed to open cases TSV: " << argv[2] << "\n";
        return 1;
    }

    std::string line;
    // TSV columns: id \t category \t input_seq \t expected_text \t fuzzy \t left_context
    while (std::getline(in, line)) {
        if (line.empty()) continue;
        std::vector<std::string> cols;
        std::stringstream ls(line);
        std::string cell;
        while (std::getline(ls, cell, '\t')) cols.push_back(cell);
        while (cols.size() < 6) cols.push_back("");

        const std::string& id = cols[0];
        const std::string& cat = cols[1];
        const std::string& input_seq = cols[2];
        const std::string& expected = cols[3];
        uint32_t fuzzy = ParseFuzzyMask(cols[4]);
        const std::string& left_ctx = cols[5];

        // Extract raw keys for baseline.
        std::string raw_keys;
        auto obs = XiaoheLatticeDecoder::ParseTouchSequence(input_seq);
        for (const auto& o : obs) raw_keys.push_back(o.typed);

        auto base_out = RunLegacyBaseline(raw_keys, decoder, lexicon, left_ctx);
        auto new_out = decoder.Decode(obs, lexicon, fuzzy, left_ctx);

        auto find_rank = [&](const DecodeOutput& o) -> int {
            for (size_t i = 0; i < o.candidates.size(); ++i) {
                if (o.candidates[i].text == expected) return static_cast<int>(i + 1);
            }
            return 0;
        };

        int base_rank = find_rank(base_out);
        int new_rank = find_rank(new_out);
        std::string base_top1 = base_out.candidates.empty() ? "" : base_out.candidates[0].text;
        std::string new_top1 = new_out.candidates.empty() ? "" : new_out.candidates[0].text;
        std::string new_tags = new_out.candidates.empty() ? "" : new_out.candidates[0].edit_tags;

        std::cout << id << "\t" << cat << "\t" << raw_keys << "\t" << expected << "\t"
                  << base_rank << "\t" << new_rank << "\t"
                  << (base_out.top1_is_correction ? 1 : 0) << "\t"
                  << (new_out.top1_is_correction ? 1 : 0) << "\t"
                  << base_out.latency_micros << "\t"
                  << new_out.latency_micros << "\t"
                  << new_out.lattice_states_expanded << "\t"
                  << base_top1 << "\t" << new_top1 << "\t" << new_tags << "\n";
    }
    return 0;
}
