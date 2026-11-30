#ifndef VOLARE_ANDROID_RIME_WORD_SOURCE_H_
#define VOLARE_ANDROID_RIME_WORD_SOURCE_H_

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <utility>
#include <vector>

#include "bounded_lru.h"
#include "xiaohe_word_source.h"

namespace rime {
class Dictionary;
class UserDictionary;
using SyllableId = int32_t;
}  // namespace rime

namespace volare {

struct AndroidWordSourceStats {
    uint64_t total_lookups = 0;
    uint64_t merged_lru_hits = 0;
    uint64_t static_lru_hits = 0;
    uint64_t user_lru_hits = 0;
    uint64_t static_entry_hits = 0;
    uint64_t cell_pack_entry_hits = 0;
    uint64_t user_db_entry_hits = 0;
    uint64_t static_invalidations = 0;
    uint64_t user_invalidations = 0;
    uint64_t version_token = 0;
    size_t estimated_memory_bytes = 0;
    size_t merged_lru_entries = 0;
    size_t static_lru_entries = 0;
    size_t user_lru_entries = 0;
    std::vector<int64_t> all_lookup_us;
    std::vector<int64_t> userdb_lookup_us;
};

// Bounded-LRU, lock-bound adapter that queries live Rime Dictionary (primary + cell packs)
// and UserDictionary without copying full tables into heap memory or retaining Rime pointers.
class AndroidRimeWordSource final : public XiaoheWordSource {
public:
    // RAII scope that MUST be constructed strictly on stack inside Kotlin RimeEngine rimeLock.
    // Binds transient Dictionary / UserDictionary views and unbinds them before scope exit.
    class SessionBindGuard {
    public:
        SessionBindGuard(AndroidRimeWordSource& source, uintptr_t session_id);
        ~SessionBindGuard();

        SessionBindGuard(const SessionBindGuard&) = delete;
        SessionBindGuard& operator=(const SessionBindGuard&) = delete;

        bool is_bound() const { return bound_; }
        bool EnsureBound();

    private:
        struct OwnedHandles;
        AndroidRimeWordSource& source_;
        uintptr_t session_id_ = 0;
        std::unique_ptr<OwnedHandles> handles_;
        bool handles_opened_ = false;
        bool bound_ = false;
    };

    AndroidRimeWordSource() = default;
    ~AndroidRimeWordSource() override = default;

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

    void InvalidateAll();
    void ResetStats();
    AndroidWordSourceStats SnapshotStats() const;

    const std::string& active_schema_id() const { return static_sig_.schema_id; }

private:
    struct StaticSignature {
        std::string schema_id;
        std::string primary_name;
        uint32_t prism_checksum = 0;
        uint32_t primary_table_checksum = 0;
        std::vector<std::pair<std::string, uint32_t>> pack_checksums;
        bool operator==(const StaticSignature& o) const {
            return schema_id == o.schema_id &&
                   primary_name == o.primary_name &&
                   prism_checksum == o.prism_checksum &&
                   primary_table_checksum == o.primary_table_checksum &&
                   pack_checksums == o.pack_checksums;
        }
    };

    struct UserSignature {
        std::string user_dict_name;
        uint32_t user_tick = 0;
        uint64_t user_revision = 0;
        bool operator==(const UserSignature& o) const {
            return user_dict_name == o.user_dict_name &&
                   user_tick == o.user_tick &&
                   user_revision == o.user_revision;
        }
    };

    struct MergedBucket {
        std::vector<WordEntryProjection> projections;
        std::vector<LexiconEntry> decoder_entries;
        size_t approx_bytes = 0;
    };

    struct ProjectionBucket {
        std::vector<WordEntryProjection> entries;
        size_t approx_bytes = 0;
    };

    void BindSession(
        uintptr_t session_id,
        const std::string& schema_id,
        rime::Dictionary* dict,
        rime::UserDictionary* user_dict
    );
    void UnbindSession();

    const MergedBucket* LookupOrBuildMerged(const std::string& pinyin_key) const;
    const ProjectionBucket& LookupStaticAndPacks(const std::string& pinyin_key) const;
    const ProjectionBucket& LookupUserDb(const std::string& pinyin_key) const;

    // Transient pointers valid ONLY while SessionBindGuard is alive on stack under rimeLock.
    SessionBindGuard* active_guard_ = nullptr;
    rime::Dictionary* bound_dict_ = nullptr;
    rime::UserDictionary* bound_user_dict_ = nullptr;

    uintptr_t last_session_id_ = 0;
    bool signatures_valid_ = false;
    StaticSignature static_sig_;
    UserSignature user_sig_;
    uint64_t static_gen_ = 0;
    uint64_t user_gen_ = 0;
    uint64_t version_token_ = 0;

    // Compact syllable -> SyllableId map per open Table (~420 entries/table, ~16 KB each).
    std::vector<std::unordered_map<std::string, rime::SyllableId>> table_syllable_ids_;

    // Lightweight 64-bit custom-code filter built once per user_gen_ when UserDB <= 32768 entries.
    // Exact negative rejection skips LevelDB LookupWords Seek() on the 99.9% of lattice spans
    // not present in UserDB, with zero false negatives (hash match verifies via real LookupWords).
    mutable bool user_db_filter_ready_ = false;
    mutable std::unordered_set<uint64_t> user_db_code_hashes_;

    mutable BoundedLru<ProjectionBucket> static_pack_lru_{8192, 1536 * 1024};
    mutable BoundedLru<ProjectionBucket> user_db_lru_{2048, 512 * 1024};
    mutable BoundedLru<MergedBucket> merged_lru_{12288, 4096 * 1024};
    mutable BoundedLru<uint8_t> negative_merged_lru_{24576, 1536 * 1024};
    mutable std::unordered_map<std::string, MergedBucket> single_syllable_cache_;

    mutable AndroidWordSourceStats stats_;
};

}  // namespace volare

#endif  // VOLARE_ANDROID_RIME_WORD_SOURCE_H_
