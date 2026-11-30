#include "android_rime_word_source.h"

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

constexpr double kStaticRimeToDecoderOffset = -3.941016;  // ln(1e8 / 5.147e9)
constexpr size_t kMaxTailScanEntries = 2048;
constexpr size_t kMaxEntriesPerTable = 16;

bool IsUserOwnedCellPackName(const std::string& pack_name) {
    return pack_name.rfind("user_", 0) == 0 ||
           pack_name.find("google_pinyin") != std::string::npos ||
           pack_name.find("cyime_cells") != std::string::npos;
}

std::vector<std::string> SplitSyllables(const std::string& pinyin_key) {
    std::vector<std::string> out;
    std::stringstream ss(pinyin_key);
    std::string tok;
    while (ss >> tok) {
        out.push_back(std::move(tok));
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

double MapStaticRimeWeightToDecoderLogProb(double rime_weight) {
    double lp = rime_weight + kStaticRimeToDecoderOffset;
    if (!std::isfinite(lp)) return -14.0;
    return std::max(-18.0, std::min(-2.5, lp));
}

double MapUserDbWeightToDecoderLogProb(double user_weight, int32_t commit_count) {
    // Rime UserDictionary weight is ln(formula_p) + credibility (~ -12..-2).
    // Give actively committed user words a bounded floor so they stay competitive
    // against ordinary mid-frequency homophones without breaking edit penalties.
    double lp = user_weight - 2.0;
    if (commit_count > 0) {
        lp = std::max(lp, -8.5 + 0.15 * std::min<int32_t>(commit_count, 10));
    }
    if (!std::isfinite(lp)) return -8.5;
    return std::max(-13.5, std::min(-5.0, lp));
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
    : source_(source), handles_(std::make_unique<OwnedHandles>()) {
    if (session_id == 0) return;
    auto session = rime::Service::instance().GetSession(static_cast<rime::SessionId>(session_id));
    if (!session || !session->schema()) return;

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
    if (!handles_->dict && !handles_->user_dict) return;

    source_.BindSession(
        session->schema()->schema_id(),
        handles_->dict.get(),
        handles_->user_dict.get()
    );
    bound_ = true;
}

AndroidRimeWordSource::SessionBindGuard::~SessionBindGuard() {
    source_.UnbindSession();
}

void AndroidRimeWordSource::BindSession(
    const std::string& schema_id,
    rime::Dictionary* dict,
    rime::UserDictionary* user_dict
) {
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

    if (!(next_static == static_sig_)) {
        static_sig_ = std::move(next_static);
        static_pack_lru_.Clear();
        merged_lru_.Clear();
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
    next_user.user_revision = rime::T9UserDictionaryRevision().load(std::memory_order_relaxed);

    if (!(next_user == user_sig_)) {
        user_sig_ = std::move(next_user);
        user_db_lru_.Clear();
        merged_lru_.Clear();
        user_gen_++;
        stats_.user_invalidations++;
    }

    version_token_ = (static_gen_ << 32) | (user_gen_ & 0xFFFFFFFFull);
    stats_.version_token = version_token_;
}

void AndroidRimeWordSource::UnbindSession() {
    bound_dict_ = nullptr;
    bound_user_dict_ = nullptr;
}

void AndroidRimeWordSource::InvalidateAll() {
    static_sig_ = StaticSignature{};
    user_sig_ = UserSignature{};
    table_syllable_ids_.clear();
    static_pack_lru_.Clear();
    user_db_lru_.Clear();
    merged_lru_.Clear();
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
    copy.merged_lru_entries = merged_lru_.size();
    copy.static_lru_entries = static_pack_lru_.size();
    copy.user_lru_entries = user_db_lru_.size();
    return copy;
}

bool AndroidRimeWordSource::IsReady() const {
    return (bound_dict_ != nullptr && bound_dict_->loaded()) ||
           (bound_user_dict_ != nullptr && bound_user_dict_->loaded());
}

size_t AndroidRimeWordSource::EstimatedMemoryBytes() const {
    size_t bytes = sizeof(*this);
    bytes += static_pack_lru_.approx_bytes();
    bytes += user_db_lru_.approx_bytes();
    bytes += merged_lru_.approx_bytes();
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

    const std::string flypy = EncodePinyinSequenceToFlypy(pinyin_key);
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

        const bool is_pack = (t > 0);
        const std::string tag = is_pack
            ? ((t - 1 < packs.size()) ? packs[t - 1] : ("pack_" + std::to_string(t)))
            : bound_dict_->name();
        const XiaoheWordSourceKind kind = is_pack
            ? XiaoheWordSourceKind::kRimeCellPack
            : XiaoheWordSourceKind::kRimeStaticDict;
        const bool user_pack = is_pack && IsUserOwnedCellPackName(tag);
        const bool check_exact_tail = (target_code.size() > rime::Code::kIndexCodeMaxLength);

        rime::TableAccessor acc = tbl->QueryPhrases(target_code);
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
                    WordEntryProjection p;
                    p.text = text;
                    p.pinyin = pinyin_key;
                    p.xiaohe_code = flypy;
                    p.raw_weight = static_cast<double>(e->weight);
                    p.decoder_log_prob = MapStaticRimeWeightToDecoderLogProb(p.raw_weight);
                    p.commit_count = 0;
                    p.source = kind;
                    p.is_user_entry = user_pack;
                    p.source_tag = tag;
                    p.dict_version_id = version_token_;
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
        const std::string flypy = EncodePinyinSequenceToFlypy(pinyin_key);
        rime::UserDictEntryIterator uiter;
        bound_user_dict_->LookupWords(&uiter, pinyin_key + " \t", /*predictive=*/true, /*limit=*/64);
        size_t collected = 0;
        while (!uiter.exhausted() && collected < 16) {
            auto e = uiter.Peek();
            uiter.Next();
            if (!e || e->text.empty() || e->commit_count <= 0) continue;
            if (e->remaining_code_length != 0) continue;
            if (TrimRightSpaces(e->custom_code) != pinyin_key) continue;

            WordEntryProjection p;
            p.text = e->text;
            p.pinyin = pinyin_key;
            p.xiaohe_code = flypy;
            p.raw_weight = e->weight;
            p.decoder_log_prob = MapUserDbWeightToDecoderLogProb(e->weight, e->commit_count);
            p.commit_count = e->commit_count;
            p.source = XiaoheWordSourceKind::kRimeUserDb;
            p.is_user_entry = true;
            p.source_tag = bound_user_dict_->name();
            p.dict_version_id = version_token_;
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
    const auto t0 = std::chrono::steady_clock::now();
    stats_.total_lookups++;

    if (const auto* cached = merged_lru_.Find(pinyin_key)) {
        stats_.merged_lru_hits++;
        const auto t1 = std::chrono::steady_clock::now();
        if (stats_.all_lookup_us.size() < 8192) {
            stats_.all_lookup_us.push_back(
                std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
        }
        return cached->decoder_entries.empty() ? nullptr : cached;
    }

    const auto& sp_bucket = LookupStaticAndPacks(pinyin_key);
    const auto& u_bucket = LookupUserDb(pinyin_key);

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

    // Record per-source discovery stats on cache miss before truncating.
    for (const auto& p : mb.projections) {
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

    mb.decoder_entries.reserve(std::min<size_t>(mb.projections.size(), 8));
    for (size_t i = 0; i < mb.projections.size() && i < 8; ++i) {
        mb.decoder_entries.push_back({mb.projections[i].text, mb.projections[i].decoder_log_prob});
        mb.approx_bytes += EstimateProjectionBytes(mb.projections[i]) +
                           sizeof(LexiconEntry) + mb.projections[i].text.capacity();
    }

    const size_t approx = mb.approx_bytes;
    const auto& stored = merged_lru_.Put(pinyin_key, std::move(mb), approx);

    const auto t1 = std::chrono::steady_clock::now();
    if (stats_.all_lookup_us.size() < 8192) {
        stats_.all_lookup_us.push_back(
            std::chrono::duration_cast<std::chrono::microseconds>(t1 - t0).count());
    }
    return stored.decoder_entries.empty() ? nullptr : &stored;
}

const std::vector<LexiconEntry>* AndroidRimeWordSource::LookupForDecoder(
    const std::string& pinyin_key
) const {
    const MergedBucket* mb = LookupOrBuildMerged(pinyin_key);
    return mb ? &mb->decoder_entries : nullptr;
}

std::vector<WordEntryProjection> AndroidRimeWordSource::LookupProjected(
    const std::string& pinyin_key,
    size_t max_entries
) const {
    const MergedBucket* mb = LookupOrBuildMerged(pinyin_key);
    if (!mb) return {};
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
