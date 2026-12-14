#ifndef VOLARE_XIAOHE_TASK_WORD_SOURCE_H_
#define VOLARE_XIAOHE_TASK_WORD_SOURCE_H_

#include <algorithm>
#include <functional>
#include <map>
#include <utility>

#include "xiaohe_word_source.h"

namespace volare {

// An interrupted query invalidates the entire task. No partial sentence may be published.
struct XiaoheTaskWordSourceAborted {};

// Each decoder task owns its projections, including their mutable n-gram pre-index.
// The provider returns copied values and must finish its live Rime scope before returning.
// Map nodes are retained until task destruction so DP references survive later lookups.
class XiaoheTaskWordSource final : public XiaoheWordSource {
public:
    using Provider = std::function<std::vector<WordEntryProjection>(const std::string&)>;
    static constexpr size_t kMaxKeys = 4096;
    static constexpr size_t kMaxBytes = 4 * 1024 * 1024;

    XiaoheTaskWordSource(uint64_t version, Provider provider)
        : version_(version), provider_(std::move(provider)) {}

    bool IsReady() const override { return true; }
    uint64_t VersionToken() const override { return version_; }
    size_t EstimatedMemoryBytes() const override { return retained_bytes_; }

    const std::vector<WordEntryProjection>* LookupProjectedRef(
        const std::string& key) const override {
        return &Find(key).projections;
    }

    std::vector<WordEntryProjection> LookupProjected(
        const std::string& key, size_t max_entries = 8) const override {
        const auto& rows = Find(key).projections;
        const auto count = max_entries == 0 ? rows.size() : std::min(rows.size(), max_entries);
        return {rows.begin(), rows.begin() + count};
    }

    const std::vector<LexiconEntry>* LookupForDecoder(
        const std::string& key) const override {
        return &Find(key).decoder_entries;
    }

private:
    struct Bucket {
        std::vector<WordEntryProjection> projections;
        std::vector<LexiconEntry> decoder_entries;
    };

    const Bucket& Find(const std::string& key) const {
        const auto found = cache_.find(key);
        if (found != cache_.end()) return found->second;
        if (cache_.size() >= kMaxKeys) throw XiaoheTaskWordSourceAborted{};
        Bucket bucket;
        bucket.projections = provider_(key);
        size_t bytes = sizeof(Bucket) + key.capacity() +
            bucket.projections.capacity() * sizeof(WordEntryProjection);
        bucket.decoder_entries.reserve(bucket.projections.size());
        for (const auto& row : bucket.projections) {
            bytes += row.text.capacity() + row.pinyin.capacity() + row.xiaohe_code.capacity() +
                row.source_tag.capacity();
            bucket.decoder_entries.push_back({row.text, row.decoder_log_prob});
            bytes += bucket.decoder_entries.back().text.capacity();
        }
        bytes += bucket.decoder_entries.capacity() * sizeof(LexiconEntry);
        if (bytes > kMaxBytes || retained_bytes_ > kMaxBytes - bytes) {
            throw XiaoheTaskWordSourceAborted{};
        }
        retained_bytes_ += bytes;
        return cache_.emplace(key, std::move(bucket)).first->second;
    }

    const uint64_t version_;
    const Provider provider_;
    mutable std::map<std::string, Bucket> cache_;
    mutable size_t retained_bytes_ = 0;
};

}  // namespace volare

#endif  // VOLARE_XIAOHE_TASK_WORD_SOURCE_H_
