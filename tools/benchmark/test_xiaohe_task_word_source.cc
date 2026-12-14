#include "xiaohe_task_word_source.h"
#include "xiaohe_lattice_v2_shadow.h"

#include <atomic>
#include <cassert>
#include <iostream>
#include <thread>

using namespace volare;

int main() {
    WordEntryProjection original;
    original.text = "你";
    original.pinyin = "ni";
    original.xiaohe_code = "ni";
    original.decoder_log_prob = -1.0;
    original.source = XiaoheWordSourceKind::kRimeStaticDict;
    int queries = 0;
    XiaoheTaskWordSource first(42, [&](const std::string&) {
        ++queries;
        return std::vector<WordEntryProjection>{original};
    });
    const auto* retained = first.LookupProjectedRef("ni");
    assert(queries == 1 && retained->front().text == "你");
    original.text = "我";
    retained->front().ngram_model_instance_id = 123;
    assert(first.LookupProjectedRef("ni") == retained && queries == 1);
    assert(retained->front().text == "你");
    assert(original.ngram_model_instance_id == 0);
    for (int i = 0; i < 200; ++i) first.LookupProjectedRef(std::to_string(i));
    assert(first.LookupProjectedRef("ni") == retained);
    assert(first.VersionToken() == 42 && first.EstimatedMemoryBytes() > 0);
    assert(first.LookupForDecoder("ni")->front().text == "你");

    // Two task caches can update the mutable n-gram pre-index independently.
    XiaoheTaskWordSource second(42, [&](const std::string&) {
        return std::vector<WordEntryProjection>{original};
    });
    const auto* independent = second.LookupProjectedRef("ni");
    assert(independent != retained && independent->front().ngram_model_instance_id == 0);
    std::thread one([&] {
        for (int i = 0; i < 10000; ++i) retained->front().ngram_parts[0] = i;
    });
    std::thread two([&] {
        for (int i = 0; i < 10000; ++i) independent->front().ngram_parts[0] = -i;
    });
    one.join();
    two.join();
    assert(retained->front().ngram_parts[0] == 9999);
    assert(independent->front().ngram_parts[0] == -9999);

    XiaoheTaskWordSource bounded(1, [](const std::string&) {
        return std::vector<WordEntryProjection>{};
    });
    for (size_t i = 0; i < XiaoheTaskWordSource::kMaxKeys; ++i) {
        bounded.LookupProjectedRef(std::to_string(i));
    }
    bool key_limit = false;
    try { bounded.LookupProjectedRef("overflow"); }
    catch (const XiaoheTaskWordSourceAborted&) { key_limit = true; }
    assert(key_limit);
    XiaoheTaskWordSource memory_bounded(1, [](const std::string&) {
        WordEntryProjection huge;
        huge.text.assign(XiaoheTaskWordSource::kMaxBytes + 1, 'a');
        return std::vector<WordEntryProjection>{huge};
    });
    bool byte_limit = false;
    try { memory_bounded.LookupProjectedRef("large"); }
    catch (const XiaoheTaskWordSourceAborted&) { byte_limit = true; }
    assert(byte_limit);

    // A failed live query unwinds the complete sentence decoder. The JNI boundary
    // catches this and publishes only a preempted marker with no candidate rows.
    XiaoheTaskWordSource aborted(2, [](const std::string&) -> std::vector<WordEntryProjection> {
        throw XiaoheTaskWordSourceAborted{};
    });
    bool propagated = false;
    try {
        XiaoheLatticeDecoder helper;
        ShuangpinLatticeV2ShadowDecoder decoder;
        decoder.DecodeShadowKeys(helper, "nihao", aborted, nullptr, T9NgramModel::LoadState::kUnavailable);
    } catch (const XiaoheTaskWordSourceAborted&) { propagated = true; }
    assert(propagated);
    std::cout << "PASS task projection ownership, stable references, independent mutable caches, limits, decoder abort\n";
}
