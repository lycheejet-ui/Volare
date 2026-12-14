#include "t9_ngram_model.h"

#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <cmath>
#include <cstring>
#include <limits>
#include <map>
#include <mutex>
#include <vector>

using cyime_t9_ngram::HashSlot;
using cyime_t9_ngram::Header;
using cyime_t9_ngram::Header3;
using cyime_t9_ngram::WordEntry;

namespace {
struct FileIdentity {
  uint64_t dev = 0;
  uint64_t ino = 0;
  int64_t size = 0;
  int64_t mtime_sec = 0;
  int64_t mtime_nsec = 0;
  bool operator==(const FileIdentity& o) const {
    return dev == o.dev && ino == o.ino && size == o.size &&
           mtime_sec == o.mtime_sec && mtime_nsec == o.mtime_nsec;
  }
};

FileIdentity IdentityFromStat(const struct stat& st) {
  FileIdentity id;
  id.dev = static_cast<uint64_t>(st.st_dev);
  id.ino = static_cast<uint64_t>(st.st_ino);
  id.size = static_cast<int64_t>(st.st_size);
#ifdef __APPLE__
  id.mtime_sec = static_cast<int64_t>(st.st_mtimespec.tv_sec);
  id.mtime_nsec = static_cast<int64_t>(st.st_mtimespec.tv_nsec);
#else
  id.mtime_sec = static_cast<int64_t>(st.st_mtim.tv_sec);
  id.mtime_nsec = static_cast<int64_t>(st.st_mtim.tv_nsec);
#endif
  return id;
}

struct ModelSlot {
  T9NgramModel::LoadState state = T9NgramModel::LoadState::kUninitialized;
  std::shared_ptr<const T9NgramModel> model;
  FileIdentity identity;
  uint64_t observed_epoch = 0;
};

std::mutex& OpenMutex() {
  static std::mutex mutex;
  return mutex;
}
std::map<std::string, ModelSlot>& OpenModels() {
  static std::map<std::string, ModelSlot> models;
  return models;
}
uint64_t& ReloadEpoch() {
  static uint64_t epoch = 1;
  return epoch;
}
std::atomic<uint64_t>& NextInstanceId() {
  static std::atomic<uint64_t> next_id{1};
  return next_id;
}
}  // namespace

void T9NgramModel::ReleaseResidentPages() {
  std::lock_guard<std::mutex> lock(OpenMutex());
  for (const auto& entry : OpenModels()) {
    const auto& model = entry.second.model;
    // Read-only shared file mapping: DONTNEED only unmaps pages, it never loses data.
    if (model && model->data_) madvise(model->data_, model->size_, MADV_DONTNEED);
  }
}

T9NgramModel::LoadState T9NgramModel::GetState(const std::string& path) {
  std::lock_guard<std::mutex> lock(OpenMutex());
  const auto& models = OpenModels();
  auto found = models.find(path);
  if (found == models.end() || found->second.observed_epoch != ReloadEpoch()) {
    return LoadState::kUninitialized;
  }
  return found->second.state;
}

void T9NgramModel::Invalidate(const std::string& path) {
  std::lock_guard<std::mutex> lock(OpenMutex());
  if (path.empty()) {
    ++ReloadEpoch();
    return;
  }
  auto& models = OpenModels();
  auto found = models.find(path);
  if (found != models.end()) {
    found->second.observed_epoch = 0;
  }
}

std::shared_ptr<const T9NgramModel> T9NgramModel::Reload(const std::string& path) {
  Invalidate(path);
  return Open(path);
}

