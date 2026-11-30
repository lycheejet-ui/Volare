// Host C++ unit test verifying BoundedLru byte-accounting invariance (no unsigned underflow),
// Zipfian hit rate, and LookupProjectedRef pointer stability.

#include "bounded_lru.h"
#include "xiaohe_word_source.h"
#include "xiaohe_lattice_decoder.h"

#include <cassert>
#include <iostream>
#include <string>
#include <vector>

int main() {
    // 1. Repro test that previously caused unsigned size_t underflow when caller key.capacity()
    //    exceeded emplaced node key.capacity() or value size diverged from val_bytes.
    {
        volare::BoundedLru<std::string> lru(/*max_entries=*/512, /*max_bytes=*/256 * 1024);
        for (int i = 0; i < 10000; ++i) {
            std::string k;
            k.reserve(64 + (i % 7) * 32); // Force higher caller capacity than stored string!
            k = "k_" + std::to_string(i % 900);
            std::string v(80 + (i % 5) * 24, 'x');
            lru.Put(k, v, v.capacity() + 123); // Intentionally mismatched val_bytes vs v.size()
            assert(lru.approx_bytes() <= lru.max_bytes() || lru.size() == 1);
            if (i >= 50) {
                assert(lru.size() > 1);
            }
        }
        assert(lru.size() > 200 && lru.size() <= 512);
        assert(lru.approx_bytes() <= lru.max_bytes());

        // Zipf-like working set hit rate (>85% expected)
        size_t hits = 0;
        const size_t queries = 2000;
        for (size_t q = 0; q < queries; ++q) {
            std::string k = "k_" + std::to_string((q % 100) + 799); // Recent 100 keys + 1
            if (lru.Find(k) != nullptr) {
                hits++;
            } else {
                std::string v(48, 'y');
                lru.Put(k, v, v.capacity());
            }
        }
        const double hit_rate = 100.0 * static_cast<double>(hits) / static_cast<double>(queries);
        assert(hit_rate >= 90.0);
    }

    // 2. HostWordSource LookupProjectedRef equivalence
    {
        volare::XiaoheLexicon lex;
        lex.AddWord("wo men", "我们", 3000000);
        lex.AddWord("ni hao", "你好", 2500000);
        lex.Finalize();
        volare::HostWordSource hs(lex);
        const auto* r1 = hs.LookupProjectedRef("wo men");
        const auto* r2 = hs.LookupProjectedRef("wo men");
        const auto r_val = hs.LookupProjected("wo men", 8);
        assert(r1 != nullptr && r1 == r2);
        assert(r1->size() == r_val.size() && (*r1)[0].text == r_val[0].text);
        const auto* empty_ref = hs.LookupProjectedRef("not_a_syllable");
        assert(empty_ref != nullptr && empty_ref->empty());
    }

    std::cout << "TEST_WORD_SOURCE_LRU: PASS\n";
    return 0;
}
