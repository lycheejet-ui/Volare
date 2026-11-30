// Builds a general-domain Chinese word trigram T9NgramModel (v3 compact) strictly from
// open-domain dictionary frequency tables (rime_ice cn_dicts) and general conversational
// transition counts (lccc-base-v1.bin). Zero evaluation corpus files are accessed.

#include <zlib.h>

#include <algorithm>
#include <cassert>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <limits>
#include <sstream>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include "t9_ngram_model.h"
#include "tools/ime_lab/ngram/ngram_write.h"

namespace {

bool IsPureHanUtf8(const std::string& s, size_t* char_count) {
    size_t i = 0;
    size_t chars = 0;
    while (i < s.size()) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        uint32_t cp = 0;
        size_t len = 0;
        if (c < 0x80) {
            return false;
        } else if ((c >> 5) == 0x6 && i + 1 < s.size()) {
            cp = ((c & 0x1F) << 6) | (static_cast<unsigned char>(s[i + 1]) & 0x3F);
            len = 2;
        } else if ((c >> 4) == 0xE && i + 2 < s.size()) {
            cp = ((c & 0x0F) << 12) |
                 ((static_cast<unsigned char>(s[i + 1]) & 0x3F) << 6) |
                 (static_cast<unsigned char>(s[i + 2]) & 0x3F);
            len = 3;
        } else if ((c >> 3) == 0x1E && i + 3 < s.size()) {
            cp = ((c & 0x07) << 18) |
                 ((static_cast<unsigned char>(s[i + 1]) & 0x3F) << 12) |
                 ((static_cast<unsigned char>(s[i + 2]) & 0x3F) << 6) |
                 (static_cast<unsigned char>(s[i + 3]) & 0x3F);
            len = 4;
        } else {
            return false;
        }
        const bool is_cjk =
            (cp >= 0x4E00 && cp <= 0x9FFF) ||
            (cp >= 0x3400 && cp <= 0x4DBF) ||
            (cp >= 0x20000 && cp <= 0x2A6DF);
        if (!is_cjk) return false;
        chars++;
        i += len;
    }
    if (char_count) *char_count = chars;
    return chars > 0;
}

std::vector<std::string> SplitUtf8Chars(const std::string& s) {
    std::vector<std::string> out;
    size_t i = 0;
    while (i < s.size()) {
        unsigned char c = static_cast<unsigned char>(s[i]);
        size_t len = 1;
        if ((c >> 5) == 0x6) len = 2;
        else if ((c >> 4) == 0xE) len = 3;
        else if ((c >> 3) == 0x1E) len = 4;
        if (i + len > s.size()) len = s.size() - i;
        out.emplace_back(s, i, len);
        i += len;
    }
    return out;
}

struct DictEntryRaw {
    std::string word;
    size_t chars = 0;
    double weight = 0.0;
};

struct BigramObs {
    uint32_t u = 0;
    uint32_t v = 0;
    double weight = 0.0;
};

struct TrigramObs {
    uint32_t u = 0;
    uint32_t v = 0;
    uint32_t w = 0;
    double weight = 0.0;
};

}  // namespace

