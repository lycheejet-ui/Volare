#include "android_rime_word_source.h"
#include "xiaohe_score_calibrator.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <sstream>

#include <rime/common.h>
#include <rime/dict/dictionary.h>
#include <rime/dict/prism.h>
#include <rime/dict/table.h>
#include <rime/dict/user_dictionary.h>
#include <rime/dict/vocabulary.h>
#include <rime/schema.h>
#include <rime/service.h>
#include <rime/ticket.h>
#include <t9_decode_cache.h>

namespace volare {
namespace {

constexpr size_t kMaxTailScanEntries = 512;
constexpr size_t kMaxEntriesPerTable = 16;
constexpr size_t kMaxDecoderEntriesPerBucket = 12;
constexpr size_t kMaxUserDbFilterEntries = 32768;

inline uint64_t HashPinyinCode64(const std::string& s) {
    uint64_t h = 14695981039346656037ULL;
    for (unsigned char c : s) {
        h ^= c;
        h *= 1099511628211ULL;
    }
    return h;
}

bool IsUserOwnedCellPackName(const std::string& pack_name) {
    return pack_name.rfind("user_", 0) == 0 ||
           pack_name.find("google_pinyin") != std::string::npos ||
           pack_name.find("cyime_cells") != std::string::npos;
}

std::vector<std::string> SplitSyllables(const std::string& pinyin_key) {
    std::vector<std::string> out;
    out.reserve(6);
    size_t i = 0;
    const size_t n = pinyin_key.size();
    while (i < n) {
        while (i < n && (pinyin_key[i] == ' ' || pinyin_key[i] == '\t')) ++i;
        if (i >= n) break;
        size_t j = i;
        while (j < n && pinyin_key[j] != ' ' && pinyin_key[j] != '\t') ++j;
        out.emplace_back(pinyin_key, i, j - i);
        i = j;
    }
    return out;
}

std::string TrimRightSpaces(std::string s) {
    while (!s.empty() && (s.back() == ' ' || s.back() == '\t')) {
        s.pop_back();
    }
    return s;
}

size_t EstimateProjectionBytes(const WordEntryProjection& p) {
    return sizeof(WordEntryProjection) +
           p.text.capacity() +
           p.pinyin.capacity() +
           p.xiaohe_code.capacity() +
           p.source_tag.capacity();
}

}  // namespace

struct AndroidRimeWordSource::SessionBindGuard::OwnedHandles {
    rime::the<rime::Dictionary> dict;
    rime::the<rime::UserDictionary> user_dict;
};

AndroidRimeWordSource::SessionBindGuard::SessionBindGuard(
    AndroidRimeWordSource& source,
    uintptr_t session_id
)
    : source_(source), session_id_(session_id) {
    if (session_id_ == 0) return;
    auto session = rime::Service::instance().GetSession(static_cast<rime::SessionId>(session_id_));
    if (!session || !session->schema()) return;

    const std::string& cur_schema = session->schema()->schema_id();
    const uint64_t cur_rev = rime::T9UserDictionaryRevision().load(std::memory_order_acquire);
    if (source_.signatures_valid_ &&
        source_.last_session_id_ == session_id_ &&
        source_.static_sig_.schema_id == cur_schema &&
        source_.user_sig_.user_revision == cur_rev) {
        // Fast path: static + user revisions match; defer Dictionary/UserDictionary opening and
        // LevelDB /tick probe unless a cache miss actually requires querying Rime tables.
        source_.active_guard_ = this;
        bound_ = true;
        return;
    }
    bound_ = EnsureBound();
}

bool AndroidRimeWordSource::SessionBindGuard::EnsureBound() {
    if (handles_opened_) {
        return bound_;
    }
    handles_opened_ = true;
    if (session_id_ == 0) return false;
    auto session = rime::Service::instance().GetSession(static_cast<rime::SessionId>(session_id_));
    if (!session || !session->schema()) return false;

    handles_ = std::make_unique<OwnedHandles>();
    const rime::Ticket ticket(session->schema(), "translator");
    if (auto* dc = rime::Dictionary::Require("dictionary")) {
        handles_->dict.reset(dc->Create(ticket));
        if (handles_->dict && !handles_->dict->Load()) {
            handles_->dict.reset();
        }
    }
    if (auto* udc = rime::UserDictionary::Require("user_dictionary")) {
        handles_->user_dict.reset(udc->Create(ticket));
        if (handles_->user_dict) {
            if (!handles_->user_dict->loaded()) {
                handles_->user_dict->Load();
            }
            if (handles_->user_dict->loaded() && handles_->dict) {
                handles_->user_dict->Attach(
                    handles_->dict->primary_table(),
                    handles_->dict->prism()
                );
                // Refresh live tick from Db::MetaFetch("/tick") without triggering T9InvalidateUserDictionary().
                rime::UserDictEntryIterator probe;
                handles_->user_dict->LookupWords(&probe, "\x02", false, 0);
            } else if (!handles_->user_dict->loaded()) {
                handles_->user_dict.reset();
            }
        }
    }
    if (!handles_->dict && !handles_->user_dict) return false;

    source_.active_guard_ = this;
    source_.BindSession(
        session_id_,
        session->schema()->schema_id(),
        handles_->dict.get(),
        handles_->user_dict.get()
    );
    bound_ = true;
    return true;
}

AndroidRimeWordSource::SessionBindGuard::~SessionBindGuard() {
    source_.UnbindSession();
    handles_.reset();
}

void AndroidRimeWordSource::BindSession(
    uintptr_t session_id,
    const std::string& schema_id,
    rime::Dictionary* dict,
    rime::UserDictionary* user_dict
) {
    last_session_id_ = session_id;
    bound_dict_ = dict;
    bound_user_dict_ = user_dict;

    StaticSignature next_static;
    next_static.schema_id = schema_id;
    if (dict && dict->loaded()) {
        next_static.primary_name = dict->name();
        next_static.prism_checksum = dict->prism() ? dict->prism()->dict_file_checksum() : 0;
        const auto& tables = dict->tables();
        if (!tables.empty() && tables[0] && tables[0]->IsOpen()) {
            next_static.primary_table_checksum = tables[0]->dict_file_checksum();
        }
        const auto& packs = dict->packs();
        for (size_t i = 1; i < tables.size(); ++i) {
            std::string pack_name = (i - 1 < packs.size()) ? packs[i - 1] : ("pack_" + std::to_string(i));
            uint32_t ck = (tables[i] && tables[i]->IsOpen()) ? tables[i]->dict_file_checksum() : 0;
            next_static.pack_checksums.emplace_back(std::move(pack_name), ck);
        }
    }

    if (!signatures_valid_ || !(next_static == static_sig_)) {
        static_sig_ = std::move(next_static);
        static_pack_lru_.Clear();
        merged_lru_.Clear();
        negative_merged_lru_.Clear();
        single_syllable_cache_.clear();
        table_syllable_ids_.clear();
        static_gen_++;
        stats_.static_invalidations++;

        if (dict && dict->loaded()) {
            const auto& tables = dict->tables();
            table_syllable_ids_.resize(tables.size());
            for (size_t t = 0; t < tables.size(); ++t) {
                const auto& tbl = tables[t];
                if (!tbl || !tbl->IsOpen() || !tbl->metadata()) continue;
                const uint32_t n_syl = tbl->metadata()->num_syllables;
                auto& map = table_syllable_ids_[t];
                map.reserve(n_syl);
                for (uint32_t id = 0; id < n_syl; ++id) {
                    const std::string syl = tbl->GetSyllableById(static_cast<rime::SyllableId>(id));
                    if (!syl.empty()) {
                        map.emplace(syl, static_cast<rime::SyllableId>(id));
                    }
                }
            }
        }
    }

    UserSignature next_user;
    if (user_dict && user_dict->loaded()) {
        next_user.user_dict_name = user_dict->name();
        next_user.user_tick = static_cast<uint32_t>(user_dict->tick());
    }
    next_user.user_revision = rime::T9UserDictionaryRevision().load(std::memory_order_acquire);

    if (!signatures_valid_ || !(next_user == user_sig_)) {
        user_sig_ = std::move(next_user);
        user_db_lru_.Clear();
        merged_lru_.Clear();
        negative_merged_lru_.Clear();
        single_syllable_cache_.clear();
        user_db_filter_ready_ = false;
        user_db_code_hashes_.clear();
        user_gen_++;
        stats_.user_invalidations++;
    }

    if (!user_db_filter_ready_ && user_dict && user_dict->loaded()) {
        // Build fast 64-bit code hash filter once per user_gen_ (bounded at 32k entries).
        user_db_code_hashes_.clear();
        rime::UserDictEntryIterator all_it;
        user_dict->LookupWords(&all_it, "", /*predictive=*/true, /*limit=*/kMaxUserDbFilterEntries + 1);
        size_t cnt = 0;
        bool overflow = false;
        while (!all_it.exhausted()) {
            auto e = all_it.Peek();
            all_it.Next();
            if (!e || e->commit_count <= 0) continue;
            if (++cnt > kMaxUserDbFilterEntries) {
                overflow = true;
                break;
            }
            user_db_code_hashes_.insert(HashPinyinCode64(TrimRightSpaces(e->custom_code)));
        }
        if (overflow) {
            user_db_code_hashes_.clear();
            user_db_filter_ready_ = false;
        } else {
            user_db_filter_ready_ = true;
        }
    }

    signatures_valid_ = true;
    version_token_ = (static_gen_ << 32) | (user_gen_ & 0xFFFFFFFFull);
    stats_.version_token = version_token_;
}

void AndroidRimeWordSource::UnbindSession() {
    active_guard_ = nullptr;
    bound_dict_ = nullptr;
    bound_user_dict_ = nullptr;
}

void AndroidRimeWordSource::InvalidateAll() {
    signatures_valid_ = false;
    last_session_id_ = 0;
    static_sig_ = StaticSignature{};
    user_sig_ = UserSignature{};
    table_syllable_ids_.clear();
    static_pack_lru_.Clear();
    user_db_lru_.Clear();
    merged_lru_.Clear();
    negative_merged_lru_.Clear();
    single_syllable_cache_.clear();
    user_db_filter_ready_ = false;
    user_db_code_hashes_.clear();
    static_gen_++;
    user_gen_++;
    version_token_ = (static_gen_ << 32) | (user_gen_ & 0xFFFFFFFFull);
    stats_.version_token = version_token_;
    stats_.static_invalidations++;
    stats_.user_invalidations++;
}

void AndroidRimeWordSource::ResetStats() {
    stats_ = AndroidWordSourceStats{};
    stats_.version_token = version_token_;
    stats_.estimated_memory_bytes = EstimatedMemoryBytes();
}

AndroidWordSourceStats AndroidRimeWordSource::SnapshotStats() const {
    AndroidWordSourceStats copy = stats_;
    copy.version_token = version_token_;
    copy.estimated_memory_bytes = EstimatedMemoryBytes();
    copy.merged_lru_entries = merged_lru_.size() + single_syllable_cache_.size();
    copy.static_lru_entries = static_pack_lru_.size();
    copy.user_lru_entries = user_db_lru_.size();
    return copy;
}

bool AndroidRimeWordSource::IsReady() const {
    return (active_guard_ != nullptr && active_guard_->is_bound() && signatures_valid_) ||
           (bound_dict_ != nullptr && bound_dict_->loaded()) ||
           (bound_user_dict_ != nullptr && bound_user_dict_->loaded());
}

size_t AndroidRimeWordSource::EstimatedMemoryBytes() const {
    size_t bytes = sizeof(*this);
    bytes += static_pack_lru_.approx_bytes();
    bytes += user_db_lru_.approx_bytes();
    bytes += merged_lru_.approx_bytes();
    bytes += negative_merged_lru_.approx_bytes();
    for (const auto& kv : single_syllable_cache_) {
        bytes += kv.first.capacity() + kv.second.approx_bytes + 64;
    }
    for (const auto& m : table_syllable_ids_) {
        bytes += m.bucket_count() * sizeof(void*) * 2;
        for (const auto& kv : m) {
            bytes += kv.first.capacity() + sizeof(rime::SyllableId) + 24;
        }
    }
    return bytes;
}

const AndroidRimeWordSource::ProjectionBucket& AndroidRimeWordSource::LookupStaticAndPacks(
    const std::string& pinyin_key
) const {
    if (const auto* cached = static_pack_lru_.Find(pinyin_key)) {
        stats_.static_lru_hits++;
        return *cached;
    }

    ProjectionBucket bucket;
    if (!bound_dict_ || !bound_dict_->loaded()) {
        return static_pack_lru_.Put(pinyin_key, std::move(bucket), 0);
    }

    const auto syls = SplitSyllables(pinyin_key);
    if (syls.empty()) {
        return static_pack_lru_.Put(pinyin_key, std::move(bucket), 0);
    }

    std::string flypy;
    bool flypy_computed = false;
    const auto& tables = bound_dict_->tables();
    const auto& packs = bound_dict_->packs();

    for (size_t t = 0; t < tables.size(); ++t) {
        const auto& tbl = tables[t];
        if (!tbl || !tbl->IsOpen() || t >= table_syllable_ids_.size()) continue;
        const auto& syl_map = table_syllable_ids_[t];

        rime::Code target_code;
        target_code.reserve(syls.size());
        bool all_mapped = true;
        for (const auto& s : syls) {
            auto it = syl_map.find(s);
            if (it == syl_map.end()) {
                all_mapped = false;
                break;
            }
            target_code.push_back(it->second);
        }
        if (!all_mapped || target_code.empty()) continue;

        rime::TableAccessor acc = tbl->QueryPhrases(target_code);
        if (acc.exhausted()) continue;

        const bool is_pack = (t > 0);
        const std::string tag = is_pack
            ? ((t - 1 < packs.size()) ? packs[t - 1] : ("pack_" + std::to_string(t)))
            : bound_dict_->name();
        const XiaoheWordSourceKind kind = is_pack
            ? XiaoheWordSourceKind::kRimeCellPack
            : XiaoheWordSourceKind::kRimeStaticDict;
        const bool user_pack = is_pack && IsUserOwnedCellPackName(tag);
        const bool check_exact_tail = (target_code.size() > rime::Code::kIndexCodeMaxLength);

        size_t scanned = 0;
        size_t collected = 0;
        while (!acc.exhausted() && collected < kMaxEntriesPerTable) {
            if (check_exact_tail) {
                if (scanned++ >= kMaxTailScanEntries) break;
                if (!(acc.code() == target_code)) {
                    acc.Next();
                    continue;
                }
            }
            const rime::table::Entry* e = acc.entry();
            if (e) {
                const std::string text = tbl->GetEntryText(*e);
                if (!text.empty()) {
                    if (!flypy_computed) {
                        flypy = EncodePinyinSequenceToFlypy(pinyin_key);
                        flypy_computed = true;
                    }
                    WordEntryProjection p;
                    p.text = text;
                    p.pinyin = pinyin_key;
                    p.xiaohe_code = flypy;
                    p.raw_weight = static_cast<double>(e->weight);
                    p.commit_count = 0;
                    p.source = kind;
                    p.is_user_entry = user_pack;
                    p.source_tag = tag;
                    p.dict_version_id = version_token_;
                    XiaoheScoreCalibrator::CalibrateProjection(p);
                    bucket.approx_bytes += EstimateProjectionBytes(p);
                    bucket.entries.push_back(std::move(p));
                    collected++;
                }
            }
            acc.Next();
        }
    }

    const size_t approx = bucket.approx_bytes;
    return static_pack_lru_.Put(pinyin_key, std::move(bucket), approx);
}

const AndroidRimeWordSource::ProjectionBucket& AndroidRimeWordSource::LookupUserDb(
    const std::string& pinyin_key
) const {
    if (user_db_filter_ready_ &&
        user_db_code_hashes_.find(HashPinyinCode64(pinyin_key)) == user_db_code_hashes_.end()) {
        static const ProjectionBucket kEmptyUserBucket;
        return kEmptyUserBucket;
    }

    const auto u_t0 = std::chrono::steady_clock::now();
    if (const auto* cached = user_db_lru_.Find(pinyin_key)) {
        stats_.user_lru_hits++;
        const auto u_t1 = std::chrono::steady_clock::now();
        if (stats_.userdb_lookup_us.size() < 4096) {
            stats_.userdb_lookup_us.push_back(
                std::chrono::duration_cast<std::chrono::microseconds>(u_t1 - u_t0).count());
        }
        return *cached;
    }

    ProjectionBucket bucket;
    if (bound_user_dict_ && bound_user_dict_->loaded() && !pinyin_key.empty()) {
        std::string flypy;
        bool flypy_computed = false;
        rime::UserDictEntryIterator uiter;
        bound_user_dict_->LookupWords(&uiter, pinyin_key + " \t", /*predictive=*/true, /*limit=*/64);
        size_t collected = 0;
        while (!uiter.exhausted() && collected < 16) {
            auto e = uiter.Peek();
            uiter.Next();
            if (!e || e->text.empty() || e->commit_count <= 0) continue;
            if (e->remaining_code_length != 0) continue;
            if (TrimRightSpaces(e->custom_code) != pinyin_key) continue;

            if (!flypy_computed) {
                flypy = EncodePinyinSequenceToFlypy(pinyin_key);
                flypy_computed = true;
            }
            WordEntryProjection p;
            p.text = e->text;
            p.pinyin = pinyin_key;
            p.xiaohe_code = flypy;
            p.raw_weight = e->weight;
            p.commit_count = e->commit_count;
            p.source = XiaoheWordSourceKind::kRimeUserDb;
            p.is_user_entry = true;
            p.source_tag = bound_user_dict_->name();
            p.dict_version_id = version_token_;
            XiaoheScoreCalibrator::CalibrateProjection(p);
            bucket.approx_bytes += EstimateProjectionBytes(p);
            bucket.entries.push_back(std::move(p));
            collected++;
        }
    }

    const size_t approx = bucket.approx_bytes;
    const auto& stored = user_db_lru_.Put(pinyin_key, std::move(bucket), approx);
    const auto u_t1 = std::chrono::steady_clock::now();
    if (stats_.userdb_lookup_us.size() < 4096) {
        stats_.userdb_lookup_us.push_back(
            std::chrono::duration_cast<std::chrono::microseconds>(u_t1 - u_t0).count());
    }
    return stored;
}

const AndroidRimeWordSource::MergedBucket* AndroidRimeWordSource::LookupOrBuildMerged(
    const std::string& pinyin_key
) const {
    if (pinyin_key.empty() || !IsReady()) return nullptr;
    stats_.total_lookups++;

    const bool is_single_syllable = (pinyin_key.find(' ') == std::string::npos);
    if (is_single_syllable) {
        auto sit = single_syllable_cache_.find(pinyin_key);
        if (sit != single_syllable_cache_.end()) {
            stats_.merged_lru_hits++;
            return &sit->second;
        }
    } else {
        if (const auto* cached = merged_lru_.Find(pinyin_key)) {
            stats_.merged_lru_hits++;
            return cached;
        }
        if (negative_merged_lru_.Find(pinyin_key) != nullptr) {
            stats_.merged_lru_hits++;
            return nullptr;
        }
    }

    const auto t0 = std::chrono::steady_clock::now();
    if (active_guard_ && !active_guard_->EnsureBound()) {
        return nullptr;
    }

    const auto& sp_bucket = LookupStaticAndPacks(pinyin_key);
    const auto& u_bucket = LookupUserDb(pinyin_key);

    if (sp_bucket.entries.empty() && u_bucket.entries.empty()) {
        if (is_single_syllable && single_syllable_cache_.size() < 1024) {
            MergedBucket empty_mb;
            return &single_syllable_cache_.emplace(pinyin_key, std::move(empty_mb)).first->second;
        }
        negative_merged_lru_.Put(pinyin_key, 1, 1);
        const auto t1 = std::chrono::steady_clock::now();
        if (stats_.all_lookup_us.size() < 8192) {
            stats_.all_lookup_us.push_back(
                std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
        }
        return nullptr;
    }

    std::unordered_map<std::string, WordEntryProjection> merged_map;
    merged_map.reserve(sp_bucket.entries.size() + u_bucket.entries.size());

    auto merge_one = [&](const WordEntryProjection& cand) {
        auto it = merged_map.find(cand.text);
        if (it == merged_map.end()) {
            merged_map.emplace(cand.text, cand);
            return;
        }
        auto& cur = it->second;
        // UserDB takes ownership precedence when present with active commits.
        if (cand.source == XiaoheWordSourceKind::kRimeUserDb &&
            cur.source != XiaoheWordSourceKind::kRimeUserDb) {
            const double best_lp = std::max(cur.decoder_log_prob, cand.decoder_log_prob);
            cur = cand;
            cur.decoder_log_prob = best_lp;
            return;
        }
        if (cur.source == XiaoheWordSourceKind::kRimeUserDb &&
            cand.source != XiaoheWordSourceKind::kRimeUserDb) {
            cur.decoder_log_prob = std::max(cur.decoder_log_prob, cand.decoder_log_prob);
            return;
        }
        // Cell Pack vs Static Dict (or two static tables): keep higher score, preferring cell attribution on ties.
        const bool cand_beats = (cand.decoder_log_prob > cur.decoder_log_prob + 1e-6) ||
            (std::abs(cand.decoder_log_prob - cur.decoder_log_prob) <= 1e-6 &&
             cand.source == XiaoheWordSourceKind::kRimeCellPack &&
             cur.source == XiaoheWordSourceKind::kRimeStaticDict);
        if (cand_beats) {
            cur = cand;
        }
    };

    for (const auto& p : sp_bucket.entries) merge_one(p);
    for (const auto& p : u_bucket.entries) merge_one(p);

    MergedBucket mb;
    mb.projections.reserve(merged_map.size());
    for (auto& kv : merged_map) {
        mb.projections.push_back(std::move(kv.second));
    }

    std::sort(mb.projections.begin(), mb.projections.end(),
              [](const WordEntryProjection& a, const WordEntryProjection& b) {
                  if (std::abs(a.decoder_log_prob - b.decoder_log_prob) > 1e-9) {
                      return a.decoder_log_prob > b.decoder_log_prob;
                  }
                  if (a.is_user_entry != b.is_user_entry) {
                      return a.is_user_entry;
                  }
                  if (a.commit_count != b.commit_count) {
                      return a.commit_count > b.commit_count;
                  }
                  return a.text < b.text;
              });

    // Record per-source discovery stats on cache miss and track full projection byte footprint.
    for (const auto& p : mb.projections) {
        mb.approx_bytes += EstimateProjectionBytes(p);
        switch (p.source) {
            case XiaoheWordSourceKind::kRimeStaticDict:
                stats_.static_entry_hits++;
                break;
            case XiaoheWordSourceKind::kRimeCellPack:
                stats_.cell_pack_entry_hits++;
                break;
            case XiaoheWordSourceKind::kRimeUserDb:
                stats_.user_db_entry_hits++;
                break;
            default:
                break;
        }
    }

    mb.decoder_entries.reserve(std::min<size_t>(mb.projections.size(), kMaxDecoderEntriesPerBucket));
    for (size_t i = 0; i < mb.projections.size() && i < kMaxDecoderEntriesPerBucket; ++i) {
        mb.decoder_entries.push_back({mb.projections[i].text, mb.projections[i].decoder_log_prob});
        mb.approx_bytes += sizeof(LexiconEntry) + mb.projections[i].text.capacity();
    }

    const MergedBucket* result_ptr = nullptr;
    if (is_single_syllable && single_syllable_cache_.size() < 1024) {
        result_ptr = &single_syllable_cache_.emplace(pinyin_key, std::move(mb)).first->second;
    } else {
        const size_t approx = mb.approx_bytes;
        result_ptr = &merged_lru_.Put(pinyin_key, std::move(mb), approx);
    }

    const auto t1 = std::chrono::steady_clock::now();
    if (stats_.all_lookup_us.size() < 8192) {
        stats_.all_lookup_us.push_back(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
    }
    return result_ptr;
}

const std::vector<LexiconEntry>* AndroidRimeWordSource::LookupForDecoder(
    const std::string& pinyin_key
) const {
    const MergedBucket* mb = LookupOrBuildMerged(pinyin_key);
    return (mb && !mb->decoder_entries.empty()) ? &mb->decoder_entries : nullptr;
}

const std::vector<WordEntryProjection>* AndroidRimeWordSource::LookupProjectedRef(
    const std::string& pinyin_key
) const {
    static const std::vector<WordEntryProjection> kEmptyProjections;
    if (pinyin_key.empty() || !IsReady()) return &kEmptyProjections;
    const MergedBucket* mb = LookupOrBuildMerged(pinyin_key);
    return mb ? &mb->projections : &kEmptyProjections;
}

std::vector<WordEntryProjection> AndroidRimeWordSource::LookupProjected(
    const std::string& pinyin_key,
    size_t max_entries
) const {
    const MergedBucket* mb = LookupOrBuildMerged(pinyin_key);
    if (!mb || mb->projections.empty()) return {};
    const size_t n = max_entries == 0
        ? mb->projections.size()
        : std::min(mb->projections.size(), max_entries);
    return std::vector<WordEntryProjection>(mb->projections.begin(), mb->projections.begin() + n);
}

double AndroidRimeWordSource::ContextBonus(
    const std::string& left_context,
    const std::string& candidate_word
) const {
    (void)left_context;
    (void)candidate_word;
    return 0.0;
}

double AndroidRimeWordSource::UserBonus(const std::string& word) const {
    (void)word;
    return 0.0;
}

}  // namespace volare