std::shared_ptr<const T9NgramModel> T9NgramModel::Open(const std::string& path) {
  std::lock_guard<std::mutex> lock(OpenMutex());
  auto& models = OpenModels();
  const uint64_t epoch = ReloadEpoch();
  auto& slot = models[path];
  if (slot.observed_epoch == epoch && slot.state != LoadState::kUninitialized) {
    return slot.model;
  }
  if (path.empty()) {
    slot.state = LoadState::kUnavailable;
    slot.model.reset();
    slot.identity = {};
    slot.observed_epoch = epoch;
    return nullptr;
  }
  struct stat st;
  if (stat(path.c_str(), &st) != 0) {
    slot.state = (errno == ENOENT || errno == ENOTDIR)
        ? LoadState::kUnavailable
        : LoadState::kFailed;
    slot.model.reset();
    slot.identity = {};
    slot.observed_epoch = epoch;
    return nullptr;
  }
  const FileIdentity cur_id = IdentityFromStat(st);
  if (slot.state == LoadState::kReady && slot.model && slot.identity == cur_id) {
    slot.observed_epoch = epoch;
    return slot.model;
  }
  std::shared_ptr<T9NgramModel> model(new T9NgramModel());
  FileIdentity mapped_id;
  if (!model->Map(path, &mapped_id.dev, &mapped_id.ino, &mapped_id.size,
                  &mapped_id.mtime_sec, &mapped_id.mtime_nsec)) {
    slot.state = LoadState::kFailed;
    slot.model.reset();
    slot.identity = {};
    slot.observed_epoch = epoch;
    return nullptr;
  }
  model->instance_id_ = NextInstanceId().fetch_add(1, std::memory_order_relaxed);
  slot.state = LoadState::kReady;
  slot.model = std::move(model);
  slot.identity = mapped_id;
  slot.observed_epoch = epoch;
  return slot.model;
}

T9NgramModel::~T9NgramModel() {
  if (data_) munmap(data_, size_);
}

bool T9NgramModel::Map(const std::string& path,
                       uint64_t* out_dev,
                       uint64_t* out_ino,
                       int64_t* out_size,
                       int64_t* out_mtime_sec,
                       int64_t* out_mtime_nsec) {
  const int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC);
  if (fd < 0) return false;
  struct stat st;
  if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) ||
      st.st_size < static_cast<off_t>(sizeof(Header)) ||
      static_cast<uint64_t>(st.st_size) > std::numeric_limits<size_t>::max()) { close(fd); return false; }
  void* data = mmap(nullptr, static_cast<size_t>(st.st_size), PROT_READ, MAP_SHARED, fd, 0);
  close(fd);
  if (data == MAP_FAILED) return false;
  data_ = data;
  size_ = static_cast<size_t>(st.st_size);
  const auto* bytes = static_cast<const char*>(data_);
  bool valid = false;
  if (std::memcmp(bytes, cyime_t9_ngram::kMagic, sizeof(cyime_t9_ngram::kMagic)) == 0) valid = MapV2(bytes);
  else if (std::memcmp(bytes, cyime_t9_ngram::kMagic3, sizeof(cyime_t9_ngram::kMagic3)) == 0 &&
           size_ >= sizeof(Header3)) valid = MapV3(bytes);
  if (!valid) { munmap(data_, size_); data_ = nullptr; size_ = 0; return false; }
  const FileIdentity fid = IdentityFromStat(st);
  if (out_dev) *out_dev = fid.dev;
  if (out_ino) *out_ino = fid.ino;
  if (out_size) *out_size = fid.size;
  if (out_mtime_sec) *out_mtime_sec = fid.mtime_sec;
  if (out_mtime_nsec) *out_mtime_nsec = fid.mtime_nsec;
  return true;
}