int main(int argc, char** argv) {
    const std::string out_path = (argc >= 2)
        ? argv[1]
        : "app/src/correctionBench/assets/ime_lab/phase2c_general_ngram.lm";

    const std::vector<std::string> dict_files = {
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/8105.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/base.dict.yaml",
        "app/build/generated/chinese-assets/rime_ice/cn_dicts/ext.dict.yaml",
    };
    const std::string lccc_gz_path = "app/src/main/assets/association/lccc-base-v1.bin";

    std::unordered_map<std::string, double> word_weights;
    word_weights.reserve(200000);
    std::vector<DictEntryRaw> multi_char_entries;
    multi_char_entries.reserve(160000);

    for (const auto& df : dict_files) {
        std::ifstream in(df);
        if (!in.is_open()) {
            std::cerr << "Warning: missing dict " << df << "\n";
            continue;
        }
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
            std::string word = line.substr(0, t1);
            size_t chars = 0;
            if (!IsPureHanUtf8(word, &chars) || chars > 6) continue;

            double w = 10.0;
            size_t t2 = line.find('\t', t1 + 1);
            if (t2 != std::string::npos) {
                size_t t3 = line.find('\t', t2 + 1);
                std::string ws = (t3 == std::string::npos)
                    ? line.substr(t2 + 1)
                    : line.substr(t2 + 1, t3 - t2 - 1);
                char* endp = nullptr;
                double parsed = std::strtod(ws.c_str(), &endp);
                if (endp != ws.c_str() && parsed > 0.0) w = parsed;
            }
            auto it = word_weights.find(word);
            if (it == word_weights.end()) {
                word_weights.emplace(word, w);
            } else if (w > it->second) {
                it->second = w;
            }
            if (chars >= 3 && w >= 200.0) {
                multi_char_entries.push_back({word, chars, w});
            }
        }
    }

    // Read general conversational transitions from LCCC-base MIT + OpenSubtitles gzip file.
    struct RawLcccRow {
        std::string ctx;
        std::string cont;
        double count = 0.0;
        double total = 0.0;
    };
    std::vector<RawLcccRow> lccc_rows;
    lccc_rows.reserve(400000);
    std::unordered_map<std::string, double> lccc_ctx_weights;
    {
        gzFile gz = gzopen(lccc_gz_path.c_str(), "rb");
        if (!gz) {
            std::cerr << "Failed to open " << lccc_gz_path << "\n";
            return 1;
        }
        char buf[4096];
        while (gzgets(gz, buf, sizeof(buf)) != nullptr) {
            std::string line(buf);
            while (!line.empty() && (line.back() == '\n' || line.back() == '\r')) line.pop_back();
            if (line.empty() || line[0] == '#') continue;
            size_t t1 = line.find('\t');
            if (t1 == std::string::npos) continue;
            size_t t2 = line.find('\t', t1 + 1);
            if (t2 == std::string::npos) continue;
            size_t t3 = line.find('\t', t2 + 1);
            if (t3 == std::string::npos) continue;
            std::string ctx = line.substr(0, t1);
            std::string cont = line.substr(t1 + 1, t2 - t1 - 1);
            size_t c1 = 0, c2 = 0;
            if (!IsPureHanUtf8(ctx, &c1) || !IsPureHanUtf8(cont, &c2)) continue;
            double cnt = std::strtod(line.substr(t2 + 1, t3 - t2 - 1).c_str(), nullptr);
            double tot = std::strtod(line.substr(t3 + 1).c_str(), nullptr);
            if (cnt <= 0.0 || tot <= 0.0) continue;

            // Reinforce unigram mass of real conversational words without skewing single chars.
            auto boost_word = [&](const std::string& w, double add_mass) {
                auto it = word_weights.find(w);
                if (it == word_weights.end()) {
                    word_weights.emplace(w, std::max(50.0, add_mass));
                } else {
                    it->second += add_mass;
                }
            };
            boost_word(ctx, std::min(cnt, 5000.0));
            boost_word(cont, std::min(cnt, 20000.0) * 0.5);
            lccc_ctx_weights[ctx] = std::max(lccc_ctx_weights[ctx], tot);
            lccc_rows.push_back({std::move(ctx), std::move(cont), cnt, tot});
        }
        gzclose(gz);
    }

    // Select Top-N general vocabulary words fitting cleanly into Version 3 compact hash table.
    constexpr size_t kMaxVocabWords = 120000;
    std::vector<std::pair<std::string, double>> sorted_words;
    sorted_words.reserve(word_weights.size());
    for (const auto& kv : word_weights) {
        if (kv.second >= 5.0 || lccc_ctx_weights.count(kv.first)) {
            sorted_words.emplace_back(kv.first, kv.second);
        }
    }
    std::sort(sorted_words.begin(), sorted_words.end(), [](const auto& a, const auto& b) {
        if (a.second != b.second) return a.second > b.second;
        return a.first < b.first;
    });
    if (sorted_words.size() > kMaxVocabWords) {
        sorted_words.resize(kMaxVocabWords);
    }

    // Build ModelTables with zero high-40-bit kKeyMask collisions.
    cyime_t9_ngram::ModelTables m;
    const uint32_t tentative_M = static_cast<uint32_t>(sorted_words.size() + 2);
    const uint64_t hash_cap = cyime_t9_ngram::HashCapacity(tentative_M);
    std::vector<uint64_t> check_slots(hash_cap, 0);

    std::vector<std::string> id_to_word;
    std::vector<double> id_to_weight;
    std::unordered_map<std::string, uint32_t> word_to_id;
    id_to_word.reserve(tentative_M);
    id_to_weight.reserve(tentative_M);
    word_to_id.reserve(tentative_M);

    for (const auto& sw : sorted_words) {
        uint64_t key = cyime_t9_ngram::Hash(sw.first.data(), sw.first.size());
        uint64_t high = key & cyime_t9_ngram::kKeyMask;
        bool conflict = false;
        uint64_t slot_pos = 0;
        for (uint64_t i = key & (hash_cap - 1);; i = (i + 1) & (hash_cap - 1)) {
            if (check_slots[i] && (check_slots[i] & cyime_t9_ngram::kKeyMask) == high) {
                conflict = true;
                break;
            }
            if (!check_slots[i]) {
                slot_pos = i;
                break;
            }
        }
        if (conflict) continue;
        uint32_t id = static_cast<uint32_t>(id_to_word.size());
        check_slots[slot_pos] = high | (static_cast<uint64_t>(id) + 1);
        word_to_id.emplace(sw.first, id);
        id_to_word.push_back(sw.first);
        id_to_weight.push_back(sw.second);
        m.keys.push_back(key);
    }

    // Append eos (</s>) and bos (<s>)
    m.eos = static_cast<uint32_t>(id_to_word.size());
    id_to_word.push_back("</s>");
    id_to_weight.push_back(1000.0);
    m.keys.push_back(0);
    m.bos = static_cast<uint32_t>(id_to_word.size());
    id_to_word.push_back("<s>");
    id_to_weight.push_back(1000.0);
    m.keys.push_back(0);

    const uint32_t M = static_cast<uint32_t>(id_to_word.size());
    m.unseen_lower = -13.0f;
    m.unseen_ml = -13.2f;

    // Collect general bigrams and trigrams from LCCC dialogue pairs + multi-word phrase decompositions.
    std::unordered_map<uint64_t, double> bi_counts;
    bi_counts.reserve(600000);
    auto add_bigram = [&](uint32_t u, uint32_t v, double w) {
        if (u >= M || v >= M || u == m.eos || v == m.bos || w <= 0.0) return;
        uint64_t pk = (static_cast<uint64_t>(u) << 32) | v;
        bi_counts[pk] += w;
    };

    for (const auto& row : lccc_rows) {
        if (row.count < 2.0) continue;
        auto it_u = word_to_id.find(row.ctx);
        auto it_v = word_to_id.find(row.cont);
        if (it_u != word_to_id.end() && it_v != word_to_id.end()) {
            add_bigram(it_u->second, it_v->second, row.count);
        }
    }

    // Segment multi-char dictionary entries (3..6 chars) into constituent words via max log-weight DP
    // to generate natural in-phrase bigrams and trigrams.
    std::vector<double> uni_log(M, -20.0);
    double total_uni = 0.0;
    for (uint32_t i = 0; i < M; ++i) total_uni += id_to_weight[i];
    for (uint32_t i = 0; i < M; ++i) {
        uni_log[i] = std::log((id_to_weight[i] + 1.0) / (total_uni + M));
    }

    struct SegPath {
        std::vector<uint32_t> tokens;
        double weight = 0.0;
    };
    std::vector<SegPath> segmented_phrases;
    segmented_phrases.reserve(multi_char_entries.size());

    for (const auto& entry : multi_char_entries) {
        auto chars = SplitUtf8Chars(entry.word);
        const size_t nc = chars.size();
        if (nc < 2 || nc > 6) continue;

        std::vector<double> dp_sc(nc + 1, -1e18);
        std::vector<int> dp_back(nc + 1, -1);
        std::vector<uint32_t> dp_id(nc + 1, UINT32_MAX);
        dp_sc[0] = 0.0;
        for (size_t i = 0; i < nc; ++i) {
            if (dp_sc[i] < -1e17) continue;
            std::string sub;
            for (size_t j = i; j < nc && j < i + 3; ++j) {
                if (j - i + 1 == nc) continue; // Require proper sub-word segmentation (>= 2 tokens)
                sub += chars[j];
                auto it = word_to_id.find(sub);
                if (it != word_to_id.end()) {
                    // Slight preference for longer constituent words when present in dictionary
                    double sc = dp_sc[i] + uni_log[it->second] + ((j > i) ? 1.2 : 0.0);
                    if (sc > dp_sc[j + 1]) {
                        dp_sc[j + 1] = sc;
                        dp_back[j + 1] = static_cast<int>(i);
                        dp_id[j + 1] = it->second;
                    }
                }
            }
        }
        if (dp_sc[nc] > -1e17) {
            std::vector<uint32_t> toks;
            for (int cur = static_cast<int>(nc); cur > 0; cur = dp_back[cur]) {
                toks.push_back(dp_id[cur]);
            }
            std::reverse(toks.begin(), toks.end());
            if (toks.size() >= 2) {
                double ph_w = std::max(5.0, std::sqrt(entry.weight) * 0.25);
                for (size_t k = 0; k + 1 < toks.size(); ++k) {
                    add_bigram(toks[k], toks[k + 1], ph_w);
                }
                if (toks.size() >= 3) {
                    segmented_phrases.push_back({std::move(toks), ph_w});
                }
            }
        }
    }

    // Starter bigrams from <s> (bos) using top common words + lccc_ctx_weights.
    for (uint32_t id = 0; id < std::min<uint32_t>(8000u, m.eos); ++id) {
        double sw = std::sqrt(id_to_weight[id]) * 2.0;
        if (lccc_ctx_weights.count(id_to_word[id])) sw *= 2.0;
        add_bigram(m.bos, id, sw);
    }

    // Continuation counts for lower-order probabilities
    std::vector<double> left_cont(M, 0.0);
    std::vector<double> hist_total(M, 0.0);
    std::vector<std::vector<std::pair<uint32_t, double>>> adj_bi(M);
    for (const auto& kv : bi_counts) {
        uint32_t u = static_cast<uint32_t>(kv.first >> 32);
        uint32_t v = static_cast<uint32_t>(kv.first & 0xFFFFFFFFull);
        if (u < M && v < M) {
            adj_bi[u].emplace_back(v, kv.second);
            hist_total[u] += kv.second;
            left_cont[v] += 1.0;
        }
    }

    double total_lower_mass = 0.0;
    std::vector<double> p_lower(M, 0.0);
    for (uint32_t w = 0; w < M; ++w) {
        // Interpolate corpus frequency + continuation diversity
        p_lower[w] = std::exp(uni_log[w]) * 0.65 + (left_cont[w] + 0.2) * 1e-6;
        total_lower_mass += p_lower[w];
    }
    for (uint32_t w = 0; w < M; ++w) {
        p_lower[w] = std::max(1e-8, p_lower[w] / std::max(1.0, total_lower_mass));
    }

    // Assemble CSR bigrams sorted ascending by next word id within each history.
    m.entries.resize(M);
    m.begin.resize(static_cast<size_t>(M) + 1, 0);
    std::unordered_map<uint64_t, uint32_t> bi_to_idx;
    bi_to_idx.reserve(bi_counts.size());

    constexpr double kDiscount = 0.75;
    for (uint32_t u = 0; u < M; ++u) {
        m.begin[u] = static_cast<uint32_t>(m.next.size());
        auto& row = adj_bi[u];
        std::sort(row.begin(), row.end(), [](const auto& a, const auto& b) {
            return a.first < b.first;
        });

        // Keep top-300 outgoing transitions per history (up to 8000 for <s>) sorted ascending by word id.
        const size_t max_out = (u == m.bos) ? 8000u : 300u;
        if (row.size() > max_out) {
            std::vector<std::pair<uint32_t, double>> top_k = row;
            std::partial_sort(top_k.begin(), top_k.begin() + max_out, top_k.end(),
                              [](const auto& a, const auto& b) { return a.second > b.second; });
            top_k.resize(max_out);
            std::sort(top_k.begin(), top_k.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
            row = std::move(top_k);
        }

        double denom = hist_total[u];
        double kept_p_sum = 0.0;
        double kept_lower_sum = 0.0;
        double alpha = 0.25;
        if (!row.empty() && denom > 0.0) {
            const double unique_ratio = static_cast<double>(row.size()) * kDiscount / denom;
            alpha = std::clamp(unique_ratio, 0.05, 0.75);
        }

        for (const auto& [v, cnt] : row) {
            double p_cond = std::max(1e-7, (cnt - kDiscount * 0.5) / std::max(1.0, denom)) * (1.0 - alpha) +
                            alpha * p_lower[v];
            p_cond = std::min(0.95, p_cond);
            kept_p_sum += p_cond;
            kept_lower_sum += p_lower[v];

            uint32_t bi_idx = static_cast<uint32_t>(m.next.size());
            m.next.push_back(v);
            m.logp.push_back(static_cast<float>(std::log(p_cond)));
            m.bigram_backoff.push_back(-0.15f);
            bi_to_idx[(static_cast<uint64_t>(u) << 32) | v] = bi_idx;
        }

        double backoff = (row.empty())
            ? 0.0
            : std::log(std::clamp((1.0 - std::min(0.98, kept_p_sum * 0.9)) / std::max(1e-5, 1.0 - kept_lower_sum), 1e-4, 0.99));
        m.entries[u].ln_lower = static_cast<float>(std::log(p_lower[u]));
        m.entries[u].ln_ml = static_cast<float>(uni_log[u]);
        m.entries[u].ln_backoff = static_cast<float>(std::clamp(backoff, -6.0, -0.01));
    }
    m.begin[M] = static_cast<uint32_t>(m.next.size());

    // Build trigrams (u, v -> w) strictly indexed under existing bigram (u, v) from segmented phrases
    // + high-confidence top LCCC dialogue chains.
    std::vector<std::unordered_map<uint32_t, double>> adj_tri(m.next.size());
    for (const auto& sp : segmented_phrases) {
        for (size_t k = 0; k + 2 < sp.tokens.size(); ++k) {
            uint64_t uv = (static_cast<uint64_t>(sp.tokens[k]) << 32) | sp.tokens[k + 1];
            auto bit = bi_to_idx.find(uv);
            if (bit != bi_to_idx.end()) {
                adj_tri[bit->second][sp.tokens[k + 2]] += sp.weight;
            }
        }
    }

    // Add high-signal general conversational chains from top LCCC contexts
    for (const auto& row : lccc_rows) {
        if (row.count < 120.0) continue;
        auto it_u = word_to_id.find(row.ctx);
        auto it_v = word_to_id.find(row.cont);
        if (it_u == word_to_id.end() || it_v == word_to_id.end()) continue;
        auto bit = bi_to_idx.find((static_cast<uint64_t>(it_u->second) << 32) | it_v->second);
        if (bit == bi_to_idx.end()) continue;

        // Top 12 continuations of v where v->w is strong in general LCCC
        const auto& row_v = adj_bi[it_v->second];
        if (row_v.empty()) continue;
        double tot_v = std::max(1.0, hist_total[it_v->second]);
        size_t added = 0;
        for (const auto& [w_id, vw_cnt] : row_v) {
            if (vw_cnt / tot_v >= 0.04) {
                adj_tri[bit->second][w_id] += std::sqrt(vw_cnt) * 0.2;
                if (++added >= 8) break;
            }
        }
    }

    m.tri_begin.resize(m.next.size() + 1, 0);
    for (size_t bi = 0; bi < m.next.size(); ++bi) {
        m.tri_begin[bi] = static_cast<uint32_t>(m.tri_next.size());
        const auto& mp = adj_tri[bi];
        if (mp.empty()) {
            m.bigram_backoff[bi] = 0.0f;
            continue;
        }
        std::vector<std::pair<uint32_t, double>> row(mp.begin(), mp.end());
        double tot3 = 0.0;
        for (const auto& kv : row) tot3 += kv.second;
        if (row.size() > 64) {
            std::partial_sort(row.begin(), row.begin() + 64, row.end(),
                              [](const auto& a, const auto& b) { return a.second > b.second; });
            row.resize(64);
        }
        std::sort(row.begin(), row.end(), [](const auto& a, const auto& b) { return a.first < b.first; });
        double kept3 = 0.0;
        for (const auto& [w_id, cnt3] : row) {
            double p3 = std::clamp(cnt3 / std::max(1.0, tot3 + 2.0), 1e-4, 0.85);
            kept3 += p3;
            m.tri_next.push_back(w_id);
            m.tri_logp.push_back(static_cast<float>(std::log(p3)));
        }
        double bo3 = std::log(std::clamp(1.0 - std::min(0.9, kept3 * 0.85), 0.05, 0.95));
        m.bigram_backoff[bi] = static_cast<float>(bo3);
    }
    m.tri_begin[m.next.size()] = static_cast<uint32_t>(m.tri_next.size());

    cyime_t9_ngram::WriteStats ws;
    if (!cyime_t9_ngram::WriteModel(out_path, m, cyime_t9_ngram::kVersion3, &ws)) {
        std::cerr << "Failed to write model to " << out_path << "\n";
        return 2;
    }

    // Immediate self-verification with T9NgramModel::Open
    auto loaded = T9NgramModel::Open(out_path);
    assert(loaded != nullptr);
    assert(T9NgramModel::GetState(out_path) == T9NgramModel::LoadState::kReady);
    assert(loaded->Words() == m.words());
    assert(loaded->Version() == cyime_t9_ngram::kVersion3);
    int32_t id_wo = loaded->Id("我");
    int32_t id_men = loaded->Id("们");
    assert(id_wo >= 0 && id_men >= 0);
    assert(loaded->HasBigram(id_wo, id_men));

    std::cout << "GENERAL_NGRAM_BUILT"
              << " path=" << out_path
              << " words=" << m.words()
              << " bigrams=" << m.bigrams()
              << " trigrams=" << m.trigrams()
              << " bytes=" << ws.bytes
              << " hash_collisions=" << ws.hash_collisions
              << " clamped=" << ws.clamped
              << "\n";
    return 0;
}
