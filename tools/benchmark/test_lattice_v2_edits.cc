// Phase 2B-2 Commit C host unit test verifying all 8 ShuangpinEditType structural
// transitions individually (isolated bitmask + kAllStructuralEdits) plus 6 S6 English & mixed-input protections.

#include "xiaohe_lattice_v2_shadow.h"
#include "xiaohe_lattice_decoder.h"
#include "xiaohe_word_source.h"
#include "t9_ngram_model.h"

#include <cassert>
#include <iostream>
#include <string>

int main() {
    using namespace volare;

    XiaoheLexicon lex;
    lex.AddWord("li wu", "礼物", 650000);
    lex.AddWord("bei yi hui er", "背一会儿", 420000);
    lex.AddWord("wang shang", "网上", 1800000);
    lex.AddWord("guan xi", "关系", 2100000);
    lex.AddWord("ni hao", "你好", 2500000);
    lex.AddWord("xiu xi", "休息", 1500000);
    lex.AddWord("hui qu", "回去", 1400000);
    lex.AddWord("wo men", "我们", 3500000);
    lex.AddWord("sheng chan zong zhi", "生产总值", 320000);
    lex.AddWord("xiao fei zhe", "消费者", 450000);
    lex.AddWord("guang pian", "光片", 5000);
    lex.AddWord("xu shan", "恤衫", 8000);
    // Realistic single-syllable entries mirroring 8105.dict.yaml coverage
    lex.AddWord("sheng", "生", 1200000);
    lex.AddWord("chan", "产", 950000);
    lex.AddWord("zong", "总", 1100000);
    lex.AddWord("zhi", "值", 880000);
    lex.AddWord("shen", "深", 760000);
    lex.AddWord("wo", "我", 4500000);
    lex.AddWord("men", "们", 2600000);
    lex.AddWord("ni", "你", 3900000);
    lex.AddWord("hao", "好", 3200000);
    // Distractors to verify margins & swaps
    lex.AddWord("li", "里", 900000);
    lex.AddWord("wu", "无", 850000);
    lex.AddWord("xi", "西", 800000);
    lex.AddWord("qu", "去", 1900000);
    lex.AddWord("gu", "古", 700000);
    lex.AddWord("hc", "哈", 100);
    lex.Finalize();
    HostWordSource ws(lex);
    XiaoheLatticeDecoder helper;

    auto make_isolated = [](uint32_t mask) {
        ShuangpinLatticeV2ShadowDecoder d;
        LatticeV2Config cfg = d.Config();
        cfg.enabled_structural_mask = mask;
        d.SetConfig(cfg);
        return d;
    };

    ShuangpinLatticeV2ShadowDecoder dec;
    assert(dec.Config().enabled_structural_mask == kAllStructuralEdits);

    // 1. OMIT_INITIAL_KEY: isolated mask + full mask ("iwu" -> "礼物")
    {
        auto iso = make_isolated(kEditOmitInitial);
        auto ri = iso.DecodeShadowKeys(helper, "iwu", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "礼物");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::OMIT_INITIAL_KEY);
    }
    auto r1 = dec.DecodeShadowKeys(helper, "iwu", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r1.candidates.empty() && r1.candidates[0].text == "礼物");
    assert(r1.candidates[0].primary_edit_type == ShuangpinEditType::OMIT_INITIAL_KEY);

    // 2. Interior OMIT_FINAL_KEY consumes an edit. An unfinished tail does not.
    {
        auto iso = make_isolated(kEditOmitFinal);
        auto ri = iso.DecodeShadowKeys(helper, "bwyhver", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "背一会儿");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::OMIT_FINAL_KEY);
    }
    auto r2 = dec.DecodeShadowKeys(helper, "bwyhver", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r2.candidates.empty() && r2.candidates[0].text == "背一会儿");
    assert(r2.candidates[0].primary_edit_type == ShuangpinEditType::OMIT_FINAL_KEY);

    auto incomplete_tail = dec.DecodeShadowKeys(helper, "bwyihve", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!incomplete_tail.candidates.empty() && incomplete_tail.candidates[0].text == "背一会儿");
    assert(incomplete_tail.candidates[0].is_incomplete_tail);
    assert(!incomplete_tail.candidates[0].is_corrected);

    // 3. DUPLICATE_KEY: isolated mask + full mask ("whuuh" -> "网上", "gfrxi" -> "关系")
    {
        auto iso = make_isolated(kEditDuplicateKey);
        auto ri = iso.DecodeShadowKeys(helper, "whuuh", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "网上");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::DUPLICATE_KEY);
    }
    auto r3a = dec.DecodeShadowKeys(helper, "whuuh", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r3a.candidates.empty() && r3a.candidates[0].text == "网上");
    assert(r3a.candidates[0].primary_edit_type == ShuangpinEditType::DUPLICATE_KEY);
    auto r3b = dec.DecodeShadowKeys(helper, "gfrxi", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r3b.candidates.empty() && r3b.candidates[0].text == "关系");
    assert(r3b.candidates[0].primary_edit_type == ShuangpinEditType::DUPLICATE_KEY);

    // 4. NEIGHBOR_SUBSTITUTION: ("nihv" -> "你好")
    {
        auto iso = make_isolated(kStructuralNone);
        auto ri = iso.DecodeShadowKeys(helper, "nihv", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "你好");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::NEIGHBOR_SUBSTITUTION);
    }
    auto r4 = dec.DecodeShadowKeys(helper, "nihv", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r4.candidates.empty() && r4.candidates[0].text == "你好");
    assert(r4.candidates[0].primary_edit_type == ShuangpinEditType::NEIGHBOR_SUBSTITUTION);

    // 5. INTRA_SYLLABLE_SWAP: isolated + full ("xqix" -> "休息")
    {
        auto iso = make_isolated(kEditIntraSwap);
        auto ri = iso.DecodeShadowKeys(helper, "xqix", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "休息");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::INTRA_SYLLABLE_SWAP);
    }
    auto r5 = dec.DecodeShadowKeys(helper, "xqix", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r5.candidates.empty() && r5.candidates[0].text == "休息");
    assert(r5.candidates[0].primary_edit_type == ShuangpinEditType::INTRA_SYLLABLE_SWAP);

    // 6. CROSS_SYLLABLE_SWAP: isolated + full ("hqvu" -> "回去")
    {
        auto iso = make_isolated(kEditCrossSwap);
        auto ri = iso.DecodeShadowKeys(helper, "hqvu", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "回去");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::CROSS_SYLLABLE_SWAP);
    }
    auto r6 = dec.DecodeShadowKeys(helper, "hqvu", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r6.candidates.empty() && r6.candidates[0].text == "回去");
    assert(r6.candidates[0].primary_edit_type == ShuangpinEditType::CROSS_SYLLABLE_SWAP);

    // 7. MULTI_SYLLABLE_OMISSION: isolated + full ("wmfnhc" -> "我们你好")
    {
        auto iso = make_isolated(kEditOmitInitial | kEditOmitFinal | kEditMultiOmission);
        auto ri = iso.DecodeShadowKeys(helper, "wmfnhc", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
        assert(!ri.candidates.empty() && ri.candidates[0].text == "我们你好");
        assert(ri.candidates[0].primary_edit_type == ShuangpinEditType::MULTI_SYLLABLE_OMISSION);
    }
    auto r7 = dec.DecodeShadowKeys(helper, "wmfnhc", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    assert(!r7.candidates.empty() && r7.candidates[0].text == "我们你好");
    assert(r7.candidates[0].primary_edit_type == ShuangpinEditType::MULTI_SYLLABLE_OMISSION);

    // 8. COMBINED_EDIT_PATH: sub_final + trailing omit_init ("ugijzsvi" -> "ufijzsi", "生产总值")
    auto r8 = dec.DecodeShadowKeys(helper, "ufijzsi", ws, nullptr, T9NgramModel::LoadState::kUnavailable);
    bool found_sczz = false;
    for (const auto& c : r8.candidates) {
        if (c.text == "生产总值" && c.primary_edit_type == ShuangpinEditType::COMBINED_EDIT_PATH) {
            found_sczz = true;
        }
    }
    assert(found_sczz);

    // 9. S6 English & mixed protection across all 6 scenarios
    // 9.1 Common English word
    auto en_common = dec.DecodeShadowKeys(
        helper, "abalone", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "", "abalone");
    assert(en_common.english_guard_triggered && !en_common.top1_is_correction);

    // 9.2 Mixed English + Chinese
    auto en_mixed = dec.DecodeShadowKeys(
        helper, "xglpm", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "", "X光片");
    assert(en_mixed.english_guard_triggered && !en_mixed.top1_is_correction);

    // 9.3 English uppercase/brand case
    auto en_case = dec.DecodeShadowKeys(
        helper, "GitHub", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "", "GitHub");
    assert(en_case.english_guard_triggered && !en_case.top1_is_correction);

    // 9.4 Continuous ASCII letter input
    auto en_cont = dec.DecodeShadowKeys(
        helper, "internationalization", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "", "internationalization");
    assert(en_cont.english_guard_triggered && !en_cont.top1_is_correction);

    // 9.5 Mid-Chinese switch to English
    auto en_switch = dec.DecodeShadowKeys(
        helper, "github", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "刚才打开", "GitHub");
    assert(en_switch.english_guard_triggered && !en_switch.top1_is_correction);

    // 9.6 OOV English word
    auto en_oov = dec.DecodeShadowKeys(
        helper, "qwertyui", ws, nullptr, T9NgramModel::LoadState::kUnavailable, kFuzzyNone, "", "qwertyui");
    assert(en_oov.english_guard_triggered && !en_oov.top1_is_correction);

    std::cout << "TEST_LATTICE_V2_EDITS: PASS\n";
    return 0;
}