bool T9NgramModel::MapV2(const char* bytes) {
  const Header& h = *reinterpret_cast<const Header*>(bytes);
  const uint64_t words = h.words, bigrams = h.bigrams, trigrams = h.trigrams;
  auto section = [&](uint64_t offset, uint64_t count, uint64_t width) {
    return offset >= sizeof(Header) && offset % 8 == 0 && offset <= size_ && count <= (size_ - offset) / width;
  };
  const bool valid = h.version == cyime_t9_ngram::kVersion && h.hash_capacity && words >= 2 &&
      words <= static_cast<uint64_t>(INT32_MAX) && bigrams <= UINT32_MAX && trigrams <= UINT32_MAX &&
      !(h.hash_capacity & (h.hash_capacity - 1)) && h.eos < words && h.bos < words && h.eos != h.bos &&
      std::isfinite(h.unseen_lower) && std::isfinite(h.unseen_ml) &&
      section(h.hash_offset, h.hash_capacity, sizeof(HashSlot)) &&
      section(h.word_offset, words, sizeof(WordEntry)) &&
      section(h.begin_offset, words + 1, sizeof(uint32_t)) &&
      section(h.next_offset, bigrams, sizeof(uint32_t)) &&
      section(h.logp_offset, bigrams, sizeof(float)) &&
      section(h.bigram_backoff_offset, bigrams, sizeof(float)) &&
      section(h.tri_begin_offset, bigrams + 1, sizeof(uint32_t)) &&
      section(h.tri_next_offset, trigrams, sizeof(uint32_t)) &&
      section(h.tri_logp_offset, trigrams, sizeof(float));
  if (!valid) return false;
  compact_ = false;
  version_ = h.version;
  words_count_ = h.words;
  eos_ = static_cast<int32_t>(h.eos);
  bos_ = static_cast<int32_t>(h.bos);
  bigrams_ = bigrams;
  trigrams_ = trigrams;
  hash_mask_ = h.hash_capacity - 1;
  unseen_lower_ = h.unseen_lower;
  unseen_ml_ = h.unseen_ml;
  slots_ = reinterpret_cast<const HashSlot*>(bytes + h.hash_offset);
  words_ = reinterpret_cast<const WordEntry*>(bytes + h.word_offset);
  begin_ = reinterpret_cast<const uint32_t*>(bytes + h.begin_offset);
  next_ = reinterpret_cast<const uint32_t*>(bytes + h.next_offset);
  logp_ = reinterpret_cast<const float*>(bytes + h.logp_offset);
  bigram_backoff_ = reinterpret_cast<const float*>(bytes + h.bigram_backoff_offset);
  tri_begin_ = reinterpret_cast<const uint32_t*>(bytes + h.tri_begin_offset);
  tri_next_ = reinterpret_cast<const uint32_t*>(bytes + h.tri_next_offset);
  tri_logp_ = reinterpret_cast<const float*>(bytes + h.tri_logp_offset);
  return ValidateTables();
}

