#ifndef VOLARE_BOUNDED_LRU_H_
#define VOLARE_BOUNDED_LRU_H_

#include <cstddef>
#include <list>
#include <string>
#include <unordered_map>
#include <utility>

namespace volare {

// Byte-and-entry bounded LRU cache tracking exact per-node byte accounting inside each node
// to prevent unsigned size_t underflow across variable std::string capacities and value sizes.
template <typename Value>
class BoundedLru {
public:
    BoundedLru(size_t max_entries, size_t max_bytes)
        : max_entries_(max_entries), max_bytes_(max_bytes) {}

    const Value* Find(const std::string& key) {
        auto it = index_.find(key);
        if (it == index_.end()) return nullptr;
        items_.splice(items_.begin(), items_, it->second);
        return &it->second->value;
    }

    const Value& Put(const std::string& key, Value value, size_t val_bytes) {
        auto old = index_.find(key);
        if (old != index_.end()) {
            const size_t old_bytes = old->second->tracked_bytes;
            bytes_ = (bytes_ >= old_bytes) ? (bytes_ - old_bytes) : 0;
            auto node_it = old->second;
            index_.erase(old);
            items_.erase(node_it);
        }

        items_.push_front(Node{key, std::move(value), 0});
        Node& front = items_.front();
        const size_t entry_bytes = val_bytes + front.key.capacity() + 64;
        front.tracked_bytes = entry_bytes;
        bytes_ += entry_bytes;
        index_[front.key] = items_.begin();

        while (items_.size() > 1 &&
               (items_.size() > max_entries_ || bytes_ > max_bytes_)) {
            const Node& tail = items_.back();
            bytes_ = (bytes_ >= tail.tracked_bytes) ? (bytes_ - tail.tracked_bytes) : 0;
            index_.erase(tail.key);
            items_.pop_back();
        }
        return front.value;
    }

    void Clear() {
        index_.clear();
        items_.clear();
        bytes_ = 0;
    }

    size_t size() const { return items_.size(); }
    size_t approx_bytes() const { return bytes_; }
    size_t max_entries() const { return max_entries_; }
    size_t max_bytes() const { return max_bytes_; }

private:
    struct Node {
        std::string key;
        Value value;
        size_t tracked_bytes = 0;
    };

    std::list<Node> items_;
    std::unordered_map<std::string, typename std::list<Node>::iterator> index_;
    size_t max_entries_;
    size_t max_bytes_;
    size_t bytes_ = 0;
};

}  // namespace volare

#endif  // VOLARE_BOUNDED_LRU_H_
