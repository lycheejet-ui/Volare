#include "xiaohe_lattice_decoder.h"
#include "xiaohe_word_source.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <fstream>
#include <set>
#include <sstream>

namespace volare {
namespace {

constexpr double kNegInf = -1e18;

inline int CharIndex(char c) {
    if (c >= 'a' && c <= 'z') return c - 'a';
    if (c >= 'A' && c <= 'Z') return c - 'A';
    return -1;
}

inline bool IsLowerAlpha(char c) { return c >= 'a' && c <= 'z'; }

// Complete standard Mandarin syllable inventory (aligned with DoublePinyinScheme.SYLLABLES).
const std::vector<std::string>& StandardSyllables() {
    static const std::vector<std::string> kSyllables = {
        "a","ai","an","ang","ao","ba","bai","ban","bang","bao","bei","ben","beng","bi","bian","biao","bie","bin","bing","bo","bu",
        "ca","cai","can","cang","cao","ce","cen","ceng","cha","chai","chan","chang","chao","che","chen","cheng","chi","chong","chou","chu","chua","chuai","chuan","chuang","chui","chun","chuo","ci","cong","cou","cu","cuan","cui","cun","cuo",
        "da","dai","dan","dang","dao","de","dei","den","deng","di","dia","dian","diao","die","ding","diu","dong","dou","du","duan","dui","dun","duo",
        "e","ei","en","eng","er",
        "fa","fan","fang","fei","fen","feng","fo","fou","fu",
        "ga","gai","gan","gang","gao","ge","gei","gen","geng","gong","gou","gu","gua","guai","guan","guang","gui","gun","guo",
        "ha","hai","han","hang","hao","he","hei","hen","heng","hong","hou","hu","hua","huai","huan","huang","hui","hun","huo",
        "ji","jia","jian","jiang","jiao","jie","jin","jing","jiong","jiu","ju","juan","jue","jun",
        "ka","kai","kan","kang","kao","ke","kei","ken","keng","kong","kou","ku","kua","kuai","kuan","kuang","kui","kun","kuo",
        "la","lai","lan","lang","lao","le","lei","leng","li","lia","lian","liang","liao","lie","lin","ling","liu","lo","long","lou","lu","luan","lue","lun","luo","lv","lve",
        "ma","mai","man","mang","mao","me","mei","men","meng","mi","mian","miao","mie","min","ming","miu","mo","mou","mu",
        "na","nai","nan","nang","nao","ne","nei","nen","neng","ni","nian","niang","niao","nie","nin","ning","niu","nong","nou","nu","nuan","nue","nun","nuo","nv","nve",
        "o","ou",
        "pa","pai","pan","pang","pao","pei","pen","peng","pi","pian","piao","pie","pin","ping","po","pou","pu",
        "qi","qia","qian","qiang","qiao","qie","qin","qing","qiong","qiu","qu","quan","que","qun",
        "ran","rang","rao","re","ren","reng","ri","rong","rou","ru","rua","ruan","rui","run","ruo",
        "sa","sai","san","sang","sao","se","sen","seng","sha","shai","shan","shang","shao","she","shei","shen","sheng","shi","shou","shu","shua","shuai","shuan","shuang","shui","shun","shuo","si","song","sou","su","suan","sui","sun","suo",
        "ta","tai","tan","tang","tao","te","tei","teng","ti","tian","tiao","tie","ting","tong","tou","tu","tuan","tui","tun","tuo",
        "wa","wai","wan","wang","wei","wen","weng","wo","wu",
        "xi","xia","xian","xiang","xiao","xie","xin","xing","xiong","xiu","xu","xuan","xue","xun",
        "ya","yan","yang","yao","ye","yi","yin","ying","yo","yong","you","yu","yuan","yue","yun",
        "za","zai","zan","zang","zao","ze","zei","zen","zeng","zha","zhai","zhan","zhang","zhao","zhe","zhei","zhen","zheng","zhi","zhong","zhou","zhu","zhua","zhuai","zhuan","zhuang","zhui","zhun","zhuo","zi","zong","zou","zu","zuan","zui","zun","zuo"
    };
    return kSyllables;
}

// Official Xiaohe (Flypy) encoding function — strictly read-only, matches DoublePinyinScheme.FLYPY.
std::string EncodeFlypyOfficial(const std::string& syl) {
    static const std::unordered_map<std::string, std::string> kZero = {
        {"a", "aa"}, {"o", "oo"}, {"e", "ee"}, {"ai", "ai"}, {"ei", "ei"},
        {"ao", "ao"}, {"ou", "ou"}, {"an", "an"}, {"en", "en"}, {"ang", "ah"},
        {"eng", "eg"}, {"er", "er"}
    };
    auto zit = kZero.find(syl);
    if (zit != kZero.end()) return zit->second;

    static const std::unordered_map<std::string, char> kSpecialInit = {
        {"zh", 'v'}, {"ch", 'i'}, {"sh", 'u'}
    };
    static const std::unordered_map<std::string, char> kFinals = {
        {"a", 'a'}, {"o", 'o'}, {"e", 'e'}, {"i", 'i'}, {"u", 'u'}, {"v", 'v'},
        {"ai", 'd'}, {"ei", 'w'}, {"ui", 'v'}, {"ao", 'c'}, {"ou", 'z'}, {"iu", 'q'},
        {"ie", 'p'}, {"ue", 't'}, {"ve", 't'}, {"an", 'j'}, {"en", 'f'}, {"in", 'b'},
        {"un", 'y'}, {"ang", 'h'}, {"eng", 'g'}, {"ing", 'k'}, {"ong", 's'},
        {"ia", 'x'}, {"ua", 'x'}, {"uo", 'o'}, {"iao", 'n'}, {"ian", 'm'},
        {"uan", 'r'}, {"iang", 'l'}, {"uang", 'l'}, {"iong", 's'}, {"uai", 'k'}
    };

    char init_key = 0;
    size_t rest_pos = 0;
    if (syl.size() >= 2) {
        auto sit = kSpecialInit.find(syl.substr(0, 2));
        if (sit != kSpecialInit.end()) {
            init_key = sit->second;
            rest_pos = 2;
        }
    }
    if (init_key == 0 && !syl.empty()) {
        init_key = syl[0];
        rest_pos = 1;
    }
    auto fit = kFinals.find(syl.substr(rest_pos));
    if (fit == kFinals.end()) return "";
    return std::string(1, init_key) + std::string(1, fit->second);
}

const std::string kHighFreqFinals = "iaeuojghkbfmclsvwdrzpnqtxy";
const std::string kHighFreqInitials = "wjyuxdmbzghltsnqfckpvraeio";

struct PathState {
    size_t pos = 0;
    std::vector<std::string> codes;
    std::vector<std::pair<char, char>> pairs;
    std::vector<std::string> edit_tags;
    int edit_count = 0;
    int consecutive_skips = 0;
    double acoustic_score = 0.0;
    double edit_cost = 0.0;
    double exact_bonus = 0.0;
    bool is_incomplete_tail = false;