bool T9NgramModel::MapV3(const char* bytes) {
  const Header3& h = *reinterpret_cast<const Header3*>(bytes);
  const uint64_t words = h.words, bigrams = h.bigrams, trigrams = h.trigrams;
  if (h.tri_block_shift > 16) return false;
  const uint64_t blocks = (bigrams >> h.tri_block_shift) + 1;
  auto section = [&](uint64_t offset, uint64_t count, uint64_t width) {
    return offset >= sizeof(Header3) && offset % 8 == 0 && offset <= size_ && count <= (size_ - offset) / width;
  };
  const bool valid = h.version == cyime_t9_ngram::kVersion3 && h.hash_capacity && words >= 2 &&
      !(h.hash_capacity & (h.hash_capacity - 1)) && h.eos < words && h.bos < words && h.eos != h.bos &&
      words <= cyime_t9_ngram::kMaxCompactWords && bigrams <= UINT32_MAX && trigrams <= UINT32_MAX &&
      std::isfinite(h.unseen_lower) && std::isfinite(h.unseen_ml) &&
      section(h.hash_offset, h.hash_capacity, sizeof(uint64_t)) &&
      section(h.word_offset, words * 3, sizeof(int16_t)) &&
      section(h.begin_offset, words + 1, sizeof(uint32_t)) &&
      section(h.next_offset, bigrams, 3) &&
      section(h.logp_offset, bigrams, sizeof(int16_t)) &&
      section(h.bigram_backoff_offset, bigrams, sizeof(int16_t)) &&
      section(h.tri_base_offset, blocks, sizeof(uint32_t)) &&
      section(h.tri_lo_offset, bigrams + 1, sizeof(uint16_t)) &&
      section(h.tri_next_offset, trigrams, 3) &&
      section(h.tri_logp_offset, trigrams, sizeof(int16_t));
  if (!valid) return false;
  compact_ = true;
  version_ = h.version;
  words_count_ = h.words;
  eos_ = static_cast<int32_t>(h.eos);
  bos_ = static_cast<int32_t>(h.bos);
  bigrams_ = bigrams;
  trigrams_ = trigrams;
  hash_mask_ = h.hash_capacity - 1;
  unseen_lower_ = h.unseen_lower;
  unseen_ml_ = h.unseen_ml;
  tri_block_shift_ = h.tri_block_shift;
  slots3_ = reinterpret_cast<const uint64_t*>(bytes + h.hash_offset);
  words3_ = reinterpret_cast<const int16_t*>(bytes + h.word_offset);
  begin_ = reinterpret_cast<const uint32_t*>(bytes + h.begin_offset);
  next3_ = reinterpret_cast<const uint8_t*>(bytes + h.next_offset);
  logp3_ = reinterpret_cast<const int16_t*>(bytes + h.logp_offset);
  bigram_backoff3_ = reinterpret_cast<const int16_t*>(bytes + h.bigram_backoff_offset);
  tri_base_ = reinterpret_cast<const uint32_t*>(bytes + h.tri_base_offset);
  tri_lo_ = reinterpret_cast<const uint16_t*>(bytes + h.tri_lo_offset);
  tri_next3_ = reinterpret_cast<const uint8_t*>(bytes + h.tri_next_offset);
  tri_logp3_ = reinterpret_cast<const int16_t*>(bytes + h.tri_logp_offset);
  return ValidateTables();
}

// Verify every index once at lifecycle load, before a decoder can query the mmap.
// No validation work or filesystem checks run on the typing path.
bool T9NgramModel::ValidateTables() const {
  if (begin_[0] != 0 || begin_[words_count_] != bigrams_ || TriBegin(0) != 0 || TriBegin(bigrams_) != trigrams_) return false;
  bool empty_slot = false;
  for (uint64_t i = 0; i <= hash_mask_; ++i) {
    if (compact_) {
      const uint64_t slot = slots3_[i];
      if (!slot) { empty_slot = true; continue; }
      const uint32_t encoded_id = slot & 0xFFFFFF;
      if (!encoded_id || encoded_id > words_count_) return false;
    } else {
      if (!slots_[i].key) { empty_slot = true; continue; }
      if (slots_[i].id >= words_count_) return false;
    }
  }
  if (!empty_slot) return false;  // A missing word must always terminate its probe.
  for (uint64_t w = 0; w < words_count_; ++w) {
    if (begin_[w] > begin_[w + 1] || begin_[w + 1] > bigrams_ ||
        !std::isfinite(LnLower(w)) || !std::isfinite(LnMl(w)) || !std::isfinite(LnBackoff(w))) return false;
    uint32_t previous = 0;
    for (uint64_t b = begin_[w]; b < begin_[w + 1]; ++b) {
      const uint32_t id = compact_ ? cyime_t9_ngram::ReadId24(next3_ + b * 3) : next_[b];
      if (id >= words_count_ || (b != begin_[w] && id <= previous)) return false;
      previous = id;
    }
  }
  for (uint64_t b = 0; b < bigrams_; ++b) {
    if (TriBegin(b) > TriBegin(b + 1) || TriBegin(b + 1) > trigrams_ ||
        !std::isfinite(BigramLogp(b)) || !std::isfinite(BigramBackoff(b))) return false;
    uint32_t previous = 0;
    for (uint64_t t = TriBegin(b); t < TriBegin(b + 1); ++t) {
      const uint32_t id = compact_ ? cyime_t9_ngram::ReadId24(tri_next3_ + t * 3) : tri_next_[t];
      if (id >= words_count_ || (t != TriBegin(b) && id <= previous) || !std::isfinite(TriLogp(t))) return false;
      previous = id;
    }
  }
  return true;
}

