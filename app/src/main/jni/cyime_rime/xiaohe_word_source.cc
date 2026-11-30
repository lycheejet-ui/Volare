#include "xiaohe_word_source.h"

#include <algorithm>
#include <cctype>
#include <sstream>
#include <unordered_map>

namespace volare {

const char* XiaoheWordSourceKindName(XiaoheWordSourceKind kind) {
    switch (kind) {
        case XiaoheWordSourceKind::kRimeStaticDict:
            return "RIME_STATIC_DICT";
        case XiaoheWordSourceKind::kRimeCellPack:
            return "RIME_CELL_PACK";
        case XiaoheWordSourceKind::kRimeUserDb:
            return "RIME_USER_DB";
        case XiaoheWordSourceKind::kHostTestLexicon:
            return "HOST_TEST_LEXICON";
        case XiaoheWordSourceKind::kOovFallback:
            return "OOV_FALLBACK";
        case XiaoheWordSourceKind::kUnknown:
        default:
            return "UNKNOWN";
    }
}

namespace {

std::string NormalizeLowerPinyin(const std::string& raw) {
    std::string out;
    out.reserve(raw.size());
    for (size_t i = 0; i < raw.size(); ++i) {
        const unsigned char c = static_cast<unsigned char>(raw[i]);
        // Normalize UTF-8 'ü' (0xC3 0xBC) or 'Ü' (0xC3 0x9C) to 'v'
        if (c == 0xC3 && i + 1 < raw.size()) {
            const unsigned char c2 = static_cast<unsigned char>(raw[i + 1]);
            if (c2 == 0xBC || c2 == 0x9C) {
                out.push_back('v');
                ++i;
                continue;
            }
        }
        if (c >= 'A' && c <= 'Z') {
            out.push_back(static_cast<char>(c - 'A' + 'a'));
        } else if (c >= 'a' && c <= 'z') {
            out.push_back(static_cast<char>(c));
        }
    }
    return out;
}

}  // namespace

std::string EncodeSyllableToFlypy(const std::string& syllable) {
    const std::string syl = NormalizeLowerPinyin(syllable);
    if (syl.empty()) return "";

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
    if (init_key == 0) {
        init_key = syl[0];
        rest_pos = 1;
    }
    auto fit = kFinals.find(syl.substr(rest_pos));
    if (fit == kFinals.end()) return "";
    return std::string(1, init_key) + std::string(1, fit->second);
}

std::string EncodePinyinSequenceToFlypy(const std::string& space_pinyin) {
    if (space_pinyin.empty()) return "";
    std::string out;
    out.reserve(space_pinyin.size());
    size_t i = 0;
    const size_t n = space_pinyin.size();
    while (i < n) {
        while (i < n && (space_pinyin[i] == ' ' || space_pinyin[i] == '\t')) ++i;
        if (i >= n) break;
        size_t j = i;
        while (j < n && space_pinyin[j] != ' ' && space_pinyin[j] != '\t') ++j;
        std::string code = EncodeSyllableToFlypy(space_pinyin.substr(i, j - i));
        if (code.empty()) return "";
        out.append(code);
        i = j;
    }
    return out;
}

HostWordSource::HostWordSource(
    const XiaoheLexicon& lexicon,
    uint64_t version_token,
    std::string source_tag
)
    : lexicon_(lexicon),
      version_token_(version_token),
      source_tag_(std::move(source_tag)) {}

bool HostWordSource::IsReady() const {
    return lexicon_.Size() > 0;
}

size_t HostWordSource::EstimatedMemoryBytes() const {
    return lexicon_.EstimatedMemoryBytes();
}

const std::vector<LexiconEntry>* HostWordSource::LookupForDecoder(
    const std::string& pinyin_key
) const {
    return lexicon_.Lookup(pinyin_key);
}

std::vector<WordEntryProjection> HostWordSource::LookupProjected(
    const std::string& pinyin_key,
    size_t max_entries
) const {
    const auto* full = LookupProjectedRef(pinyin_key);
    if (!full || full->empty()) return {};
    const size_t limit = max_entries == 0
        ? full->size()
        : std::min(full->size(), max_entries);
    return std::vector<WordEntryProjection>(full->begin(), full->begin() + limit);
}

const std::vector<WordEntryProjection>* HostWordSource::LookupProjectedRef(
    const std::string& pinyin_key
) const {
    static const std::vector<WordEntryProjection> kEmpty;
    if (const auto* cached = projected_cache_.Find(pinyin_key)) {
        return cached;
    }
    const auto* entries = lexicon_.Lookup(pinyin_key);
    if (!entries || entries->empty()) {
        return &kEmpty;
    }
    std::vector<WordEntryProjection> out;
    const std::string code = EncodePinyinSequenceToFlypy(pinyin_key);
    const size_t limit = std::min<size_t>(entries->size(), 12);
    out.reserve(limit);
    size_t approx = 0;
    for (size_t i = 0; i < limit; ++i) {
        const auto& e = (*entries)[i];
        WordEntryProjection p;
        p.text = e.text;
        p.pinyin = pinyin_key;
        p.xiaohe_code = code;
        p.raw_weight = e.log_prob;
        p.decoder_log_prob = e.log_prob;
        p.commit_count = 0;
        p.source = XiaoheWordSourceKind::kHostTestLexicon;
        p.is_user_entry = false;
        p.source_tag = source_tag_;
        p.dict_version_id = version_token_;
        approx += sizeof(WordEntryProjection) + p.text.capacity() + p.pinyin.capacity() + p.xiaohe_code.capacity();
        out.push_back(std::move(p));
    }
    return &projected_cache_.Put(pinyin_key, std::move(out), approx);
}

double HostWordSource::ContextBonus(
    const std::string& left_context,
    const std::string& candidate_word
) const {
    return lexicon_.ContextBonus(left_context, candidate_word);
}

double HostWordSource::UserBonus(const std::string& word) const {
    return lexicon_.UserBonus(word);
}

}  // namespace volare