    double PathPriority() const {
        return acoustic_score - edit_cost + exact_bonus;
    }

    std::string DedupKey() const {
        std::string key = std::to_string(pos) + "|";
        for (const auto& p : pairs) {
            key.push_back(p.first);
            key.push_back(p.second);
        }
        return key;
    }
};

struct SentenceDPResult {
    std::string text;
    std::string pinyin;
    double lm_score = kNegInf;
    int word_count = 0;
    int single_char_words = 0;
    bool has_oov = false;
};

}  // namespace

// -------------------- XiaoheLexicon --------------------

void XiaoheLexicon::Clear() {
    entries_.clear();
    context_bigrams_.clear();
    user_prefs_.clear();
    total_weight_ = 1.0;
    finalized_ = false;
}

bool XiaoheLexicon::LoadRimeDictYaml(const std::string& path, int max_entries) {
    std::ifstream in(path);
    if (!in.is_open()) return false;
    std::string line;
    bool in_body = false;
    int loaded = 0;
    while (std::getline(in, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (!in_body) {
            if (line == "...") in_body = true;
            continue;
        }
        if (line.empty() || line[0] == '#') continue;
        size_t t1 = line.find('\t');
        if (t1 == std::string::npos) continue;
        size_t t2 = line.find('\t', t1 + 1);
        std::string word = line.substr(0, t1);
        std::string py = (t2 == std::string::npos) ? line.substr(t1 + 1) : line.substr(t1 + 1, t2 - t1 - 1);
        double weight = 10.0;
        if (t2 != std::string::npos) {
            size_t t3 = line.find('\t', t2 + 1);
            std::string w_str = (t3 == std::string::npos) ? line.substr(t2 + 1) : line.substr(t2 + 1, t3 - t2 - 1);
            if (!w_str.empty()) {
                char* endp = nullptr;
                double parsed = std::strtod(w_str.c_str(), &endp);
                if (endp != w_str.c_str()) weight = parsed;
            }
        }
        if (weight <= 0.0) weight = 1.0;
        AddWord(py, word, weight);
        loaded++;
        if (max_entries > 0 && loaded >= max_entries) break;
    }
    return loaded > 0;
}

void XiaoheLexicon::AddWord(const std::string& space_pinyin, const std::string& text, double weight) {
    if (space_pinyin.empty() || text.empty()) return;
    double w = std::max(1.0, weight);
    total_weight_ += w;
    auto& bucket = entries_[space_pinyin];
    for (auto& existing : bucket) {
        if (existing.text == text) {
            if (w > existing.log_prob) existing.log_prob = w;
            return;
        }
    }
    bucket.push_back({text, w});
    finalized_ = false;
}

void XiaoheLexicon::AddContextBigram(const std::string& left_suffix, const std::string& word, double bonus) {
    if (left_suffix.empty() || word.empty()) return;
    context_bigrams_[left_suffix][word] = bonus;
}

void XiaoheLexicon::AddUserPreference(const std::string& word, double bonus) {
    if (word.empty()) return;
    user_prefs_[word] = bonus;
}

void XiaoheLexicon::Finalize() {
    if (finalized_) return;
    const double denom = std::max(total_weight_, 100000.0);
    for (auto& kv : entries_) {
        auto& vec = kv.second;
        std::sort(vec.begin(), vec.end(), [](const LexiconEntry& a, const LexiconEntry& b) {
            return a.log_prob > b.log_prob;
        });
        if (vec.size() > 8) vec.resize(8);
        for (auto& e : vec) {
            e.log_prob = std::log((e.log_prob + 1.0) / denom);
        }
    }
    finalized_ = true;
}

const std::vector<LexiconEntry>* XiaoheLexicon::Lookup(const std::string& pinyin_key) const {
    auto it = entries_.find(pinyin_key);
    if (it == entries_.end() || it->second.empty()) return nullptr;
    return &it->second;
}

double XiaoheLexicon::ContextBonus(const std::string& left_context, const std::string& candidate_word) const {
    if (left_context.empty() || candidate_word.empty() || context_bigrams_.empty()) return 0.0;
    double best = 0.0;
    for (const auto& kv : context_bigrams_) {
        const std::string& suffix = kv.first;
        if (left_context.size() >= suffix.size() &&
            left_context.compare(left_context.size() - suffix.size(), suffix.size(), suffix) == 0) {
            auto wit = kv.second.find(candidate_word);
            if (wit != kv.second.end() && wit->second > best) {
                best = wit->second;
            }
        }
    }
    return best;
}

double XiaoheLexicon::UserBonus(const std::string& word) const {
    auto it = user_prefs_.find(word);
    return (it == user_prefs_.end()) ? 0.0 : it->second;
}

bool XiaoheLexicon::IsHighFreqWord(const std::string& pinyin_key, const std::string& text) const {
    const auto* list = Lookup(pinyin_key);
    if (!list || list->empty()) return false;
    return list->front().text == text && list->front().log_prob > -11.5;
}

size_t XiaoheLexicon::EstimatedMemoryBytes() const {
    size_t bytes = sizeof(*this);
    bytes += entries_.bucket_count() * sizeof(void*) * 2;
    for (const auto& kv : entries_) {
        bytes += kv.first.capacity() + sizeof(std::string) + sizeof(std::vector<LexiconEntry>);
        bytes += kv.second.capacity() * sizeof(LexiconEntry);
        for (const auto& e : kv.second) {
            bytes += e.text.capacity();
        }
    }
    bytes += user_prefs_.bucket_count() * sizeof(void*) * 2;
    for (const auto& kv : user_prefs_) {
        bytes += kv.first.capacity() + sizeof(double) + 16;
    }
    bytes += context_bigrams_.bucket_count() * sizeof(void*) * 2;
    for (const auto& kv : context_bigrams_) {
        bytes += kv.first.capacity() + sizeof(kv.second);
        for (const auto& inner : kv.second) {
            bytes += inner.first.capacity() + sizeof(double) + 16;
        }
    }
    return bytes;
}

// -------------------- XiaoheLatticeDecoder --------------------

XiaoheLatticeDecoder::XiaoheLatticeDecoder() {
    BuildOfficialFlypyTable();
    BuildDefaultQwertyGeometry();
    RecomputeDistanceMatrix();
}

void XiaoheLatticeDecoder::BuildOfficialFlypyTable() {
    for (int i = 0; i < 26; ++i) {
        valid_finals_for_initial_[i].clear();
        valid_initials_for_final_[i].clear();
        for (int j = 0; j < 26; ++j) pair_table_[i][j].clear();
    }

    for (const auto& syl : StandardSyllables()) {
        std::string code = EncodeFlypyOfficial(syl);
        if (code.size() != 2) continue;
        int i1 = CharIndex(code[0]);
        int i2 = CharIndex(code[1]);
        if (i1 < 0 || i2 < 0) continue;
        auto& cell = pair_table_[i1][i2];
        if (std::find(cell.begin(), cell.end(), syl) == cell.end()) {
            cell.push_back(syl);
        }
    }
    for (const std::string& init : {"j", "q", "x", "y"}) {
        int i1 = CharIndex(init[0]);
        int iv = CharIndex('v');
        std::string syl = init + "u";
        auto& cell = pair_table_[i1][iv];
        if (std::find(cell.begin(), cell.end(), syl) == cell.end()) {
            cell.push_back(syl);
        }
    }

    for (int i = 0; i < 26; ++i) {
        for (char fc : kHighFreqFinals) {
            int j = CharIndex(fc);
            if (!pair_table_[i][j].empty()) {
                valid_finals_for_initial_[i].push_back(fc);
            }
        }
    }
    for (int j = 0; j < 26; ++j) {
        for (char ic : kHighFreqInitials) {
            int i = CharIndex(ic);
            if (!pair_table_[i][j].empty()) {
                valid_initials_for_final_[j].push_back(ic);
            }
        }
    }
}

void XiaoheLatticeDecoder::BuildDefaultQwertyGeometry() {
    const std::vector<std::pair<std::string, float>> rows = {
        {"qwertyuiop", 0.0f},
        {"asdfghjkl", 0.5f},
        {"zxcvbnm", 1.5f}
    };
    for (size_t r = 0; r < rows.size(); ++r) {
        const auto& letters = rows[r].first;
        float x0 = rows[r].second;
        for (size_t c = 0; c < letters.size(); ++c) {
            int idx = CharIndex(letters[c]);
            key_rects_[idx] = {x0 + static_cast<float>(c), static_cast<float>(r) * 1.15f, 1.0f, 1.15f};
        }
    }
}

void XiaoheLatticeDecoder::UpdateGeometry(const std::unordered_map<char, KeyRect>& rects) {
    if (rects.size() < 26) return;
    for (int i = 0; i < 26; ++i) {
        auto it = rects.find(static_cast<char>('a' + i));
        if (it == rects.end() || it->second.width <= 0.0f || it->second.height <= 0.0f) return;
    }
    for (int i = 0; i < 26; ++i) {
        key_rects_[i] = rects.at(static_cast<char>('a' + i));
    }
    RecomputeDistanceMatrix();
}

void XiaoheLatticeDecoder::UpdateGeometryFromEncoded(const std::string& encoded) {
    std::unordered_map<char, KeyRect> parsed;
    std::stringstream ss(encoded);
    std::string item;
    while (std::getline(ss, item, ';')) {
        if (item.size() < 3 || item[1] != ':') continue;
        char c = item[0];
        if (!IsLowerAlpha(c)) continue;
        std::stringstream vs(item.substr(2));
        std::string tok;
        float vals[4] = {0, 0, 0, 0};
        int k = 0;
        while (std::getline(vs, tok, ',') && k < 4) {
            char* endp = nullptr;
            float val = std::strtof(tok.c_str(), &endp);
            if (endp == tok.c_str()) break;
            vals[k++] = val;
        }
        if (k == 4 && vals[2] > 0.0f && vals[3] > 0.0f) {
            parsed[c] = {vals[0], vals[1], vals[2], vals[3]};
        }
    }
    if (parsed.size() == 26) {
        UpdateGeometry(parsed);
    }
}

void XiaoheLatticeDecoder::RecomputeDistanceMatrix() {
    for (int i = 0; i < 26; ++i) {
        sorted_neighbors_[i].clear();
        const KeyRect& a = key_rects_[i];
        double ax = a.x + a.width * 0.5;
        double ay = a.y + a.height * 0.5;
        for (int j = 0; j < 26; ++j) {
            if (i == j) {
                key_dist_[i][j] = 0.0;
                continue;
            }
            const KeyRect& b = key_rects_[j];
            double bx = b.x + b.width * 0.5;
            double by = b.y + b.height * 0.5;
            double dx = (bx - ax) / ((a.width + b.width) * 0.5);
            double dy = (by - ay) / ((a.height + b.height) * 0.5);
            double d = std::hypot(dx, dy);
            key_dist_[i][j] = d;
            if (d <= 1.45) {
                sorted_neighbors_[i].push_back({static_cast<char>('a' + j), d});
            }
        }
        std::sort(sorted_neighbors_[i].begin(), sorted_neighbors_[i].end(),
                  [](const auto& lhs, const auto& rhs) {
                      return (lhs.second != rhs.second) ? (lhs.second < rhs.second) : (lhs.first < rhs.first);
                  });
        if (sorted_neighbors_[i].size() > 6) sorted_neighbors_[i].resize(6);
    }
}

double XiaoheLatticeDecoder::KeyDistance(char a, char b) const {
    int ia = CharIndex(a);
    int ib = CharIndex(b);
    if (ia < 0 || ib < 0) return 99.0;
    return key_dist_[ia][ib];
}

const std::vector<std::string>& XiaoheLatticeDecoder::SyllablesForPair(char c1, char c2) const {
    static const std::vector<std::string> kEmpty;
    int i1 = CharIndex(c1);
    int i2 = CharIndex(c2);
    if (i1 < 0 || i2 < 0) return kEmpty;
    return pair_table_[i1][i2];
}

bool XiaoheLatticeDecoder::IsValidPair(char c1, char c2) const {
    return !SyllablesForPair(c1, c2).empty();
}

std::vector<std::pair<char, double>> XiaoheLatticeDecoder::EffectiveKeyProbs(const TouchKeyObs& obs) const {
    if (!obs.key_log_probs.empty()) {
        return obs.key_log_probs;
    }
    std::vector<std::pair<char, double>> out;
    int idx = CharIndex(obs.typed);
    if (idx < 0) return out;
    out.push_back({obs.typed, 0.0});
    constexpr double kInvTwoSigmaSq = 1.0 / (2.0 * 0.65 * 0.65);
    for (const auto& nb : sorted_neighbors_[idx]) {
        double log_p = -nb.second * nb.second * kInvTwoSigmaSq;
        out.push_back({nb.first, log_p});
    }
    return out;
}

bool XiaoheLatticeDecoder::IsFuzzyInitialSwap(char a, char b, uint32_t flags) const {
    if (a == b || flags == kFuzzyNone) return false;
    auto pair_eq = [&](char x, char y) { return (a == x && b == y) || (a == y && b == x); };
    if ((flags & kFuzzyZZh) && pair_eq('z', 'v')) return true;
    if ((flags & kFuzzyCCh) && pair_eq('c', 'i')) return true;
    if ((flags & kFuzzySSh) && pair_eq('s', 'u')) return true;
    if ((flags & kFuzzyNL) && pair_eq('n', 'l')) return true;
    if ((flags & kFuzzyFH) && pair_eq('f', 'h')) return true;
    if ((flags & kFuzzyRL) && pair_eq('r', 'l')) return true;
    return false;
}

bool XiaoheLatticeDecoder::IsFuzzyFinalSwap(char a, char b, uint32_t flags) const {
    if (a == b || flags == kFuzzyNone) return false;
    auto pair_eq = [&](char x, char y) { return (a == x && b == y) || (a == y && b == x); };
    if ((flags & kFuzzyInIng) && pair_eq('b', 'k')) return true;
    if ((flags & kFuzzyEnEng) && pair_eq('f', 'g')) return true;
    if ((flags & kFuzzyAnAng) && pair_eq('j', 'h')) return true;
    if ((flags & kFuzzyIanIang) && pair_eq('m', 'l')) return true;
    if ((flags & kFuzzyUanUang) && pair_eq('r', 'l')) return true;
    return false;
}

std::vector<TouchKeyObs> XiaoheLatticeDecoder::ParseTouchSequence(const std::string& encoded) {
    std::vector<TouchKeyObs> result;
    std::stringstream ss(encoded);
    std::string step;
    while (std::getline(ss, step, '|')) {
        if (step.empty()) continue;
        std::string main_part = step;
        std::string meta_part;
        size_t at_pos = step.find('@');
        if (at_pos != std::string::npos) {
            main_part = step.substr(0, at_pos);
            meta_part = step.substr(at_pos + 1);
        }

        auto apply_meta = [&](TouchKeyObs& target) {
            if (meta_part.empty()) return;
            std::stringstream ms(meta_part);
            std::string item;
            while (std::getline(ms, item, ',')) {
                size_t eq = item.find('=');
                if (eq == std::string::npos) continue;
                std::string k = item.substr(0, eq);
                std::string v = item.substr(eq + 1);
                char* endp = nullptr;
                if (k == "dt") {
                    long parsed = std::strtol(v.c_str(), &endp, 10);
                    if (endp != v.c_str()) target.iki_ms = static_cast<int32_t>(parsed);
                } else if (k == "ov") {
                    long parsed = std::strtol(v.c_str(), &endp, 10);
                    if (endp != v.c_str()) target.overlapped = (parsed != 0);
                } else if (k == "dr") {
                    double parsed = std::strtod(v.c_str(), &endp);
                    if (endp != v.c_str() && std::isfinite(parsed)) {
                        target.drift_norm = std::max(0.0, parsed);
                    }
                }
            }
        };

        TouchKeyObs obs;
        size_t colon = main_part.find(':');
        if (colon == std::string::npos) {
            for (char raw_c : main_part) {
                char lc = (raw_c >= 'A' && raw_c <= 'Z') ? static_cast<char>(raw_c - 'A' + 'a') : raw_c;
                if (IsLowerAlpha(lc)) {
                    TouchKeyObs plain;
                    plain.typed = lc;
                    apply_meta(plain);
                    result.push_back(std::move(plain));
                }
            }
            continue;
        }
        if (colon == 0 || !IsLowerAlpha(main_part[0])) continue;
        obs.typed = main_part[0];
        std::stringstream ps(main_part.substr(colon + 1));
        std::string kv;
        while (std::getline(ps, kv, ',')) {
            size_t eq = kv.find('=');
            if (eq == 1 && IsLowerAlpha(kv[0])) {
                char* endp = nullptr;
                double lp = std::strtod(kv.substr(2).c_str(), &endp);
                if (endp != kv.substr(2).c_str()) {
                    obs.key_log_probs.push_back({kv[0], lp});
                }
            }
        }
        apply_meta(obs);
        result.push_back(std::move(obs));
    }
    return result;
}

namespace {

SentenceDPResult ScorePathWithWordSource(
    const PathState& path,
    const XiaoheLatticeDecoder& decoder,
    const XiaoheWordSource& word_source,
    const XiaoheDecoderConfig& cfg,
    const std::string& left_context
) {
    SentenceDPResult best_res;
    const size_t n = path.pairs.size();
    if (n == 0) return best_res;

    std::vector<std::vector<std::string>> readings(n);
    for (size_t i = 0; i < n; ++i) {
        readings[i] = decoder.SyllablesForPair(path.pairs[i].first, path.pairs[i].second);
        if (readings[i].empty()) {
            best_res.lm_score = kNegInf;
            best_res.has_oov = true;
            return best_res;
        }
    }

    struct DPNode {
        double score = kNegInf;
        std::string text;
        std::string pinyin;
        int word_count = 0;
        int single_chars = 0;
        bool has_oov = false;
    };
    std::vector<DPNode> dp(n + 1);
    dp[0].score = 0.0;

    auto enumerate_span = [&](size_t start, size_t end, auto&& callback) {
        std::string buf;
        auto rec = [&](auto&& self, size_t idx) -> void {
            if (idx == end) {
                callback(buf);
                return;
            }
            size_t prev_len = buf.size();
            for (const auto& r : readings[idx]) {
                if (idx > start) buf.push_back(' ');
                buf.append(r);
                self(self, idx + 1);
                buf.resize(prev_len);
            }
        };
        rec(rec, start);
    };

    for (size_t i = 0; i < n; ++i) {
        if (dp[i].score <= kNegInf * 0.5) continue;
        size_t max_len = std::min<size_t>(4, n - i);
        for (size_t len = 1; len <= max_len; ++len) {
            enumerate_span(i, i + len, [&](const std::string& py_span) {
                const auto* entries = word_source.LookupForDecoder(py_span);
                if (!entries) {
                    // Never fabricate raw lowercase Pinyin tokens as fallback candidates;
                    // a correction path without real lexicon Hanzi coverage must not win.
                    return;
                }
                size_t top_k = std::min<size_t>(3, entries->size());
                for (size_t k = 0; k < top_k; ++k) {
                    const auto& ent = (*entries)[k];
                    double ctx_b = (i == 0)
                        ? cfg.context_weight * word_source.ContextBonus(left_context, ent.text)
                        : cfg.context_weight * word_source.ContextBonus(dp[i].text, ent.text);
                    double usr_b = cfg.user_pref_weight * word_source.UserBonus(ent.text);
                    double boundary = (i == 0) ? 0.0 : -cfg.word_boundary_penalty;
                    double length_bonus = (len >= 2) ? (0.45 * static_cast<double>(len - 1)) : 0.0;
                    double cand_score = dp[i].score + cfg.lm_weight * ent.log_prob + boundary + length_bonus + ctx_b + usr_b;
                    if (cand_score > dp[i + len].score) {
                        dp[i + len].score = cand_score;
                        dp[i + len].text = dp[i].text + ent.text;
                        dp[i + len].pinyin = dp[i].pinyin.empty() ? py_span : (dp[i].pinyin + " " + py_span);
                        dp[i + len].word_count = dp[i].word_count + 1;
                        dp[i + len].single_chars = dp[i].single_chars + (len == 1 ? 1 : 0);
                        dp[i + len].has_oov = dp[i].has_oov;
                    }
                }
            });
        }
    }

    best_res.text = dp[n].text;
    best_res.pinyin = dp[n].pinyin;
    best_res.lm_score = dp[n].score;
    best_res.word_count = dp[n].word_count;
    best_res.single_char_words = dp[n].single_chars;
    best_res.has_oov = dp[n].has_oov;
    return best_res;
}

}  // namespace

DecodeOutput XiaoheLatticeDecoder::DecodeKeys(
    const std::string& raw_keys,
    const XiaoheWordSource& word_source,
    uint32_t fuzzy_flags,
    const std::string& left_context
) const {
    std::vector<TouchKeyObs> obs;
    obs.reserve(raw_keys.size());
    for (char c : raw_keys) {
        char lc = (c >= 'A' && c <= 'Z') ? static_cast<char>(c - 'A' + 'a') : c;
        if (IsLowerAlpha(lc)) {
            TouchKeyObs t;
            t.typed = lc;
            obs.push_back(std::move(t));
        }
    }
    return Decode(obs, word_source, fuzzy_flags, left_context);
}

DecodeOutput XiaoheLatticeDecoder::Decode(
    const std::vector<TouchKeyObs>& observations,
    const XiaoheLexicon& lexicon,
    uint32_t fuzzy_flags,
    const std::string& left_context
) const {
    HostWordSource host_source(lexicon);
    return Decode(observations, host_source, fuzzy_flags, left_context);
}

DecodeOutput XiaoheLatticeDecoder::DecodeKeys(
    const std::string& raw_keys,
    const XiaoheLexicon& lexicon,
    uint32_t fuzzy_flags,
    const std::string& left_context
) const {
    HostWordSource host_source(lexicon);
    return DecodeKeys(raw_keys, host_source, fuzzy_flags, left_context);
}

DecodeOutput XiaoheLatticeDecoder::Decode(
    const std::vector<TouchKeyObs>& observations,
    const XiaoheWordSource& word_source,
    uint32_t fuzzy_flags,
    const std::string& left_context
) const {
    const auto t0 = std::chrono::steady_clock::now();
    DecodeOutput out;
    const size_t len = observations.size();
    out.raw_keys.reserve(len);
    for (const auto& o : observations) out.raw_keys.push_back(o.typed);
    if (len == 0 || !word_source.IsReady()) return out;

    const int max_edits = (len >= 10) ? config_.max_edits_long : config_.max_edits;

    std::vector<std::vector<std::pair<char, double>>> key_probs(len);
    for (size_t i = 0; i < len; ++i) {
        key_probs[i] = EffectiveKeyProbs(observations[i]);
    }

    std::vector<std::vector<PathState>> buckets(len + 1);
    buckets[0].push_back(PathState{});

    int expanded = 0;
    auto push_state = [&](size_t next_pos, PathState&& st) {
        if (next_pos <= len) {
            buckets[next_pos].push_back(std::move(st));
        }
    };

    for (size_t pos = 0; pos < len; ++pos) {
        auto& beam = buckets[pos];
        if (beam.empty()) continue;

        std::sort(beam.begin(), beam.end(), [](const PathState& a, const PathState& b) {
            return a.PathPriority() > b.PathPriority();
        });
        std::vector<PathState> pruned;
        pruned.reserve(std::min<size_t>(beam.size(), static_cast<size_t>(config_.beam_width)));
        std::set<std::string> seen;
        for (auto& st : beam) {
            std::string dk = st.DedupKey();
            if (seen.insert(dk).second) {
                if (static_cast<int>(pruned.size()) < config_.beam_width || st.edit_count == 0) {
                    pruned.push_back(std::move(st));
                }
            }
        }
        beam.swap(pruned);

        const TouchKeyObs& obs0 = observations[pos];
        const char k0 = obs0.typed;
        const auto& probs0 = key_probs[pos];

        for (const auto& st : beam) {
            expanded++;
            const bool can_edit = (st.edit_count < max_edits);

            // ---- Case A: Incomplete trailing single key (pos == len - 1) ----
            if (pos + 1 == len) {
                int i0 = CharIndex(k0);
                if (i0 >= 0) {
                    int added = 0;
                    for (char fc : valid_finals_for_initial_[i0]) {
                        PathState next = st;
                        next.pos = len;
                        next.pairs.push_back({k0, fc});
                        next.codes.push_back(std::string(1, k0) + fc);
                        next.edit_tags.push_back("tail_predict:" + std::string(1, k0) + fc);
                        next.edit_cost += config_.incomplete_tail_cost + 0.02 * added;
                        next.is_incomplete_tail = true;
                        next.consecutive_skips = 0;
                        push_state(len, std::move(next));
                        added++;
                    }
                    if (can_edit && len >= 3 && st.consecutive_skips == 0) {
                        double prev_d = (pos > 0) ? KeyDistance(observations[pos - 1].typed, k0) : 99.0;
                        if (prev_d == 0.0 || prev_d <= 1.35) {
                            PathState next = st;
                            next.pos = len;
                            next.edit_count += 1;
                            next.consecutive_skips += 1;
                            next.edit_cost += (prev_d == 0.0)
                                ? ((obs0.iki_ms >= 0 && obs0.iki_ms <= config_.bounce_iki_threshold_ms)
                                    ? std::max(1.10, config_.extra_repeat_cost - config_.rapid_bounce_extra_discount)
                                    : config_.extra_repeat_cost)
                                : config_.extra_neighbor_cost;
                            next.edit_tags.push_back(std::string("extra:") + k0);
                            push_state(len, std::move(next));
                        }
                    }
                }
                continue;
            }

            // ---- Standard 2-key window (pos, pos + 1) ----
            const TouchKeyObs& obs1 = observations[pos + 1];
            const char k1 = obs1.typed;
            const auto& probs1 = key_probs[pos + 1];

            // 1. Exact pair match (0 edits).
            if (IsValidPair(k0, k1)) {
                PathState next = st;
                next.pos = pos + 2;
                next.pairs.push_back({k0, k1});
                next.codes.push_back(std::string(1, k0) + k1);
                next.exact_bonus += config_.exact_pair_bonus;
                next.consecutive_skips = 0;
                push_state(pos + 2, std::move(next));
            }

            // 2. Independent Xiaohe Fuzzy Pinyin transitions (in/ing b<->k, en/eng f<->g, etc.).
            if (fuzzy_flags != kFuzzyNone && st.edit_count < max_edits + 1) {
                for (char fc = 'a'; fc <= 'z'; ++fc) {
                    if (IsFuzzyFinalSwap(k1, fc, fuzzy_flags) && IsValidPair(k0, fc)) {
                        PathState next = st;
                        next.pos = pos + 2;
                        next.pairs.push_back({k0, fc});
                        next.codes.push_back(std::string(1, k0) + fc);
                        next.edit_cost += config_.fuzzy_cost;
                        next.edit_tags.push_back(std::string("fuzzy_final:") + k1 + "->" + fc);
                        next.consecutive_skips = 0;
                        push_state(pos + 2, std::move(next));
                    }
                }
                for (char ic = 'a'; ic <= 'z'; ++ic) {
                    if (IsFuzzyInitialSwap(k0, ic, fuzzy_flags) && IsValidPair(ic, k1)) {
                        PathState next = st;
                        next.pos = pos + 2;
                        next.pairs.push_back({ic, k1});
                        next.codes.push_back(std::string(1, ic) + k1);
                        next.edit_cost += config_.fuzzy_cost;
                        next.edit_tags.push_back(std::string("fuzzy_initial:") + k0 + "->" + ic);
                        next.consecutive_skips = 0;
                        push_state(pos + 2, std::move(next));
                    }
                }
            }

            if (!can_edit) continue;

            // 3. Initial key slip substitution.
            for (const auto& p0 : probs0) {
                char c1 = p0.first;
                if (c1 == k0) continue;
                if (IsValidPair(c1, k1)) {
                    PathState next = st;
                    next.pos = pos + 2;
                    next.pairs.push_back({c1, k1});
                    next.codes.push_back(std::string(1, c1) + k1);
                    next.edit_count += 1;
                    next.acoustic_score += config_.touch_weight * p0.second;
                    double init_cost = config_.sub_initial_cost;
                    if (obs0.drift_norm >= 0.35) {
                        init_cost = std::max(1.20, init_cost - config_.high_drift_sub_discount);
                    }
                    next.edit_cost += init_cost;
                    next.edit_tags.push_back(std::string("sub_init:") + k0 + "->" + c1);
                    next.consecutive_skips = 0;
                    push_state(pos + 2, std::move(next));
                }
            }

            // 4. Final key slip substitution.
            for (const auto& p1 : probs1) {
                char c2 = p1.first;
                if (c2 == k1) continue;
                if (IsValidPair(k0, c2)) {
                    PathState next = st;
                    next.pos = pos + 2;
                    next.pairs.push_back({k0, c2});
                    next.codes.push_back(std::string(1, k0) + c2);
                    next.edit_count += 1;
                    next.acoustic_score += config_.touch_weight * p1.second;
                    double final_cost = config_.sub_final_cost;
                    if (obs1.drift_norm >= 0.35) {
                        final_cost = std::max(1.20, final_cost - config_.high_drift_sub_discount);
                    }
                    next.edit_cost += final_cost;
                    next.edit_tags.push_back(std::string("sub_final:") + k1 + "->" + c2);
                    next.consecutive_skips = 0;
                    push_state(pos + 2, std::move(next));
                }
            }

            // 5. Combined initial + final slip (when original pair is invalid).
            if (st.edit_count + 2 <= max_edits && !IsValidPair(k0, k1)) {
                size_t lim0 = std::min<size_t>(3, probs0.size());
                size_t lim1 = std::min<size_t>(3, probs1.size());
                for (size_t a = 1; a < lim0; ++a) {
                    for (size_t b = 1; b < lim1; ++b) {
                        char c1 = probs0[a].first;
                        char c2 = probs1[b].first;
                        if (IsValidPair(c1, c2)) {
                            PathState next = st;
                            next.pos = pos + 2;
                            next.pairs.push_back({c1, c2});
                            next.codes.push_back(std::string(1, c1) + c2);
                            next.edit_count += 2;
                            next.acoustic_score += config_.touch_weight * (probs0[a].second + probs1[b].second);
                            next.edit_cost += config_.sub_initial_cost + config_.sub_final_cost;
                            next.edit_tags.push_back(std::string("sub_both:") + k0 + k1 + "->" + c1 + c2);
                            next.consecutive_skips = 0;
                            push_state(pos + 2, std::move(next));
                        }
                    }
                }
            }

            // 6. Intra-syllable transposition: (k0, k1) -> (k1, k0).
            if (k0 != k1 && IsValidPair(k1, k0)) {
                PathState next = st;
                next.pos = pos + 2;
                next.pairs.push_back({k1, k0});
                next.codes.push_back(std::string(1, k1) + k0);
                next.edit_count += 1;
                double swap_cost = config_.swap_intra_cost;
                if (obs1.overlapped || obs0.overlapped) {
                    swap_cost = std::max(0.85, swap_cost - config_.overlap_swap_discount);
                } else if (obs1.iki_ms >= 0 && obs1.iki_ms <= config_.rapid_iki_threshold_ms) {
                    swap_cost = std::max(0.85, swap_cost - config_.rapid_iki_swap_discount);
                }
                next.edit_cost += swap_cost;
                next.edit_tags.push_back(std::string("swap_intra:") + k0 + k1 + "->" + k1 + k0);
                next.consecutive_skips = 0;
                push_state(pos + 2, std::move(next));
            }

            // 7. Cross-syllable transposition: (k0, k1, k2, k3) -> (k0, k2) + (k1, k3).
            if (pos + 3 < len) {
                const TouchKeyObs& obs2 = observations[pos + 2];
                char k2 = obs2.typed;
                char k3 = observations[pos + 3].typed;
                if (k1 != k2 && IsValidPair(k0, k2) && IsValidPair(k1, k3)) {
                    PathState next = st;
                    next.pos = pos + 4;
                    next.pairs.push_back({k0, k2});
                    next.pairs.push_back({k1, k3});
                    next.codes.push_back(std::string(1, k0) + k2);
                    next.codes.push_back(std::string(1, k1) + k3);
                    next.edit_count += 1;
                    double cross_cost = config_.swap_cross_cost;
                    if (obs2.overlapped || obs1.overlapped) {
                        cross_cost = std::max(1.10, cross_cost - config_.overlap_swap_discount);
                    } else if (obs2.iki_ms >= 0 && obs2.iki_ms <= config_.rapid_iki_threshold_ms) {
                        cross_cost = std::max(1.10, cross_cost - config_.rapid_iki_swap_discount);
                    }
                    next.edit_cost += cross_cost;
                    next.edit_tags.push_back(std::string("swap_cross:") + k1 + k2 + "->" + k2 + k1);
                    next.consecutive_skips = 0;
                    push_state(pos + 4, std::move(next));
                }
            }

            // 8a. Extra key deletion at pos (skip duplicate or adjacent stray tap k0).
            if (st.consecutive_skips == 0 && len >= 3) {
                double d_prev = (pos > 0) ? KeyDistance(observations[pos - 1].typed, k0) : 99.0;
                double d_next = KeyDistance(k0, k1);
                bool is_repeat = (d_prev == 0.0 || d_next == 0.0);
                bool is_adj = (d_prev <= 1.35 || d_next <= 1.35);
                if (is_repeat || is_adj) {
                    PathState next = st;
                    next.pos = pos + 1;
                    next.edit_count += 1;
                    next.consecutive_skips += 1;
                    double extra_cost = is_repeat ? config_.extra_repeat_cost : config_.extra_neighbor_cost;
                    if (is_repeat && ((d_prev == 0.0 && obs0.iki_ms >= 0 && obs0.iki_ms <= config_.bounce_iki_threshold_ms) ||
                                      (d_next == 0.0 && obs1.iki_ms >= 0 && obs1.iki_ms <= config_.bounce_iki_threshold_ms))) {
                        extra_cost = std::max(1.10, extra_cost - config_.rapid_bounce_extra_discount);
                    }
                    next.edit_cost += extra_cost;
                    next.edit_tags.push_back(std::string("extra:") + k0);
                    push_state(pos + 1, std::move(next));
                }
            }

            // 8b. Extra key deletion inside syllable at pos+1 (skip k1, pair k0 with k2, advance +3).
            if (st.consecutive_skips == 0 && pos + 2 < len) {
                const TouchKeyObs& obs2 = observations[pos + 2];
                char k2 = obs2.typed;
                if (IsValidPair(k0, k2)) {
                    double d_left = KeyDistance(k0, k1);
                    double d_right = KeyDistance(k1, k2);
                    bool is_repeat = (d_left == 0.0 || d_right == 0.0);
                    bool is_adj = (d_left <= 1.35 || d_right <= 1.35);
                    if (is_repeat || is_adj) {
                        PathState next = st;
                        next.pos = pos + 3;
                        next.pairs.push_back({k0, k2});
                        next.codes.push_back(std::string(1, k0) + k2);
                        next.edit_count += 1;
                        next.consecutive_skips = 0;
                        double mid_cost = is_repeat ? config_.extra_repeat_cost : config_.extra_neighbor_cost;
                        if (is_repeat && ((d_left == 0.0 && obs1.iki_ms >= 0 && obs1.iki_ms <= config_.bounce_iki_threshold_ms) ||
                                          (d_right == 0.0 && obs2.iki_ms >= 0 && obs2.iki_ms <= config_.bounce_iki_threshold_ms))) {
                            mid_cost = std::max(1.10, mid_cost - config_.rapid_bounce_extra_discount);
                        }
                        next.edit_cost += mid_cost;
                        next.edit_tags.push_back(std::string("extra_mid:") + k1);
                        push_state(pos + 3, std::move(next));
                    }
                }
            }

            // 9. Omitted key recovery.
            bool odd_remaining = ((len - pos) % 2 == 1);
            if (odd_remaining || !IsValidPair(k0, k1)) {
                int i0 = CharIndex(k0);
                if (i0 >= 0) {
                    int added_f = 0;
                    for (char fc : valid_finals_for_initial_[i0]) {
                        PathState next = st;
                        next.pos = pos + 1;
                        next.pairs.push_back({k0, fc});
                        next.codes.push_back(std::string(1, k0) + fc);
                        next.edit_count += 1;
                        next.edit_cost += config_.omit_key_cost + 0.015 * added_f;
                        next.edit_tags.push_back(std::string("omit_final:") + k0 + "->" + k0 + fc);
                        next.consecutive_skips = 0;
                        push_state(pos + 1, std::move(next));
                        if (++added_f >= 18) break;
                    }
                    int added_i = 0;
                    for (char ic : valid_initials_for_final_[i0]) {
                        PathState next = st;
                        next.pos = pos + 1;
                        next.pairs.push_back({ic, k0});
                        next.codes.push_back(std::string(1, ic) + k0);
                        next.edit_count += 1;
                        next.edit_cost += config_.omit_key_cost + 0.15 + 0.015 * added_i;
                        next.edit_tags.push_back(std::string("omit_init:") + k0 + "->" + ic + k0);
                        next.consecutive_skips = 0;
                        push_state(pos + 1, std::move(next));
                        if (++added_i >= 26) break;
                    }
                }
            }
        }
    }

    auto& completed = buckets[len];
    std::sort(completed.begin(), completed.end(), [](const PathState& a, const PathState& b) {
        return a.PathPriority() > b.PathPriority();
    });

    std::vector<PathState> top_paths;
    std::set<std::string> seen_final;
    for (auto& st : completed) {
        std::string dk = st.DedupKey();
        if (!seen_final.insert(dk).second) continue;
        if (static_cast<int>(top_paths.size()) < config_.max_path_candidates || st.edit_count == 0) {
            top_paths.push_back(std::move(st));
        }
    }

    std::unordered_map<std::string, DecodedCandidate> best_by_text;
    double best_exact_score = kNegInf;
    bool exact_valid = false;
    bool exact_fragmented = false;

    for (const auto& st : top_paths) {
        SentenceDPResult dp = ScorePathWithWordSource(st, *this, word_source, config_, left_context);
        if (dp.text.empty() || dp.has_oov || dp.lm_score <= kNegInf * 0.5) continue;

        double total = st.PathPriority() + dp.lm_score;
        bool is_corr = (st.edit_count > 0 || !st.edit_tags.empty());

        if (!is_corr && !dp.has_oov) {
            exact_valid = true;
            if (total > best_exact_score) {
                best_exact_score = total;
                exact_fragmented = (st.pairs.size() >= 2 && dp.single_char_words >= static_cast<int>(st.pairs.size()));
            }
        }

        DecodedCandidate cand;
        cand.text = dp.text;
        cand.pinyin = dp.pinyin;
        for (size_t i = 0; i < st.codes.size(); ++i) {
            if (i > 0) cand.xiaohe_codes.push_back(' ');
            cand.xiaohe_codes += st.codes[i];
        }
        if (st.edit_tags.empty()) {
            cand.edit_tags = "exact";
        } else {
            for (size_t i = 0; i < st.edit_tags.size(); ++i) {
                if (i > 0) cand.edit_tags.push_back(',');
                cand.edit_tags += st.edit_tags[i];
            }
        }
        cand.total_score = total;
        cand.acoustic_score = st.acoustic_score - st.edit_cost + st.exact_bonus;
        cand.lm_score = dp.lm_score;
        cand.edit_count = st.edit_count;
        cand.is_corrected = is_corr;
        cand.is_incomplete_tail = st.is_incomplete_tail;

        auto it = best_by_text.find(cand.text);
        if (it == best_by_text.end() || cand.total_score > it->second.total_score) {
            best_by_text[cand.text] = std::move(cand);
        }
    }

    std::vector<DecodedCandidate> ranked;
    ranked.reserve(best_by_text.size());
    for (auto& kv : best_by_text) ranked.push_back(std::move(kv.second));

    std::sort(ranked.begin(), ranked.end(), [&](const DecodedCandidate& a, const DecodedCandidate& b) {
        auto effective_score = [&](const DecodedCandidate& c) {
            if (!exact_valid || !c.is_corrected) return c.total_score;
            if (c.edit_count == 0) return c.total_score - 0.5;
            double margin = exact_fragmented
                ? config_.fragmented_exact_override_margin
                : (config_.exact_override_base_margin +
                   config_.exact_override_per_edit_margin * std::max(0, c.edit_count - 1));
            if (c.total_score - best_exact_score <= margin) {
                return std::min(c.total_score, best_exact_score - 0.01);
            }
            return c.total_score;
        };
        double sa = effective_score(a);
        double sb = effective_score(b);
        if (sa != sb) return sa > sb;
        if (a.is_corrected != b.is_corrected) return !a.is_corrected;
        return a.total_score > b.total_score;
    });

    if (static_cast<int>(ranked.size()) > config_.max_results) {
        ranked.resize(config_.max_results);
    }

    const auto t1 = std::chrono::steady_clock::now();
    out.latency_micros = std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count();
    out.lattice_states_expanded = expanded;
    out.exact_path_valid = exact_valid;
    out.top1_is_correction = !ranked.empty() && ranked.front().is_corrected;
    out.candidates = std::move(ranked);
    return out;
}

}  // namespace volare