int32_t T9NgramModel::Id(const char* text, size_t size) const {
  const uint64_t key = cyime_t9_ngram::Hash(text, size);
  if (compact_) {
    const uint64_t high = key & cyime_t9_ngram::kKeyMask;
    for (uint64_t i = key & hash_mask_;; i = (i + 1) & hash_mask_) {
      const uint64_t slot = slots3_[i];
      if (!slot) return kUnseen;
      if ((slot & cyime_t9_ngram::kKeyMask) == high) return static_cast<int32_t>((slot & 0xFFFFFF) - 1);
    }
  }
  for (uint64_t i = key & hash_mask_;; i = (i + 1) & hash_mask_) {
    if (slots_[i].key == key) return static_cast<int32_t>(slots_[i].id);
    if (!slots_[i].key) return kUnseen;
  }
}

int64_t T9NgramModel::FindBigram(uint64_t first, uint64_t last, uint32_t word) const {
  if (!compact_) {
    const uint32_t* found = std::lower_bound(next_ + first, next_ + last, word);
    return found != next_ + last && *found == word ? found - next_ : -1;
  }
  const uint64_t end = last;
  while (first < last) {
    const uint64_t mid = first + (last - first) / 2;
    if (cyime_t9_ngram::ReadId24(next3_ + mid * 3) < word) first = mid + 1; else last = mid;
  }
  return first < end && cyime_t9_ngram::ReadId24(next3_ + first * 3) == word ? static_cast<int64_t>(first) : -1;
}

int64_t T9NgramModel::FindTrigram(uint64_t first, uint64_t last, uint32_t word) const {
  if (!compact_) {
    const uint32_t* found = std::lower_bound(tri_next_ + first, tri_next_ + last, word);
    return found != tri_next_ + last && *found == word ? found - tri_next_ : -1;
  }
  const uint64_t end = last;
  while (first < last) {
    const uint64_t mid = first + (last - first) / 2;
    if (cyime_t9_ngram::ReadId24(tri_next3_ + mid * 3) < word) first = mid + 1; else last = mid;
  }
  return first < end && cyime_t9_ngram::ReadId24(tri_next3_ + first * 3) == word ? static_cast<int64_t>(first) : -1;
}

double T9NgramModel::Start(int32_t word, bool sentence_start) const {
  if (sentence_start) return LogProb(Bos(), word);
  return word == kUnseen ? unseen_ml_ : LnMl(word);
}

double T9NgramModel::LogProb(int32_t history, int32_t word) const {
  const double lower = word == kUnseen ? unseen_lower_ : LnLower(word);
  if (history == kUnseen) return lower;
  if (word != kUnseen) {
    const int64_t found = FindBigram(begin_[history], begin_[history + 1], static_cast<uint32_t>(word));
    if (found >= 0) return BigramLogp(static_cast<uint64_t>(found));
  }
  return LnBackoff(history) + lower;
}

double T9NgramModel::LogProb3(int32_t history2, int32_t history, int32_t word) const {
  const double bigram = LogProb(history, word);
  if (history2 == kUnseen || history == kUnseen) return bigram;
  // The decoder scores every candidate word after one path before moving to the next path, so the
  // same (history2, history) pair comes many times in a row: remember its index per thread.
  struct PairMemo {
    const T9NgramModel* model = nullptr;
    uint64_t instance_id = 0;
    int32_t history2 = 0, history = 0;
    int64_t pair = -1;
  };
  static thread_local PairMemo memo;
  if (memo.model != this || memo.instance_id != instance_id_ || memo.history2 != history2 || memo.history != history) {
    memo.pair = FindBigram(begin_[history2], begin_[history2 + 1], static_cast<uint32_t>(history));
    memo.model = this;
    memo.instance_id = instance_id_;
    memo.history2 = history2;
    memo.history = history;
  }
  const int64_t pair = memo.pair;
  if (pair < 0) return bigram;
  const uint64_t b = static_cast<uint64_t>(pair);
  if (word != kUnseen) {
    const int64_t found = FindTrigram(TriBegin(b), TriBegin(b + 1), static_cast<uint32_t>(word));
    if (found >= 0) return TriLogp(static_cast<uint64_t>(found));
  }
  return BigramBackoff(b) + bigram;
}

