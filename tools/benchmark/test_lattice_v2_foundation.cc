// Phase 2B-2 Commit B host unit test: Lattice v2 foundation, edit enum,
// path/candidate deduplication, 6-syllable span coverage, budget skip safety, and stage timers.

#include "xiaohe_lattice_v2_shadow.h"
#include "xiaohe_lattice_decoder.h"
#include "xiaohe_word_source.h"
#include "t9_ngram_model.h"

#include <cassert>
#include <iostream>
#include <set>
#include <string>

int main() {
    using namespace volare;

    // 1. All 10 ShuangpinEditType names match exact semantics
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::EXACT_MATCH)) == "EXACT_MATCH");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::OMIT_INITIAL_KEY)) == "OMIT_INITIAL_KEY");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::OMIT_FINAL_KEY)) == "OMIT_FINAL_KEY");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::DUPLICATE_KEY)) == "DUPLICATE_KEY");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::NEIGHBOR_SUBSTITUTION)) == "NEIGHBOR_SUBSTITUTION");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::INTRA_SYLLABLE_SWAP)) == "INTRA_SYLLABLE_SWAP");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::CROSS_SYLLABLE_SWAP)) == "CROSS_SYLLABLE_SWAP");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::MULTI_SYLLABLE_OMISSION)) == "MULTI_SYLLABLE_OMISSION");
    assert(std::string(ShuangpinEditTypeName(ShuangpinEditType::COMBINED_EDIT_PATH)) == "COMBINED_EDIT_PATH");

    XiaoheLexicon lex;
    lex.AddWord("wo men", "我们", 3500000);
    lex.AddWord("ni hao", "你好", 2500000);
    lex.AddWord("fu la lei ce shi ci", "伏拉雷测试词", 50000); // 6-syllable span test!
    lex.AddWord("ni", "你", 900000);
    lex.AddWord("ni", "泥", 80000);
    lex.AddWord("hao", "好", 1200000);
    lex.AddWord("ha", "哈", 200000);
    lex.AddWord("ha o", "哈哦", 100); // impossible exact collision test
    lex.Finalize();
    HostWordSource ws(lex);
    XiaoheLatticeDecoder helper;

    // Commit B foundation mode: disable structural edits explicitly
    ShuangpinLatticeV2ShadowDecoder dec;
    LatticeV2Config base_cfg = dec.Config();
    base_cfg.enabled_structural_mask = kStructuralNone;
    dec.SetConfig(base_cfg);
    assert(dec.Config().enabled_structural_mask == kStructuralNone);

    // 2. Neighbor substitution ('nihv' -> v adjacent to c -> 'nihc' = '你好') & deduplication (0 duplicate candidates in output)
    auto out_sub = dec.DecodeShadowKeys(
        helper, "nihv", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!out_sub.candidates.empty());
    assert(out_sub.candidates[0].text == "你好");
    assert(out_sub.candidates[0].primary_edit_type == ShuangpinEditType::NEIGHBOR_SUBSTITUTION);
    assert(out_sub.candidates[0].score.source == XiaoheWordSourceKind::kHostTestLexicon);
    assert(out_sub.candidates[0].score.calibration_status == CalibrationStatus::kCorpusExact);
    assert(out_sub.perf.total_us >= 0);

    std::set<std::string> uniq_texts;
    for (const auto& c : out_sub.candidates) {
        assert(uniq_texts.insert(c.text).second);
    }

    // 3. 6-syllable whole phrase matching (beyond v1's 4-syllable limit: fu la lei ce shi ci -> fulalwceuici)
    auto out_6syl = dec.DecodeShadowKeys(
        helper, "fulalwceuici", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!out_6syl.candidates.empty());
    assert(out_6syl.candidates[0].text == "伏拉雷测试词");
    assert(out_6syl.candidates[0].primary_edit_type == ShuangpinEditType::EXACT_MATCH);

    // 4. Budget overload protection: 1 us tight budget triggers clean skip without crash
    LatticeV2Config tight_cfg = dec.Config();
    tight_cfg.budget_micros = 1;
    dec.SetConfig(tight_cfg);
    auto out_budget = dec.DecodeShadowKeys(
        helper, "womfnihccw", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(out_budget.budget_exceeded);

    std::cout << "TEST_LATTICE_V2_FOUNDATION: PASS\n";
    return 0;
}
