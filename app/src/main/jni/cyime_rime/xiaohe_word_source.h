#ifndef VOLARE_XIAOHE_WORD_SOURCE_H_
#define VOLARE_XIAOHE_WORD_SOURCE_H_

#include <cstddef>
#include <cstdint>
#include <string>
#include <vector>

#include "bounded_lru.h"
#include "xiaohe_lattice_decoder.h"

namespace volare {

enum class XiaoheWordSourceKind : uint8_t {
    kUnknown = 0,
    kRimeStaticDict = 1,   // RIME_STATIC_DICT
    kRimeCellPack = 2,     // RIME_CELL_PACK (includes cell_google_pinyin / user packs)
    kRimeUserDb = 3,       // RIME_USER_DB
    kHostTestLexicon = 4,  // HOST_TEST_LEXICON (YAML-backed standalone host benchmark)
    kOovFallback = 5,      // OOV_FALLBACK (uncalibrated unknown / fallback token)
};

const char* XiaoheWordSourceKindName(XiaoheWordSourceKind kind);

// Pure-value immutable projection of a lexicon entry across heterogeneous backends.
// Never holds any Rime Table, Dictionary, UserDictionary, or DictEntry pointer.
struct WordEntryProjection {
    std::string text;
    std::string pinyin;            // Space-separated full pinyin syllables (e.g., "wo men")
    std::string xiaohe_code;       // Verified Flypy double-pinyin code (e.g., "womf")
    double raw_weight = 0.0;       // Native source weight (raw count, ln(w)-kS, or userdb weight)
    double decoder_log_prob = -10.0;
    int32_t commit_count = 0;      // >0 for RIME_USER_DB learned entries
    XiaoheWordSourceKind source = XiaoheWordSourceKind::kUnknown;
    bool is_user_entry = false;
    std::string source_tag;        // e.g., "rime_ice", "user_cyime_cells_...", "userdb", "host_lexicon"
    uint64_t dict_version_id = 0;

    // Model-instance-scoped pre-indexed T9NgramModel word IDs (invalidated cleanly when
    // model->InstanceId() changes or when parent WordEntryProjection is evicted/rebuilt).
    static constexpr uint8_t kMaxInlineNgramParts = 8;
    static constexpr uint8_t kDecomposeOverflowSentinel = 255;
    mutable uint64_t ngram_model_instance_id = 0;
    mutable int32_t ngram_parts[kMaxInlineNgramParts] = {};
    mutable uint8_t ngram_parts_count = 0;
    mutable bool ngram_in_vocab = false;
};

// Encodes a single full-pinyin syllable or space-separated syllable sequence into official
// Xiaohe (Flypy) 2-key codes. Returns empty string if any syllable cannot be mapped.
std::string EncodeSyllableToFlypy(const std::string& syllable);
std::string EncodePinyinSequenceToFlypy(const std::string& space_pinyin);

// Unified word-lookup boundary consumed by XiaoheLatticeDecoder and Phase 2A diagnostics.
class XiaoheWordSource {
public:
    virtual ~XiaoheWordSource() = default;

    virtual bool IsReady() const = 0;
    virtual uint64_t VersionToken() const = 0;
    virtual size_t EstimatedMemoryBytes() const = 0;

    // Rich metadata projection for attribution, calibration, and coverage tests.
    virtual std::vector<WordEntryProjection> LookupProjected(
        const std::string& pinyin_key,
        size_t max_entries = 8
    ) const = 0;

    // Optional zero-copy pointer view into cached projections valid for the active
    // lock/decode scope. Callers fall back to LookupProjected() if nullptr is returned.
    virtual const std::vector<WordEntryProjection>* LookupProjectedRef(
        const std::string& pinyin_key
    ) const {
        (void)pinyin_key;
        return nullptr;
    }

    // Fast non-owning slice for the DP scorer; pointer stays valid for the active
    // decode/guard call on the calling thread under lock.
    virtual const std::vector<LexiconEntry>* LookupForDecoder(
        const std::string& pinyin_key
    ) const = 0;

    virtual double ContextBonus(
        const std::string& left_context,
        const std::string& candidate_word
    ) const {
        (void)left_context;
        (void)candidate_word;
        return 0.0;
    }

    virtual double UserBonus(const std::string& word) const {
        (void)word;
        return 0.0;
    }
};

// Host / standalone YAML test adapter backed by an existing XiaoheLexicon.
class HostWordSource final : public XiaoheWordSource {
public:
    explicit HostWordSource(
        const XiaoheLexicon& lexicon,
        uint64_t version_token = 1,
        std::string source_tag = "host_yaml_lexicon"
    );

    bool IsReady() const override;
    uint64_t VersionToken() const override { return version_token_; }
    size_t EstimatedMemoryBytes() const override;

    std::vector<WordEntryProjection> LookupProjected(
        const std::string& pinyin_key,
        size_t max_entries = 8
    ) const override;

    const std::vector<WordEntryProjection>* LookupProjectedRef(
        const std::string& pinyin_key
    ) const override;

    const std::vector<LexiconEntry>* LookupForDecoder(
        const std::string& pinyin_key
    ) const override;

    double ContextBonus(
        const std::string& left_context,
        const std::string& candidate_word
    ) const override;

    double UserBonus(const std::string& word) const override;

private:
    const XiaoheLexicon& lexicon_;
    uint64_t version_token_;
    std::string source_tag_;
    mutable BoundedLru<std::vector<WordEntryProjection>> projected_cache_{16384, 8 * 1024 * 1024};
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_WORD_SOURCE_H_