bool T9NgramModel::HasBigram(int32_t history, int32_t word) const {
  if (history == kUnseen || word == kUnseen || history < 0 ||
      static_cast<uint32_t>(history) >= words_count_) {
    return false;
  }
  return FindBigram(begin_[history], begin_[history + 1], static_cast<uint32_t>(word)) >= 0;
}

bool T9NgramModel::HasTrigram(int32_t history2, int32_t history, int32_t word) const {
  if (history2 == kUnseen || history == kUnseen || word == kUnseen ||
      history2 < 0 || static_cast<uint32_t>(history2) >= words_count_) {
    return false;
  }
  const int64_t pair = FindBigram(begin_[history2], begin_[history2 + 1], static_cast<uint32_t>(history));
  if (pair < 0) return false;
  const uint64_t b = static_cast<uint64_t>(pair);
  return FindTrigram(TriBegin(b), TriBegin(b + 1), static_cast<uint32_t>(word)) >= 0;
}

void T9NgramModel::Decompose(const std::string& text, std::vector<int32_t>* parts) const {
  constexpr size_t kMaxChars = 8;
  std::vector<size_t> starts;  // byte offset of each UTF-8 character, plus the end
  for (size_t i = 0; i < text.size(); ++i)
    if ((static_cast<unsigned char>(text[i]) & 0xC0) != 0x80) starts.push_back(i);
  starts.push_back(text.size());
  const size_t n = starts.size() - 1;
  // Frequency-only split; the chain then applies the n-grams.
  std::vector<double> best(n + 1, -std::numeric_limits<double>::infinity());
  std::vector<size_t> back(n + 1, 0);
  std::vector<int32_t> ids(n + 1, kUnseen);
  best[0] = 0;
  for (size_t i = 0; i < n; ++i) {
    for (size_t j = i + 1; j <= n && j - i <= kMaxChars; ++j) {
      const int32_t id = Id(text.data() + starts[i], starts[j] - starts[i]);
      if (id == kUnseen && j > i + 1) continue;
      const double score = best[i] + (id == kUnseen ? unseen_ml_ : LnMl(id));
      if (score > best[j]) { best[j] = score; back[j] = i; ids[j] = id; }
    }
  }
  parts->clear();
  for (size_t k = n; k > 0; k = back[k]) parts->push_back(ids[k]);
  std::reverse(parts->begin(), parts->end());
}

double T9NgramModel::Chain(int32_t history2, int32_t history, bool first, bool sentence_start,
                           const std::vector<int32_t>& parts, int32_t* last2, int32_t* last,
                           const Pairs* typo_bigrams) const {
  return ChainSpan(history2, history, first, sentence_start,
                   parts.data(), parts.size(), last2, last, typo_bigrams);
}

double T9NgramModel::ChainSpan(int32_t history2, int32_t history, bool first, bool sentence_start,
                               const int32_t* parts, size_t parts_count,
                               int32_t* last2, int32_t* last,
                               const Pairs* typo_bigrams) const {
  double total = 0;
  int32_t a = history2, b = history;
  for (size_t k = 0; k < parts_count; ++k) {
    if (k == 0 && first) {
      total += Start(parts[k], sentence_start);
      a = sentence_start ? Bos() : kUnseen;
    } else {
      total += typo_bigrams && HasPair(*typo_bigrams, b, parts[k]) ? LogProb(kUnseen, parts[k])
                                                                    : LogProb3(a, b, parts[k]);
      a = b;
    }
    b = parts[k];
  }
  if (last2) *last2 = a;
  if (last) *last = b;
  return total;
}
