// Standalone host C++ test verifying XiaoheWordSource, HostWordSource projections,
// Flypy encoding alignment, homophones, polyphones, memory reporting, and bit-identical
// XiaoheLatticeDecoder results between XiaoheLexicon and HostWordSource.

#include "xiaohe_word_source.h"
#include "xiaohe_lattice_decoder.h"

#include <cassert>
#include <cmath>
#include <iostream>
#include <string>
#include <vector>

int main() {
    volare::XiaoheLexicon lex;
    lex.AddWord("wo men", "我们", 3500000);
    lex.AddWord("shi jian", "时间", 2200000);
    lex.AddWord("shi jian", "事件", 950000);
    lex.AddWord("shi jian", "实践", 620000);
    lex.AddWord("chang du", "长度", 410000);
    lex.AddWord("zhang da", "长大", 520000);
    lex.AddWord("gen shou", "跟手", 2509);
    lex.AddWord("fen shou", "分手", 491956);
    lex.AddWord("nv wa", "女娲", 1200);
    lex.AddWord("nü wa", "女娲", 1200);
    lex.AddUserPreference("跟手", 2.5);
    lex.AddContextBigram("今天", "时间", 1.8);
    lex.Finalize();

    volare::HostWordSource host(lex, 42ULL, "unit_host_yaml");
    assert(host.IsReady());
    assert(host.VersionToken() == 42ULL);
    assert(host.EstimatedMemoryBytes() > sizeof(volare::XiaoheLexicon));

    // Homophones + Flypy encoding + attribution fields
    auto sj = host.LookupProjected("shi jian", 8);
    assert(sj.size() == 3);
    assert(sj[0].text == "时间");
    assert(sj[1].text == "事件");
    assert(sj[2].text == "实践");
    for (const auto& p : sj) {
        assert(p.pinyin == "shi jian");
        assert(p.xiaohe_code == "uijm");
        assert(p.source == volare::XiaoheWordSourceKind::kHostTestLexicon);
        assert(!p.is_user_entry);
        assert(p.commit_count == 0);
        assert(p.source_tag == "unit_host_yaml");
        assert(p.dict_version_id == 42ULL);
    }

    // Polyphone distinction & umlaut normalization
    auto cd = host.LookupProjected("chang du", 4);
    auto zd = host.LookupProjected("zhang da", 4);
    assert(cd.size() == 1 && cd[0].text == "长度" && cd[0].xiaohe_code == "ihdu");
    assert(zd.size() == 1 && zd[0].text == "长大" && zd[0].xiaohe_code == "vhda");
    assert(volare::EncodePinyinSequenceToFlypy("nü wa") == "nvwa");

    // Context & user pref forwarding
    assert(std::abs(host.UserBonus("跟手") - 2.5) < 1e-6);
    assert(std::abs(host.ContextBonus("我今天", "时间") - 1.8) < 1e-6);

    // Equivalence between Decode(..., XiaoheLexicon) and Decode(..., XiaoheWordSource)
    volare::XiaoheLatticeDecoder decoder;
    auto obs = volare::XiaoheLatticeDecoder::ParseTouchSequence(
        "w:w=0.0,e=-1.1|o:o=0.0,p=-1.4|m:m=0.0,n=-1.2|g:g=-1.2,f=-0.1"
    );
    auto out_lex = decoder.Decode(obs, lex, volare::kFuzzyNone, "今天");
    auto out_ws = decoder.Decode(obs, host, volare::kFuzzyNone, "今天");
    assert(out_lex.candidates.size() == out_ws.candidates.size());
    assert(!out_ws.candidates.empty());
    assert(out_ws.candidates[0].text == "我们");
    for (size_t i = 0; i < out_lex.candidates.size(); ++i) {
        assert(out_lex.candidates[i].text == out_ws.candidates[i].text);
        assert(out_lex.candidates[i].pinyin == out_ws.candidates[i].pinyin);
        assert(out_lex.candidates[i].xiaohe_codes == out_ws.candidates[i].xiaohe_codes);
        assert(out_lex.candidates[i].edit_tags == out_ws.candidates[i].edit_tags);
        assert(std::abs(out_lex.candidates[i].total_score - out_ws.candidates[i].total_score) < 1e-9);
    }

    std::cout << "TEST_XIAOHE_WORD_SOURCE_HOST: PASS (bytes=" << host.EstimatedMemoryBytes() << ")\n";
    return 0;
}
