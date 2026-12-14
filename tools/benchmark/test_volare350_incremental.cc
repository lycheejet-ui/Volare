#include "xiaohe_lattice_v2_shadow.h"
#include <atomic>
#include <cassert>
#include <cmath>
#include <iostream>
#include <memory>
#include <limits>
#include <string>
#include <vector>
using namespace volare;
static void same(const ShadowDecodeOutputV2& a,const ShadowDecodeOutputV2& b) {
 assert(a.candidates.size()==b.candidates.size());
 for(size_t i=0;i<a.candidates.size();i++) {
  assert(a.candidates[i].text==b.candidates[i].text);
  assert(a.candidates[i].pinyin==b.candidates[i].pinyin);
  assert(std::fabs(a.candidates[i].score.total_shadow_score-b.candidates[i].score.total_shadow_score)<1e-9);
  assert(a.candidates[i].edit_count==b.candidates[i].edit_count);
 }
}
int main() {
 XiaoheLexicon lex;
 lex.AddWord("wo", "我", 8000000); lex.AddWord("men", "们", 600000);
 lex.AddWord("wo men", "我们", 7000000); lex.AddWord("jin tian", "今天", 3000000);
 lex.AddWord("wan shang", "晚上", 3000000); lex.AddWord("yi qi", "一起", 3000000);
 lex.AddWord("xue xi", "学习", 3000000); lex.AddWord("ce shi", "测试", 3000000);
 lex.AddWord("ni", "你", 8000000); lex.AddWord("hao", "好", 5000000);
 lex.AddWord("ni hao", "你好", 9000000); lex.AddWord("shi jie", "世界", 6000000);
 lex.Finalize(); HostWordSource ws(lex); XiaoheLatticeDecoder helper;
 ShuangpinLatticeV2ShadowDecoder dec; auto cfg=dec.Config(); cfg.budget_micros=0;dec.SetConfig(cfg);
 std::shared_ptr<const XiaoheIncrementalCache> cache,next;
 std::string full="womfjbtmwjuhyiqixtxiceuiwomfjbtmwjuhyiqixtxiceui"; // 48 keys / 24 syllables.
 assert(full.size()==48);
 int reused=0;
 std::vector<std::string> sequence;
 for(size_t i=1;i<=full.size();i++)sequence.push_back(full.substr(0,i));
 for(int i=0;i<10;i++)sequence.push_back(full.substr(0,47-i));
 for(int i=0;i<10;i++)sequence.push_back(full.substr(0,38+i));
 for(size_t p:{size_t(0),size_t(5),size_t(12),size_t(31)}) {auto m=full;m[p]='x';sequence.push_back(m);sequence.push_back(full);}
 for(const auto& raw:sequence) {
  auto inc=dec.DecodeShadowKeys(helper,raw,ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","",cache,&next);
  auto fresh=dec.DecodeShadowKeys(helper,raw,ws,nullptr,T9NgramModel::LoadState::kUnavailable);
  same(inc,fresh);reused+=inc.incremental_reused_positions;cache=next;
 }
 assert(reused>100);
 // A lexical or LM/config/context change must invalidate prefix scores.
 auto changed=dec.DecodeShadowKeys(helper,full,ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"新上下文","",cache,&next);
 assert(changed.incremental_reused_positions==0&&changed.incremental_invalidation_reason=="dependency_changed");
 cfg.word_boundary_penalty+=.1;dec.SetConfig(cfg);
 auto changed_cfg=dec.DecodeShadowKeys(helper,full,ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","",cache,&next);
 assert(changed_cfg.incremental_reused_positions==0);
 // Trailing incomplete pair consumes the observed prefix and is not a key omission.
 auto tail=dec.DecodeShadowKeys(helper,"nih",ws,nullptr,T9NgramModel::LoadState::kUnavailable);
 bool found=false;for(const auto& c:tail.candidates)if(c.text=="你好"&&c.is_incomplete_tail&&!c.is_corrected)found=true;
 assert(found);
 // English-looking lowercase Rime top1 and case normalization cannot suppress a Chinese decode.
 auto english=dec.DecodeShadowKeys(helper,"NIHC",ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","nihc");
 assert(!english.english_guard_triggered&&!english.candidates.empty());
 auto typoenglish=dec.DecodeShadowKeys(helper,"nihv",ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","nihv");
 assert(!typoenglish.english_guard_triggered&&!typoenglish.candidates.empty());
 auto mixed=dec.DecodeShadowKeys(helper,"nihc",ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","X光");
 assert(mixed.english_guard_triggered);
 assert(dec.DecodeShadowKeys(helper,"ni1hc",ws,nullptr,T9NgramModel::LoadState::kUnavailable).candidates.empty());
 assert(dec.DecodeShadowKeys(helper,"n'ihc",ws,nullptr,T9NgramModel::LoadState::kUnavailable).candidates.empty());
 // Exactly 48 observed keys with two omissions require 25 pairs and >240 key bits.
 XiaoheLexicon onlyni;onlyni.AddWord("ni","你",9000000);onlyni.Finalize();HostWordSource nws(onlyni);
 std::string intended;for(int i=0;i<25;i++)intended+="ni";
 std::string omitted=intended;omitted.erase(22,1);omitted.erase(0,1);assert(omitted.size()==48);
 auto boundary=dec.DecodeShadowKeys(helper,omitted,nws,nullptr,T9NgramModel::LoadState::kUnavailable);
 std::string expected;for(int i=0;i<25;i++)expected+="你";
 bool recovered=false;for(const auto& c:boundary.candidates)recovered|=c.text==expected;assert(recovered);
 // Malformed touch records must not create non-finite ranked scores.
 auto malformed=XiaoheLatticeDecoder::ParseTouchSequence("n:n=0|i:i=0");
 malformed[0].key_log_probs={{'n',std::numeric_limits<double>::quiet_NaN()},
                            {'x',std::numeric_limits<double>::infinity()},
                            {'n',0.0},{'n',-1.0},{'!',1.0}};
 auto sane=dec.DecodeShadow(helper,malformed,ws,nullptr,T9NgramModel::LoadState::kUnavailable);
 assert(!sane.candidates.empty());
 for(const auto& c:sane.candidates)assert(std::isfinite(c.score.total_shadow_score));
 // New foreground work must reject a decode and must not publish a partial cache.
 std::atomic<uint64_t> preempt{2};auto obs=XiaoheLatticeDecoder::ParseTouchSequence("n:n=0|i:i=0");
 auto stopped=dec.DecodeShadow(helper,obs,ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","ni","",&preempt,1,cache,&next);
 assert(stopped.preempted&&!next);
 cfg.budget_micros=1;dec.SetConfig(cfg);
 auto tight=dec.DecodeShadowKeys(helper,full,ws,nullptr,T9NgramModel::LoadState::kUnavailable,kFuzzyNone,"","",cache,&next);
 assert(tight.budget_exceeded&&!next);
 std::cout<<"VOLARE350_INCREMENTAL_PASS sequences="<<sequence.size()<<" reused_positions="<<reused<<"\n";
}
